import {
  FormComponent, Locale, LocalizedText, QueryBuilderConfig, QueryField,
  QueryFieldType, QueryGroup, QueryOperator, QueryRule, RichTextConfig,
  RichTextTool, WizardConfig, resolveLabel,
} from './schema';

// Logic thuần cho lát richText/queryBuilder/wizard (p0e): schema canonical
// của mình là nguồn sự thật; Tiptap/React Query Builder chỉ là adapter
// lazy-load phía renderer. Không React, không fetch — unit test trực tiếp.

export const RICH_TEXT_TOOLS: readonly RichTextTool[] = [
  'bold', 'italic', 'underline', 'strike', 'heading2', 'heading3',
  'bulletList', 'orderedList', 'blockquote', 'codeBlock', 'link',
  'undo', 'redo',
];

export const DEFAULT_RICH_TEXT_TOOLS: readonly RichTextTool[] = [
  'bold', 'italic', 'underline', 'heading2', 'bulletList', 'orderedList',
  'blockquote', 'link', 'undo', 'redo',
];

export function resolveRichTextConfig(
  component: FormComponent,
): Required<Omit<RichTextConfig, 'maxLength'>> & { maxLength?: number } {
  const cfg = component.richText ?? {};
  const toolbar = (cfg.toolbar ?? []).filter(
    (tool) => RICH_TEXT_TOOLS.includes(tool));
  return {
    toolbar: toolbar.length > 0 ? toolbar : [...DEFAULT_RICH_TEXT_TOOLS],
    maxLength: cfg.maxLength && cfg.maxLength > 0 ? cfg.maxLength : undefined,
    minHeight: Math.min(480, Math.max(64, cfg.minHeight ?? 120)),
    sensitive: Boolean(cfg.sensitive),
  };
}

/** Text thuần của HTML richText (đếm ký tự/kiểm rỗng phía client). */
export function richTextPlainText(html: string | undefined | null): string {
  if (!html) return '';
  return html
    .replace(/<\s*br\s*\/?>/gi, '\n')
    .replace(/<\/(p|li|h2|h3|blockquote|pre)>/gi, '\n')
    .replace(/<[^>]*>/g, '')
    .replace(/&nbsp;/gi, ' ')
    .replace(/&amp;/gi, '&')
    .replace(/&lt;/gi, '<')
    .replace(/&gt;/gi, '>')
    .replace(/&quot;/gi, '"')
    .trim();
}

export function richTextTooLong(
  component: FormComponent, html: string | undefined | null,
): boolean {
  const { maxLength } = resolveRichTextConfig(component);
  return maxLength !== undefined
    && richTextPlainText(html).length > maxLength;
}

/** Chỉ http/https được giữ làm href (khớp sanitizer phía server). */
export function safeRichTextHref(raw: string): string | null {
  const compact = raw.replace(/[\s\u0000-\u001f\u007f]/g, '');
  return /^https?:\/\//i.test(compact) ? compact : null;
}

// --- Query builder -------------------------------------------------------

export const QUERY_OPERATORS: readonly QueryOperator[] = [
  '=', '!=', '<', '<=', '>', '>=', 'contains', 'beginsWith', 'endsWith',
  'in', 'notIn', 'between', 'null', 'notNull',
];

export const OPERATORS_BY_TYPE: Record<QueryFieldType, QueryOperator[]> = {
  text: ['=', '!=', 'contains', 'beginsWith', 'endsWith', 'in', 'notIn',
    'null', 'notNull'],
  number: ['=', '!=', '<', '<=', '>', '>=', 'between', 'in', 'notIn',
    'null', 'notNull'],
  date: ['=', '!=', '<', '<=', '>', '>=', 'between', 'null', 'notNull'],
  boolean: ['=', '!=', 'null', 'notNull'],
  select: ['=', '!=', 'in', 'notIn', 'null', 'notNull'],
};

export const QUERY_HARD_MAX_DEPTH = 5;
export const QUERY_HARD_MAX_RULES = 100;

export function resolveQueryConfig(component: FormComponent): {
  fields: QueryField[]; maxDepth: number; maxRules: number;
  allowGroups: boolean; sensitive: boolean;
} {
  const cfg: QueryBuilderConfig = component.queryBuilder ?? { fields: [] };
  return {
    fields: cfg.fields ?? [],
    maxDepth: Math.min(QUERY_HARD_MAX_DEPTH,
      Math.max(1, cfg.maxDepth ?? 3)),
    maxRules: Math.min(QUERY_HARD_MAX_RULES,
      Math.max(1, cfg.maxRules ?? 50)),
    allowGroups: cfg.allowGroups !== false,
    sensitive: Boolean(cfg.sensitive),
  };
}

export function operatorsForField(field: QueryField): QueryOperator[] {
  const allowed = OPERATORS_BY_TYPE[field.type] ?? OPERATORS_BY_TYPE.text;
  if (!field.operators?.length) return allowed;
  const kept = field.operators.filter((op) => allowed.includes(op));
  return kept.length > 0 ? kept : allowed;
}

export function emptyQuery(): QueryGroup {
  return { combinator: 'and', rules: [] };
}

export function isQueryGroup(node: QueryRule | QueryGroup): node is QueryGroup {
  return Array.isArray((node as QueryGroup).rules);
}

export function countQueryRules(group: QueryGroup): number {
  let count = 0;
  for (const node of group.rules ?? []) {
    count += isQueryGroup(node) ? countQueryRules(node) : 1;
  }
  return count;
}

export function queryDepth(group: QueryGroup, depth = 1): number {
  let max = depth;
  for (const node of group.rules ?? []) {
    if (isQueryGroup(node)) max = Math.max(max, queryDepth(node, depth + 1));
  }
  return max;
}

export type QueryProblem =
  | 'empty' | 'unknownField' | 'unknownOperator' | 'missingValue'
  | 'invalidValue' | 'tooDeep' | 'tooManyRules' | 'groupsNotAllowed';

/** Kiểm AST phía client theo đúng allowlist server sẽ kiểm lại. */
export function validateQuery(
  component: FormComponent, value: unknown,
): QueryProblem[] {
  const cfg = resolveQueryConfig(component);
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return ['empty'];
  }
  const group = value as QueryGroup;
  if (!Array.isArray(group.rules) || group.rules.length === 0) {
    return ['empty'];
  }
  const problems = new Set<QueryProblem>();
  if (queryDepth(group) > cfg.maxDepth) problems.add('tooDeep');
  if (countQueryRules(group) > cfg.maxRules) problems.add('tooManyRules');
  const fields = new Map(cfg.fields.map((f) => [f.name, f]));
  const walk = (node: QueryRule | QueryGroup, depth: number) => {
    if (isQueryGroup(node)) {
      if (depth > 1 && !cfg.allowGroups) problems.add('groupsNotAllowed');
      if (node.combinator !== 'and' && node.combinator !== 'or') {
        problems.add('invalidValue');
      }
      node.rules.forEach((child) => walk(child, depth + 1));
      return;
    }
    const field = fields.get(node.field);
    if (!field) {
      problems.add('unknownField');
      return;
    }
    if (!operatorsForField(field).includes(node.operator)) {
      problems.add('unknownOperator');
      return;
    }
    if (node.operator === 'null' || node.operator === 'notNull') return;
    const v = node.value;
    if (v === undefined || v === null || v === '') {
      problems.add('missingValue');
      return;
    }
    if ((node.operator === 'in' || node.operator === 'notIn')
      && (!Array.isArray(v) || v.length === 0)) {
      problems.add('invalidValue');
    }
    if (node.operator === 'between'
      && (!Array.isArray(v) || v.length !== 2
        || v.some((x) => x === '' || x === null || x === undefined))) {
      problems.add('invalidValue');
    }
    if (field.type === 'number' && node.operator !== 'in'
      && node.operator !== 'notIn' && node.operator !== 'between'
      && !Number.isFinite(Number(v))) {
      problems.add('invalidValue');
    }
    if (field.type === 'select' && field.options?.length) {
      const allowed = new Set(field.options.map((o) => String(o.value)));
      const values = Array.isArray(v) ? v : [v];
      if (values.some((x) => !allowed.has(String(x)))) {
        problems.add('invalidValue');
      }
    }
  };
  walk(group, 1);
  return [...problems];
}

/** Đánh giá AST trên một bản ghi phẳng (preview/kiểm chứng, không SQL). */
export function evaluateQuery(
  group: QueryGroup, record: Record<string, unknown>,
): boolean {
  const results = (group.rules ?? []).map((node) => {
    if (isQueryGroup(node)) return evaluateQuery(node, record);
    const actual = record[node.field];
    const expected = node.value;
    switch (node.operator) {
      case 'null': return actual === null || actual === undefined || actual === '';
      case 'notNull': return !(actual === null || actual === undefined || actual === '');
      case '=': return looseEquals(actual, expected);
      case '!=': return !looseEquals(actual, expected);
      case '<': return compare(actual, expected) < 0;
      case '<=': return compare(actual, expected) <= 0;
      case '>': return compare(actual, expected) > 0;
      case '>=': return compare(actual, expected) >= 0;
      case 'contains':
        return String(actual ?? '').toLowerCase()
          .includes(String(expected ?? '').toLowerCase());
      case 'beginsWith':
        return String(actual ?? '').toLowerCase()
          .startsWith(String(expected ?? '').toLowerCase());
      case 'endsWith':
        return String(actual ?? '').toLowerCase()
          .endsWith(String(expected ?? '').toLowerCase());
      case 'in':
        return Array.isArray(expected)
          && expected.some((x) => looseEquals(actual, x));
      case 'notIn':
        return Array.isArray(expected)
          && !expected.some((x) => looseEquals(actual, x));
      case 'between':
        return Array.isArray(expected) && expected.length === 2
          && compare(actual, expected[0]) >= 0
          && compare(actual, expected[1]) <= 0;
      default: return false;
    }
  });
  const combined = results.length === 0 ? true
    : group.combinator === 'or' ? results.some(Boolean) : results.every(Boolean);
  return group.not ? !combined : combined;
}

function looseEquals(a: unknown, b: unknown): boolean {
  if (typeof a === 'number' || typeof b === 'number') {
    const na = Number(a); const nb = Number(b);
    if (Number.isFinite(na) && Number.isFinite(nb)) return na === nb;
  }
  return String(a ?? '') === String(b ?? '');
}

function compare(a: unknown, b: unknown): number {
  const na = Number(a); const nb = Number(b);
  if (Number.isFinite(na) && Number.isFinite(nb)
    && String(a).trim() !== '' && String(b).trim() !== '') {
    return na - nb;
  }
  return String(a ?? '').localeCompare(String(b ?? ''));
}

const OPERATOR_LABELS: Record<QueryOperator, { vi: string; en: string }> = {
  '=': { vi: 'bằng', en: 'equals' },
  '!=': { vi: 'khác', en: 'not equals' },
  '<': { vi: 'nhỏ hơn', en: 'less than' },
  '<=': { vi: 'không lớn hơn', en: 'at most' },
  '>': { vi: 'lớn hơn', en: 'greater than' },
  '>=': { vi: 'không nhỏ hơn', en: 'at least' },
  contains: { vi: 'chứa', en: 'contains' },
  beginsWith: { vi: 'bắt đầu bằng', en: 'starts with' },
  endsWith: { vi: 'kết thúc bằng', en: 'ends with' },
  in: { vi: 'thuộc', en: 'in' },
  notIn: { vi: 'không thuộc', en: 'not in' },
  between: { vi: 'trong khoảng', en: 'between' },
  null: { vi: 'trống', en: 'is empty' },
  notNull: { vi: 'có giá trị', en: 'is not empty' },
};

export function operatorLabel(op: QueryOperator, locale: Locale): string {
  return OPERATOR_LABELS[op]?.[locale] ?? op;
}

/** Tóm tắt AST một dòng để người dùng rà soát trước khi nộp. */
export function summarizeQuery(
  component: FormComponent, value: unknown, locale: Locale,
): string {
  if (!value || typeof value !== 'object') return '';
  const fields = new Map(
    resolveQueryConfig(component).fields.map((f) => [f.name, f]));
  const render = (node: QueryRule | QueryGroup, depth = 0): string => {
    if (isQueryGroup(node)) {
      const joiner = node.combinator === 'or'
        ? (locale === 'vi' ? ' hoặc ' : ' or ')
        : (locale === 'vi' ? ' và ' : ' and ');
      const inner = node.rules.map((r) => render(r, depth + 1))
        .filter(Boolean).join(joiner);
      if (!inner) return '';
      const wrapped = depth > 0 && node.rules.length > 1
        ? `(${inner})` : inner;
      return node.not
        ? `${locale === 'vi' ? 'không' : 'not'} ${wrapped}` : wrapped;
    }
    const field = fields.get(node.field);
    const label = field ? resolveLabel(field.label, locale) || node.field
      : node.field;
    const op = operatorLabel(node.operator, locale);
    if (node.operator === 'null' || node.operator === 'notNull') {
      return `${label} ${op}`;
    }
    const shownOf = (v: unknown): string => {
      const option = field?.options?.find(
        (o) => String(o.value) === String(v));
      return option
        ? resolveLabel(option.label, locale) || String(v ?? '')
        : String(v ?? '');
    };
    const shown = Array.isArray(node.value)
      ? node.value.map(shownOf).join(', ') : shownOf(node.value);
    return `${label} ${op} ${shown}`;
  };
  return render(value as QueryGroup);
}

// --- Wizard --------------------------------------------------------------

export function resolveWizardConfig(component: FormComponent): {
  orientation: 'horizontal' | 'vertical'; allowJump: boolean;
  showProgress: boolean; validateOnNext: boolean;
  nextLabel?: LocalizedText; backLabel?: LocalizedText;
} {
  const cfg: WizardConfig = component.wizard ?? {};
  return {
    orientation: cfg.orientation === 'vertical' ? 'vertical' : 'horizontal',
    allowJump: Boolean(cfg.allowJump),
    showProgress: cfg.showProgress !== false,
    validateOnNext: cfg.validateOnNext !== false,
    nextLabel: cfg.nextLabel,
    backLabel: cfg.backLabel,
  };
}

/** Bước được nhảy tới: đã qua (visited) hoặc bước kề tiếp theo khi cho phép. */
export function wizardCanJump(
  target: number, current: number, visitedMax: number, allowJump: boolean,
): boolean {
  if (target === current) return false;
  if (target < current) return true;
  return allowJump && target <= visitedMax;
}
