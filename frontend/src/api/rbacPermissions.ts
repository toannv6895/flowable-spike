import {
  createContext, createElement, useContext, useEffect, useState,
  type ReactNode,
} from 'react';
import { Identity, normalizeTenantId } from './types';
import { csrfHeaders } from './identitySession';

// Permission hiệu lực của chính user (RBAC): UI ẩn menu/tab/filter/
// search/badge theo quyền thật, backend vẫn là cổng enforce.
// Fail-closed: chưa tải xong hoặc tải lỗi = KHÔNG quyền nào, menu
// cấm không được flash theo group legacy. Group legacy chỉ còn là
// dữ kiện backend dùng để seed role (access-forms -> reader-work…),
// không tự mở menu ở frontend nữa.
//
// Mọi mapping điều hướng -> permission nằm tập trung ở file này
// (NAV_PERMISSIONS / CAPABILITY_PERMISSIONS). Shell/panel chỉ hỏi
// selector, không hard-code chuỗi permission rải rác.

const cache = new Map<string, Promise<Set<string> | null>>();

function cacheKey(identity: Identity): string {
  return `${identity.tenant}|${identity.user}|${identity.groups}`;
}

export function loadMyPermissions(
  identity: Identity,
): Promise<Set<string> | null> {
  const key = cacheKey(identity);
  let pending = cache.get(key);
  if (!pending) {
    pending = fetch('/api/rbac/me/permissions', {
      headers: {
        'X-Tenant': normalizeTenantId(identity.tenant),
        'X-User': identity.user || 'anonymous',
        ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
        ...csrfHeaders(),
      },
      credentials: 'same-origin',
    }).then(async (res) => {
      if (!res.ok) return null;
      const body = await res.json() as { permissions?: unknown };
      return new Set(Array.isArray(body.permissions)
        ? body.permissions.filter(
          (p): p is string => typeof p === 'string')
        : []);
    }).catch(() => null);
    cache.set(key, pending);
  }
  return pending;
}

/** Xoá cache để nút Thử lại tải lại permission thật. */
export function clearMyPermissionsCache(identity?: Identity): void {
  if (identity) cache.delete(cacheKey(identity));
  else cache.clear();
}

export type PermissionStatus = 'loading' | 'ready' | 'error';

export interface PermissionState {
  status: PermissionStatus;
  /** Rỗng khi loading/error (fail-closed). */
  permissions: Set<string>;
}

const AREA_GROUPS: Record<AppArea, string[]> = {
  design: ['admin', 'access-design', 'access-modeling',
    'access-modeling-write'],
  work: ['admin', 'access-forms'],
  hub: ['admin', 'access-hub', 'access-hub-readonly'],
  // Backend Inspect read: access-inspect/access-design/admin.
  inspect: ['admin', 'access-inspect', 'access-design', 'access-hub'],
};

/** Ghi Inspect (backend InspectAccessControl): access-inspect/admin;
 * access-design một mình là chỉ đọc. Permission mịn tương đương. */
export function canWriteInspectGroups(groups: string): boolean {
  const set = new Set((groups ?? '').split(',')
    .map((g) => g.trim()).filter(Boolean));
  return set.has('admin') || set.has('access-inspect')
    || set.has('inspect:instance:update')
    || set.has('inspect:*:*') || set.has('inspect:*');
}

/** Ghi Design/Org (backend RbacSurfaceGate DESIGN write):
 * access-modeling-write/admin; access-design một mình là chỉ đọc. */
export function canWriteDesignGroups(groups: string): boolean {
  const set = new Set((groups ?? '').split(',')
    .map((g) => g.trim()).filter(Boolean));
  return set.has('admin') || set.has('access-modeling-write')
    || set.has('design:model:update')
    || set.has('design:*:*') || set.has('design:*');
}

export function legacyAreaAllowed(
  identity: Identity, area: AppArea,
): boolean {
  const groups = (identity.groups ?? '').split(',')
    .map((g) => g.trim());
  return AREA_GROUPS[area].some((g) => groups.includes(g));
}

const EMPTY: ReadonlySet<string> = new Set();

export function useMyPermissions(
  identity: Identity, reloadKey = 0,
): PermissionState {
  const key = `${cacheKey(identity)}#${reloadKey}`;
  const [state, setState] = useState<PermissionState>(
    { status: 'loading', permissions: new Set() });
  useEffect(() => {
    let cancelled = false;
    // Đổi identity: về loading ngay, không giữ menu của user trước.
    setState({ status: 'loading', permissions: new Set() });
    void loadMyPermissions(identity).then((permissions) => {
      if (cancelled) return;
      setState(permissions === null
        ? { status: 'error', permissions: new Set() }
        : { status: 'ready', permissions });
    });
    return () => { cancelled = true; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key]);
  return state;
}

// Context để App tải một lần rồi chia cho mọi shell; shell đứng
// riêng (test/preview) tự tải qua hook và vẫn fail-closed.
const PermissionsContext = createContext<PermissionState | null>(null);

export function PermissionsProvider({ value, children }: {
  value: PermissionState;
  children: ReactNode;
}) {
  return createElement(PermissionsContext.Provider,
    { value }, children);
}

export function usePermissions(identity: Identity): PermissionState {
  const fromContext = useContext(PermissionsContext);
  const own = useMyPermissions(identity);
  return fromContext ?? own;
}

/**
 * Grant khớp permission cần: segment `*` khớp một cấp, `*` ở cuối
 * khớp các cấp còn lại (hub:* , hub:*:*:*). Permission hiệu lực từ
 * backend đã là khoá cụ thể; wildcard chỉ để mô phỏng/grant thô
 * không làm lệch selector.
 */
export function permissionMatches(
  grant: string, needed: string,
): boolean {
  const g = grant.split(':');
  const n = needed.split(':');
  if (g.length > n.length) {
    // Grant dài hơn chỉ khớp khi phần thừa là wildcard.
    if (!g.slice(n.length).every((segment) => segment === '*')) {
      return false;
    }
  }
  return n.every((segment, i) => {
    if (i < g.length) return g[i] === '*' || g[i] === segment;
    return g[g.length - 1] === '*';
  });
}

export function hasPermission(
  permissions: ReadonlySet<string>, needed: string,
): boolean {
  for (const grant of permissions) {
    if (permissionMatches(grant, needed)) return true;
  }
  return false;
}

export function hasAnyPermission(
  permissions: ReadonlySet<string>, needed: readonly string[],
): boolean {
  return needed.some((key) => hasPermission(permissions, key));
}

// ---- Mapping tập trung: điều hướng -> permission Xem ----

export type AppArea = 'design' | 'work' | 'hub' | 'inspect';
export type DesignView = 'models' | 'records' | 'graphs' | 'org'
  | 'identity' | 'ledger' | 'logs' | 'import' | 'schedule';
export type WorkSection = 'home' | 'work' | 'tasks' | 'reports'
  | 'dashboards' | 'documents';
export type HubSectionKey = 'instances' | 'health' | 'jobs'
  | 'incidents' | 'deployments' | 'content' | 'indexes'
  | 'tenant-variables' | 'panels' | 'identity' | 'audit' | 'ledger' | 'logs'
  | 'housekeeping' | 'security' | 'environment';
export type SecurityTabKey = 'roles' | 'oauth' | 'secret';

/**
 * Permission Xem của từng mục điều hướng. Mục hiện khi user có
 * BẤT KỲ permission nào trong danh sách (trừ ghi chú riêng).
 * Admin/secret/audit: không có permission tương ứng = ẩn hoàn
 * toàn, không hiện dạng disabled.
 */
export const NAV_PERMISSIONS = {
  designViews: {
    models: ['design:model:view', 'design:app:view',
      'design:workspace:view'],
    records: ['data:record:view'],
    graphs: ['datagraph:graph:view', 'design:model:view'],
    org: ['identity:group:view', 'identity:user:view'],
    // Danh tính là bề mặt quản trị IdP: mọi fetch của panel nằm dưới
    // /api/identity/admin nên RbacEnforceInterceptor đòi
    // identity:provider:admin (nhóm admin/access-identity-admin).
    // Quyền xem danh bạ (identity:user:view, identity:group:view) mở
    // GET /api/identity/users nhưng KHÔNG đọc được panel này — giữ
    // chúng ở đây khiến Designer thấy tile rồi rơi vào bảng 403.
    // Route guard App.tsx đẩy caller không có quyền về view được phép
    // đầu tiên; ai chỉ xem danh bạ thì dùng Work/Org như trước.
    identity: ['identity:provider:admin'],
    // Đóng kỳ kế toán: quyền xem sổ/đóng kỳ của module ledger.
    ledger: ['ledger:close:view', 'ledger:book:view',
      'ledger:balance:view'],
    // Nhật ký service-registry: gate backend là design:model:view;
    // hub:log:read chỉ mở Hub>Nhật ký, không kéo topbar Design.
    logs: ['design:model:view', 'audit:log:view'],
    // Import là hành động ghi: chỉ xem thì ẩn.
    import: ['design:model:create', 'design:model:update'],
    schedule: ['schedule:schedule:view', 'schedule:calendar:view'],
  } satisfies Record<DesignView, string[]>,
  workSections: {
    // home suy ra từ các section còn lại, không có permission riêng.
    home: [] as string[],
    work: ['work:case:view'],
    tasks: ['work:task:view'],
    reports: ['work:task:view', 'work:case:view'],
    dashboards: ['dashboard:dashboard:view'],
    documents: ['work:document:view'],
  } satisfies Record<WorkSection, string[]>,
  hubSections: {
    instances: ['hub:instance:work:read'],
    health: ['hub:system:read'],
    jobs: ['hub:job:read'],
    incidents: ['hub:incident:read'],
    deployments: ['hub:deployment:read'],
    content: ['hub:content:read'],
    indexes: ['hub:index:read'],
    'tenant-variables': ['hub:tenant-variable:read'],
    // Registry chưa có hub:panel:<panel>:read nên me/permissions
    // không trả được; proxy là cặp content+batch mà reader/
    // hub-admin đều có (xem visibleHubSections).
    panels: ['hub:content:read'],
    identity: ['hub:identity:read'],
    audit: ['hub:permission:audit:read', 'audit:log:view'],
    ledger: ['ledger:balance:view', 'ledger:journal:view', 'hub:access:read'],
    logs: ['hub:log:read'],
    housekeeping: ['hub:instance:housekeeping:read'],
    security: ['hub:secret:read', 'hub:oauth:read',
      'hub:role:read', 'identity:role:view',
      'identity:role:admin'],
    environment: ['hub:environment:read',
      'identity:provider:admin'],
  } satisfies Record<HubSectionKey, string[]>,
  securityTabs: {
    roles: ['hub:role:read', 'identity:role:view',
      'identity:role:admin'],
    oauth: ['hub:oauth:read', 'hub:oauth:write'],
    secret: ['hub:secret:read', 'hub:secret:write'],
  } satisfies Record<SecurityTabKey, string[]>,
} as const;

/** Hành động ghi/quản trị: có Xem mà thiếu các quyền này = readonly. */
export const CAPABILITY_PERMISSIONS = {
  designWrite: ['design:model:create', 'design:model:update',
    'design:workspace:create', 'design:app:create'],
  designPublish: ['design:model:publish'],
  governanceView: ['governance:app:view', 'governance:policy:view',
    'governance:git:view', 'governance:app:approve'],
  workCreate: ['work:case:create', 'work:task:update'],
  workWrite: ['work:case:update', 'work:task:update',
    'work:task:complete', 'work:task:assign'],
  dashboardWrite: ['dashboard:dashboard:create',
    'dashboard:dashboard:update', 'dashboard:dashboard:delete'],
  documentWrite: ['work:document:create', 'work:document:delete'],
  slaView: ['sla:sla:view'],
  slaWrite: ['sla:sla:update', 'sla:sla:delete'],
  inspectWrite: ['inspect:instance:update',
    'inspect:variable:update'],
  inspectDelete: ['inspect:instance:delete'],
  // Dựng lại chỉ mục tìm kiếm: gate backend là Design write.
  searchRebuild: ['design:model:update', 'design:model:create',
    'hub:index:rebuild'],
  hubIndexRebuild: ['hub:index:rebuild'],
  hubHousekeepingExecute: ['hub:instance:housekeeping:execute'],
  hubInstanceMigrate: ['hub:instance:work:migrate'],
  hubTenantVariableWrite: ['hub:tenant-variable:write'],
  hubEnvironmentWrite: ['hub:environment:write'],
  securityWrite: {
    roles: ['hub:role:write', 'identity:role:admin'],
    oauth: ['hub:oauth:write'],
    secret: ['hub:secret:write'],
  } satisfies Record<SecurityTabKey, string[]>,
} as const;

export type Capability = Exclude<keyof typeof CAPABILITY_PERMISSIONS,
  'securityWrite'>;

export function can(
  permissions: ReadonlySet<string>, capability: Capability,
): boolean {
  return hasAnyPermission(
    permissions, CAPABILITY_PERMISSIONS[capability]);
}

export function canWriteSecurityTab(
  permissions: ReadonlySet<string>, tab: SecurityTabKey,
): boolean {
  return hasAnyPermission(
    permissions, CAPABILITY_PERMISSIONS.securityWrite[tab]);
}

// ---- Selector thuần (test được không cần render) ----

export const DESIGN_VIEWS: DesignView[] = [
  'models', 'records', 'graphs', 'org', 'identity', 'ledger',
  'logs', 'import', 'schedule'];
export const WORK_SECTIONS: WorkSection[] = [
  'home', 'work', 'tasks', 'reports', 'dashboards', 'documents'];
export const HUB_SECTION_KEYS: HubSectionKey[] = [
  'instances', 'health', 'jobs', 'incidents', 'deployments',
  'content', 'indexes', 'tenant-variables', 'panels', 'identity',
  'audit', 'ledger', 'logs', 'housekeeping', 'security', 'environment'];
export const SECURITY_TABS: SecurityTabKey[] = [
  'roles', 'oauth', 'secret'];

export function visibleDesignViews(
  permissions: ReadonlySet<string> = EMPTY,
): DesignView[] {
  return DESIGN_VIEWS.filter((view) => hasAnyPermission(
    permissions, NAV_PERMISSIONS.designViews[view]));
}

export function visibleWorkSections(
  permissions: ReadonlySet<string> = EMPTY,
): WorkSection[] {
  const rest = WORK_SECTIONS.filter((section) => section !== 'home'
    && hasAnyPermission(
      permissions, NAV_PERMISSIONS.workSections[section]));
  return rest.length > 0 ? ['home', ...rest] : [];
}

/**
 * Section Hub hiện theo permission hiệu lực. `groups` chỉ để cộng
 * grant panel tường minh (hub:panel:<panel>:read) mà registry
 * chưa đăng ký; group legacy (access-hub…) KHÔNG tự mở section.
 */
export function visibleHubSections(
  permissions: ReadonlySet<string> = EMPTY,
  groups = '',
): HubSectionKey[] {
  const panelGrant = groups.split(',').map((g) => g.trim())
    .some((g) => /^hub:panel:[a-z-]+:read$/.test(g)
      || g === 'hub:panel:*:read');
  return HUB_SECTION_KEYS.filter((section) => {
    if (section === 'panels') {
      // Proxy reader/hub-admin: cần cả content + batch; hoặc
      // grant panel tường minh trong groups.
      return panelGrant
        || (hasPermission(permissions, 'hub:content:read')
          && hasPermission(permissions, 'hub:batch:read'));
    }
    return hasAnyPermission(
      permissions, NAV_PERMISSIONS.hubSections[section]);
  });
}

export function visibleSecurityTabs(
  permissions: ReadonlySet<string> = EMPTY,
): SecurityTabKey[] {
  return SECURITY_TABS.filter((tab) => hasAnyPermission(
    permissions, NAV_PERMISSIONS.securityTabs[tab]));
}

/** Khu vực topbar suy ra từ mục con được thấy, không tự mở. */
export function visibleAreas(
  permissions: ReadonlySet<string> = EMPTY,
  groups = '',
): Record<AppArea, boolean> {
  return {
    // Topbar Design chỉ mở khi thấy Models; quyền phụ trợ của
    // Work (danh bạ/org/bản ghi) không kéo user Work sang Design.
    design: visibleDesignViews(permissions).includes('models'),
    work: visibleWorkSections(permissions).length > 0,
    hub: visibleHubSections(permissions, groups).length > 0,
    inspect: hasPermission(permissions, 'inspect:instance:view'),
  };
}

/** R111 runtime theo role: studio (admin/dev/designer) thấy
 * Design/Work/Hub/Inspect + switcher preview; app user chỉ có
 * Work thì Application cover toàn UI, ẩn menu hệ thống/Tạo mới;
 * không quyền nào = none (màn không quyền). Admin preview ép app. */
export type RuntimeShellMode = 'studio' | 'app' | 'none';
export function runtimeShellMode(
  permissions: ReadonlySet<string> = EMPTY,
  groups = '',
  previewAsAppUser = false,
): RuntimeShellMode {
  const areas = visibleAreas(permissions, groups);
  if (!Object.values(areas).some(Boolean)) return 'none';
  const studio = areas.design || areas.hub || areas.inspect;
  if (studio && !previewAsAppUser) return 'studio';
  return areas.work ? 'app' : 'none';
}
export function isStudioUser(
  permissions: ReadonlySet<string> = EMPTY, groups = '',
): boolean {
  return runtimeShellMode(permissions, groups) === 'studio';
}

/** Loại kết quả Ctrl-K Work được thấy theo permission Xem. */
export function visibleWorkSearchTypes(
  permissions: ReadonlySet<string> = EMPTY,
): ('case' | 'process' | 'task')[] {
  const types: ('case' | 'process' | 'task')[] = [];
  if (hasPermission(permissions, 'work:case:view')) {
    types.push('case', 'process');
  }
  if (hasPermission(permissions, 'work:task:view')) {
    types.push('task');
  }
  return types;
}

/** Mục Ctrl-K Hub/Inspect được thấy theo section tương ứng. */
export function hubSearchTypeVisible(
  permissions: ReadonlySet<string>, type: string, groups = '',
): boolean {
  const sections = visibleHubSections(permissions, groups);
  switch (type) {
    case 'tenant-variables':
      return sections.includes('tenant-variables');
    case 'incidents':
      return sections.includes('incidents');
    case 'decisions':
    case 'master-data':
    case 'form-instances':
    case 'action-instances':
    case 'sequence-values':
      return sections.includes('panels');
    case 'sla-audit':
      return sections.includes('panels')
        && hasPermission(permissions, 'sla:sla:view');
    case 'task':
      return hasPermission(permissions, 'work:task:view');
    case 'case':
    case 'process':
      return hasPermission(permissions, 'inspect:instance:view')
        || sections.includes('instances');
    default:
      return false;
  }
}

// ---- Tương thích ngược (selector cũ) ----

export function useSlaAllowed(identity: Identity): boolean {
  const { permissions } = usePermissions(identity);
  return can(permissions, 'slaView');
}

export function useVisibleAreas(
  identity: Identity,
): Record<AppArea, boolean> {
  const { permissions } = usePermissions(identity);
  return visibleAreas(permissions, identity.groups);
}
