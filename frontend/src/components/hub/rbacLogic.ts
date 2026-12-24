import type { MessageKey } from '../../i18n';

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
    const [module, resource, action] = def.key.split(':');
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
        .flatMap((r) => Object.keys(r)))].sort(),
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
 * section không có permission view tương ứng bị ẩn. */
export const SECTION_VIEW_PERMISSIONS: {
  section: string; labelKey: MessageKey; permission: string;
}[] = [
  { section: 'instances', labelKey: 'hub.sectionInstances',
    permission: 'hub:content:read' },
  { section: 'jobs', labelKey: 'hub.sectionJobs',
    permission: 'hub:job:read' },
  { section: 'deployments', labelKey: 'hub.sectionDeployments',
    permission: 'hub:deployment:read' },
  { section: 'content', labelKey: 'hub.sectionContent',
    permission: 'hub:content:read' },
  { section: 'indexes', labelKey: 'hub.sectionIndexes',
    permission: 'hub:index:read' },
  { section: 'identity', labelKey: 'hub.sectionIdentity',
    permission: 'identity:user:view' },
  { section: 'audit', labelKey: 'hub.sectionAudit',
    permission: 'audit:log:view' },
  { section: 'logs', labelKey: 'hub.sectionLogs',
    permission: 'hub:log:read' },
  { section: 'security', labelKey: 'hub.sectionSecurity',
    permission: 'identity:role:view' },
  { section: 'environment', labelKey: 'hub.sectionEnvironment',
    permission: 'identity:provider:admin' },
];

export function menuVisibility(effective: string[]): {
  visible: typeof SECTION_VIEW_PERMISSIONS;
  hidden: typeof SECTION_VIEW_PERMISSIONS;
} {
  const granted = new Set(effective);
  const admin = granted.has('identity:role:admin');
  return {
    visible: SECTION_VIEW_PERMISSIONS.filter(
      (s) => admin || granted.has(s.permission)),
    hidden: SECTION_VIEW_PERMISSIONS.filter(
      (s) => !admin && !granted.has(s.permission)),
  };
}

// Nhãn hiển thị ma trận quyền: khóa registry giữ nguyên ở
// title/aria, nhãn nhìn thấy theo ngôn ngữ giao diện.
const PERM_LABELS: Record<string, [string, string]> = {
  audit: ['Kiểm toán', 'Audit'], dashboard: ['Tổng quan', 'Dashboard'],
  data: ['Dữ liệu', 'Data'], design: ['Thiết kế', 'Design'],
  governance: ['Quản trị', 'Governance'], hub: ['Hub', 'Hub'],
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
  create: ['Tạo', 'Create'], delete: ['Xoá', 'Delete'],
  update: ['Sửa', 'Update'], view: ['Xem', 'View'],
  export: ['Xuất', 'Export'], import: ['Nhập', 'Import'],
  publish: ['Phát hành', 'Publish'], approve: ['Duyệt', 'Approve'],
  admin: ['Quản trị', 'Admin'], execute: ['Chạy', 'Execute'],
  assign: ['Gán', 'Assign'], read: ['Đọc', 'Read'],
  write: ['Ghi', 'Write'], manage: ['Quản lý', 'Manage'],
};
export function permLabel(value: string, locale: string): string {
  const hit = PERM_LABELS[value];
  if (!hit) return value;
  return locale.startsWith('en') ? hit[1] : hit[0];
}
