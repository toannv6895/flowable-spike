import { Identity } from '../../api/types';
import { fetchBlob, requestJson } from '../../formspike/api';
import {
  normalizePermissionAccess, normalizePermissionChangeResult,
  normalizePermissionPreview, slugRoleKey,
} from './rbacLogic';
import type {
  FeatureRoleChange, FeatureSubjectChange, HubEnvironment,
  HubRole, PermissionAccess, PermissionDef, PermissionPreview,
  RoleVersion,
} from './rbacLogic';

export type {
  HubEnvironment, HubRole, PermissionAccess, PermissionPreview,
} from './rbacLogic';

// Client Hub phase 1 (contract: docs/archive/hub-status.md). Mọi endpoint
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
  /** Có job cập nhật trích xuất đang chờ (status hiện có). */
  extractorStale?: boolean;
  lastRebuild?: {
    id: string; status: string;
    indexed?: { case?: number; process?: number; task?: number; total?: number };
    error?: string | null; startedAt?: string | null;
    finishedAt?: string | null;
  } | null;
}

export interface HubVariableExtractor {
  key: string;
  name: string;
  extends?: string;
  ruleCount: number;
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


// Adapter RBAC/môi trường (integrator 2026-12-24): màn hình UI
// <-> permission registry module:resource:action.
interface RbacGrant {
  permission: string; effect: string;
  scope: { type: string; key: string };
}
interface RbacRoleView {
  roleKey: string; version: number; status: string;
  contentHash?: string | null;
  definition: {
    displayName: string; description?: string | null;
    grants: RbacGrant[];
  };
  createdBy?: string | null; updatedBy?: string | null;
  publishedBy?: string | null;
  createdAt?: string | null; updatedAt?: string | null;
  publishedAt?: string | null;
}
interface RbacAssignment {
  id: number; subjectType: string; subjectId: string;
  scope?: { type: string; key: string };
  expiresAt?: string | null; reason?: string | null;
}
interface RbacPublishApproval {
  id: number; roleKey: string; draftVersion: number;
  requestedBy: string; status: string;
  expiresAt?: string | null; createdAt?: string | null;
}
/** Publish: 200 + RoleView, hoặc 202 + yêu cầu duyệt hai người
 * khi draft chạm permission nhạy cảm (backend lát 2). */
async function publishRole(identity: Identity, key: string):
    Promise<{ view: RbacRoleView | null;
      approval: RbacPublishApproval | null }> {
  const result = await requestJson<RbacRoleView
    & Partial<RbacPublishApproval>>(
    identity, `/api/rbac/roles/${enc(key)}/publish`,
    { method: 'POST' });
  return result.definition
    ? { view: result, approval: null }
    : { view: null, approval: result as RbacPublishApproval };
}
export interface RbacDecision {
  allowed: boolean; permission: string; reason?: string;
  matchedRoleKey?: string | null;
  matchedPermission?: string | null;
  matchedEffect?: string | null;
  explanation?: string[];
}
interface EnvView {
  envKey: string; displayName?: string; hostPrefix?: string;
  baseDomain?: string; host?: string; production?: boolean;
  version?: number; enabled?: boolean;
  clientSecretConfigured?: boolean;
  oidcIssuer?: string | null;
  oidcClientId?: string | null; oidcRedirectUri?: string | null;
  oidcScopes?: string | null; oidcAudience?: string | null;
  roleMapping?: Record<string, string[]>;
  accessGroups?: string[]; adminGroups?: string[];
}
function roleFromView(
  view: RbacRoleView, assignments: RbacAssignment[],
): HubRole {
  return {
    id: view.roleKey,
    name: view.definition.displayName,
    description: view.definition.description ?? null,
    version: view.version,
    status: view.status,
    contentHash: view.contentHash ?? null,
    grants: view.definition.grants ?? [],
    assignments,
    createdBy: view.createdBy ?? null,
    updatedBy: view.updatedBy ?? null,
    publishedBy: view.publishedBy ?? null,
    publishedAt: view.publishedAt ?? null,
    updatedAt: view.updatedAt ?? null,
    userIds: assignments.filter((a) => a.subjectType === 'user')
      .map((a) => a.subjectId),
    groupIds: assignments.filter((a) => a.subjectType === 'group')
      .map((a) => a.subjectId),
  };
}
function envFromView(view?: EnvView): HubEnvironment {
  if (!view) {
    return {
      subdomain: '', domain: null, version: 0,
      sso: { mode: 'off', scopes: 'openid profile email' },
    };
  }
  return {
    subdomain: view.hostPrefix ?? view.envKey,
    displayName: view.displayName ?? null,
    production: view.production ?? false,
    enabled: view.enabled ?? true,
    accessGroups: view.accessGroups ?? [],
    adminGroups: view.adminGroups ?? [],
    domain: view.baseDomain ?? null,
    version: view.version ?? 0,
    sso: {
      mode: view.oidcIssuer ? 'oidc' : 'off',
      issuerUri: view.oidcIssuer ?? null,
      clientId: view.oidcClientId ?? null,
      clientSecretRef: null,
      secretConfigured: view.clientSecretConfigured ?? false,
      scopes: view.oidcScopes ?? 'openid profile email',
      emailDomains: null,
    },
  };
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

  // Endpoint Hub riêng (panel variable-extractors): quyền Hub đọc
  // được, không cần quyền Design. Thiếu quyền -> caller hiện
  // trạng thái trung tính.
  variableExtractors: async (
    identity: Identity,
  ): Promise<HubVariableExtractor[]> => {
    const raw = await requestJson<unknown>(
      identity, '/api/hub/panels/variable-extractors?perPage=100');
    const items = (raw as { items?: unknown[] })?.items;
    if (!Array.isArray(items)) return [];
    return items.flatMap((item) => {
      if (!item || typeof item !== 'object') return [];
      const row = item as Record<string, unknown>;
      const detail = (row.detail ?? {}) as Record<string, unknown>;
      const key = typeof detail.extractorKey === 'string'
        ? detail.extractorKey
        : typeof row.id === 'string' ? row.id : '';
      if (!key) return [];
      return [{
        key,
        name: typeof row.name === 'string' ? row.name : key,
        extends: typeof detail.extends === 'string'
          ? detail.extends : undefined,
        ruleCount: typeof detail.ruleCount === 'number'
          ? detail.ruleCount : 0,
      }];
    });
  },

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

  // --- RBAC vai trò + Môi trường: adapter sang API thật
  // /api/rbac/** (security) và /api/identity/admin/environments
  // (identity). Ma trận màn hình <-> permission registry ở
  // catalog thật; grant deny/scope/wildcard giữ nguyên khi lưu.
  listRoles: async (identity: Identity): Promise<HubRole[]> => {
    const views = await requestJson<RbacRoleView[]>(
      identity, '/api/rbac/roles');
    return Promise.all(views.map(async (view) => {
      const [assignments, versions] = await Promise.all([
        requestJson<RbacAssignment[]>(identity,
          `/api/rbac/roles/${enc(view.roleKey)}/assignments`),
        // Robert L06: versions fetch failure must surface, not
        // silently present draft/view as the published matrix.
        requestJson<RbacRoleView[]>(identity,
          `/api/rbac/roles/${enc(view.roleKey)}/versions`),
      ]);
      // QA D-09: hiển thị bản published (engine theo published),
      // draft chưa phát hành chỉ gắn nhãn, không thay ma trận.
      const published = versions.find(
        (v) => v.status === 'published');
      const draft = versions.find((v) => v.status === 'draft');
      const role = roleFromView(published ?? view, assignments);
      role.draftVersion = draft && published
        ? draft.version : null;
      return role;
    }));
  },

  createRole: async (identity: Identity, name: string) => {
    const key = slugRoleKey(name);
    await requestJson(identity, `/api/rbac/roles/${enc(key)}/draft`, {
      method: 'PUT',
      body: JSON.stringify({
        displayName: name, description: null, grants: [],
        expectedVersion: 0,
      }),
    });
    const { view } = await publishRole(identity, key);
    return roleFromView(view!, []);
  },

  updateRole: async (identity: Identity, role: HubRole,
                     assign?: { reason: string;
                       expiresAt: string }) => {
    await requestJson(
      identity, `/api/rbac/roles/${enc(role.id)}/draft`, {
        method: 'PUT',
        body: JSON.stringify({
          displayName: role.name,
          description: role.description ?? null,
          grants: role.grants ?? [],
          // Chống lost-update phía server (409 khi lệch).
          expectedVersion: role.draftVersion ?? role.version,
        }),
      });
    const { view, approval } = await publishRole(identity, role.id);
    if (!view) {
      // 202: chờ người thứ hai duyệt; chưa đồng bộ gán theo bản
      // chưa hiệu lực.
      return { ...role, pendingApproval: approval };
    }
    const current = await requestJson<RbacAssignment[]>(
      identity, `/api/rbac/roles/${enc(role.id)}/assignments`);
    const wanted = [
      ...role.userIds.map((id) => ({ type: 'user', id })),
      ...role.groupIds.map((id) => ({ type: 'group', id })),
    ];
    for (const item of current) {
      // Chỉ quản lý gán scope tenant ở UI; gán scope hẹp giữ nguyên.
      if ((!item.scope || item.scope.type === 'tenant')
          && !wanted.some((w) => w.type === item.subjectType
          && w.id === item.subjectId)) {
        await requestJson(identity,
          `/api/rbac/roles/${enc(role.id)}/assignments/${item.id}`,
          { method: 'DELETE' });
      }
    }
    for (const item of wanted) {
      if (!current.some((c) => c.subjectType === item.type
          && c.subjectId === item.id)) {
        await requestJson(
          identity, `/api/rbac/roles/${enc(role.id)}/assignments`, {
            method: 'POST',
            body: JSON.stringify({
              subjectType: item.type, subjectId: item.id,
              scope: { type: 'tenant', key: '' },
              // Gán trực tiếp user bắt buộc lý do + hạn (backend
              // lát 2); gán group gửi kèm khi có.
              ...(assign ? { reason: assign.reason,
                expiresAt: assign.expiresAt } : {}),
            }),
          });
      }
    }
    const assignments = await requestJson<RbacAssignment[]>(
      identity, `/api/rbac/roles/${enc(role.id)}/assignments`);
    return roleFromView(view, assignments);
  },

  deleteRole: async (identity: Identity, id: string) => {
    await requestJson(identity, `/api/rbac/roles/${enc(id)}/retire`,
      { method: 'POST' });
    return { id, deleted: true };
  },

  listPermissions: (identity: Identity) =>
    requestJson<PermissionDef[]>(identity, '/api/rbac/permissions'),

  /** Feature-centric: ai đang có quyền này, qua vai/chủ thể nào. */
  permissionAccess: async (identity: Identity, key: string):
      Promise<PermissionAccess> => normalizePermissionAccess(
    await requestJson<unknown>(identity,
      `/api/rbac/permissions/${enc(key)}/access`), key),

  /** Áp dụng sửa theo tính năng; 202 = chờ duyệt hai người. */
  applyPermissionChanges: async (identity: Identity, key: string,
      body: { reason: string | null; expiresAt: string | null;
        roleChanges: FeatureRoleChange[];
        subjectChanges: FeatureSubjectChange[] }) =>
    normalizePermissionChangeResult(await requestJson<unknown>(
      identity, `/api/rbac/permissions/${enc(key)}/changes`, {
        method: 'POST',
        body: JSON.stringify({
          reason: body.reason,
          expiresAt: body.expiresAt,
          roleChanges: body.roleChanges.map((change) => ({
            roleKey: change.roleKey, effect: change.effect,
          })),
          subjectChanges: body.subjectChanges.map((change) => ({
            subjectType: change.subjectType,
            subjectId: change.subjectId,
            selected: change.action === 'assign',
          })),
        }),
      })),

  /** Ma trận RBAC toàn tenant một lượt (hàng = permission). */
  rbacMatrix: (identity: Identity) =>
    requestJson<unknown>(identity, '/api/rbac/matrix'),

  /** Ghi lô ô ma trận một lượt; pending = có phần chờ duyệt
   * hai người (202 phía backend vẫn trả JSON kết quả). */
  applyMatrixCells: async (identity: Identity, body: {
    reason: string | null; expiresAt: string | null;
    cells: { permission: string; roleKey?: string;
      subjectType?: string; subjectId?: string;
      effect: string }[];
  }): Promise<{ pending: boolean; appliedCount: number;
    pendingCount: number }> => {
    const raw = await requestJson<Record<string, unknown>>(
      identity, '/api/rbac/matrix/cells', {
        method: 'POST',
        body: JSON.stringify(body),
      });
    const pendingCount = typeof raw.pendingCount === 'number'
      ? raw.pendingCount : 0;
    return {
      pending: pendingCount > 0,
      appliedCount: typeof raw.appliedCount === 'number'
        ? raw.appliedCount : 0,
      pendingCount,
    };
  },

  /** Xem trước quyết định cho người dùng thật (nhóm suy từ
   * directory phía server, kèm dấu hiệu qua đường legacy). */
  previewPermission: async (identity: Identity, userId: string,
      permission: string): Promise<PermissionPreview> =>
    normalizePermissionPreview(await requestJson<unknown>(
      identity, '/api/rbac/preview', {
        method: 'POST',
        body: JSON.stringify({ userId, permission }),
      }), userId, permission),

  roleVersions: (identity: Identity, id: string) =>
    requestJson<RoleVersion[]>(
      identity, `/api/rbac/roles/${enc(id)}/versions`),

  /** Rollback = nháp từ định nghĩa version cũ rồi phát hành;
   * lịch sử giữ nguyên, version mới đóng băng hash mới. */
  rollbackRole: async (identity: Identity, id: string,
                       version: RoleVersion) => {
    // Robert L06: no silent [] here; expectedVersion from a failed
    // fetch would bypass the lost-update guard.
    const versions = await requestJson<RbacRoleView[]>(
      identity, `/api/rbac/roles/${enc(id)}/versions`);
    const draft = versions.find((v) => v.status === 'draft');
    const expectedVersion = draft?.version
      ?? Math.max(0, ...versions.map((v) => v.version));
    await requestJson(identity, `/api/rbac/roles/${enc(id)}/draft`, {
      method: 'PUT',
      body: JSON.stringify({ ...version.definition, expectedVersion }),
    });
    const { view, approval } = await publishRole(identity, id);
    const assignments = await requestJson<RbacAssignment[]>(
      identity, `/api/rbac/roles/${enc(id)}/assignments`);
    if (!view) {
      const current = await requestJson<RbacRoleView>(
        identity, `/api/rbac/roles/${enc(id)}`);
      return { ...roleFromView(current, assignments),
        pendingApproval: approval };
    }
    return roleFromView(view, assignments);
  },

  /** Người dùng gán trực tiếp được: hồ sơ tổ chức đang hoạt
   * động (backend chặn gán user ngoài directory — D-09). */
  orgUsers: async (identity: Identity) => {
    const users = await requestJson<{
      userId: string; displayName?: string; active?: boolean;
    }[]>(identity, '/api/org/users');
    return users.filter((u) => u.active !== false)
      .map((u) => ({ id: u.userId, label: u.displayName }));
  },

  listPublishApprovals: (identity: Identity) =>
    requestJson<RbacPublishApproval[]>(
      identity, '/api/rbac/publish-approvals?status=pending'),

  /** Gán chủ thể đóng băng theo từng yêu cầu duyệt: thẻ duyệt
   * hiện đúng subject/lý do/hạn/người yêu cầu sẽ được áp. */
  listPendingSubjectGrants: (identity: Identity) =>
    requestJson<{
      id: number; approvalId: number; permission: string;
      subjectType: string; subjectId: string; effect: string;
      reason?: string | null; expiresAt?: string | null;
      requestedBy: string; payloadHash?: string | null;
    }[]>(identity,
      '/api/rbac/pending-subject-grants?status=pending'),

  approvePublish: (identity: Identity, approvalId: number) =>
    requestJson<RbacRoleView>(identity,
      `/api/rbac/publish-approvals/${approvalId}/approve`,
      { method: 'POST' }),

  rejectPublish: (identity: Identity, approvalId: number,
                  reason: string) =>
    requestJson<RbacPublishApproval>(identity,
      `/api/rbac/publish-approvals/${approvalId}/reject`,
      { method: 'POST', body: JSON.stringify({ reason }) }),

  simulatePermission: (identity: Identity, userId: string,
                       groups: string[], permission: string) =>
    requestJson<RbacDecision>(identity, '/api/rbac/simulate', {
      method: 'POST',
      body: JSON.stringify({
        userId, groups, permission, scopePath: [],
      }),
    }),

  effectivePermissions: async (identity: Identity, userId: string,
                               groups: string[]) => {
    const result = await requestJson<{
      userId: string; permissions: string[];
    }>(identity, '/api/rbac/effective-permissions', {
      method: 'POST',
      body: JSON.stringify({ userId, groups, scopePath: [] }),
    });
    return result.permissions ?? [];
  },

  /** Trạng thái step-up thật của tenant; caller không đủ quyền
   * đọc chính sách thì panel hiện "Chưa rõ", không chặn màn hình. */
  stepUpPolicy: (identity: Identity) =>
    requestJson<{ enabled?: boolean; actions?: string[] }>(
      identity, '/api/identity/access/step-up-policy'),

  getEnvironment: async (identity: Identity) => {
    const list = await requestJson<EnvView[]>(
      identity, '/api/identity/admin/environments');
    return envFromView(list[0]);
  },

  putEnvironment: async (identity: Identity, env: HubEnvironment) => {
    const list = await requestJson<EnvView[]>(
      identity, '/api/identity/admin/environments');
    const existing = list[0];
    const envKey = existing?.envKey ?? 'default';
    const view = await requestJson<EnvView>(
      identity,
      `/api/identity/admin/environments/${enc(envKey)}`, {
        method: 'PUT',
        body: JSON.stringify({
          displayName: env.displayName?.trim()
            || existing?.displayName || envKey,
          hostPrefix: env.subdomain.trim().toLowerCase(),
          baseDomain: env.domain ?? null,
          production: env.production ?? existing?.production ?? false,
          enabled: env.enabled ?? existing?.enabled ?? true,
          oidcIssuer: env.sso.mode === 'off'
            ? null : env.sso.issuerUri ?? null,
          oidcClientId: env.sso.mode === 'off'
            ? null : env.sso.clientId ?? null,
          clientSecret: null, clientSecretClear: false,
          oidcRedirectUri: existing?.oidcRedirectUri ?? null,
          oidcScopes: env.sso.scopes ?? 'openid profile email',
          oidcAudience: existing?.oidcAudience ?? null,
          roleMapping: existing?.roleMapping ?? {},
          accessGroups: env.accessGroups ?? existing?.accessGroups ?? [],
          adminGroups: env.adminGroups ?? existing?.adminGroups ?? [],
          expectedVersion: existing?.version ?? null,
        }),
      });
    return envFromView(view);
  },

  checkSubdomain: async (identity: Identity, value: string) => {
    const list = await requestJson<EnvView[]>(
      identity, '/api/identity/admin/environments');
    return {
      subdomain: value,
      available: !list.some((e) => e.hostPrefix === value),
    };
  },

  testEnvironmentSso: async (identity: Identity,
      _env?: HubEnvironment) => {
    const list = await requestJson<EnvView[]>(
      identity, '/api/identity/admin/environments');
    if (!list[0]) return { ok: false };
    const result = await requestJson<{ ok?: boolean }>(
      identity,
      `/api/identity/admin/environments/${enc(list[0].envKey)}/test`,
      { method: 'POST' });
    return { ok: Boolean(result.ok) };
  },
};
