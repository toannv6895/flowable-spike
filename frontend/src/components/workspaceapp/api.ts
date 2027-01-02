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
  logoUrl?: string | null;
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

/** R108: thuộc tính appbar/sidebar không suy được từ header/nav.
 * Hiện/ẩn logo, tên app, tìm kiếm, menu người dùng, thông báo suy từ
 * header items; vị trí sidebar suy từ layout.preset (left/top). */
export interface ShellAppearance {
  appbarSticky: boolean;
  /** Màu nhấn appbar (#rrggbb) ghi đè theme; null = theo theme. */
  accentColor: string | null;
  sidebarCollapsible: boolean;
  sidebarShowIcons: boolean;
  sidebarShowBadges: boolean;
  /** true: menu nhóm hiện tiêu đề nhóm; false: phẳng, ẩn tiêu đề. */
  sidebarGrouped: boolean;
}

/** Cách trình bày cây điều hướng trong vỏ ứng dụng. */
export type ShellNavigationMode = 'menu' | 'treeButtons';

/** Contract vỏ ứng dụng kéo-thả: layout.shell version 1. */
export interface ShellLayout {
  version: 1;
  header: ShellItem[];
  navigation: NavNode[];
  /**
   * menu = cây trái mở đích ngay; treeButtons = cây cha-con trái
   * chọn nhánh, lưới nút phải mở Page/Form/Report/dashboard/action.
   * Vắng mặt ở dữ liệu cũ = menu.
   */
  navigationMode?: ShellNavigationMode;
  /** R108; vắng mặt ở dữ liệu cũ = mặc định. */
  appearance?: ShellAppearance;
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
  /**
   * R109 logo backend: POST data URI -> server lưu riêng (cột logo)
   * và trả logoUrl runtime `/api/workspace-apps/{appUrl}/logo`
   * (GET có kiểm quyền thấy app). Lỗi/không có endpoint -> caller
   * fallback data URI inline trong shell config, có nhãn rõ.
   */
  uploadLogo: (identity: Identity, appKey: string, dataUri: string) =>
    requestJson<{ logoUrl: string }>(
      identity,
      `/api/design/apps/${encodeURIComponent(appKey)}/workspace-app/logo`,
      { method: 'POST', body: JSON.stringify({ dataUri }) }),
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

/** Một mục chọn được trong danh bạ thật (id là khoá lưu vào spec). */
export interface AccessDirectoryOption {
  id: string;
  label: string;
  sub?: string;
}

export interface AccessRecordField {
  name: string;
  label: string;
  sensitive: boolean;
}

export interface AccessRecordType {
  typeKey: string;
  label: string;
  fields: AccessRecordField[];
}

/**
 * Danh bạ cho picker Quyền truy cập. Nguồn nào lỗi/không quyền thì
 * rỗng + ghi vào `failed` để UI hiện trạng thái và đường nhập mã thủ
 * công, không bịa id và không chặn sửa phần còn lại.
 */
export interface AccessDirectory {
  groups: AccessDirectoryOption[];
  roles: AccessDirectoryOption[];
  users: AccessDirectoryOption[];
  orgUnits: AccessDirectoryOption[];
  recordTypes: AccessRecordType[];
  failed: string[];
}

export const EMPTY_ACCESS_DIRECTORY: AccessDirectory = {
  groups: [], roles: [], users: [], orgUnits: [], recordTypes: [],
  failed: [],
};

type DirectoryRow = Record<string, unknown>;

function directoryRows(raw: unknown): DirectoryRow[] {
  if (Array.isArray(raw)) return raw as DirectoryRow[];
  const items = (raw as { items?: unknown } | null)?.items;
  return Array.isArray(items) ? items as DirectoryRow[] : [];
}

function directoryText(row: DirectoryRow, ...fields: string[]): string {
  for (const field of fields) {
    const value = row[field];
    if (typeof value === 'string' && value.trim()) return value.trim();
    if (typeof value === 'number') return String(value);
  }
  return '';
}

function localizedLabel(row: DirectoryRow, locale: string): string {
  const labels = row.labels;
  if (labels && typeof labels === 'object' && !Array.isArray(labels)) {
    const map = labels as Record<string, unknown>;
    for (const key of [locale, 'vi', 'en']) {
      const value = map[key];
      if (typeof value === 'string' && value.trim()) return value.trim();
    }
  }
  return '';
}

function toOptions(
  raw: unknown,
  idFields: string[],
  labelFields: string[],
  locale: string,
): AccessDirectoryOption[] {
  const seen = new Set<string>();
  const options: AccessDirectoryOption[] = [];
  for (const row of directoryRows(raw)) {
    const id = directoryText(row, ...idFields);
    if (!id || seen.has(id)) continue;
    seen.add(id);
    const label = localizedLabel(row, locale)
      || directoryText(row, ...labelFields) || id;
    const memberCount = typeof row.memberCount === 'number'
      ? row.memberCount : null;
    const sub = directoryText(row, 'email', 'description')
      || (memberCount !== null && label !== id ? String(memberCount) : '');
    options.push(sub ? { id, label, sub } : { id, label });
  }
  return options;
}

function toRecordTypes(raw: unknown, locale: string): AccessRecordType[] {
  return directoryRows(raw).flatMap((row) => {
    const typeKey = directoryText(row, 'typeKey', 'key');
    if (!typeKey) return [];
    const fields = directoryRows(row.fields).flatMap((field) => {
      const name = directoryText(field, 'name', 'key');
      if (!name) return [];
      return [{
        name,
        label: localizedLabel(field, locale) || name,
        sensitive: field.sensitive === true,
      }];
    });
    return [{
      typeKey,
      label: localizedLabel(row, locale) || typeKey,
      fields,
    }];
  });
}

/** Tải danh bạ thật song song; từng nguồn lỗi độc lập. */
export async function fetchAccessDirectory(
  identity: Identity,
  locale: string,
): Promise<AccessDirectory> {
  const sources = [
    ['groups', '/api/identity/groups'],
    ['users', '/api/identity/users'],
    ['roles', '/api/rbac/roles'],
    ['orgUnits', '/api/org/units'],
    ['recordTypes', '/api/records/definitions'],
  ] as const;
  const results = await Promise.all(sources.map(async ([name, url]) => {
    try {
      return { name, raw: await requestJson<unknown>(identity, url) };
    } catch {
      return { name, raw: null };
    }
  }));
  const byName = new Map(results.map((result) => [result.name, result.raw]));
  return {
    groups: toOptions(byName.get('groups'), ['id', 'key', 'name'],
      ['label', 'name'], locale),
    users: toOptions(byName.get('users'), ['id', 'userId', 'key'],
      ['displayName', 'label', 'name'], locale),
    roles: toOptions(byName.get('roles'), ['roleKey', 'key', 'id'],
      ['label', 'name'], locale),
    orgUnits: toOptions(byName.get('orgUnits'), ['code', 'key', 'id'],
      ['name', 'label'], locale),
    recordTypes: toRecordTypes(byName.get('recordTypes'), locale),
    failed: results.filter((result) => result.raw === null)
      .map((result) => result.name),
  };
}
