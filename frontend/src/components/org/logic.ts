import { formatNumber, t as tr } from '../../i18n';
import {
  ApprovalResult, OrgData, OrgDelegate, OrgPosition, OrgResource, OrgTreeNode,
  OrgUnit, OrgUser, ResolveStep,
} from './types';

// Normalize response API đúng shape BE (OrgModels.java), dựng cây,
// resolve + approval check phía client cho seed fallback, payload CRUD.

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

function strList(value: unknown): string[] {
  return Array.isArray(value)
    ? value.map((entry) => str(entry)).filter((s): s is string => s != null)
    : [];
}

export function normalizeUnits(value: unknown): OrgUnit[] {
  return list(value).map((raw) => {
    const r = rec(raw);
    const id = str(r.id, r.code, r.key) ?? '';
    return {
      id,
      name: str(r.name, r.displayName, r.title) ?? id,
      code: str(r.code, r.key),
      // parentId số của BE; chỉ dùng parentCode khi không có parentId.
      parentId: str(r.parentId, r.parentUnitId, r.parentCode, r.parentKey) ?? null,
      parentCode: str(r.parentCode) ?? null,
      managerUserId: str(r.managerUserId, r.managerId, r.headUserId) ?? null,
    };
  }).filter((unit) => unit.id !== '');
}

export function normalizePositions(value: unknown): OrgPosition[] {
  return list(value).map((raw) => {
    const r = rec(raw);
    const id = str(r.id, r.code, r.key) ?? '';
    return {
      id,
      // code riêng, không để id số che (BE: id=3, code='manager').
      code: str(r.code, r.key),
      name: str(r.name, r.title, r.displayName) ?? str(r.code) ?? id,
      unitId: str(r.orgUnitId, r.unitId, r.unitKey) ?? null,
      unitCode: str(r.orgUnitCode) ?? null,
      level: num(r.level, r.grade, r.rank),
      authorityLimit: num(
        r.authorityLimit, r.approvalLimit, r.limit, r.maxAmount, r.approveLimit),
      currency: str(r.currency),
    };
  }).filter((position) => position.id !== '');
}

export function normalizeUsers(value: unknown): OrgUser[] {
  return list(value).map((raw) => {
    const r = rec(raw);
    // userId nghiệp vụ trước id số (BE UserView có cả hai).
    const id = str(r.userId, r.username, r.id, r.key) ?? '';
    const positionCodes = strList(r.positionCodes);
    return {
      id,
      name: str(r.displayName, r.name, r.fullName) ?? id,
      email: str(r.email),
      unitId: str(r.orgUnitId, r.unitId, r.unitKey) ?? null,
      unitCode: str(r.orgUnitCode) ?? null,
      positionCode: str(
        r.primaryPositionCode, positionCodes[0], r.positionCode, r.positionId,
        r.positionKey) ?? null,
      positionCodes,
      managerUserId: str(r.managerUserId, r.managerId, r.reportsTo) ?? null,
      active: typeof r.active === 'boolean' ? r.active : undefined,
      employeeId: str(r.employeeId, r.employeeNumber) ?? null,
    };
  }).filter((user) => user.id !== '');
}

export function normalizeDelegates(value: unknown): OrgDelegate[] {
  return list(value).map((raw) => {
    const r = rec(raw);
    const delegatorUserId = str(
      r.delegatorUserId, r.userId, r.fromUserId, r.delegatorId) ?? '';
    const delegateUserId = str(
      r.delegateUserId, r.delegateId, r.toUserId, r.assigneeUserId) ?? '';
    const active = typeof r.active === 'boolean' ? r.active
      : typeof r.enabled === 'boolean' ? r.enabled : undefined;
    return {
      id: str(r.id, r.key) ?? `${delegatorUserId}->${delegateUserId}`,
      delegatorUserId,
      delegateUserId,
      scope: str(r.scope),
      startsAt: str(r.startsAt, r.startAt, r.fromDate, r.startDate, r.validFrom, r.from) ?? null,
      endsAt: str(r.endsAt, r.endAt, r.toDate, r.endDate, r.validTo, r.to) ?? null,
      reason: str(r.reason, r.note),
      active,
    };
  }).filter((d) => d.delegatorUserId !== '' && d.delegateUserId !== '');
}

export function normalizeTree(value: unknown): OrgTreeNode[] | null {
  const roots = Array.isArray(value) ? value
    : Array.isArray(rec(value).roots) ? rec(value).roots as unknown[]
    : Array.isArray(rec(value).children) ? [value]
    : rec(value).id != null || rec(value).code != null ? [value] : null;
  if (!roots) return null;
  const node = (raw: unknown): OrgTreeNode | null => {
    const r = rec(raw);
    const id = str(r.id, r.code, r.key);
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
  // parentId có thể là code (payload alias) — tra thêm theo code.
  const byCode = new Map(units
    .filter((unit) => unit.code)
    .map((unit) => [unit.code!, nodes.get(unit.id)!]));
  const roots: OrgTreeNode[] = [];
  for (const unit of units) {
    const node = nodes.get(unit.id)!;
    const parent = unit.parentId && unit.parentId !== unit.id
      ? nodes.get(unit.parentId) ?? byCode.get(unit.parentId) : undefined;
    if (parent && parent !== node && !isDescendant(node, parent)) {
      parent.children.push(node);
    } else roots.push(node);
  }
  return roots;
}

function isDescendant(root: OrgTreeNode, target: OrgTreeNode): boolean {
  return root === target
    || root.children.some((child) => isDescendant(child, target));
}

/** Position của user: khớp theo code (BE) hoặc id (seed cũ). */
export function positionOf(
  data: OrgData, positionCode?: string | null,
): OrgPosition | undefined {
  if (!positionCode) return undefined;
  return data.positions.find(
    (p) => p.code === positionCode || p.id === positionCode);
}

function step(data: OrgData, user: OrgUser, via: string): ResolveStep {
  return {
    userId: user.id,
    name: user.name,
    positionName: positionOf(data, user.positionCode)?.name,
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
  return data.delegates.find((delegate) => delegate.delegatorUserId === userId
    && delegate.active !== false
    && (!delegate.startsAt || delegate.startsAt.slice(0, 10) <= day)
    && (!delegate.endsAt || delegate.endsAt.slice(0, 10) >= day));
}

/** Manager của unit rồi leo parent, bỏ excludeUserId (như BE). */
function unitManagerWalkingUp(
  data: OrgData, unitId: string | null | undefined, excludeUserId: string,
): OrgUser | undefined {
  const seenUnits = new Set<string>();
  let unit = data.units.find((u) => u.id === unitId);
  while (unit && !seenUnits.has(unit.id)) {
    seenUnits.add(unit.id);
    const manager = unit.managerUserId && unit.managerUserId !== excludeUserId
      ? data.users.find((u) => u.id === unit!.managerUserId) : undefined;
    if (manager && manager.active !== false) return manager;
    unit = data.units.find((u) => u.id === unit!.parentId);
  }
  return undefined;
}

export interface ResolveOptions {
  positionCode?: string;
  amount?: number;
  /** Thời điểm xét delegate (mặc định now; test truyền cố định). */
  at?: Date;
}

/**
 * Resolve phía client (seed fallback): cùng 4 rule với BE
 * (assigneeManager/orgUnitManager/position/authority), mỗi rule 1 target,
 * delegate đang hiệu lực của target được áp như BE.
 */
export function resolveLocal(
  data: OrgData, rule: string, userId: string, options: ResolveOptions = {},
): ResolveStep[] {
  const user = data.users.find((u) => u.id === userId);
  let target: OrgUser | undefined;
  switch (rule.trim()) {
    case 'assigneeManager': {
      if (!user) return [];
      target = managerChain(data, user)[0]
        ?? unitManagerWalkingUp(data, user.unitId, user.id);
      break;
    }
    case 'orgUnitManager': {
      if (!user) return [];
      target = unitManagerWalkingUp(data, user.unitId, user.id);
      break;
    }
    case 'position': {
      const code = options.positionCode?.trim();
      if (!code) return [];
      target = data.users.find((u) => u.active !== false
        && (u.positionCode === code
          || (u.positionCodes ?? []).includes(code)
          || positionOf(data, u.positionCode)?.id === code));
      if (!target && user) {
        target = managerChain(data, user)[0]
          ?? unitManagerWalkingUp(data, user.unitId, user.id);
      }
      break;
    }
    case 'authority': {
      const amount = options.amount;
      if (amount == null || !Number.isFinite(amount)) return [];
      const holders = (position: OrgPosition) => data.users.find(
        (u) => u.active !== false && u.id !== userId
          && positionOf(data, u.positionCode)?.id === position.id);
      const covering = data.positions
        .filter((p) => p.authorityLimit != null && p.authorityLimit >= amount)
        .sort((a, b) => (a.level ?? 0) - (b.level ?? 0)
          || (a.authorityLimit ?? 0) - (b.authorityLimit ?? 0));
      for (const position of covering) {
        target = holders(position);
        if (target) break;
      }
      if (!target) {
        const byLimitDesc = [...data.positions]
          .filter((p) => p.authorityLimit != null)
          .sort((a, b) => (b.authorityLimit ?? 0) - (a.authorityLimit ?? 0));
        for (const position of byLimitDesc) {
          target = holders(position);
          if (target) break;
        }
      }
      break;
    }
    default:
      return [];
  }
  if (!target) return [];
  const delegate = activeDelegate(data, target.id, options.at);
  const delegated = delegate
    && data.users.find((u) => u.id === delegate.delegateUserId);
  return [step(data, delegated || target, rule.trim())];
}

/**
 * Approval phía client (seed fallback): approver khác initiator,
 * amount trong authorityLimit của position approver (kèm limit được
 * delegate tới), reasons/managerChain/suggested như BE.
 */
export function approvalLocal(
  data: OrgData, approverId: string, initiatorId: string, amount: number,
): ApprovalResult {
  const reasons: string[] = [];
  const approver = data.users.find((u) => u.id === approverId);
  const initiator = data.users.find((u) => u.id === initiatorId);
  let allowed = true;
  if (!approver) {
    allowed = false;
    reasons.push(`APPROVER_NOT_FOUND: ${approverId}`);
  } else if (approver.active === false) {
    allowed = false;
    reasons.push(`APPROVER_INACTIVE: ${approverId}`);
  }
  if (!initiator) reasons.push(`INITIATOR_NOT_FOUND: ${initiatorId}`);
  if (approverId && approverId === initiatorId) {
    allowed = false;
    reasons.push('SEGREGATION_OF_DUTIES: approver must differ from initiator');
  }
  let limit: number | null = null;
  if (approver) {
    limit = positionOf(data, approver.positionCode)?.authorityLimit ?? null;
    // Limit của người đang delegate cho approver cũng dùng được (như BE).
    for (const delegate of data.delegates) {
      if (delegate.delegateUserId !== approverId
        || activeDelegate(data, delegate.delegatorUserId)?.id !== delegate.id) {
        continue;
      }
      const delegator = data.users.find((u) => u.id === delegate.delegatorUserId);
      const delegatedLimit = delegator
        ? positionOf(data, delegator.positionCode)?.authorityLimit : null;
      if (delegatedLimit != null && (limit == null || delegatedLimit > limit)) {
        limit = delegatedLimit;
      }
    }
    if (approver.active !== false) {
      if (limit == null) {
        allowed = false;
        reasons.push(`NO_AUTHORITY: ${approverId} holds no position with a limit`);
      } else if (amount > limit) {
        allowed = false;
        reasons.push(
          `LIMIT_EXCEEDED: amount ${amount} exceeds authority limit ${limit} of ${approverId}`);
      } else {
        reasons.push(
          `WITHIN_LIMIT: amount ${amount} within authority limit ${limit} of ${approverId}`);
      }
    }
  }
  const coveringLevels = data.positions
    .filter((p) => p.authorityLimit != null && p.authorityLimit >= amount
      && p.level != null)
    .map((p) => p.level!);
  const requiredLevel = coveringLevels.length > 0
    ? Math.min(...coveringLevels) : null;
  if (requiredLevel == null && amount > 0) {
    reasons.push(`NO_POSITION_COVERS_AMOUNT: no position limit covers ${amount}`);
  }
  const suggested = !allowed && initiatorId
    ? resolveLocal(data, 'authority', initiatorId, { amount })[0]?.userId
    : undefined;
  return {
    allowed,
    approverUserId: approverId || undefined,
    approverName: approver?.name,
    initiatorId: initiatorId || undefined,
    requiredLevel,
    limit,
    reasons,
    suggestedApproverId: suggested && suggested !== approverId
      ? suggested : undefined,
    chain: initiator
      ? managerChain(data, initiator).map((m) => step(data, m, 'managerChain'))
      : [],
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
    audit: str(r.audit),
    fallback: typeof r.fallback === 'boolean' ? r.fallback : undefined,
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
  // BE ResolveView: 1 object {userId, rule, fallback, audit, ...};
  // userId null = không resolve được, giữ audit để UI hiện lý do.
  if ('rule' in r || 'audit' in r) {
    const single = normalizeStep(value);
    if (single) return [single];
    return [{
      userId: '', via: str(r.rule), audit: str(r.audit), fallback: true,
    }];
  }
  const single = normalizeStep(value);
  return single ? [single] : [];
}

export function normalizeApproval(value: unknown): ApprovalResult {
  const r = rec(value);
  const allowedRaw = r.allowed ?? r.approved ?? r.canApprove ?? r.ok;
  // BE: managerChain là list userId của initiator; shape cũ chain/steps.
  const chain = normalizeResolve(
    r.managerChain ?? r.chain ?? r.steps ?? r.approvers ?? []);
  const known = new Set([
    'allowed', 'approved', 'canApprove', 'ok', 'approverUserId', 'approverId',
    'approverName', 'initiatorId', 'requiredLevel', 'level', 'limit',
    'reasons', 'managerChain', 'suggestedApproverId', 'amount',
    'chain', 'steps', 'approvers',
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
    approverUserId: str(r.approverId, r.approverUserId),
    approverName: str(r.approverName),
    initiatorId: str(r.initiatorId),
    requiredLevel: num(r.requiredLevel, r.level),
    limit: num(r.limit),
    reasons: strList(r.reasons),
    suggestedApproverId: str(r.suggestedApproverId),
    chain,
    extra,
  };
}

/**
 * Payload CRUD đúng DTO BE (OrgModels.*Request). Form values là string;
 * unit select giữ id (số khi từ API, slug khi seed) nên gửi cả
 * orgUnitId (khi số) lẫn orgUnitCode (tra từ units) — BE ưu tiên code.
 * Chuỗi rỗng để xóa field khi update (BE: null = không đổi).
 */
export function buildOrgPayload(
  kind: OrgResource, values: Record<string, string>, units: OrgUnit[] = [],
): Record<string, unknown> {
  const v = (name: string) => (values[name] ?? '').trim();
  const numberOrNull = (name: string) => v(name) === '' ? null : Number(v(name));
  const unitRef = (selectedId: string) => {
    if (!selectedId) return { orgUnitId: null, orgUnitCode: '' };
    const unit = units.find((u) => u.id === selectedId);
    const numeric = /^\d+$/.test(selectedId) ? Number(selectedId) : null;
    return {
      orgUnitId: numeric,
      orgUnitCode: unit?.code ?? (numeric == null ? selectedId : ''),
    };
  };
  switch (kind) {
    case 'units': {
      const parentId = v('parentId');
      const parent = units.find((u) => u.id === parentId);
      const parentNumeric = /^\d+$/.test(parentId) ? Number(parentId) : null;
      return {
        code: v('code'),
        name: v('name'),
        parentId: parentId ? parentNumeric : null,
        parentCode: parentId
          ? parent?.code ?? (parentNumeric == null ? parentId : '') : '',
        managerUserId: v('managerUserId'),
      };
    }
    case 'positions': return {
      code: v('code'),
      name: v('name'),
      ...unitRef(v('unitId')),
      level: numberOrNull('level'),
      authorityLimit: numberOrNull('authorityLimit'),
    };
    case 'users': return {
      userId: v('id'),
      displayName: v('name'),
      email: v('email'),
      ...unitRef(v('unitId')),
      managerUserId: v('managerUserId'),
      employeeId: v('employeeId'),
      positionCodes: v('positionCode') ? [v('positionCode')] : [],
    };
    case 'delegates': return {
      delegatorUserId: v('delegatorUserId'),
      delegateUserId: v('delegateUserId'),
      scope: v('scope') || 'ALL',
      reason: v('reason'),
      startsAt: v('startsAt'),
      endsAt: v('endsAt'),
    };
  }
}

export function formatAmount(value: number | null | undefined): string {
  if (value == null) return '—';
  return formatNumber(value);
}

/** Seed hiển thị khi API chưa có; mutation vẫn gọi API thật trước. */
export function seedOrgData(): OrgData {
  return {
    units: [
      { id: 'hq', name: 'Head Office', code: 'HQ', parentId: null, managerUserId: 'tuan' },
      { id: 'credit', name: 'Credit', code: 'CR', parentId: 'hq', managerUserId: 'minh' },
      { id: 'credit-retail', name: 'Retail Credit', code: 'CR-R', parentId: 'credit', managerUserId: 'lan' },
      { id: 'risk', name: 'Risk', code: 'RK', parentId: 'hq', managerUserId: 'ha' },
      { id: 'ops', name: 'Operations', code: 'OP', parentId: 'hq', managerUserId: 'duc' },
    ],
    positions: [
      { id: 'ceo', code: 'ceo', name: 'CEO', unitId: 'hq', level: 5, authorityLimit: 10_000_000_000 },
      { id: 'head', code: 'head', name: 'Head of Department', unitId: 'credit', level: 4, authorityLimit: 2_000_000_000 },
      { id: 'manager', code: 'manager', name: tr('org.manager'), unitId: 'credit-retail', level: 3, authorityLimit: 500_000_000 },
      { id: 'officer', code: 'officer', name: 'Officer', unitId: 'credit-retail', level: 2, authorityLimit: 50_000_000 },
      { id: 'risk-head', code: 'risk-head', name: 'Head of Risk', unitId: 'risk', level: 4, authorityLimit: 1_000_000_000 },
      { id: 'ops-manager', code: 'ops-manager', name: 'Operations Manager', unitId: 'ops', level: 3, authorityLimit: 200_000_000 },
    ],
    users: [
      { id: 'tuan', name: tr('org.tuN'), email: 'tuan@example.com', unitId: 'hq', positionCode: 'ceo', managerUserId: null, active: true },
      { id: 'minh', name: 'Minh', email: 'minh@example.com', unitId: 'credit', positionCode: 'head', managerUserId: 'tuan', active: true },
      { id: 'lan', name: 'Lan', email: 'lan@example.com', unitId: 'credit-retail', positionCode: 'manager', managerUserId: 'minh', active: true },
      { id: 'olivia', name: 'Olivia', email: 'olivia@example.com', unitId: 'credit-retail', positionCode: 'officer', managerUserId: 'lan', active: true },
      { id: 'ha', name: tr('org.dutch'), email: 'ha@example.com', unitId: 'risk', positionCode: 'risk-head', managerUserId: 'tuan', active: true },
      { id: 'duc', name: tr('org.german'), email: 'duc@example.com', unitId: 'ops', positionCode: 'ops-manager', managerUserId: 'tuan', active: true },
    ],
    delegates: [
      {
        id: 'lan-minh', delegatorUserId: 'lan', delegateUserId: 'minh',
        scope: 'ALL', startsAt: '2026-12-01', endsAt: '2026-12-31',
        reason: 'Leave', active: true,
      },
    ],
    tree: null,
  };
}
