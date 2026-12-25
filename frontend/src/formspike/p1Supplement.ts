import {
  FormComponent, Locale, OperationItem, resolveLabel,
} from './schema';

export type {
  MediaAnnotation, MediaItem, MediaViewerConfig, NavigationBarConfig,
  NavigationItem, OperationItem, OperationsPanelConfig, PersonaItem,
  RecordSummaryConfig, SummaryField,
} from './schema';

// P1 bổ sung (own-decision, desktop): 4 type hợp nhất thay vì thêm
// hàng chục palette trùng nhau. navigationBar = breadcrumb/context/
// overflow/filter chips; recordSummary = summary/preview/quick-view/
// related/stakeholders/persona/rating/activity; mediaViewer =
// gallery/annotation/video/spreadsheet; operationsPanel = approval
// timeline/bulk/job/version-compare/duplicate-finder. Logic thuần ở
// đây để unit test + backend validator cùng một hợp đồng.

export const P1_SUPPLEMENT_TYPES = [
  'navigationBar', 'recordSummary', 'mediaViewer', 'operationsPanel',
] as const;
export type P1SupplementType = (typeof P1_SUPPLEMENT_TYPES)[number];

export function isP1SupplementType(type: string): type is P1SupplementType {
  return (P1_SUPPLEMENT_TYPES as readonly string[]).includes(type);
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
    case 'recordSummary': return value === undefined || value === null;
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
  return problems;
}
