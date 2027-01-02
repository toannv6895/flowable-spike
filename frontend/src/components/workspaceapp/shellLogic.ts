import { LocalizedText } from '../../formspike/schema';
import {
  NavNode, NavTargetKind, PlaceholderBinding, PlaceholderTargetRef,
  ShellAction, ShellItem, ShellItemType,
  ShellAppearance, ShellLayout, ShellNavigationMode, TargetModelOption,
  WorkspaceAppKind, WorkspaceAppLayout,
  WorkspaceAppPageMount,
} from './api';
import {
  normalizePageMount, normalizeWorkspaceLayout, slugify, sortPages,
  WORKSPACE_APP_ICONS,
} from './logic';

// Logic thuần của Application designer kéo-thả (không DOM, có test):
// synthesize shell từ pages/layout cũ, projection shell -> pages[] cho
// dual-write, move/nest/indent/outdent/duplicate và validate phía client.
// Contract: layout.shell{version:1,header:ShellItem[],navigation:NavNode[],
// navigationMode?:menu|treeButtons}
// depth navigation <= 3 (menu cấp 1, submenu trong menu, item/divider lá).

export const SHELL_VERSION = 1 as const;
export const MAX_NAV_DEPTH = 3;
export const MAX_HEADER_ITEMS = 12;
export const SINGLETON_HEADER_TYPES: ShellItemType[] = [
  'logo', 'title', 'pageTitle', 'search', 'user',
];

let idCounter = 0;
export function newShellId(prefix: 'hdr' | 'nav'): string {
  idCounter += 1;
  const rand = Math.random().toString(36).slice(2, 8);
  return `${prefix}-${rand}${idCounter.toString(36)}`;
}

function label(vi: string, en?: string): LocalizedText {
  return { vi, en: en ?? vi };
}

export function labelOf(
  value: LocalizedText | string | null | undefined,
  locale: 'vi' | 'en',
): string {
  if (!value) return '';
  if (typeof value === 'string') return value;
  return value[locale]?.trim() || value.vi?.trim() || value.en?.trim() || '';
}

function normLabel(value: unknown): { vi: string; en: string } {
  if (typeof value === 'string') return { vi: value, en: value };
  const obj = (value ?? {}) as { vi?: unknown; en?: unknown };
  const vi = typeof obj.vi === 'string' ? obj.vi : '';
  const en = typeof obj.en === 'string' ? obj.en : '';
  return { vi: vi || en, en: en || vi };
}

export const DEFAULT_SHELL_APPEARANCE: ShellAppearance = {
  appbarSticky: true, accentColor: null, sidebarCollapsible: true,
  sidebarShowIcons: true, sidebarShowBadges: true, sidebarGrouped: true,
};
const ACCENT_RE = /^#[0-9a-fA-F]{6}$/;
export function normalizeShellAppearance(
  raw: unknown,
): ShellAppearance {
  const o = (raw && typeof raw === 'object' ? raw : {}) as
    Record<string, unknown>;
  const d = DEFAULT_SHELL_APPEARANCE;
  return {
    appbarSticky: typeof o.appbarSticky === 'boolean'
      ? o.appbarSticky : d.appbarSticky,
    accentColor: typeof o.accentColor === 'string'
      && ACCENT_RE.test(o.accentColor)
      ? o.accentColor.toLowerCase() : null,
    sidebarCollapsible: typeof o.sidebarCollapsible === 'boolean'
      ? o.sidebarCollapsible : d.sidebarCollapsible,
    sidebarShowIcons: typeof o.sidebarShowIcons === 'boolean'
      ? o.sidebarShowIcons : d.sidebarShowIcons,
    sidebarShowBadges: typeof o.sidebarShowBadges === 'boolean'
      ? o.sidebarShowBadges : d.sidebarShowBadges,
    sidebarGrouped: typeof o.sidebarGrouped === 'boolean'
      ? o.sidebarGrouped : d.sidebarGrouped,
  };
}
export function appearanceOf(shell: ShellLayout): ShellAppearance {
  return normalizeShellAppearance(shell.appearance);
}
export function withAppearance(
  shell: ShellLayout, patch: Partial<ShellAppearance>,
): ShellLayout {
  return { ...shell, appearance: normalizeShellAppearance(
    { ...appearanceOf(shell), ...patch }) };
}
/** Bật/tắt mục appbar singleton (logo/title/search/user) hoặc chuông
 * thông báo (iconButton icon=bell, action inbox). Bật thì chèn đúng
 * vị trí quy ước: logo/title đầu, search/bell/user cuối. */
export function toggleAppbarItem(
  shell: ShellLayout,
  kind: 'logo' | 'title' | 'search' | 'user' | 'notification',
  on: boolean, appName = '',
): ShellLayout {
  const isBell = (i: ShellItem) => i.type === 'iconButton'
    && i.icon === 'bell';
  const has = kind === 'notification'
    ? shell.header.some(isBell)
    : shell.header.some((i) => i.type === kind);
  if (on === has) return shell;
  if (!on) {
    return { ...shell, header: shell.header.filter((i) => (
      kind === 'notification' ? !isBell(i) : i.type !== kind)) };
  }
  const item: ShellItem = kind === 'notification'
    ? { ...createShellItem('iconButton'),
        label: label('Thông báo', 'Notifications'), icon: 'bell',
        badge: 'myTasks',
        action: { kind: 'inbox', path: null, targetKey: null } }
    : createShellItem(kind);
  if ((kind === 'logo' || kind === 'title') && appName) {
    item.label = label(appName, appName);
  }
  const header = [...shell.header];
  if (kind === 'logo') header.unshift(item);
  else if (kind === 'title') {
    header.splice(header[0]?.type === 'logo' ? 1 : 0, 0, item);
  } else if (kind === 'user') header.push(item);
  else {
    const userAt = header.findIndex((i) => i.type === 'user');
    header.splice(userAt < 0 ? header.length : userAt, 0, item);
  }
  return { ...shell, header: header.slice(0, MAX_HEADER_ITEMS) };
}
export function hasAppbarItem(
  shell: ShellLayout,
  kind: 'logo' | 'title' | 'search' | 'user' | 'notification',
): boolean {
  return kind === 'notification'
    ? shell.header.some((i) => i.type === 'iconButton' && i.icon === 'bell')
    : shell.header.some((i) => i.type === kind);
}

function normStrings(value: unknown): string[] {
  if (!Array.isArray(value)) return [];
  return [...new Set(value.filter(
    (v): v is string => typeof v === 'string' && v.trim().length > 0,
  ).map((v) => v.trim()))];
}

function normAction(value: unknown): ShellAction | null {
  if (!value || typeof value !== 'object') return null;
  const obj = value as Record<string, unknown>;
  const kinds = ['navigate', 'createCase', 'inbox', 'favorites', 'customEvent'];
  if (typeof obj.kind !== 'string' || !kinds.includes(obj.kind)) return null;
  return {
    kind: obj.kind as ShellAction['kind'],
    path: typeof obj.path === 'string' && obj.path ? obj.path : null,
    targetKey: typeof obj.targetKey === 'string' && obj.targetKey
      ? obj.targetKey : null,
  };
}

const HEADER_TYPES: ShellItemType[] = [
  'logo', 'title', 'pageTitle', 'search', 'user', 'button', 'iconButton',
  'toolbar', 'divider', 'spacer',
];
const NAV_TYPES: NavNode['type'][] = ['menu', 'submenu', 'item', 'divider'];
const TARGET_KINDS: NavTargetKind[] = [
  'page', 'form', 'report', 'dashboard', 'caseList', 'taskList', 'action',
];

function normVersion(value: unknown): number | null {
  return typeof value === 'number' && Number.isInteger(value)
    && value >= 1 ? value : null;
}

function normTargetRef(
  obj: Record<string, unknown>,
): PlaceholderTargetRef {
  return {
    targetKind: typeof obj.targetKind === 'string'
      && TARGET_KINDS.includes(obj.targetKind as NavTargetKind)
      ? obj.targetKind as NavTargetKind : null,
    targetId: typeof obj.targetId === 'string' && obj.targetId
      ? obj.targetId : null,
    targetKey: typeof obj.targetKey === 'string' && obj.targetKey
      ? obj.targetKey : null,
    targetVersion: normVersion(obj.targetVersion),
  };
}

function normBinding(value: unknown): PlaceholderBinding | null {
  if (!value || typeof value !== 'object') return null;
  const obj = value as Record<string, unknown>;
  const mode = obj.mode === 'dynamic' ? 'dynamic' : 'static';
  const rules = Array.isArray(obj.rules)
    ? obj.rules.flatMap((raw) => {
      if (!raw || typeof raw !== 'object') return [];
      const rule = raw as Record<string, unknown>;
      const subjectType = rule.subjectType;
      if (subjectType !== 'user' && subjectType !== 'group'
        && subjectType !== 'role') return [];
      if (typeof rule.subjectId !== 'string' || !rule.subjectId) {
        return [];
      }
      return [{
        subjectType: subjectType as 'user' | 'group' | 'role',
        subjectId: rule.subjectId,
        ...normTargetRef(rule),
      }];
    }) : [];
  const fallback = obj.fallback && typeof obj.fallback === 'object'
    ? normTargetRef(obj.fallback as Record<string, unknown>) : null;
  return { mode, rules, fallback };
}

function normHeaderItem(raw: unknown): ShellItem | null {
  if (!raw || typeof raw !== 'object') return null;
  const obj = raw as Record<string, unknown>;
  if (typeof obj.type !== 'string'
    || !HEADER_TYPES.includes(obj.type as ShellItemType)) return null;
  return {
    id: typeof obj.id === 'string' && obj.id ? obj.id : newShellId('hdr'),
    type: obj.type as ShellItemType,
    label: normLabel(obj.label),
    icon: typeof obj.icon === 'string' && obj.icon ? obj.icon : null,
    action: normAction(obj.action),
    badge: obj.badge === 'myTasks' || obj.badge === 'caseCount'
      ? obj.badge : null,
    accessGroups: normStrings(obj.accessGroups),
    accessPermissions: normStrings(obj.accessPermissions),
    variant: typeof obj.variant === 'string' && obj.variant
      ? obj.variant : null,
    ...(typeof obj.logoUrl === 'string' && obj.logoUrl
      ? { logoUrl: obj.logoUrl } : {}),
  };
}

function normNavNode(raw: unknown): NavNode | null {
  if (!raw || typeof raw !== 'object') return null;
  const obj = raw as Record<string, unknown>;
  if (typeof obj.type !== 'string'
    || !NAV_TYPES.includes(obj.type as NavNode['type'])) return null;
  const type = obj.type as NavNode['type'];
  return {
    id: typeof obj.id === 'string' && obj.id ? obj.id : newShellId('nav'),
    type,
    label: normLabel(obj.label),
    icon: typeof obj.icon === 'string' && obj.icon ? obj.icon : null,
    path: typeof obj.path === 'string' && obj.path ? obj.path : null,
    targetKind: typeof obj.targetKind === 'string'
      && TARGET_KINDS.includes(obj.targetKind as NavTargetKind)
      ? obj.targetKind as NavTargetKind : null,
    targetKey: typeof obj.targetKey === 'string' && obj.targetKey
      ? obj.targetKey : null,
    targetId: typeof obj.targetId === 'string' && obj.targetId
      ? obj.targetId : null,
    targetVersion: normVersion(obj.targetVersion),
    binding: normBinding(obj.binding),
    badge: obj.badge === 'myTasks' || obj.badge === 'caseCount'
      ? obj.badge : null,
    accessGroups: normStrings(obj.accessGroups),
    accessPermissions: normStrings(obj.accessPermissions),
    hidden: obj.hidden === true,
    children: Array.isArray(obj.children)
      ? obj.children.map(normNavNode).filter(
        (n): n is NavNode => n !== null)
      : [],
  };
}

/** Chuẩn hoá shell đọc từ server; null khi không có/không phải version 1. */
export function normalizeShell(raw: unknown): ShellLayout | null {
  if (!raw || typeof raw !== 'object') return null;
  const obj = raw as Record<string, unknown>;
  if (obj.version !== SHELL_VERSION
    || !Array.isArray(obj.header) || !Array.isArray(obj.navigation)) {
    return null;
  }
  return {
    version: SHELL_VERSION,
    header: obj.header.map(normHeaderItem)
      .filter((i): i is ShellItem => i !== null),
    navigation: obj.navigation.map(normNavNode)
      .filter((n): n is NavNode => n !== null),
    navigationMode: obj.navigationMode === 'treeButtons'
      ? 'treeButtons' : 'menu',
    appearance: normalizeShellAppearance(obj.appearance),
  };
}

export function createShellItem(type: ShellItemType): ShellItem {
  const base: ShellItem = {
    id: newShellId('hdr'), type, label: label(''),
    icon: null, action: null, badge: null,
    accessGroups: [], accessPermissions: [], variant: null,
  };
  switch (type) {
    case 'logo':
      return { ...base, label: label('Trang chủ', 'Home'), icon: 'appstore' };
    case 'title':
      return { ...base, label: label('Ứng dụng', 'Application') };
    case 'search':
      return {
        ...base, label: label('Tìm kiếm', 'Search'), icon: 'search',
      };
    case 'user':
      return { ...base, label: label('Người dùng', 'User'), icon: 'user' };
    case 'button':
      return {
        ...base, label: label('Nút', 'Button'), icon: 'plus',
        variant: 'primary',
        action: { kind: 'customEvent', path: null, targetKey: null },
      };
    case 'iconButton':
      return {
        ...base, label: label('Thao tác', 'Action'), icon: 'bell',
        action: { kind: 'customEvent', path: null, targetKey: null },
      };
    case 'toolbar':
      return { ...base, label: label('Thanh công cụ', 'Toolbar') };
    default:
      return base;
  }
}

export function createNavNode(
  type: NavNode['type'],
  targetKind?: NavTargetKind,
  target?: TargetModelOption,
): NavNode {
  const base: NavNode = {
    id: newShellId('nav'), type, label: label(''), icon: null,
    path: null, targetKind: null, targetKey: null, targetId: null,
    targetVersion: null, binding: null, badge: null,
    accessGroups: [], accessPermissions: [], hidden: false, children: [],
  };
  if (type === 'menu') {
    return { ...base, label: label('Menu', 'Menu'), icon: 'folder' };
  }
  if (type === 'submenu') {
    return { ...base, label: label('Menu con', 'Submenu'), icon: 'folder' };
  }
  if (type === 'divider') return base;
  const kind = targetKind ?? 'page';
  const name = target?.name ?? '';
  const key = target ? (target.refKey || target.key) : '';
  return {
    ...base,
    label: label(name || 'Mục', name || 'Item'),
    icon: kind === 'report' ? 'file'
      : kind === 'dashboard' ? 'dashboard'
        : kind === 'form' ? 'form'
          : kind === 'caseList' ? 'folder'
            : kind === 'taskList' ? 'check' : 'layout',
    path: key ? slugify(key)
      : kind === 'caseList' ? 'ho-so'
        : kind === 'taskList' ? 'viec' : null,
    targetKind: kind,
    targetKey: key || (kind === 'caseList' || kind === 'taskList'
      ? 'all' : kind === 'action' ? 'createCase' : null),
    targetId: target?.id ?? null,
    targetVersion: null,
    binding: null,
  };
}

function pageToNavItem(page: WorkspaceAppPageMount): NavNode {
  const normalized = normalizePageMount(page);
  return {
    id: newShellId('nav'),
    type: 'item',
    label: normLabel(normalized.label),
    icon: normalized.icon ?? 'layout',
    path: normalized.urlSegment,
    targetKind: 'page',
    targetKey: normalized.pageKey,
    targetId: null, targetVersion: null, binding: null,
    badge: null,
    accessGroups: [...(normalized.accessPermissions ?? [])],
    accessPermissions: [],
    hidden: normalized.hidden === true,
    children: [],
  };
}

/**
 * Suy shell từ config cũ (pages + layout phẳng) khi chưa có layout.shell:
 * header theo cờ show*, navigation nhóm theo menuGroup, page không nhóm
 * ở cấp 1. Không mất page/label/access/hidden/icon.
 */
export function synthesizeShell(
  layout: Partial<WorkspaceAppLayout> | null | undefined,
  pages: WorkspaceAppPageMount[],
  appName: string,
  appIcon?: string,
): ShellLayout {
  const legacy = normalizeWorkspaceLayout(layout);
  const header: ShellItem[] = [];
  if (legacy.header.enabled) {
    header.push({
      ...createShellItem('logo'),
      icon: appIcon || 'appstore',
      label: label(appName || 'Trang chủ', appName || 'Home'),
    });
    if (legacy.header.showAppName && legacy.showTitle) {
      header.push({
        ...createShellItem('title'),
        label: label(appName, appName),
      });
    }
    if (legacy.header.showPageTitle) {
      header.push(createShellItem('pageTitle'));
    }
    header.push(createShellItem('spacer'));
    if (legacy.showSearch) header.push(createShellItem('search'));
    if (legacy.navigation.showInbox) {
      header.push({
        ...createShellItem('iconButton'),
        label: label('Hộp thư việc', 'Inbox'), icon: 'inbox',
        action: { kind: 'inbox', path: null, targetKey: null },
      });
    }
    if (legacy.navigation.showFavorites) {
      header.push({
        ...createShellItem('iconButton'),
        label: label('Yêu thích', 'Favorites'), icon: 'star',
        action: { kind: 'favorites', path: null, targetKey: null },
      });
    }
    if (legacy.header.showUser) header.push(createShellItem('user'));
  }
  const navigation: NavNode[] = [];
  const menus = new Map<string, NavNode>();
  for (const page of sortPages(pages)) {
    const normalized = normalizePageMount(page);
    const group = normalized.menuGroup as
      { vi?: string; en?: string } | null;
    const item = pageToNavItem(normalized);
    if (!group || !(group.vi || group.en)) {
      navigation.push(item);
      continue;
    }
    const key = group.vi || group.en || '';
    let menu = menus.get(key);
    if (!menu) {
      menu = {
        ...createNavNode('menu'),
        label: label(group.vi || group.en || '', group.en || group.vi || ''),
      };
      menus.set(key, menu);
      navigation.push(menu);
    }
    menu.children.push(item);
  }
  return {
    version: SHELL_VERSION, header, navigation,
    navigationMode: 'menu',
    appearance: { ...DEFAULT_SHELL_APPEARANCE },
  };
}

/**
 * R103 auto-seed: shell đã lưu nhưng navigation trống mà app đã có
 * page/form/report thì seed menu từ chính các model đó (Appsmith/
 * Retool tự tạo nav từ page), thay vì để designer trống trơn.
 */
export function seedNavigationIfEmpty(
  shell: ShellLayout,
  targets: TargetModelOption[],
): ShellLayout {
  if (shell.navigation.length > 0) return shell;
  // R106 model: menu chính là Page (Appsmith/Retool/ToolJet/Budibase).
  // Form mở từ Page/action/modal, Report là Page/action export —
  // không tự seed Form/Report thành menu độc lập; legacy vẫn render.
  const seedable = targets.filter((t) => t.type === 'page'
    || t.type === 'dashboardComponent');
  if (!seedable.length) return shell;
  const navigation = seedable.slice(0, 12).map((t) => createNavNode(
    'item',
    t.type === 'dashboardComponent' ? 'dashboard' : t.type,
    t,
  ));
  return { ...shell, navigation };
}

/** Shell hiệu lực: ưu tiên layout.shell hợp lệ, không có thì synthesize. */
export function effectiveShell(
  layout: WorkspaceAppLayout,
  pages: WorkspaceAppPageMount[],
  appName: string,
  appIcon?: string,
): ShellLayout {
  return normalizeShell(layout.shell)
    ?? synthesizeShell(layout, pages, appName, appIcon);
}

export interface FlatNav {
  node: NavNode;
  parentId: string | null;
  depth: number;
  index: number;
}

export function flattenNav(
  nodes: NavNode[], parentId: string | null = null, depth = 1,
): FlatNav[] {
  const out: FlatNav[] = [];
  nodes.forEach((node, index) => {
    out.push({ node, parentId, depth, index });
    out.push(...flattenNav(node.children, node.id, depth + 1));
  });
  return out;
}

export function findNav(
  nodes: NavNode[], id: string,
): FlatNav | null {
  return flattenNav(nodes).find((f) => f.node.id === id) ?? null;
}

function subtreeIds(node: NavNode): Set<string> {
  const ids = new Set<string>([node.id]);
  node.children.forEach((child) => {
    subtreeIds(child).forEach((id) => ids.add(id));
  });
  return ids;
}

function subtreeHeight(node: NavNode): number {
  if (!node.children.length) return 1;
  return 1 + Math.max(...node.children.map(subtreeHeight));
}

/**
 * Luật thả navigation: menu chỉ cấp 1; submenu chỉ trong menu; item/divider
 * không có con; không thả vào chính mình/hậu duệ; depth sau thả <= 3.
 * parentDepth = depth của node cha đích (0 = cấp 1).
 */
export function canDropNav(
  node: NavNode,
  parent: NavNode | null,
  parentDepth: number,
): boolean {
  if (parent && subtreeIds(node).has(parent.id)) return false;
  if (parent && parent.type !== 'menu' && parent.type !== 'submenu') {
    return false;
  }
  if (node.type === 'menu' && parent !== null) return false;
  if (node.type === 'submenu' && parent?.type !== 'menu') return false;
  return parentDepth + subtreeHeight(node) <= MAX_NAV_DEPTH;
}

function cloneNav(nodes: NavNode[]): NavNode[] {
  return nodes.map((node) => ({
    ...node,
    label: { ...normLabel(node.label) },
    accessGroups: [...node.accessGroups],
    accessPermissions: [...node.accessPermissions],
    children: cloneNav(node.children),
  }));
}

function cloneHeader(items: ShellItem[]): ShellItem[] {
  return items.map((item) => ({
    ...item,
    label: { ...normLabel(item.label) },
    accessGroups: [...item.accessGroups],
    accessPermissions: [...item.accessPermissions],
    action: item.action ? { ...item.action } : null,
  }));
}

export function cloneShell(shell: ShellLayout): ShellLayout {
  return {
    version: SHELL_VERSION,
    header: cloneHeader(shell.header),
    navigation: cloneNav(shell.navigation),
    navigationMode: shell.navigationMode === 'treeButtons'
      ? 'treeButtons' : 'menu',
    appearance: appearanceOf(shell),
  };
}

export function withNavigationMode(
  shell: ShellLayout, navigationMode: ShellNavigationMode,
): ShellLayout {
  return { ...cloneShell(shell), navigationMode };
}

function detachNav(
  nodes: NavNode[], id: string,
): { nodes: NavNode[]; detached: NavNode | null } {
  let detached: NavNode | null = null;
  const walk = (list: NavNode[]): NavNode[] => list.flatMap((node) => {
    if (node.id === id) {
      detached = node;
      return [];
    }
    return [{ ...node, children: walk(node.children) }];
  });
  return { nodes: walk(nodes), detached };
}

function insertNav(
  nodes: NavNode[], parentId: string | null, index: number,
  node: NavNode,
): NavNode[] {
  if (parentId === null) {
    const next = [...nodes];
    next.splice(Math.max(0, Math.min(index, next.length)), 0, node);
    return next;
  }
  return nodes.map((current) => {
    if (current.id === parentId) {
      const children = [...current.children];
      children.splice(
        Math.max(0, Math.min(index, children.length)), 0, node);
      return { ...current, children };
    }
    return {
      ...current,
      children: insertNav(current.children, parentId, index, node),
    };
  });
}

/**
 * Di chuyển node navigation tới cha/index đích (index tính sau khi gỡ node
 * khỏi vị trí cũ). Trả shell gốc khi thả sai luật hoặc không đổi.
 */
export function moveNavNode(
  shell: ShellLayout, nodeId: string,
  parentId: string | null, index: number,
): ShellLayout {
  const found = findNav(shell.navigation, nodeId);
  if (!found) return shell;
  const parent = parentId ? findNav(shell.navigation, parentId) : null;
  if (parentId && !parent) return shell;
  if (!canDropNav(found.node, parent?.node ?? null, parent?.depth ?? 0)) {
    return shell;
  }
  const { nodes, detached } = detachNav(cloneNav(shell.navigation), nodeId);
  if (!detached) return shell;
  return {
    ...shell,
    navigation: insertNav(nodes, parentId, index, detached),
  };
}

export function insertNavNode(
  shell: ShellLayout, node: NavNode,
  parentId: string | null, index: number,
): ShellLayout {
  const parent = parentId ? findNav(shell.navigation, parentId) : null;
  if (parentId && !parent) return shell;
  if (!canDropNav(node, parent?.node ?? null, parent?.depth ?? 0)) {
    return shell;
  }
  return {
    ...shell,
    navigation: insertNav(
      cloneNav(shell.navigation), parentId, index, node),
  };
}

export function moveHeaderItem(
  shell: ShellLayout, itemId: string, index: number,
): ShellLayout {
  const from = shell.header.findIndex((i) => i.id === itemId);
  if (from < 0) return shell;
  const header = cloneHeader(shell.header);
  const [item] = header.splice(from, 1);
  header.splice(Math.max(0, Math.min(index, header.length)), 0, item);
  return { ...shell, header };
}

export function insertHeaderItem(
  shell: ShellLayout, item: ShellItem, index: number,
): ShellLayout {
  if (SINGLETON_HEADER_TYPES.includes(item.type)
    && shell.header.some((i) => i.type === item.type)) {
    return shell;
  }
  const header = cloneHeader(shell.header);
  header.splice(Math.max(0, Math.min(index, header.length)), 0, item);
  return { ...shell, header };
}

/** Lên/xuống trong cùng cấp (header: trái/phải). delta = -1 | 1. */
export function shiftNode(
  shell: ShellLayout, area: 'header' | 'navigation',
  id: string, delta: -1 | 1,
): ShellLayout {
  if (area === 'header') {
    const index = shell.header.findIndex((i) => i.id === id);
    if (index < 0) return shell;
    const target = index + delta;
    if (target < 0 || target >= shell.header.length) return shell;
    return moveHeaderItem(shell, id, target);
  }
  const found = findNav(shell.navigation, id);
  if (!found) return shell;
  const siblings = found.parentId
    ? findNav(shell.navigation, found.parentId)?.node.children ?? []
    : shell.navigation;
  const target = found.index + delta;
  if (target < 0 || target >= siblings.length) return shell;
  return moveNavNode(shell, id, found.parentId, target);
}

/** Indent: vào menu/submenu anh em ngay phía trên (cuối danh sách con). */
export function indentNavNode(
  shell: ShellLayout, id: string,
): ShellLayout {
  const found = findNav(shell.navigation, id);
  if (!found || found.index === 0) return shell;
  const siblings = found.parentId
    ? findNav(shell.navigation, found.parentId)?.node.children ?? []
    : shell.navigation;
  const prev = siblings[found.index - 1];
  if (!prev || (prev.type !== 'menu' && prev.type !== 'submenu')) {
    return shell;
  }
  return moveNavNode(shell, id, prev.id, prev.children.length);
}

/** Outdent: ra cấp cha, ngay sau node cha cũ. */
export function outdentNavNode(
  shell: ShellLayout, id: string,
): ShellLayout {
  const found = findNav(shell.navigation, id);
  if (!found || !found.parentId) return shell;
  const parent = findNav(shell.navigation, found.parentId);
  if (!parent) return shell;
  return moveNavNode(shell, id, parent.parentId, parent.index + 1);
}

export function removeNode(
  shell: ShellLayout, area: 'header' | 'navigation', id: string,
): ShellLayout {
  if (area === 'header') {
    return {
      ...shell,
      header: shell.header.filter((i) => i.id !== id),
    };
  }
  return {
    ...shell,
    navigation: detachNav(cloneNav(shell.navigation), id).nodes,
  };
}

function uniquePath(base: string, taken: Set<string>): string {
  if (!taken.has(base)) return base;
  let n = 2;
  while (taken.has(`${base}-${n}`)) n += 1;
  return `${base}-${n}`;
}

function reidNav(node: NavNode, takenPaths: Set<string>): NavNode {
  const copy: NavNode = {
    ...node,
    id: newShellId('nav'),
    label: { ...normLabel(node.label) },
    accessGroups: [...node.accessGroups],
    accessPermissions: [...node.accessPermissions],
    children: node.children.map((child) => reidNav(child, takenPaths)),
  };
  if (copy.type === 'item' && copy.path) {
    copy.path = uniquePath(`${copy.path}-copy`, takenPaths);
    takenPaths.add(copy.path);
  }
  return copy;
}

/** Nhân bản node (id mới toàn cây con, path item được làm duy nhất). */
export function duplicateNode(
  shell: ShellLayout, area: 'header' | 'navigation', id: string,
): { shell: ShellLayout; newId: string | null } {
  if (area === 'header') {
    const index = shell.header.findIndex((i) => i.id === id);
    if (index < 0) return { shell, newId: null };
    const source = shell.header[index];
    if (SINGLETON_HEADER_TYPES.includes(source.type)) {
      return { shell, newId: null };
    }
    const copy: ShellItem = {
      ...source, id: newShellId('hdr'),
      label: { ...normLabel(source.label) },
      accessGroups: [...source.accessGroups],
      accessPermissions: [...source.accessPermissions],
      action: source.action ? { ...source.action } : null,
    };
    return {
      shell: insertHeaderItem(shell, copy, index + 1),
      newId: copy.id,
    };
  }
  const found = findNav(shell.navigation, id);
  if (!found) return { shell, newId: null };
  const taken = new Set(flattenNav(shell.navigation)
    .map((f) => f.node.path).filter((p): p is string => Boolean(p)));
  const copy = reidNav(found.node, taken);
  return {
    shell: insertNavNode(shell, copy, found.parentId, found.index + 1),
    newId: copy.id,
  };
}

export function updateHeaderItem(
  shell: ShellLayout, id: string, patch: Partial<ShellItem>,
): ShellLayout {
  return {
    ...shell,
    header: shell.header.map(
      (item) => (item.id === id ? { ...item, ...patch, id } : item)),
  };
}

export function updateNavNode(
  shell: ShellLayout, id: string, patch: Partial<NavNode>,
): ShellLayout {
  const walk = (nodes: NavNode[]): NavNode[] => nodes.map((node) => (node.id === id
    ? { ...node, ...patch, id, children: patch.children ?? node.children }
    : { ...node, children: walk(node.children) }));
  return { ...shell, navigation: walk(shell.navigation) };
}

/**
 * Projection dual-write: item targetKind=page theo thứ tự duyệt cây ->
 * pages[] (order, menuGroup = menu/submenu cha gần nhất, accessGroups ->
 * accessPermissions của page). Trùng targetKey giữ lần đầu (validate báo lỗi).
 */
export function projectPages(shell: ShellLayout): WorkspaceAppPageMount[] {
  const pages: WorkspaceAppPageMount[] = [];
  const seen = new Set<string>();
  const walk = (nodes: NavNode[], group: LocalizedText | null) => {
    for (const node of nodes) {
      if (node.type === 'item' && node.targetKind === 'page'
        && node.targetKey && !seen.has(node.targetKey)) {
        seen.add(node.targetKey);
        pages.push({
          pageKey: node.targetKey,
          urlSegment: node.path || slugify(node.targetKey),
          label: normLabel(node.label),
          order: (pages.length + 1) * 10,
          accessPermissions: [...node.accessGroups],
          icon: node.icon && (WORKSPACE_APP_ICONS as readonly string[])
            .includes(node.icon) ? node.icon : 'layout',
          menuGroup: group,
          hidden: node.hidden === true,
        });
      }
      const childGroup = node.type === 'menu' || node.type === 'submenu'
        ? normLabel(node.label) : group;
      walk(node.children, childGroup);
    }
  };
  walk(shell.navigation, null);
  return pages;
}

/**
 * Cập nhật các cờ layout phẳng cũ suy từ shell để runtime cũ/rollback
 * vẫn đúng; preset/sidebarWidth/appKind/landing hợp lệ được giữ.
 */
export function deriveLegacyLayout(
  layout: WorkspaceAppLayout, shell: ShellLayout,
): WorkspaceAppLayout {
  const base = normalizeWorkspaceLayout(layout);
  const has = (type: ShellItemType) => shell.header.some(
    (i) => i.type === type);
  const hasAction = (kind: ShellAction['kind']) => shell.header.some(
    (i) => i.action?.kind === kind);
  const pages = projectPages(shell);
  const landing = base.landingPageUrl
    && pages.some((p) => p.urlSegment === base.landingPageUrl)
    ? base.landingPageUrl
    : pages.find((p) => !p.hidden)?.urlSegment ?? null;
  return {
    ...base,
    showTitle: has('title'),
    showSearch: has('search'),
    header: {
      enabled: shell.header.length > 0,
      showAppName: has('title'),
      showPageTitle: has('pageTitle'),
      showUser: has('user'),
    },
    navigation: {
      showInbox: hasAction('inbox'),
      showFavorites: hasAction('favorites'),
    },
    landingPageUrl: landing,
    shell,
  };
}

export interface ShellIssue {
  code: string;
  severity: 'error' | 'warning';
  nodeId?: string;
}

const PATH_RE = /^[a-z0-9][a-z0-9-]{0,63}$/;
const RESERVED_PATHS = new Set([
  'tasks', 'work', 'design', 'hub', 'inspect', 'api', 'login',
]);

/** Validate phía client; lỗi (error) chặn lưu, cảnh báo chỉ hiển thị. */
export function validateShell(
  shell: ShellLayout,
  targets: TargetModelOption[] = [],
): ShellIssue[] {
  const issues: ShellIssue[] = [];
  const err = (code: string, nodeId?: string) => issues.push(
    { code, severity: 'error', nodeId });
  const warn = (code: string, nodeId?: string) => issues.push(
    { code, severity: 'warning', nodeId });

  const ids = new Set<string>();
  const checkId = (id: string) => {
    if (ids.has(id)) err('duplicateId', id);
    ids.add(id);
  };
  if (shell.header.length > MAX_HEADER_ITEMS) err('headerTooMany');
  if (shell.appearance?.accentColor
    && !ACCENT_RE.test(shell.appearance.accentColor)) {
    err('invalidAccentColor');
  }
  for (const type of SINGLETON_HEADER_TYPES) {
    const items = shell.header.filter((i) => i.type === type);
    items.slice(1).forEach((i) => err('duplicateSingleton', i.id));
  }
  let prevSpacer = false;
  for (const item of shell.header) {
    checkId(item.id);
    const needsLabel: ShellItemType[] = [
      'title', 'button', 'iconButton', 'search', 'logo', 'user',
    ];
    if (needsLabel.includes(item.type)
      && !labelOf(item.label, 'vi')) {
      err('missingLabel', item.id);
    }
    if ((item.type === 'iconButton' || item.type === 'button')
      && !item.icon && !labelOf(item.label, 'vi')) {
      err('missingIcon', item.id);
    }
    if (item.type === 'iconButton' && !item.icon) {
      err('missingIcon', item.id);
    }
    if (item.action?.kind === 'customEvent' && !item.action.targetKey) {
      err('missingEventKey', item.id);
    }
    if (item.action?.kind === 'createCase' && !item.action.targetKey) {
      err('missingTarget', item.id);
    }
    if (item.action?.kind === 'navigate'
      && !item.action.path && !item.action.targetKey) {
      warn('missingActionTarget', item.id);
    }
    if (item.type === 'spacer' && prevSpacer) warn('spacerRepeat', item.id);
    prevSpacer = item.type === 'spacer';
  }

  const targetKeys = new Map<string, Set<string>>();
  for (const target of targets) {
    const kind = target.type === 'dashboardComponent'
      ? 'dashboard' : target.type;
    if (!targetKeys.has(kind)) targetKeys.set(kind, new Set());
    targetKeys.get(kind)?.add(target.refKey || target.key);
  }
  const paths = new Set<string>();
  const pageTargets = new Set<string>();
  const walk = (nodes: NavNode[], depth: number) => {
    nodes.forEach((node, index) => {
      checkId(node.id);
      if (depth > MAX_NAV_DEPTH) err('depthExceeded', node.id);
      if (node.type === 'menu' && depth !== 1) err('menuNotRoot', node.id);
      if (node.type === 'submenu' && depth !== 2) {
        err('submenuWrongLevel', node.id);
      }
      if ((node.type === 'item' || node.type === 'divider')
        && node.children.length > 0) {
        err('leafHasChildren', node.id);
      }
      if (node.type !== 'divider' && !labelOf(node.label, 'vi')) {
        err('missingLabel', node.id);
      }
      if ((node.type === 'menu' || node.type === 'submenu')
        && node.children.length === 0) {
        warn('emptyMenu', node.id);
      }
      if (node.type === 'divider'
        && (index === 0 || index === nodes.length - 1
          || nodes[index - 1]?.type === 'divider')) {
        warn('dividerPlacement', node.id);
      }
      if (node.type === 'item') {
        if (!node.path) {
          err('missingPath', node.id);
        } else {
          if (!PATH_RE.test(node.path) || RESERVED_PATHS.has(node.path)) {
            err('invalidPath', node.id);
          }
          if (paths.has(node.path)) err('duplicatePath', node.id);
          paths.add(node.path);
        }
        if (!node.targetKind) err('missingTargetKind', node.id);
        // R107: menu chính là Page; Form/Report trong menu là legacy
        // (vẫn render) — cảnh báo chuyển thành action mở từ Page.
        if (node.targetKind === 'form' || node.targetKind === 'report') {
          warn('legacyMenuTarget', node.id);
        }
        const needsKey: NavTargetKind[] = [
          'page', 'form', 'report', 'dashboard', 'caseList', 'action',
        ];
        if (node.targetKind && needsKey.includes(node.targetKind)
          && !node.targetKey) {
          err('missingTarget', node.id);
        }
        if (node.targetKind && node.targetKey
          && targetKeys.has(node.targetKind)
          && !targetKeys.get(node.targetKind)?.has(node.targetKey)) {
          err('unknownTarget', node.id);
        }
        if (node.targetKind === 'page' && node.targetKey) {
          if (pageTargets.has(node.targetKey)) {
            err('duplicatePageTarget', node.id);
          }
          pageTargets.add(node.targetKey);
        }
        if (node.targetVersion != null
          && (!Number.isInteger(node.targetVersion)
            || node.targetVersion < 1)) {
          err('invalidTargetVersion', node.id);
        }
        const binding = node.binding;
        if (binding) {
          if (binding.mode === 'dynamic'
            && binding.rules.length === 0) {
            err('bindingRulesRequired', node.id);
          }
          if (binding.mode === 'static'
            && binding.rules.length > 0) {
            err('bindingRulesStatic', node.id);
          }
          if (binding.rules.length > 20) {
            err('bindingTooManyRules', node.id);
          }
          const subjects = new Set<string>();
          for (const rule of binding.rules) {
            const subject = `${rule.subjectType}:${rule.subjectId}`;
            if (!rule.subjectId?.trim()) {
              err('bindingSubjectRequired', node.id);
            } else if (subjects.has(subject)) {
              // Xung đột: hai luật cùng chủ thể, server từ chối lưu.
              err('bindingConflict', node.id);
            }
            subjects.add(subject);
            if (rule.targetKind && node.targetKind
              && rule.targetKind !== node.targetKind) {
              err('bindingKindConflict', node.id);
            }
            if (!rule.targetKey && !rule.targetId) {
              err('bindingTargetRequired', node.id);
            }
          }
          const fb = binding.fallback;
          if (fb) {
            if (fb.targetKind && node.targetKind
              && fb.targetKind !== node.targetKind) {
              err('bindingKindConflict', node.id);
            }
            if (!fb.targetKey && !fb.targetId) {
              err('bindingTargetRequired', node.id);
            }
          }
        }
      }
      walk(node.children, depth + 1);
    });
  };
  walk(shell.navigation, 1);
  return issues;
}

/**
 * Resolve placeholder cho một persona (bản thuần của resolver server,
 * dùng cho preview/test designer): dynamic khớp user > group > role,
 * không khớp dùng fallback, static/không binding giữ đích trên node.
 */
export function resolvePlaceholderTarget(
  node: NavNode,
  persona: { user?: string; groups?: string[] },
): PlaceholderTargetRef {
  const base: PlaceholderTargetRef = {
    targetKind: node.targetKind, targetId: node.targetId ?? null,
    targetKey: node.targetKey ?? null,
    targetVersion: node.targetVersion ?? null,
  };
  const binding = node.binding;
  if (!binding || binding.mode !== 'dynamic') return base;
  const groups = new Set(persona.groups ?? []);
  for (const subjectType of ['user', 'group', 'role'] as const) {
    const rule = binding.rules.find((r) => r.subjectType === subjectType
      && (subjectType === 'user'
        ? r.subjectId === persona.user
        : groups.has(r.subjectId)));
    if (rule) {
      return {
        targetKind: rule.targetKind ?? base.targetKind,
        targetId: rule.targetId ?? null,
        targetKey: rule.targetKey ?? null,
        targetVersion: rule.targetVersion ?? null,
      };
    }
  }
  if (binding.fallback) {
    return {
      targetKind: binding.fallback.targetKind ?? base.targetKind,
      targetId: binding.fallback.targetId ?? null,
      targetKey: binding.fallback.targetKey ?? null,
      targetVersion: binding.fallback.targetVersion ?? null,
    };
  }
  return base;
}

/**
 * Mẫu gieo sẵn ERP/Hồ sơ/Kết hợp: chỉ là nút gieo mẫu tạo shell ban đầu
 * từ pages hiện có, không fix cứng — mọi node sửa/kéo/xoá được sau đó.
 */
export function presetShell(
  kind: WorkspaceAppKind,
  layout: WorkspaceAppLayout,
  pages: WorkspaceAppPageMount[],
  appName: string,
  appIcon?: string,
): ShellLayout {
  const seededLayout: WorkspaceAppLayout = {
    ...normalizeWorkspaceLayout(layout),
    appKind: kind,
    showSearch: true,
    header: {
      enabled: true, showAppName: true, showPageTitle: true,
      showUser: true,
    },
    navigation: {
      showInbox: kind !== 'erp',
      showFavorites: kind !== 'erp',
    },
    shell: null,
  };
  const shell = synthesizeShell(seededLayout, pages, appName, appIcon);
  if (kind !== 'erp') {
    const create: ShellItem = {
      ...createShellItem('button'),
      label: label('Tạo hồ sơ', 'Create case'),
      icon: 'plus',
      variant: 'primary',
      action: { kind: 'createCase', path: null, targetKey: null },
    };
    const userIndex = shell.header.findIndex((i) => i.type === 'user');
    shell.header.splice(
      userIndex < 0 ? shell.header.length : userIndex, 0, create);
  }
  if (kind !== 'erp'
    && !shell.navigation.some((n) => n.type === 'menu')) {
    const cases: NavNode = {
      ...createNavNode('menu'),
      label: label('Hồ sơ', 'Cases'),
      icon: 'folder',
      children: [{
        ...createNavNode('item', 'caseList'),
        label: label('Danh sách hồ sơ', 'Case list'),
        path: 'ho-so',
      }],
    };
    shell.navigation = [cases, ...shell.navigation];
  }
  return shell;
}

/**
 * R107 bổ sung (Robert): Work/Task hệ thống vào template shell.
 * Ba preset áp lên navigation hiện có, không phá menu app:
 * - appOnly: chỉ menu ứng dụng (bỏ mục hệ thống caseList/taskList).
 * - appWork: menu app + section "Hệ thống" riêng (Hồ sơ/Việc của tôi).
 * - workPortal: section hệ thống lên đầu, menu app theo sau.
 * Mục hệ thống nhận diện bằng targetKind caseList/taskList; preset
 * idempotent (áp lại không nhân bản section).
 */
export type ShellTemplatePreset = 'appOnly' | 'appWork' | 'workPortal';

const SYSTEM_TARGET_KINDS = new Set(['caseList', 'taskList']);

function isSystemNavNode(node: NavNode): boolean {
  if (node.type === 'item' && node.targetKind
    && SYSTEM_TARGET_KINDS.has(node.targetKind)) return true;
  return (node.type === 'menu' || node.type === 'submenu')
    && node.children.length > 0
    && node.children.every(isSystemNavNode);
}

function stripSystemNav(nodes: NavNode[]): NavNode[] {
  return nodes.flatMap((node) => {
    if (isSystemNavNode(node)) return [];
    const children = stripSystemNav(node.children);
    if ((node.type === 'menu' || node.type === 'submenu')
      && node.children.length > 0 && children.length === 0) return [];
    return [{ ...node, children }];
  });
}

function systemSection(shell: ShellLayout): NavNode {
  const taken = new Set(flattenNav(shell.navigation)
    .map((f) => f.node.path)
    .filter((path): path is string => Boolean(path)));
  const item = (kind: 'caseList' | 'taskList', vi: string, en: string,
    basePath: string): NavNode => ({
    ...createNavNode('item', kind),
    label: label(vi, en),
    path: uniquePath(basePath, taken),
  });
  return {
    ...createNavNode('menu'),
    label: label('Hệ thống', 'System'),
    icon: 'inbox',
    children: [
      item('caseList', 'Hồ sơ', 'Cases', 'ho-so'),
      item('taskList', 'Việc của tôi', 'My tasks', 'viec'),
    ],
  };
}

export function applyShellTemplatePreset(
  shell: ShellLayout, preset: ShellTemplatePreset,
): ShellLayout {
  const appNav = stripSystemNav(cloneNav(shell.navigation));
  if (preset === 'appOnly') return { ...shell, navigation: appNav };
  const system = systemSection({ ...shell, navigation: appNav });
  return {
    ...shell,
    navigation: preset === 'workPortal'
      ? [system, ...appNav] : [...appNav, system],
  };
}

/** Preset hiện tại suy từ navigation (cho designer bật/tắt). */
export function shellTemplatePresetOf(
  shell: ShellLayout,
): ShellTemplatePreset {
  const firstSystem = shell.navigation.findIndex(isSystemNavNode);
  if (firstSystem < 0) return 'appOnly';
  const hasAppBefore = shell.navigation.slice(0, firstSystem)
    .some((n) => !isSystemNavNode(n) && n.type !== 'divider');
  return hasAppBefore ? 'appWork' : 'workPortal';
}

/** R113 checklist trước xuất bản app: gộp validateShell với điều
 *  kiện cấp app (bật/tắt, URL slug, trang chủ, menu có Page, quyền
 *  restricted trống, logo/tên). Error chặn Publish, warning không. */
export interface PublishCheckInput {
  enabled: boolean;
  urlSegment: string;
  landingPageUrl?: string | null;
  accessMode?: 'inherit' | 'restricted';
  accessSubjectCount?: number;
}
export function publishChecklist(
  shell: ShellLayout,
  input: PublishCheckInput,
  targets: TargetModelOption[] = [],
): ShellIssue[] {
  const issues = [...validateShell(shell, targets)];
  const err = (code: string) => issues.push(
    { code, severity: 'error' });
  const warn = (code: string) => issues.push(
    { code, severity: 'warning' });
  if (!input.enabled) warn('appDisabled');
  if (!PATH_RE.test(input.urlSegment ?? '')) err('invalidAppUrl');
  const flat = flattenNav(shell.navigation).map((f) => f.node);
  const pageItems = flat.filter(
    (n) => n.type === 'item' && n.targetKind === 'page');
  if (pageItems.length === 0) err('noPageInMenu');
  if (pageItems.length > 0
    && pageItems.every((n) => n.hidden)) {
    warn('allPagesHidden');
  }
  if (input.landingPageUrl) {
    const landing = flat.find(
      (n) => n.type === 'item' && n.path === input.landingPageUrl);
    if (!landing) err('landingNotInMenu');
    else if (landing.hidden) warn('landingHidden');
  }
  if (input.accessMode === 'restricted'
    && !(input.accessSubjectCount ?? 0)) {
    warn('restrictedNoSubjects');
  }
  if (!shell.header.some((i) => i.type === 'logo')) warn('noLogo');
  if (!shell.header.some((i) => i.type === 'title')) warn('noAppTitle');
  return issues;
}

export const PUBLISH_ISSUE_LABELS: Record<
  string, { vi: string; en: string }> = {
  appDisabled: { vi: 'Ứng dụng đang tắt — người dùng không mở được',
    en: 'App is disabled — users cannot open it' },
  invalidAppUrl: { vi: 'URL ứng dụng không hợp lệ (a-z, 0-9, gạch ngang)',
    en: 'Invalid app URL (a-z, 0-9, hyphens)' },
  noPageInMenu: { vi: 'Menu chưa có trang (Page) nào',
    en: 'Menu has no page yet' },
  allPagesHidden: { vi: 'Mọi trang trong menu đều đang ẩn',
    en: 'Every page in the menu is hidden' },
  landingNotInMenu: { vi: 'Trang chủ không nằm trong menu',
    en: 'Landing page is not in the menu' },
  landingHidden: { vi: 'Trang chủ đang ẩn khỏi menu',
    en: 'Landing page is hidden from the menu' },
  restrictedNoSubjects: {
    vi: 'Quyền giới hạn nhưng chưa chọn người/nhóm nào',
    en: 'Restricted access but no user/group selected' },
  noLogo: { vi: 'Chưa có logo trên thanh ứng dụng',
    en: 'No logo in the app bar' },
  noAppTitle: { vi: 'Chưa hiện tên ứng dụng trên thanh ứng dụng',
    en: 'App name not shown in the app bar' },
  duplicatePath: { vi: 'Trùng đường dẫn menu', en: 'Duplicate menu path' },
  missingPath: { vi: 'Mục menu thiếu đường dẫn', en: 'Menu item missing path' },
  invalidPath: { vi: 'Đường dẫn menu không hợp lệ', en: 'Invalid menu path' },
  missingTarget: { vi: 'Mục menu chưa gắn đích', en: 'Menu item has no target' },
  unknownTarget: { vi: 'Đích menu không còn tồn tại', en: 'Menu target no longer exists' },
  legacyMenuTarget: {
    vi: 'Form/Report trong menu là kiểu cũ — nên mở từ Page',
    en: 'Form/Report in menu is legacy — open from a page instead' },
  missingLabel: { vi: 'Thiếu nhãn hiển thị', en: 'Missing display label' },
  emptyMenu: { vi: 'Nhóm menu trống', en: 'Empty menu group' },
};
export function publishIssueLabel(code: string, en: boolean): string {
  const label = PUBLISH_ISSUE_LABELS[code];
  return label ? (en ? label.en : label.vi) : code;
}
