import { describe, expect, it } from 'vitest';
import type { PermissionAccess } from './rbacLogic';
import {
  MATRIX_ACTIONS, MATRIX_ROWS, cellSummary, matrixPermissions,
  pickerChanges, pickerInitialState, rowPermissions,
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
        direct: true },
      { subjectType: 'group', subjectId: 'g1', via: ['direct'],
        direct: true },
    ]),
    'design:app:view': access('design:app:view', [
      role('designer', 'none'), role('auditor', 'none'),
      role('admin', 'allow', { locked: true, system: true }),
    ], [
      { subjectType: 'user', subjectId: 'u1', via: ['direct'],
        direct: true },
    ]),
  };
  const permissions = ['design:model:view', 'design:app:view'];

  it('vai lệch hiệu lực giữa các permission về none, vai khoá giữ khoá', () => {
    const state = pickerInitialState(permissions, byPermission);
    expect(state.roleEdits.designer).toBe('none');
    expect(state.roleEdits.auditor).toBe('none');
    expect(state.lockedRoles.has('admin')).toBe(true);
    // u1 gán trực tiếp cả hai; g1 chỉ một nên không tick sẵn.
    expect(state.pickedUsers).toEqual(['u1']);
    expect(state.pickedGroups).toEqual([]);
  });

  it('diff tách theo permission, bỏ vai khoá, gán/gỡ chủ thể', () => {
    const state = pickerInitialState(permissions, byPermission);
    state.roleEdits.designer = 'allow';
    state.roleEdits.admin = 'deny';
    state.pickedGroups = ['g1'];
    state.pickedUsers = [];
    const changes = pickerChanges(
      permissions, byPermission, state);
    expect(changes).toEqual([
      {
        permission: 'design:model:view',
        roleChanges: [],
        subjectChanges: [
          { subjectType: 'user', subjectId: 'u1',
            action: 'remove' },
        ],
      },
      {
        permission: 'design:app:view',
        roleChanges: [
          { roleKey: 'designer', effect: 'allow' },
        ],
        subjectChanges: [
          { subjectType: 'user', subjectId: 'u1',
            action: 'remove' },
          { subjectType: 'group', subjectId: 'g1',
            action: 'assign' },
        ],
      },
    ]);
  });

  it('không đổi gì thì không có thay đổi nào để áp dụng', () => {
    const single = ['design:model:view'];
    const state = pickerInitialState(single, byPermission);
    expect(pickerChanges(single, byPermission, state)).toEqual([]);
  });
});
