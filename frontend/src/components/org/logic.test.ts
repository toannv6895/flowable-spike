import { describe, expect, it } from 'vitest';
import {
  activeDelegate, approvalLocal, buildOrgPayload, buildTree, normalizeApproval,
  normalizeDelegates, normalizePositions, normalizeResolve, normalizeTree,
  normalizeUnits, normalizeUsers, resolveLocal, seedOrgData,
} from './logic';
import { RESOLVE_RULES } from './types';

describe('org normalize', () => {
  it('chấp nhận alias field và envelope list', () => {
    expect(normalizeUnits({ items: [
      { code: 'hq', displayName: 'HQ', parentCode: null, managerId: 'tuan' },
      { id: 7, name: 'Credit', parentUnitId: 'hq' },
      { name: 'thiếu id' },
    ] })).toEqual([
      {
        id: 'hq', name: 'HQ', code: 'hq', parentId: null,
        parentCode: null, managerUserId: 'tuan',
      },
      {
        id: '7', name: 'Credit', code: undefined, parentId: 'hq',
        parentCode: null, managerUserId: null,
      },
    ]);
    expect(normalizePositions([{ code: 'mgr', title: 'Manager', limit: '500' }])[0])
      .toMatchObject({ id: 'mgr', code: 'mgr', name: 'Manager', authorityLimit: 500 });
    expect(normalizeUsers([{ userId: 'lan', fullName: 'Lan', reportsTo: 'minh' }])[0])
      .toMatchObject({ id: 'lan', name: 'Lan', managerUserId: 'minh' });
    expect(normalizeDelegates([{
      delegatorUserId: 'lan', delegateId: 'minh',
      startDate: '2026-12-01', endDate: '2026-12-31',
    }])[0]).toMatchObject({
      id: 'lan->minh', delegatorUserId: 'lan', delegateUserId: 'minh',
      startsAt: '2026-12-01', endsAt: '2026-12-31',
    });
  });

  it('payload đúng shape BE (OrgModels): code/authorityLimit/userId/startsAt không mất cột', () => {
    const units = normalizeUnits([
      {
        id: 1, tenantId: 'default', code: 'branch', name: 'Branch',
        parentId: null, parentCode: null, managerUserId: 'director1',
        type: 'BRANCH', active: true, sortOrder: 1, description: null,
        childCount: 1, userCount: 1, validFrom: null, validTo: null,
        activeNow: true,
      },
      {
        id: 2, tenantId: 'default', code: 'credit', name: 'Credit',
        parentId: 1, parentCode: 'branch', managerUserId: 'manager1',
        type: 'DEPARTMENT', active: true, sortOrder: 2, description: null,
        childCount: 0, userCount: 2, validFrom: null, validTo: null,
        activeNow: true,
      },
    ]);
    expect(units[1]).toMatchObject({
      id: '2', code: 'credit', parentId: '1', parentCode: 'branch',
      managerUserId: 'manager1',
    });

    const positions = normalizePositions([{
      id: 3, tenantId: 'default', code: 'manager', name: 'Manager',
      orgUnitId: 2, orgUnitCode: 'credit', level: 3,
      authorityLimit: 500_000_000, currency: 'VND', active: true,
      description: null, holderUserIds: ['manager1'],
    }]);
    // code không bị id số che; authorityLimit (không phải approvalLimit).
    expect(positions[0]).toMatchObject({
      id: '3', code: 'manager', unitId: '2', unitCode: 'credit',
      level: 3, authorityLimit: 500_000_000,
    });

    const users = normalizeUsers([
      {
        id: 11, tenantId: 'default', userId: 'officer1',
        displayName: 'Officer One', name: 'Officer One',
        email: 'officer1@example.com', orgUnitId: 2, orgUnitCode: 'credit',
        managerUserId: 'manager1', positionCodes: ['officer'],
        primaryPositionCode: 'officer', level: 2,
        authorityLimit: 100_000_000, active: true,
      },
      {
        id: 12, tenantId: 'default', userId: 'manager1',
        displayName: 'Manager One', name: 'Manager One', email: null,
        orgUnitId: 2, orgUnitCode: 'credit', managerUserId: 'director1',
        positionCodes: ['manager', 'officer'], primaryPositionCode: null,
        level: 3, authorityLimit: 500_000_000, active: true,
      },
    ]);
    // id = userId nghiệp vụ, không phải id số 11/12.
    expect(users.map((u) => u.id)).toEqual(['officer1', 'manager1']);
    expect(users[0]).toMatchObject({
      name: 'Officer One', unitId: '2', unitCode: 'credit',
      positionCode: 'officer', managerUserId: 'manager1',
    });
    // Thiếu primaryPositionCode thì lấy positionCodes[0].
    expect(users[1].positionCode).toBe('manager');

    const delegates = normalizeDelegates([{
      id: 5, tenantId: 'default', delegatorUserId: 'manager1',
      delegateUserId: 'director1', scope: 'APPROVAL', reason: 'Leave',
      startsAt: '2026-12-01T00:00:00Z', endsAt: '2026-12-31T00:00:00Z',
      active: true, enabled: true, activeNow: true,
    }]);
    expect(delegates[0]).toMatchObject({
      id: '5', delegatorUserId: 'manager1', delegateUserId: 'director1',
      scope: 'APPROVAL',
      startsAt: '2026-12-01T00:00:00Z', endsAt: '2026-12-31T00:00:00Z',
      active: true,
    });
  });

  it('tree từ API: mảng root, object root, shape lạ → null', () => {
    expect(normalizeTree([{ id: 1, code: 'branch', name: 'Branch', children: [
      { id: 2, code: 'credit', name: 'Credit', children: [] },
    ] }])).toEqual([{
      id: '1', name: 'Branch', code: 'branch',
      children: [{ id: '2', name: 'Credit', code: 'credit', children: [] }],
    }]);
    expect(normalizeTree({ roots: [{ id: 'hq' }] })?.[0].id).toBe('hq');
    expect(normalizeTree({ nope: true })).toBeNull();
    expect(normalizeTree([])).toBeNull();
  });

  it('resolve/approval đúng shape BE: ResolveView + managerChain/reasons', () => {
    expect(normalizeResolve({
      userId: 'manager1', rule: 'assigneeManager', fallback: false,
      audit: 'manager of officer1 is manager1', requestedUserId: 'officer1',
      originalUserId: 'manager1', delegateApplied: false,
      positionCode: null, amount: null, limit: 500_000_000, level: 3,
    })).toEqual([{
      userId: 'manager1', name: undefined, positionName: undefined,
      unitName: undefined, via: 'assigneeManager',
      audit: 'manager of officer1 is manager1', fallback: false,
    }]);
    // Không resolve được: userId null nhưng giữ audit.
    expect(normalizeResolve({
      userId: null, rule: 'authority', fallback: true,
      audit: 'no target resolved',
    })[0]).toMatchObject({ userId: '', audit: 'no target resolved' });
    expect(normalizeResolve(null)).toEqual([]);

    const approval = normalizeApproval({
      allowed: false,
      reasons: ['LIMIT_EXCEEDED: amount 600000000 exceeds authority limit 500000000 of manager1'],
      requiredLevel: 4, limit: 500_000_000,
      managerChain: ['manager1', 'director1'],
      approverId: 'manager1', initiatorId: 'officer1',
      amount: 600_000_000, suggestedApproverId: 'director1',
    });
    expect(approval).toMatchObject({
      allowed: false, approverUserId: 'manager1', initiatorId: 'officer1',
      requiredLevel: 4, limit: 500_000_000,
      suggestedApproverId: 'director1', extra: {},
    });
    expect(approval.reasons).toHaveLength(1);
    expect(approval.chain.map((s) => s.userId)).toEqual(['manager1', 'director1']);
  });
});

describe('org payload CRUD đúng DTO BE', () => {
  const units = normalizeUnits([
    { id: 1, code: 'branch', name: 'Branch', parentId: null },
    { id: 2, code: 'credit', name: 'Credit', parentId: 1 },
  ]);

  it('units: code/parentId số/parentCode/managerUserId', () => {
    expect(buildOrgPayload('units', {
      code: 'risk', name: 'Risk', parentId: '1', managerUserId: 'director1',
    }, units)).toEqual({
      code: 'risk', name: 'Risk', parentId: 1, parentCode: 'branch',
      managerUserId: 'director1',
    });
    expect(buildOrgPayload('units', {
      code: 'branch', name: 'Branch', parentId: '', managerUserId: '',
    }, units)).toMatchObject({ parentId: null, parentCode: '', managerUserId: '' });
  });

  it('positions: code/orgUnitId/orgUnitCode/authorityLimit', () => {
    expect(buildOrgPayload('positions', {
      code: 'manager', name: 'Manager', unitId: '2', level: '3',
      authorityLimit: '500000000',
    }, units)).toEqual({
      code: 'manager', name: 'Manager', orgUnitId: 2, orgUnitCode: 'credit',
      level: 3, authorityLimit: 500_000_000,
    });
  });

  it('users: userId/displayName/orgUnit*/positionCodes', () => {
    expect(buildOrgPayload('users', {
      id: 'officer1', name: 'Officer One', email: 'o@example.com',
      unitId: '2', positionCode: 'officer', managerUserId: 'manager1',
      employeeId: 'NV-001',
    }, units)).toEqual({
      userId: 'officer1', displayName: 'Officer One', email: 'o@example.com',
      orgUnitId: 2, orgUnitCode: 'credit', managerUserId: 'manager1',
      positionCodes: ['officer'], employeeId: 'NV-001',
    });
    expect(buildOrgPayload('users', {
      id: 'x', name: 'X', email: '', unitId: '', positionCode: '',
      managerUserId: '',
    }, units)).toMatchObject({
      orgUnitId: null, orgUnitCode: '', positionCodes: [],
    });
  });

  it('delegates: delegatorUserId/scope/startsAt/endsAt', () => {
    expect(buildOrgPayload('delegates', {
      delegatorUserId: 'manager1', delegateUserId: 'director1',
      scope: 'APPROVAL', startsAt: '2026-12-01', endsAt: '2026-12-31',
      reason: 'Leave',
    }, units)).toEqual({
      delegatorUserId: 'manager1', delegateUserId: 'director1',
      scope: 'APPROVAL', reason: 'Leave',
      startsAt: '2026-12-01', endsAt: '2026-12-31',
    });
  });
});

describe('org tree + resolve local (4 rule BE)', () => {
  const data = seedOrgData();

  it('RESOLVE_RULES khớp BE', () => {
    expect([...RESOLVE_RULES]).toEqual([
      'assigneeManager', 'orgUnitManager', 'position', 'authority',
    ]);
  });

  it('buildTree: parent thiếu/vòng lặp thành root, không mất node', () => {
    const tree = buildTree([
      ...data.units,
      { id: 'orphan', name: 'Orphan', parentId: 'missing' },
      { id: 'loop-a', name: 'A', parentId: 'loop-b' },
      { id: 'loop-b', name: 'B', parentId: 'loop-a' },
    ]);
    const ids: string[] = [];
    const walk = (nodes: typeof tree) => nodes.forEach((node) => {
      ids.push(node.id);
      walk(node.children);
    });
    walk(tree);
    expect(ids.sort()).toEqual(
      [...data.units.map((u) => u.id), 'orphan', 'loop-a', 'loop-b'].sort());
    expect(tree.find((n) => n.id === 'hq')?.children.map((n) => n.id).sort())
      .toEqual(['credit', 'ops', 'risk']);
  });

  it('assigneeManager: manager trực tiếp; orgUnitManager: manager unit leo cây', () => {
    // at ngoài khoảng delegate seed (lan→minh 12/2026) cho ổn định theo ngày chạy.
    const at = new Date('2027-01-05');
    expect(resolveLocal(data, 'assigneeManager', 'olivia', { at })
      .map((s) => s.userId)).toEqual(['lan']);
    // Trong khoảng delegate: target lan được chuyển sang minh như BE.
    expect(resolveLocal(data, 'assigneeManager', 'olivia',
      { at: new Date('2026-12-17') }).map((s) => s.userId)).toEqual(['minh']);
    expect(resolveLocal(data, 'assigneeManager', 'tuan')).toEqual([]);
    expect(resolveLocal(data, 'assigneeManager', 'không-có')).toEqual([]);
    expect(resolveLocal(data, 'orgUnitManager', 'olivia', { at }).map((s) => s.userId))
      .toEqual(['lan']);
    // Lan quản unit của chính mình → leo lên unit cha (minh).
    expect(resolveLocal(data, 'orgUnitManager', 'lan', { at }).map((s) => s.userId))
      .toEqual(['minh']);
    // Rule cũ không còn hợp lệ.
    expect(resolveLocal(data, 'escalation', 'olivia')).toEqual([]);
    expect(resolveLocal(data, 'manager', 'olivia')).toEqual([]);
  });

  it('position: holder theo positionCode; authority: limit đủ, loại initiator', () => {
    expect(resolveLocal(data, 'position', 'olivia', { positionCode: 'head' })
      .map((s) => s.userId)).toEqual(['minh']);
    expect(resolveLocal(data, 'position', 'olivia', {})).toEqual([]);
    // 100tr: covering sort level→limit như BE → ops-manager (L3, 200tr, đức)
    // trước manager (L3, 500tr, lan); initiator olivia bị loại.
    expect(resolveLocal(data, 'authority', 'olivia', { amount: 100_000_000 })
      .map((s) => s.userId)).toEqual(['duc']);
    // Sort level → authorityLimit như BE: risk-head (L4, 1 tỷ, hà)
    // trước head (L4, 2 tỷ, minh).
    expect(resolveLocal(data, 'authority', 'olivia', { amount: 1_000_000_000 })
      .map((s) => s.userId)).toEqual(['ha']);
    expect(resolveLocal(data, 'authority', 'olivia', {})).toEqual([]);
  });

  it('delegate chỉ khi trong khoảng ngày và áp lên target resolve', () => {
    expect(activeDelegate(data, 'lan', new Date('2026-12-17'))?.delegateUserId)
      .toBe('minh');
    expect(activeDelegate(data, 'lan', new Date('2027-01-05'))).toBeUndefined();
    // Ngày test chạy có thể ngoài 12/2026 nên không assert qua resolveLocal.
  });
});

describe('org approval local (approver/initiator)', () => {
  const data = seedOrgData();

  it('trong limit của approver, khác initiator', () => {
    const result = approvalLocal(data, 'lan', 'olivia', 100_000_000);
    expect(result.allowed).toBe(true);
    expect(result.approverUserId).toBe('lan');
    expect(result.limit).toBe(500_000_000);
    expect(result.chain.map((s) => s.userId)).toEqual(['lan', 'minh', 'tuan']);
    expect(result.reasons[0]).toContain('WITHIN_LIMIT');
  });

  it('vượt limit → không duyệt, có suggested + requiredLevel', () => {
    const result = approvalLocal(data, 'lan', 'olivia', 1_000_000_000);
    expect(result.allowed).toBe(false);
    expect(result.requiredLevel).toBe(4);
    expect(result.suggestedApproverId).toBe('ha');
    expect(result.reasons[0]).toContain('LIMIT_EXCEEDED');
  });

  it('approver trùng initiator → segregation of duties', () => {
    const result = approvalLocal(data, 'olivia', 'olivia', 10_000_000);
    expect(result.allowed).toBe(false);
    expect(result.reasons.join(' ')).toContain('SEGREGATION_OF_DUTIES');
  });

  it('vượt mọi limit → không duyệt được', () => {
    const result = approvalLocal(data, 'tuan', 'olivia', 99_000_000_000);
    expect(result.allowed).toBe(false);
    expect(result.requiredLevel).toBeNull();
    expect(result.reasons.join(' ')).toContain('NO_POSITION_COVERS_AMOUNT');
  });
});

describe('org seed', () => {
  it('mọi tham chiếu seed đều tồn tại', () => {
    const data = seedOrgData();
    const unitIds = new Set(data.units.map((u) => u.id));
    const positionCodes = new Set(data.positions.map((p) => p.code));
    const userIds = new Set(data.users.map((u) => u.id));
    for (const unit of data.units) {
      if (unit.parentId) expect(unitIds.has(unit.parentId)).toBe(true);
      if (unit.managerUserId) expect(userIds.has(unit.managerUserId)).toBe(true);
    }
    for (const position of data.positions) {
      if (position.unitId) expect(unitIds.has(position.unitId)).toBe(true);
    }
    for (const user of data.users) {
      if (user.unitId) expect(unitIds.has(user.unitId)).toBe(true);
      if (user.positionCode) expect(positionCodes.has(user.positionCode)).toBe(true);
      if (user.managerUserId) expect(userIds.has(user.managerUserId)).toBe(true);
    }
    for (const delegate of data.delegates) {
      expect(userIds.has(delegate.delegatorUserId)).toBe(true);
      expect(userIds.has(delegate.delegateUserId)).toBe(true);
    }
  });
});
