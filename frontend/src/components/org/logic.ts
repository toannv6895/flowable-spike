import {
  ApprovalResult, OrgData, OrgDelegate, OrgPosition, OrgTreeNode, OrgUnit,
  OrgUser, ResolveStep,
} from './types';

// Normalize response API (chấp nhận alias field phổ biến), dựng cây,
// resolve escalation + approval check phía client cho seed fallback.

type Rec = Record<string, unknown>;

function rec(value: unknown): Rec {
  return value && typeof value === 'object' && !Array.isArray(value)
    ? value as Rec : {};
}

function str(...values: unknown[]): string | undefined {
  for (const value of values) {
    if (value != null && String(value).trim() !== '') return String(value);
  }
  return undefined;
}

function num(...values: unknown[]): number | null {
  for (const value of values) {
    if (value == null || value === '') continue;
    const parsed = Number(value);
    if (Number.isFinite(parsed)) return parsed;
  }
  return null;
}

function list(value: unknown): unknown[] {
  if (Array.isArray(value)) return value;
  const record = rec(value);
  for (const key of ['items', 'data', 'content', 'results']) {
    if (Array.isArray(record[key])) return record[key] as unknown[];
  }
  return [];
}

export function normalizeUnits(value: unknown): OrgUnit[] {
  return list(value).map((raw) => {
    const r = rec(raw);
    const id = str(r.id, r.key, r.code) ?? '';
    return {
      id,
      key: str(r.key),
      name: str(r.name, r.displayName, r.title) ?? id,
      code: str(r.code),
      parentId: str(r.parentId, r.parentKey, r.parentUnitId) ?? null,
      managerUserId: str(r.managerUserId, r.managerId, r.headUserId) ?? null,
    };
  }).filter((unit) => unit.id !== '');
}

export function normalizePositions(value: unknown): OrgPosition[] {
  return list(value).map((raw) => {
    const r = rec(raw);
    const id = str(r.id, r.key, r.code) ?? '';
    return {
      id,
      key: str(r.key),
      name: str(r.name, r.title, r.displayName) ?? id,
      unitId: str(r.unitId, r.unitKey, r.orgUnitId) ?? null,
      level: num(r.level, r.grade, r.rank),
      approvalLimit: num(r.approvalLimit, r.limit, r.maxAmount, r.approveLimit),
    };
  }).filter((position) => position.id !== '');
}

export function normalizeUsers(value: unknown): OrgUser[] {
  return list(value).map((raw) => {
    const r = rec(raw);
    const id = str(r.id, r.userId, r.username, r.key) ?? '';
    return {
      id,
      name: str(r.name, r.displayName, r.fullName) ?? id,
      email: str(r.email),
      unitId: str(r.unitId, r.unitKey, r.orgUnitId) ?? null,
      positionId: str(r.positionId, r.positionKey) ?? null,
      managerUserId: str(r.managerUserId, r.managerId, r.reportsTo) ?? null,
      active: typeof r.active === 'boolean' ? r.active : undefined,
    };
  }).filter((user) => user.id !== '');
}

export function normalizeDelegates(value: unknown): OrgDelegate[] {
  return list(value).map((raw) => {
    const r = rec(raw);
    const userId = str(r.userId, r.fromUserId, r.delegatorUserId) ?? '';
    const delegateUserId = str(
      r.delegateUserId, r.delegateId, r.toUserId, r.assigneeUserId) ?? '';
    return {
      id: str(r.id, r.key) ?? `${userId}->${delegateUserId}`,
      userId,
      delegateUserId,
      fromDate: str(r.fromDate, r.startDate, r.validFrom, r.from) ?? null,
      toDate: str(r.toDate, r.endDate, r.validTo, r.to) ?? null,
      reason: str(r.reason, r.note),
      active: typeof r.active === 'boolean' ? r.active : undefined,
    };
  }).filter((delegate) => delegate.userId !== '' && delegate.delegateUserId !== '');
}

export function normalizeTree(value: unknown): OrgTreeNode[] | null {
  const roots = Array.isArray(value) ? value
    : Array.isArray(rec(value).roots) ? rec(value).roots as unknown[]
    : Array.isArray(rec(value).children) ? [value]
    : rec(value).id != null || rec(value).key != null ? [value] : null;
  if (!roots) return null;
  const node = (raw: unknown): OrgTreeNode | null => {
    const r = rec(raw);
    const id = str(r.id, r.key, r.code);
    if (!id) return null;
    return {
      id,
      name: str(r.name, r.displayName, r.title) ?? id,
      code: str(r.code),
      children: list(r.children ?? r.units)
        .map(node).filter((child): child is OrgTreeNode => child != null),
    };
  };
  const tree = roots.map(node)
    .filter((root): root is OrgTreeNode => root != null);
  return tree.length > 0 ? tree : null;
}

/** Cây từ parentId; parent thiếu/vòng lặp thì node thành root. */
export function buildTree(units: OrgUnit[]): OrgTreeNode[] {
  const nodes = new Map<string, OrgTreeNode>(units.map((unit) => [unit.id, {
    id: unit.id, name: unit.name, code: unit.code, children: [],
  }]));
  const roots: OrgTreeNode[] = [];
  for (const unit of units) {
    const node = nodes.get(unit.id)!;
    const parent = unit.parentId && unit.parentId !== unit.id
      ? nodes.get(unit.parentId) : undefined;
    if (parent && !isDescendant(node, parent)) parent.children.push(node);
    else roots.push(node);
  }
  return roots;
}

function isDescendant(root: OrgTreeNode, target: OrgTreeNode): boolean {
  return root === target
    || root.children.some((child) => isDescendant(child, target));
}

function step(data: OrgData, user: OrgUser, via: string): ResolveStep {
  return {
    userId: user.id,
    name: user.name,
    positionName: data.positions.find((p) => p.id === user.positionId)?.name,
    unitName: data.units.find((u) => u.id === user.unitId)?.name,
    via,
  };
}

function managerChain(data: OrgData, user: OrgUser): OrgUser[] {
  const chain: OrgUser[] = [];
  const seen = new Set([user.id]);
  let current = user;
  while (current.managerUserId && !seen.has(current.managerUserId)) {
    const manager = data.users.find((u) => u.id === current.managerUserId);
    if (!manager) break;
    chain.push(manager);
    seen.add(manager.id);
    current = manager;
  }
  return chain;
}

export function activeDelegate(
  data: OrgData, userId: string, at = new Date(),
): OrgDelegate | undefined {
  const day = at.toISOString().slice(0, 10);
  return data.delegates.find((delegate) => delegate.userId === userId
    && delegate.active !== false
    && (!delegate.fromDate || delegate.fromDate.slice(0, 10) <= day)
    && (!delegate.toDate || delegate.toDate.slice(0, 10) >= day));
}

/** Resolve phía client (seed fallback): cùng rule với API. */
export function resolveLocal(
  data: OrgData, rule: string, userId: string,
): ResolveStep[] {
  const user = data.users.find((u) => u.id === userId);
  if (!user) return [];
  const normalized = rule.trim().toLowerCase();
  if (normalized === 'delegate') {
    const delegate = activeDelegate(data, userId);
    const target = delegate
      && data.users.find((u) => u.id === delegate.delegateUserId);
    return target ? [step(data, target, 'delegate')] : [];
  }
  if (normalized === 'unitmanager' || normalized === 'unit-manager') {
    const steps: ResolveStep[] = [];
    const seenUnits = new Set<string>();
    let unit = data.units.find((u) => u.id === user.unitId);
    while (unit && !seenUnits.has(unit.id)) {
      seenUnits.add(unit.id);
      const manager = unit.managerUserId
        && data.users.find((u) => u.id === unit!.managerUserId);
      if (manager && manager.id !== user.id
        && !steps.some((s) => s.userId === manager.id)) {
        steps.push(step(data, manager, 'unitManager'));
      }
      unit = data.units.find((u) => u.id === unit!.parentId);
    }
    return steps;
  }
  const chain = managerChain(data, user);
  const picked = normalized === 'manager' ? chain.slice(0, 1) : chain;
  return picked.map((manager, index) => step(
    data, manager, index === 0 ? 'manager' : 'escalation'));
}

/** Approval phía client: limit của position, thiếu thì leo manager chain. */
export function approvalLocal(
  data: OrgData, userId: string, amount: number,
): ApprovalResult {
  const user = data.users.find((u) => u.id === userId);
  if (!user) {
    return { allowed: false, chain: [], extra: {} };
  }
  const candidates = [user, ...managerChain(data, user)];
  const chain = candidates.map((candidate, index) => step(
    data, candidate, index === 0 ? 'requester' : 'escalation'));
  const approver = candidates.find((candidate) => {
    const limit = data.positions
      .find((p) => p.id === candidate.positionId)?.approvalLimit;
    return limit != null && amount <= limit;
  });
  return {
    allowed: approver != null,
    approverUserId: approver?.id,
    approverName: approver?.name,
    requiredLevel: approver
      ? data.positions.find((p) => p.id === approver.positionId)?.level ?? null
      : null,
    chain,
    extra: {},
  };
}

function normalizeStep(raw: unknown): ResolveStep | null {
  if (typeof raw === 'string') return { userId: raw };
  const r = rec(raw);
  const userId = str(r.userId, r.id, r.username, r.approverUserId);
  if (!userId) return null;
  return {
    userId,
    name: str(r.name, r.displayName, r.fullName),
    positionName: str(r.positionName, r.position, r.title),
    unitName: str(r.unitName, r.unit, r.orgUnitName),
    via: str(r.via, r.rule, r.source),
  };
}

export function normalizeResolve(value: unknown): ResolveStep[] {
  const direct = list(value).map(normalizeStep)
    .filter((s): s is ResolveStep => s != null);
  if (direct.length > 0) return direct;
  const r = rec(value);
  for (const key of ['chain', 'steps', 'users', 'approvers', 'escalation']) {
    const steps = list(r[key]).map(normalizeStep)
      .filter((s): s is ResolveStep => s != null);
    if (steps.length > 0) return steps;
  }
  const single = normalizeStep(value);
  return single ? [single] : [];
}

export function normalizeApproval(value: unknown): ApprovalResult {
  const r = rec(value);
  const allowedRaw = r.allowed ?? r.approved ?? r.canApprove ?? r.ok;
  const chain = normalizeResolve(r.chain ?? r.steps ?? r.approvers ?? []);
  const known = new Set([
    'allowed', 'approved', 'canApprove', 'ok', 'approverUserId', 'approverId',
    'approverName', 'requiredLevel', 'level', 'chain', 'steps', 'approvers',
  ]);
  const extra: Record<string, string> = {};
  for (const [key, entry] of Object.entries(r)) {
    if (!known.has(key) && entry != null
      && ['string', 'number', 'boolean'].includes(typeof entry)) {
      extra[key] = String(entry);
    }
  }
  return {
    allowed: typeof allowedRaw === 'boolean' ? allowedRaw : null,
    approverUserId: str(r.approverUserId, r.approverId),
    approverName: str(r.approverName),
    requiredLevel: num(r.requiredLevel, r.level),
    chain,
    extra,
  };
}

export function formatAmount(value: number | null | undefined): string {
  if (value == null) return '—';
  return new Intl.NumberFormat('vi-VN').format(value);
}

/** Seed hiển thị khi API chưa có; mutation vẫn gọi API thật trước. */
export function seedOrgData(): OrgData {
  return {
    units: [
      { id: 'hq', key: 'hq', name: 'Head Office', code: 'HQ', parentId: null, managerUserId: 'tuan' },
      { id: 'credit', key: 'credit', name: 'Credit', code: 'CR', parentId: 'hq', managerUserId: 'minh' },
      { id: 'credit-retail', key: 'credit-retail', name: 'Retail Credit', code: 'CR-R', parentId: 'credit', managerUserId: 'lan' },
      { id: 'risk', key: 'risk', name: 'Risk', code: 'RK', parentId: 'hq', managerUserId: 'ha' },
      { id: 'ops', key: 'ops', name: 'Operations', code: 'OP', parentId: 'hq', managerUserId: 'duc' },
    ],
    positions: [
      { id: 'ceo', key: 'ceo', name: 'CEO', unitId: 'hq', level: 5, approvalLimit: 10_000_000_000 },
      { id: 'head', key: 'head', name: 'Head of Department', unitId: 'credit', level: 4, approvalLimit: 2_000_000_000 },
      { id: 'manager', key: 'manager', name: 'Manager', unitId: 'credit-retail', level: 3, approvalLimit: 500_000_000 },
      { id: 'officer', key: 'officer', name: 'Officer', unitId: 'credit-retail', level: 2, approvalLimit: 50_000_000 },
      { id: 'risk-head', key: 'risk-head', name: 'Head of Risk', unitId: 'risk', level: 4, approvalLimit: 1_000_000_000 },
      { id: 'ops-manager', key: 'ops-manager', name: 'Operations Manager', unitId: 'ops', level: 3, approvalLimit: 200_000_000 },
    ],
    users: [
      { id: 'tuan', name: 'Tuấn', email: 'tuan@example.com', unitId: 'hq', positionId: 'ceo', managerUserId: null, active: true },
      { id: 'minh', name: 'Minh', email: 'minh@example.com', unitId: 'credit', positionId: 'head', managerUserId: 'tuan', active: true },
      { id: 'lan', name: 'Lan', email: 'lan@example.com', unitId: 'credit-retail', positionId: 'manager', managerUserId: 'minh', active: true },
      { id: 'olivia', name: 'Olivia', email: 'olivia@example.com', unitId: 'credit-retail', positionId: 'officer', managerUserId: 'lan', active: true },
      { id: 'ha', name: 'Hà', email: 'ha@example.com', unitId: 'risk', positionId: 'risk-head', managerUserId: 'tuan', active: true },
      { id: 'duc', name: 'Đức', email: 'duc@example.com', unitId: 'ops', positionId: 'ops-manager', managerUserId: 'tuan', active: true },
    ],
    delegates: [
      {
        id: 'lan-minh', userId: 'lan', delegateUserId: 'minh',
        fromDate: '2026-12-01', toDate: '2026-12-31', reason: 'Leave', active: true,
      },
    ],
    tree: null,
  };
}
