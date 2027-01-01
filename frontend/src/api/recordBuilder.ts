import { fetchWithTimeout } from './http';
import { t as tr } from '../i18n';
import { csrfHeaders } from './identitySession';
import { sanitizeApiErrorMessage } from './errorSanitize';
import { ApiError, normalizeTenantId, type Identity } from './types';

/**
 * Client builder bản ghi (core generic GĐ6 đội A, hợp đồng §3.1/§3.2).
 * Builder chỉ là bề mặt soạn của API đã đóng băng GĐ1/GĐ2/GĐ5:
 * không endpoint ghi builder riêng, mọi draft đi qua đúng
 * validator + publish + cổng phân quyền phía server.
 */

export type DefinitionStatus = 'DRAFT' | 'PUBLISHED' | 'RETIRED';
export type FieldKind = 'SCALAR' | 'REFERENCE' | 'CHILD_COLLECTION' | 'RELATION';

export interface ExpressionSource {
  source: string;
  astJson?: string | null;
  version?: number;
  legacy?: boolean;
}

export interface RecordFieldDef {
  name: string;
  typeRef: string | null;
  kind: FieldKind;
  required: boolean;
  unique: boolean;
  indexed: boolean;
  searchable: boolean;
  aggregatable: boolean;
  defaultExpression: ExpressionSource | null;
  computedExpression: ExpressionSource | null;
  pattern: string | null;
  minValue: string | null;
  maxValue: string | null;
  requiredWhen: ExpressionSource | null;
  reference: { targetTypeKey: string; onDelete: string | null } | null;
  child: { childTypeKey: string; orderBy: string | null } | null;
  labels: Record<string, string>;
  order: number | null;
  projectable: boolean;
  sensitive: boolean;
  movement: {
    scale: number | null;
    minBalance: string | null;
    maxBalance: string | null;
    guard: string | null;
    guardMessage: string | null;
    allowGuardOverride: string | null;
    reversalGuard: string | null;
  } | null;
  rollup: {
    sourceKind: string;
    sourceTypeKey: string | null;
    referenceField: string | null;
    childField: string | null;
    relationKey: string | null;
    function: string;
    sourceField: string | null;
    filter: string | null;
    scale: number | null;
  } | null;
}

export interface StateTransitionDef {
  name: string;
  fromStatuses: string[];
  toStatus: string;
  guardExpression: string | null;
  labels: Record<string, string>;
  callerGroups: string[];
  /** Chỉ chiếm qua hành động khai báo, không gọi transition trực tiếp. */
  actionOnly?: boolean | null;
}

export interface RecordConstraintDef {
  name: string;
  kind: 'expression' | 'noOverlap' | 'uniqueWhen' | string;
  expression: string | null;
  groupFields: string[];
  startField: string | null;
  endField: string | null;
  statuses: string[];
  messages: Record<string, string>;
}

export interface RecordTypeDefinition {
  tenantId: string | null;
  typeKey: string;
  version: number;
  status: DefinitionStatus;
  dictionaryKey: string | null;
  fields: RecordFieldDef[];
  allowedGroups: string[];
  initialStatus: string | null;
  contentHash: string | null;
  labels: Record<string, string>;
  transitions: StateTransitionDef[];
  constraints?: RecordConstraintDef[];
  lockedStatuses?: string[];
}

export interface DefinitionIssue {
  severity: 'ERROR' | 'WARNING';
  field: string | null;
  errorCode: string;
  message: string;
}

export interface TypeValidation {
  issues: DefinitionIssue[];
  compatibility: {
    compatible: boolean;
    additiveChanges: string[];
    breakingChanges: string[];
    warnings: string[];
    instanceCount: number;
  };
}

export type ActionStep = Record<string, unknown> & {
  kind: string;
  stepId: string;
  when?: string | null;
};

export interface RecordActionDraft {
  tenantId?: string | null;
  actionKey: string;
  version: number;
  status: DefinitionStatus;
  labels: Record<string, string>;
  callerGroups: string[];
  targetTypeKey: string | null;
  inputs: { name: string; required: boolean }[];
  steps: ActionStep[];
  contentHash: string | null;
  sod: { notCreator: boolean; notLastModifier: boolean } | null;
}

export interface ActionValidation {
  publishable: boolean;
  issues: string[];
}

export interface ActionRunResult {
  executionId: string;
  actionKey: string;
  actionVersion: number;
  status: string;
  replayed: boolean;
  dryRun: boolean;
  transitions: { typeKey: string; id: string; fromStatus: string | null; toStatus: string | null }[];
  created: { typeKey: string; id: string }[];
  updated: { typeKey: string; id: string }[];
  deleted: { typeKey: string; id: string }[];
  trace: { stepId: string; kind: string; outcome: string }[];
}

/** Grant đúng hình dạng HTTP chính sách GĐ5 (controller đóng băng). */
export interface PolicyGrant {
  subject: { kind: string; key: string };
  typeKey: string;
  operations: string[];
  rowPredicate?: string | null;
  fields?: { default: string; overrides: Record<string, string> } | null;
  actions?: string[];
}

export interface PolicySummary {
  policyKey: string;
  version: number;
  status: string;
  contentHash: string | null;
  grantCount: number;
  enforced?: boolean;
  warning?: string;
  grants?: PolicyGrant[];
  updatedBy?: string | null;
  updatedAt?: string | null;
}

export interface PolicySimulateResult {
  typeKey: string;
  operation: string;
  allowed: boolean;
  admin: boolean;
  policyVersion?: number | null;
  readableFields: string[];
  hiddenFields: string[];
  grants: unknown[];
}

export interface RecordView {
  id: string;
  tenantId: string;
  typeKey: string;
  typeVersion: number;
  parentId: string | null;
  lineNo: number | null;
  businessKey: string | null;
  externalId: string | null;
  status: string;
  data: Record<string, unknown>;
  rowVersion: number;
  createdAt: string;
  createdBy: string;
  updatedAt: string;
  updatedBy: string;
  deletedAt: string | null;
}

export interface RecordPage {
  items: RecordView[];
  nextCursor: string | null;
  totalCount: number;
}

export interface DirectoryItem {
  id: string;
  label: string;
  kind?: string;
  email?: string;
  orgUnitCode?: string | null;
  orgUnitName?: string | null;
  positions?: string[];
  active?: boolean;
  groups?: string[];
  roles?: string[];
}

export interface DictionarySummary {
  key: string;
  name?: string | null;
  types: {
    name: string;
    kind: string;
    enumValues?: string[] | null;
    labels?: Record<string, string> | null;
  }[];
}

async function request<T>(
  identity: Identity,
  path: string,
  init: RequestInit = {},
  extraHeaders: Record<string, string> = {},
): Promise<T> {
  const headers: Record<string, string> = {
    'X-Tenant': normalizeTenantId(identity.tenant),
    'X-User': identity.user || 'anonymous',
    ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
    ...csrfHeaders(),
    ...extraHeaders,
    ...(init.body ? { 'Content-Type': 'application/json' } : {}),
  };
  let response: Response;
  try {
    response = await fetchWithTimeout(path, { ...init, headers, credentials: 'same-origin' });
  } catch {
    throw new ApiError('NETWORK_ERROR', tr('common.cannotConnectToTheBackendCheckThe'), 0);
  }
  if (response.status === 204) return undefined as T;
  const text = await response.text();
  let body: unknown = null;
  try {
    body = text ? JSON.parse(text) : null;
  } catch {
    body = text;
  }
  if (!response.ok) {
    const record = body && typeof body === 'object'
      ? body as { errorCode?: unknown; message?: unknown; details?: unknown }
      : {};
    const errorCode = typeof record.errorCode === 'string'
      ? record.errorCode : `HTTP_${response.status}`;
    const rawMessage = typeof record.message === 'string' ? record.message : text;
    const details = Array.isArray(record.details)
      ? record.details.filter((d): d is string => typeof d === 'string')
      : [];
    const message = sanitizeApiErrorMessage(rawMessage, response.status);
    throw new ApiError(
      errorCode,
      details.length ? `${message}\n${details.join('\n')}` : message,
      response.status,
    );
  }
  return body as T;
}

const enc = encodeURIComponent;
const post = (body?: unknown): RequestInit => ({
  method: 'POST',
  ...(body === undefined ? {} : { body: JSON.stringify(body) }),
});
const put = (body: unknown): RequestInit => ({
  method: 'PUT',
  body: JSON.stringify(body),
});

export const recordBuilderApi = {
  // ---- Loại bản ghi (GĐ1) ----
  listTypes: (identity: Identity) =>
    request<RecordTypeDefinition[]>(identity, '/api/records/definitions'),
  getType: (identity: Identity, typeKey: string) =>
    request<RecordTypeDefinition>(identity, `/api/records/definitions/${enc(typeKey)}`),
  createTypeDraft: (identity: Identity, definition: RecordTypeDefinition) =>
    request<RecordTypeDefinition>(identity, '/api/records/definitions', post(definition)),
  saveTypeDraft: (identity: Identity, definition: RecordTypeDefinition) =>
    request<RecordTypeDefinition>(
      identity, `/api/records/definitions/${enc(definition.typeKey)}`, put(definition)),
  validateType: (identity: Identity, typeKey: string) =>
    request<TypeValidation>(
      identity, `/api/records/definitions/${enc(typeKey)}/validate`, post()),
  publishType: (identity: Identity, typeKey: string) =>
    request<RecordTypeDefinition>(
      identity, `/api/records/definitions/${enc(typeKey)}/publish`, post()),
  typeVersions: (identity: Identity, typeKey: string) =>
    request<RecordTypeDefinition[]>(
      identity, `/api/records/definitions/${enc(typeKey)}/versions`),

  // ---- Hành động (GĐ2) ----
  listActions: (identity: Identity) =>
    request<RecordActionDraft[]>(identity, '/api/record-actions/definitions'),
  getAction: (identity: Identity, actionKey: string) =>
    request<RecordActionDraft>(
      identity, `/api/record-actions/definitions/${enc(actionKey)}`),
  createActionDraft: (identity: Identity, definition: RecordActionDraft) =>
    request<RecordActionDraft>(identity, '/api/record-actions/definitions', post(definition)),
  saveActionDraft: (identity: Identity, definition: RecordActionDraft) =>
    request<RecordActionDraft>(
      identity, `/api/record-actions/definitions/${enc(definition.actionKey)}`,
      put(definition)),
  validateAction: (identity: Identity, actionKey: string) =>
    request<ActionValidation>(
      identity, `/api/record-actions/definitions/${enc(actionKey)}/validate`, post()),
  publishAction: (identity: Identity, actionKey: string) =>
    request<RecordActionDraft>(
      identity, `/api/record-actions/definitions/${enc(actionKey)}/publish`, post()),
  retireAction: (identity: Identity, actionKey: string) =>
    request<unknown>(
      identity, `/api/record-actions/definitions/${enc(actionKey)}/retire`, post()),
  actionVersions: (identity: Identity, actionKey: string) =>
    request<RecordActionDraft[]>(
      identity, `/api/record-actions/definitions/${enc(actionKey)}/versions`),
  availableActions: (identity: Identity, targetTypeKey: string) =>
    request<RecordActionDraft[]>(
      identity, `/api/record-actions/available?targetTypeKey=${enc(targetTypeKey)}`),
  dryRunAction: (
    identity: Identity, actionKey: string,
    body: { targetId?: string; expectedRowVersion?: number; input?: Record<string, unknown> },
  ) => request<ActionRunResult>(
    identity, `/api/record-actions/${enc(actionKey)}/dry-run`, post(body)),
  executeAction: (
    identity: Identity, actionKey: string,
    body: { targetId?: string; expectedRowVersion?: number; input?: Record<string, unknown> },
    idempotencyKey: string = crypto.randomUUID(),
  ) => request<ActionRunResult>(
    identity, `/api/record-actions/${enc(actionKey)}/execute`, post(body),
    { 'Idempotency-Key': idempotencyKey }),

  // ---- Chính sách phân quyền (GĐ5) ----
  listPolicies: (identity: Identity) =>
    request<PolicySummary[]>(identity, '/api/records/data-access-policies'),
  getPolicy: (identity: Identity, policyKey: string) =>
    request<PolicySummary>(
      identity, `/api/records/data-access-policies/${enc(policyKey)}`),
  savePolicyDraft: (identity: Identity, policyKey: string, grants: PolicyGrant[]) =>
    request<PolicySummary>(
      identity, `/api/records/data-access-policies/${enc(policyKey)}/draft`,
      put({ grants })),
  publishPolicy: (identity: Identity, policyKey: string) =>
    request<PolicySummary>(
      identity, `/api/records/data-access-policies/${enc(policyKey)}/publish`, post()),
  retirePolicy: (identity: Identity, policyKey: string) =>
    request<unknown>(
      identity, `/api/records/data-access-policies/${enc(policyKey)}/retire`, post()),
  simulatePolicy: (
    identity: Identity,
    body: { userId: string; groups: string[]; typeKey: string; operation: string },
  ) => request<PolicySimulateResult>(
    identity, '/api/records/data-access-policies/simulate', post(body)),

  // ---- Bản ghi (màn người dùng cuối, qua cổng GĐ5) ----
  queryRecords: (
    identity: Identity, typeKey: string,
    body: {
      filter?: unknown;
      sort?: { field: string; ascending: boolean }[];
      cursor?: string | null;
      limit?: number;
      offset?: number;
    },
  ) => request<RecordPage>(identity, `/api/records/${enc(typeKey)}/query`, post(body)),
  getRecord: (identity: Identity, typeKey: string, id: string) =>
    request<RecordView>(identity, `/api/records/${enc(typeKey)}/instances/${enc(id)}`),
  createRecord: (
    identity: Identity, typeKey: string,
    body: { data: Record<string, unknown>; parentId?: string; businessKey?: string },
  ) => request<RecordView>(
    identity, `/api/records/${enc(typeKey)}/instances`, post(body)),
  updateRecord: (
    identity: Identity, typeKey: string, id: string,
    body: { rowVersion: number; data: Record<string, unknown> },
  ) => request<RecordView>(
    identity, `/api/records/${enc(typeKey)}/instances/${enc(id)}`, put(body)),
  deleteRecord: (identity: Identity, typeKey: string, id: string, rowVersion: number) =>
    request<unknown>(identity, `/api/records/${enc(typeKey)}/instances/${enc(id)}`, {
      method: 'DELETE',
      body: JSON.stringify({ rowVersion }),
    }),
  transitionRecord: (
    identity: Identity, typeKey: string, id: string, name: string, rowVersion: number,
  ) => request<RecordView>(
    identity,
    `/api/records/${enc(typeKey)}/instances/${enc(id)}/transitions/${enc(name)}`,
    post({ rowVersion })),
  recordChildren: (identity: Identity, typeKey: string, id: string, childField: string) =>
    request<RecordPage>(
      identity,
      `/api/records/${enc(typeKey)}/instances/${enc(id)}/children/${enc(childField)}?limit=200`),
  recordRelations: (identity: Identity, typeKey: string, id: string, relationKey: string) =>
    request<string[]>(
      identity,
      `/api/records/${enc(typeKey)}/instances/${enc(id)}/relations/${enc(relationKey)}`),
  recordHistory: (identity: Identity, typeKey: string, id: string,
    limit = 100) =>
    request<Record<string, unknown>[]>(
      identity, `/api/records/${enc(typeKey)}/instances/${enc(id)}/history?limit=${Math.max(1, Math.min(500, limit))}`),
  recordBalances: (identity: Identity, typeKey: string, id: string) =>
    request<Record<string, unknown>[]>(
      identity, `/api/records/${enc(typeKey)}/instances/${enc(id)}/balances`),

  // ---- Danh bạ chủ thể + từ điển kiểu (chọn, không gõ mã) ----
  directoryUsers: async (identity: Identity, q = ''): Promise<DirectoryItem[]> => {
    const body = await request<{ items?: Record<string, unknown>[] }>(
      identity, `/api/identity/users?size=200${q ? `&q=${enc(q)}` : ''}`);
    return (body.items ?? []).map((item) => ({
      id: String(item.id ?? ''),
      label: String(item.label ?? item.id ?? ''),
      email: typeof item.email === 'string' ? item.email : undefined,
      orgUnitCode: (item.orgUnitCode as string | null) ?? null,
      orgUnitName: (item.orgUnitName as string | null) ?? null,
      positions: Array.isArray(item.positions) ? item.positions.map(String) : [],
      active: item.active !== false,
      groups: Array.isArray(item.groups) ? item.groups.map(String) : [],
      roles: Array.isArray(item.roles) ? item.roles.map(String) : [],
    })).filter((item) => item.id);
  },
  directoryGroups: async (identity: Identity, q = ''): Promise<DirectoryItem[]> => {
    const body = await request<{ items?: Record<string, unknown>[] }>(
      identity, `/api/identity/groups?size=200${q ? `&q=${enc(q)}` : ''}`);
    return (body.items ?? []).map((item) => ({
      id: String(item.id ?? ''),
      label: String(item.label ?? item.id ?? ''),
      kind: typeof item.kind === 'string' ? item.kind : undefined,
    })).filter((item) => item.id);
  },
  orgUnits: async (identity: Identity): Promise<DirectoryItem[]> => {
    const body = await request<Record<string, unknown>[]>(
      identity, '/api/org/units');
    return (Array.isArray(body) ? body : []).map((item) => ({
      id: String(item.code ?? item.id ?? ''),
      label: String(item.name ?? item.code ?? item.id ?? ''),
    })).filter((item) => item.id);
  },
  dictionaries: (identity: Identity) =>
    request<DictionarySummary[]>(identity, '/api/data-dictionary/definitions'),
};
