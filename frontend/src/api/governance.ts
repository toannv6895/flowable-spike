import { Identity } from './types';
import { requestJson } from '../formspike/api';

// Governance client: revision diff / deployment approval / app git /
// custom roles / app policy (/api/design/governance).

export interface GovChange {
  kind: 'added' | 'removed' | 'changed';
  path: string;
  element?: string;
  before?: string;
  after?: string;
}

export interface GovRevision {
  seq: number;
  type: string;
  key: string;
  registryVersion?: number | null;
  definitionVersion?: number | null;
  actor?: string | null;
  source?: string | null;
  createdAt: string;
  hash?: string | null;
}

export interface GovDiff {
  type: string;
  key: string;
  name: string;
  // null khi mô hình chưa có nội dung/phiên bản nào (trạng thái trống,
  // không phải lỗi): backend trả diff rỗng thay vì 404.
  from: GovRevision | null;
  to: GovRevision | null;
  added: number;
  removed: number;
  changed: number;
  total: number;
  changes: GovChange[];
}

export interface GovComment {
  id: number;
  author: string;
  body: string;
  createdAt: string;
}

export interface GovOverviewModel {
  type: string; key: string; name: string;
  modelChange: 'added' | 'modified' | 'deleted' | 'unchanged' | string;
  added: number; removed: number; changed: number;
}

export interface GovOverview {
  added: number; modified: number; deleted: number; unchanged: number;
  models: GovOverviewModel[];
}

export interface GovBranch {
  name: string;
  head?: string | null;
  current: boolean;
}

export interface GovApproval {
  id: number;
  requestKey: string;
  appKey: string;
  requester: string;
  status: string;
  reason?: string | null;
  decidedBy?: string | null;
  decisionReason?: string | null;
  packageVersion?: number | null;
  createdAt: string;
  diff?: {
    type: string; key: string; name: string;
    added: number; removed: number; changed: number; total: number;
    modelChange?: string;
    changes: GovChange[];
  }[];
  comments?: GovComment[];
  commentCount?: number;
  overview?: GovOverview;
  approverUsers?: string[];
  approverGroups?: string[];
}

export interface GovPolicy {
  appKey: string;
  workspaceKey: string;
  approvalRequired: boolean;
  gitRemoteUrl?: string | null;
  gitBranch: string;
  gitSecretRef?: string | null;
  gitProvider?: string | null;
  gitBaseBranch?: string | null;
  approverUsers?: string[];
  approverGroups?: string[];
  updatedBy?: string | null;
}

export interface GovRole {
  key: string;
  name: string;
  permissions: string[];
}

export interface GovRoles {
  roles: GovRole[];
  assignments: { roleKey: string; subjectType: string; subjectKey: string }[];
  myPermissions: string[];
  allPermissions: string[];
}

export interface GovPullRequest {
  provider: string;
  number: number;
  title?: string | null;
  state?: string | null;
  merged?: boolean;
  draft?: boolean;
  headBranch?: string | null;
  baseBranch?: string | null;
  url?: string | null;
  existed?: boolean;
}

export interface GovCommit {
  commit: string;
  author?: string | null;
  date?: string | null;
  message?: string | null;
}

export interface GovEnvironment {
  envKey: string;
  displayName?: string | null;
  gitRemoteUrl?: string | null;
  gitBranch?: string | null;
  gitBaseBranch?: string | null;
  gitProvider?: string | null;
  gitSecretRef?: string | null;
  targetBaseUrl?: string | null;
  targetSecretRef?: string | null;
  inboundEnabled: boolean;
  inboundSecretRef?: string | null;
  approvalRequired: boolean;
  production: boolean;
  version: number;
  updatedBy?: string | null;
  updatedAt?: string | null;
}

export interface GovPromotion {
  id: number;
  envKey: string;
  commit?: string | null;
  snapshotHash?: string | null;
  status: string;
  channel?: string | null;
  targetBaseUrl?: string | null;
  packageHash?: string | null;
  remoteStatus?: string | null;
  actor?: string | null;
  reason?: string | null;
  createdAt: string;
}

export interface GovInboundPromotion {
  id: number;
  envKey: string;
  status: string;
  packageHash?: string | null;
  snapshotHash?: string | null;
  sourceInstanceId?: string | null;
  sourceActor?: string | null;
  reason?: string | null;
  decidedBy?: string | null;
  createdAt: string;
  result?: { restored: unknown[]; failed: unknown[] };
  rollbackResult?: { restored: unknown[]; failed: unknown[] };
}

const BASE = '/api/design/governance';
const appPath = (appKey: string, rest: string, workspaceKey?: string) =>
  `${BASE}/apps/${encodeURIComponent(appKey)}${rest}`
  + (workspaceKey ? `?workspaceKey=${encodeURIComponent(workspaceKey)}` : '');

export const governanceApi = {
  policy: (identity: Identity, appKey: string, workspaceKey?: string) =>
    requestJson<GovPolicy>(identity, appPath(appKey, '/policy', workspaceKey)),
  savePolicy: (identity: Identity, appKey: string, workspaceKey: string,
    body: Partial<GovPolicy>) =>
    requestJson<GovPolicy>(identity, appPath(appKey, '/policy', workspaceKey), {
      method: 'PUT', body: JSON.stringify(body),
    }),
  revisions: (identity: Identity, appKey: string, workspaceKey: string,
    type: string, key: string) =>
    requestJson<GovRevision[]>(identity, appPath(appKey,
      `/models/${encodeURIComponent(type)}/${encodeURIComponent(key)}/revisions`,
      workspaceKey)),
  capture: (identity: Identity, appKey: string, workspaceKey: string,
    type: string, key: string) =>
    requestJson<GovRevision>(identity, appPath(appKey,
      `/models/${encodeURIComponent(type)}/${encodeURIComponent(key)}/revisions`,
      workspaceKey), { method: 'POST' }),
  diff: (identity: Identity, appKey: string, workspaceKey: string,
    type: string, key: string, from?: number, to?: number) => {
    const params = new URLSearchParams();
    if (workspaceKey) params.set('workspaceKey', workspaceKey);
    if (from != null) params.set('from', String(from));
    if (to != null) params.set('to', String(to));
    return requestJson<GovDiff>(identity,
      `${BASE}/apps/${encodeURIComponent(appKey)}/models/`
      + `${encodeURIComponent(type)}/${encodeURIComponent(key)}/diff`
      + `?${params.toString()}`);
  },
  approvals: (identity: Identity, appKey: string, workspaceKey?: string,
    scope?: string) => {
    const params = new URLSearchParams();
    if (workspaceKey) params.set('workspaceKey', workspaceKey);
    if (scope) params.set('scope', scope);
    return requestJson<GovApproval[]>(identity,
      `${BASE}/apps/${encodeURIComponent(appKey)}/approvals?${params}`);
  },
  comments: (identity: Identity, id: number) =>
    requestJson<GovComment[]>(identity, `${BASE}/approvals/${id}/comments`),
  addComment: (identity: Identity, id: number, body: string) =>
    requestJson<GovComment>(identity, `${BASE}/approvals/${id}/comments`, {
      method: 'POST', body: JSON.stringify({ body }),
    }),
  submitApproval: (identity: Identity, appKey: string,
    workspaceKey: string, reason?: string) =>
    requestJson<GovApproval>(identity,
      appPath(appKey, '/approvals', workspaceKey), {
        method: 'POST', body: JSON.stringify({ reason }),
      }),
  approval: (identity: Identity, id: number) =>
    requestJson<GovApproval>(identity, `${BASE}/approvals/${id}`),
  decide: (identity: Identity, id: number, approve: boolean,
    reason?: string) =>
    requestJson<GovApproval>(identity,
      `${BASE}/approvals/${id}/${approve ? 'approve' : 'reject'}`, {
        method: 'POST', body: JSON.stringify({ reason }),
      }),
  gitStatus: (identity: Identity, appKey: string, workspaceKey?: string) =>
    requestJson<Record<string, unknown>>(identity,
      appPath(appKey, '/git', workspaceKey)),
  gitCommit: (identity: Identity, appKey: string, workspaceKey: string,
    message?: string) =>
    requestJson<{ commit: string; files: number; unchanged: boolean }>(
      identity, appPath(appKey, '/git/commit', workspaceKey), {
        method: 'POST', body: JSON.stringify({ message }),
      }),
  gitHistory: (identity: Identity, appKey: string, workspaceKey?: string) =>
    requestJson<GovCommit[]>(identity,
      appPath(appKey, '/git/history', workspaceKey)),
  gitDiff: (identity: Identity, appKey: string, workspaceKey: string,
    commit: string) =>
    requestJson<{ commit: string; message?: string;
      files: { status: string; path: string }[]; patch: string }>(
      identity, appPath(appKey,
        `/git/commits/${encodeURIComponent(commit)}/diff`, workspaceKey)),
  gitRestore: (identity: Identity, appKey: string, workspaceKey: string,
    commit: string) =>
    requestJson<{ restored: unknown[]; failed: unknown[] }>(identity,
      appPath(appKey, `/git/commits/${encodeURIComponent(commit)}/restore`,
        workspaceKey), { method: 'POST' }),
  gitPush: (identity: Identity, appKey: string, workspaceKey: string) =>
    requestJson<{ status: string; detail?: string }>(identity,
      appPath(appKey, '/git/push', workspaceKey), { method: 'POST' }),
  gitBranches: (identity: Identity, appKey: string,
    workspaceKey?: string) =>
    requestJson<{ current: string; branches: GovBranch[] }>(identity,
      appPath(appKey, '/git/branches', workspaceKey)),
  gitSwitchBranch: (identity: Identity, appKey: string,
    workspaceKey: string, name: string, create: boolean) =>
    requestJson<{ current: string; branches: GovBranch[] }>(identity,
      appPath(appKey, '/git/branches', workspaceKey), {
        method: 'POST', body: JSON.stringify({ name, create }),
      }),
  gitPullRequests: (identity: Identity, appKey: string,
    workspaceKey: string) =>
    requestJson<{ status: string; provider?: string;
      items: GovPullRequest[] }>(identity,
      appPath(appKey, '/git/pull-requests', workspaceKey)),
  gitPullRequestCreate: (identity: Identity, appKey: string,
    workspaceKey: string, title: string) =>
    requestJson<GovPullRequest>(identity,
      appPath(appKey, '/git/pull-requests', workspaceKey), {
        method: 'POST', body: JSON.stringify({ title }),
      }),
  gitPull: (identity: Identity, appKey: string, workspaceKey: string) =>
    requestJson<{ status: string; detail?: string; commit?: string;
      restored?: number; failed?: number }>(identity,
      appPath(appKey, '/git/pull', workspaceKey), { method: 'POST' }),
  roles: (identity: Identity, appKey: string, workspaceKey?: string) =>
    requestJson<GovRoles>(identity, appPath(appKey, '/roles', workspaceKey)),
  saveRole: (identity: Identity, appKey: string, workspaceKey: string,
    body: GovRole) =>
    requestJson<GovRole>(identity, appPath(appKey, '/roles', workspaceKey), {
      method: 'POST', body: JSON.stringify(body),
    }),
  assign: (identity: Identity, appKey: string, workspaceKey: string,
    body: { roleKey: string; subjectType: string; subjectKey: string }) =>
    requestJson<GovRoles>(identity,
      appPath(appKey, '/roles/assignments', workspaceKey), {
        method: 'POST', body: JSON.stringify(body),
      }),
  environments: (identity: Identity, appKey: string,
    workspaceKey?: string) =>
    requestJson<GovEnvironment[]>(identity,
      appPath(appKey, '/environments', workspaceKey)),
  saveEnvironment: (identity: Identity, appKey: string,
    workspaceKey: string, envKey: string,
    body: Partial<GovEnvironment> & { expectedVersion?: number }) =>
    requestJson<GovEnvironment>(identity, appPath(appKey,
      `/environments/${encodeURIComponent(envKey)}`, workspaceKey),
      { method: 'PUT', body: JSON.stringify(body) }),
  promotions: (identity: Identity, appKey: string,
    workspaceKey: string, envKey: string) =>
    requestJson<GovPromotion[]>(identity, appPath(appKey,
      `/environments/${encodeURIComponent(envKey)}/promotions`,
      workspaceKey)),
  promoteDirect: (identity: Identity, appKey: string,
    workspaceKey: string, envKey: string, reason?: string) =>
    requestJson<GovPromotion>(identity, appPath(appKey,
      `/environments/${encodeURIComponent(envKey)}/promote-direct`,
      workspaceKey),
      { method: 'POST', body: JSON.stringify({ reason }) }),
  inboundPromotions: (identity: Identity, appKey: string,
    workspaceKey: string, envKey: string) =>
    requestJson<GovInboundPromotion[]>(identity, appPath(appKey,
      `/environments/${encodeURIComponent(envKey)}/inbound`,
      workspaceKey)),
  decideInbound: (identity: Identity, appKey: string,
    workspaceKey: string, envKey: string, id: number,
    action: 'approve' | 'reject' | 'rollback', reason?: string) =>
    requestJson<GovInboundPromotion>(identity, appPath(appKey,
      `/environments/${encodeURIComponent(envKey)}/inbound/${id}/${action}`,
      workspaceKey),
      { method: 'POST', body: JSON.stringify({ reason }) }),
  deleteRole: (identity: Identity, appKey: string, workspaceKey: string,
    roleKey: string) =>
    requestJson<GovRoles>(identity, appPath(appKey,
      `/roles/${encodeURIComponent(roleKey)}`, workspaceKey),
      { method: 'DELETE' }),
};
