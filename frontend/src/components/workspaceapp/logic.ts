import { Locale, resolveLabel } from '../../formspike/schema';
import {
  WorkspaceAppKind, WorkspaceAppLayout, WorkspaceAppList,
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
};

/** Icon registry dùng chung app + page (khớp backend). */
export const WORKSPACE_APP_ICONS = [
  'appstore', 'dashboard', 'layout', 'home', 'folder', 'team', 'bank', 'file',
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
 * Đích khi bấm vào app: landing đã cấu hình (kể cả page hidden — hidden
 * không phải quyền), không có thì page hiện đầu tiên.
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
  // Homepage giữ cả khi page hidden (không còn trong menu list); chỉ cần
  // app còn truy cập được. Page mất quyền thì resolve trả 404 trung tính.
  const appVisible = list.apps.some(
    (app) => app.urlSegment === homepage.appUrl);
  return appVisible ? pageHash(homepage.appUrl, homepage.pageUrl) : null;
}

/** camelCase key -> kebab-case url segment suggestion (mirrors backend). */
export function slugify(key: string): string {
  const slug = key.replace(/([a-z0-9])([A-Z])/g, '$1-$2')
    .toLowerCase().replace(/[^a-z0-9-]/g, '-')
    .replace(/-+/g, '-').replace(/^-|-$/g, '');
  return slug || 'page';
}

/** Theme Workspace App định sẵn: accent + nền menu/header ở Work.
 *  Giá trị cũ default/light/dark giữ nguyên; lạ -> default. */
export interface WorkspaceTheme {
  name: string;
  accent: string;
  menuBg: string;
  headerBg: string;
  activeBg: string;
}

export const WORKSPACE_THEMES: readonly WorkspaceTheme[] = [
  // Mặc định theo primary duy nhất của app (teal), không phải màu thứ hai.
  { name: 'default', accent: '#0e7490', menuBg: 'transparent', headerBg: 'transparent', activeBg: 'rgba(14,116,144,0.14)' },
  { name: 'light', accent: '#0e7490', menuBg: '#ecfeff', headerBg: '#ecfeff', activeBg: 'rgba(14,116,144,0.16)' },
  { name: 'dark', accent: '#69b1ff', menuBg: '#141414', headerBg: '#1f1f1f', activeBg: 'rgba(105,177,255,0.22)' },
  { name: 'green', accent: '#389e0d', menuBg: '#f6ffed', headerBg: '#f6ffed', activeBg: 'rgba(56,158,13,0.14)' },
  { name: 'purple', accent: '#722ed1', menuBg: '#f9f0ff', headerBg: '#f9f0ff', activeBg: 'rgba(114,46,209,0.14)' },
  { name: 'orange', accent: '#d46b08', menuBg: '#fff7e6', headerBg: '#fff7e6', activeBg: 'rgba(212,107,8,0.14)' },
];

export function workspaceTheme(name: string | undefined): WorkspaceTheme {
  return WORKSPACE_THEMES.find((theme) => theme.name === name)
    ?? WORKSPACE_THEMES[0];
}
