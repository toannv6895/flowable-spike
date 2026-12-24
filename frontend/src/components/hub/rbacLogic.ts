import type { MessageKey } from '../../i18n';
import {
  NAV_PERMISSIONS, visibleHubSections,
} from '../../api/rbacPermissions';

// Logic thuần RBAC Hub + Môi trường; API thật qua adapter hubApi
// (/api/rbac/**, /api/identity/admin/environments).

export interface RbacGrant {
  permission: string;
  effect: 'allow' | 'deny' | string;
  scope: { type: string; key: string };
}

export interface PermissionDef {
  key: string; description?: string; sensitive?: boolean;
}

export interface RoleAssignment {
  id: number; subjectType: string; subjectId: string;
  scope?: { type: string; key: string };
  expiresAt?: string | null; reason?: string | null;
}

export interface PublishApproval {
  id: number; roleKey: string; draftVersion: number;
  requestedBy: string; status: string;
  expiresAt?: string | null; createdAt?: string | null;
}

export interface RoleVersion {
  version: number; status: string;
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

export interface HubRole {
  id: string;
  name: string;
  description?: string | null;
  /** Vai hệ thống: không xoá, ma trận khoá. */
  system?: boolean;
  version: number;
  status?: string;
  contentHash?: string | null;
  /** Grant thật từ /api/rbac (ma trận catalog, giữ nguyên
   * deny/scope/wildcard khi lưu — QA D-03). */
  grants?: RbacGrant[];
  assignments?: RoleAssignment[];
  createdBy?: string | null; updatedBy?: string | null;
  publishedBy?: string | null;
  publishedAt?: string | null; updatedAt?: string | null;
  /** Có bản nháp chưa phát hành (listRoles ưu tiên published). */
  draftVersion?: number | null;
  /** Publish nhay cam dang cho nguoi thu hai duyet (202). */
  pendingApproval?: PublishApproval | null;
  userIds: string[];
  groupIds: string[];
}

export function roleNameError(
  name: string, roles: HubRole[], selfId?: string,
): 'empty' | 'taken' | null {
  const trimmed = name.trim();
  if (!trimmed) return 'empty';
  const taken = roles.some((r) => r.id !== selfId
    && r.name.trim().toLowerCase() === trimmed.toLowerCase());
  return taken ? 'taken' : null;
}

// --- Môi trường: subdomain + SSO ---------------------------------

export type SsoMode = 'off' | 'oidc' | 'saml';

export interface HubEnvironment {
  subdomain: string;
  displayName?: string | null;
  production?: boolean;
  enabled?: boolean;
  accessGroups?: string[];
  adminGroups?: string[];
  /** Domain gốc do backend trả; thiếu thì UI suy từ hostname. */
  domain?: string | null;
  version: number;
  sso: {
    mode: SsoMode;
    issuerUri?: string | null;
    clientId?: string | null;
    clientSecretRef?: string | null;
    /** Backend đã có bí mật (không trả ref): đủ điều kiện SSO. */
    secretConfigured?: boolean;
    scopes?: string | null;
    emailDomains?: string | null;
  };
}

const RESERVED_SUBDOMAINS = new Set([
  'admin', 'api', 'app', 'auth', 'hub', 'login', 'mail', 'static',
  'support', 'www',
]);

export function subdomainError(value: string):
    'empty' | 'invalid' | 'reserved' | null {
  const v = value.trim().toLowerCase();
  if (!v) return 'empty';
  if (RESERVED_SUBDOMAINS.has(v)) return 'reserved';
  // Nhãn DNS: chữ thường/số/gạch nối, không đầu/cuối bằng gạch, 3–40.
  if (!/^[a-z0-9][a-z0-9-]{1,38}[a-z0-9]$/.test(v)
      || v.includes('--')) {
    return 'invalid';
  }
  return null;
}

/** SSO bật thì issuer https + client + secret ref là bắt buộc. */
export function ssoError(env: HubEnvironment): boolean {
  const { sso } = env;
  if (sso.mode === 'off') return false;
  const issuerOk = /^https:\/\/\S+$/.test((sso.issuerUri ?? '').trim());
  if (!issuerOk) return true;
  if (sso.mode === 'saml') return false;
  const secretOk = /^secret:\/\/\S+$/.test(
    (sso.clientSecretRef ?? '').trim()) || Boolean(sso.secretConfigured);
  return !(sso.clientId ?? '').trim() || !secretOk;
}


// --- Lát 2: ma trận catalog thật + lịch sử + mô phỏng API -------

/** Permission nhạy cảm (khớp registry backend lát 2: cờ
 * {@code sensitive} của catalog là nguồn chuẩn; hàm này là dự
 * phòng theo cùng quy tắc hành động + danh sách tường minh khi
 * catalog chưa nạp). Publish draft chạm permission nhạy cảm trả
 * 202 chờ duyệt hai người + step-up ở backend. */
export const SENSITIVE_PERMISSIONS = new Set([
  'identity:role:admin', 'identity:provider:admin',
  'governance:policy:admin', 'hub:secret:write',
  'hub:oauth:write', 'audit:log:export',
  'identity:user:update', 'identity:group:update',
]);

const SENSITIVE_ACTIONS = new Set([
  'admin', 'delete', 'export', 'approve', 'publish', 'rebuild',
  'backfill',
]);

export function isSensitivePermission(
  key: string, catalogSensitive?: ReadonlySet<string>,
): boolean {
  if (key.includes('*')) {
    const pool = catalogSensitive ?? SENSITIVE_PERMISSIONS;
    for (const sensitive of pool) {
      if (grantMatches(key, sensitive)) return true;
    }
    if (catalogSensitive) return false;
  } else if (catalogSensitive) {
    return catalogSensitive.has(key);
  }
  const action = key.split(':').at(-1) ?? '';
  return SENSITIVE_PERMISSIONS.has(key)
    || SENSITIVE_ACTIONS.has(action)
    || (key.startsWith('inspect:') && action === 'update');
}

export type GrantEffect = 'allow' | 'deny' | 'none';

/** Mẫu grant khớp permission cụ thể (wildcard resource/action). */
export function grantMatches(pattern: string,
                             permission: string): boolean {
  const p = pattern.split(':'); const k = permission.split(':');
  return p.length === 3 && k.length === 3
    && p.every((seg, i) => seg === '*' || seg === k[i]);
}

/** Hiệu lực hiển thị ở scope tenant: grant cụ thể thắng mẫu
 * wildcard, cùng mức deny thắng allow (khớp engine). */
export function grantEffect(grants: RbacGrant[],
                            permission: string): GrantEffect {
  const tenant = grants.filter(
    (g) => !g.scope || g.scope.type === 'tenant');
  const exact = tenant.filter((g) => g.permission === permission);
  const pool = exact.length > 0 ? exact
    : tenant.filter((g) => grantMatches(g.permission, permission));
  if (pool.some((g) => g.effect === 'deny')) return 'deny';
  if (pool.some((g) => g.effect === 'allow')) return 'allow';
  return 'none';
}

/** Chu trình ô ma trận, không bao giờ xoá grant wildcard/scope
 * hẹp: chỉ thêm/bỏ grant cụ thể scope tenant để ghi đè. */
export function cycleGrant(grants: RbacGrant[],
                           permission: string): RbacGrant[] {
  const isExactTenant = (g: RbacGrant) =>
    g.permission === permission
    && (!g.scope || g.scope.type === 'tenant');
  const exact = grants.filter(isExactTenant);
  const kept = grants.filter((g) => !isExactTenant(g));
  const add = (effect: string): RbacGrant[] => [...kept, {
    permission, effect, scope: { type: 'tenant', key: '' },
  }];
  if (exact.some((g) => g.effect === 'allow')
      && !exact.some((g) => g.effect === 'deny')) return add('deny');
  if (exact.length > 0) return kept;
  // Chưa có grant cụ thể: ghi đè ngược hiệu lực wildcard hiện tại.
  return grantEffect(grants, permission) === 'allow'
    ? add('deny') : add('allow');
}

/** Grant ngoài ma trận (wildcard hoặc scope hẹp): hiện riêng để
 * admin thấy và gỡ chủ động, không mất lặng khi lưu (QA D-03). */
export function nonMatrixGrants(grants: RbacGrant[],
                                catalogKeys: Set<string>):
    RbacGrant[] {
  return grants.filter((g) => !catalogKeys.has(g.permission)
    || (g.scope && g.scope.type !== 'tenant'));
}

export function removeGrant(grants: RbacGrant[],
                            target: RbacGrant): RbacGrant[] {
  return grants.filter((g) => !(g.permission === target.permission
    && g.effect === target.effect
    && (g.scope?.type ?? 'tenant') === (target.scope?.type ?? 'tenant')
    && (g.scope?.key ?? '') === (target.scope?.key ?? '')));
}

/** Khoá vai từ tên; trùng khoá với vai khác bị chặn ở UI (D-09). */
export function slugRoleKey(name: string): string {
  const slug = name.toLowerCase().normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '').replace(/đ/g, 'd')
    .replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '');
  return slug || `role-${Date.now()}`;
}

export interface CatalogModule {
  module: string;
  actions: string[];
  resources: { resource: string;
    permissions: Record<string, PermissionDef> }[];
}

/** Gom catalog module:resource:action thành ma trận theo module,
 * hàng là resource, cột là action xuất hiện trong module. */
export function groupCatalog(catalog: PermissionDef[]):
    CatalogModule[] {
  const byModule = new Map<string, Map<string,
    Record<string, PermissionDef>>>();
  for (const def of catalog) {
    const parts = def.key.split(':');
    const module = parts[0];
    const action = parts.at(-1);
    const resource = parts.slice(1, -1).join(':');
    if (!module || !resource || !action) continue;
    if (!byModule.has(module)) byModule.set(module, new Map());
    const resources = byModule.get(module)!;
    if (!resources.has(resource)) resources.set(resource, {});
    resources.get(resource)![action] = def;
  }
  return [...byModule.entries()].sort(([a], [b]) => a.localeCompare(b))
    .map(([module, resources]) => ({
      module,
      actions: [...new Set([...resources.values()]
        .flatMap((r) => Object.keys(r)))].sort(compareActions),
      resources: [...resources.entries()]
        .sort(([a], [b]) => a.localeCompare(b))
        .map(([resource, permissions]) => ({ resource, permissions })),
    }));
}

export interface GrantDiff {
  added: RbacGrant[]; removed: RbacGrant[];
  nameChanged: boolean; descriptionChanged: boolean;
}

function grantKey(g: RbacGrant): string {
  return `${g.permission}|${g.effect}|${g.scope?.type ?? 'tenant'}|`
    + `${g.scope?.key ?? ''}`;
}

/** Diff hai version: grant thêm/bỏ (đổi effect = bỏ cũ + thêm mới). */
export function diffVersions(before: RoleVersion | null,
                             after: RoleVersion): GrantDiff {
  const beforeKeys = new Map((before?.definition.grants ?? [])
    .map((g) => [grantKey(g), g]));
  const afterKeys = new Map((after.definition.grants ?? [])
    .map((g) => [grantKey(g), g]));
  return {
    added: [...afterKeys].filter(([k]) => !beforeKeys.has(k))
      .map(([, g]) => g),
    removed: [...beforeKeys].filter(([k]) => !afterKeys.has(k))
      .map(([, g]) => g),
    nameChanged: Boolean(before)
      && before!.definition.displayName !== after.definition.displayName,
    descriptionChanged: Boolean(before)
      && (before!.definition.description ?? '')
        !== (after.definition.description ?? ''),
  };
}

export interface ApprovalState {
  /** Permission nhạy cảm được thêm so với bản đang hiệu lực. */
  sensitiveAdded: string[];
  requiresTwoPerson: boolean;
  requiresStepUp: boolean;
}

/** Trạng thái duyệt: backend yêu cầu duyệt hai người khi draft
 * chạm bất kỳ permission nhạy cảm nào (allow), không chỉ phần
 * thêm mới; {@code sensitiveAdded} vẫn liệt kê phần thêm để
 * cảnh báo. Cờ sensitive lấy từ catalog thật khi có. */
export function approvalState(
  draftGrants: RbacGrant[], publishedGrants: RbacGrant[],
  catalogSensitive?: ReadonlySet<string>,
): ApprovalState {
  const publishedAllow = new Set(publishedGrants
    .filter((g) => g.effect === 'allow').map((g) => g.permission));
  const sensitive = draftGrants.filter((g) => g.effect === 'allow'
    && isSensitivePermission(g.permission, catalogSensitive));
  const sensitiveAdded = [...new Set(sensitive
    .filter((g) => !publishedAllow.has(g.permission))
    .map((g) => g.permission))].sort();
  return {
    sensitiveAdded,
    requiresTwoPerson: sensitive.length > 0,
    requiresStepUp: sensitive.length > 0,
  };
}

/** Menu/route Hub theo permission Xem hiệu lực (mô phỏng):
 * dùng chung mapping tập trung với HubShell thật, không tự chế
 * lối tắt admin. `permission` là permission Xem đại diện để hiển
 * thị; quyết định hiện/ẩn lấy từ visibleHubSections. */
export const SECTION_VIEW_PERMISSIONS: {
  section: string; labelKey: MessageKey; permission: string;
}[] = ([
  ['instances', 'hub.sectionInstances'],
  ['jobs', 'hub.sectionJobs'],
  ['deployments', 'hub.sectionDeployments'],
  ['content', 'hub.sectionContent'],
  ['indexes', 'hub.sectionIndexes'],
  ['identity', 'hub.sectionIdentity'],
  ['audit', 'hub.sectionAudit'],
  ['logs', 'hub.sectionLogs'],
  ['security', 'hub.sectionSecurity'],
  ['environment', 'hub.sectionEnvironment'],
] as const).map(([section, labelKey]) => ({
  section,
  labelKey: labelKey as MessageKey,
  permission: NAV_PERMISSIONS.hubSections[section][0],
}));

export function menuVisibility(effective: string[]): {
  visible: typeof SECTION_VIEW_PERMISSIONS;
  hidden: typeof SECTION_VIEW_PERMISSIONS;
} {
  const visible = new Set(
    visibleHubSections(new Set(effective)));
  return {
    visible: SECTION_VIEW_PERMISSIONS.filter(
      (s) => visible.has(s.section as never)),
    hidden: SECTION_VIEW_PERMISSIONS.filter(
      (s) => !visible.has(s.section as never)),
  };
}

// --- Feature-centric: xem/sửa theo tính năng (permission) ------
// Contract backend: GET /api/rbac/permissions/{key}/access,
// POST /api/rbac/permissions/{key}/changes, POST /api/rbac/preview.
// Adapter chuẩn hoá ở đây để UI không phụ thuộc biến thể tên trường
// (roleKey/key, via/viaRoles, decision lồng/phẳng).

export interface PermissionRoleAccess {
  roleKey: string;
  displayName: string;
  effect: GrantEffect;
  /** Grant nguồn hiệu lực (vd mẫu wildcard hub:*:read). */
  source?: string | null;
  system?: boolean;
  /** Vai quản lý gán trực tiếp của chính permission này. */
  managed?: boolean;
  wildcard?: boolean;
  /** Khoá sửa: vai hệ thống/quản lý hoặc hiệu lực wildcard. */
  locked: boolean;
  version?: number | null;
  publishedEffect?: GrantEffect;
  draftEffect?: GrantEffect | null;
  draftVersion?: number | null;
  pendingApproval?: boolean;
}

export interface PermissionSubjectAccess {
  subjectType: string;
  subjectId: string;
  displayName?: string | null;
  /** Đường tới quyền: tên vai / nhóm / "direct". */
  via: string[];
  effect?: GrantEffect;
  /** Gán trực tiếp (gỡ được ở picker); qua vai/nhóm thì không. */
  direct: boolean;
  /** Hiệu lực gán trực tiếp theo tính năng: allow/deny/none. */
  directEffect?: GrantEffect;
  expiresAt?: string | null;
  reason?: string | null;
}

export interface PermissionAccess {
  permission: string;
  description?: string | null;
  sensitive?: boolean;
  roles: PermissionRoleAccess[];
  subjects: PermissionSubjectAccess[];
}

export interface PermissionPreview {
  userId: string;
  permission: string;
  allowed: boolean;
  reason?: string | null;
  matchedRoleKey?: string | null;
  matchedPermission?: string | null;
  explanation: string[];
  groups: string[];
  /** Server có suy được nhóm chuẩn của user hay không. */
  groupsResolved: boolean;
  legacyBypassGroups: string[];
  effectiveAllowed: boolean;
  note?: string | null;
  /** Quyền còn qua đường cũ (legacy) ngoài RBAC mới. */
  legacyBypass: boolean;
  legacyDetail?: string | null;
}

export interface FeatureRoleChange {
  roleKey: string; effect: GrantEffect;
}

export interface FeatureSubjectChange {
  subjectType: string; subjectId: string;
  action: 'assign' | 'remove';
}

function asRecord(value: unknown): Record<string, unknown> {
  return value && typeof value === 'object' && !Array.isArray(value)
    ? value as Record<string, unknown> : {};
}

function asArray(value: unknown): unknown[] {
  return Array.isArray(value) ? value : [];
}

function asText(value: unknown): string | null {
  return typeof value === 'string' && value.trim()
    ? value : null;
}

export function normalizeGrantEffect(value: unknown): GrantEffect {
  const text = String(value ?? '').toLowerCase()
    .replace(/^wildcard-/, '');
  if (['allow', 'allowed', 'grant', 'granted'].includes(text)) {
    return 'allow';
  }
  if (['deny', 'denied', 'block', 'blocked'].includes(text)) {
    return 'deny';
  }
  return 'none';
}

function normalizeRoleAccess(raw: unknown): PermissionRoleAccess | null {
  const item = asRecord(raw);
  const roleKey = asText(item.roleKey) ?? asText(item.key)
    ?? asText(item.id);
  if (!roleKey) return null;
  const patterns = asArray(item.patterns ?? item.publishedPatterns)
    .map((entry) => asText(entry))
    .filter((entry): entry is string => Boolean(entry));
  const source = patterns.length > 0 ? patterns.join(' · ')
    : asText(item.sourcePermission)
      ?? asText(item.matchedPermission)
      ?? asText(item.grantPermission)
      ?? asText(item.source) ?? asText(item.via);
  // Hiệu lực sửa theo bản nháp nếu có (sắp hiệu lực), không thì
  // bản đang hiệu lực; wildcard-* = chỉ mẫu khớp, khoá sửa.
  const effectRaw = item.publishedEffect ?? item.draftEffect
    ?? item.effect ?? item.grantEffect ?? item.access;
  const wildcard = Boolean(item.wildcard)
    || String(effectRaw ?? '').toLowerCase()
      .startsWith('wildcard-');
  const system = Boolean(item.system)
    || item.roleType === 'system';
  const managed = item.managed === true;
  return {
    roleKey,
    displayName: asText(item.displayName) ?? asText(item.name)
      ?? roleKey,
    effect: normalizeGrantEffect(effectRaw),
    source,
    system,
    managed,
    wildcard,
    locked: system || managed || wildcard || item.locked === true
      || item.editable === false,
    version: typeof item.publishedVersion === 'number'
      ? item.publishedVersion
      : typeof item.version === 'number' ? item.version : null,
    publishedEffect: item.publishedEffect == null
      ? undefined : normalizeGrantEffect(item.publishedEffect),
    draftEffect: item.draftEffect == null
      ? null : normalizeGrantEffect(item.draftEffect),
    draftVersion: typeof item.draftVersion === 'number'
      ? item.draftVersion : null,
    pendingApproval: Boolean(item.pendingApproval),
  };
}

function normalizeSubjectAccess(
  raw: unknown, fallbackType?: string,
): PermissionSubjectAccess | null {
  const item = asRecord(raw);
  const subjectId = asText(item.subjectId) ?? asText(item.id)
    ?? asText(item.userId) ?? asText(item.groupId);
  if (!subjectId) return null;
  const viaRaw = item.via ?? item.viaRoles ?? item.roles
    ?? item.roleKeys ?? item.roleKey ?? item.source;
  const via = (Array.isArray(viaRaw) ? viaRaw : [viaRaw])
    .map((entry) => asText(entry)
      ?? asText(asRecord(entry).roleKey)
      ?? asText(asRecord(entry).displayName)
      ?? asText(asRecord(entry).name))
    .filter((entry): entry is string => Boolean(entry));
  const direct = item.directSelected === true
    || item.direct === true
    || normalizeGrantEffect(item.directEffect) !== 'none'
    || via.some((entry) => entry.toLowerCase() === 'direct');
  return {
    subjectType: asText(item.subjectType) ?? asText(item.type)
      ?? fallbackType ?? 'user',
    subjectId,
    displayName: asText(item.displayName) ?? asText(item.label)
      ?? asText(item.name),
    via,
    effect: item.effect == null
      ? undefined : normalizeGrantEffect(item.effect),
    direct,
    directEffect: item.directEffect == null
      ? (direct ? 'allow' : 'none')
      : normalizeGrantEffect(item.directEffect),
    expiresAt: asText(item.expiresAt)
      ?? asArray(item.via)
        .map((entry) => asText(asRecord(entry).expiresAt))
        .find((entry) => entry) ?? null,
    reason: asText(item.reason),
  };
}

export function normalizePermissionAccess(
  raw: unknown, fallbackKey: string,
): PermissionAccess {
  const root = asRecord(raw);
  const perm = asRecord(root.permission);
  const subjects = [
    ...asArray(root.subjects)
      .map((item) => normalizeSubjectAccess(item)),
    ...asArray(root.users)
      .map((item) => normalizeSubjectAccess(item, 'user')),
    ...asArray(root.groups)
      .map((item) => normalizeSubjectAccess(item, 'group')),
  ].filter((item): item is PermissionSubjectAccess => Boolean(item));
  return {
    permission: asText(root.permission) ?? asText(perm.key)
      ?? asText(root.key) ?? fallbackKey,
    description: asText(root.description) ?? asText(perm.description),
    sensitive: typeof root.sensitive === 'boolean'
      ? root.sensitive
      : typeof perm.sensitive === 'boolean'
        ? perm.sensitive : undefined,
    roles: asArray(root.roles)
      .map(normalizeRoleAccess)
      .filter((item): item is PermissionRoleAccess => Boolean(item)),
    subjects,
  };
}

export function normalizePermissionPreview(
  raw: unknown, userId: string, permission: string,
): PermissionPreview {
  const root = asRecord(raw);
  const decision = asRecord(root.decision);
  const legacy = root.legacyBypass;
  const legacyRecord = asRecord(legacy);
  const allowedRaw = decision.allowed ?? root.allowed
    ?? root.decision;
  return {
    userId: asText(root.userId) ?? userId,
    permission: asText(decision.permission)
      ?? asText(root.permission) ?? permission,
    allowed: allowedRaw === true
      || normalizeGrantEffect(allowedRaw) === 'allow',
    reason: asText(decision.reason) ?? asText(root.reason),
    matchedRoleKey: asText(decision.matchedRoleKey)
      ?? asText(root.matchedRoleKey),
    matchedPermission: asText(decision.matchedPermission)
      ?? asText(root.matchedPermission),
    explanation: asArray(decision.explanation ?? root.explanation)
      .map((line) => asText(line))
      .filter((line): line is string => Boolean(line)),
    groups: asArray(root.groups)
      .map((group) => asText(group)
        ?? asText(asRecord(group).id)
        ?? asText(asRecord(group).groupId))
      .filter((group): group is string => Boolean(group)),
    groupsResolved: root.groupsResolved === true
      || (root.groupsResolved == null && Array.isArray(root.groups)),
    legacyBypassGroups: asArray(root.legacyBypassGroups)
      .map((group) => asText(group))
      .filter((group): group is string => Boolean(group)),
    effectiveAllowed: root.effectiveAllowed === true
      || root.effective === true
      || (root.effectiveAllowed == null && root.effective == null
        && (allowedRaw === true
          || normalizeGrantEffect(allowedRaw) === 'allow')),
    note: asText(root.note),
    legacyBypass: legacy === true
      || legacyRecord.allowed === true
      || legacyRecord.bypass === true
      || (typeof legacy === 'string'
        && !['', 'false', 'none'].includes(legacy.toLowerCase())),
    legacyDetail: asText(legacy)
      ?? asText(legacyRecord.reason) ?? asText(legacyRecord.detail)
      ?? asText(root.legacyReason),
  };
}

/** Kết quả POST changes: 200 đã áp dụng, hoặc 202 chờ duyệt
 * (một approval, danh sách approvals, hoặc status pending). */
export function normalizePermissionChangeResult(raw: unknown): {
  pendingApprovals: PublishApproval[]; applied: boolean;
} {
  const root = asRecord(raw);
  const candidates = [
    ...asArray(root.pendingApprovals),
    ...asArray(root.approvals),
    ...(root.pendingApproval ? [root.pendingApproval] : []),
    ...(root.approval ? [root.approval] : []),
    ...(Array.isArray(raw) ? raw : []),
    ...(root.id != null && root.roleKey ? [root] : []),
  ];
  const pendingApprovals = candidates
    .map((item) => {
      const record = asRecord(item);
      // ChangesResult.pendingApprovals[] bọc approval bên trong.
      return asRecord(record.approval).id != null
        ? asRecord(record.approval) : record;
    })
    .filter((item) => item.id != null && item.roleKey)
    .map((item) => item as unknown as PublishApproval);
  const status = String(root.status ?? '').toLowerCase();
  return {
    pendingApprovals,
    applied: pendingApprovals.length === 0
      && !status.includes('pending')
      && root.pendingApproval !== true,
  };
}

/** Diff sửa theo tính năng: chỉ vai không khoá đổi hiệu lực,
 * chủ thể tick mới = assign, bỏ tick gán trực tiếp = remove. */
export function featureChanges(
  access: PermissionAccess,
  roleEdits: Record<string, GrantEffect>,
  pickedUsers: string[],
  pickedGroups: string[],
): { roleChanges: FeatureRoleChange[];
     subjectChanges: FeatureSubjectChange[] } {
  const roleChanges = access.roles
    .filter((role) => !role.locked
      && roleEdits[role.roleKey] != null
      && roleEdits[role.roleKey] !== role.effect)
    .map((role) => ({
      roleKey: role.roleKey, effect: roleEdits[role.roleKey],
    }));
  const picked = new Set([
    ...pickedUsers.map((id) => `user:${id}`),
    ...pickedGroups.map((id) => `group:${id}`),
  ]);
  const directNow = new Set(access.subjects
    .filter((subject) => subject.direct)
    .map((subject) => `${subject.subjectType}:${subject.subjectId}`));
  const subjectChanges: FeatureSubjectChange[] = [];
  for (const key of picked) {
    if (!directNow.has(key)) {
      const [subjectType, ...rest] = key.split(':');
      subjectChanges.push({
        subjectType, subjectId: rest.join(':'), action: 'assign',
      });
    }
  }
  for (const key of directNow) {
    if (!picked.has(key)) {
      const [subjectType, ...rest] = key.split(':');
      subjectChanges.push({
        subjectType, subjectId: rest.join(':'), action: 'remove',
      });
    }
  }
  return { roleChanges, subjectChanges };
}

/** Hạn còn lại của yêu cầu duyệt, tính theo giờ (âm = quá hạn). */
export function approvalRemainingHours(
  expiresAt?: string | null, now: number = Date.now(),
): number | null {
  if (!expiresAt) return null;
  const end = Date.parse(expiresAt);
  if (Number.isNaN(end)) return null;
  return Math.round((end - now) / 3600000);
}

/** Diff cho thẻ chờ duyệt: bản nháp so với bản đang hiệu lực
 * (published gần nhất trước nháp), không có thì version liền trước. */
export function approvalDiff(
  versions: RoleVersion[], draftVersion: number,
): GrantDiff | null {
  const draft = versions.find((v) => v.version === draftVersion)
    ?? [...versions].sort((a, b) => b.version - a.version)
      .find((v) => v.status === 'draft');
  if (!draft) return null;
  const before = versions
    .filter((v) => v.version < draft.version)
    .sort((a, b) => b.version - a.version)
    .find((v) => v.status === 'published')
    ?? versions.filter((v) => v.version < draft.version)
      .sort((a, b) => b.version - a.version)[0]
    ?? null;
  return diffVersions(before, draft);
}

// Nhãn hiển thị ma trận quyền: khóa registry giữ nguyên ở
// title/aria, nhãn nhìn thấy theo ngôn ngữ giao diện.
const PERM_LABELS: Record<string, [string, string]> = {
  audit: ['Kiểm toán', 'Audit'], dashboard: ['Tổng quan', 'Dashboard'],
  data: ['Dữ liệu', 'Data'], design: ['Thiết kế', 'Design'],
  governance: ['Quản trị', 'Governance'], hub: ['Vận hành', 'Operations'],
  identity: ['Danh tính', 'Identity'], inspect: ['Inspect', 'Inspect'],
  sla: ['SLA', 'SLA'], work: ['Công việc', 'Work'],
  case: ['Hồ sơ', 'Case'], channel: ['Kênh', 'Channel'],
  content: ['Nội dung', 'Content'], document: ['Tài liệu', 'Document'],
  event: ['Sự kiện', 'Event'], form: ['Biểu mẫu', 'Form'],
  log: ['Nhật ký', 'Log'], model: ['Mô hình', 'Model'],
  page: ['Trang mẫu', 'Page'], process: ['Quy trình', 'Process'],
  record: ['Bản ghi', 'Record'], report: ['Báo cáo', 'Report'],
  role: ['Vai trò', 'Role'], secret: ['Bí mật', 'Secret'],
  service: ['Dịch vụ', 'Service'], task: ['Việc', 'Task'],
  app: ['Ứng dụng', 'App'], workspace: ['Không gian', 'Workspace'],
  policy: ['Chính sách', 'Policy'], provider: ['Nhà cung cấp', 'Provider'],
  environment: ['Môi trường', 'Environment'],
  deployment: ['Triển khai', 'Deployment'], job: ['Việc chờ', 'Job'],
  instance: ['Phiên chạy', 'Instance'], index: ['Chỉ mục', 'Index'],
  variable: ['Biến', 'Variable'], comment: ['Bình luận', 'Comment'],
  access: ['Truy cập', 'Access'], batch: ['Lô', 'Batch'],
  definition: ['Định nghĩa', 'Definition'],
  incident: ['Sự cố', 'Incident'], system: ['Hệ thống', 'System'],
  org: ['Tổ chức', 'Organization'], user: ['Người dùng', 'User'],
  group: ['Nhóm', 'Group'], oauth: ['OAuth', 'OAuth'],
  'tenant-variable': ['Biến tổ chức', 'Tenant variable'],
  git: ['Git', 'Git'], housekeeping: ['Dọn dữ liệu', 'Housekeeping'],
  workpool: ['Hàng việc', 'Work pool'], backfill: ['Bổ sung', 'Backfill'],
  complete: ['Hoàn thành', 'Complete'], move: ['Chuyển', 'Move'],
  rebuild: ['Dựng lại', 'Rebuild'], reschedule: ['Đổi lịch', 'Reschedule'],
  retry: ['Thử lại', 'Retry'], activate: ['Kích hoạt', 'Activate'],
  migrate: ['Chuyển đổi', 'Migrate'], suspend: ['Tạm dừng', 'Suspend'],
  terminate: ['Kết thúc', 'Terminate'],
  create: ['Tạo', 'Create'], delete: ['Xoá', 'Delete'],
  update: ['Sửa', 'Update'], view: ['Xem', 'View'],
  export: ['Xuất', 'Export'], import: ['Nhập', 'Import'],
  publish: ['Phát hành', 'Publish'], approve: ['Duyệt', 'Approve'],
  admin: ['Quản trị', 'Admin'], execute: ['Chạy', 'Execute'],
  assign: ['Gán', 'Assign'], read: ['Đọc', 'Read'],
  write: ['Ghi', 'Write'], manage: ['Quản lý', 'Manage'],
  backfill: ['Bù dữ liệu', 'Backfill'],
  housekeeping: ['Dọn dữ liệu', 'Housekeeping'],
  oauth: ['OAuth', 'OAuth'],
};
export function permLabel(value: string, locale: string): string {
  if (value === '*') return locale.startsWith('en') ? 'All' : 'Tất cả';
  if (value.includes(':')) {
    return value.split(':')
      .map((part) => permLabel(part, locale)).join(' · ');
  }
  const hit = PERM_LABELS[value];
  if (!hit) return value;
  return locale.startsWith('en') ? hit[1] : hit[0];
}

/** Thứ tự hành động cố định để cột thẳng hàng, quét dọc được. */
const ACTION_ORDER = ['view', 'read', 'create', 'update', 'write',
  'delete', 'export', 'import', 'publish', 'approve', 'execute',
  'assign', 'manage', 'admin'];
export function compareActions(a: string, b: string): number {
  const ia = ACTION_ORDER.indexOf(a); const ib = ACTION_ORDER.indexOf(b);
  if (ia >= 0 || ib >= 0) {
    return (ia < 0 ? 99 : ia) - (ib < 0 ? 99 : ib);
  }
  return a.localeCompare(b);
}

/** Nhãn quyền đọc được; khóa registry chỉ ở title/aria. */
export function permissionLabel(key: string, locale: string): string {
  const parts = key.split(':');
  if (parts.length < 3) return key;
  if (parts.slice(1).every((part) => part === '*')) {
    return `${permLabel(parts[0], locale)} · ${
      locale.startsWith('en') ? 'All permissions' : 'Tất cả quyền'}`;
  }
  return parts.map((part) => part.split('-')
    .map((word) => permLabel(word, locale)).join(' ')).join(' · ');
}
