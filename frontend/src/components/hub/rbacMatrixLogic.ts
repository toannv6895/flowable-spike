import type { MessageKey } from '../../i18n';
import type {
  GrantEffect, PermissionAccess,
} from './rbacLogic';

// Ma trận phân quyền theo khu vực × hành động. Mỗi ô gom một
// hoặc vài permission thật trong catalog registry; ô không có
// permission tương ứng để trống (—), không tự chế quyền mới.
// Đọc/ghi một lượt qua API ma trận backend
// (GET /api/rbac/matrix, POST /api/rbac/matrix/cells); backend
// vẫn đi qua đường feature-centric từng hàng nên duyệt hai
// người + gán trực tiếp có hạn do backend quyết.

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
  /** Hiệu lực gán trực tiếp chọn cho người dùng/nhóm:
   * allow/deny/none, áp cho mọi permission đích. */
  userEdits: Record<string, GrantEffect>;
  groupEdits: Record<string, GrantEffect>;
  /** Chỉ chủ thể/vai người dùng đã chạm mới vào diff: trạng
   * thái lệch nhau giữa các permission đích hiện none nhưng
   * không bị xoá ngầm khi áp thay đổi khác. */
  touchedRoles: Set<string>;
  touchedUsers: Set<string>;
  touchedGroups: Set<string>;
}

function uniformEffect(
  effects: (GrantEffect | undefined)[],
): GrantEffect {
  const values = new Set(effects.map((effect) => effect ?? 'none'));
  return values.size === 1 ? [...values][0] : 'none';
}

/** Trạng thái đầu của picker ô/hàng: vai/chủ thể chỉ hiện
 * allow/deny khi đồng nhất trên mọi permission đích; lệch
 * nhau = none (chọn lại sẽ áp đồng nhất, không chạm thì giữ
 * nguyên từng permission). */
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
    roleEdits[roleKey] = uniformEffect(
      entries.map((entry) => entry?.effect));
  }
  const subjectEdits = (
    subjectType: string,
  ): Record<string, GrantEffect> => {
    const ids = [...new Set(accesses.flatMap((access) =>
      access.subjects
        .filter((subject) => subject.subjectType === subjectType
          && subject.direct)
        .map((subject) => subject.subjectId)))];
    const edits: Record<string, GrantEffect> = {};
    for (const subjectId of ids) {
      edits[subjectId] = uniformEffect(accesses.map((access) =>
        access.subjects.find((subject) =>
          subject.subjectType === subjectType
          && subject.subjectId === subjectId)?.directEffect
          ?? (access.subjects.some((subject) =>
            subject.subjectType === subjectType
            && subject.subjectId === subjectId
            && subject.direct) ? 'allow' : 'none')));
    }
    return edits;
  };
  return {
    roleEdits,
    lockedRoles,
    userEdits: subjectEdits('user'),
    groupEdits: subjectEdits('group'),
    touchedRoles: new Set(),
    touchedUsers: new Set(),
    touchedGroups: new Set(),
  };
}

export interface PickerChange {
  permission: string;
  roleChanges: { roleKey: string; effect: GrantEffect }[];
  subjectChanges: {
    subjectType: string; subjectId: string;
    effect: GrantEffect;
  }[];
}

/** Diff picker so với access thật, tách theo từng permission
 * đích. Chỉ vai/chủ thể đã chạm và thật sự lệch hiệu lực hiện
 * tại của permission đó mới vào diff. */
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
        && state.touchedRoles.has(role.roleKey)
        && (state.roleEdits[role.roleKey] ?? 'none')
          !== role.effect)
      .map((role) => ({
        roleKey: role.roleKey,
        effect: state.roleEdits[role.roleKey] ?? 'none',
      }));
    const subjectChanges: PickerChange['subjectChanges'] = [];
    const picked: [string, Record<string, GrantEffect>,
      Set<string>][] = [
      ['user', state.userEdits, state.touchedUsers],
      ['group', state.groupEdits, state.touchedGroups],
    ];
    for (const [subjectType, edits, touched] of picked) {
      for (const subjectId of touched) {
        const effect = edits[subjectId] ?? 'none';
        const current = access.subjects.find((subject) =>
          subject.subjectType === subjectType
          && subject.subjectId === subjectId);
        const currentEffect = current?.directEffect
          ?? (current?.direct ? 'allow' : 'none');
        if (effect !== currentEffect) {
          subjectChanges.push({ subjectType, subjectId, effect });
        }
      }
    }
    if (roleChanges.length > 0 || subjectChanges.length > 0) {
      changes.push({ permission, roleChanges, subjectChanges });
    }
  }
  return changes;
}

/** Một ô ghi của POST /api/rbac/matrix/cells. */
export interface MatrixCellChange {
  permission: string;
  roleKey?: string;
  subjectType?: string;
  subjectId?: string;
  effect: GrantEffect;
}

/** Gộp diff picker thành một lô ô ghi một lượt. */
export function pickerCells(
  changes: PickerChange[],
): MatrixCellChange[] {
  return changes.flatMap((change) => [
    ...change.roleChanges.map((role) => ({
      permission: change.permission,
      roleKey: role.roleKey,
      effect: role.effect,
    })),
    ...change.subjectChanges.map((subject) => ({
      permission: change.permission,
      subjectType: subject.subjectType,
      subjectId: subject.subjectId,
      effect: subject.effect,
    })),
  ]);
}

/** Lý do + hạn gán chỉ bắt buộc khi cấp trực tiếp người dùng
 * hoặc quyền nhạy cảm; vai/nhóm thường không hạn, lý do tuỳ
 * chọn (audit). Chọn hạn tạm thời thì lý do thành bắt buộc —
 * kiểm ở nơi gọi khi đã có hạn. */
export function needsAssignTerms(
  changes: PickerChange[],
  sensitivePermissions: Set<string>,
): boolean {
  return changes.some((change) => change.subjectChanges.some(
    (subject) => subject.subjectType === 'user'
      || sensitivePermissions.has(change.permission)));
}

// --- Adapter GET /api/rbac/matrix một lượt --------------------
// Hàng backend = một permission; chuyển về PermissionAccess
// nội bộ để tổng hợp ô khu vực × hành động và picker dùng
// chung một hình dạng dữ liệu.

function asRecord(value: unknown): Record<string, unknown> {
  return value && typeof value === 'object' && !Array.isArray(value)
    ? value as Record<string, unknown> : {};
}

function asArray(value: unknown): Record<string, unknown>[] {
  return Array.isArray(value)
    ? value.map(asRecord) : [];
}

function asText(value: unknown): string | null {
  return typeof value === 'string' && value.trim()
    ? value : null;
}

function asEffect(value: unknown): GrantEffect {
  const text = String(value ?? '').toLowerCase()
    .replace(/^wildcard-/, '');
  return text === 'allow' || text === 'deny' ? text : 'none';
}

/** Ma trận backend -> access theo permission (một lượt đọc). */
export function matrixToAccess(
  raw: unknown,
): Record<string, PermissionAccess> {
  const root = asRecord(raw);
  const roleColumns = new Map(asArray(root.roles).map((role) => [
    asText(role.roleKey) ?? '',
    {
      displayName: asText(role.displayName),
      system: role.system === true,
      managed: role.managed === true,
    },
  ]));
  const result: Record<string, PermissionAccess> = {};
  for (const row of asArray(root.rows)) {
    const permission = asText(row.permission);
    if (!permission) continue;
    const roles = asArray(row.roleCells).flatMap((cell) => {
      const roleKey = asText(cell.roleKey);
      if (!roleKey) return [];
      const column = roleColumns.get(roleKey);
      const wildcard = cell.wildcard === true;
      const system = column?.system ?? false;
      const managed = column?.managed ?? false;
      return [{
        roleKey,
        displayName: column?.displayName ?? roleKey,
        effect: asEffect(cell.effect),
        source: asText(cell.source),
        system,
        managed,
        wildcard,
        locked: cell.locked === true || system || managed
          || wildcard,
        publishedEffect: asEffect(cell.publishedEffect),
        draftEffect: cell.draftEffect == null
          ? null : asEffect(cell.draftEffect),
        pendingApproval: cell.pendingApprovalId != null,
      }];
    });
    const subjects = [
      ...asArray(row.userCells),
      ...asArray(row.groupCells),
    ].flatMap((cell) => {
      const subjectId = asText(cell.subjectId);
      const subjectType = asText(cell.subjectType);
      if (!subjectId || !subjectType) return [];
      const directEffect = asEffect(cell.directEffect);
      return [{
        subjectType,
        subjectId,
        via: (Array.isArray(cell.viaRoleKeys)
          ? cell.viaRoleKeys : [])
          .map(asText)
          .filter((entry): entry is string => Boolean(entry)),
        effect: asEffect(cell.effect),
        direct: directEffect !== 'none',
        directEffect,
        expiresAt: asText(cell.expiresAt),
      }];
    });
    result[permission] = {
      permission,
      description: asText(row.description),
      sensitive: row.sensitive === true,
      roles,
      subjects,
    };
  }
  return result;
}
