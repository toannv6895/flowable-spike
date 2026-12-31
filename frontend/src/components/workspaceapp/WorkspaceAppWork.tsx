import { t as tr } from '../../i18n';
import { ReactNode, useCallback, useEffect, useRef, useState } from 'react';
import {
  AccountBookOutlined, AppstoreOutlined, AuditOutlined, BankOutlined,
  BarChartOutlined, BellOutlined, BoxPlotOutlined, CalendarOutlined,
  CheckCircleOutlined, ClockCircleOutlined, ContactsOutlined,
  DashboardOutlined, DatabaseOutlined, DownOutlined, FileOutlined,
  FileTextOutlined, FolderOutlined, HomeOutlined, InboxOutlined,
  LayoutOutlined, MailOutlined, MenuFoldOutlined, MenuUnfoldOutlined,
  MessageOutlined, PlusOutlined, PushpinFilled, PushpinOutlined,
  RightOutlined, SearchOutlined, SettingOutlined, ShoppingCartOutlined,
  StarFilled, StarOutlined, TeamOutlined, UnorderedListOutlined,
  UserOutlined, WalletOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import {
  describeError, FormApiError, workApi,
} from '../../formspike/api';
import {
  normalizeFormDefinition, normalizeUnifiedPageDefinition,
} from '../../formspike/normalize';
import { designApi } from '../../api/design';
import { modelTypesApi } from '../modeltypes/api';
import {
  parseReportDefinition, renderReport,
} from '../../reportdesigner/reportApi';
import {
  Locale, LocalizedText, resolveLabel, UnifiedPageSchema,
} from '../../formspike/schema';
import { AntdFormView } from '../AntdFormView';
import { EditorLoading, IconBtn, toastError } from '../ui';
import {
  ResolvedWorkspacePage, workspaceAppApi, WorkspaceAppList, WorkspaceAppRef,
} from './api';
import {
  fallbackPageHash, filterWorkspaceApps, groupPages, homepageHash,
  isSelected,
  landingPageUrl, normalizeWorkspaceLayout, pageHash, pageLabel, sortApps,
  WORK_HASH, workspaceTheme,
} from './logic';
import { Btn } from '../../ui';
// Work shell with Workspace App menu: favorites, then each app (level 1)
// with its pages (sub-menu). Clicking an app opens its first page; the
// hash route #/<appUrl>/<pageUrl> deep-links and survives reload. With
// no route the inbox children render, unless the user set a homepage.

const APP_ICONS: Record<string, ReactNode> = {
  appstore: <AppstoreOutlined aria-hidden />,
  dashboard: <DashboardOutlined aria-hidden />,
  layout: <LayoutOutlined aria-hidden />,
  home: <HomeOutlined aria-hidden />,
  folder: <FolderOutlined aria-hidden />,
  team: <TeamOutlined aria-hidden />,
  bank: <BankOutlined aria-hidden />,
  file: <FileOutlined aria-hidden />,
  inbox: <InboxOutlined aria-hidden />,
  star: <StarOutlined aria-hidden />,
  search: <SearchOutlined aria-hidden />,
  user: <UserOutlined aria-hidden />,
  plus: <PlusOutlined aria-hidden />,
  fileText: <FileTextOutlined aria-hidden />,
  setting: <SettingOutlined aria-hidden />,
  bell: <BellOutlined aria-hidden />,
  calendar: <CalendarOutlined aria-hidden />,
  unorderedList: <UnorderedListOutlined aria-hidden />,
  checkCircle: <CheckCircleOutlined aria-hidden />,
  clockCircle: <ClockCircleOutlined aria-hidden />,
  shoppingCart: <ShoppingCartOutlined aria-hidden />,
  barChart: <BarChartOutlined aria-hidden />,
  message: <MessageOutlined aria-hidden />,
  mail: <MailOutlined aria-hidden />,
  database: <DatabaseOutlined aria-hidden />,
  contacts: <ContactsOutlined aria-hidden />,
  audit: <AuditOutlined aria-hidden />,
  wallet: <WalletOutlined aria-hidden />,
  accountBook: <AccountBookOutlined aria-hidden />,
  box: <BoxPlotOutlined aria-hidden />,
};


// ---- Application shell kéo-thả (layout.shell, contract version 1) ----
// Type khai cục bộ trong file runtime này vì api.ts chưa có shell type
// (tránh va chạm với đội designer/backend đang sửa api/logic/styles).
// Parser fail-closed: shell lạ/sai version -> null -> giữ nguyên hành vi
// cũ (header + menu theo preset). Đích chưa nối runtime (report /
// dashboard / caseList / action) hiện trạng thái partial rõ ràng trong
// vùng chính, không giả lập dữ liệu.

export type ShellHeaderItemType =
  | 'logo' | 'title' | 'pageTitle' | 'search' | 'user'
  | 'button' | 'iconButton' | 'toolbar' | 'divider' | 'spacer';

export type ShellNavNodeType = 'menu' | 'submenu' | 'item' | 'divider';

export type ShellTargetKind =
  | 'page' | 'form' | 'report' | 'dashboard' | 'caseList' | 'taskList'
  | 'action';

export interface ShellTargetRef {
  targetKind?: string;
  targetId?: string;
  targetKey?: string;
  targetVersion?: number;
}

export type ShellActionName = 'inbox' | 'favorites' | 'navigate' | 'createCase';

export interface ShellActionRef {
  type?: string;
  kind?: string;
  path?: string;
  targetKind?: string;
  targetKey?: string;
}

export type ShellActionInput = string | ShellActionRef;

export interface ShellItem {
  id?: string;
  type: ShellHeaderItemType;
  label?: LocalizedText;
  icon?: string;
  action?: ShellActionInput;
  badge?: LocalizedText | number;
  hidden?: boolean;
  path?: string;
  targetKind?: string;
  targetKey?: string;
  children?: ShellItem[];
}

export interface ShellNavNode {
  id?: string;
  type: ShellNavNodeType;
  label?: LocalizedText;
  icon?: string;
  path?: string;
  targetKind?: string;
  targetKey?: string;
  targetId?: string;
  targetVersion?: number;
  /** Chỉ fallback static còn ở runtime; luật persona server đã resolve. */
  binding?: { mode?: string; fallback?: ShellTargetRef | null } | null;
  badge?: LocalizedText | number;
  hidden?: boolean;
  action?: ShellActionInput;
  children?: ShellNavNode[];
}

export type ShellNavigationMode = 'menu' | 'treeButtons';

export interface WorkspaceShellLayout {
  version: 1;
  header: ShellItem[];
  navigation: ShellNavNode[];
  navigationMode: ShellNavigationMode;
}

export interface ShellButtonItem {
  node: ShellNavNode;
  nodeKey: string;
  /** Menu/submenu cha theo thứ tự từ gốc tới lá. */
  groupPath: ShellNavNode[];
}

export type ShellDestinationKind =
  | 'page' | 'inbox' | 'favorites' | 'createCase' | 'placeholder'
  | 'partial';

export type ShellPartialReason =
  | 'target-not-connected' | 'unknown-action' | 'missing-target'
  | 'unsafe-path' | 'target-not-found';

export interface ShellDestination {
  kind: ShellDestinationKind;
  /** Hash đích khi kind là page/inbox. */
  hash?: string;
  label: string;
  targetKind?: string;
  targetKey?: string;
  targetId?: string;
  targetVersion?: number;
  fallback?: ShellTargetRef | null;
  path?: string;
  reason?: ShellPartialReason;
}

const SHELL_HEADER_TYPES = new Set<string>([
  'logo', 'title', 'pageTitle', 'search', 'user',
  'button', 'iconButton', 'toolbar', 'divider', 'spacer',
]);
const SHELL_NAV_TYPES = new Set<string>(['menu', 'submenu', 'item', 'divider']);
const SHELL_MAX_DEPTH = 6;
const SHELL_MAX_NODES = 500;

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function textOrUndefined(value: unknown): string | undefined {
  return typeof value === 'string' && value.trim() ? value.trim() : undefined;
}

function labelOrUndefined(value: unknown): LocalizedText | undefined {
  if (typeof value === 'string') return value.trim() ? value : undefined;
  if (isRecord(value)) {
    const vi = textOrUndefined(value.vi);
    const en = textOrUndefined(value.en);
    if (vi || en) return { vi, en };
  }
  return undefined;
}

function badgeOrUndefined(
  value: unknown,
): LocalizedText | number | undefined {
  if (typeof value === 'number' && Number.isFinite(value)) return value;
  return labelOrUndefined(value);
}

function actionOrUndefined(value: unknown): ShellActionInput | undefined {
  if (typeof value === 'string') return textOrUndefined(value);
  if (isRecord(value)) {
    const ref: ShellActionRef = {
      type: textOrUndefined(value.type),
      kind: textOrUndefined(value.kind),
      path: textOrUndefined(value.path),
      targetKind: textOrUndefined(value.targetKind),
      targetKey: textOrUndefined(value.targetKey),
    };
    return Object.values(ref).some(Boolean) ? ref : undefined;
  }
  return undefined;
}

interface ShellParseBudget { count: number }

function parseShellTargetRef(value: unknown): ShellTargetRef | null {
  if (!isRecord(value)) return null;
  const ref: ShellTargetRef = {
    targetKind: textOrUndefined(value.targetKind),
    targetId: textOrUndefined(value.targetId),
    targetKey: textOrUndefined(value.targetKey),
    targetVersion: typeof value.targetVersion === 'number'
      && Number.isInteger(value.targetVersion)
      && value.targetVersion >= 1 ? value.targetVersion : undefined,
  };
  return ref.targetKey || ref.targetId ? ref : null;
}

function parseShellBinding(
  value: unknown,
): ShellNavNode['binding'] {
  if (!isRecord(value)) return undefined;
  return {
    mode: textOrUndefined(value.mode),
    fallback: parseShellTargetRef(value.fallback),
  };
}

function parseShellItem(
  raw: unknown, depth: number, budget: ShellParseBudget,
): ShellItem | null {
  if (!isRecord(raw) || depth > SHELL_MAX_DEPTH
    || budget.count >= SHELL_MAX_NODES) return null;
  const type = textOrUndefined(raw.type);
  if (!type || !SHELL_HEADER_TYPES.has(type)) return null;
  budget.count += 1;
  const children = Array.isArray(raw.children)
    ? raw.children
      .map((child) => parseShellItem(child, depth + 1, budget))
      .filter((child): child is ShellItem => child !== null)
    : undefined;
  return {
    id: textOrUndefined(raw.id),
    type: type as ShellHeaderItemType,
    label: labelOrUndefined(raw.label),
    icon: textOrUndefined(raw.icon),
    action: actionOrUndefined(raw.action),
    badge: badgeOrUndefined(raw.badge),
    hidden: raw.hidden === true,
    path: textOrUndefined(raw.path),
    targetKind: textOrUndefined(raw.targetKind),
    targetKey: textOrUndefined(raw.targetKey),
    children: children && children.length ? children : undefined,
  };
}

function parseShellNavNode(
  raw: unknown, depth: number, budget: ShellParseBudget,
): ShellNavNode | null {
  if (!isRecord(raw) || depth > SHELL_MAX_DEPTH
    || budget.count >= SHELL_MAX_NODES) return null;
  const type = textOrUndefined(raw.type);
  if (!type || !SHELL_NAV_TYPES.has(type)) return null;
  budget.count += 1;
  const children = Array.isArray(raw.children)
    ? raw.children
      .map((child) => parseShellNavNode(child, depth + 1, budget))
      .filter((child): child is ShellNavNode => child !== null)
    : undefined;
  return {
    id: textOrUndefined(raw.id),
    type: type as ShellNavNodeType,
    label: labelOrUndefined(raw.label),
    icon: textOrUndefined(raw.icon),
    path: textOrUndefined(raw.path),
    targetKind: textOrUndefined(raw.targetKind),
    targetKey: textOrUndefined(raw.targetKey),
    targetId: textOrUndefined(raw.targetId),
    targetVersion: typeof raw.targetVersion === 'number'
      && Number.isInteger(raw.targetVersion) && raw.targetVersion >= 1
      ? raw.targetVersion : undefined,
    binding: parseShellBinding(raw.binding),
    badge: badgeOrUndefined(raw.badge),
    hidden: raw.hidden === true,
    action: actionOrUndefined(raw.action),
    children: children && children.length ? children : undefined,
  };
}

/**
 * Đọc layout.shell (chấp nhận cả object shell trần để tương thích).
 * Không có shell / version lạ / header+navigation không phải mảng
 * -> null, runtime giữ nguyên hành vi cũ.
 */
export function parseWorkspaceShell(
  layoutOrShell: unknown,
): WorkspaceShellLayout | null {
  if (!isRecord(layoutOrShell)) return null;
  const raw = isRecord(layoutOrShell.shell)
    ? layoutOrShell.shell : layoutOrShell;
  if (!Array.isArray(raw.header) && !Array.isArray(raw.navigation)) {
    return null;
  }
  if (raw.version !== undefined && raw.version !== 1) return null;
  const budget: ShellParseBudget = { count: 0 };
  const header = Array.isArray(raw.header)
    ? raw.header
      .map((item) => parseShellItem(item, 0, budget))
      .filter((item): item is ShellItem => item !== null)
    : [];
  const navigation = Array.isArray(raw.navigation)
    ? raw.navigation
      .map((node) => parseShellNavNode(node, 0, budget))
      .filter((node): node is ShellNavNode => node !== null)
    : [];
  // Shell rỗng cả hai vùng coi như chưa cấu hình: giữ menu/header cũ
  // thay vì làm mất điều hướng của app chưa thiết kế shell.
  if (!header.length && !navigation.length) return null;
  return {
    version: 1, header, navigation,
    navigationMode: raw.navigationMode === 'treeButtons'
      ? 'treeButtons' : 'menu',
  };
}

/**
 * Nút chức năng của mode treeButtons: mọi item/đích lá hiện được sau
 * lọc quyền + prune hidden ở server/client, kèm đường nhóm cha để
 * lưới phải nhóm theo phân hệ. Divider/nhóm không thành nút.
 */
export function collectShellButtonItems(
  nodes: ShellNavNode[], pathPrefix = 'nav',
  groupPath: ShellNavNode[] = [],
): ShellButtonItem[] {
  return nodes.flatMap((node, index) => {
    const nodeKey = `${pathPrefix}/${index}${node.id ? `:${node.id}` : ''}`;
    if (node.type === 'divider' || node.hidden) return [];
    const children = node.children ?? [];
    if ((node.type === 'menu' || node.type === 'submenu')
      && children.length) {
      return collectShellButtonItems(
        children, nodeKey, [...groupPath, node]);
    }
    if (node.type === 'item' || shellNodeHasTarget(node)) {
      return [{ node, nodeKey, groupPath }];
    }
    return children.length
      ? collectShellButtonItems(children, nodeKey, groupPath) : [];
  });
}

export function findShellNavNodeByKey(
  nodes: ShellNavNode[], wantedKey: string, pathPrefix = 'nav',
): ShellNavNode | null {
  for (const [index, node] of nodes.entries()) {
    const nodeKey = `${pathPrefix}/${index}${node.id ? `:${node.id}` : ''}`;
    if (nodeKey === wantedKey) return node;
    const found = node.children
      ? findShellNavNodeByKey(node.children, wantedKey, nodeKey) : null;
    if (found) return found;
  }
  return null;
}

export function shellLabel(
  label: LocalizedText | undefined, locale: Locale, fallback = '',
): string {
  return resolveLabel(label, locale) || fallback;
}

export function shellBadgeText(
  badge: LocalizedText | number | undefined, locale: Locale,
): string {
  if (badge === undefined || badge === null) return '';
  if (typeof badge === 'number') return String(badge);
  return resolveLabel(badge, locale);
}

/** Header items hiện được: bỏ hidden; toolbar có con nhưng con ẩn hết
 *  thì bỏ luôn (không hồi sinh nút mặc định trái ý người thiết kế). */
export function visibleShellHeaderItems(items: ShellItem[]): ShellItem[] {
  return items.flatMap((item) => {
    if (item.hidden) return [];
    if (item.type === 'toolbar' && item.children?.length) {
      const children = visibleShellHeaderItems(item.children);
      return children.length ? [{ ...item, children }] : [];
    }
    return [item];
  });
}

function shellNodeHasTarget(node: ShellNavNode): boolean {
  return Boolean(node.action || node.path || node.targetKey
    || node.targetKind);
}

/** Cây navigation hiện được: bỏ hidden, bỏ nhóm rỗng không đích,
 *  gộp divider trùng/ở đầu-cuối mỗi cấp. */
export function pruneShellNavigation(nodes: ShellNavNode[]): ShellNavNode[] {
  const pruned = nodes.flatMap((node) => {
    if (node.hidden) return [];
    if (node.type === 'divider') return [node];
    const children = node.children
      ? pruneShellNavigation(node.children) : undefined;
    if ((node.type === 'menu' || node.type === 'submenu')
      && !children?.length && !shellNodeHasTarget(node)) return [];
    return [{ ...node, children: children?.length ? children : undefined }];
  });
  return pruned.filter((node, index) => node.type !== 'divider'
    || (index > 0 && index < pruned.length - 1
      && pruned[index - 1].type !== 'divider'));
}

function foldShellText(value: string): string {
  return value.normalize('NFD').replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd').replace(/Đ/g, 'D').toLowerCase();
}

/** Lọc cây navigation theo ô tìm kiếm của shell: giữ tổ tiên của mục
 *  khớp, bỏ divider khi đang lọc. Query rỗng -> cây đã prune. */
export function filterShellNavigation(
  nodes: ShellNavNode[], query: string, locale: Locale,
): ShellNavNode[] {
  const visible = pruneShellNavigation(nodes);
  const needle = foldShellText(query.trim());
  if (!needle) return visible;
  const walk = (list: ShellNavNode[]): ShellNavNode[] => list.flatMap((node) => {
    if (node.type === 'divider') return [];
    const children = node.children ? walk(node.children) : undefined;
    const selfMatches = foldShellText(shellLabel(node.label, locale))
      .includes(needle);
    if (!selfMatches && !children?.length) return [];
    return [{
      ...node,
      children: children?.length ? children : undefined,
    }];
  });
  return walk(visible);
}

function normalizeShellActionName(
  action: ShellActionInput | undefined,
): { name: string; ref?: ShellActionRef } {
  if (!action) return { name: '' };
  const raw = typeof action === 'string'
    ? action : (action.type ?? action.kind ?? '');
  const key = raw.trim().replace(/[-_\s]+(.)/g,
    (_match, chr: string) => chr.toUpperCase());
  const lowered = key.charAt(0).toLowerCase() + key.slice(1);
  const aliases: Record<string, string> = {
    favourite: 'favorites', favourites: 'favorites', favorite: 'favorites',
    create: 'createCase', newCase: 'createCase',
  };
  return {
    name: aliases[lowered] ?? lowered,
    ref: typeof action === 'string' ? undefined : action,
  };
}

function normalizeShellTargetKind(kind: string | undefined): string {
  if (!kind) return '';
  const key = kind.trim().replace(/[-_\s]+(.)/g,
    (_match, chr: string) => chr.toUpperCase());
  const lowered = key.charAt(0).toLowerCase() + key.slice(1);
  if (lowered === 'caselist') return 'caseList';
  if (lowered === 'tasklist') return 'taskList';
  return lowered;
}

const SHELL_RESERVED_SEGMENTS = new Set([
  'tasks', 'work', 'design', 'hub', 'inspect', 'api', 'login',
]);

function isSafeShellSegment(segment: string): boolean {
  return segment !== '.' && segment !== '..'
    && /^[^\s/?#\\]+$/.test(segment);
}

export interface ShellPageRef { pageKey: string; urlSegment: string }

function resolveShellPageRef(
  ref: string, appUrl: string, pages: ShellPageRef[] | undefined,
): { hash: string } | { reason: ShellPartialReason } {
  const value = ref.trim();
  if (/^(?:[a-z][a-z0-9+.-]*:)?\/\//i.test(value)
    || /^[a-z][a-z0-9+.-]*:/i.test(value)) {
    return { reason: 'unsafe-path' };
  }
  const isHash = value.startsWith('#/');
  const segments = value.replace(/^#?\//, '').split('/')
    .filter(Boolean)
    .map((segment) => {
      try { return decodeURIComponent(segment); } catch { return segment; }
    });
  if (!segments.length || segments.length > 2
    || segments.some((segment) => !isSafeShellSegment(segment))) {
    return { reason: 'unsafe-path' };
  }
  if (segments.length === 2) {
    if (SHELL_RESERVED_SEGMENTS.has(segments[0])) {
      return { reason: 'unsafe-path' };
    }
    // path dạng app/page (kể cả #/app/page): mở đúng app đó.
    return { hash: pageHash(segments[0], segments[1]) };
  }
  if (isHash && segments[0] === 'work') return { hash: WORK_HASH };
  if (SHELL_RESERVED_SEGMENTS.has(segments[0])) {
    return { reason: 'unsafe-path' };
  }
  // Một segment: pageUrl hoặc pageKey trong app hiện tại. Có danh sách
  // page đã cấp quyền mà không khớp -> đích không còn, không điều hướng
  // vào trang 404.
  const mounted = pages?.find((page) => page.urlSegment === segments[0]
    || page.pageKey === segments[0]);
  if (mounted) return { hash: pageHash(appUrl, mounted.urlSegment) };
  if (pages && pages.length) return { reason: 'target-not-found' };
  return { hash: pageHash(appUrl, segments[0]) };
}

export interface ShellTargetInput {
  appUrl: string;
  label: string;
  action?: ShellActionInput;
  path?: string;
  targetKind?: string;
  targetKey?: string;
  targetId?: string;
  targetVersion?: number;
  binding?: ShellNavNode['binding'];
  pages?: ShellPageRef[];
}

/**
 * Quyết định đích của một nút/mục shell. Chỉ inbox/favorites/
 * createCase/navigate + page/form là chạy thật; report/dashboard/
 * caseList/action và action lạ -> partial (hiện trạng thái, không
 * thực thi tuỳ tiện, không mở URL ngoài).
 */
export function resolveShellDestination(
  input: ShellTargetInput,
): ShellDestination {
  const { name, ref } = normalizeShellActionName(input.action);
  const targetKind = normalizeShellTargetKind(
    input.targetKind ?? ref?.targetKind);
  const targetKey = input.targetKey ?? ref?.targetKey;
  const path = input.path ?? ref?.path;
  const base = {
    label: input.label, targetKind, targetKey, path,
    targetId: input.targetId, targetVersion: input.targetVersion,
    fallback: input.binding?.fallback ?? null,
  };
  if (name === 'inbox') return { ...base, kind: 'inbox', hash: WORK_HASH };
  if (name === 'favorites') return { ...base, kind: 'favorites' };
  if (name === 'createCase') return { ...base, kind: 'createCase' };
  // Placeholder runtime đích thật: form/report/dashboard/caseList/
  // taskList/action mở panel dữ liệu thật trong shell (không partial).
  // Form đã mount thành page trong app thì mở route page như cũ.
  if (targetKind === 'form' && targetKey && input.pages?.some(
    (page) => page.pageKey === targetKey
      || page.urlSegment === targetKey)) {
    const mounted = input.pages.find(
      (page) => page.pageKey === targetKey
        || page.urlSegment === targetKey);
    return {
      ...base, kind: 'page',
      hash: pageHash(input.appUrl, mounted!.urlSegment),
    };
  }
  if (targetKind === 'form' || targetKind === 'report'
    || targetKind === 'dashboard' || targetKind === 'action') {
    if (!targetKey && !input.targetId) {
      return { ...base, kind: 'partial', reason: 'missing-target' };
    }
    return { ...base, kind: 'placeholder' };
  }
  if (targetKind === 'caseList' || targetKind === 'taskList') {
    return {
      ...base, kind: 'placeholder',
      targetKey: targetKey ?? (targetKind === 'taskList' ? 'mine' : 'all'),
    };
  }
  const pageRef = path ?? targetKey;
  if (name === 'navigate' || targetKind === 'page'
    || targetKind === 'form' || pageRef) {
    if (!pageRef) {
      return { ...base, kind: 'partial', reason: 'missing-target' };
    }
    const resolved = resolveShellPageRef(pageRef, input.appUrl, input.pages);
    if ('reason' in resolved) {
      return { ...base, kind: 'partial', reason: resolved.reason };
    }
    return {
      ...base,
      kind: resolved.hash === WORK_HASH ? 'inbox' : 'page',
      hash: resolved.hash,
    };
  }
  if (name) return { ...base, kind: 'partial', reason: 'unknown-action' };
  return { ...base, kind: 'partial', reason: 'missing-target' };
}

/** Node (hoặc con cháu) có đang trỏ tới route hiện tại không. */
export function shellNavNodeContainsRoute(
  node: ShellNavNode, appUrl: string, pageUrl: string,
  pages?: ShellPageRef[],
): boolean {
  const destination = resolveShellDestination({
    appUrl, label: '', action: node.action, path: node.path,
    targetKind: node.targetKind, targetKey: node.targetKey, pages,
  });
  if (destination.kind === 'page'
    && destination.hash === pageHash(appUrl, pageUrl)) return true;
  return (node.children ?? []).some((child) => shellNavNodeContainsRoute(
    child, appUrl, pageUrl, pages));
}

/** Mục đầu tiên có đích trong cây (cho Enter ở ô tìm kiếm shell). */
export function firstShellNavTarget(
  nodes: ShellNavNode[],
): ShellNavNode | null {
  for (const node of nodes) {
    if (node.type === 'item' || shellNodeHasTarget(node)) {
      if (node.type !== 'divider') return node;
    }
    const found = node.children ? firstShellNavTarget(node.children) : null;
    if (found) return found;
  }
  return null;
}

const SHELL_ICON_ALIASES: Record<string, string> = {
  favorite: 'star', favourites: 'star', favorites: 'star',
  create: 'plus', add: 'plus', new: 'plus',
  report: 'fileText', reports: 'fileText',
  settings: 'setting', gear: 'setting',
  users: 'team', userGroup: 'team', people: 'team',
  grid: 'appstore', apps: 'appstore',
  list: 'unorderedList', tasks: 'checkCircle', task: 'checkCircle',
  chart: 'barChart', analytics: 'barChart',
  case: 'folder', cases: 'folder',
  approval: 'audit', approve: 'audit',
  money: 'wallet', finance: 'bank', accounting: 'accountBook',
  cart: 'shoppingCart', order: 'shoppingCart', orders: 'shoppingCart',
  shop: 'shoppingCart', boxPlot: 'box', container: 'box',
  product: 'box', products: 'box', inventory: 'database',
  customer: 'contacts', customers: 'contacts',
  bell: 'bell', notification: 'bell', notifications: 'bell',
  message: 'message', messages: 'message',
  calendar: 'calendar', clock: 'clockCircle',
  search: 'search', inbox: 'inbox', home: 'home', user: 'user',
  dashboard: 'dashboard', layout: 'layout', folder: 'folder',
  team: 'team', bank: 'bank', file: 'file', appstore: 'appstore',
  star: 'star', plus: 'plus', setting: 'setting',
};

function shellIconKey(icon: string | undefined): string {
  if (!icon) return '';
  const cleaned = icon.trim()
    .replace(/[-_\s]+(.)/g, (_m, chr: string) => chr.toUpperCase())
    .replace(/(Outlined|Filled|TwoTone)$/i, '');
  const lowered = cleaned.charAt(0).toLowerCase() + cleaned.slice(1);
  return SHELL_ICON_ALIASES[lowered] ?? lowered;
}


// ---- Placeholder runtime: đích thật trong shell ứng dụng ----
// form/report/dashboard/caseList/taskList/action tải dữ liệu thật từ
// API runtime tương ứng; đích chính lỗi và có fallback thì thử đích
// dự phòng một lần và ghi rõ đang dùng dự phòng. Version ghim được
// truyền cho dashboard component (pinnedVersion); form/report hiện
// version ghim để đối chiếu (API definition hiện trả bản mới nhất).

type PlaceholderState =
  | { status: 'loading' }
  | { status: 'error'; message: string }
  | { status: 'form'; schema: UnifiedPageSchema }
  | { status: 'report'; url: string }
  | { status: 'rows'; columns: string[]; rows: string[][]; total: number }
  | { status: 'action'; message: string };

export async function loadPlaceholder(
  identity: Identity, kind: string, targetKey: string,
  targetVersion?: number,
): Promise<PlaceholderState> {
  if (kind === 'form') {
    const definition = await workApi.getFormDefinition(
      identity, targetKey);
    const form = normalizeFormDefinition(definition, targetKey);
    const schema = form
      ? normalizeUnifiedPageDefinition(form, targetKey) : null;
    if (!schema) throw new Error('form definition empty');
    return { status: 'form', schema };
  }
  if (kind === 'report') {
    const model = await designApi.getModel(identity, targetKey, 'report');
    const definition = parseReportDefinition(
      model.content ?? null, targetKey, model.name ?? targetKey);
    if (!definition) throw new Error('report definition empty');
    const blob = await renderReport(
      identity, 'preview', definition, 'PDF', {});
    return { status: 'report', url: URL.createObjectURL(blob) };
  }
  if (kind === 'dashboard') {
    const result = await modelTypesApi.componentQuery(
      identity, targetKey, {
        parameters: {},
        ...(targetVersion ? { pinnedVersion: targetVersion } : {}),
      });
    const points = Array.isArray(result.points)
      ? result.points as { label?: unknown; value?: unknown }[] : [];
    const items = Array.isArray(result.items)
      ? result.items as Record<string, unknown>[] : [];
    if (points.length) {
      return {
        status: 'rows', columns: ['', ''],
        rows: points.map((p) => [
          String(p.label ?? ''), String(p.value ?? '')]),
        total: points.length,
      };
    }
    const columns = items.length
      ? Object.keys(items[0]).slice(0, 5) : [];
    return {
      status: 'rows', columns,
      rows: items.slice(0, 20).map((item) => columns.map(
        (c) => String(item[c] ?? ''))),
      total: typeof result.total === 'number'
        ? result.total : items.length,
    };
  }
  if (kind === 'caseList') {
    const definitionKey = targetKey && targetKey !== 'all'
      ? targetKey : undefined;
    const result = await workApi.listCaseInstances(
      identity, 0, 20, undefined, definitionKey);
    const items = result.items;
    return {
      status: 'rows',
      columns: ['Hồ sơ', 'Trạng thái', 'Người tạo'],
      rows: items.map((i) => [
        i.name || i.definitionKey, i.status ?? '', i.startedBy ?? '']),
      total: result.total,
    };
  }
  if (kind === 'taskList') {
    const filter = ['mine', 'open', 'completed', 'unassigned']
      .includes(targetKey) ? targetKey : 'mine';
    const body = await workApi.listTasksFiltered(
      identity, filter, 0, 20);
    const items = Array.isArray(body.items)
      ? body.items as Record<string, unknown>[] : [];
    return {
      status: 'rows',
      columns: ['Việc', 'Trạng thái', 'Người nhận'],
      rows: items.map((i) => [
        String(i.name ?? ''), String(i.state ?? i.status ?? ''),
        String(i.assignee ?? '')]),
      total: typeof body.total === 'number' ? body.total : items.length,
    };
  }
  // action: không tự thực thi khi mở; panel có nút thực thi thật.
  return { status: 'action', message: targetKey };
}

export function PlaceholderPanel(props: {
  identity: Identity;
  locale: Locale;
  destination: ShellDestination;
  onNavigate: (hash: string) => void;
}) {
  const { identity, locale, destination } = props;
  const kind = destination.targetKind ?? '';
  const [state, setState] = useState<PlaceholderState>(
    { status: 'loading' });
  const [usedFallback, setUsedFallback] = useState(false);
  const [actionResult, setActionResult] = useState<string | null>(null);
  const [running, setRunning] = useState(false);
  const text = (vi: string, en: string) => (locale === 'en' ? en : vi);

  useEffect(() => {
    let cancelled = false;
    let objectUrl: string | null = null;
    setState({ status: 'loading' });
    setUsedFallback(false);
    setActionResult(null);
    const primary = destination.targetKey ?? destination.targetId ?? '';
    loadPlaceholder(identity, kind, primary, destination.targetVersion)
      .catch(async (error: unknown) => {
        const fb = destination.fallback;
        const fbKey = fb?.targetKey ?? fb?.targetId;
        if (!fbKey || fbKey === primary) throw error;
        const loaded = await loadPlaceholder(
          identity, fb?.targetKind ?? kind, fbKey,
          fb?.targetVersion);
        if (!cancelled) setUsedFallback(true);
        return loaded;
      })
      .then((loaded) => {
        if (cancelled) return;
        if (loaded.status === 'report') objectUrl = loaded.url;
        setState(loaded);
      })
      .catch((error: unknown) => {
        if (!cancelled) {
          setState({ status: 'error', message: describeError(error) });
        }
      });
    return () => {
      cancelled = true;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity, kind, destination.targetKey, destination.targetId,
    destination.targetVersion]);

  const runAction = async () => {
    const key = destination.targetKey ?? '';
    if (key === 'createCase' || key === 'inbox') {
      props.onNavigate(WORK_HASH);
      return;
    }
    setRunning(true);
    try {
      const result = await modelTypesApi.executeAction(
        identity, key, { variables: {} });
      setActionResult(
        typeof result.message === 'string'
          ? result.message
          : text('Đã thực thi.', 'Executed.'));
    } catch (error) {
      setActionResult(describeError(error));
    } finally {
      setRunning(false);
    }
  };

  return (
    <div data-region="workspace-app.placeholder"
      data-placeholder-kind={kind}>
      {usedFallback && (
        <p className="muted" role="status">
          {text('Đang dùng đích dự phòng.',
            'Showing the fallback target.')}
        </p>
      )}
      {destination.targetVersion != null && (
        <p className="muted" style={{ fontSize: 13 }}>
          {text('Phiên bản ghim', 'Pinned version')}
          {': v'}{destination.targetVersion}
        </p>
      )}
      {state.status === 'loading' && <EditorLoading centered />}
      {state.status === 'error' && (
        <div className="alert error" role="alert">{state.message}</div>
      )}
      {state.status === 'form' && (
        <AntdFormView
          identity={identity} schema={state.schema} locale={locale}
          handlers={{ onApiError: (m) => toastError(m) }}
          pageContext={{
            temp: {},
            currentUser: {
              id: identity.user,
              groups: identity.groups.split(',')
                .map((g) => g.trim()).filter(Boolean),
            },
            route: { appUrl: '', pageUrl: destination.path ?? '' },
          }} />
      )}
      {state.status === 'report' && (
        <iframe title={destination.label} src={state.url}
          style={{
            width: '100%', height: '70vh', border: 0,
            borderRadius: 8,
          }} />
      )}
      {state.status === 'rows' && (
        <>
          <p className="muted" style={{ marginTop: 0 }}>
            {state.total} {text('mục', 'items')}
          </p>
          {state.rows.length ? (
            <table className="wa-placeholder-table"
              style={{ width: '100%', borderCollapse: 'collapse' }}>
              <thead>
                <tr>{state.columns.map((c, i) => (
                  <th key={i} style={{
                    textAlign: 'left', padding: '6px 8px',
                    borderBottom: '1px solid var(--border)',
                  }}>{c}</th>
                ))}</tr>
              </thead>
              <tbody>
                {state.rows.map((row, i) => (
                  <tr key={i}>{row.map((cell, j) => (
                    <td key={j} style={{
                      padding: '6px 8px',
                      borderBottom:
                        '1px solid var(--ds-border-subtle, var(--border))',
                    }}>{cell}</td>
                  ))}</tr>
                ))}
              </tbody>
            </table>
          ) : (
            <p className="muted">{text('Chưa có dữ liệu.', 'No data yet.')}</p>
          )}
        </>
      )}
      {state.status === 'action' && (
        <>
          <Btn variant="primary" type="button" disabled={running}
            onClick={() => void runAction()}>
            {destination.label}
          </Btn>
          {actionResult && (
            <p className="muted" role="status">{actionResult}</p>
          )}
        </>
      )}
    </div>
  );
}

export function WorkspaceAppWork(props: {
  identity: Identity;
  locale: Locale;
  route: WorkspaceAppRef | null;
  onNavigate: (hash: string) => void;
  children: ReactNode;
  /** User thường: Application chiếm toàn UI, tự mở app đầu tiên. */
  fullScreen?: boolean;
}) {
  const { identity, locale, route } = props;
  const [list, setList] = useState<WorkspaceAppList | null>(null);
  const [resolved, setResolved] = useState<ResolvedWorkspacePage | null>(null);
  const [page, setPage] = useState<UnifiedPageSchema | null>(null);
  const [pageError, setPageError] = useState<string | null>(null);
  const [loadingPage, setLoadingPage] = useState(false);
  const [menuQuery, setMenuQuery] = useState('');
  const [collapsed, setCollapsed] = useState<boolean | null>(null);
  const homepageChecked = useRef<string>('');
  const [shellDestination, setShellDestination] = useState<
    (ShellDestination & { sourceKey: string }) | null>(null);
  const [openSubmenus, setOpenSubmenus] = useState<Record<string, boolean>>({});
  const [shellQuery, setShellQuery] = useState('');
  const [selectedTreeKey, setSelectedTreeKey] = useState<string | null>(null);
  const [treeHomeOpen, setTreeHomeOpen] = useState(true);
  const treeInitializedFor = useRef('');
  const shellRouteKey = route ? `${route.appUrl}/${route.pageUrl}` : '';
  const shellPrevRouteKey = useRef(shellRouteKey);
  const shellPrevAppUrl = useRef(route?.appUrl ?? '');
  useEffect(() => {
    if (shellPrevRouteKey.current !== shellRouteKey) {
      shellPrevRouteKey.current = shellRouteKey;
      setShellDestination(null);
    }
    const appUrl = route?.appUrl ?? '';
    if (shellPrevAppUrl.current !== appUrl) {
      shellPrevAppUrl.current = appUrl;
      setOpenSubmenus({});
      setShellQuery('');
      setSelectedTreeKey(null);
      setTreeHomeOpen(true);
      treeInitializedFor.current = '';
    }
  }, [shellRouteKey, route?.appUrl]);

  const reloadList = useCallback(async () => {
    try {
      const loaded = await workspaceAppApi.list(identity);
      setList({ ...loaded, apps: sortApps(loaded.apps) });
      return loaded;
    } catch {
      setList({ apps: [], favorites: [] });
      return null;
    }
  }, [identity]);

  useEffect(() => {
    void reloadList();
  }, [reloadList]);

  // Homepage: only when Work opens without any hash route.
  useEffect(() => {
    const key = `${identity.tenant}/${identity.user}`;
    if (!list || route || window.location.hash || homepageChecked.current === key) {
      return;
    }
    homepageChecked.current = key;
    const target = homepageHash(list);
    if (target) {
      props.onNavigate(target);
      return;
    }
    // User thường không có Studio/Work header: mở thẳng Application
    // đầu tiên được cấp quyền thay vì hộp thư Work.
    if (props.fullScreen) {
      const first = sortApps(list.apps)
        .find((app) => landingPageUrl(app));
      const landing = first ? landingPageUrl(first) : null;
      if (first && landing) {
        props.onNavigate(pageHash(first.urlSegment, landing));
      }
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [list, route, identity.tenant, identity.user]);

  useEffect(() => {
    if (!route) {
      setResolved(null);
      setPage(null);
      setPageError(null);
      return undefined;
    }
    let cancelled = false;
    setLoadingPage(true);
    setPageError(null);
    workspaceAppApi.resolvePage(identity, route.appUrl, route.pageUrl)
      .then((loaded) => {
        if (cancelled) return;
        setResolved(loaded);
        setPage(normalizeUnifiedPageDefinition(loaded.definition, loaded.page.pageKey));
      })
      .catch((error: unknown) => {
        if (cancelled) return;
        setResolved(null);
        setPage(null);
        if (error instanceof FormApiError && error.status === 404) {
          // Mất quyền/gỡ mount giữa phiên: tải lại list theo quyền
          // mới nhất rồi về page hiện đầu tiên của app; không còn
          // page nào thì trạng thái trung tính kèm lối về hộp thư.
          void reloadList().then((loaded) => {
            if (cancelled) return;
            const target = loaded
              ? fallbackPageHash(
                { ...loaded, apps: sortApps(loaded.apps) }, route)
              : null;
            if (target) {
              props.onNavigate(target);
            } else {
              setPageError(tr('workspaceApp.pageNotFound'));
            }
          });
          return;
        }
        setPageError(error instanceof FormApiError && error.status === 403
          ? (tr('workspaceApp.noAccessToThisPage'))
          : describeError(error));
      })
      .finally(() => {
        if (!cancelled) setLoadingPage(false);
      });
    return () => {
      cancelled = true;
    };
  }, [identity, route, locale]);

  const toggleFavorite = async () => {
    if (!route || !resolved) return;
    try {
      await workspaceAppApi.setFavorite(
        identity, route.appUrl, route.pageUrl, !resolved.page.favorite);
      await reloadList();
      setResolved(await workspaceAppApi.resolvePage(identity, route.appUrl, route.pageUrl));
    } catch (error) {
      toastError(describeError(error));
    }
  };

  const toggleHomepage = async () => {
    if (!route || !resolved) return;
    try {
      if (resolved.homepage) {
        await workspaceAppApi.clearHomepage(identity);
      } else {
        await workspaceAppApi.setHomepage(identity, route);
      }
      await reloadList();
      setResolved(await workspaceAppApi.resolvePage(identity, route.appUrl, route.pageUrl));
    } catch (error) {
      toastError(describeError(error));
    }
  };

  const apps = list?.apps ?? [];
  const favorites = list?.favorites ?? [];
  const currentApp = route
    ? apps.find((app) => app.urlSegment === route.appUrl) : undefined;
  const theme = workspaceTheme(resolved?.app.theme ?? currentApp?.theme);
  const layout = normalizeWorkspaceLayout(
    resolved?.app.layout ?? currentApp?.layout);
  const collapseKey = route
    ? `wa-menu-collapsed:${identity.tenant}:${identity.user}:${route.appUrl}`
    : '';
  useEffect(() => {
    if (!route) return;
    const saved = window.localStorage.getItem(collapseKey);
    setCollapsed(saved === null ? layout.defaultCollapsed : saved === '1');
    // Chỉ đọc lại khi đổi app/người dùng; default đổi trong settings áp
    // cho lần mở app kế tiếp nếu người dùng chưa tự thu/mở.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [collapseKey]);
  const isCollapsed = collapsed ?? layout.defaultCollapsed;
  const toggleCollapsed = () => {
    const next = !isCollapsed;
    setCollapsed(next);
    window.localStorage.setItem(collapseKey, next ? '1' : '0');
  };
  const visibleApps = layout.showSearch
    ? filterWorkspaceApps(apps, menuQuery, locale) : apps;
  const visibleFavorites = layout.showSearch && menuQuery.trim()
    ? favorites.filter((favorite) => pageLabel(favorite, locale)
      .toLocaleLowerCase().includes(menuQuery.trim().toLocaleLowerCase()))
    : favorites;
  // ---- Shell kéo-thả: trạng thái đích + submenu + tìm kiếm ----
  const shellText = (vi: string, en: string) => (locale === 'en' ? en : vi);
  const rawLayout = resolved?.app.layout ?? currentApp?.layout;
  const shell = route ? parseWorkspaceShell(rawLayout) : null;
  const hasShell = shell !== null;
  const shellHeaderItems = shell ? visibleShellHeaderItems(shell.header) : [];
  const shellNav = shell ? pruneShellNavigation(shell.navigation) : [];
  const treeButtonsMode = shell?.navigationMode === 'treeButtons';
  const shellPlacement: 'left' | 'top' | 'none' | null = !hasShell
    ? null
    : shellNav.length === 0 ? 'none'
      : treeButtonsMode ? 'left'
        : layout.preset === 'top' ? 'top' : 'left';
  const effectivePreset = hasShell
    ? (shellPlacement === 'top' ? 'top'
      : shellPlacement === 'left' ? 'left' : 'none')
    : layout.preset;
  const shellPages: ShellPageRef[] | undefined =
    resolved?.app.pages ?? currentApp?.pages;
  const filteredShellNav = filterShellNavigation(
    shellNav, shellQuery, locale);
  const shellSearching = shellQuery.trim().length > 0;
  useEffect(() => {
    if (!treeButtonsMode || !route || !currentApp) return;
    const initKey = `${route.appUrl}:treeButtons`;
    if (treeInitializedFor.current === initKey) return;
    treeInitializedFor.current = initKey;
    const landing = landingPageUrl(currentApp);
    // Deep-link thẳng chi tiết thì mở chi tiết; vào landing thì hiện
    // lưới nút chức năng như màn hình chính của ứng dụng mẫu.
    setTreeHomeOpen(!landing || route.pageUrl === landing);
  }, [treeButtonsMode, route, currentApp]);

  const currentTitle = resolved?.app.appName ?? currentApp?.appName;
  const header = layout.header;
  const showAppHeader = route !== null && (hasShell
    ? shellHeaderItems.length > 0 : header.enabled);
  const headerShowsAppName = !hasShell && showAppHeader && header.showAppName;
  const showInbox = layout.navigation.showInbox;
  const showFavorites = layout.navigation.showFavorites
    && visibleFavorites.length > 0;
  const showLeft = route !== null && (hasShell
    ? shellPlacement === 'left'
    : layout.preset === 'left' || layout.preset === 'left-top');
  const showTop = route !== null && (hasShell
    ? shellPlacement === 'top'
    : layout.preset === 'top' || layout.preset === 'left-top');
  const menuSearch = layout.showSearch && (
    <label className="workspace-app-search">
      <SearchOutlined aria-hidden />
      <input type="search" value={menuQuery}
        aria-label={tr('workspaceApp.searchMenu')}
        placeholder={tr('workspaceApp.searchMenu')}
        onChange={(event) => setMenuQuery(event.target.value)} />
    </label>
  );
  const inboxButton = (
    <Btn variant="ghost" type="button" className="workspace-app-item"
      aria-label={tr('workspaceApp.inbox')}
      title={isCollapsed && showLeft && !showTop
        ? tr('workspaceApp.inbox') : undefined}
      onClick={() => props.onNavigate(WORK_HASH)}>
      <InboxOutlined aria-hidden />
      <span className="workspace-app-item-label">
        {tr('workspaceApp.inbox')}
      </span>
    </Btn>
  );
  const pageIcon = (icon: string | undefined, label: string) => (
    icon && APP_ICONS[icon]
      ? <span className="workspace-app-item-icon" aria-hidden>{APP_ICONS[icon]}</span>
      : <span className="workspace-app-item-initial" aria-hidden>
          {label.slice(0, 1)}
        </span>
  );
  const favoriteButtons = visibleFavorites.map((favorite) => {
    return (
      <Btn variant="ghost" key={`${favorite.appUrl}/${favorite.pageUrl}`}
        type="button"
        aria-label={pageLabel(favorite, locale)}
        title={pageLabel(favorite, locale)}
        className="workspace-app-item sub"
        onClick={() => props.onNavigate(
          pageHash(favorite.appUrl ?? '', favorite.pageUrl ?? ''))}>
        {pageIcon(favorite.icon, pageLabel(favorite, locale))}
        <span className="workspace-app-item-label">
          {pageLabel(favorite, locale)}
        </span>
      </Btn>
    );
  });
  const appButtons = (mode: 'all' | 'appsOnly' | 'pagesOnly') =>
    visibleApps.map((app) => {
    if (mode === 'pagesOnly' && route?.appUrl !== app.urlSegment) return null;
    const landing = landingPageUrl(app);
    return (
      <div key={app.urlSegment} className="workspace-app-group-block">
        {mode !== 'pagesOnly' && !(showTop && layout.showTitle && visibleApps.length === 1) && (
          <Btn variant="ghost" type="button"
            className="workspace-app-item app"
            aria-label={app.appName} title={app.appName}
            disabled={!landing}
            onClick={() => landing
              && props.onNavigate(pageHash(app.urlSegment, landing))}>
            {APP_ICONS[app.icon] ?? APP_ICONS.appstore}
            <span className="workspace-app-item-label">{app.appName}</span>
          </Btn>
        )}
        {mode !== 'appsOnly' && groupPages(app.pages, locale).map((group) => (
          <div key={group.group ?? ''} className="workspace-app-menu-group">
            {group.group && !isCollapsed && (
              <div className="workspace-app-group">{group.group}</div>
            )}
            {group.pages.map((mounted) => {
              const active = isSelected(route, app.urlSegment, mounted.urlSegment);
              return (
                <Btn variant="ghost" key={mounted.urlSegment} type="button"
                  aria-current={active ? 'page' : undefined}
                  aria-label={pageLabel(mounted, locale)}
                  title={pageLabel(mounted, locale)}
                  className={`workspace-app-item sub${active ? ' active' : ''}`}
                  onClick={() => props.onNavigate(
                    pageHash(app.urlSegment, mounted.urlSegment))}>
                  {pageIcon(mounted.icon, pageLabel(mounted, locale))}
                  <span className="workspace-app-item-label">
                    {pageLabel(mounted, locale)}
                  </span>
                  {mounted.favorite && (
                    <StarFilled aria-hidden className="workspace-app-star" />
                  )}
                </Btn>
              );
            })}
          </div>
        ))}
      </div>
    );
  });

  const applyShellDestination = (
    destination: ShellDestination, sourceKey: string,
  ) => {
    if ((destination.kind === 'page' || destination.kind === 'inbox')
      && destination.hash) {
      setShellDestination(null);
      props.onNavigate(destination.hash);
      return;
    }
    setShellDestination({ ...destination, sourceKey });
  };

  const handleShellTarget = (
    target: {
      label?: LocalizedText; action?: ShellActionInput; path?: string;
      targetKind?: string; targetKey?: string; targetId?: string;
      targetVersion?: number; binding?: ShellNavNode['binding'];
    },
    sourceKey: string, fallbackLabel: string,
  ) => {
    const actionName = typeof target.action === 'string'
      ? target.action : target.action?.type ?? target.action?.kind ?? '';
    const actionFallback = actionName === 'inbox' ? tr('workspaceApp.inbox')
      : actionName === 'favorites' ? tr('workspaceApp.favorites')
        : actionName === 'createCase'
          ? shellText('Tạo hồ sơ', 'Create case') : fallbackLabel;
    applyShellDestination(resolveShellDestination({
      appUrl: route?.appUrl ?? '',
      label: shellLabel(target.label, locale, actionFallback),
      action: target.action, path: target.path,
      targetKind: target.targetKind, targetKey: target.targetKey,
      targetId: target.targetId, targetVersion: target.targetVersion,
      binding: target.binding,
      pages: shellPages,
    }), sourceKey);
  };

  const shellBadge = (badge: LocalizedText | number | undefined) => {
    const raw = typeof badge === 'string' ? badge : '';
    if (raw === 'myTasks' || raw === 'caseCount') {
      return <span aria-hidden style={{ width: 8, height: 8,
        borderRadius: '50%', background: 'var(--wa-accent)',
        flex: '0 0 auto' }} />;
    }
    const text = shellBadgeText(badge, locale);
    if (!text || text === 'none') return null;
    return (
      <span aria-label={text} style={{
        display: 'inline-flex', alignItems: 'center', justifyContent: 'center',
        minWidth: 18, height: 18, padding: '0 5px', borderRadius: 9,
        background: 'var(--wa-accent)', color: '#fff', fontSize: 11,
        fontWeight: 600, lineHeight: 1, flex: '0 0 auto',
      }}>{text}</span>
    );
  };

  const shellIcon = (icon: string | undefined, label: string) => {
    const node = APP_ICONS[shellIconKey(icon)];
    return node
      ? <span className="workspace-app-item-icon" aria-hidden>{node}</span>
      : (
        <span className="workspace-app-item-initial" aria-hidden
          style={{
            display: 'inline-flex', alignItems: 'center',
            justifyContent: 'center', width: 24, height: 24,
            borderRadius: 6, background: 'var(--wa-active-bg)',
            color: 'var(--wa-accent)', fontWeight: 700, flex: '0 0 auto',
          }}>{label.slice(0, 1) || '•'}</span>
      );
  };

  const toggleShellSubmenu = (nodeKey: string, mode: 'left' | 'top') => {
    setOpenSubmenus((previous) => {
      const nextOpen = !(previous[nodeKey] ?? false);
      // Menu trên: một submenu mở tại một thời điểm (panel dưới topbar).
      if (mode === 'top') return nextOpen ? { [nodeKey]: true } : {};
      return { ...previous, [nodeKey]: nextOpen };
    });
  };

  const renderShellNavNodes = (
    nodes: ShellNavNode[], mode: 'left' | 'top', depth: number,
    pathPrefix: string,
  ): ReactNode => nodes.map((node, index) => {
    const nodeKey = `${pathPrefix}/${index}${node.id ? `:${node.id}` : ''}`;
    if (node.type === 'divider') {
      return mode === 'top' ? (
        <span key={nodeKey} aria-hidden style={{
          alignSelf: 'stretch', width: 1, margin: '4px 4px',
          background: 'var(--border, var(--ds-border-subtle))',
          flex: '0 0 auto',
        }} />
      ) : (
        <div key={nodeKey} aria-hidden style={{
          height: 1, margin: '6px 10px',
          background: 'var(--border, var(--ds-border-subtle))',
        }} />
      );
    }
    const label = shellLabel(node.label, locale,
      node.targetKey ?? shellText('Mục menu', 'Menu item'));
    const hasChildren = Boolean(node.children?.length);
    const containsRoute = route !== null && shellNavNodeContainsRoute(
      node, route.appUrl, route.pageUrl, shellPages);
    const destination = resolveShellDestination({
      appUrl: route?.appUrl ?? '', label, action: node.action,
      path: node.path, targetKind: node.targetKind,
      targetKey: node.targetKey, targetId: node.targetId,
      targetVersion: node.targetVersion, binding: node.binding,
      pages: shellPages,
    });
    const isActive = shellDestination
      ? shellDestination.sourceKey === nodeKey
      : destination.kind === 'page' && route !== null
        && destination.hash === pageHash(route.appUrl, route.pageUrl);

    if (node.type === 'menu' && hasChildren) {
      const children = renderShellNavNodes(
        node.children ?? [], mode, depth + 1, nodeKey);
      return mode === 'top' ? (
        <span key={nodeKey} className="workspace-app-top-group">
          <span className="workspace-app-group">{label}</span>
          {children}
        </span>
      ) : (
        <div key={nodeKey}>
          {!isCollapsed && (treeButtonsMode ? (
            <Btn variant="ghost" type="button"
              aria-current={selectedTreeKey === nodeKey ? 'true' : undefined}
              aria-label={label} title={label}
              className={`workspace-app-item wa-tree-parent${
                selectedTreeKey === nodeKey ? ' active' : ''}`}
              onClick={() => {
                setSelectedTreeKey(nodeKey);
                setShellDestination(null);
                setTreeHomeOpen(true);
              }}>
              {node.icon ? shellIcon(node.icon, label) : null}
              <span className="workspace-app-item-label">{label}</span>
              {shellBadge(node.badge)}
            </Btn>
          ) : (
            <div className="workspace-app-group">
              {node.icon ? shellIcon(node.icon, label) : null}
              <span>{label}</span>
              {shellBadge(node.badge)}
            </div>
          ))}
          {children}
        </div>
      );
    }

    if ((node.type === 'submenu' || node.type === 'item') && hasChildren) {
      const open = shellSearching || (mode === 'top'
        ? Boolean(openSubmenus[nodeKey])
        : (openSubmenus[nodeKey] ?? containsRoute));
      const button = (
        <Btn variant="ghost" type="button"
          aria-expanded={open} aria-label={label} title={label}
          className={`workspace-app-item${depth > 0 ? ' sub' : ''}${
            containsRoute || isActive
            || (treeButtonsMode && selectedTreeKey === nodeKey)
              ? ' active' : ''}`}
          style={mode === 'left' && !isCollapsed && depth > 0
            ? { paddingLeft: 34 + depth * 14 } : undefined}
          onClick={() => {
            if (mode === 'left' && isCollapsed) {
              toggleCollapsed();
              setOpenSubmenus((previous) => ({
                ...previous, [nodeKey]: true,
              }));
              return;
            }
            toggleShellSubmenu(nodeKey, mode);
            if (treeButtonsMode && mode === 'left') {
              setSelectedTreeKey(nodeKey);
              setShellDestination(null);
              setTreeHomeOpen(true);
            }
          }}>
          {shellIcon(node.icon, label)}
          <span className="workspace-app-item-label">{label}</span>
          {!isCollapsed && shellBadge(node.badge)}
          {!(mode === 'left' && isCollapsed) && (
            open
              ? <DownOutlined aria-hidden style={{ marginLeft: 'auto', fontSize: 11 }} />
              : <RightOutlined aria-hidden style={{ marginLeft: 'auto', fontSize: 11 }} />
          )}
        </Btn>
      );
      if (mode === 'top') {
        // Đang tìm kiếm: con hiện inline để thấy mục khớp; bình thường
        // panel con nằm dưới topbar (không bị overflow của topbar cắt).
        return shellSearching ? (
          <span key={nodeKey} className="workspace-app-top-group">
            {button}
            {renderShellNavNodes(node.children ?? [], mode, depth + 1, nodeKey)}
          </span>
        ) : <span key={nodeKey}>{button}</span>;
      }
      return (
        <div key={nodeKey}>
          {button}
          {open && !isCollapsed && renderShellNavNodes(
            node.children ?? [], mode, depth + 1, nodeKey)}
        </div>
      );
    }

    return (
      <Btn variant="ghost" key={nodeKey} type="button"
        aria-current={isActive ? 'page' : undefined}
        aria-label={label} title={label}
        className={`workspace-app-item${depth > 0 ? ' sub' : ''}${
          isActive ? ' active' : ''}`}
        style={mode === 'left' && !isCollapsed && depth > 0
          ? { paddingLeft: 34 + depth * 14 } : undefined}
        onClick={() => {
          if (treeButtonsMode) setTreeHomeOpen(false);
          handleShellTarget(node, nodeKey, label);
        }}>
        {shellIcon(node.icon, label)}
        <span className="workspace-app-item-label">{label}</span>
        {!(mode === 'left' && isCollapsed) && shellBadge(node.badge)}
      </Btn>
    );
  });

  // Panel con của submenu đang mở ở menu trên.
  const openTopSubmenu = (() => {
    if (shellPlacement !== 'top' || shellSearching) return null;
    const walk = (
      nodes: ShellNavNode[], pathPrefix: string,
    ): { node: ShellNavNode; nodeKey: string } | null => {
      for (const [index, node] of nodes.entries()) {
        const nodeKey = `${pathPrefix}/${index}${node.id ? `:${node.id}` : ''}`;
        if (node.type === 'submenu' && node.children?.length
          && openSubmenus[nodeKey]) return { node, nodeKey };
        const found = node.children ? walk(node.children, nodeKey) : null;
        if (found) return found;
      }
      return null;
    };
    return walk(shellNav, 'nav');
  })();

  const shellSearchEnter = () => {
    const target = firstShellNavTarget(filteredShellNav);
    if (!target) return;
    const findKey = (
      nodes: ShellNavNode[], pathPrefix: string,
    ): string => {
      for (const [index, node] of nodes.entries()) {
        const nodeKey = `${pathPrefix}/${index}${node.id ? `:${node.id}` : ''}`;
        if (node === target) return nodeKey;
        const found = node.children ? findKey(node.children, nodeKey) : '';
        if (found) return found;
      }
      return 'nav:search';
    };
    handleShellTarget(target, findKey(filteredShellNav, 'nav'),
      shellLabel(target.label, locale, shellText('Mục menu', 'Menu item')));
  };

  const renderShellHeaderItem = (
    item: ShellItem, itemKey: string,
  ): ReactNode => {
    const label = shellLabel(item.label, locale);
    const hasTarget = Boolean(item.action || item.path
      || item.targetKey || item.targetKind);
    switch (item.type) {
      case 'divider':
        return (
          <span key={itemKey} aria-hidden style={{
            alignSelf: 'stretch', width: 1, margin: '4px 2px',
            background: 'var(--border, var(--ds-border-subtle))',
            flex: '0 0 auto',
          }} />
        );
      case 'spacer':
        return <span key={itemKey} aria-hidden style={{ flex: '1 1 auto' }} />;
      case 'logo': {
        const logoLabel = label || currentTitle
          || shellText('Ứng dụng', 'Application');
        return (
          <Btn variant="ghost" key={itemKey} type="button"
            className="workspace-app-header-app"
            aria-label={logoLabel} title={logoLabel}
            onClick={() => {
              if (hasTarget) {
                handleShellTarget(item, itemKey, logoLabel);
                return;
              }
              const target = currentApp && landingPageUrl(currentApp);
              if (currentApp && target) {
                setShellDestination(null);
                props.onNavigate(pageHash(currentApp.urlSegment, target));
              }
            }}>
            {shellIcon(item.icon
              ?? resolved?.app.icon ?? currentApp?.icon, logoLabel)}
            {label && (
              <strong className="workspace-app-title">{label}</strong>
            )}
            {shellBadge(item.badge)}
          </Btn>
        );
      }
      case 'title': {
        const title = label || currentTitle || '';
        const content = (
          <>
            {item.icon ? shellIcon(item.icon, title) : null}
            <strong className="workspace-app-title">{title}</strong>
            {shellBadge(item.badge)}
          </>
        );
        return hasTarget ? (
          <Btn variant="ghost" key={itemKey} type="button"
            className="workspace-app-header-app"
            aria-label={title} title={title}
            onClick={() => handleShellTarget(item, itemKey, title)}>
            {content}
          </Btn>
        ) : (
          <span key={itemKey} className="row" style={{ gap: 8, minWidth: 0 }}>
            {content}
          </span>
        );
      }
      case 'pageTitle': {
        const title = label || (resolved
          ? pageLabel(resolved.page, locale) : route?.pageUrl ?? '');
        return (
          <span key={itemKey} className="row" style={{ gap: 8, minWidth: 0 }}>
            {item.icon ? shellIcon(item.icon, title) : null}
            <span className="workspace-app-header-page">{title}</span>
            {shellBadge(item.badge)}
          </span>
        );
      }
      case 'search':
        return (
          <label key={itemKey} className="workspace-app-search">
            <SearchOutlined aria-hidden />
            <input type="search" value={shellQuery}
              aria-label={label || tr('workspaceApp.searchMenu')}
              placeholder={label || tr('workspaceApp.searchMenu')}
              onChange={(event) => setShellQuery(event.target.value)}
              onKeyDown={(event) => {
                if (event.key === 'Enter') shellSearchEnter();
                if (event.key === 'Escape') setShellQuery('');
              }} />
          </label>
        );
      case 'user': {
        const userLabel = label || identity.user;
        const content = (
          <>
            {shellIcon(item.icon ?? 'user', userLabel)}
            <span className="workspace-app-header-user"
              style={{ marginLeft: 0 }}>{userLabel}</span>
            {shellBadge(item.badge)}
          </>
        );
        return hasTarget ? (
          <Btn variant="ghost" key={itemKey} type="button"
            className="workspace-app-header-app"
            aria-label={userLabel} title={userLabel}
            onClick={() => handleShellTarget(item, itemKey, userLabel)}>
            {content}
          </Btn>
        ) : (
          <span key={itemKey} className="row" style={{ gap: 8, minWidth: 0 }}>
            {content}
          </span>
        );
      }
      case 'iconButton': {
        const buttonLabel = label
          || shellText('Hành động', 'Action');
        return (
          <span key={itemKey} className="row" style={{ gap: 4 }}>
            <IconBtn label={buttonLabel}
              active={shellDestination?.sourceKey === itemKey}
              onClick={() => handleShellTarget(item, itemKey, buttonLabel)}>
              {APP_ICONS[shellIconKey(item.icon)]
                ?? <PlusOutlined aria-hidden />}
            </IconBtn>
            {shellBadge(item.badge)}
          </span>
        );
      }
      case 'toolbar': {
        if (item.children?.length) {
          return (
            <span key={itemKey} role="group"
              aria-label={label || shellText('Thanh công cụ', 'Toolbar')}
              className="row" style={{ gap: 6, flexWrap: 'wrap' }}>
              {item.children.map((child, index) => renderShellHeaderItem(
                child, `${itemKey}/${index}${child.id ? `:${child.id}` : ''}`))}
            </span>
          );
        }
        if (hasTarget) {
          const toolbarLabel = label || shellText('Hành động', 'Action');
          return (
            <Btn variant="ghost" key={itemKey} type="button"
              aria-label={toolbarLabel} title={toolbarLabel}
              className="workspace-app-item"
              style={{ width: 'auto', flex: '0 0 auto' }}
              onClick={() => handleShellTarget(item, itemKey, toolbarLabel)}>
              {item.icon ? shellIcon(item.icon, toolbarLabel) : null}
              <span className="workspace-app-item-label">{toolbarLabel}</span>
              {shellBadge(item.badge)}
            </Btn>
          );
        }
        // Toolbar trống: nút yêu thích/trang chủ thật của trang hiện tại.
        if (!resolved) return null;
        return (
          <span key={itemKey} role="group"
            aria-label={label || shellText('Thanh công cụ', 'Toolbar')}
            className="row" style={{ gap: 4 }}>
            <IconBtn
              label={resolved.page.favorite
                ? tr('workspaceApp.removeFavorite') : tr('common.favorite')}
              active={Boolean(resolved.page.favorite)}
              onClick={() => void toggleFavorite()}>
              {resolved.page.favorite ? <StarFilled /> : <StarOutlined />}
            </IconBtn>
            <IconBtn
              label={resolved.homepage
                ? tr('workspaceApp.clearHomepage')
                : tr('workspaceApp.setHomepage')}
              active={resolved.homepage}
              onClick={() => void toggleHomepage()}>
              {resolved.homepage ? <PushpinFilled /> : <PushpinOutlined />}
            </IconBtn>
          </span>
        );
      }
      case 'button':
      default: {
        const buttonLabel = label
          || shellText('Hành động', 'Action');
        return (
          <Btn variant="ghost" key={itemKey} type="button"
            aria-label={buttonLabel} title={buttonLabel}
            className={`workspace-app-item${
              shellDestination?.sourceKey === itemKey ? ' active' : ''}`}
            style={{ width: 'auto', flex: '0 0 auto' }}
            onClick={() => handleShellTarget(item, itemKey, buttonLabel)}>
            {item.icon ? shellIcon(item.icon, buttonLabel) : null}
            <span className="workspace-app-item-label">{buttonLabel}</span>
            {shellBadge(item.badge)}
          </Btn>
        );
      }
    }
  };

  const shellDestinationKindLabel = (destination: ShellDestination) => {
    switch (destination.targetKind || destination.kind) {
      case 'report': return shellText('Báo cáo', 'Report');
      case 'dashboard': return shellText('Tổng quan', 'Dashboard');
      case 'caseList': return shellText('Danh sách hồ sơ', 'Case list');
      case 'taskList': return shellText('Danh sách việc', 'Task list');
      case 'form': return shellText('Biểu mẫu', 'Form');
      case 'action': return shellText('Hành động', 'Action');
      case 'favorites': return tr('workspaceApp.favorites');
      case 'createCase': return shellText('Tạo hồ sơ', 'Create case');
      default: return shellText('Đích điều hướng', 'Navigation target');
    }
  };

  const shellPartialMessage = (destination: ShellDestination) => {
    switch (destination.reason) {
      case 'target-not-found':
        return shellText(
          'Đích này không còn trong ứng dụng hoặc chưa được cấp quyền. '
          + 'Kiểm tra lại cấu hình menu trong Design.',
          'This target is no longer in the application or is not '
          + 'permitted. Check the menu configuration in Design.');
      case 'unsafe-path':
        return shellText(
          'Đường dẫn đích không hợp lệ nên không được mở. '
          + 'Kiểm tra lại cấu hình menu trong Design.',
          'The target path is not valid and was not opened. '
          + 'Check the menu configuration in Design.');
      case 'unknown-action':
        return shellText(
          'Hành động này chưa được hỗ trợ ở runtime shell.',
          'This action is not supported by the shell runtime yet.');
      case 'missing-target':
        return shellText(
          'Mục này chưa gắn đích điều hướng.',
          'This item has no navigation target yet.');
      default:
        return shellText(
          'Đích này chưa được nối vào runtime shell (partial) nên chưa '
          + 'hiển thị dữ liệu. Các trang mẫu trong menu vẫn mở bình thường.',
          'This target is not connected to the shell runtime yet '
          + '(partial), so no data is shown. Pages in the menu still '
          + 'open normally.');
    }
  };

  const shellDestinationPanel = shellDestination && (
    <section className="card workspace-app-page-card"
      aria-label={shellDestination.label}>
      <div className="row workspace-app-page-head"
        style={{ justifyContent: 'space-between', gap: 12 }}>
        <h2 style={{ margin: 0 }}>{shellDestination.label}</h2>
        <span style={{
          padding: '2px 10px', borderRadius: 999, fontSize: 12,
          fontWeight: 600, background: 'var(--wa-active-bg)',
          color: 'var(--wa-accent)', whiteSpace: 'nowrap',
        }}>
          {shellDestinationKindLabel(shellDestination)}
          {shellDestination.kind === 'partial'
            || shellDestination.kind === 'createCase'
            ? ' · partial' : ''}
        </span>
      </div>
      <div style={{ marginTop: 12 }}>
        {shellDestination.kind === 'placeholder' && (
          <PlaceholderPanel
            identity={identity} locale={locale}
            destination={shellDestination}
            onNavigate={(hash) => {
              setShellDestination(null);
              props.onNavigate(hash);
            }} />
        )}
        {shellDestination.kind === 'favorites' && (
          favorites.length ? (
            <div style={{
              display: 'flex', flexDirection: 'column', gap: 2,
              maxWidth: 480,
            }}>
              {favorites.map((favorite) => (
                <Btn variant="ghost" type="button"
                  key={`${favorite.appUrl}/${favorite.pageUrl}`}
                  aria-label={pageLabel(favorite, locale)}
                  title={pageLabel(favorite, locale)}
                  className="workspace-app-item"
                  onClick={() => {
                    setShellDestination(null);
                    props.onNavigate(pageHash(
                      favorite.appUrl ?? '', favorite.pageUrl ?? ''));
                  }}>
                  {pageIcon(favorite.icon, pageLabel(favorite, locale))}
                  <span className="workspace-app-item-label">
                    {pageLabel(favorite, locale)}
                  </span>
                  <StarFilled aria-hidden className="workspace-app-star" />
                </Btn>
              ))}
            </div>
          ) : (
            <p className="muted" style={{ margin: 0 }}>
              {shellText(
                'Chưa có trang yêu thích nào.',
                'No favorite pages yet.')}
            </p>
          )
        )}
        {shellDestination.kind === 'createCase' && (
          <>
            <p className="muted" style={{ marginTop: 0 }}>
              {shellText(
                'Tạo hồ sơ chưa mở trực tiếp từ shell (partial). '
                + 'Mở Hộp thư rồi dùng nút Tạo mới ở đó.',
                'Creating a case does not open directly from the shell '
                + 'yet (partial). Open the Inbox and use its Create '
                + 'button there.')}
            </p>
            <Btn variant="primary" type="button"
              onClick={() => {
                setShellDestination(null);
                props.onNavigate(WORK_HASH);
              }}>
              {tr('workspaceApp.inbox')}
            </Btn>
          </>
        )}
        {shellDestination.kind === 'partial' && (
          <>
            <p className="muted" style={{ marginTop: 0 }}>
              {shellPartialMessage(shellDestination)}
            </p>
            {(shellDestination.targetKey || shellDestination.path)
              && !/^[0-9a-f]{8}-[0-9a-f-]{27,}$/i.test(
                shellDestination.targetKey ?? shellDestination.path ?? '')
              && (
              <p className="muted" style={{ marginTop: 0, fontSize: 13 }}>
                {shellText('Đích đã cấu hình', 'Configured target')}
                {': '}
                {shellDestination.targetKey ?? shellDestination.path}
              </p>
            )}
            <span className="row" style={{ gap: 8 }}>
              <Btn variant="primary" type="button"
                onClick={() => setShellDestination(null)}>
                {shellText('Quay lại trang', 'Back to page')}
              </Btn>
              <Btn variant="ghost" type="button"
                onClick={() => {
                  setShellDestination(null);
                  props.onNavigate(WORK_HASH);
                }}>
                {tr('workspaceApp.inbox')}
              </Btn>
            </span>
          </>
        )}
      </div>
    </section>
  );


  const selectedTreeNode = treeButtonsMode && selectedTreeKey
    ? findShellNavNodeByKey(filteredShellNav, selectedTreeKey) : null;
  const allShellButtons = treeButtonsMode
    ? collectShellButtonItems(filteredShellNav) : [];
  const shellButtons = selectedTreeKey && selectedTreeNode
    ? allShellButtons.filter((item) => item.nodeKey === selectedTreeKey
      || item.nodeKey.startsWith(`${selectedTreeKey}/`))
    : allShellButtons;
  const shellButtonGroups = shellButtons.reduce<
    { key: string; label: string; items: ShellButtonItem[] }[]
  >((groups, item) => {
    const groupLabels = item.groupPath.map((node) => shellLabel(
      node.label, locale, shellText('Chức năng', 'Functions')));
    const key = groupLabels.join(' / ') || '__root';
    const label = groupLabels.join(' / ')
      || shellText('Chức năng', 'Functions');
    const existing = groups.find((group) => group.key === key);
    if (existing) existing.items.push(item);
    else groups.push({ key, label, items: [item] });
    return groups;
  }, []);
  const treeButtonGrid = treeButtonsMode && route !== null
    && treeHomeOpen && !shellDestination && (
    <section className="card workspace-app-page-card wa-tree-buttons"
      data-region="workspace-app.tree-buttons"
      aria-label={shellText('Chức năng', 'Functions')}>
      <div className="wa-tree-buttons-head">
        <div>
          <h2>{selectedTreeNode
            ? shellLabel(selectedTreeNode.label, locale,
              shellText('Chức năng', 'Functions'))
            : currentTitle || shellText('Chức năng', 'Functions')}</h2>
          <p>{shellButtons.length}{' '}
            {shellText('chức năng', 'functions')}</p>
        </div>
        {selectedTreeKey && (
          <Btn variant="ghost" type="button"
            onClick={() => setSelectedTreeKey(null)}>
            {shellText('Tất cả', 'All')}
          </Btn>
        )}
      </div>
      {shellButtonGroups.length === 0 ? (
        <p className="muted wa-tree-buttons-empty">
          {shellText('Chưa có chức năng nào được cấp quyền.',
            'No functions are available for your access.')}
        </p>
      ) : shellButtonGroups.map((group) => (
        <div key={group.key} className="wa-tree-button-group">
          <h3>{group.label}</h3>
          <div className="wa-tree-button-grid">
            {group.items.map((item) => {
              const label = shellLabel(item.node.label, locale,
                item.node.targetKey
                || shellText('Chức năng', 'Function'));
              const kind = item.node.targetKind || 'page';
              const kindLabel = kind === 'report'
                ? shellText('Báo cáo', 'Report')
                : kind === 'form' ? shellText('Biểu mẫu', 'Form')
                  : kind === 'dashboard'
                    ? shellText('Tổng quan', 'Dashboard')
                    : kind === 'caseList'
                      ? shellText('Hồ sơ', 'Cases')
                      : kind === 'taskList'
                        ? shellText('Việc', 'Tasks')
                        : kind === 'action'
                          ? shellText('Hành động', 'Action')
                          : shellText('Trang', 'Page');
              return (
                <button key={item.nodeKey} type="button"
                  className="wa-tree-button"
                  aria-label={`${label} (${kindLabel})`}
                  title={label}
                  onClick={() => {
                    setTreeHomeOpen(false);
                    handleShellTarget(item.node, item.nodeKey, label);
                  }}>
                  <span className="wa-tree-button-icon">
                    {shellIcon(item.node.icon, label)}
                  </span>
                  <span className="wa-tree-button-label">{label}</span>
                  <span className="wa-tree-button-kind">{kindLabel}</span>
                  {shellBadge(item.node.badge)}
                </button>
              );
            })}
          </div>
        </div>
      ))}
    </section>
  );

  return (
    <div data-region="workspace-app.work"
      className={`workspace-app-layout${
        props.fullScreen && route ? ' wa-fullscreen' : ''
      } preset-${effectivePreset}${
        route === null || effectivePreset === 'none' ? ' no-menu' : ''}${
        isCollapsed && showLeft ? ' collapsed' : ''}${
        showAppHeader ? ' has-app-header' : ''}${
        hasShell ? ' has-shell' : ''}`}
      data-wa-theme={theme.name}
      data-wa-fullscreen={props.fullScreen && route ? '1' : undefined}
      data-wa-layout={effectivePreset}
      data-wa-shell={hasShell ? '1' : undefined}
      data-wa-navigation-mode={shell?.navigationMode}
      style={{
        '--wa-accent': theme.accent,
        '--wa-menu-bg': theme.menuBg,
        '--wa-header-bg': theme.headerBg,
        '--wa-active-bg': theme.activeBg,
        '--wa-text': theme.text,
        '--wa-muted': theme.muted,
        '--wa-sidebar-width': `${layout.sidebarWidth}px`,
        ...(hasShell ? {
          gridTemplateRows: [
            showAppHeader ? 'auto' : null,
            showTop ? 'auto' : null,
            openTopSubmenu ? 'auto' : null,
            'minmax(0, 1fr)',
          ].filter(Boolean).join(' '),
        } : {}),
      } as React.CSSProperties}>
      {showAppHeader && (
        <header className="card workspace-app-header"
          style={hasShell ? { flexWrap: 'wrap', rowGap: 6 } : undefined}>
          {hasShell && shellHeaderItems.map((item, index) =>
            renderShellHeaderItem(
              item, `header/${index}${item.id ? `:${item.id}` : ''}`))}
          {!hasShell && header.showAppName && currentTitle && (
            <Btn variant="ghost" type="button"
              className="workspace-app-header-app"
              aria-label={currentTitle} title={currentTitle}
              disabled={!currentApp || !landingPageUrl(currentApp)}
              onClick={() => {
                const target = currentApp && landingPageUrl(currentApp);
                if (currentApp && target) {
                  props.onNavigate(pageHash(currentApp.urlSegment, target));
                }
              }}>
              {APP_ICONS[resolved?.app.icon ?? currentApp?.icon ?? '']
                ?? APP_ICONS.appstore}
              <strong className="workspace-app-title">{currentTitle}</strong>
            </Btn>
          )}
          {!hasShell && header.showPageTitle && (
            <span className="workspace-app-header-page">
              {resolved ? pageLabel(resolved.page, locale) : route?.pageUrl}
            </span>
          )}
          {!hasShell && header.showUser && (
            <span className="workspace-app-header-user">{identity.user}</span>
          )}
        </header>
      )}
      {showTop && (
        <nav className="card workspace-app-topbar"
          aria-label={tr('common.workspaceApp')}>
          {hasShell && renderShellNavNodes(filteredShellNav, 'top', 0, 'nav')}
          {hasShell && shellSearching && filteredShellNav.length === 0 && (
            <span className="muted">
              {shellText('Không có mục khớp tìm kiếm.',
                'No menu items match the search.')}
            </span>
          )}
          {!hasShell && layout.showTitle && !headerShowsAppName && currentTitle && (
            <strong className="workspace-app-title">{currentTitle}</strong>
          )}
          {!hasShell && menuSearch}
          {!hasShell && showInbox && inboxButton}
          {!hasShell && showFavorites && (
            <span className="workspace-app-top-group">
              <span className="workspace-app-group">
                <StarFilled aria-hidden /> {tr('workspaceApp.favorites')}
              </span>
              {favoriteButtons}
            </span>
          )}
          {!hasShell && appButtons(
            layout.preset === 'left-top' ? 'appsOnly' : 'all')}
        </nav>
      )}
      {openTopSubmenu && (
        <nav className="card"
          aria-label={shellLabel(openTopSubmenu.node.label, locale)}
          style={{
            gridColumn: '1 / -1', padding: 10, display: 'flex',
            flexDirection: 'column', gap: 2,
          }}>
          <div className="workspace-app-group">
            {shellLabel(openTopSubmenu.node.label, locale)}
          </div>
          {renderShellNavNodes(
            openTopSubmenu.node.children ?? [], 'left', 1,
            openTopSubmenu.nodeKey)}
        </nav>
      )}
      {showLeft && (
        <nav className="card workspace-app-menu"
          aria-label={tr('common.workspaceApp')}>
          <div className="workspace-app-menu-head"
            style={hasShell && !isCollapsed
              ? { justifyContent: 'flex-end' } : undefined}>
            {!hasShell && layout.preset === 'left' && layout.showTitle && !headerShowsAppName && currentTitle && !isCollapsed && (
              <strong className="workspace-app-title">{currentTitle}</strong>
            )}
            <IconBtn
              label={isCollapsed
                ? tr('workspaceApp.expandMenu')
                : tr('workspaceApp.collapseMenu')}
              aria-expanded={!isCollapsed}
              onClick={toggleCollapsed}>
              {isCollapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
            </IconBtn>
          </div>
          {!hasShell && !isCollapsed && layout.preset === 'left' && menuSearch}
          {!hasShell && layout.preset === 'left' && showInbox && inboxButton}
          {!hasShell && layout.preset === 'left' && showFavorites && (
            <>
              {!isCollapsed && (
                <div className="workspace-app-group">
                  <StarFilled aria-hidden /> {tr('workspaceApp.favorites')}
                </div>
              )}
              {favoriteButtons}
            </>
          )}
          {hasShell && renderShellNavNodes(filteredShellNav, 'left', 0, 'nav')}
          {hasShell && shellSearching && !isCollapsed
            && filteredShellNav.length === 0 && (
              <div className="muted" style={{ padding: '6px 10px' }}>
                {shellText('Không có mục khớp tìm kiếm.',
                  'No menu items match the search.')}
              </div>
            )}
          {!hasShell && appButtons(
            layout.preset === 'left-top' ? 'pagesOnly' : 'all')}
        </nav>
      )}
      <div className="workspace-app-main">
        {route === null && props.children}
        {route !== null && shellDestinationPanel}
        {treeButtonGrid}
        {route !== null && !shellDestination && !treeButtonGrid && (
          <section className="card workspace-app-page-card">
            <div className="row workspace-app-page-head"
              style={{ justifyContent: 'space-between' }}>
              {showAppHeader && header.showPageTitle
                ? <span aria-hidden />
                : (
                  <h2 style={{ margin: 0 }}>
                    {resolved
                      ? pageLabel(resolved.page, locale) : route.pageUrl}
                  </h2>
                )}
              <span className="row">
                {treeButtonsMode && (
                  <Btn variant="ghost" size="sm" type="button"
                    onClick={() => {
                      setShellDestination(null);
                      setTreeHomeOpen(true);
                    }}>
                    {shellText('Chức năng', 'Functions')}
                  </Btn>
                )}
                {resolved && (
                  <>
                    <IconBtn
                      label={resolved.page.favorite
                        ? (tr('workspaceApp.removeFavorite'))
                        : (tr('common.favorite'))}
                      active={Boolean(resolved.page.favorite)}
                      onClick={() => void toggleFavorite()}>
                      {resolved.page.favorite ? <StarFilled /> : <StarOutlined />}
                    </IconBtn>
                    <IconBtn
                      label={resolved.homepage
                        ? (tr('workspaceApp.clearHomepage'))
                        : (tr('workspaceApp.setHomepage'))}
                      active={resolved.homepage}
                      onClick={() => void toggleHomepage()}>
                      {resolved.homepage ? <PushpinFilled /> : <PushpinOutlined />}
                    </IconBtn>
                  </>
                )}
              </span>
            </div>
            {loadingPage && <EditorLoading centered />}
            {pageError && (
              <div className="alert error" style={{ marginTop: 12 }}>
                {pageError}{' '}
                <Btn variant="primary" type="button"
                  onClick={() => props.onNavigate(WORK_HASH)}>
                  {tr('workspaceApp.inbox')}
                </Btn>
              </div>
            )}
            {page && !pageError && (
              // P0-6: đang tải trang mới thì trang cũ không bấm được
              // (fieldset disabled + aria-busy), tránh nộp nhầm dữ
              // liệu của trang trước dưới route mới.
              <fieldset disabled={loadingPage} aria-busy={loadingPage}
                style={{
                  marginTop: 12, border: 0, padding: 0, minWidth: 0,
                }}>
                <AntdFormView
                  key={`${route.appUrl}/${route.pageUrl}/${locale}/`
                    + `${identity.tenant}/${identity.user}/${identity.groups}`}
                  identity={identity}
                  schema={page}
                  locale={locale}
                  handlers={{ onApiError: (message) => toastError(message) }}
                  pageContext={{
                    temp: {},
                    currentUser: {
                      id: identity.user,
                      groups: identity.groups.split(',')
                        .map((g) => g.trim()).filter(Boolean),
                    },
                    route: { appUrl: route.appUrl, pageUrl: route.pageUrl },
                  }}
                />
              </fieldset>
            )}
          </section>
        )}
      </div>
    </div>
  );
}
