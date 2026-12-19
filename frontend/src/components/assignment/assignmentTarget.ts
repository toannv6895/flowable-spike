import { t as tr } from '../../i18n';
// AssignmentTarget: một selector thống nhất cho mọi bề mặt giao việc
// (BPMN user task, CMMN human/approval, SLA assignment/escalation,
// security policy, form picker). Model props giữ JSON string
// `assignmentTarget`; compile xuống assignee/candidateGroups mà runtime
// hiện có hiểu (flowable:assignee/candidateGroups + bean orgRouting).
// Contract backend: GET /api/assignment/options, POST /api/assignment/preview.

export type AssignmentTargetType =
  | 'user' | 'group' | 'role' | 'orgUnit' | 'position'
  | 'managerOf' | 'orgUnitManager' | 'authority' | 'caseRole' | 'expression';

export const ASSIGNMENT_TARGET_TYPES: AssignmentTargetType[] = [
  'user', 'group', 'role', 'orgUnit', 'position',
  'managerOf', 'orgUnitManager', 'authority', 'caseRole', 'expression',
];

/** Queue target: nhiều người cùng nhận qua candidateGroups. */
export const QUEUE_TARGET_TYPES: AssignmentTargetType[] = [
  'group', 'role', 'orgUnit', 'position',
];

/** Type cần chọn key từ danh sách options (search). */
export const KEY_TARGET_TYPES: AssignmentTargetType[] = [
  'user', 'group', 'role', 'orgUnit', 'position', 'caseRole',
];

export interface AssignmentTarget {
  type: AssignmentTargetType;
  /** user/group/role/orgUnit/position/caseRole key; managerOf: user
   *  nguồn, orgUnitManager: unit code (trống = initiator). */
  key?: string;
  /** type=expression: biểu thức gốc, vd managerId hoặc ${managerId}. */
  expression?: string;
  /** type=authority: hạn mức cố định. */
  amount?: number;
  /** type=authority: biến chứa số tiền (ưu tiên hơn amount). */
  amountVariable?: string;
  /** Target dự phòng khi target chính resolve rỗng. */
  fallback?: AssignmentTarget;
}

export interface AssignmentOption {
  type: AssignmentTargetType;
  key: string;
  label: string;
  /** Nguồn dữ liệu: identity | org | case | local... (badge). */
  source?: string;
  memberCount?: number | null;
  empty?: boolean;
}

export interface AssignmentPreview {
  assignee?: string | null;
  candidateUsers: string[];
  candidateGroups: string[];
  warnings: string[];
  empty: boolean;
}

/** Authority config cạnh target (BPMN/CMMN/Lifecycle approval/human). */
export interface AuthorityConfig {
  authorityEnforce?: boolean;
  authorityAmountVariable?: string;
  segregationOfDuties?: boolean;
}

const isRecord = (v: unknown): v is Record<string, unknown> =>
  Boolean(v) && typeof v === 'object' && !Array.isArray(v);

const clean = (v: unknown): string | undefined => {
  const text = typeof v === 'string' ? v.trim() : '';
  return text || undefined;
};

/** Chuẩn hoá object lạ -> AssignmentTarget; null nếu type không hợp lệ. */
export function normalizeAssignmentTarget(raw: unknown): AssignmentTarget | null {
  if (!isRecord(raw)) return null;
  const type = raw.type as AssignmentTargetType;
  if (!ASSIGNMENT_TARGET_TYPES.includes(type)) return null;
  const amount = typeof raw.amount === 'number' && Number.isFinite(raw.amount)
    ? raw.amount
    : typeof raw.amount === 'string' && raw.amount.trim()
      && Number.isFinite(Number(raw.amount)) ? Number(raw.amount) : undefined;
  const fallback = normalizeAssignmentTarget(raw.fallback);
  const target: AssignmentTarget = { type };
  const key = clean(raw.key);
  if (key) target.key = key;
  const expression = clean(raw.expression);
  if (expression) target.expression = expression;
  if (amount !== undefined) target.amount = amount;
  const amountVariable = clean(raw.amountVariable);
  if (amountVariable) target.amountVariable = amountVariable;
  // Fallback lồng fallback bị cắt: một cấp là đủ cho UI/runtime.
  if (fallback) target.fallback = { ...fallback, fallback: undefined };
  return target;
}

/** Đọc props.assignmentTarget (JSON string hoặc object) -> target. */
export function parseAssignmentTarget(raw: unknown): AssignmentTarget | null {
  if (typeof raw === 'string') {
    if (!raw.trim()) return null;
    try {
      return normalizeAssignmentTarget(JSON.parse(raw));
    } catch {
      return null;
    }
  }
  return normalizeAssignmentTarget(raw);
}

/** Target -> JSON string lưu model props; null/rỗng -> undefined. */
export function serializeAssignmentTarget(
  target: AssignmentTarget | null | undefined,
): string | undefined {
  const normalized = normalizeAssignmentTarget(target);
  return normalized ? JSON.stringify(normalized) : undefined;
}

export function isQueueTarget(target: AssignmentTarget): boolean {
  return QUEUE_TARGET_TYPES.includes(target.type);
}

/** candidateGroups value cho queue target; null nếu không phải queue/thiếu key. */
export function queueCandidateGroup(target: AssignmentTarget): string | null {
  const key = target.key?.trim();
  if (!key) return null;
  switch (target.type) {
    case 'group': return key;
    case 'role': return `role:${key}`;
    case 'orgUnit': return `org:unit:${key}`;
    case 'position': return `org:position:${key}`;
    default: return null;
  }
}

const quote = (value: string) => `'${value.replace(/\\/g, '\\\\').replace(/'/g, "\\'")}'`;

/** Bọc biểu thức thành ${...}; đã bọc thì giữ nguyên. */
export function wrapExpression(expression: string): string {
  const text = expression.trim();
  return text.startsWith('${') || text.startsWith('#{') ? text : `\${${text}}`;
}

const unwrapExpression = (expression: string): string => {
  const text = expression.trim();
  return text.startsWith('${') && text.endsWith('}')
    ? text.slice(2, -1).trim() : text;
};

/**
 * Assignee (literal hoặc ${...}) cho personal target; null nếu queue
 * hoặc thiếu dữ liệu. managerOf key = user nguồn, orgUnitManager
 * key = unit code (bean orgUnitManagerOfUnit), trống = biến
 * initiator. authority qua orgRouting.authorityFor
 * (loại initiator = segregation of duties ở runtime).
 */
export function personalAssignee(target: AssignmentTarget): string | null {
  const key = target.key?.trim();
  switch (target.type) {
    case 'user':
      return key || null;
    case 'managerOf':
      return key
        ? `\${orgRouting.managerOf(${quote(key)})}`
        : '${orgRouting.managerOf(initiator)}';
    case 'orgUnitManager':
      return key
        ? `\${orgRouting.orgUnitManagerOfUnit(${quote(key)})}`
        : '${orgRouting.orgUnitManagerOf(initiator)}';
    case 'authority': {
      const amount = target.amountVariable?.trim()
        || (target.amount !== undefined ? String(target.amount) : 'amount');
      return `\${orgRouting.authorityFor(${amount}, initiator)}`;
    }
    case 'caseRole':
      return key
        ? `\${caseRole_${key.replace(/[^A-Za-z0-9_]/g, '_')}}`
        : null;
    case 'expression': {
      const expression = target.expression?.trim() || key;
      return expression ? wrapExpression(expression) : null;
    }
    default:
      return null;
  }
}

export interface CompiledAssignment {
  assignee?: string;
  candidateUsers?: string;
  candidateGroups?: string;
}

/**
 * Compile target -> legacy assignee/candidates. Personal + fallback
 * personal: ternary null-check trong một biểu thức. Queue giữ nguyên
 * candidateGroups (fallback chỉ preview/backend resolve, không gộp
 * hai queue thành một). Target thiếu key -> {} (không xoá legacy ở
 * tầng compile; patch helper quyết định).
 */
export function compileAssignmentTarget(
  target: AssignmentTarget | null | undefined,
): CompiledAssignment {
  const normalized = normalizeAssignmentTarget(target);
  if (!normalized) return {};
  const group = queueCandidateGroup(normalized);
  if (group) return { candidateGroups: group };
  const assignee = personalAssignee(normalized);
  if (!assignee) return {};
  const fallback = normalized.fallback
    ? personalAssignee(normalized.fallback) : null;
  if (!fallback || fallback === assignee) return { assignee };
  const primary = assignee.startsWith('${')
    ? unwrapExpression(assignee) : quote(assignee);
  const secondary = fallback.startsWith('${')
    ? unwrapExpression(fallback) : quote(fallback);
  return { assignee: `\${${primary} != null ? ${primary} : ${secondary}}` };
}

const splitList = (text?: string): string[] =>
  (text || '').split(',').map((v) => v.trim()).filter(Boolean);

/**
 * Suy target từ legacy assignee/candidates khi model chưa có
 * assignmentTarget. Nhiều candidate hoặc cả assignee+candidate thì
 * không suy (giữ legacy nguyên trạng cho tới khi user chọn picker).
 */
export function deriveAssignmentTarget(legacy: {
  assignee?: string;
  candidateUsers?: string;
  candidateGroups?: string;
}): AssignmentTarget | null {
  const assignee = legacy.assignee?.trim();
  const users = splitList(legacy.candidateUsers);
  const groups = splitList(legacy.candidateGroups);
  if (assignee && (users.length || groups.length)) return null;
  if (!assignee) {
    if (users.length === 1 && groups.length === 0) {
      return { type: 'user', key: users[0] };
    }
    if (groups.length === 1 && users.length === 0) {
      const group = groups[0];
      if (group.startsWith('role:')) return { type: 'role', key: group.slice(5) };
      if (group.startsWith('org:unit:')) {
        return { type: 'orgUnit', key: group.slice('org:unit:'.length) };
      }
      if (group.startsWith('org:position:')) {
        return { type: 'position', key: group.slice('org:position:'.length) };
      }
      return { type: 'group', key: group };
    }
    return null;
  }
  const manager = assignee.match(
    /^\$\{orgRouting\.(managerOf|orgUnitManagerOfUnit|orgUnitManagerOf)\(([^)]*)\)\}$/);
  if (manager) {
    const arg = manager[2].trim();
    const quoted = arg.startsWith("'") && arg.endsWith("'")
      ? arg.slice(1, -1) : undefined;
    if (manager[1] === 'managerOf') {
      return { type: 'managerOf', ...(quoted ? { key: quoted } : {}) };
    }
    // orgUnitManagerOfUnit('code'): key = unit code. Legacy
    // orgUnitManagerOf('userId' | initiator): subject user, không
    // phải unit code nên không suy key.
    return {
      type: 'orgUnitManager',
      ...(manager[1] === 'orgUnitManagerOfUnit' && quoted
        ? { key: quoted } : {}),
    };
  }
  const authority = assignee.match(
    /^\$\{orgRouting\.authority(?:For)?\(([^,)]+)(?:,[^)]*)?\)\}$/);
  if (authority) {
    const arg = authority[1].trim();
    return Number.isFinite(Number(arg)) && arg !== ''
      ? { type: 'authority', amount: Number(arg) }
      : { type: 'authority', amountVariable: arg };
  }
  const caseRole = assignee.match(/^\$\{caseRole_([A-Za-z0-9_]+)\}$/);
  if (caseRole) return { type: 'caseRole', key: caseRole[1] };
  if (assignee.startsWith('${')) {
    return { type: 'expression', expression: unwrapExpression(assignee) };
  }
  return { type: 'user', key: assignee };
}

/** Target hiện hành của node: assignmentTarget, thiếu thì derive legacy. */
export function effectiveAssignmentTarget(
  assignmentTarget: unknown,
  legacy: Parameters<typeof deriveAssignmentTarget>[0],
): AssignmentTarget | null {
  return parseAssignmentTarget(assignmentTarget) ?? deriveAssignmentTarget(legacy);
}

/**
 * Patch props BPMN khi picker đổi: assignmentTarget JSON + legacy
 * assignee/candidateUsers/candidateGroups compile kèm. Xoá target
 * (null) thì xoá cả legacy đã compile.
 */
export function bpmnAssignmentPatch(
  target: AssignmentTarget | null,
): {
  assignmentTarget?: string; assignee?: string;
  candidateUsers?: string; candidateGroups?: string;
} {
  const compiled = compileAssignmentTarget(target);
  return {
    assignmentTarget: serializeAssignmentTarget(target),
    assignee: compiled.assignee,
    candidateUsers: compiled.candidateUsers,
    candidateGroups: compiled.candidateGroups,
  };
}

/**
 * Patch props CMMN (Diagram + Lifecycle cùng graph): assignmentTarget
 * JSON + assignee/candidates compile + assigneeType/assigneeExpression
 * legacy đồng bộ để routing cũ (decision/initiator) không lệch.
 */
export function cmmnAssignmentPatch(
  target: AssignmentTarget | null,
): {
  assignmentTarget?: string; assignee?: string; candidates?: string;
  assigneeType?: 'user' | 'group' | 'expression';
  assigneeExpression?: string;
} {
  const normalized = normalizeAssignmentTarget(target);
  const compiled = compileAssignmentTarget(normalized);
  if (!normalized) {
    return {
      assignmentTarget: undefined, assignee: undefined,
      candidates: undefined, assigneeType: undefined,
      assigneeExpression: undefined,
    };
  }
  return {
    assignmentTarget: serializeAssignmentTarget(normalized),
    assignee: compiled.assignee,
    candidates: compiled.candidateGroups ?? compiled.candidateUsers,
    assigneeType: normalized.type === 'user' ? 'user'
      : isQueueTarget(normalized) ? 'group' : 'expression',
    assigneeExpression: normalized.type === 'expression'
      ? normalized.expression : undefined,
  };
}

/** Derive target CMMN từ legacy assigneeType/assignee/candidates. */
export function deriveCmmnAssignmentTarget(props: {
  assignee?: string;
  candidates?: string;
  assigneeType?: string;
  assigneeExpression?: string;
  routingDecisionKey?: string;
}): AssignmentTarget | null {
  switch (props.assigneeType) {
    case 'initiator':
      return { type: 'expression', expression: 'initiator' };
    case 'decision':
      return { type: 'expression', expression: 'routingAssignee' };
    case 'expression':
      return props.assigneeExpression
        ? { type: 'expression', expression: props.assigneeExpression }
        : deriveAssignmentTarget({ assignee: props.assignee });
    case 'group':
      return deriveAssignmentTarget({ candidateGroups: props.candidates });
    case 'user':
      return deriveAssignmentTarget({ assignee: props.assignee });
    default:
      return deriveAssignmentTarget({
        assignee: props.assignee,
        candidateGroups: props.candidates,
      });
  }
}

/** Nhãn ngắn cho chip/preview: type + key/expression. */
export function assignmentTargetLabel(
  target: AssignmentTarget | null | undefined,
): string {
  const normalized = normalizeAssignmentTarget(target);
  if (!normalized) return '—';
  const detail = normalized.type === 'expression'
    ? normalized.expression
    : normalized.type === 'authority'
      ? normalized.amountVariable
        ?? (normalized.amount !== undefined ? String(normalized.amount) : undefined)
      : normalized.key;
  return detail ? `${normalized.type}:${detail}` : normalized.type;
}

// ------------------------------------------------------------ SLA entries

export type SlaAssignmentKind =
  | 'assignee' | 'owner' | 'candidateGroups' | 'candidateUsers'
  | 'participantGroups' | 'participantUsers' | 'watcherGroups' | 'watcherUsers';

export interface SlaAssignmentEntry {
  type: SlaAssignmentKind;
  assignmentTarget?: AssignmentTarget;
  [field: string]: unknown;
}

/**
 * Target -> entry assignmentPayload SLA: giữ assignmentTarget nguyên
 * object cho backend mới, đồng thời ghi selection/value/org-rule legacy
 * mà SlaActionExecutor hiện tại đọc được.
 */
export function slaEntryFromTarget(
  kind: SlaAssignmentKind,
  target: AssignmentTarget,
): SlaAssignmentEntry {
  const normalized = normalizeAssignmentTarget(target) ?? { type: 'user' as const };
  const entry: SlaAssignmentEntry = { type: kind, assignmentTarget: normalized };
  const group = queueCandidateGroup(normalized);
  if (group) {
    entry.selection = 'static';
    entry.value = group;
    return entry;
  }
  switch (normalized.type) {
    case 'user':
      entry.selection = 'static';
      entry.value = normalized.key;
      break;
    case 'managerOf':
    case 'orgUnitManager':
    case 'authority':
      entry.selection = 'orgRule';
      entry.rule = normalized.type === 'managerOf'
        ? 'assigneeManager' : normalized.type;
      if (normalized.type === 'orgUnitManager') {
        if (normalized.key) entry.unitCode = normalized.key;
      } else if (normalized.key) entry.userId = normalized.key;
      if (normalized.amount !== undefined) entry.amount = normalized.amount;
      if (normalized.amountVariable) {
        entry.amountVariable = normalized.amountVariable;
      }
      break;
    case 'position':
      entry.selection = 'orgRule';
      entry.rule = 'position';
      entry.positionCode = normalized.key;
      break;
    default: {
      entry.selection = 'expression';
      entry.value = personalAssignee(normalized) ?? undefined;
    }
  }
  const fallbackUser = normalized.fallback?.type === 'user'
    ? normalized.fallback.key : undefined;
  if (fallbackUser) entry.fallbackValue = fallbackUser;
  return entry;
}

/** Entry SLA legacy -> target (assignmentTarget có sẵn thì ưu tiên). */
export function targetFromSlaEntry(
  entry: Record<string, unknown>,
): AssignmentTarget | null {
  const stored = normalizeAssignmentTarget(entry.assignmentTarget);
  if (stored) return stored;
  const selection = clean(entry.selection);
  const rule = clean(entry.rule) ?? clean(entry.value);
  if (selection === 'orgRule' || clean(entry.targetType) === 'org') {
    const fallback = clean(entry.fallbackValue) ?? clean(entry.fallbackUserId);
    const withFallback = (target: AssignmentTarget): AssignmentTarget =>
      fallback ? { ...target, fallback: { type: 'user', key: fallback } } : target;
    if (rule === 'assigneeManager') {
      return withFallback({ type: 'managerOf', key: clean(entry.userId) });
    }
    if (rule === 'orgUnitManager') {
      // Legacy userId = subject user; target key = unit code nên chỉ
      // lấy unitCode, thiếu thì để trống (context assignee/initiator).
      return withFallback({
        type: 'orgUnitManager', key: clean(entry.unitCode),
      });
    }
    if (rule === 'position') {
      return withFallback({ type: 'position', key: clean(entry.positionCode) });
    }
    if (rule === 'authority') {
      const amount = typeof entry.amount === 'number' ? entry.amount : undefined;
      return withFallback({
        type: 'authority', amount,
        amountVariable: clean(entry.amountVariable),
      });
    }
    return null;
  }
  const value = clean(entry.value);
  if (!value) return null;
  if (selection === 'expression' || value.startsWith('${')) {
    return deriveAssignmentTarget({ assignee: wrapExpression(value) });
  }
  const kind = clean(entry.type) ?? '';
  return kind.endsWith('Groups')
    ? deriveAssignmentTarget({ candidateGroups: value })
    : { type: 'user', key: value };
}

// ------------------------------------------------------- security policy

export const SECURITY_POLICY_ACTIONS = [
  'view', 'edit', 'assign', 'document', 'comment', 'complete', 'start',
] as const;
export const SECURITY_POLICY_RELATIONS = [
  'owner', 'assignee', 'candidate', 'participant', 'watcher', 'initiator',
  'managerChain', 'orgSubtree',
] as const;

export interface SecurityPolicyRule {
  /** view | edit | assign | document | comment | complete | start */
  action: string;
  /** Subject AssignmentTarget (optional when relation-only). */
  target?: AssignmentTarget;
  effect?: 'allow' | 'deny';
  relation?: string;
  orgUnit?: string;
  position?: string;
  amountVariable?: string;
  sod?: boolean;
  authority?: boolean;
}

/** Chuẩn hoá rules ABAC (JSON trong model + shape backend {actions,subject}). */
export function normalizeSecurityPolicyRules(raw: unknown): SecurityPolicyRule[] {
  if (!Array.isArray(raw)) return [];
  return raw.flatMap((item) => {
    if (!isRecord(item)) return [];
    const target = normalizeAssignmentTarget(
      item.target ?? item.subject ?? item.assignmentTarget) ?? undefined;
    const actions = Array.isArray(item.actions)
      ? item.actions.map((a) => clean(a)).filter(Boolean) as string[]
      : [];
    const action = clean(item.action) ?? actions[0];
    const relation = clean(item.relation);
    if (!action || (!target && !relation && !clean(item.orgUnit)
      && !clean(item.position) && item.sod !== true
      && item.authority !== true)) return [];
    const rule: SecurityPolicyRule = { action };
    if (target) rule.target = target;
    if (item.effect === 'deny') rule.effect = 'deny';
    if (relation) rule.relation = relation;
    const orgUnit = clean(item.orgUnit);
    if (orgUnit) rule.orgUnit = orgUnit;
    const position = clean(item.position);
    if (position) rule.position = position;
    const amountVariable = clean(item.amountVariable);
    if (amountVariable) rule.amountVariable = amountVariable;
    if (item.sod === true) rule.sod = true;
    if (item.authority === true) rule.authority = true;
    return [rule];
  });
}

/** Rule editor -> backend ABAC rule shape. */
export function securityPolicyRuleToBackend(rule: SecurityPolicyRule) {
  return {
    effect: rule.effect ?? 'allow',
    actions: [rule.action],
    ...(rule.target ? { subject: rule.target } : {}),
    ...(rule.relation ? { relation: rule.relation } : {}),
    ...(rule.orgUnit ? { orgUnit: rule.orgUnit } : {}),
    ...(rule.position ? { position: rule.position } : {}),
    ...(rule.amountVariable ? { amountVariable: rule.amountVariable } : {}),
    ...(rule.sod ? { sod: true } : {}),
    ...(rule.authority ? { authority: true } : {}),
  };
}

// ------------------------------------------------------------- options

/** Chuẩn hoá response GET /api/assignment/options. */
export function normalizeAssignmentOptions(
  raw: unknown,
  fallbackType: AssignmentTargetType,
): AssignmentOption[] {
  const items = isRecord(raw) && Array.isArray(raw.items) ? raw.items
    : Array.isArray(raw) ? raw : [];
  return items.flatMap((item) => {
    if (!isRecord(item)) return [];
    const key = clean(item.key) ?? clean(item.id) ?? clean(item.value);
    if (!key) return [];
    const type = ASSIGNMENT_TARGET_TYPES.includes(item.type as AssignmentTargetType)
      ? item.type as AssignmentTargetType : fallbackType;
    const memberCount = typeof item.memberCount === 'number'
      ? item.memberCount
      : typeof item.members === 'number' ? item.members : null;
    return [{
      type,
      key,
      label: clean(item.label) ?? clean(item.name) ?? key,
      source: clean(item.source),
      memberCount,
      empty: item.empty === true || memberCount === 0,
    }];
  });
}

/** Chuẩn hoá response POST /api/assignment/preview. */
export function normalizeAssignmentPreview(raw: unknown): AssignmentPreview {
  const record = isRecord(raw) ? raw : {};
  const list = (value: unknown): string[] => Array.isArray(value)
    ? value.map((v) => String(v)).filter(Boolean)
    : typeof value === 'string' && value ? splitList(value) : [];
  const candidateUsers = list(record.candidateUsers);
  const candidateGroups = list(record.candidateGroups);
  const assignee = clean(record.assignee) ?? null;
  return {
    assignee,
    candidateUsers,
    candidateGroups,
    warnings: list(record.warnings),
    empty: record.empty === true
      || (!assignee && candidateUsers.length === 0 && candidateGroups.length === 0),
  };
}

/** Preview local khi endpoint chưa có: chỉ compile, không resolve người. */
export function localAssignmentPreview(
  target: AssignmentTarget,
): AssignmentPreview {
  const compiled = compileAssignmentTarget(target);
  const candidateGroups = splitList(compiled.candidateGroups);
  const candidateUsers = splitList(compiled.candidateUsers);
  const warnings: string[] = [];
  if (KEY_TARGET_TYPES.includes(target.type) && !target.key) {
    warnings.push(tr('assignment.notSelected'));
  }
  if (target.type === 'expression' && !target.expression) {
    warnings.push(tr('assignment.noExpressionYet'));
  }
  return {
    assignee: compiled.assignee ?? null,
    candidateUsers,
    candidateGroups,
    warnings,
    empty: !compiled.assignee
      && candidateUsers.length === 0 && candidateGroups.length === 0,
  };
}

/** Problem text khi target chưa đủ dữ liệu; null khi hợp lệ/không có. */
export function assignmentTargetProblem(raw: unknown): string | null {
  if (raw == null || raw === '') return null;
  const target = parseAssignmentTarget(raw);
  if (!target) return tr('assignment.assignmentTargetIsInvalid');
  if (KEY_TARGET_TYPES.includes(target.type) && !target.key) {
    return tr('assignment.assignmentNotSelected', [target.type]);
  }
  if (target.type === 'expression' && !target.expression && !target.key) {
    return tr('assignment.assignmentExpressionNotEntered');
  }
  if (target.fallback) {
    return assignmentTargetProblem(JSON.stringify(target.fallback));
  }
  return null;
}
