// Model types đợt 1 (action/query/security/sequence) — pure logic.
// Schema theo demo observed 2026-12-18; editor UI inferred/own-decision.

export type ModelType1 = 'action' | 'query' | 'security' | 'sequence';

export interface ActionContent {
  key: string; name: string; botKey: string;
  signalName?: string; form?: { key: string }; icon?: string;
  ignoreConfirmationMessage: boolean; config?: Record<string, unknown>;
  global?: boolean; scopeType?: string; channels?: string[];
  mappedTypes?: string[]; mappedSubTypes?: string[];
  mappedStates?: string[]; mappedSubStates?: string[];
  permissionGroups?: string[]; permissionUserIdentityLinkTypes?: string[];
  description?: string;
  [extra: string]: unknown;
}

export interface QueryParameter { type: string; index: number; mandatory?: boolean }
export interface QueryContent {
  key: string; name: string; type: string; subType: string;
  sourceIndex: string;
  parameters: Record<string, QueryParameter>;
  sortParameters?: Record<string, unknown>;
  templateFilter: string;
  [extra: string]: unknown;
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
  max?: number | null; cycle: boolean;
  format: { digits?: number | null; prefix?: string | null };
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
): ActionContent | QueryContent | SecurityContent | SequenceContent {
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
        templateFilter: '{\n  "bool": {\n    "must": [\n'
          + '      { "match_all": {} }\n    ]\n  }\n}',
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
  }
}

/** Preview chuỗi sequence đã format (khớp backend prefix + zero-pad). */
export function formatSequenceValue(
  value: number, prefix?: string | null, digits?: number | null,
): string {
  const raw = String(Math.trunc(value));
  const padded = digits && digits > raw.length
    ? raw.padStart(digits, '0') : raw;
  return `${prefix ?? ''}${padded}`;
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
