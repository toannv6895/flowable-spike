import {
  FormComponent, Locale, OperationItem, resolveLabel,
} from './schema';

export type {
  BadgeTone,
  CommandAction, CommandBarConfig, CommandItem, MediaAnnotation,
  MediaItem, MediaViewerConfig, NavigationBarConfig, NavigationItem,
  OperationItem, OperationsPanelConfig, PersonaItem, RecordSummaryConfig,
  SidePanelConfig, SummaryField,
} from './schema';
import type { BadgeTone, CommandItem, NavigationItem } from './schema';

// P1 bổ sung (own-decision, desktop): 4 type hợp nhất thay vì thêm
// hàng chục palette trùng nhau. navigationBar = breadcrumb/context/
// overflow/filter chips; recordSummary = summary/preview/quick-view/
// related/stakeholders/persona/rating/activity; mediaViewer =
// gallery/annotation/video/spreadsheet; operationsPanel = approval
// timeline/bulk/job/version-compare/duplicate-finder. Logic thuần ở
// đây để unit test + backend validator cùng một hợp đồng.

export const P1_SUPPLEMENT_TYPES = [
  'navigationBar', 'recordSummary', 'mediaViewer', 'operationsPanel',
  'commandBar', 'sidePanel',
] as const;
export type P1SupplementType = (typeof P1_SUPPLEMENT_TYPES)[number];

export function isP1SupplementType(type: string): type is P1SupplementType {
  return (P1_SUPPLEMENT_TYPES as readonly string[]).includes(type);
}

export const BADGE_TONES: readonly BadgeTone[] = [
  'neutral', 'primary', 'success', 'warning', 'danger',
];

/** Tông badge hiệu lực: khai rõ thắng; chưa khai thì trung tính,
 *  chỉ mục danger mới đỏ (số đếm thường không phải cảnh báo). */
export function resolveBadgeTone(
  item: { badgeTone?: BadgeTone; danger?: boolean },
): BadgeTone {
  return item.badgeTone && BADGE_TONES.includes(item.badgeTone)
    ? item.badgeTone : item.danger ? 'danger' : 'neutral';
}

export function badgeToneColor(tone: BadgeTone): string {
  switch (tone) {
    case 'primary': return 'var(--ds-primary, #0e7490)';
    case 'success': return 'var(--ds-success, #15803d)';
    case 'warning': return 'var(--ds-warning, #b45309)';
    case 'danger': return 'var(--ds-danger, #dc2626)';
    default: return 'var(--ds-text-muted, #64748b)';
  }
}

const ID_RE = /^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$/;
const KEY_RE = /^[A-Za-z][A-Za-z0-9_.-]{0,63}$/;

export function isSafeInternalHref(href: unknown): boolean {
  return typeof href === 'string'
    && (href === '' || /^#\/[A-Za-z0-9/_?&=%.,:;-]*$/.test(href));
}

export function isSafeMediaSrc(src: unknown): boolean {
  return typeof src === 'string' && src.length <= 2_000_000 && (
    /^data:(image\/(png|jpeg|gif|webp|svg\+xml)|video\/(mp4|webm));base64,[A-Za-z0-9+/=]+$/.test(src)
    || /^\/api\/(files|media|content|attachments)\/[A-Za-z0-9/_?&=%.,:;-]+$/.test(src));
}

function uniqueIds(items: { id: string }[]): boolean {
  return new Set(items.map((i) => i.id)).size === items.length;
}

export function validateNavigationValue(
  component: FormComponent, value: unknown,
): boolean {
  const config = component.navigationBar;
  if (value === undefined || value === null) return true;
  if (!Array.isArray(value) || value.length > 50) return false;
  const allowed = new Set((config?.items ?? [])
    .filter((i) => !i.disabled).map((i) => i.id));
  if (!value.every((v) => typeof v === 'string' && allowed.has(v))) {
    return false;
  }
  if (new Set(value).size !== value.length) return false;
  return config?.multiSelect === true || value.length <= 1;
}

export function validateMediaValue(
  component: FormComponent, value: unknown,
): boolean {
  if (value === undefined || value === null) return true;
  if (!Array.isArray(value)) return false;
  if (!component.mediaViewer?.allowAnnotate && value.length > 0) {
    return false;
  }
  const max = component.mediaViewer?.maxAnnotations ?? 50;
  if (value.length > Math.min(200, Math.max(0, max))) return false;
  const mediaIds = new Set((component.mediaViewer?.items ?? [])
    .map((i) => i.id));
  return value.every((raw) => {
    if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return false;
    const a = raw as Record<string, unknown>;
    const keys = Object.keys(a);
    if (!keys.every((k) => ['id', 'mediaId', 'x', 'y', 'text']
      .includes(k))) return false;
    return typeof a.id === 'string' && ID_RE.test(a.id)
      && typeof a.mediaId === 'string' && mediaIds.has(a.mediaId)
      && typeof a.x === 'number' && a.x >= 0 && a.x <= 100
      && typeof a.y === 'number' && a.y >= 0 && a.y <= 100
      && typeof a.text === 'string' && a.text.trim().length > 0
      && a.text.length <= 500;
  }) && uniqueIds(value as { id: string }[]);
}

export function validateOperationsValue(
  component: FormComponent, value: unknown,
): boolean {
  if (value === undefined || value === null) return true;
  if (!Array.isArray(value) || value.length > 200) return false;
  const cfg = component.operationsPanel;
  if ((!cfg?.selectable || cfg.mode === 'approval'
    || cfg.mode === 'versions') && value.length > 0) return false;
  const allowed = new Set((component.operationsPanel?.items ?? [])
    .map((i) => i.id));
  return value.every((v) => typeof v === 'string' && allowed.has(v))
    && new Set(value).size === value.length;
}

export function validateP1SupplementValue(
  component: FormComponent, value: unknown,
): boolean {
  switch (component.type) {
    case 'navigationBar': return validateNavigationValue(component, value);
    case 'mediaViewer': return validateMediaValue(component, value);
    case 'operationsPanel': return validateOperationsValue(component, value);
    case 'recordSummary':
    case 'commandBar':
    case 'sidePanel': return value === undefined || value === null;
    default: return true;
  }
}

/** Gom mục tràn: giữ mục đầu + cuối (breadcrumb) hoặc đầu (menu). */
export function splitOverflow<T>(
  items: T[], maxVisible: number, keepLast = false,
): { visible: T[]; overflow: T[] } {
  const max = Math.max(1, Math.min(20, maxVisible || 5));
  if (items.length <= max) return { visible: items, overflow: [] };
  if (keepLast && max >= 2) {
    return {
      visible: [...items.slice(0, max - 1), items[items.length - 1]],
      overflow: items.slice(max - 1, -1),
    };
  }
  return { visible: items.slice(0, max), overflow: items.slice(max) };
}

/** Ẩn mục không quyền; parent chỉ còn khi còn child nhìn thấy. */
export function visibleNavigationItems(
  items: NavigationItem[], userGroups: string[] = [],
): NavigationItem[] {
  return items.flatMap((item) => {
    if (item.permissionGroups?.length
      && !item.permissionGroups.some((g) => userGroups.includes(g))) {
      return [];
    }
    const children = item.children
      ? visibleNavigationItems(item.children, userGroups) : undefined;
    if (item.children?.length && !children?.length && !item.href) return [];
    return [{ ...item, children }];
  });
}

export function visibleCommandItems(
  items: CommandItem[], userGroups: string[] = [],
): CommandItem[] {
  return items.flatMap((item) => {
    if (item.permissionGroups?.length
      && !item.permissionGroups.some((g) => userGroups.includes(g))) {
      return [];
    }
    const children = item.children
      ? visibleCommandItems(item.children, userGroups) : undefined;
    if ((item.kind === 'menu' || item.children?.length)
      && !children?.length) return [];
    return [{ ...item, children }];
  });
}

/** Overflow xác định: priority cao + primary/search giữ trước, thứ tự gốc ổn định. */
export function splitCommandOverflow(
  items: CommandItem[], maxVisible: number,
): { visible: CommandItem[]; overflow: CommandItem[] } {
  const max = Math.max(1, Math.min(20, maxVisible || 6));
  if (items.length <= max) return { visible: items, overflow: [] };
  const ranked = items.map((item, index) => ({
    item, index,
    score: (item.primary ? 1000 : 0)
      + (item.kind === 'search' ? 500 : 0)
      + (item.priority ?? 0),
  })).sort((a, b) => b.score - a.score || a.index - b.index);
  const keep = new Set(ranked.slice(0, max).map((r) => r.item.id));
  return {
    visible: items.filter((i) => keep.has(i.id)),
    overflow: items.filter((i) => !keep.has(i.id)),
  };
}

export function initialsOf(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (!parts.length) return '?';
  return (parts[0][0] + (parts.length > 1 ? parts[parts.length - 1][0] : ''))
    .toUpperCase();
}

/** Nhóm trùng theo fingerprint chuẩn hoá; chỉ nhóm >=2. */
export function duplicateGroups(
  items: OperationItem[],
): { fingerprint: string; items: OperationItem[] }[] {
  const by = new Map<string, OperationItem[]>();
  for (const item of items) {
    const fp = (item.fingerprint ?? '').trim().toLowerCase()
      .normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/đ/g, 'd')
      .replace(/\s+/g, ' ');
    if (!fp) continue;
    by.set(fp, [...(by.get(fp) ?? []), item]);
  }
  return [...by.entries()].filter(([, group]) => group.length >= 2)
    .map(([fingerprint, group]) => ({ fingerprint, items: group }));
}

/** So hai phiên bản theo nhãn/trạng thái/chi tiết (version compare). */
export function versionDiff(
  a: OperationItem | undefined, b: OperationItem | undefined,
  locale: Locale,
): { field: string; before: string; after: string }[] {
  const rows: { field: string; before: string; after: string }[] = [];
  const names = locale === 'vi'
    ? { version: 'Phiên bản', status: 'Trạng thái', label: 'Tên',
      detail: 'Chi tiết' }
    : { version: 'Version', status: 'Status', label: 'Name',
      detail: 'Detail' };
  const statusName = (v?: string) => {
    const map: Record<string, [string, string]> = {
      pending: ['Chờ', 'Pending'], running: ['Đang chạy', 'Running'],
      done: ['Hoàn thành', 'Done'], failed: ['Thất bại', 'Failed'],
      approved: ['Đã duyệt', 'Approved'],
      rejected: ['Từ chối', 'Rejected'],
    };
    return v && map[v] ? map[v][locale === 'vi' ? 0 : 1] : (v ?? '');
  };
  const pairs: [string, string, string][] = [
    [names.version, a?.version ?? '', b?.version ?? ''],
    [names.status, statusName(a?.status), statusName(b?.status)],
    [names.label, a ? resolveLabel(a.label, locale) : '',
      b ? resolveLabel(b.label, locale) : ''],
    [names.detail, a?.detail ? resolveLabel(a.detail, locale) : '',
      b?.detail ? resolveLabel(b.detail, locale) : ''],
  ];
  for (const [field, before, after] of pairs) {
    if (before !== after) rows.push({ field, before, after });
  }
  return rows;
}

export function configProblems(component: FormComponent): string[] {
  const problems: string[] = [];
  const checkItems = (
    items: { id: string }[] | undefined, max: number, name: string,
  ) => {
    if (!items) return;
    if (items.length > max) problems.push(`${name} too many`);
    if (!uniqueIds(items)) problems.push(`${name} duplicate id`);
    if (items.some((i) => !ID_RE.test(i.id))) {
      problems.push(`${name} invalid id`);
    }
  };
  if (component.type === 'navigationBar') {
    const c = component.navigationBar;
    checkItems(c?.items, 100, 'navigationBar');
    if (c?.items?.some((i) => i.href !== undefined
      && !isSafeInternalHref(i.href))) problems.push('navigationBar href');
    const badTone = (items: NavigationItem[] | undefined): boolean =>
      (items ?? []).some((i) => (i.badgeTone !== undefined
        && !BADGE_TONES.includes(i.badgeTone)) || badTone(i.children));
    if (badTone(c?.items)) problems.push('navigationBar badgeTone');
  }
  if (component.type === 'recordSummary') {
    const c = component.recordSummary;
    checkItems(c?.people, 100, 'recordSummary.people');
    checkItems(c?.related, 100, 'recordSummary.related');
    checkItems(c?.activity, 200, 'recordSummary.activity');
    if (c?.sourceTypeKey && !KEY_RE.test(c.sourceTypeKey)) {
      problems.push('recordSummary sourceTypeKey');
    }
    if (c?.rating !== undefined && (c.rating < 0 || c.rating > 5)) {
      problems.push('recordSummary rating');
    }
  }
  if (component.type === 'mediaViewer') {
    const c = component.mediaViewer;
    checkItems(c?.items, 100, 'mediaViewer');
    if (c?.items?.some((i) => i.src !== undefined
      && !isSafeMediaSrc(i.src))) problems.push('mediaViewer src');
    if (c?.items?.some((i) => (i.rows?.length ?? 0) > 200
      || i.rows?.some((r) => r.length > 30
        || r.some((cell) => cell.length > 500)))) {
      problems.push('mediaViewer rows');
    }
  }
  if (component.type === 'operationsPanel') {
    checkItems(component.operationsPanel?.items, 500, 'operationsPanel');
  }
  if (component.type === 'commandBar') {
    const items = component.commandBar?.items ?? [];
    checkItems(items, 100, 'commandBar');
    const walk = (list: CommandItem[], depth: number) => {
      if (depth > 2) problems.push('commandBar depth');
      for (const item of list) {
        if (item.action?.kind === 'navigate'
          && !isSafeInternalHref(item.action.href)) {
          problems.push('commandBar href');
        }
        if (item.action?.kind === 'customEvent'
          && !KEY_RE.test(item.action.eventName ?? '')) {
          problems.push('commandBar eventName');
        }
        if (item.badgeTone !== undefined
          && !BADGE_TONES.includes(item.badgeTone)) {
          problems.push('commandBar badgeTone');
        }
        if (item.children) walk(item.children, depth + 1);
      }
    };
    walk(items, 1);
    if (items.filter((i) => i.primary).length > 1) {
      problems.push('commandBar primary');
    }
  }
  if (component.type === 'sidePanel') {
    const width = component.sidePanel?.width;
    if (width !== undefined && (width < 180 || width > 520)) {
      problems.push('sidePanel width');
    }
    if (component.components?.some((c) => c.type === 'sidePanel')) {
      problems.push('sidePanel nested');
    }
  }
  return problems;
}
