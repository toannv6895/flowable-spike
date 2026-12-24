import { describe, expect, it } from 'vitest';
import type { PermissionAccess } from './rbacLogic';
import {
  MATRIX_ACTIONS, MATRIX_ROWS, cellSummary, matrixPermissions,
  matrixToAccess, needsAssignTerms, pickerCells, pickerChanges,
  pickerInitialState, rowPermissions,
} from './rbacMatrixLogic';

function access(
  permission: string,
  roles: PermissionAccess['roles'],
  subjects: PermissionAccess['subjects'] = [],
): PermissionAccess {
  return { permission, roles, subjects };
}

const role = (
  roleKey: string, effect: 'allow' | 'deny' | 'none',
  extra: Partial<PermissionAccess['roles'][number]> = {},
) => ({
  roleKey, displayName: roleKey, effect, locked: false, ...extra,
});

describe('ma trận khu vực × hành động', () => {
  it('đủ 7 hàng log/dashboard/SLA/Work/Design/Hub/Inspect', () => {
    expect(MATRIX_ROWS.map((item) => item.id)).toEqual([
      'log', 'dashboard', 'sla', 'work', 'design', 'hub',
      'inspect',
    ]);
    expect(MATRIX_ACTIONS.map((item) => item.action)).toEqual([
      'create', 'update', 'delete', 'view', 'export',
      'approve', 'admin',
    ]);
  });

  it('mọi ô chỉ chứa permission dạng module:resource:action', () => {
    for (const permission of matrixPermissions()) {
      expect(permission.split(':')).toHaveLength(3);
      expect(permission).not.toContain('*');
    }
    expect(matrixPermissions()).toContain('audit:log:export');
    expect(matrixPermissions()).toContain('sla:sla:view');
    expect(matrixPermissions()).toContain('inspect:instance:view');
  });

  it('ô không có permission tương ứng để trống, không chế quyền', () => {
    const log = MATRIX_ROWS[0];
    expect(log.cells.create).toEqual([]);
    expect(log.cells.delete).toEqual([]);
    const dashboard = MATRIX_ROWS[1];
    expect(dashboard.cells.export).toEqual([]);
    expect(dashboard.cells.admin).toEqual([]);
  });

  it('permission một hàng không trùng giữa các cột', () => {
    for (const item of MATRIX_ROWS) {
      const all = MATRIX_ACTIONS.flatMap(
        ({ action }) => item.cells[action]);
      expect(rowPermissions(item)).toHaveLength(
        new Set(all).size);
    }
  });
});

describe('tổng hợp ô', () => {
  it('khử trùng vai/chủ thể, deny thắng allow cùng vai', () => {
    const byPermission = {
      'work:case:view': access('work:case:view', [
        role('operator', 'allow'), role('auditor', 'allow'),
        role('blocked', 'deny'),
        role('feat-work-case-view', 'allow', { managed: true }),
      ], [
        { subjectType: 'user', subjectId: 'u1', via: ['operator'],
          direct: false },
      ]),
      'work:task:view': access('work:task:view', [
        role('operator', 'deny'), role('auditor', 'allow'),
      ], [
        { subjectType: 'user', subjectId: 'u1', via: ['auditor'],
          direct: false },
        { subjectType: 'group', subjectId: 'g1', via: [],
          direct: true },
      ]),
    };
    expect(cellSummary(
      ['work:case:view', 'work:task:view'], byPermission))
      .toEqual({
        allowRoles: 1, denyRoles: 2, allowSubjects: 2,
        incomplete: false,
      });
  });

  it('thiếu access một permission thì đánh dấu chưa đủ', () => {
    expect(cellSummary(['sla:sla:view'], {}).incomplete)
      .toBe(true);
  });
});

describe('picker ô/hàng', () => {
  const byPermission = {
    'design:model:view': access('design:model:view', [
      role('designer', 'allow'), role('auditor', 'none'),
      role('admin', 'allow', { locked: true, system: true }),
    ], [
      { subjectType: 'user', subjectId: 'u1', via: ['direct'],
        direct: true, directEffect: 'allow' },
      { subjectType: 'group', subjectId: 'g1', via: ['direct'],
        direct: true, directEffect: 'deny' },
    ]),
    'design:app:view': access('design:app:view', [
      role('designer', 'none'), role('auditor', 'none'),
      role('admin', 'allow', { locked: true, system: true }),
    ], [
      { subjectType: 'user', subjectId: 'u1', via: ['direct'],
        direct: true, directEffect: 'allow' },
    ]),
  };
  const permissions = ['design:model:view', 'design:app:view'];

  it('vai lệch hiệu lực giữa các permission về none, vai khoá giữ khoá', () => {
    const state = pickerInitialState(permissions, byPermission);
    expect(state.roleEdits.designer).toBe('none');
    expect(state.roleEdits.auditor).toBe('none');
    expect(state.lockedRoles.has('admin')).toBe(true);
    // u1 gán trực tiếp allow cả hai; g1 deny chỉ một
    // permission nên hiện none (lệch nhau).
    expect(state.userEdits).toEqual({ u1: 'allow' });
    expect(state.groupEdits).toEqual({ g1: 'none' });
  });

  it('diff tách theo permission, bỏ vai khoá, chủ thể allow/deny/none', () => {
    const state = pickerInitialState(permissions, byPermission);
    state.roleEdits.designer = 'allow';
    state.touchedRoles.add('designer');
    state.roleEdits.admin = 'deny';
    state.touchedRoles.add('admin');
    state.groupEdits.g1 = 'allow';
    state.touchedGroups.add('g1');
    state.userEdits.u1 = 'none';
    state.touchedUsers.add('u1');
    const changes = pickerChanges(
      permissions, byPermission, state);
    expect(changes).toEqual([
      {
        permission: 'design:model:view',
        roleChanges: [],
        subjectChanges: [
          { subjectType: 'user', subjectId: 'u1',
            effect: 'none' },
          { subjectType: 'group', subjectId: 'g1',
            effect: 'allow' },
        ],
      },
      {
        permission: 'design:app:view',
        roleChanges: [
          { roleKey: 'designer', effect: 'allow' },
        ],
        subjectChanges: [
          { subjectType: 'user', subjectId: 'u1',
            effect: 'none' },
          { subjectType: 'group', subjectId: 'g1',
            effect: 'allow' },
        ],
      },
    ]);
    // Một lô ô ghi cho POST /api/rbac/matrix/cells.
    expect(pickerCells(changes)).toContainEqual({
      permission: 'design:app:view', roleKey: 'designer',
      effect: 'allow',
    });
    expect(pickerCells(changes)).toContainEqual({
      permission: 'design:model:view', subjectType: 'group',
      subjectId: 'g1', effect: 'allow',
    });
  });

  it('không chạm thì trạng thái lệch không bị xoá ngầm', () => {
    const state = pickerInitialState(permissions, byPermission);
    expect(pickerChanges(permissions, byPermission, state))
      .toEqual([]);
  });

  it('không đổi gì thì không có thay đổi nào để áp dụng', () => {
    const single = ['design:model:view'];
    const state = pickerInitialState(single, byPermission);
    expect(pickerChanges(single, byPermission, state)).toEqual([]);
  });
});

describe('adapter GET /api/rbac/matrix một lượt', () => {
  it('hàng permission -> access, khoá hệ thống/wildcard, direct deny', () => {
    const access = matrixToAccess({
      roles: [
        { roleKey: 'admin', displayName: 'Quản trị',
          system: true, managed: false },
        { roleKey: 'operator', displayName: 'Vận hành',
          system: false, managed: false },
        { roleKey: 'feat-work-case-view', displayName: 'feat',
          system: false, managed: true },
      ],
      rows: [{
        permission: 'work:case:view', description: 'Xem hồ sơ',
        sensitive: false,
        roleCells: [
          { roleKey: 'admin', effect: 'allow',
            publishedEffect: 'wildcard-allow', draftEffect: null,
            wildcard: true, locked: false, source: '*:*:*' },
          { roleKey: 'operator', effect: 'deny',
            publishedEffect: 'deny', draftEffect: 'allow',
            wildcard: false, locked: false, source: null },
          { roleKey: 'feat-work-case-view', effect: 'allow',
            publishedEffect: 'allow', draftEffect: null,
            wildcard: false, locked: true, source: null },
        ],
        userCells: [{
          subjectType: 'user', subjectId: 'u1', effect: 'deny',
          directEffect: 'deny',
          viaRoleKeys: ['featdeny-work-case-view'],
          expiresAt: '2027-01-01T00:00:00Z',
        }],
        groupCells: [{
          subjectType: 'group', subjectId: 'g1', effect: 'allow',
          directEffect: 'none', viaRoleKeys: ['operator'],
          expiresAt: null,
        }],
      }],
    });
    const row = access['work:case:view'];
    expect(row.roles.map((role) => [role.roleKey, role.locked]))
      .toEqual([['admin', true], ['operator', false],
        ['feat-work-case-view', true]]);
    expect(row.roles[1].effect).toBe('deny');
    expect(row.subjects[0]).toMatchObject({
      subjectId: 'u1', direct: true, directEffect: 'deny',
    });
    expect(row.subjects[1]).toMatchObject({
      subjectId: 'g1', direct: false, directEffect: 'none',
    });
  });
});

describe('lý do/hạn gán theo loại cấp quyền', () => {
  const change = (subjectType: string) => [{
    permission: 'sla:sla:view', roleChanges: [],
    subjectChanges: [{ subjectType, subjectId: 'x',
      effect: 'allow' as const }],
  }];
  it('nhóm thường không bắt buộc, người dùng/nhạy cảm bắt buộc',
    () => {
      expect(needsAssignTerms(change('group'), new Set()))
        .toBe(false);
      expect(needsAssignTerms(change('user'), new Set()))
        .toBe(true);
      expect(needsAssignTerms(change('group'),
        new Set(['sla:sla:view']))).toBe(true);
      expect(needsAssignTerms([], new Set())).toBe(false);
    });
});
