import { Identity } from '../../api/types';
import { requestJson } from '../../formspike/api';
import { LocalizedText } from '../../formspike/schema';

// Workspace App client: Design config + Work runtime mounting of pages.


// Hợp đồng Quyền truy cập dùng chung app (appAccess) và page/menu
// (page.access). mode inherit = theo cấp trên; restricted = chỉ
// subjects/scopes/rowAccess khai tại đây. Server enforce + đồng bộ
// sang Permissions; client chỉ soạn thảo.
export type AccessMode = 'inherit' | 'restricted';
export type AccessSubjectType = 'user' | 'group' | 'role';
export type AccessScopeType = 'tenant' | 'app' | 'menu' | 'page' | 'org';
export type AccessRowOperation = 'read' | 'search' | 'export';
export type AccessCmpOp =
  | 'eq' | 'ne' | 'in' | 'startsWith' | 'contains' | 'endsWith'
  | 'like' | 'matches' | 'isNull' | 'isNotNull';

export interface AccessSubject { type: AccessSubjectType; id: string }
export interface AccessScope { type: AccessScopeType; key: string }

export interface AccessCmp {
  op: 'cmp';
  field: string;
  cmp: AccessCmpOp;
  /** `in` = mảng; isNull/isNotNull = null; còn lại chuỗi. */
  value: string | string[] | null;
}

export interface AccessGroup {
  op: 'and' | 'or';
  args: AccessNode[];
}

export type AccessNode = AccessCmp | AccessGroup;

export interface AccessRowRule {
  typeKey: string;
  operations: AccessRowOperation[];
  predicate: AccessGroup;
}

export interface AccessPolicy {
  mode: AccessMode;
  subjects: AccessSubject[];
  scopes: AccessScope[];
  rowAccess: AccessRowRule[];
}

export interface WorkspaceAppPageMount {
  pageKey: string;
  urlSegment: string;
  label: LocalizedText;
  order: number;
  accessPermissions: string[];
  /** Quyền page/menu; vắng mặt = dữ liệu cũ, suy từ accessPermissions. */
  access?: AccessPolicy;
  icon?: string;
  menuGroup?: LocalizedText | null;
  hidden?: boolean;
  appUrl?: string;
  pageUrl?: string;
  favorite?: boolean;
}

export type WorkspaceAppLayoutPreset = 'none' | 'top' | 'left' | 'left-top';

export type WorkspaceAppKind = 'erp' | 'case' | 'hybrid';

export interface WorkspaceAppHeader {
  enabled: boolean;
  showAppName: boolean;
  showPageTitle: boolean;
  showUser: boolean;
}

export interface WorkspaceAppNavigation {
  showInbox: boolean;
  showFavorites: boolean;
}

export type ShellItemType =
  | 'logo' | 'title' | 'pageTitle' | 'search' | 'user' | 'button'
  | 'iconButton' | 'toolbar' | 'divider' | 'spacer';

export type ShellActionKind =
  | 'navigate' | 'createCase' | 'inbox' | 'favorites' | 'customEvent';

export interface ShellAction {
  kind: ShellActionKind;
  path?: string | null;
  targetKey?: string | null;
}

export interface ShellItem {
  id: string;
  type: ShellItemType;
  label: LocalizedText;
  icon?: string | null;
  action?: ShellAction | null;
  badge?: string | null;
  accessGroups: string[];
  accessPermissions: string[];
  variant?: string | null;
}

export type NavTargetKind =
  | 'page' | 'form' | 'report' | 'dashboard' | 'caseList' | 'taskList'
  | 'action';

/** Đích placeholder: ID ổn định + key runtime + version ghim (null=mới nhất). */
export interface PlaceholderTargetRef {
  targetKind?: NavTargetKind | null;
  targetId?: string | null;
  targetKey?: string | null;
  targetVersion?: number | null;
}

export interface PlaceholderBindingRule extends PlaceholderTargetRef {
  subjectType: 'user' | 'group' | 'role';
  subjectId: string;
}

/**
 * Binding placeholder: static = đích trên node; dynamic = luật persona
 * (server resolve user > group > role, không khớp dùng fallback).
 * Runtime client chỉ nhận fallback static, không nhận luật persona.
 */
export interface PlaceholderBinding {
  mode: 'static' | 'dynamic';
  rules: PlaceholderBindingRule[];
  fallback?: PlaceholderTargetRef | null;
}

export interface NavNode {
  id: string;
  type: 'menu' | 'submenu' | 'item' | 'divider';
  label: LocalizedText;
  icon?: string | null;
  path?: string | null;
  targetKind?: NavTargetKind | null;
  targetKey?: string | null;
  targetId?: string | null;
  targetVersion?: number | null;
  binding?: PlaceholderBinding | null;
  badge?: string | null;
  accessGroups: string[];
  accessPermissions: string[];
  hidden: boolean;
  children: NavNode[];
}

/** Contract vỏ ứng dụng kéo-thả: layout.shell version 1. */
export interface ShellLayout {
  version: 1;
  header: ShellItem[];
  navigation: NavNode[];
}

/** Model đích designer gắn vào menu: page/form/report/dashboardComponent. */
export interface TargetModelOption {
  key: string;
  name: string;
  refKey: string;
  type: 'page' | 'form' | 'report' | 'dashboardComponent';
  /** ID ổn định + version hiện tại của model (cho binding ghim). */
  id?: string;
  version?: number;
}

export interface WorkspaceAppLayout {
  preset: WorkspaceAppLayoutPreset;
  sidebarWidth: number;
  defaultCollapsed: boolean;
  showTitle: boolean;
  showSearch: boolean;
  appKind: WorkspaceAppKind;
  header: WorkspaceAppHeader;
  navigation: WorkspaceAppNavigation;
  landingPageUrl: string | null;
  shell?: ShellLayout | null;
}

export interface WorkspaceAppConfig {
  appKey: string;
  appName: string;
  workspaceKey: string;
  tenantId: string;
  enabled: boolean;
  urlSegment: string;
  icon: string;
  theme: string;
  layout: WorkspaceAppLayout;
  order: number;
  usersAccess: string[];
  groupsAccess: string[];
  /** Quyền cấp app; vắng mặt = dữ liệu cũ, suy từ users/groupsAccess. */
  appAccess?: AccessPolicy;
  pages: WorkspaceAppPageMount[];
  version: number;
  expectedVersion?: number;
  updatedAt?: string | null;
}

export interface WorkspaceAppSummary {
  appKey: string;
  appName: string;
  urlSegment: string;
  icon: string;
  theme: string;
  layout: WorkspaceAppLayout;
  order: number;
  pages: WorkspaceAppPageMount[];
}

export interface WorkspaceAppRef {
  appUrl: string;
  pageUrl: string;
}

export interface WorkspaceAppList {
  apps: WorkspaceAppSummary[];
  favorites: WorkspaceAppPageMount[];
  homepage?: WorkspaceAppRef;
}

export interface ResolvedWorkspacePage {
  app: WorkspaceAppSummary;
  page: WorkspaceAppPageMount;
  definition: unknown;
  homepage: boolean;
}

const RUNTIME_BASE = '/api/workspace-apps';

export const workspaceAppApi = {
  getConfig: (identity: Identity, appKey: string) =>
    requestJson<WorkspaceAppConfig>(
      identity, `/api/design/apps/${encodeURIComponent(appKey)}/workspace-app`),
  saveConfig: (identity: Identity, appKey: string, config: WorkspaceAppConfig) =>
    requestJson<WorkspaceAppConfig>(
      identity, `/api/design/apps/${encodeURIComponent(appKey)}/workspace-app`, {
        method: 'PUT',
        body: JSON.stringify(config),
      }),
  list: (identity: Identity) =>
    requestJson<WorkspaceAppList>(identity, RUNTIME_BASE),
  resolvePage: (identity: Identity, appUrl: string, pageUrl: string) =>
    requestJson<ResolvedWorkspacePage>(
      identity,
      `${RUNTIME_BASE}/${encodeURIComponent(appUrl)}/pages/${encodeURIComponent(pageUrl)}`),
  setFavorite: (identity: Identity, appUrl: string, pageUrl: string, favorite: boolean) =>
    requestJson<{ favorite: boolean; favorites: WorkspaceAppPageMount[] }>(
      identity,
      `${RUNTIME_BASE}/${encodeURIComponent(appUrl)}/pages/${encodeURIComponent(pageUrl)}/favorite`,
      { method: 'POST', body: JSON.stringify({ favorite }) }),
  setHomepage: (identity: Identity, ref: WorkspaceAppRef) =>
    requestJson<{ homepage: WorkspaceAppRef }>(identity, `${RUNTIME_BASE}/homepage`, {
      method: 'PUT',
      body: JSON.stringify(ref),
    }),
  clearHomepage: (identity: Identity) =>
    requestJson<{ homepage: null }>(identity, `${RUNTIME_BASE}/homepage`, {
      method: 'DELETE',
    }),
};
