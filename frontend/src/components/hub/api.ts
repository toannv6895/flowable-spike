import { Identity } from '../../api/types';
import { fetchBlob, requestJson } from '../../formspike/api';
import type { HubEnvironment, HubRole } from './rbacLogic';

export type { HubEnvironment, HubRole } from './rbacLogic';

// Client Hub phase 1 (contract: docs/hub-status.md). Mọi endpoint
// /api/hub/** gate access-hub/admin ở backend.

export interface HubPage<T> {
  items: T[];
  total: number;
  page: number;
  perPage: number;
}

export interface HubInstance {
  id: string;
  type: 'case' | 'process' | 'task';
  name?: string | null;
  definitionKey?: string | null;
  definitionName?: string | null;
  definitionId?: string | null;
  definitionVersion?: number | null;
  businessKey?: string | null;
  businessStatus?: string | null;
  state?: string | null;
  status?: string | null;
  assignee?: string | null;
  startedBy?: string | null;
  startTime?: string | null;
  endTime?: string | null;
  dueDate?: string | null;
  parentId?: string | null;
  scopeType?: string | null;
  tenantId?: string;
}

export interface HubActivity {
  id: string;
  name?: string | null;
  elementId?: string | null;
  type?: string | null;
  state?: string | null;
  stage?: boolean;
  assignee?: string | null;
  startTime?: string | null;
  endTime?: string | null;
}

export interface HubDocument {
  id: string;
  name: string;
  mimeType?: string | null;
  size?: number;
  version?: number;
  scopeType?: string | null;
  createdBy?: string | null;
  createdAt?: string | null;
}

export interface HubInstanceDetail extends HubInstance {
  variables?: Record<string, unknown>;
  // Names capped for display: not inline-editable (adv-1).
  truncatedVariables?: string[];
  // Optimistic-concurrency token per variable (adv-3): echo the
  // token read here back as expectedVersion on write.
  variableVersions?: Record<string, string>;
  currentActivities?: string[];
  activities?: HubActivity[];
  history?: HubActivity[];
  tasks?: HubInstance[];
  documents?: HubDocument[];
  canSuspend?: boolean;
}

export interface HubJob {
  id: string;
  kind: string;
  engine: string;
  jobType?: string | null;
  handlerType?: string | null;
  elementId?: string | null;
  elementName?: string | null;
  processInstanceId?: string | null;
  scopeId?: string | null;
  scopeType?: string | null;
  retries?: number;
  exceptionMessage?: string | null;
  dueDate?: string | null;
  createTime?: string | null;
  tenantId?: string;
  stacktrace?: string | null;
  lockOwner?: string | null;
  lockExpirationTime?: string | null;
}

export interface HubDefinition {
  id: string;
  key: string;
  name?: string | null;
  version: number;
  resourceName?: string | null;
  suspended?: boolean;
}

export interface HubDeployment {
  id: string;
  engine: string;
  name?: string | null;
  key?: string | null;
  category?: string | null;
  tenantId?: string;
  deploymentTime?: string | null;
  definitions?: HubDefinition[];
  resources?: string[];
  runningInstances?: number;
}

export interface HubContentItem {
  id: string;
  name: string;
  mimeType?: string | null;
  size?: number;
  folder?: boolean;
  scopeType?: string | null;
  scopeId?: string | null;
  definitionId?: string | null;
  version?: number;
  createdBy?: string | null;
  createdAt?: string | null;
  lastModifiedAt?: string | null;
  description?: string | null;
  origin?: string | null;
  versions?: HubContentItem[];
  renditions?: {
    id: string; kind: string; mimeType?: string; size?: number;
    createdAt?: string | null;
  }[];
  previewAvailable?: boolean;
  pdfAvailable?: boolean;
}

export interface HubOverview {
  tenantId: string;
  // Areas the caller may not read are absent (least privilege).
  instances?: { cases: number; processes: number; tasks: number };
  jobs?: Record<string, number>;
  deployments?: number;
  contentItems?: number;
  index?: HubIndexStatus;
}

export interface HubIndexStatus {
  tenantId?: string;
  total: number;
  byType?: Record<string, number>;
  byStatus?: Record<string, number>;
  contentItems?: number;
  rebuildMode?: string;
  lastRebuild?: {
    id: string; status: string;
    indexed?: { case?: number; process?: number; task?: number; total?: number };
    error?: string | null; startedAt?: string | null;
    finishedAt?: string | null;
  } | null;
}

export interface HubIdentity {
  tenantId: string;
  tenants: { id: string; label: string }[];
  users: {
    id: string; label?: string; email?: string; groups?: string[];
    active?: boolean; source?: string;
  }[];
  groups: { id: string; label?: string; kind?: string; source?: string }[];
}

export interface HubAuditItem {
  id: number;
  createdAt?: string;
  category: string;
  action: string;
  actor?: string | null;
  resourceType?: string | null;
  resourceId?: string | null;
  outcome: string;
  detail?: string | null;
}

// --- Hub security (design đóng băng 2026-12-24 §3.3/§5) ----------
// Bí mật tenant: API thật, write-only (metadata, không giá trị).
// OAuth client registry: GET/PUT/DELETE /api/hub/oauth-clients[/{key}],
// metadata không chứa secret value; expectedVersion khi update,
// lệch version 409. Backend chưa hợp nhất thì 404 -> UI "Chờ API".

export interface HubSecretMeta {
  name: string;
  reference: string;
  version: number;
  createdBy?: string | null;
  updatedBy?: string | null;
  createdAt?: string | null;
  updatedAt?: string | null;
}

export interface HubOAuthClient {
  clientKey: string;
  displayName?: string | null;
  tokenUrl: string;
  tokenExchangeUrl?: string | null;
  clientId: string;
  clientSecretRef: string;
  authMethod: string;
  scope?: string | null;
  audience?: string | null;
  allowedPropagationModes?: string[];
  status: string;
  version: number;
  createdBy?: string | null;
  updatedBy?: string | null;
  createdAt?: string | null;
  updatedAt?: string | null;
  revocationUrl?: string | null;
  tokenRevocation?: {
    pending: number; revoked: number; unsupported: number;
  };
}

export interface HubOAuthClientDraft {
  displayName?: string;
  tokenUrl: string;
  tokenExchangeUrl?: string;
  clientId: string;
  clientSecretRef: string;
  authMethod: string;
  scope?: string;
  audience?: string;
  allowedPropagationModes: string[];
  status: string;
  expectedVersion?: number;
  revocationUrl?: string;
}

export interface HubMigrationValidate {
  valid: boolean;
  alreadyMigrated?: boolean;
  errors?: { code?: string; message?: string }[];
  from?: { definitionVersion?: number };
  to?: { definitionVersion?: number };
}

/** List chịu cả {items:[...]} lẫn mảng trần. */
export function hubItems<T>(body: unknown): T[] {
  if (Array.isArray(body)) return body as T[];
  if (body && typeof body === 'object'
      && Array.isArray((body as { items?: unknown }).items)) {
    return (body as { items: T[] }).items;
  }
  return [];
}

function qs(params: Record<string, string | number | boolean | undefined>):
    string {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null && String(value).trim() !== '') {
      search.set(key, String(value));
    }
  }
  const text = search.toString();
  return text ? `?${text}` : '';
}

const enc = encodeURIComponent;

export interface HubAppLog {
  timestamp?: string | null;
  level?: string | null;
  logger?: string | null;
  message?: string | null;
  thread?: string | null;
  tenantId?: string | null;
  correlationId?: string | null;
}

export interface HubAppLogResult {
  items: HubAppLog[];
  source: string;
  degraded: boolean;
  hasMore: boolean;
  capture?: { captureActive?: boolean; buffered?: number;
    dropped?: number; ingested?: number };
}

export const hubApi = {
  overview: (identity: Identity) =>
    requestJson<HubOverview>(identity, '/api/hub/overview'),

  listInstances: (identity: Identity, params: {
    type?: string; status?: string; definitionKey?: string; q?: string;
    from?: string; to?: string; page?: number; perPage?: number;
  }) => requestJson<HubPage<HubInstance>>(
    identity, `/api/hub/instances${qs({ ...params })}`),

  instanceDetail: (identity: Identity, type: string, id: string) =>
    requestJson<HubInstanceDetail>(
      identity, `/api/hub/instances/${enc(type)}/${enc(id)}`),

  instanceAction: (identity: Identity, type: string, id: string,
    action: string, reason?: string) =>
    requestJson<{ id: string; action: string; status: string }>(
      identity, `/api/hub/instances/${enc(type)}/${enc(id)}/actions`,
      { method: 'POST', body: JSON.stringify({ action, reason }) }),

  instanceVariable: (identity: Identity, type: string, id: string,
    body: { action: 'set' | 'delete'; name: string; value?: unknown;
      expectedVersion?: string }) =>
    requestJson<HubInstanceDetail>(
      identity, `/api/hub/instances/${enc(type)}/${enc(id)}/variables`,
      { method: 'POST', body: JSON.stringify(body) }),

  instancesBulk: (identity: Identity, action: string,
    items: { type: string; id: string }[], reason?: string) =>
    requestJson<{ action: string; succeeded: number; failed: number }>(
      identity, '/api/hub/instances/bulk',
      { method: 'POST', body: JSON.stringify({ action, items, reason }) }),

  instanceVariableFull: (identity: Identity, type: string, id: string,
    name: string) =>
    requestJson<{ name: string; value: unknown; masked?: boolean;
      length?: number }>(
      identity,
      `/api/hub/instances/${enc(type)}/${enc(id)}/variables/${enc(name)}`),

  jobsBulk: (identity: Identity, action: string,
    items: { engine: string; kind: string; id: string }[],
    reason?: string) =>
    requestJson<{ action: string; succeeded: number; failed: number }>(
      identity, '/api/hub/jobs/bulk',
      { method: 'POST', body: JSON.stringify({ action, items, reason }) }),

  listJobs: (identity: Identity, params: {
    kind?: string; engine?: string; q?: string; onlyException?: boolean;
    page?: number; perPage?: number;
  }) => requestJson<HubPage<HubJob> & { counts?: Record<string, number> }>(
    identity, `/api/hub/jobs${qs({ ...params })}`),

  jobDetail: (identity: Identity, engine: string, kind: string, id: string) =>
    requestJson<HubJob>(
      identity, `/api/hub/jobs/${enc(engine)}/${enc(kind)}/${enc(id)}`),

  jobAction: (identity: Identity, engine: string, kind: string, id: string,
    body: { action: string; retries?: number; executeNow?: boolean;
      dueDate?: string; reason?: string }) =>
    requestJson<{ id: string; action: string; kind: string }>(
      identity, `/api/hub/jobs/${enc(engine)}/${enc(kind)}/${enc(id)}/actions`,
      { method: 'POST', body: JSON.stringify(body) }),

  listDeployments: (identity: Identity, params: {
    engine?: string; q?: string; page?: number; perPage?: number;
  }) => requestJson<HubPage<HubDeployment>>(
    identity, `/api/hub/deployments${qs({ ...params })}`),

  deploymentDetail: (identity: Identity, engine: string, id: string) =>
    requestJson<HubDeployment>(
      identity, `/api/hub/deployments/${enc(engine)}/${enc(id)}`),

  deploymentResource: (identity: Identity, engine: string, id: string,
    name?: string) =>
    requestJson<{ name: string; content: string }>(
      identity,
      `/api/hub/deployments/${enc(engine)}/${enc(id)}/resource${qs({ name })}`),

  deploymentDelete: (identity: Identity, engine: string, id: string,
    cascade: boolean, reason?: string) =>
    requestJson<{ id: string; deleted: boolean }>(
      identity, `/api/hub/deployments/${enc(engine)}/${enc(id)}/delete`,
      { method: 'POST', body: JSON.stringify({ cascade, reason }) }),

  definitionAction: (identity: Identity, id: string, action: string) =>
    requestJson<{ id: string; suspended: boolean }>(
      identity, `/api/hub/definitions/${enc(id)}/actions`,
      { method: 'POST', body: JSON.stringify({ action }) }),

  listContent: (identity: Identity, params: {
    q?: string; scopeType?: string; mimeType?: string;
    page?: number; perPage?: number;
  }) => requestJson<HubPage<HubContentItem>>(
    identity, `/api/hub/content-items${qs({ ...params })}`),

  contentDetail: (identity: Identity, id: string) =>
    requestJson<HubContentItem>(identity, `/api/hub/content-items/${enc(id)}`),

  contentDownload: (identity: Identity, id: string) =>
    fetchBlob(identity, `/api/hub/content-items/${enc(id)}/download`),

  contentPreviewUrl: (id: string, kind = 'thumbnail') =>
    `/api/hub/content-items/${enc(id)}/preview?kind=${enc(kind)}`,

  contentDelete: (identity: Identity, id: string, reason?: string) =>
    requestJson<{ id: string; deleted: boolean }>(
      identity, `/api/hub/content-items/${enc(id)}/delete`,
      { method: 'POST', body: JSON.stringify({ reason }) }),

  indexStatus: (identity: Identity) =>
    requestJson<HubIndexStatus>(identity, '/api/hub/indexes'),

  indexRebuild: (identity: Identity) =>
    requestJson<{ id: string; status: string;
      indexed?: { total?: number } }>(
      identity, '/api/hub/indexes/rebuild', { method: 'POST' }),

  identity: (identity: Identity) =>
    requestJson<HubIdentity>(identity, '/api/hub/identity'),

  appLogs: (identity: Identity, params: {
    level?: string; logger?: string; q?: string;
    correlationId?: string; from?: string; to?: string;
    limit?: number; offset?: number;
  }) => requestJson<HubAppLogResult>(
    identity, `/api/hub/app-logs${qs({ ...params })}`),

  audit: (identity: Identity, params: {
    category?: string; action?: string; limit?: number; offset?: number;
  }) => requestJson<{ items: HubAuditItem[]; categories: string[] }>(
    identity, `/api/hub/audit${qs({ ...params })}`),

  indexPurge: (identity: Identity) =>
    requestJson<{ status: string; purgedStale?: number;
      purged?: { variableRows?: number; participantRows?: number;
        dirtyReplayed?: number } }>(
      identity, '/api/hub/indexes/purge', { method: 'POST' }),

  listSecrets: async (identity: Identity) =>
    hubItems<HubSecretMeta>(
      await requestJson<unknown>(identity, '/api/hub/secrets')),

  putSecret: (identity: Identity, name: string, value: string) =>
    requestJson<HubSecretMeta>(
      identity, `/api/hub/secrets/${enc(name)}`,
      { method: 'PUT', body: JSON.stringify({ value }) }),

  deleteSecret: (identity: Identity, name: string) =>
    requestJson<{ name: string; deleted: boolean }>(
      identity, `/api/hub/secrets/${enc(name)}`,
      { method: 'DELETE' }),

  migrationValidate: (identity: Identity, type: string, id: string,
    toDefinitionId: string) =>
    requestJson<HubMigrationValidate>(
      identity,
      `/api/hub/instances/${enc(type)}/${enc(id)}/migration/validate`,
      { method: 'POST', body: JSON.stringify({ toDefinitionId }) }),

  migrationMigrate: (identity: Identity, type: string, id: string,
    toDefinitionId: string, reason?: string) =>
    requestJson<{ alreadyMigrated?: boolean;
      definitionVersion?: number }>(
      identity,
      `/api/hub/instances/${enc(type)}/${enc(id)}/migration`,
      { method: 'POST',
        body: JSON.stringify({ toDefinitionId, reason }) }),

  listOAuthClients: async (identity: Identity) =>
    hubItems<HubOAuthClient>(
      await requestJson<unknown>(identity, '/api/hub/oauth-clients')),

  putOAuthClient: (identity: Identity, key: string,
    body: HubOAuthClientDraft) =>
    requestJson<HubOAuthClient>(
      identity, `/api/hub/oauth-clients/${enc(key)}`,
      { method: 'PUT', body: JSON.stringify(body) }),

  deleteOAuthClient: (identity: Identity, key: string) =>
    requestJson<{ clientKey: string; deleted: boolean }>(
      identity, `/api/hub/oauth-clients/${enc(key)}`,
      { method: 'DELETE' }),

  // --- RBAC vai trò + Môi trường (contract:
  // docs/hub-rbac-environment-contract.md). Backend chưa hợp nhất
  // thì 404/503 -> UI dữ liệu mẫu có nhãn, không lỗi thô.
  // PUT mang expectedVersion trong body (version của bản đã đọc),
  // lệch version backend trả 409.
  listRoles: async (identity: Identity) =>
    hubItems<HubRole>(
      await requestJson<unknown>(identity, '/api/hub/roles')),

  createRole: (identity: Identity, name: string) =>
    requestJson<HubRole>(identity, '/api/hub/roles', {
      method: 'POST', body: JSON.stringify({ name }),
    }),

  updateRole: (identity: Identity, role: HubRole) =>
    requestJson<HubRole>(
      identity, `/api/hub/roles/${enc(role.id)}`, {
        method: 'PUT',
        body: JSON.stringify({
          name: role.name,
          description: role.description ?? null,
          permissions: role.permissions,
          userIds: role.userIds,
          groupIds: role.groupIds,
          expectedVersion: role.version,
        }),
      }),

  deleteRole: (identity: Identity, id: string) =>
    requestJson<{ id: string; deleted: boolean }>(
      identity, `/api/hub/roles/${enc(id)}`, { method: 'DELETE' }),

  getEnvironment: (identity: Identity) =>
    requestJson<HubEnvironment>(identity, '/api/hub/environment'),

  putEnvironment: (identity: Identity, env: HubEnvironment) =>
    requestJson<HubEnvironment>(identity, '/api/hub/environment', {
      method: 'PUT',
      body: JSON.stringify({ ...env, expectedVersion: env.version }),
    }),

  checkSubdomain: (identity: Identity, value: string) =>
    requestJson<{ subdomain: string; available: boolean }>(
      identity,
      `/api/hub/environment/subdomain${qs({ value })}`),

  testEnvironmentSso: (identity: Identity, env: HubEnvironment) =>
    requestJson<{ ok: boolean }>(
      identity, '/api/hub/environment/sso/test', {
        method: 'POST', body: JSON.stringify({ sso: env.sso }),
      }),
};
