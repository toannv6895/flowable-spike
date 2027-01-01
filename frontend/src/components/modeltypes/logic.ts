import { t as tr } from '../../i18n';
// Model types đợt 1 (action/query/security/sequence) — pure logic.
// Schema theo demo observed 2026-12-18; editor UI inferred/own-decision.

export type ModelType1 = 'action' | 'query' | 'security' | 'sequence'
  | 'dashboardComponent' | 'notification' | 'decisionService'
  | 'user' | 'businessApi' | 'test' | 'variableExtractor';

export interface ActionContent {
  key: string; name: string; botKey: string;
  signalName?: string; form?: { key: string }; icon?: string;
  ignoreConfirmationMessage: boolean; config?: Record<string, unknown>;
  global?: boolean; scopeType?: string; channels?: string[];
  mappedTypes?: string[]; mappedSubTypes?: string[];
  mappedStates?: string[]; mappedSubStates?: string[];
  permissionGroups?: string[]; permissionUserIdentityLinkTypes?: string[];
  description?: string; confirmationMessage?: string;
  labels?: Partial<Record<'vi' | 'en',
    { name?: string; confirmation?: string }>>;
  [extra: string]: unknown;
}

export interface QueryParameter { type: string; index: number; mandatory?: boolean }
export interface QueryContent {
  key: string; name: string; type: string; subType: string;
  sourceIndex: string;
  parameters: Record<string, QueryParameter>;
  sortParameters?: Record<string, unknown>;
  templateFilter: string;
  builder?: import('./queryBuilder').QueryBuilderState;
  aggregations?: import('./queryBuilder').QueryAggregation[];
  [extra: string]: unknown;
}

export interface WorkActionLike {
  key: string; name: string;
  content?: ActionContent;
}

/** Tên action theo locale: labels của model thắng; seed hệ thống
 * chưa có labels (tenant cũ) dùng nhãn i18n thay tên tiếng Anh
 * cứng trong locale VI (wave1 ui-3). */
export function actionDisplayName(
  action: WorkActionLike, locale: 'vi' | 'en',
): string {
  const label = action.content?.labels?.[locale]?.name;
  if (label) return label;
  if (locale === 'vi' && action.key === 'createLoanCaseAction') {
    return tr('work.createLoanCase');
  }
  if (locale === 'vi' && action.key === 'cancelCaseAction') {
    return tr('work.cancelCase');
  }
  return action.name;
}

export type Relation = 'owner' | 'assignee' | 'candidate' | 'participant' | 'watcher';
export const RELATIONS: Relation[] = [
  'owner', 'assignee', 'candidate', 'participant', 'watcher',
];
export interface PermissionMapping {
  key: string;
  definition: { label: string; permissionValues: Record<Relation, boolean> };
}
export interface SecurityContent {
  key: string; name: string; type: 'security';
  validateReadPermissionInParent: boolean;
  validateWritePermissionInParent: boolean;
  validateDeletePermissionInParent: boolean;
  permissionMappings: PermissionMapping[];
  [extra: string]: unknown;
}

export interface SequenceContent {
  key: string; name: string; start: number; increment: number;
  max?: number | null; min?: number | null; cycle: boolean;
  resetPeriod?: string; resetTimezone?: string; scopeMode?: string;
  format: {
    digits?: number | null; prefix?: string | null;
    suffix?: string | null; pattern?: string | null;
  };
  [extra: string]: unknown;
}

export interface ModelView<T> {
  key: string; name: string; version: number; usageCount?: number;
  updatedAt?: string; supported?: boolean; currentValue?: number | null;
  content: T;
}

const INSTANCE_SUFFIXES = [
  'view', 'audittrail.view', 'sub-items.view', 'history.view',
  'edit', 'delete', 'change-assignee', 'change-status',
  'identitylink.view', 'identitylink.edit', 'identitylink.create',
  'identitylink.delete', 'document.view', 'document.edit',
  'document.create', 'document.delete', 'comment.view', 'comment.edit',
  'comment.create', 'comment.delete',
];
const TASK_SUFFIXES = [
  'view', 'edit', 'delete', 'change-assignee', 'claim', 'complete',
  'name.edit', 'propagate-to-parent', 'propagate-to-parent-on-complete-task',
  'identitylink.view', 'identitylink.edit', 'identitylink.create',
  'identitylink.delete', 'document.view', 'document.edit',
  'document.create', 'document.delete', 'comment.view', 'comment.edit',
  'comment.create', 'comment.delete',
];
export const PERMISSION_SCOPES = ['case', 'process', 'task'] as const;
export const PERMISSION_KEYS: string[] = [
  ...INSTANCE_SUFFIXES.map((s) => `case.${s}`),
  ...INSTANCE_SUFFIXES.map((s) => `process.${s}`),
  ...TASK_SUFFIXES.map((s) => `task.${s}`),
];
export const permissionLabel = (key: string) =>
  key.slice(key.indexOf('.') + 1).replace(/[.-]/g, ' ');

export function defaultPermissionMappings(): PermissionMapping[] {
  return PERMISSION_KEYS.map((key) => ({
    key,
    definition: {
      label: permissionLabel(key),
      permissionValues: {
        owner: true, assignee: true, candidate: true,
        participant: true, watcher: key.endsWith('.view'),
      },
    },
  }));
}

/** Chuẩn hoá matrix đủ 61 key × 5 relation (thiếu = false). */
export function normalizeMappings(
  raw: PermissionMapping[] | undefined,
): PermissionMapping[] {
  const byKey = new Map((raw ?? []).map((m) => [m.key, m]));
  return PERMISSION_KEYS.map((key) => {
    const found = byKey.get(key);
    const values = found?.definition?.permissionValues;
    return {
      key,
      definition: {
        label: found?.definition?.label ?? permissionLabel(key),
        permissionValues: Object.fromEntries(
          RELATIONS.map((r) => [r, Boolean(values?.[r])]),
        ) as Record<Relation, boolean>,
      },
    };
  });
}

export const BOT_KEYS = [
  'cmmn-start-case-instance-bot',
  'cmmn-cancel-case-bot',
  'bpmn-inject-dynamic-subprocess-bot',
] as const;

export function defaultContent(
  type: ModelType1, key: string, name: string,
): ActionContent | QueryContent | SecurityContent | SequenceContent
  | DashboardComponentContent | NotificationContent
  | DecisionServiceContent | UserContent | BusinessApiContent
  | TestContent | VariableExtractorContent {
  switch (type) {
    case 'action':
      return {
        key, name, botKey: BOT_KEYS[0], signalName: '',
        ignoreConfirmationMessage: false, config: {}, global: false,
        channels: ['menu'], mappedTypes: [], mappedStates: [],
        permissionGroups: [], permissionUserIdentityLinkTypes: [],
      };
    case 'query':
      return {
        key, name, type: 'template-query', subType: 'safe-query',
        sourceIndex: 'case-instances',
        parameters: { state: { type: 'string', index: 0 } },
        sortParameters: {},
        builder: {
          match: 'all',
          conditions: [{
            field: 'businessStatus', operator: 'eq',
            parameter: 'state',
          }],
        },
        aggregations: [
          { name: 'byBusinessStatus', type: 'terms',
            field: 'businessStatus', size: 10 },
          { name: 'total', type: 'count' },
        ],
        templateFilter: '<#ftl output_format="JSON">\n'
          + '{"bool":{"must":[<#if state?has_content>'
          + '{"term":{"businessStatus":"${state?json_string}"}}'
          + '</#if>]}}',
      };
    case 'security':
      return {
        key, name, type: 'security',
        validateReadPermissionInParent: false,
        validateWritePermissionInParent: false,
        validateDeletePermissionInParent: false,
        permissionMappings: defaultPermissionMappings(),
      };
    case 'sequence':
      return {
        key, name, start: 1, increment: 1, max: 9999, cycle: true,
        format: { digits: 4, prefix: 'Case-' },
      };
    case 'dashboardComponent':
      return {
        key, name, type: 'barChart', category: 'case',
        inputParameters: [],
        configuration: {
          source: 'cases', labelField: 'status', aggregate: 'count',
        },
        options: {},
        queryResultMapping: {
          aggregationDefinitions: [{ name: 'count' }],
        },
      };
    case 'notification':
      return {
        key, name,
        inputParameters: [{
          name: 'customerName', label: tr('modelTypes.customer'),
          type: 'string', required: false,
        }],
        entries: [{
          event: 'taskCreated', deliveryMethods: ['email'],
          recipients: ['taskAssignee'], users: [], groups: [],
          title: tr('modelTypes.newTaskForCustomerName'),
          body: 'A task was created for ${customerName}.',
          titleSource: 'text', bodySource: 'text',
        }],
      };
    case 'decisionService':
      return {
        key, name,
        outputDecisions: [{
          decisionKey: 'loanDecision',
          inputMappings: [], outputMappings: [],
        }],
        encapsulatedDecisions: [],
        inputMappings: [], outputMappings: [],
      };
    case 'user':
      return {
        key, name, initialState: 'active',
        initialUserType: 'default', icon: 'user',
        forms: [], memberGroups: ['flowableUser'],
        lookupGroups: [], allowedFeatures: ['tasks'],
        actionPermissions: [], actionHandlers: [],
        initialValues: [],
        restAccessibleVariables: [],
        conversationFilters: ['all'], contactFilters: ['all'],
      };
    case 'businessApi':
      return {
        key, name,
        endpoints: [{
          key: 'createLoanCase', name: 'Create loan case',
          path: '/loans', method: 'POST', responseStatus: 201,
          inputParameters: [{
            name: 'customerName', displayName: 'Customer name',
            type: 'string', source: 'body', required: true,
            target: { type: 'variable', value: 'customerName' },
          }],
          outputParameters: [{
            name: 'customerName', displayName: 'Customer name',
            type: 'string',
            source: { type: 'variable', value: 'customerName' },
          }],
          operation: {
            type: 'startInstance', targetScopeKey: 'loanCase',
            targetScopeType: 'cmmn',
          },
        }],
      };
    case 'variableExtractor':
      return {
        key, name, extends: 'work',
        variableProperties: [
          { name: 'customerName', type: 'string', analyzer: 'standard' },
        ],
        variableExtractors: [{
          filter: { name: 'customerName' },
          to: 'customerName', type: 'string',
        }],
      };
    case 'test':
      return {
        key, name, targetType: 'dmn', targetKey: 'loanDecision',
        tests: [{
          key: 'approve', name: 'Approve',
          variables: { salary: 2000, riskTier: 'LOW' },
          assertions: [{
            output: 'decision', operator: 'equals',
            expected: 'APPROVE',
          }],
        }],
      };
  }
}

/** Preview chuỗi sequence đã format (khớp backend prefix + zero-pad). */
export function formatSequenceValue(
  value: number, prefix?: string | null, digits?: number | null,
  suffix?: string | null, pattern?: string | null,
  now: Date = new Date(),
): string {
  const pad = (width?: number | null) => {
    const raw = String(Math.trunc(value));
    return width && width > raw.length
      ? raw.padStart(width, '0') : raw;
  };
  const tokens = (text: string, seqAllowed: boolean) =>
    text.replace(/\{([^{}]+)\}/g, (whole, token: string) => {
      switch (token.trim()) {
        case 'yyyy': return String(now.getFullYear());
        case 'yy': return String(now.getFullYear() % 100)
          .padStart(2, '0');
        case 'MM': return String(now.getMonth() + 1).padStart(2, '0');
        case 'dd': return String(now.getDate()).padStart(2, '0');
        case 'scope': return '…';
        case 'seq': return seqAllowed ? pad(digits) : whole;
        default: {
          const m = /^seq:(\d+)$/.exec(token.trim());
          return seqAllowed && m ? pad(Number(m[1])) : whole;
        }
      }
    });
  if (pattern) return tokens(pattern, true);
  return `${tokens(prefix ?? '', false)}${pad(digits)}`
    + `${tokens(suffix ?? '', false)}`;
}

export const csvToList = (value: string): string[] =>
  value.split(',').map((v) => v.trim()).filter(Boolean);
export const listToCsv = (value?: string[]): string => (value ?? []).join(', ');

/** sortParameters: map field -> asc|desc, sửa qua text "field:asc, ...". */
export function sortParamsToText(raw?: Record<string, unknown>): string {
  return Object.entries(raw ?? {}).map(([field, order]) => {
    const dir = typeof order === 'string' ? order
      : (order as { order?: string })?.order ?? 'asc';
    return `${field}:${dir}`;
  }).join(', ');
}
export function textToSortParams(
  text: string,
): Record<string, { order: string }> {
  const out: Record<string, { order: string }> = {};
  for (const part of csvToList(text)) {
    const [field, dir] = part.split(':').map((v) => v.trim());
    if (field) out[field] = { order: dir === 'desc' ? 'desc' : 'asc' };
  }
  return out;
}

/** Action khả dụng trả từ GET /api/work/actions (flattened + content). */
export interface WorkAction {
  key: string; name: string; botKey?: string; supported?: boolean;
  ignoreConfirmationMessage?: boolean;
  form?: { key: string } | null;
  content?: ActionContent;
}
export function normalizeWorkActions(raw: unknown): WorkAction[] {
  const items = (raw as { items?: unknown[] })?.items;
  if (!Array.isArray(items)) return [];
  return items.filter((i): i is Record<string, unknown> =>
    Boolean(i) && typeof i === 'object')
    .filter((i) => typeof i.key === 'string')
    .map((i) => {
      const content = (i.content ?? {}) as ActionContent;
      const form = (i.form ?? content.form) as { key: string } | undefined;
      return {
        key: i.key as string,
        name: typeof i.name === 'string' ? i.name : content.name ?? (i.key as string),
        botKey: typeof i.botKey === 'string' ? i.botKey : content.botKey,
        supported: typeof i.supported === 'boolean' ? i.supported : undefined,
        ignoreConfirmationMessage:
          typeof i.ignoreConfirmationMessage === 'boolean'
            ? i.ignoreConfirmationMessage
            : content.ignoreConfirmationMessage,
        form: form?.key ? form : null,
        content,
      };
    });
}

// --- Model types đợt 2 (dashboardComponent/notification/decisionService) ---
// Schema theo demo observed 2026-12-18 tối; editor UI own-decision.


export interface InputParameter {
  name: string; label?: string; type: string; required?: boolean;
  description?: string;
  [extra: string]: unknown;
}

export interface DashboardComponentContent {
  key: string; name: string; description?: string;
  type: 'value' | 'pieChart' | 'barChart' | 'lineChart' | 'table';
  subType?: string | null;
  category?: 'agent' | 'case' | 'process' | 'task' | null;
  inputParameters: InputParameter[];
  queryModel?: { key: string } | null;
  configuration: {
    source?: string; labelField?: string; valueField?: string;
    aggregate?: string; filterField?: string; filterValue?: string;
    columns?: { field: string; label: string }[];
    [extra: string]: unknown;
  };
  options?: Record<string, unknown>;
  queryResultMapping?: {
    aggregationDefinitions?: { name: string }[];
    [extra: string]: unknown;
  };
  previewData?: unknown;
  [extra: string]: unknown;
}

export const NOTIFICATION_EVENTS = [
  'taskCreated', 'taskAssigned', 'taskCompleted', 'taskCancelled',
  'instanceCreated', 'instanceCompleted', 'instanceCancelled',
  'businessStatusChanged', 'stageStarted', 'stageCompleted',
  'milestoneReached', 'identityLinkAdded', 'identityLinkRemoved',
  'custom',
] as const;
export const NOTIFICATION_RECIPIENTS = [
  'taskAssignee', 'taskOwner', 'candidateUsers', 'candidateGroupMembers',
  'taskParticipants', 'taskWatchers', 'initiator', 'involvedUsers',
  'participants', 'watchers', 'instanceOwner', 'instanceAssignee',
  'users', 'groups', 'linkedUser',
] as const;

export interface NotificationEntry {
  event: string; customEventKey?: string; condition?: string;
  deliveryMethods: string[]; recipients: string[];
  users?: string[]; groups?: string[];
  title?: string; body?: string;
  titleSource?: string; bodySource?: string;
  templateKey?: string; titleTemplateKey?: string;
  botRegistrationKey?: string;
  [extra: string]: unknown;
}
export interface NotificationContent {
  key: string; name: string; description?: string;
  inputParameters: InputParameter[];
  entries: NotificationEntry[];
  links?: { scopeType?: string; definitionKey: string }[];
  [extra: string]: unknown;
}

export interface DecisionMapping { source: string; target: string }
export interface DecisionEntry {
  decisionKey: string; decisionId?: string;
  inputMappings?: DecisionMapping[];
  outputMappings?: DecisionMapping[];
  [extra: string]: unknown;
}
export interface DecisionServiceContent {
  key: string; name: string; description?: string;
  outputDecisions: DecisionEntry[];
  encapsulatedDecisions: DecisionEntry[];
  inputMappings?: DecisionMapping[];
  outputMappings?: DecisionMapping[];
  [extra: string]: unknown;
}

/** Mapping text "source=target; a=b" <-> DecisionMapping[]. */
export function mappingsToText(mappings?: DecisionMapping[]): string {
  return (mappings ?? []).map((m) => `${m.source}=${m.target}`).join('; ');
}
export function textToMappings(text: string): DecisionMapping[] {
  return text.split(';').map((part) => part.trim()).filter(Boolean)
    .flatMap((part) => {
      const eq = part.indexOf('=');
      if (eq < 0) return [];
      const source = part.slice(0, eq).trim();
      const target = part.slice(eq + 1).trim();
      return source && target ? [{ source, target }] : [];
    });
}

/** Widget render kind cho dashboard component instance. */
export function componentRenderKind(type?: string):
  'kpi' | 'bar' | 'pie' | 'line' | 'table' {
  switch (type) {
    case 'pieChart': return 'pie';
    case 'lineChart': return 'line';
    case 'barChart': return 'bar';
    case 'table': return 'table';
    default: return 'kpi';
  }
}

// --- Model types đợt 3 (user/businessApi/test) ---
// user/businessApi observed demo 2026-12-19; test = test-set model
// (demo stores test sets per model, no "test" ModelType).

export interface UserContent {
  key: string; name: string; description?: string;
  initialState?: string; initialSubState?: string;
  initialUserType?: string; initialUserSubType?: string;
  icon?: string;
  forms?: { action: string; form: { key: string } }[];
  memberGroups?: string[]; lookupGroups?: string[];
  dynamicLookupVariable?: string;
  allowedFeatures?: string[];
  actionPermissions?: { action: string; permissions: string[] }[];
  actionHandlers?: { action: string; key: string; type: string }[];
  initialValues?: { variable: string; value: unknown }[];
  restAccessibleVariables?: { name: string; values: string[] }[];
  conversationFilters?: string[]; contactFilters?: string[];
  [extra: string]: unknown;
}

export interface BusinessApiParameter {
  name: string; displayName: string; type: string;
  source?: string; required?: boolean;
  target?: { type: string; value: string };
  [extra: string]: unknown;
}
export interface BusinessApiEndpoint {
  key: string; name?: string; path: string; method: string;
  responseStatus: number;
  inputParameters?: BusinessApiParameter[];
  outputParameters?: {
    name: string; displayName: string; type: string;
    source: { type: string; value: string };
    [extra: string]: unknown;
  }[];
  operation: {
    type: string; targetScopeKey: string; targetScopeType: string;
  };
  [extra: string]: unknown;
}
export interface BusinessApiContent {
  key: string; name: string; description?: string;
  endpoints: BusinessApiEndpoint[];
  [extra: string]: unknown;
}
export const BUSINESS_API_OPERATIONS = [
  'startInstance', 'getInstance', 'search', 'executeAction',
] as const;

export interface TestAssertion {
  variable?: string; output?: string; state?: string; task?: string;
  operator: string; expected?: unknown; expectedTo?: unknown;
  [extra: string]: unknown;
}
export interface TestCase {
  key: string; name: string; skip?: boolean; outcome?: string;
  variables?: Record<string, unknown>;
  steps?: { activityId?: string; actions: Record<string, unknown>[] }[];
  assertions?: TestAssertion[];
  [extra: string]: unknown;
}
export interface TestContent {
  key: string; name: string; description?: string;
  targetType: 'bpmn' | 'cmmn' | 'dmn' | 'form';
  targetKey: string;
  tests: TestCase[];
  [extra: string]: unknown;
}
export const ASSERTION_OPERATORS = [
  'equals', 'notEquals', 'contains', 'greaterThan', 'lessThan',
  'between', 'matches', 'exists', 'notExists',
] as const;

/** "a=1; b=x" <-> initialValues (value JSON-parsed when possible). */
export function initialValuesToText(
  values?: { variable: string; value: unknown }[],
): string {
  return (values ?? []).map((entry) =>
    `${entry.variable}=${typeof entry.value === 'string'
      ? entry.value : JSON.stringify(entry.value)}`).join('; ');
}
export function textToInitialValues(
  text: string,
): { variable: string; value: unknown }[] {
  return text.split(';').map((part) => part.trim()).filter(Boolean)
    .flatMap((part) => {
      const eq = part.indexOf('=');
      if (eq < 0) return [];
      const variable = part.slice(0, eq).trim();
      const raw = part.slice(eq + 1).trim();
      let value: unknown = raw;
      try { value = JSON.parse(raw); } catch { /* keep string */ }
      return variable ? [{ variable, value }] : [];
    });
}

// --- Variable extractor (docs shape, plan 2026-12-27) ---
// Hai chế độ: có `path` -> biến ảo tên `to`; không `path` -> trường
// tùy chỉnh `to` phải khai báo trong variableProperties.

export const EXTRACTOR_EXTENDS = [
  'tasks', 'case-instances', 'process-instances', 'work',
] as const;
export type ExtractorExtends = typeof EXTRACTOR_EXTENDS[number];

export const EXTRACTOR_FIELD_TYPES = [
  'string', 'integer', 'long', 'double', 'boolean', 'date',
] as const;

export const EXTRACTOR_ANALYZERS = [
  'keyword', 'whitespace', 'standard',
] as const;

export interface VariableProperty {
  name: string;
  type: string;
  analyzer?: string;
  [extra: string]: unknown;
}

export interface VariableExtractorEntry {
  filter: {
    name: string;
    scopeDefinitionKey?: string | null;
    [extra: string]: unknown;
  };
  path?: string;
  to: string;
  type: string;
  transform?: boolean;
  transformExpression?: string;
  [extra: string]: unknown;
}

export interface VariableExtractorContent {
  key: string; name: string; description?: string; version?: number;
  extends: ExtractorExtends | string;
  variableProperties: VariableProperty[];
  variableExtractors: VariableExtractorEntry[];
  [extra: string]: unknown;
}

export interface ExtractorPreviewResult {
  // Shape thật của BE preview (QA D3):
  // {variables, customFields: {field: {value, analyzer}}, warnings}
  variables?: Record<string, unknown>;
  customFields?: Record<string, {
    value: unknown; analyzer?: string;
  }>;
  warnings?: string[];
  [extra: string]: unknown;
}

/**
 * Chuẩn hoá content khi load (QA D7): variableProperties nhận cả
 * hai shape — mảng [{name,type,analyzer}] (FE) và object-map
 * {field:{type,analyzer}} (docs/BE) — về mảng; entry tắt
 * transform thì bỏ transformExpression khỏi content gửi đi
 * (BE chặn expression khi transform=false).
 */
export function normalizeVariableExtractorContent(
  raw: VariableExtractorContent,
): VariableExtractorContent {
  const properties = raw.variableProperties as unknown;
  let variableProperties: VariableProperty[] = [];
  if (Array.isArray(properties)) {
    variableProperties = properties.map((property) => ({
      ...(property as VariableProperty),
    }));
  } else if (properties && typeof properties === 'object') {
    variableProperties = Object.entries(
      properties as Record<string, Record<string, unknown>>,
    ).map(([name, spec]) => ({
      ...(spec ?? {}),
      name,
      type: typeof spec?.type === 'string' ? spec.type : 'string',
      analyzer: typeof spec?.analyzer === 'string'
        ? spec.analyzer : undefined,
    }));
  }
  const variableExtractors = (raw.variableExtractors ?? [])
    .map((entry) => {
      const next = { ...entry };
      if (!next.transform) {
        delete next.transformExpression;
      }
      return next;
    });
  return { ...raw, variableProperties, variableExtractors };
}

/** Mã lỗi validation client nhẹ; server vẫn là nguồn sự thật. */
export type ExtractorIssue =
  | 'fieldRequired' | 'variableRequired' | 'toRequired'
  | 'toNotDeclared';

export function validateVariableExtractor(
  rawContent: VariableExtractorContent,
): ExtractorIssue[] {
  const content = normalizeVariableExtractorContent(rawContent);
  const issues: ExtractorIssue[] = [];
  const fields = (content.variableProperties ?? [])
    .map((property) => property.name?.trim() ?? '');
  if (fields.some((field) => !field)) {
    issues.push('fieldRequired');
  }
  for (const entry of content.variableExtractors ?? []) {
    if (!entry.filter?.name?.trim()
      && !issues.includes('variableRequired')) {
      issues.push('variableRequired');
    }
    if (!entry.to?.trim()) {
      if (!issues.includes('toRequired')) issues.push('toRequired');
    } else if (!entry.path?.trim() && !fields.includes(entry.to.trim())
      && !issues.includes('toNotDeclared')) {
      issues.push('toNotDeclared');
    }
  }
  return issues;
}
