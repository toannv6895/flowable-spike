import { Locale, resolveLabel } from '../../formspike/schema';
import { isTaskFilter } from '../taskLogic';
import {
  WorkspaceAppConfig, WorkspaceAppKind, WorkspaceAppLayout, WorkspaceAppList,
  WorkspaceAppPageMount, WorkspaceAppRef, WorkspaceAppSummary,
} from './api';

// Pure Workspace App menu/route logic (unit-tested): hash routing
// #/<appUrl>/<pageUrl>, menu ordering, labels, homepage target.

export const WORK_HASH = '#/work';

export const DEFAULT_WORKSPACE_LAYOUT: WorkspaceAppLayout = {
  preset: 'left', sidebarWidth: 232, defaultCollapsed: false,
  showTitle: true, showSearch: false,
  appKind: 'hybrid',
  header: {
    enabled: true, showAppName: true, showPageTitle: true, showUser: true,
  },
  navigation: { showInbox: true, showFavorites: true },
  landingPageUrl: null,
  shell: null,
};

/** Icon registry dùng chung app + page (khớp backend). */
export const WORKSPACE_APP_ICONS = [
  'appstore', 'dashboard', 'layout', 'home', 'folder', 'team', 'bank', 'file',
  'search', 'user', 'plus', 'star', 'bell', 'inbox', 'menu', 'settings',
  'logout', 'calendar', 'chart', 'shopping-cart', 'box', 'check', 'clock',
  'filter', 'question', 'global', 'lock', 'edit', 'delete', 'eye',
  'download', 'upload', 'refresh', 'more', 'grid', 'list', 'book', 'tag',
  'link', 'mail', 'phone', 'location', 'heart', 'flag', 'tool', 'shop',
  'wallet', 'credit-card', 'car', 'read', 'safety', 'alert', 'info',
  'database', 'printer', 'share', 'copy', 'bar-chart', 'pie-chart',
  'line-chart', 'file-text', 'folder-open', 'unordered-list',
  'ordered-list', 'table', 'form', 'profile', 'idcard', 'contacts',
  'solution', 'container', 'branches', 'deployment-unit', 'audit',
  'money-collect', 'account-book', 'calculator', 'stock', 'truck',
  'inbox-in', 'send', 'message', 'notification',
] as const;

export function normalizeWorkspaceLayout(
  layout: Partial<WorkspaceAppLayout> | null | undefined,
): WorkspaceAppLayout {
  const preset = layout?.preset;
  const width = Number(layout?.sidebarWidth);
  const showTitle = layout?.showTitle !== false;
  const header = layout?.header;
  const navigation = layout?.navigation;
  const landing = layout?.landingPageUrl;
  return {
    preset: preset === 'none' || preset === 'top' || preset === 'left-top'
      ? preset : 'left',
    sidebarWidth: Number.isFinite(width)
      ? Math.min(420, Math.max(180, Math.round(width))) : 232,
    defaultCollapsed: layout?.defaultCollapsed === true,
    showTitle,
    showSearch: layout?.showSearch === true,
    appKind: layout?.appKind === 'erp' || layout?.appKind === 'case'
      ? layout.appKind : 'hybrid',
    header: {
      enabled: header?.enabled !== false,
      showAppName: header?.showAppName ?? showTitle,
      showPageTitle: header?.showPageTitle !== false,
      showUser: header?.showUser !== false,
    },
    navigation: {
      showInbox: navigation?.showInbox !== false,
      showFavorites: navigation?.showFavorites !== false,
    },
    landingPageUrl: typeof landing === 'string' && landing.trim()
      ? landing.trim() : null,
    shell: layout?.shell ?? null,
  };
}

/** Preset vỏ ứng dụng theo loại: ERP không ép Hộp thư việc, Case giữ. */
export function applyAppKindPreset(
  layout: WorkspaceAppLayout, appKind: WorkspaceAppKind,
): WorkspaceAppLayout {
  const base = normalizeWorkspaceLayout(layout);
  if (appKind === 'erp') {
    // Header la application bar; menu trai duy nhat, khong topbar trung.
    return {
      ...base, appKind, preset: 'left',
      header: { ...base.header, enabled: true },
      navigation: { ...base.navigation, showInbox: false },
    };
  }
  if (appKind === 'case') {
    return {
      ...base, appKind, preset: 'left',
      navigation: { ...base.navigation, showInbox: true },
    };
  }
  return {
    ...base, appKind, preset: 'left',
    header: { ...base.header, enabled: true },
    navigation: { showInbox: true, showFavorites: true },
  };
}

/** Page mount dữ liệu cũ -> mặc định icon layout/không nhóm/không ẩn. */
export function normalizePageMount(
  page: WorkspaceAppPageMount,
): WorkspaceAppPageMount {
  const group = page.menuGroup;
  const groupVi = typeof group === 'string' ? group : group?.vi;
  const groupEn = typeof group === 'string' ? group : group?.en;
  const hasGroup = Boolean(groupVi?.trim() || groupEn?.trim());
  return {
    ...page,
    icon: page.icon && (WORKSPACE_APP_ICONS as readonly string[])
      .includes(page.icon) ? page.icon : 'layout',
    menuGroup: hasGroup
      ? { vi: groupVi?.trim() || groupEn?.trim() || '',
          en: groupEn?.trim() || groupVi?.trim() || '' }
      : null,
    hidden: page.hidden === true,
  };
}

export interface WorkspacePageGroup {
  /** Nhãn nhóm theo locale, null = không nhóm. */
  group: string | null;
  pages: WorkspaceAppPageMount[];
}

/**
 * Nhóm page theo menuGroup cho menu runtime: ẩn hidden, thứ tự nhóm theo
 * lần xuất hiện đầu tiên trong thứ tự page (order), page không nhóm gom
 * một khối tại vị trí xuất hiện đầu tiên.
 */
export function groupPages(
  pages: WorkspaceAppPageMount[], locale: Locale,
): WorkspacePageGroup[] {
  const groups: WorkspacePageGroup[] = [];
  const byKey = new Map<string, WorkspacePageGroup>();
  for (const page of sortPages(pages)) {
    if (page.hidden) continue;
    const normalized = normalizePageMount(page);
    const groupLabel = normalized.menuGroup as
      { vi?: string; en?: string } | null;
    const key = groupLabel ? `g:${groupLabel.vi || groupLabel.en}` : '';
    let bucket = byKey.get(key);
    if (!bucket) {
      bucket = {
        group: groupLabel ? resolveLabel(groupLabel, locale) : null,
        pages: [],
      };
      byKey.set(key, bucket);
      groups.push(bucket);
    }
    bucket.pages.push(page);
  }
  return groups;
}

/** Page đầu tiên hiện trong menu (bỏ hidden). */
export function firstVisiblePage(
  app: WorkspaceAppSummary,
): WorkspaceAppPageMount | null {
  return sortPages(app.pages).find((page) => !page.hidden) ?? null;
}

/**
 * Đích khi bấm vào app: landing server đã lọc theo quyền của user
 * (page hidden nhưng truy cập được vẫn giữ — hidden không phải
 * quyền; landing ngoài quyền server đã thay bằng page hiện đầu
 * tiên). Client không tự suy quyền từ menu đã lọc.
 */
export function landingPageUrl(app: WorkspaceAppSummary): string | null {
  const landing = normalizeWorkspaceLayout(app.layout).landingPageUrl;
  if (landing) return landing;
  return firstVisiblePage(app)?.urlSegment ?? null;
}

function fold(value: string): string {
  return value.normalize('NFD').replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd').replace(/Đ/g, 'D').toLowerCase();
}

/** Lọc menu đã được server cấp quyền; không tự suy quyền ở client. */
export function filterWorkspaceApps(
  apps: WorkspaceAppSummary[], query: string, locale: Locale,
): WorkspaceAppSummary[] {
  const needle = fold(query.trim());
  const visible = apps.map((app) => ({
    ...app, pages: app.pages.filter((page) => !page.hidden),
  }));
  if (!needle) return visible;
  return visible.flatMap((app) => {
    if (fold(app.appName).includes(needle)) return [app];
    const pages = app.pages.filter((page) =>
      fold(pageLabel(page, locale)).includes(needle));
    return pages.length ? [{ ...app, pages }] : [];
  });
}

export function pageHash(appUrl: string, pageUrl: string): string {
  return `#/${encodeURIComponent(appUrl)}/${encodeURIComponent(pageUrl)}`;
}

/** Hash segments owned by the shell itself, never a Workspace App. */
export const RESERVED_HASH_SEGMENTS = new Set([
  'tasks', 'work', 'design', 'hub', 'inspect', 'api', 'login',
]);

/** Parses #/<appUrl>/<pageUrl>; #/work and anything else is the inbox. */
export function parsePageHash(hash: string): WorkspaceAppRef | null {
  const match = /^#\/([^/]+)\/([^/]+)$/.exec(hash ?? '');
  if (!match || RESERVED_HASH_SEGMENTS.has(match[1])) {
    return null;
  }
  try {
    return {
      appUrl: decodeURIComponent(match[1]),
      pageUrl: decodeURIComponent(match[2]),
    };
  } catch {
    return null;
  }
}

/** Shell area a hash names. Mirrors the `Area` union in App.tsx; kept here
 * so the mapping is unit-testable without mounting the app shell. */
export type HashArea = 'design' | 'work' | 'hub' | 'inspect';

export interface HashRoute {
  area: HashArea;
  /** Hash the address bar must show for what renders. A bare or broken
   * shell hash is corrected (e.g. #/tasks/whatever -> #/tasks/open) so the
   * URL never disagrees with the screen. */
  hash: string;
  badLink: boolean;
}

/**
 * Resolve window.location.hash to the shell area it should render. Single
 * source of truth for both cold load and hashchange/back-forward: every
 * shell hash claims its area, including the forms the individual parsers
 * reject (bare #/design, unknown task filter). An empty or unknown hash
 * returns null and the caller keeps its current area.
 */
export function resolveHashArea(hash: string): HashRoute | null {
  const h = hash ?? '';
  if (!h || h === '#' || h === '#/') return null;
  if (parsePageHash(h)) return { area: 'work', hash: h, badLink: false };
  if (/^#\/work\/?$/.test(h)) return { area: 'work', hash: WORK_HASH, badLink: false };
  if (/^#\/tasks(\/|$)/.test(h)) {
    const filter = /^#\/tasks\/([^/?]+)/.exec(h)?.[1];
    return filter && isTaskFilter(decodeSafe(filter))
      ? { area: 'work', hash: h, badLink: false }
      : { area: 'work', hash: '#/tasks/open', badLink: true };
  }
  if (/^#\/hub(\/|$)/.test(h)) return { area: 'hub', hash: h, badLink: false };
  if (/^#\/inspect(\/|$)/.test(h)) return { area: 'inspect', hash: h, badLink: false };
  if (/^#\/design(\/|$)/.test(h)) return { area: 'design', hash: h, badLink: false };
  return null;
}

function decodeSafe(value: string): string {
  try {
    return decodeURIComponent(value);
  } catch {
    return value;
  }
}

export function sortApps(apps: WorkspaceAppSummary[]): WorkspaceAppSummary[] {
  return [...apps]
    .sort((a, b) => a.order - b.order || a.urlSegment.localeCompare(b.urlSegment))
    .map((app) => ({ ...app, pages: sortPages(app.pages) }));
}

export function sortPages(pages: WorkspaceAppPageMount[]): WorkspaceAppPageMount[] {
  return [...pages].sort(
    (a, b) => a.order - b.order || a.urlSegment.localeCompare(b.urlSegment));
}

export function pageLabel(page: WorkspaceAppPageMount, locale: Locale): string {
  return resolveLabel(page.label, locale) || page.pageKey;
}

/** First visible page of an app (hidden pages are menu-hidden). */
export function firstPage(app: WorkspaceAppSummary): WorkspaceAppPageMount | null {
  return firstVisiblePage(app);
}

export function isSelected(
  route: WorkspaceAppRef | null, appUrl: string, pageUrl: string,
): boolean {
  return route !== null && route.appUrl === appUrl && route.pageUrl === pageUrl;
}

/**
 * Homepage hash to open when Work starts without a route; null when no
 * homepage is set or it is no longer visible to the user.
 */
export function homepageHash(list: WorkspaceAppList): string | null {
  const homepage = list.homepage;
  if (!homepage) {
    return null;
  }
  // Server chỉ trả homepage khi page còn truy cập được (kể cả
  // hidden); mất quyền thì homepage vắng mặt và client ở lại hộp
  // thư trung tính. App không còn trong list thì cũng bỏ qua.
  const appVisible = list.apps.some(
    (app) => app.urlSegment === homepage.appUrl);
  return appVisible ? pageHash(homepage.appUrl, homepage.pageUrl) : null;
}

/**
 * Đích dự phòng khi route hiện tại không còn mở được (mất quyền/gỡ
 * mount giữa phiên): page hiện đầu tiên của chính app đó trong list
 * mới nhất, khác route đang lỗi; không có thì null để hiện trạng
 * thái trung tính kèm lối về hộp thư.
 */
export function fallbackPageHash(
  list: WorkspaceAppList, route: WorkspaceAppRef,
): string | null {
  const app = list.apps.find((item) => item.urlSegment === route.appUrl);
  if (!app) return null;
  const first = firstVisiblePage(app);
  if (!first || first.urlSegment === route.pageUrl) return null;
  return pageHash(app.urlSegment, first.urlSegment);
}

/** camelCase key -> kebab-case url segment suggestion (mirrors backend). */
export function slugify(key: string): string {
  const slug = key.replace(/([a-z0-9])([A-Z])/g, '$1-$2')
    .toLowerCase().replace(/[^a-z0-9-]/g, '-')
    .replace(/-+/g, '-').replace(/^-|-$/g, '');
  return slug || 'page';
}

/** L04: gắn một Trang mẫu đã deploy vào menu của một ứng dụng.
 *  Idempotent: đã gắn thì trả nguyên config (added=false) để bấm
 *  lại không nhân đôi mục menu; urlSegment duy nhất trong app,
 *  order nối cuối menu. Không tự đoán app — người dùng chọn app
 *  ở builder, hàm này chỉ thực thi lựa chọn đó. */
export function mountPageInConfig(
  config: WorkspaceAppConfig,
  pageKey: string,
  label: WorkspaceAppPageMount['label'],
): { config: WorkspaceAppConfig; added: boolean; pageUrl: string } {
  const existing = config.pages.find((page) => page.pageKey === pageKey);
  if (existing) {
    return { config, added: false, pageUrl: existing.urlSegment };
  }
  const taken = new Set(config.pages.map((page) => page.urlSegment));
  const base = slugify(pageKey);
  let pageUrl = base;
  for (let suffix = 2; taken.has(pageUrl); suffix += 1) {
    pageUrl = `${base}-${suffix}`;
  }
  const order = config.pages.reduce(
    (max, page) => Math.max(max, page.order ?? 0), 0) + 10;
  const mount: WorkspaceAppPageMount = {
    pageKey, urlSegment: pageUrl, label, order,
    accessPermissions: [], icon: 'layout', menuGroup: null,
    hidden: false,
  };
  return {
    config: { ...config, pages: [...config.pages, mount] },
    added: true, pageUrl,
  };
}

/** Theme Workspace App định sẵn: accent + nền menu/header ở Work.
 *  Giá trị cũ default/light/dark giữ nguyên; lạ -> default. */
export interface WorkspaceTheme {
  name: string;
  accent: string;
  menuBg: string;
  headerBg: string;
  activeBg: string;
  /** Mau chu tren menu/header; theme toi phai chu sang (contrast AA). */
  text: string;
  muted: string;
}

export const WORKSPACE_THEMES: readonly WorkspaceTheme[] = [
  // Mặc định theo primary duy nhất của app (teal), không phải màu thứ hai.
  { name: 'default', accent: '#0e7490', menuBg: 'transparent', headerBg: 'transparent', activeBg: 'rgba(14,116,144,0.14)', text: 'inherit', muted: 'inherit' },
  { name: 'light', accent: '#0e7490', menuBg: '#ecfeff', headerBg: '#ecfeff', activeBg: 'rgba(14,116,144,0.16)', text: '#164e63', muted: '#155e75' },
  { name: 'dark', accent: '#69b1ff', menuBg: '#141414', headerBg: '#1f1f1f', activeBg: 'rgba(105,177,255,0.22)', text: '#f5f5f5', muted: '#bfbfbf' },
  { name: 'green', accent: '#389e0d', menuBg: '#f6ffed', headerBg: '#f6ffed', activeBg: 'rgba(56,158,13,0.14)', text: '#135200', muted: '#237804' },
  { name: 'purple', accent: '#722ed1', menuBg: '#f9f0ff', headerBg: '#f9f0ff', activeBg: 'rgba(114,46,209,0.14)', text: '#391085', muted: '#531dab' },
  { name: 'orange', accent: '#d46b08', menuBg: '#fff7e6', headerBg: '#fff7e6', activeBg: 'rgba(212,107,8,0.14)', text: '#612500', muted: '#873800' },
];

export function workspaceTheme(name: string | undefined): WorkspaceTheme {
  return WORKSPACE_THEMES.find((theme) => theme.name === name)
    ?? WORKSPACE_THEMES[0];
}
