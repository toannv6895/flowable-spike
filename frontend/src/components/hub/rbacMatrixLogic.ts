import type { MessageKey } from '../../i18n';
import type {
  GrantEffect, PermissionAccess,
} from './rbacLogic';

// Ma trận phân quyền theo khu vực × hành động. Mỗi ô gom một
// hoặc vài permission thật trong catalog registry; ô không có
// permission tương ứng để trống (—), không tự chế quyền mới.
// Sửa ô/hàng đi qua cùng API feature-centric
// (/api/rbac/permissions/{key}/changes) cho từng permission
// trong ô/hàng, nên duyệt hai người + gán trực tiếp có hạn
// vẫn do backend quyết.

export type MatrixAction =
  'create' | 'update' | 'delete' | 'view' | 'export'
  | 'approve' | 'admin';

export const MATRIX_ACTIONS: {
  action: MatrixAction; labelKey: MessageKey;
}[] = [
  { action: 'create', labelKey: 'hub.matrixCreate' },
  { action: 'update', labelKey: 'hub.permEdit' },
  { action: 'delete', labelKey: 'hub.permDelete' },
  { action: 'view', labelKey: 'hub.permView' },
  { action: 'export', labelKey: 'hub.matrixExport' },
  { action: 'approve', labelKey: 'hub.matrixApprove' },
  { action: 'admin', labelKey: 'hub.matrixAdmin' },
];

export interface MatrixRow {
  id: string;
  labelKey: MessageKey;
  cells: Record<MatrixAction, string[]>;
}

const row = (
  id: string, labelKey: MessageKey,
  cells: Partial<Record<MatrixAction, string[]>>,
): MatrixRow => ({
  id, labelKey,
  cells: {
    create: [], update: [], delete: [], view: [],
    export: [], approve: [], admin: [], ...cells,
  },
});

export const MATRIX_ROWS: MatrixRow[] = [
  row('log', 'hub.matrixRowLog', {
    view: ['audit:log:view', 'hub:log:read'],
    export: ['audit:log:export'],
    admin: ['hub:audit:backfill'],
  }),
  row('dashboard', 'hub.permDashboard', {
    create: ['dashboard:dashboard:create'],
    update: ['dashboard:dashboard:update'],
    delete: ['dashboard:dashboard:delete'],
    view: ['dashboard:dashboard:view'],
  }),
  row('sla', 'hub.permSla', {
    update: ['sla:sla:update'],
    delete: ['sla:sla:delete'],
    view: ['sla:sla:view'],
  }),
  row('work', 'hub.matrixRowWork', {
    create: ['work:case:create'],
    update: ['work:case:update', 'work:task:update'],
    delete: ['work:case:delete', 'work:task:delete'],
    view: ['work:case:view', 'work:task:view'],
    // Duyệt việc trong catalog là hoàn thành việc; mô tả thật
    // của permission hiện trong picker để không hiểu nhầm.
    approve: ['work:task:complete'],
    admin: ['work:task:assign'],
  }),
  row('design', 'hub.matrixRowDesign', {
    create: [
      'design:model:create', 'design:app:create',
      'design:workspace:create',
    ],
    update: [
      'design:model:update', 'design:app:update',
      'design:workspace:update',
    ],
    delete: [
      'design:model:delete', 'design:app:delete',
      'design:workspace:delete',
    ],
    view: [
      'design:model:view', 'design:app:view',
      'design:workspace:view',
    ],
    approve: ['governance:app:approve', 'design:model:publish'],
    admin: ['governance:policy:admin'],
  }),
  row('hub', 'hub.matrixRowHub', {
    update: ['hub:definition:update', 'hub:tenant-variable:write'],
    delete: [
      'hub:content:delete', 'hub:deployment:delete',
      'hub:job:delete',
    ],
    view: [
      'hub:content:read', 'hub:definition:read',
      'hub:deployment:read', 'hub:system:read',
    ],
    admin: [
      'hub:oauth:write', 'hub:secret:write',
      'hub:environment:write', 'hub:role:write',
    ],
  }),
  row('inspect', 'hub.matrixRowInspect', {
    update: ['inspect:instance:update', 'inspect:variable:update'],
    delete: ['inspect:instance:delete'],
    view: ['inspect:instance:view'],
  }),
];

/** Mọi permission xuất hiện trong ma trận, không trùng. */
export function matrixPermissions(
  rows: MatrixRow[] = MATRIX_ROWS,
): string[] {
  return [...new Set(rows.flatMap((item) =>
    MATRIX_ACTIONS.flatMap(({ action }) => item.cells[action])))];
}

/** Permission của một hàng (mọi cột), không trùng. */
export function rowPermissions(item: MatrixRow): string[] {
  return [...new Set(MATRIX_ACTIONS.flatMap(
    ({ action }) => item.cells[action]))];
}

export interface CellSummary {
  allowRoles: number;
  denyRoles: number;
  allowSubjects: number;
  /** Có ít nhất một permission chưa tải được access. */
  incomplete: boolean;
}

/** Đếm vai/người-nhóm được phép và vai bị chặn trong một ô,
 * khử trùng theo vai/chủ thể khi ô gom nhiều permission. */
export function cellSummary(
  permissions: string[],
  accessByPermission: Record<string, PermissionAccess>,
): CellSummary {
  const allowRoles = new Set<string>();
  const denyRoles = new Set<string>();
  const allowSubjects = new Set<string>();
  let incomplete = false;
  for (const permission of permissions) {
    const access = accessByPermission[permission];
    if (!access) { incomplete = true; continue; }
    for (const role of access.roles) {
      if (role.managed) continue;
      if (role.effect === 'allow') allowRoles.add(role.roleKey);
      if (role.effect === 'deny') denyRoles.add(role.roleKey);
    }
    for (const subject of access.subjects) {
      if (subject.effect === 'deny') continue;
      allowSubjects.add(
        `${subject.subjectType}:${subject.subjectId}`);
    }
  }
  // Vai vừa allow ở permission này vừa deny ở permission khác
  // trong cùng ô: deny thắng khi hiển thị tổng.
  for (const roleKey of denyRoles) allowRoles.delete(roleKey);
  return {
    allowRoles: allowRoles.size,
    denyRoles: denyRoles.size,
    allowSubjects: allowSubjects.size,
    incomplete,
  };
}

export interface PickerState {
  /** Hiệu lực chọn cho từng vai (áp cho mọi permission đích). */
  roleEdits: Record<string, GrantEffect>;
  /** Vai bị khoá ở ít nhất một permission đích (hệ thống/
   * wildcard) — không sửa qua picker ma trận. */
  lockedRoles: Set<string>;
  pickedUsers: string[];
  pickedGroups: string[];
}

/** Trạng thái đầu của picker ô/hàng: vai chỉ hiện allow/deny
 * khi đồng nhất trên mọi permission đích; lệch nhau = none
 * (chọn lại sẽ áp đồng nhất). Chủ thể chỉ tick khi gán trực
 * tiếp ở mọi permission đích. */
export function pickerInitialState(
  permissions: string[],
  accessByPermission: Record<string, PermissionAccess>,
): PickerState {
  const accesses = permissions
    .map((permission) => accessByPermission[permission])
    .filter((access): access is PermissionAccess => Boolean(access));
  const roleKeys = [...new Set(accesses.flatMap((access) =>
    access.roles.filter((role) => !role.managed)
      .map((role) => role.roleKey)))];
  const roleEdits: Record<string, GrantEffect> = {};
  const lockedRoles = new Set<string>();
  for (const roleKey of roleKeys) {
    const entries = accesses.map((access) =>
      access.roles.find((role) => role.roleKey === roleKey));
    if (entries.some((entry) => entry?.locked)) {
      lockedRoles.add(roleKey);
    }
    const effects = new Set(entries.map(
      (entry) => entry?.effect ?? 'none'));
    roleEdits[roleKey] = effects.size === 1
      ? [...effects][0] : 'none';
  }
  const directInAll = (subjectType: string): string[] => {
    if (accesses.length === 0) return [];
    const [first, ...rest] = accesses;
    return first.subjects
      .filter((subject) => subject.direct
        && subject.subjectType === subjectType)
      .map((subject) => subject.subjectId)
      .filter((subjectId) => rest.every((access) =>
        access.subjects.some((subject) => subject.direct
          && subject.subjectType === subjectType
          && subject.subjectId === subjectId)));
  };
  return {
    roleEdits,
    lockedRoles,
    pickedUsers: directInAll('user'),
    pickedGroups: directInAll('group'),
  };
}

export interface PickerChange {
  permission: string;
  roleChanges: { roleKey: string; effect: GrantEffect }[];
  subjectChanges: {
    subjectType: string; subjectId: string;
    action: 'assign' | 'remove';
  }[];
}

/** Diff picker so với access thật, tách theo từng permission
 * đích để gọi API feature-centric cho từng permission. Chỉ
 * permission có thay đổi mới nằm trong kết quả. */
export function pickerChanges(
  permissions: string[],
  accessByPermission: Record<string, PermissionAccess>,
  state: PickerState,
): PickerChange[] {
  const changes: PickerChange[] = [];
  for (const permission of permissions) {
    const access = accessByPermission[permission];
    if (!access) continue;
    const roleChanges = access.roles
      .filter((role) => !role.managed && !role.locked
        && !state.lockedRoles.has(role.roleKey)
        && (state.roleEdits[role.roleKey] ?? 'none')
          !== role.effect)
      .map((role) => ({
        roleKey: role.roleKey,
        effect: state.roleEdits[role.roleKey] ?? 'none',
      }));
    const subjectChanges: PickerChange['subjectChanges'] = [];
    const picked: [string, string[]][] = [
      ['user', state.pickedUsers],
      ['group', state.pickedGroups],
    ];
    for (const [subjectType, pickedIds] of picked) {
      const direct = access.subjects
        .filter((subject) => subject.direct
          && subject.subjectType === subjectType)
        .map((subject) => subject.subjectId);
      for (const subjectId of pickedIds) {
        if (!direct.includes(subjectId)) {
          subjectChanges.push({
            subjectType, subjectId, action: 'assign',
          });
        }
      }
      for (const subjectId of direct) {
        if (!pickedIds.includes(subjectId)) {
          subjectChanges.push({
            subjectType, subjectId, action: 'remove',
          });
        }
      }
    }
    if (roleChanges.length > 0 || subjectChanges.length > 0) {
      changes.push({ permission, roleChanges, subjectChanges });
    }
  }
  return changes;
}
