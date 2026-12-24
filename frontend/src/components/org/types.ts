// Organization directory: org unit / position / user / delegate.
// Contract BE (OrgModels.java): /api/org/units|positions|users|delegates,
// /api/org/tree, /api/org/resolve?rule=&userId=&positionCode=&amount=,
// /api/org/approval/check {approverId, initiatorId, amount}.
// Id số của BE (unit/position/delegate) giữ dạng string để gọi CRUD;
// code/userId là khóa nghiệp vụ hiển thị + tham chiếu chéo.

export interface OrgUnit {
  id: string;
  name: string;
  code?: string;
  parentId?: string | null;
  parentCode?: string | null;
  managerUserId?: string | null;
}

export interface OrgPosition {
  id: string;
  /** Position code (BE PositionView.code) — không để id số che mất. */
  code?: string;
  name: string;
  /** orgUnitId của BE dạng string. */
  unitId?: string | null;
  unitCode?: string | null;
  level?: number | null;
  /** BE PositionView.authorityLimit. */
  authorityLimit?: number | null;
  currency?: string;
}

export interface OrgUser {
  /** userId nghiệp vụ (BE UserView.userId), không phải id số. */
  id: string;
  name: string;
  email?: string;
  unitId?: string | null;
  unitCode?: string | null;
  /** primaryPositionCode (hoặc positionCodes[0]) của BE. */
  positionCode?: string | null;
  positionCodes?: string[];
  managerUserId?: string | null;
  active?: boolean;
  /** Mã nhân viên nghiệp vụ gắn tài khoản (BE employeeId). */
  employeeId?: string | null;
}

export interface OrgDelegate {
  id: string;
  delegatorUserId: string;
  delegateUserId: string;
  scope?: string;
  /** BE DelegateView.startsAt / endsAt (ISO string). */
  startsAt?: string | null;
  endsAt?: string | null;
  reason?: string;
  active?: boolean;
}

export interface OrgTreeNode {
  id: string;
  name: string;
  code?: string;
  children: OrgTreeNode[];
}

export interface OrgData {
  units: OrgUnit[];
  positions: OrgPosition[];
  users: OrgUser[];
  delegates: OrgDelegate[];
  /** Cây từ GET /api/org/tree khi API trả; null thì dựng từ units.parentId. */
  tree: OrgTreeNode[] | null;
}

export interface ResolveStep {
  userId: string;
  name?: string;
  positionName?: string;
  unitName?: string;
  via?: string;
  /** BE ResolveView.audit / fallback khi resolve qua API. */
  audit?: string;
  fallback?: boolean;
}

export interface ApprovalResult {
  allowed: boolean | null;
  approverUserId?: string;
  approverName?: string;
  initiatorId?: string;
  requiredLevel?: number | null;
  /** BE ApprovalCheckView.limit (hạn mức hiệu lực của approver). */
  limit?: number | null;
  /** BE ApprovalCheckView.reasons. */
  reasons: string[];
  suggestedApproverId?: string;
  /** managerChain của initiator (BE trả list userId). */
  chain: ResolveStep[];
  /** Scalar fields còn lại của response để hiện nguyên trạng. */
  extra: Record<string, string>;
}

export type OrgResource = 'units' | 'positions' | 'users' | 'delegates';

/** Rule resolve đúng BE (OrgDefaults.RULES); rule khác → 400 INVALID_RULE. */
export const RESOLVE_RULES = [
  'assigneeManager', 'orgUnitManager', 'position', 'authority',
] as const;
