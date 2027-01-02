import { describe, expect, it } from 'vitest';
import {
  applyAppKindPreset, DEFAULT_WORKSPACE_LAYOUT, fallbackPageHash,
  filterWorkspaceApps,
  firstPage, firstVisiblePage, groupPages, homepageHash, isSelected,
  landingPageUrl, normalizePageMount, normalizeWorkspaceLayout, pageHash,
  pageLabel, parsePageHash, resolveHashArea, slugify, sortApps, workspaceTheme,
} from './logic';
import { WorkspaceAppSummary } from './api';

const app = (urlSegment: string, order: number, pages: [string, number][]):
  WorkspaceAppSummary => ({
  appKey: urlSegment,
  appName: urlSegment,
  urlSegment,
  icon: 'appstore',
  theme: 'default',
  layout: { ...DEFAULT_WORKSPACE_LAYOUT },
  order,
  pages: pages.map(([pageUrl, pageOrder]) => ({
    pageKey: pageUrl,
    urlSegment: pageUrl,
    label: { vi: `Trang ${pageUrl}`, en: `Page ${pageUrl}` },
    order: pageOrder,
    accessPermissions: [],
  })),
});

describe('workspace app hash route', () => {
  it('round-trips app/page urls', () => {
    expect(pageHash('loan', 'dashboard')).toBe('#/loan/dashboard');
    expect(parsePageHash('#/loan/dashboard'))
      .toEqual({ appUrl: 'loan', pageUrl: 'dashboard' });
  });

  it('treats inbox and malformed hashes as no route', () => {
    expect(parsePageHash('#/work')).toBeNull();
    expect(parsePageHash('')).toBeNull();
    expect(parsePageHash('#/loan')).toBeNull();
    expect(parsePageHash('#/a/b/c')).toBeNull();
    expect(parsePageHash('#/tasks/mine')).toBeNull();
    expect(parsePageHash('#/tasks/mine/abc')).toBeNull();
    // R109 deep-link: '/' cuối + query giữ Page, hash chuẩn hoá.
    expect(parsePageHash('#/loan/dashboard/'))
      .toEqual({ appUrl: 'loan', pageUrl: 'dashboard' });
    expect(parsePageHash('#/loan/dashboard?from=share'))
      .toEqual({ appUrl: 'loan', pageUrl: 'dashboard' });
    expect(resolveHashArea('#/loan/dashboard/?x=1'))
      .toEqual({ area: 'work', hash: '#/loan/dashboard',
        badLink: false });
  });
});

// U7: hash là nguồn sự thật cho khu vực hiển thị. App dùng đúng một hàm
// phân giải cho tải màn lẫn back/forward, nên mỗi case dưới đây mô tả cả
// hai đường cùng lúc.
describe('shell hash -> area (U7)', () => {
  it('#/work reload stays on Work instead of falling back to Design', () => {
    expect(resolveHashArea('#/work')).toEqual(
      { area: 'work', hash: '#/work', badLink: false });
    expect(resolveHashArea('#/work/')).toEqual(
      { area: 'work', hash: '#/work', badLink: false });
  });

  it('#/hub claims Hub for a hub-permitted user', () => {
    expect(resolveHashArea('#/hub')).toEqual(
      { area: 'hub', hash: '#/hub', badLink: false });
    // Section sâu vẫn thuộc Hub; HubShell sửa section không đọc được.
    expect(resolveHashArea('#/hub/instances')?.area).toBe('hub');
  });

  it('back/forward over any shell hash re-resolves the area', () => {
    const history = ['#/tasks/mine/T-1', '#/work', '#/hub', '#/inspect',
      '#/design/cmmn/loanCase', '#/loan/dashboard'];
    expect(history.map((h) => resolveHashArea(h)?.area))
      .toEqual(['work', 'work', 'hub', 'inspect', 'design', 'work']);
    // Không hash nào bị bỏ rơi về giá trị mặc định của màn trước.
    expect(history.every((h) => resolveHashArea(h) !== null)).toBe(true);
  });

  it('design deep links are not swallowed by reserved segments', () => {
    expect(resolveHashArea('#/design/cmmn/loan%20case')).toEqual({
      area: 'design', hash: '#/design/cmmn/loan%20case', badLink: false,
    });
    // parseDesignHash từ chối bản thiếu key; khu vực vẫn là Design home.
    expect(resolveHashArea('#/design/cmmn'))
      .toEqual({ area: 'design', hash: '#/design/cmmn', badLink: false });
    expect(resolveHashArea('#/design'))
      .toEqual({ area: 'design', hash: '#/design', badLink: false });
  });

  it('corrects broken task links and leaves valid urls untouched', () => {
    expect(resolveHashArea('#/tasks/nope')).toEqual(
      { area: 'work', hash: '#/tasks/open', badLink: true });
    expect(resolveHashArea('#/tasks/mine')?.badLink).toBe(false);
    expect(resolveHashArea('#/loan/dashboard')?.hash).toBe('#/loan/dashboard');
  });

  it('empty or unknown hash is no route so the shell keeps its area', () => {
    expect(resolveHashArea('')).toBeNull();
    expect(resolveHashArea('#')).toBeNull();
    expect(resolveHashArea('#/')).toBeNull();
    expect(resolveHashArea('#/api/health')).toBeNull();
  });
});

describe('workspace app menu logic', () => {
  it('sorts apps and pages by order', () => {
    const sorted = sortApps([
      app('zeta', 20, [['b', 20], ['a', 10]]),
      app('alpha', 10, [['only', 10]]),
    ]);
    expect(sorted.map((a) => a.urlSegment)).toEqual(['alpha', 'zeta']);
    expect(sorted[1].pages.map((p) => p.urlSegment)).toEqual(['a', 'b']);
    expect(firstPage(sorted[1])?.urlSegment).toBe('a');
  });

  it('labels by locale and marks selection', () => {
    const page = app('loan', 10, [['dashboard', 10]]).pages[0];
    expect(pageLabel(page, 'vi')).toBe('Trang dashboard');
    expect(pageLabel(page, 'en')).toBe('Page dashboard');
    expect(isSelected({ appUrl: 'loan', pageUrl: 'dashboard' }, 'loan', 'dashboard'))
      .toBe(true);
    expect(isSelected(null, 'loan', 'dashboard')).toBe(false);
  });

  it('homepage kept while app accessible, even if page hidden from menu', () => {
    const apps = [app('loan', 10, [['dashboard', 10]])];
    expect(homepageHash({ apps, favorites: [], homepage: { appUrl: 'loan', pageUrl: 'dashboard' } }))
      .toBe('#/loan/dashboard');
    // Page hidden không còn trong menu list nhưng homepage vẫn mở được.
    expect(homepageHash({ apps, favorites: [], homepage: { appUrl: 'loan', pageUrl: 'hidden-page' } }))
      .toBe('#/loan/hidden-page');
    expect(homepageHash({ apps, favorites: [], homepage: { appUrl: 'gone', pageUrl: 'dashboard' } }))
      .toBeNull();
    expect(homepageHash({ apps, favorites: [] })).toBeNull();
  });

  it('falls back to first visible page when route loses access', () => {
    const apps = [app('loan', 10, [['dashboard', 10], ['queue', 20]])];
    expect(fallbackPageHash({ apps, favorites: [] },
      { appUrl: 'loan', pageUrl: 'revoked' })).toBe('#/loan/dashboard');
    // Route đang là page đầu tiên mà vẫn lỗi: không tự vòng lặp.
    expect(fallbackPageHash({ apps, favorites: [] },
      { appUrl: 'loan', pageUrl: 'dashboard' })).toBeNull();
    // App không còn thấy: trung tính, không đoán đích.
    expect(fallbackPageHash({ apps, favorites: [] },
      { appUrl: 'gone', pageUrl: 'dashboard' })).toBeNull();
    const hiddenOnly = [app('x', 10, [['an', 10]])];
    hiddenOnly[0].pages[0].hidden = true;
    expect(fallbackPageHash({ apps: hiddenOnly, favorites: [] },
      { appUrl: 'x', pageUrl: 'revoked' })).toBeNull();
  });

  it('slugifies page keys', () => {
    expect(slugify('operationsDashboard')).toBe('operations-dashboard');
    expect(slugify('slaDefinitionsPage')).toBe('sla-definitions-page');
  });
});

describe('workspace app theme', () => {
  it('resolves preset themes and falls back for legacy/unknown values', () => {
    expect(workspaceTheme('green').accent).toBe('#389e0d');
    expect(workspaceTheme('dark').menuBg).toBe('#141414');
    expect(workspaceTheme('dark').text).toBe('#f5f5f5');
    expect(workspaceTheme('light').name).toBe('light');
    expect(workspaceTheme('whatever').name).toBe('default');
    expect(workspaceTheme(undefined).name).toBe('default');
  });
});


describe('workspace app layout', () => {
  it('normalizes preset/width and defaults legacy config', () => {
    expect(normalizeWorkspaceLayout(undefined))
      .toEqual(DEFAULT_WORKSPACE_LAYOUT);
    const legacy = normalizeWorkspaceLayout({
      preset: 'top', sidebarWidth: 999, defaultCollapsed: true,
      showTitle: false, showSearch: true,
    });
    expect(legacy).toMatchObject({
      preset: 'top', sidebarWidth: 420, defaultCollapsed: true,
      showTitle: false, showSearch: true, appKind: 'hybrid',
      landingPageUrl: null,
      navigation: { showInbox: true, showFavorites: true },
    });
    // Header mặc định: bật, showAppName kế thừa showTitle cũ.
    expect(legacy.header).toEqual({
      enabled: true, showAppName: false, showPageTitle: true, showUser: true,
    });
  });

  it('filters visible menu by app/page without diacritics', () => {
    const apps = [app('loan', 10, [['dashboard', 10], ['queue', 20]])];
    expect(filterWorkspaceApps(apps, 'trang dashboard', 'vi')[0].pages)
      .toHaveLength(1);
    expect(filterWorkspaceApps(apps, 'khong-co', 'vi')).toEqual([]);
  });
});

describe('application shell (appKind/header/navigation/landing)', () => {
  it('applies ERP/Case/Hybrid presets without losing other settings', () => {
    const base = {
      ...DEFAULT_WORKSPACE_LAYOUT, sidebarWidth: 280,
      landingPageUrl: 'don-hang',
    };
    const erp = applyAppKindPreset(base, 'erp');
    expect(erp).toMatchObject({
      appKind: 'erp', preset: 'left', sidebarWidth: 280,
      landingPageUrl: 'don-hang',
      navigation: { showInbox: false, showFavorites: true },
    });
    expect(erp.header.enabled).toBe(true);
    const caseApp = applyAppKindPreset(erp, 'case');
    expect(caseApp).toMatchObject({
      appKind: 'case', preset: 'left',
      navigation: { showInbox: true, showFavorites: true },
    });
    const hybrid = applyAppKindPreset(
      { ...erp, navigation: { showInbox: false, showFavorites: false } },
      'hybrid');
    expect(hybrid.navigation).toEqual({ showInbox: true, showFavorites: true });
  });

  it('groups pages by menuGroup in appearance order, hiding hidden', () => {
    const base = app('erp', 10, [
      ['don-mua', 10], ['nha-cc', 20], ['ton-kho', 30], ['bi-mat', 40],
      ['tong-quan', 5],
    ]);
    base.pages[0].menuGroup = { vi: 'Mua hàng', en: 'Purchasing' };
    base.pages[1].menuGroup = { vi: 'Mua hàng', en: 'Purchasing' };
    base.pages[2].menuGroup = { vi: 'Kho', en: 'Warehouse' };
    base.pages[3].hidden = true;
    base.pages[3].menuGroup = { vi: 'Kho', en: 'Warehouse' };
    const groups = groupPages(base.pages, 'vi');
    expect(groups.map((g) => g.group)).toEqual([null, 'Mua hàng', 'Kho']);
    expect(groups[1].pages.map((p) => p.urlSegment))
      .toEqual(['don-mua', 'nha-cc']);
    expect(groups.flatMap((g) => g.pages.map((p) => p.urlSegment)))
      .not.toContain('bi-mat');
    expect(groupPages(base.pages, 'en')[1].group).toBe('Purchasing');
  });

  it('landing wins over first visible; hidden skipped as first', () => {
    const base = app('erp', 10, [['an', 10], ['hien', 20]]);
    base.pages[0].hidden = true;
    expect(firstVisiblePage(base)?.urlSegment).toBe('hien');
    expect(landingPageUrl(base)).toBe('hien');
    base.layout = { ...base.layout, landingPageUrl: 'an' };
    // Landing trỏ page hidden vẫn dùng (hidden không phải quyền).
    expect(landingPageUrl(base)).toBe('an');
    const empty = app('x', 10, [['an', 10]]);
    empty.pages[0].hidden = true;
    expect(landingPageUrl(empty)).toBeNull();
  });

  it('normalizes legacy page mounts', () => {
    const page = app('a', 10, [['p', 10]]).pages[0];
    expect(normalizePageMount(page)).toMatchObject({
      icon: 'layout', menuGroup: null, hidden: false,
    });
    expect(normalizePageMount({ ...page, icon: 'rocket' }).icon)
      .toBe('layout');
    expect(normalizePageMount({
      ...page, icon: 'bank', menuGroup: { vi: 'Tài chính' }, hidden: true,
    })).toMatchObject({
      icon: 'bank', hidden: true,
      menuGroup: { vi: 'Tài chính', en: 'Tài chính' },
    });
  });

  it('search filter never surfaces hidden pages', () => {
    const base = app('erp', 10, [['don-mua', 10], ['bi-mat', 20]]);
    base.pages[1].hidden = true;
    expect(filterWorkspaceApps([base], '', 'vi')[0].pages
      .map((p) => p.urlSegment)).toEqual(['don-mua']);
    expect(filterWorkspaceApps([base], 'bi-mat', 'vi')).toEqual([]);
  });
});
