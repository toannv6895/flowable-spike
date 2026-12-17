// Organization directory: org unit / position / user / delegate.
// Contract: /api/org/units|positions|users|delegates (CRUD),
// /api/org/tree, /api/org/resolve?rule=&userId=, /api/org/approval/check.

export interface OrgUnit {
  id: string;
  key?: string;
  name: string;
  code?: string;
  parentId?: string | null;
  managerUserId?: string | null;
}

export interface OrgPosition {
  id: string;
  key?: string;
  name: string;
  unitId?: string | null;
  level?: number | null;
  approvalLimit?: number | null;
}

export interface OrgUser {
  id: string;
  name: string;
  email?: string;
  unitId?: string | null;
  positionId?: string | null;
  managerUserId?: string | null;
  active?: boolean;
}

export interface OrgDelegate {
  id: string;
  userId: string;
  delegateUserId: string;
  fromDate?: string | null;
  toDate?: string | null;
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
}

export interface ApprovalResult {
  allowed: boolean | null;
  approverUserId?: string;
  approverName?: string;
  requiredLevel?: number | null;
  chain: ResolveStep[];
  /** Scalar fields còn lại của response để hiện nguyên trạng. */
  extra: Record<string, string>;
}

export type OrgResource = 'units' | 'positions' | 'users' | 'delegates';

export const RESOLVE_RULES = [
  'escalation', 'manager', 'managerChain', 'unitManager', 'delegate',
] as const;
