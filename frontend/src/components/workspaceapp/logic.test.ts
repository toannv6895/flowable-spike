import { describe, expect, it } from 'vitest';
import {
  filterWorkspaceApps, firstPage, homepageHash, isSelected,
  normalizeWorkspaceLayout, pageHash, pageLabel, parsePageHash,
  slugify, sortApps, workspaceTheme,
} from './logic';
import { WorkspaceAppSummary } from './api';

const app = (urlSegment: string, order: number, pages: [string, number][]):
  WorkspaceAppSummary => ({
  appKey: urlSegment,
  appName: urlSegment,
  urlSegment,
  icon: 'appstore',
  theme: 'default',
  layout: { preset: 'left', sidebarWidth: 232, defaultCollapsed: false, showTitle: true, showSearch: false },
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

  it('homepage only when still visible', () => {
    const apps = [app('loan', 10, [['dashboard', 10]])];
    expect(homepageHash({ apps, favorites: [], homepage: { appUrl: 'loan', pageUrl: 'dashboard' } }))
      .toBe('#/loan/dashboard');
    expect(homepageHash({ apps, favorites: [], homepage: { appUrl: 'loan', pageUrl: 'gone' } }))
      .toBeNull();
    expect(homepageHash({ apps, favorites: [] })).toBeNull();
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
    expect(workspaceTheme('light').name).toBe('light');
    expect(workspaceTheme('whatever').name).toBe('default');
    expect(workspaceTheme(undefined).name).toBe('default');
  });
});


describe('workspace app layout', () => {
  it('normalizes preset/width and defaults legacy config', () => {
    expect(normalizeWorkspaceLayout(undefined)).toEqual({
      preset: 'left', sidebarWidth: 232, defaultCollapsed: false,
      showTitle: true, showSearch: false,
    });
    expect(normalizeWorkspaceLayout({
      preset: 'top', sidebarWidth: 999, defaultCollapsed: true,
      showTitle: false, showSearch: true,
    })).toEqual({
      preset: 'top', sidebarWidth: 420, defaultCollapsed: true,
      showTitle: false, showSearch: true,
    });
  });

  it('filters visible menu by app/page without diacritics', () => {
    const apps = [app('loan', 10, [['dashboard', 10], ['queue', 20]])];
    expect(filterWorkspaceApps(apps, 'trang dashboard', 'vi')[0].pages)
      .toHaveLength(1);
    expect(filterWorkspaceApps(apps, 'khong-co', 'vi')).toEqual([]);
  });
});
