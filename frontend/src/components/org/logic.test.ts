import { describe, expect, it } from 'vitest';
import {
  activeDelegate, approvalLocal, buildTree, normalizeApproval,
  normalizeDelegates, normalizePositions, normalizeResolve, normalizeTree,
  normalizeUnits, normalizeUsers, resolveLocal, seedOrgData,
} from './logic';

describe('org normalize', () => {
  it('chấp nhận alias field và envelope list', () => {
    expect(normalizeUnits({ items: [
      { key: 'hq', displayName: 'HQ', parentKey: null, managerId: 'tuan' },
      { id: 7, name: 'Credit', parentUnitId: 'hq' },
      { name: 'thiếu id' },
    ] })).toEqual([
      { id: 'hq', key: 'hq', name: 'HQ', code: undefined, parentId: null, managerUserId: 'tuan' },
      { id: '7', key: undefined, name: 'Credit', code: undefined, parentId: 'hq', managerUserId: null },
    ]);
    expect(normalizePositions([{ key: 'mgr', title: 'Manager', limit: '500' }])[0])
      .toMatchObject({ id: 'mgr', name: 'Manager', approvalLimit: 500 });
    expect(normalizeUsers([{ userId: 'lan', fullName: 'Lan', reportsTo: 'minh' }])[0])
      .toMatchObject({ id: 'lan', name: 'Lan', managerUserId: 'minh' });
    expect(normalizeDelegates([{
      userId: 'lan', delegateId: 'minh', startDate: '2026-12-01', endDate: '2026-12-31',
    }])[0]).toMatchObject({
      id: 'lan->minh', delegateUserId: 'minh',
      fromDate: '2026-12-01', toDate: '2026-12-31',
    });
  });

  it('tree từ API: mảng root, object root, shape lạ → null', () => {
    expect(normalizeTree([{ id: 'hq', name: 'HQ', children: [
      { key: 'cr', name: 'Credit' },
    ] }])).toEqual([{
      id: 'hq', name: 'HQ', code: undefined,
      children: [{ id: 'cr', name: 'Credit', code: undefined, children: [] }],
    }]);
    expect(normalizeTree({ roots: [{ id: 'hq' }] })?.[0].id).toBe('hq');
    expect(normalizeTree({ nope: true })).toBeNull();
    expect(normalizeTree([])).toBeNull();
  });

  it('resolve/approval nhiều shape response', () => {
    expect(normalizeResolve([{ userId: 'lan', name: 'Lan' }, 'minh'])
      .map((s) => s.userId)).toEqual(['lan', 'minh']);
    expect(normalizeResolve({ chain: [{ id: 'lan' }] })[0].userId).toBe('lan');
    expect(normalizeResolve({ userId: 'lan' })[0].userId).toBe('lan');
    expect(normalizeResolve(null)).toEqual([]);
    const approval = normalizeApproval({
      canApprove: true, approverId: 'minh', level: 4,
      chain: [{ userId: 'lan' }], currency: 'VND', nested: { x: 1 },
    });
    expect(approval).toMatchObject({
      allowed: true, approverUserId: 'minh', requiredLevel: 4,
      extra: { currency: 'VND' },
    });
    expect(approval.chain[0].userId).toBe('lan');
  });
});

describe('org tree + resolve local', () => {
  const data = seedOrgData();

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

  it('escalation leo manager chain, manager chỉ 1 cấp', () => {
    expect(resolveLocal(data, 'escalation', 'olivia').map((s) => s.userId))
      .toEqual(['lan', 'minh', 'tuan']);
    expect(resolveLocal(data, 'manager', 'olivia').map((s) => s.userId))
      .toEqual(['lan']);
    expect(resolveLocal(data, 'escalation', 'tuan')).toEqual([]);
    expect(resolveLocal(data, 'escalation', 'không-có')).toEqual([]);
  });

  it('unitManager leo cây unit, bỏ chính mình', () => {
    expect(resolveLocal(data, 'unitManager', 'olivia').map((s) => s.userId))
      .toEqual(['lan', 'minh', 'tuan']);
    expect(resolveLocal(data, 'unitManager', 'lan').map((s) => s.userId))
      .toEqual(['minh', 'tuan']);
  });

  it('delegate chỉ khi trong khoảng ngày', () => {
    expect(activeDelegate(data, 'lan', new Date('2026-12-17'))?.delegateUserId)
      .toBe('minh');
    expect(activeDelegate(data, 'lan', new Date('2027-01-05'))).toBeUndefined();
    expect(resolveLocal(data, 'delegate', 'olivia')).toEqual([]);
  });
});

describe('org approval local', () => {
  const data = seedOrgData();

  it('trong limit của chính user', () => {
    const result = approvalLocal(data, 'olivia', 10_000_000);
    expect(result.allowed).toBe(true);
    expect(result.approverUserId).toBe('olivia');
  });

  it('vượt limit thì leo tới người đủ limit', () => {
    const result = approvalLocal(data, 'olivia', 1_000_000_000);
    expect(result.allowed).toBe(true);
    expect(result.approverUserId).toBe('minh');
    expect(result.requiredLevel).toBe(4);
    expect(result.chain.map((s) => s.userId))
      .toEqual(['olivia', 'lan', 'minh', 'tuan']);
  });

  it('vượt mọi limit → không duyệt được', () => {
    const result = approvalLocal(data, 'olivia', 99_000_000_000);
    expect(result.allowed).toBe(false);
    expect(result.approverUserId).toBeUndefined();
  });
});

describe('org seed', () => {
  it('mọi tham chiếu seed đều tồn tại', () => {
    const data = seedOrgData();
    const unitIds = new Set(data.units.map((u) => u.id));
    const positionIds = new Set(data.positions.map((p) => p.id));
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
      if (user.positionId) expect(positionIds.has(user.positionId)).toBe(true);
      if (user.managerUserId) expect(userIds.has(user.managerUserId)).toBe(true);
    }
    for (const delegate of data.delegates) {
      expect(userIds.has(delegate.userId)).toBe(true);
      expect(userIds.has(delegate.delegateUserId)).toBe(true);
    }
  });
});
