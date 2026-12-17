import { Locale, resolveLabel } from '../../formspike/schema';
import {
  WorkspaceAppList, WorkspaceAppPageMount, WorkspaceAppRef, WorkspaceAppSummary,
} from './api';

// Pure Workspace App menu/route logic (unit-tested): hash routing
// #/<appUrl>/<pageUrl>, menu ordering, labels, homepage target.

export const WORK_HASH = '#/work';

export function pageHash(appUrl: string, pageUrl: string): string {
  return `#/${encodeURIComponent(appUrl)}/${encodeURIComponent(pageUrl)}`;
}

/** Parses #/<appUrl>/<pageUrl>; #/work and anything else is the inbox. */
export function parsePageHash(hash: string): WorkspaceAppRef | null {
  const match = /^#\/([^/]+)\/([^/]+)$/.exec(hash ?? '');
  if (!match) {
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

/** First visible page of an app (what clicking the app opens). */
export function firstPage(app: WorkspaceAppSummary): WorkspaceAppPageMount | null {
  return sortPages(app.pages)[0] ?? null;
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
  const visible = list.apps.some((app) => app.urlSegment === homepage.appUrl
    && app.pages.some((page) => page.urlSegment === homepage.pageUrl));
  return visible ? pageHash(homepage.appUrl, homepage.pageUrl) : null;
}

/** camelCase key -> kebab-case url segment suggestion (mirrors backend). */
export function slugify(key: string): string {
  const slug = key.replace(/([a-z0-9])([A-Z])/g, '$1-$2')
    .toLowerCase().replace(/[^a-z0-9-]/g, '-')
    .replace(/-+/g, '-').replace(/^-|-$/g, '');
  return slug || 'page';
}
