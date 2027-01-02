import type { GridRow } from './gridEnterprise';
import {
  applyOperatorFilters, matchOperator, multiSortRowIndexes,
  type FilterOperator, type OperatorFilter,
} from './gridEnterprise2';
export type { FilterOperator, OperatorFilter };

// Logic thuần cho GridControl production view (R117): ảo hoá cửa sổ
// cuộn, lọc text, sắp xếp, nhóm, thứ tự/ghim/độ rộng cột, mật độ.
// Không render/fetch. Học từ: AG Grid (row virtualization + pinned
// columns + column menu), DevExpress/Telerik (group header + subtotal,
// filter row gọn), Budibase/Appsmith/Retool (toolbar một hàng, density
// toggle, sort/filter là view — không đổi thứ tự dữ liệu gốc).
// Nguyên tắc: sort/filter/group chỉ là VIEW; rows gốc không bị sắp
// lại nên edit/lookup/total/undo giữ nguyên chỉ số dòng gốc. Mọi thao
// tác vùng chọn chạy trên mảng hiển thị rồi map ngược về dòng gốc
// bằng mergeDisplayRows.

export type GridDensity = 'compact' | 'comfortable';
export type SortDirection = 'asc' | 'desc';

export interface GridSort { key: string; direction: SortDirection }

/** Lọc theo cột kiểu Excel/DevExpress: text chứa, danh sách giá trị,
 *  hoặc màu trạng thái dòng (zebra chẵn/lẻ, đã sửa, được chọn). */
export type GridColumnColorFilter = 'odd' | 'even' | 'dirty' | 'selected';
export interface GridColumnFilter {
  text?: string;
  values?: string[];
  color?: GridColumnColorFilter;
  /** R130 lọc theo toán tử kiểu Syncfusion/DevExpress (between/gt/…). */
  operator?: FilterOperator;
  value2?: string;
}
export type GridColumnFilters = Record<string, GridColumnFilter>;

export function distinctColumnValues(
  rows: readonly GridRow[], key: string, limit = 50,
): string[] {
  const seen = new Set<string>();
  for (const row of rows) {
    const raw = row[key];
    seen.add(raw === null || raw === undefined ? '' : String(raw));
    if (seen.size >= limit) break;
  }
  return [...seen].sort((a, b) => a.localeCompare(b, 'vi', { numeric: true }));
}

export function applyColumnFilters(
  rows: readonly GridRow[],
  indexes: readonly number[],
  filters: GridColumnFilters | undefined,
  context: { dirtyRows?: ReadonlySet<number>; selectedRows?: ReadonlySet<number> } = {},
): number[] {
  const entries = Object.entries(filters ?? {}).filter(([, f]) =>
    f && (f.text?.trim() || f.values?.length || f.color
      || f.operator === 'isEmpty' || f.operator === 'isNotEmpty'));
  if (!entries.length) return [...indexes];
  return indexes.filter((index) => entries.every(([key, f]) => {
    const raw = rows[index][key];
    const value = raw === null || raw === undefined ? '' : String(raw);
    if (f.operator) {
      if (!matchOperator(raw, {
        key, operator: f.operator,
        value: f.text?.trim(), value2: f.value2?.trim(),
      })) return false;
    } else if (f.text?.trim()
      && !foldText(value).includes(foldText(f.text.trim()))) return false;
    if (f.values?.length && !f.values.includes(value)) return false;
    if (f.color === 'odd' && index % 2 !== 0) return false;
    if (f.color === 'even' && index % 2 !== 1) return false;
    if (f.color === 'dirty' && !context.dirtyRows?.has(index)) return false;
    if (f.color === 'selected' && !context.selectedRows?.has(index)) return false;
    return true;
  }));
}

export const VIRTUALIZE_THRESHOLD = 50;
export const DENSITY_ROW_HEIGHT: Record<GridDensity, number> = {
  compact: 34,
  comfortable: 44,
};
export const MIN_COLUMN_WIDTH = 64;
export const MAX_COLUMN_WIDTH = 560;
export const DEFAULT_COLUMN_WIDTH = 160;

export interface VirtualWindow {
  virtualized: boolean;
  start: number;
  end: number;
  topPad: number;
  bottomPad: number;
}

/** Cửa sổ dòng render theo vị trí cuộn; chỉ ảo hoá khi >50 dòng để
 *  lưới nhỏ giữ nguyên DOM (focus/lookup không đổi). Overscan tránh
 *  khoảng trắng khi cuộn nhanh. */
export function computeVirtualWindow(options: {
  scrollTop: number;
  viewportHeight: number;
  rowHeight: number;
  itemCount: number;
  overscan?: number;
  threshold?: number;
}): VirtualWindow {
  const {
    scrollTop, viewportHeight, rowHeight, itemCount,
  } = options;
  const overscan = options.overscan ?? 8;
  const threshold = options.threshold ?? VIRTUALIZE_THRESHOLD;
  if (itemCount <= threshold || rowHeight <= 0) {
    return {
      virtualized: false, start: 0, end: itemCount, topPad: 0, bottomPad: 0,
    };
  }
  const first = Math.floor(Math.max(0, scrollTop) / rowHeight);
  const visible = Math.ceil(Math.max(rowHeight, viewportHeight) / rowHeight);
  const start = Math.max(0, Math.min(first - overscan, itemCount));
  const end = Math.max(start, Math.min(itemCount, first + visible + overscan));
  return {
    virtualized: true,
    start,
    end,
    topPad: start * rowHeight,
    bottomPad: (itemCount - end) * rowHeight,
  };
}

export function clampColumnWidth(width: number): number {
  if (!Number.isFinite(width)) return DEFAULT_COLUMN_WIDTH;
  return Math.round(Math.min(MAX_COLUMN_WIDTH, Math.max(MIN_COLUMN_WIDTH, width)));
}

/** Kéo-thả đổi thứ tự cột: trả mảng khoá mới, không sửa mảng gốc. */
export function moveColumnKey(
  order: readonly string[], fromKey: string, toKey: string,
): string[] {
  const from = order.indexOf(fromKey);
  const to = order.indexOf(toKey);
  if (from < 0 || to < 0 || from === to) return [...order];
  const next = [...order];
  const [moved] = next.splice(from, 1);
  next.splice(to, 0, moved);
  return next;
}

/** Đồng bộ thứ tự đã lưu với cột hiện tại: bỏ khoá lạ, cột mới vào cuối. */
export function reconcileColumnOrder(
  order: readonly string[], keys: readonly string[],
): string[] {
  const known = new Set(keys);
  const kept = order.filter((key) => known.has(key));
  const missing = keys.filter((key) => !kept.includes(key));
  return [...kept, ...missing];
}

/** Cột ghim trái luôn đứng đầu (theo thứ tự trong order), còn lại giữ
 *  nguyên thứ tự người dùng kéo. */
export function orderWithPins(
  order: readonly string[], pinned: ReadonlySet<string>,
): string[] {
  return [
    ...order.filter((key) => pinned.has(key)),
    ...order.filter((key) => !pinned.has(key)),
  ];
}

function foldText(value: unknown): string {
  if (value === null || value === undefined) return '';
  const text = value instanceof Date
    ? value.toISOString() : String(value);
  return text.normalize('NFD').replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd').replace(/Đ/g, 'D').toLowerCase();
}

/** Lọc text không dấu trên mọi cột hiển thị; trả chỉ số dòng gốc. */
export function filterRowIndexes(
  rows: readonly GridRow[], keys: readonly string[], text: string,
): number[] {
  const needle = foldText(text.trim());
  const all = rows.map((_, index) => index);
  if (!needle) return all;
  return all.filter((index) => keys.some(
    (key) => foldText(rows[index][key]).includes(needle)));
}

function compareValues(a: unknown, b: unknown): number {
  const aEmpty = a === null || a === undefined || a === '';
  const bEmpty = b === null || b === undefined || b === '';
  if (aEmpty && bEmpty) return 0;
  if (aEmpty) return 1; // rỗng luôn cuối, cả asc lẫn desc (caller đảo dấu trừ rỗng)
  if (bEmpty) return -1;
  const aNum = typeof a === 'number' ? a : Number(String(a).replace(/,/g, ''));
  const bNum = typeof b === 'number' ? b : Number(String(b).replace(/,/g, ''));
  const numeric = (typeof a === 'number' || /^-?[\d.,]+$/.test(String(a).trim()))
    && (typeof b === 'number' || /^-?[\d.,]+$/.test(String(b).trim()))
    && Number.isFinite(aNum) && Number.isFinite(bNum);
  if (numeric) return aNum - bNum;
  return String(a).localeCompare(String(b), 'vi', { numeric: true });
}

/** Sắp xếp ổn định trên chỉ số dòng gốc; không đổi mảng rows. */
export function sortRowIndexes(
  rows: readonly GridRow[], indexes: readonly number[], sort: GridSort | null,
): number[] {
  if (!sort) return [...indexes];
  const sign = sort.direction === 'desc' ? -1 : 1;
  return [...indexes].sort((a, b) => {
    const av = rows[a][sort.key];
    const bv = rows[b][sort.key];
    const aEmpty = av === null || av === undefined || av === '';
    const bEmpty = bv === null || bv === undefined || bv === '';
    if (aEmpty || bEmpty) return compareValues(av, bv);
    return sign * compareValues(av, bv) || a - b;
  });
}

export interface GridGroup {
  value: string;
  label: string;
  indexes: number[];
}

export type GridViewItem =
  | { type: 'row'; index: number; displayIndex: number }
  | { type: 'group'; group: GridGroup };

/** Pipeline view: filter -> sort -> group. displayIndex là vị trí
 *  dòng trong view (dùng cho range/keyboard), index là dòng gốc
 *  (dùng cho edit/total/undo). */
export function buildGridView(options: {
  rows: readonly GridRow[];
  keys: readonly string[];
  filterText?: string;
  columnFilters?: GridColumnFilters;
  dirtyRows?: ReadonlySet<number>;
  selectedRows?: ReadonlySet<number>;
  sort?: GridSort | null;
  /** R130 multi-sort (Shift+bấm header) + lọc toán tử enterprise. */
  sorts?: readonly GridSort[];
  operatorFilters?: readonly OperatorFilter[];
  groupKey?: string | null;
  collapsed?: ReadonlySet<string>;
}): { items: GridViewItem[]; visibleIndexes: number[]; groups: GridGroup[] } {
  const filtered = applyColumnFilters(
    options.rows,
    filterRowIndexes(options.rows, options.keys, options.filterText ?? ''),
    options.columnFilters,
    { dirtyRows: options.dirtyRows, selectedRows: options.selectedRows });
  const operated = options.operatorFilters?.length
    ? applyOperatorFilters(options.rows, filtered, options.operatorFilters)
    : filtered;
  const sorted = options.sorts?.length
    ? multiSortRowIndexes(options.rows, operated, options.sorts)
    : sortRowIndexes(options.rows, operated, options.sort ?? null);
  if (!options.groupKey) {
    return {
      visibleIndexes: sorted,
      groups: [],
      items: sorted.map((index, displayIndex) => ({
        type: 'row' as const, index, displayIndex,
      })),
    };
  }
  const groupKey = options.groupKey;
  const byValue = new Map<string, GridGroup>();
  for (const index of sorted) {
    const raw = options.rows[index][groupKey];
    const value = raw === null || raw === undefined || raw === ''
      ? '' : String(raw);
    let group = byValue.get(value);
    if (!group) {
      group = { value, label: value || '—', indexes: [] };
      byValue.set(value, group);
    }
    group.indexes.push(index);
  }
  const groups = [...byValue.values()];
  const items: GridViewItem[] = [];
  const visibleIndexes: number[] = [];
  for (const group of groups) {
    items.push({ type: 'group', group });
    if (options.collapsed?.has(group.value)) continue;
    for (const index of group.indexes) {
      items.push({ type: 'row', index, displayIndex: visibleIndexes.length });
      visibleIndexes.push(index);
    }
  }
  return { items, visibleIndexes, groups };
}

/** Map mảng hiển thị đã biến đổi (copy/cut/fill/paste trên view) về
 *  mảng gốc: dòng hiển thị nhận giá trị mới tại vị trí gốc của nó,
 *  dòng bị lọc ẩn giữ nguyên, dòng thừa (paste vượt view) nối cuối. */
export function mergeDisplayRows<T extends GridRow>(
  rows: readonly T[],
  visibleIndexes: readonly number[],
  transformed: readonly T[],
): T[] {
  const next = rows.map((row) => ({ ...row }));
  visibleIndexes.forEach((originalIndex, displayIndex) => {
    if (displayIndex < transformed.length) {
      next[originalIndex] = { ...transformed[displayIndex] };
    }
  });
  for (let i = visibleIndexes.length; i < transformed.length; i += 1) {
    next.push({ ...transformed[i] });
  }
  return next;
}

export function ariaSortValue(
  sort: GridSort | null, key: string,
): 'ascending' | 'descending' | 'none' {
  if (!sort || sort.key !== key) return 'none';
  return sort.direction === 'asc' ? 'ascending' : 'descending';
}

/** Chu kỳ bấm tiêu đề cột: chưa sort -> asc -> desc -> bỏ sort. */
export function cycleSort(sort: GridSort | null, key: string): GridSort | null {
  if (!sort || sort.key !== key) return { key, direction: 'asc' };
  if (sort.direction === 'asc') return { key, direction: 'desc' };
  return null;
}
