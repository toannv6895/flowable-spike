import type { MessageKey } from '../../i18n';

// Logic thuần RBAC Hub + Môi trường (contract:
// docs/hub-rbac-environment-contract.md). Backend vai trò/subdomain
// chưa hợp nhất trên main 2026-12-24: UI gọi API thật trước, 404/503
// thì dùng dữ liệu mẫu tại chỗ và gắn nhãn "Dữ liệu mẫu" rõ ràng.

export type PermAction = 'view' | 'edit' | 'delete';
export const PERM_ACTIONS: PermAction[] = ['view', 'edit', 'delete'];

export type PermissionMap = Record<string, PermAction[]>;

export interface HubRole {
  id: string;
  name: string;
  description?: string | null;
  /** Vai hệ thống: không xoá, ma trận khoá. */
  system?: boolean;
  version: number;
  permissions: PermissionMap;
  userIds: string[];
  groupIds: string[];
}

export interface PermissionScreen {
  id: string;
  labelKey: MessageKey;
}

export interface PermissionModule {
  id: string;
  labelKey: MessageKey;
  screens: PermissionScreen[];
}

/** Ma trận theo module/màn hình [own-decision: catalog cố định ở
 * frontend cho tới khi backend trả catalog riêng]. */
export const PERMISSION_MODULES: PermissionModule[] = [
  {
    id: 'design', labelKey: 'hub.permModDesign',
    screens: [
      { id: 'design.models', labelKey: 'hub.permModels' },
      { id: 'design.forms', labelKey: 'hub.permForms' },
      { id: 'design.pages', labelKey: 'hub.permPages' },
      { id: 'design.sla', labelKey: 'hub.permSla' },
    ],
  },
  {
    id: 'work', labelKey: 'hub.permModWork',
    screens: [
      { id: 'work.tasks', labelKey: 'hub.permTasks' },
      { id: 'work.cases', labelKey: 'hub.permCases' },
      { id: 'work.dashboard', labelKey: 'hub.permDashboard' },
    ],
  },
  {
    id: 'hub', labelKey: 'common.hub',
    screens: [
      { id: 'hub.instances', labelKey: 'hub.sectionInstances' },
      { id: 'hub.jobs', labelKey: 'hub.sectionJobs' },
      { id: 'hub.deployments', labelKey: 'hub.sectionDeployments' },
      { id: 'hub.content', labelKey: 'hub.sectionContent' },
      { id: 'hub.audit', labelKey: 'hub.sectionAudit' },
      { id: 'hub.logs', labelKey: 'hub.sectionLogs' },
    ],
  },
  {
    id: 'inspect', labelKey: 'hub.permModInspect',
    screens: [
      { id: 'inspect.runtime', labelKey: 'hub.permInspectRuntime' },
    ],
  },
  {
    id: 'admin', labelKey: 'hub.permModAdmin',
    screens: [
      { id: 'admin.identity', labelKey: 'hub.sectionIdentity' },
      { id: 'admin.security', labelKey: 'hub.sectionSecurity' },
      { id: 'admin.environment', labelKey: 'hub.sectionEnvironment' },
    ],
  },
];

export const ALL_SCREENS: PermissionScreen[] =
  PERMISSION_MODULES.flatMap((m) => m.screens);

export function hasPerm(perms: PermissionMap, screen: string,
                        action: PermAction): boolean {
  return (perms[screen] ?? []).includes(action);
}

/**
 * Bật Sửa/Xoá kéo theo Xem; tắt Xem xoá cả Sửa/Xoá của màn đó.
 * Trả bản sao mới, không sửa map gốc.
 */
export function togglePermission(
  perms: PermissionMap, screen: string, action: PermAction,
  on: boolean,
): PermissionMap {
  const next: PermissionMap = {};
  for (const [key, value] of Object.entries(perms)) {
    next[key] = [...value];
  }
  if (!on && action === 'view') {
    delete next[screen];
    return next;
  }
  const current = new Set(next[screen] ?? []);
  if (on) {
    current.add(action);
    current.add('view');
  } else {
    current.delete(action);
  }
  const ordered = PERM_ACTIONS.filter((a) => current.has(a));
  if (ordered.length === 0) delete next[screen];
  else next[screen] = ordered;
  return next;
}

export type ModuleState = 'all' | 'some' | 'none';

export function moduleState(perms: PermissionMap,
                            module: PermissionModule,
                            action: PermAction): ModuleState {
  const granted = module.screens
    .filter((s) => hasPerm(perms, s.id, action)).length;
  if (granted === 0) return 'none';
  return granted === module.screens.length ? 'all' : 'some';
}

export function toggleModule(
  perms: PermissionMap, module: PermissionModule,
  action: PermAction, on: boolean,
): PermissionMap {
  let next = perms;
  for (const screen of module.screens) {
    next = togglePermission(next, screen.id, action, on);
  }
  return next;
}

export function countPermissions(perms: PermissionMap): number {
  return Object.values(perms).reduce((sum, v) => sum + v.length, 0);
}

export function visibleScreenIds(perms: PermissionMap): string[] {
  return ALL_SCREENS.filter((s) => hasPerm(perms, s.id, 'view'))
    .map((s) => s.id);
}

export interface Simulation {
  roleNames: string[];
  /** Màn user thấy (Xem) kèm hành động hợp nhất mọi vai. */
  screens: { screen: PermissionScreen; module: PermissionModule;
    actions: PermAction[] }[];
  hiddenCount: number;
}

/** Mô phỏng: hợp nhất vai gán trực tiếp + vai qua nhóm của user. */
export function simulateUser(
  roles: HubRole[], userId: string, userGroups: string[],
): Simulation {
  const mine = roles.filter((role) => role.userIds.includes(userId)
    || role.groupIds.some((g) => userGroups.includes(g)));
  const union: PermissionMap = {};
  for (const role of mine) {
    for (const [screen, actions] of Object.entries(role.permissions)) {
      const merged = new Set([...(union[screen] ?? []), ...actions]);
      union[screen] = PERM_ACTIONS.filter((a) => merged.has(a));
    }
  }
  const screens = PERMISSION_MODULES.flatMap((module) =>
    module.screens
      .filter((s) => hasPerm(union, s.id, 'view'))
      .map((screen) => ({
        screen, module, actions: union[screen.id] ?? [],
      })));
  return {
    roleNames: mine.map((r) => r.name),
    screens,
    hiddenCount: ALL_SCREENS.length - screens.length,
  };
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
  /** Domain gốc do backend trả; thiếu thì UI suy từ hostname. */
  domain?: string | null;
  version: number;
  sso: {
    mode: SsoMode;
    issuerUri?: string | null;
    clientId?: string | null;
    clientSecretRef?: string | null;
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
  return !(sso.clientId ?? '').trim()
    || !/^secret:\/\/\S+$/.test((sso.clientSecretRef ?? '').trim());
}

// --- Dữ liệu mẫu (chỉ khi API chưa sẵn sàng) ----------------------

const all = (screens: string[], actions: PermAction[]):
    PermissionMap => Object.fromEntries(
      screens.map((s) => [s, [...actions]]));

const ids = (moduleId: string): string[] =>
  PERMISSION_MODULES.find((m) => m.id === moduleId)!
    .screens.map((s) => s.id);

export function seedRoles(): HubRole[] {
  return [
    {
      id: 'role-admin', name: 'Quản trị viên', system: true, version: 1,
      description: 'Toàn quyền',
      permissions: all(ALL_SCREENS.map((s) => s.id),
        ['view', 'edit', 'delete']),
      userIds: ['olivia'], groupIds: ['admin'],
    },
    {
      id: 'role-hub-operator', name: 'Vận hành Hub', version: 1,
      description: 'Vận hành phiên chạy, việc nền, triển khai',
      permissions: {
        ...all(ids('hub'), ['view', 'edit']),
        'hub.audit': ['view'],
        'inspect.runtime': ['view', 'edit'],
        'work.dashboard': ['view'],
      },
      userIds: ['minh.ops'], groupIds: ['access-hub'],
    },
    {
      id: 'role-designer', name: 'Thiết kế viên', version: 1,
      description: 'Thiết kế mô hình, biểu mẫu, trang mẫu',
      permissions: {
        ...all(ids('design'), ['view', 'edit']),
        'design.models': ['view', 'edit', 'delete'],
        'work.tasks': ['view'],
        'work.cases': ['view'],
      },
      userIds: ['lan.design'], groupIds: ['access-design'],
    },
    {
      id: 'role-auditor', name: 'Kiểm toán viên', version: 1,
      description: 'Chỉ xem kiểm toán và nhật ký',
      permissions: {
        'hub.audit': ['view'],
        'hub.logs': ['view'],
        'work.dashboard': ['view'],
      },
      userIds: ['tuan.audit'], groupIds: [],
    },
    {
      id: 'role-staff', name: 'Nhân viên xử lý', version: 1,
      description: 'Xử lý việc và hồ sơ được giao',
      permissions: {
        'work.tasks': ['view', 'edit'],
        'work.cases': ['view', 'edit'],
        'work.dashboard': ['view'],
      },
      userIds: [], groupIds: ['approvers'],
    },
  ];
}

export const MOCK_DIRECTORY = {
  users: [
    { id: 'olivia', label: 'Olivia', groups: ['admin'] },
    { id: 'minh.ops', label: 'Minh (vận hành)', groups: ['access-hub'] },
    { id: 'lan.design', label: 'Lan (thiết kế)', groups: ['access-design'] },
    { id: 'tuan.audit', label: 'Tuấn (kiểm toán)', groups: [] as string[] },
    { id: 'ha.staff', label: 'Hà (xử lý)', groups: ['approvers'] },
  ],
  groups: [
    { id: 'admin', label: 'admin' },
    { id: 'access-hub', label: 'access-hub' },
    { id: 'access-design', label: 'access-design' },
    { id: 'approvers', label: 'approvers' },
    { id: 'managers', label: 'managers' },
  ],
};

/** Subdomain đã có người dùng trong dữ liệu mẫu. */
export const MOCK_TAKEN_SUBDOMAINS = new Set(['acme', 'demo', 'test']);

export function seedEnvironment(): HubEnvironment {
  return {
    subdomain: 'cong-ty-abc', domain: 'example.com', version: 1,
    sso: {
      mode: 'oidc',
      issuerUri: 'https://login.example.com/realms/cong-ty-abc',
      clientId: 'orchestrate-web',
      clientSecretRef: 'secret://sso/client-secret',
      scopes: 'openid profile email',
      emailDomains: 'congtyabc.vn',
    },
  };
}
