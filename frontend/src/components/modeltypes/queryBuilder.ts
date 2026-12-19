// Query filter/aggregation builder logic [bundle: demo filter
// builder + aggregations; local condition model own-decision].
// Builder state round-trips in content.builder; templateFilter is
// regenerated from it so the existing runtime executes unchanged.
// A templateFilter that is plain bool JSON parses back into
// conditions; Freemarker-guarded templates stay "custom" (JSON tab).

export type ConditionOperator = 'eq' | 'neq' | 'contains' | 'exists'
  | 'notExists' | 'gt' | 'gte' | 'lt' | 'lte' | 'in';

export interface QueryCondition {
  field: string;
  operator: ConditionOperator;
  value?: string;
  /** Declared parameter name; value comes from the caller. */
  parameter?: string;
  negate?: boolean;
}

export interface QueryBuilderState {
  match: 'all' | 'any';
  conditions: QueryCondition[];
}

export interface QueryAggregation {
  name: string;
  type: 'terms' | 'count' | 'sum' | 'avg' | 'min' | 'max'
    | 'dateHistogram';
  field?: string;
  size?: number;
  interval?: 'day' | 'week' | 'month';
}

export const QUERY_FIELDS = [
  'businessStatus', 'state', 'status', 'definitionKey',
  'caseDefinitionKey', 'processDefinitionKey', 'assignee', 'owner',
  'startedBy', 'businessKey', 'name', 'startTime', 'endTime',
  'variables.customerName', 'variables.amount',
  'variables.urgencyFlag',
];

export const CONDITION_OPERATORS: ConditionOperator[] = [
  'eq', 'neq', 'contains', 'in', 'gt', 'gte', 'lt', 'lte',
  'exists', 'notExists',
];

function scalar(value: string | undefined): unknown {
  const text = (value ?? '').trim();
  if (text === 'true') return true;
  if (text === 'false') return false;
  if (text !== '' && !Number.isNaN(Number(text))) return Number(text);
  return text;
}

function clauseFor(condition: QueryCondition): string {
  const field = condition.field.trim();
  const param = condition.parameter?.trim();
  const value = param
    ? `"$\{${param}?json_string}"`
    : JSON.stringify(scalar(condition.value));
  switch (condition.operator) {
    case 'exists':
      return JSON.stringify({ exists: { field } });
    case 'notExists':
      return JSON.stringify({ bool: { must_not: [{ exists: { field } }] } });
    case 'contains':
      return param
        ? `{"wildcard":{"${field}":"*$\{${param}?json_string}*"}}`
        : JSON.stringify({ wildcard: { [field]: `*${condition.value ?? ''}*` } });
    case 'in': {
      const values = (condition.value ?? '').split(',')
        .map((v) => scalar(v)).filter((v) => v !== '');
      return JSON.stringify({ terms: { [field]: values } });
    }
    case 'gt': case 'gte': case 'lt': case 'lte':
      return param
        ? `{"range":{"${field}":{"${condition.operator}":$\{${param}}}}`
        : JSON.stringify({
          range: { [field]: { [condition.operator]: scalar(condition.value) } },
        });
    case 'neq':
      return `{"bool":{"must_not":[{"term":{"${field}":${value}}}]}}`;
    default:
      return `{"term":{"${field}":${value}}}`;
  }
}

/** Conditions -> templateFilter (Freemarker-guarded parameter clauses). */
export function builderToTemplateFilter(
  builder: QueryBuilderState,
): string {
  const clauses = builder.conditions
    .filter((c) => c.field.trim())
    .map((condition) => {
      const clause = clauseFor(condition);
      const wrapped = condition.negate
        ? `{"bool":{"must_not":[${clause}]}}` : clause;
      const param = condition.parameter?.trim();
      return { wrapped, param };
    });
  if (clauses.length === 0) {
    return '{\n  "bool": { "must": [{ "match_all": {} }] }\n}';
  }
  const part = builder.match === 'any' ? 'should' : 'must';
  const hasParam = clauses.some((c) => c.param);
  if (!hasParam) {
    const body = clauses.map((c) => JSON.parse(c.wrapped));
    return JSON.stringify({ bool: { [part]: body } }, null, 2);
  }
  const items = clauses.map((c, index) => {
    const comma = index === 0 ? '' : ',';
    return c.param
      ? `<#if ${c.param}?has_content>${comma}${c.wrapped}</#if>`
      : `${comma}${c.wrapped}`;
  }).join('');
  return `<#ftl output_format="JSON">\n{"bool":{"${part}":[${items}]}}`;
}

/** Plain bool JSON -> conditions, or null for custom templates. */
export function templateFilterToBuilder(
  templateFilter: string,
): QueryBuilderState | null {
  if (!templateFilter || templateFilter.includes('<#')) return null;
  let parsed: unknown;
  try {
    parsed = JSON.parse(templateFilter);
  } catch {
    return null;
  }
  const bool = (parsed as { bool?: Record<string, unknown> })?.bool;
  if (!bool) return null;
  const part = Array.isArray(bool.should) ? 'should' : 'must';
  const raw = bool[part];
  if (!Array.isArray(raw)) return null;
  const conditions: QueryCondition[] = [];
  for (const clause of raw) {
    const condition = clauseToCondition(clause);
    if (!condition) return null;
    conditions.push(condition);
  }
  return { match: part === 'should' ? 'any' : 'all', conditions };
}

function clauseToCondition(clause: unknown): QueryCondition | null {
  if (!clause || typeof clause !== 'object') return null;
  const entries = Object.entries(clause as Record<string, unknown>);
  if (entries.length !== 1) return null;
  const [type, body] = entries[0];
  if (type === 'match_all') return null;
  if (type === 'bool') {
    const mustNot = (body as { must_not?: unknown[] })?.must_not;
    if (Array.isArray(mustNot) && mustNot.length === 1) {
      const inner = clauseToCondition(mustNot[0]);
      if (inner?.operator === 'exists') {
        return { ...inner, operator: 'notExists' };
      }
      if (inner?.operator === 'eq') {
        return { ...inner, operator: 'neq' };
      }
      if (inner) return { ...inner, negate: true };
    }
    return null;
  }
  if (!body || typeof body !== 'object') return null;
  const fields = Object.entries(body as Record<string, unknown>);
  if (fields.length !== 1) return null;
  const [field, value] = fields[0];
  switch (type) {
    case 'term':
      return { field, operator: 'eq', value: String(value ?? '') };
    case 'terms':
      return {
        field, operator: 'in',
        value: Array.isArray(value) ? value.join(', ') : String(value),
      };
    case 'wildcard': {
      const text = String(value ?? '');
      return {
        field, operator: 'contains',
        value: text.replace(/^\*|\*$/g, ''),
      };
    }
    case 'exists':
      return {
        field: String(value ?? field),
        operator: 'exists',
      };
    case 'range': {
      const bounds = Object.entries(value as Record<string, unknown>);
      if (bounds.length !== 1) return null;
      const [op, bound] = bounds[0];
      if (!['gt', 'gte', 'lt', 'lte'].includes(op)) return null;
      return {
        field, operator: op as ConditionOperator,
        value: String(bound ?? ''),
      };
    }
    default:
      return null;
  }
}

export function defaultBuilder(): QueryBuilderState {
  return {
    match: 'all',
    conditions: [{
      field: 'businessStatus', operator: 'eq', parameter: 'state',
    }],
  };
}
