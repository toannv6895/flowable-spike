import { t as tr } from '../i18n';
import { isRecord } from '../formspike/normalize';
import { Locale, resolveLabel } from '../formspike/schema';
import type { WorkspaceAppSummary } from './workspaceapp/api';

// Create New catalog logic: deployed case/process definitions from
// GET /api/work/definitions plus openable Workspace App pages, one
// searchable list. Pure functions so the merge/filter is unit-tested
// without rendering the modal.

export type CreateKind = 'case' | 'process' | 'app';
export type CreateFilter = 'all' | CreateKind;

export interface CreateItem {
  id: string;
  kind: CreateKind;
  name: string;
  /** Definition key (case/process); not shown as a label in the UI. */
  key?: string;
  version?: number;
  hasStartForm?: boolean;
  /** Workspace App route parts (kind 'app'). */
  appUrl?: string;
  pageUrl?: string;
  /** Secondary line: app name for app pages, kind label otherwise. */
  subtitle: string;
}

const KIND_LABEL: Record<CreateKind, string> = {
  get case() { return tr('work.kindCase'); },
  get process() { return tr('work.kindProcess'); },
  get app() { return tr('work.kindAppPage'); },
};

/** Badge loại hiện trên mọi mục Create New (wave1 ui-7). */
export function createKindLabel(kind: CreateKind): string {
  return KIND_LABEL[kind];
}

/** Hệ quả khi bấm: tạo instance mới hay mở trang ứng dụng. */
function consequenceLabel(kind: CreateKind): string {
  return kind === 'case' ? tr('work.createStartsCase')
    : kind === 'process' ? tr('work.createStartsProcess')
    : tr('work.createOpensPage');
}

/** GET /api/work/definitions: {items:[{kind,key,name,version,hasStartForm}]}. */
export function normalizeDefinitions(payload: unknown): CreateItem[] {
  const items = Array.isArray(payload)
    ? payload
    : isRecord(payload) && Array.isArray(payload.items)
      ? payload.items
      : [];
  return items.filter(isRecord).flatMap((item) => {
    const kind = item.kind === 'case' || item.kind === 'process'
      ? item.kind : null;
    const key = typeof item.key === 'string' && item.key ? item.key : null;
    if (!kind || !key) return [];
    const name = typeof item.name === 'string' && item.name ? item.name : key;
    return [{
      id: `${kind}:${key}`,
      kind,
      name,
      key,
      version: typeof item.version === 'number' ? item.version : undefined,
      hasStartForm: item.hasStartForm === true,
      subtitle: consequenceLabel(kind),
    }];
  });
}

/** One row per openable Workspace App page. */
export function appCreateItems(
  apps: WorkspaceAppSummary[], locale: Locale,
): CreateItem[] {
  return apps.flatMap((app) => app.pages.map((page) => ({
    id: `app:${app.urlSegment}/${page.urlSegment}`,
    kind: 'app' as const,
    name: resolveLabel(page.label, locale) || app.appName,
    appUrl: app.urlSegment,
    pageUrl: page.urlSegment,
    subtitle: `${app.appName} · ${consequenceLabel('app')}`,
  })));
}

export function buildCreateItems(
  definitions: CreateItem[], apps: WorkspaceAppSummary[], locale: Locale,
): CreateItem[] {
  return [...definitions, ...appCreateItems(apps, locale)]
    .sort((a, b) => a.name.localeCompare(b.name, locale)
      || a.kind.localeCompare(b.kind));
}

export function filterCreateItems(
  items: CreateItem[], query: string, filter: CreateFilter,
): CreateItem[] {
  const needle = query.trim().toLowerCase();
  return items.filter((item) =>
    (filter === 'all' || item.kind === filter)
    && (!needle
      || `${item.name} ${item.subtitle} ${item.key ?? ''}`
        .toLowerCase().includes(needle)));
}
