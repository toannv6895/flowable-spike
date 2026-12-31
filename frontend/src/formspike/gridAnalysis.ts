import type { QueryNode } from './queryBuilder';

/** Logic thuần phân tích/layout DataGrid (2026-12-25): grouping nhiều
 *  cấp + tổng nhóm, Excel header filter checklist, pivot kéo field,
 *  tree grid, layout cột (ghim trái/phải, resize, reorder), selection
 *  qua trang, export đúng view, contract server cho group/pivot/filter.
 *  Renderer antd ở components/elements/GridAnalysis.tsx; schema riêng
 *  là nguồn sự thật, không phụ thuộc engine grid ngoài.
 *
 *  Adopt-vs-build (research 2026-12-25): AG Grid Community MIT có
 *  virtual/pin/resize nhưng grouping/pivot/Excel export thuộc bản
 *  Enterprise trả phí; TanStack Table MIT chỉ headless (vẫn phải tự
 *  viết UI + virtual riêng, trùng state với GridViewState sẵn có);
 *  react-data-grid MIT còn beta 7.0; react-pivottable MIT nhưng cũ,
 *  kéo theo Plotly. antd Table sẵn có đã có fixed/expandable/virtual
 *  nên adopt renderer antd + tự viết logic thuần ở đây (adapter mỏng,
 *  thay renderer không đổi contract). */

export type AnalysisRow = Record<string, unknown>;

export interface AnalysisColumn {
  key: string;
  label: string;
  width?: number;
  align?: 'left' | 'center' | 'right';
  sortable?: boolean;
  /** Cột số: được cộng tổng nhóm / làm measure pivot. */
  numeric?: boolean;
}

export const GRID_ANALYSIS = {
  minColumnWidth: 64,
  maxColumnWidth: 640,
  defaultColumnWidth: 160,
  distinctCap: 200,
  emptyLabel: '(Trống)',
} as const;

export function cellValue(row: AnalysisRow, field: string): unknown {
  return field.split('.').reduce<unknown>(
    (current, part) => (current && typeof current === 'object'
      ? (current as AnalysisRow)[part] : undefined), row);
}

export function numericOf(value: unknown): number | null {
  if (typeof value === 'number') {
    return Number.isFinite(value) ? value : null;
  }
  if (typeof value === 'string' && value.trim() !== '') {
    // L36: stored decimals are canonical strings; stripping
    // every dot parsed "125500000.50" as x100. Single dot =
    // decimal point, comma = vi decimal, multiple dots =
    // vi grouping. Mirror of reportdesigner parseAuthoredNumber.
    const text = value.trim();
    let normalized: string | null = null;
    if (/^-?\d+(\.\d+)?([eE][+-]?\d+)?$/.test(text)) {
      normalized = text;
    } else if (/^-?\d{1,3}(\.\d{3})*,\d+$/.test(text)
        || /^-?\d+,\d+$/.test(text)) {
      normalized = text.replace(/\./g, '').replace(',', '.');
    } else if (/^-?\d{1,3}(\.\d{3})+$/.test(text)) {
      normalized = text.replace(/\./g, '');
    }
    if (normalized === null) return null;
    const parsed = Number(normalized);
    return Number.isFinite(parsed) ? parsed : null;
  }
  return null;
}

/** Cột số suy từ dữ liệu đã cấp: mọi giá trị khác rỗng đều là số. */
export function inferNumericColumns(
  columns: readonly AnalysisColumn[], rows: readonly AnalysisRow[],
): AnalysisColumn[] {
  return columns.map((column) => {
    if (column.numeric !== undefined) return column;
    let seen = false;
    let numeric = true;
    for (const row of rows) {
      const value = cellValue(row, column.key);
      if (value === null || value === undefined || value === '') continue;
      seen = true;
      if (numericOf(value) === null) { numeric = false; break; }
    }
    return { ...column, numeric: seen && numeric };
  });
}

/* ------------------------------------------------------------------ */
/* Layout cột: thứ tự, ẩn, độ rộng, ghim trái/phải                     */
/* ------------------------------------------------------------------ */

export interface ColumnLayoutState {
  order: string[];
  hidden: string[];
  widths: Record<string, number>;
  pinned: Record<string, 'start' | 'end'>;
}

export const EMPTY_LAYOUT: ColumnLayoutState = {
  order: [], hidden: [], widths: {}, pinned: {},
};

export function clampColumnWidth(width: number): number {
  if (!Number.isFinite(width)) return GRID_ANALYSIS.defaultColumnWidth;
  return Math.round(Math.max(GRID_ANALYSIS.minColumnWidth,
    Math.min(GRID_ANALYSIS.maxColumnWidth, width)));
}

/** Cột hiển thị đúng thứ tự: ghim trái trước, thường giữa, ghim phải
 *  cuối; trong mỗi nhóm giữ thứ tự layout/gốc. Ẩn thắng ghim. */
export function layoutColumns(
  columns: readonly AnalysisColumn[], layout: ColumnLayoutState,
): (AnalysisColumn & { width: number; pin?: 'start' | 'end' })[] {
  const byKey = new Map<string, AnalysisColumn>();
  for (const column of columns) {
    if (!byKey.has(column.key)) byKey.set(column.key, column);
  }
  const hidden = new Set(layout.hidden);
  const ordered: string[] = [];
  for (const key of layout.order) {
    if (byKey.has(key) && !ordered.includes(key)) ordered.push(key);
  }
  for (const key of byKey.keys()) {
    if (!ordered.includes(key)) ordered.push(key);
  }
  const visible = ordered.filter((key) => !hidden.has(key)).map((key) => {
    const column = byKey.get(key) as AnalysisColumn;
    return {
      ...column,
      width: clampColumnWidth(layout.widths[key] ?? column.width
        ?? GRID_ANALYSIS.defaultColumnWidth),
      pin: layout.pinned[key],
    };
  });
  return [
    ...visible.filter((column) => column.pin === 'start'),
    ...visible.filter((column) => !column.pin),
    ...visible.filter((column) => column.pin === 'end'),
  ];
}

export function moveColumnKey(
  layout: ColumnLayoutState, allKeys: readonly string[],
  key: string, toKey: string,
): ColumnLayoutState {
  const order = layoutColumns(
    allKeys.map((item) => ({ key: item, label: item })), layout)
    .map((column) => column.key);
  const from = order.indexOf(key);
  const to = order.indexOf(toKey);
  if (from < 0 || to < 0 || from === to) return layout;
  order.splice(from, 1);
  order.splice(to, 0, key);
  // Cột ẩn giữ nguyên vị trí tương đối ở cuối order để bật lại đúng chỗ.
  for (const hiddenKey of layout.hidden) {
    if (!order.includes(hiddenKey)) order.push(hiddenKey);
  }
  return { ...layout, order };
}

export function setPin(
  layout: ColumnLayoutState, key: string,
  pin: 'start' | 'end' | undefined,
): ColumnLayoutState {
  const pinned = { ...layout.pinned };
  if (pin) pinned[key] = pin;
  else delete pinned[key];
  return { ...layout, pinned };
}

/* ------------------------------------------------------------------ */
/* Excel header filter checklist                                       */
/* ------------------------------------------------------------------ */

export interface DistinctValue { value: string; count: number }

export function distinctValues(
  rows: readonly AnalysisRow[], field: string,
  cap: number = GRID_ANALYSIS.distinctCap,
): { values: DistinctValue[]; truncated: boolean } {
  const counts = new Map<string, number>();
  for (const row of rows) {
    const raw = cellValue(row, field);
    const value = raw === null || raw === undefined || raw === ''
      ? GRID_ANALYSIS.emptyLabel : String(raw);
    counts.set(value, (counts.get(value) ?? 0) + 1);
  }
  const values = [...counts.entries()]
    .map(([value, count]) => ({ value, count }))
    .sort((a, b) => a.value.localeCompare(b.value, 'vi'));
  return { values: values.slice(0, cap), truncated: values.length > cap };
}

/** checklist: field -> tập giá trị được chọn; trống = không lọc. */
export type ChecklistFilter = Record<string, string[]>;

export function applyChecklist(
  rows: readonly AnalysisRow[], checklist: ChecklistFilter,
): AnalysisRow[] {
  const active = Object.entries(checklist)
    .filter(([, values]) => values.length > 0);
  if (active.length === 0) return [...rows];
  return rows.filter((row) => active.every(([field, values]) => {
    const raw = cellValue(row, field);
    const value = raw === null || raw === undefined || raw === ''
      ? GRID_ANALYSIS.emptyLabel : String(raw);
    return values.includes(value);
  }));
}

/* ------------------------------------------------------------------ */
/* Grouping nhiều cấp + tổng nhóm                                      */
/* ------------------------------------------------------------------ */

export type DisplayRow =
  | {
      kind: 'group'; id: string; level: number; field: string;
      label: string; count: number; sums: Record<string, number>;
    }
  | { kind: 'row'; id: string; row: AnalysisRow };

function groupLabel(value: unknown): string {
  if (value === null || value === undefined
    || (typeof value === 'string' && value.trim() === '')) {
    return GRID_ANALYSIS.emptyLabel;
  }
  return String(value);
}

/** Phẳng hoá dòng theo groupBy (nhiều cấp), kèm tổng cột số mỗi nhóm.
 *  Nhóm trong collapsed (id đường dẫn) chỉ hiện header, ẩn con. */
export function flattenGroups(
  rows: readonly AnalysisRow[],
  groupBy: readonly string[],
  sumKeys: readonly string[],
  rowId: (row: AnalysisRow, index: number) => string,
  collapsed: ReadonlySet<string> = new Set(),
): DisplayRow[] {
  if (groupBy.length === 0) {
    return rows.map((row, index) => ({
      kind: 'row' as const, id: rowId(row, index), row,
    }));
  }
  const out: DisplayRow[] = [];
  const walk = (
    subset: AnalysisRow[], level: number, path: string,
  ): void => {
    const field = groupBy[level];
    const groups = new Map<string, AnalysisRow[]>();
    for (const row of subset) {
      const label = groupLabel(cellValue(row, field));
      const list = groups.get(label) ?? [];
      list.push(row);
      groups.set(label, list);
    }
    for (const [label, list] of groups) {
      const id = `${path}/${field}=${label}`;
      const sums: Record<string, number> = {};
      for (const key of sumKeys) {
        sums[key] = list.reduce(
          (total, row) => total + (numericOf(cellValue(row, key)) ?? 0), 0);
      }
      out.push({
        kind: 'group', id, level, field, label, count: list.length, sums,
      });
      if (collapsed.has(id)) continue;
      if (level + 1 < groupBy.length) walk(list, level + 1, id);
      else {
        list.forEach((row, index) => out.push({
          kind: 'row', id: rowId(row, index), row,
        }));
      }
    }
  };
  walk([...rows], 0, '');
  return out;
}

export function grandSums(
  rows: readonly AnalysisRow[], sumKeys: readonly string[],
): Record<string, number> {
  const sums: Record<string, number> = {};
  for (const key of sumKeys) {
    sums[key] = rows.reduce(
      (total, row) => total + (numericOf(cellValue(row, key)) ?? 0), 0);
  }
  return sums;
}

/* ------------------------------------------------------------------ */
/* Pivot kéo field row/col/measure (client trên dữ liệu đã cấp)        */
/* ------------------------------------------------------------------ */

export type PivotAgg = 'sum' | 'count' | 'avg' | 'min' | 'max';

export interface PivotMeasure { field: string; agg: PivotAgg }

export interface PivotConfig {
  rows: string[];
  cols: string[];
  measures: PivotMeasure[];
}

export interface PivotResult {
  colKeys: string[];
  rows: { key: string; label: string; values: (number | null)[]; total: number | null }[];
  totals: (number | null)[];
  grandTotal: number | null;
}

function aggregate(values: number[], agg: PivotAgg): number | null {
  if (agg === 'count') return values.length;
  if (values.length === 0) return null;
  if (agg === 'sum') return values.reduce((a, b) => a + b, 0);
  if (agg === 'avg') {
    return values.reduce((a, b) => a + b, 0) / values.length;
  }
  if (agg === 'min') return Math.min(...values);
  return Math.max(...values);
}

function tupleLabel(row: AnalysisRow, fields: readonly string[]): string {
  if (fields.length === 0) return 'Tổng';
  return fields.map((field) => groupLabel(cellValue(row, field))).join(' / ');
}

/** Pivot một measure chính (measure đầu) thành ma trận row x col;
 *  measure phụ tính ở contract server (xem analysisServerContract). */
export function computePivot(
  rows: readonly AnalysisRow[], config: PivotConfig,
): PivotResult {
  const measure = config.measures[0] ?? { field: '', agg: 'count' as const };
  const rowKeys: string[] = [];
  const colKeys: string[] = [];
  const cells = new Map<string, number[]>();
  const rowAll = new Map<string, number[]>();
  const colAll = new Map<string, number[]>();
  const all: number[] = [];
  for (const row of rows) {
    const rowKey = tupleLabel(row, config.rows);
    const colKey = tupleLabel(row, config.cols);
    if (!rowKeys.includes(rowKey)) rowKeys.push(rowKey);
    if (!colKeys.includes(colKey)) colKeys.push(colKey);
    const value = measure.agg === 'count'
      ? 1 : numericOf(cellValue(row, measure.field));
    if (value === null) continue;
    const cellKey = `${rowKey}\u0000${colKey}`;
    cells.set(cellKey, [...(cells.get(cellKey) ?? []), value]);
    rowAll.set(rowKey, [...(rowAll.get(rowKey) ?? []), value]);
    colAll.set(colKey, [...(colAll.get(colKey) ?? []), value]);
    all.push(value);
  }
  rowKeys.sort((a, b) => a.localeCompare(b, 'vi'));
  colKeys.sort((a, b) => a.localeCompare(b, 'vi'));
  return {
    colKeys,
    rows: rowKeys.map((key) => ({
      key, label: key,
      values: colKeys.map((colKey) => aggregate(
        cells.get(`${key}\u0000${colKey}`) ?? [], measure.agg)),
      total: aggregate(rowAll.get(key) ?? [], measure.agg),
    })),
    totals: colKeys.map((colKey) => aggregate(
      colAll.get(colKey) ?? [], measure.agg)),
    grandTotal: aggregate(all, measure.agg),
  };
}

/* ------------------------------------------------------------------ */
/* Tree grid                                                           */
/* ------------------------------------------------------------------ */

export interface TreeNode {
  id: string;
  row: AnalysisRow;
  children: TreeNode[];
  /** Server báo còn con chưa nạp (lazy expand). */
  hasChildren: boolean;
}

/** Dựng cây từ parentField; dòng mồ côi (cha không có trong tập đã
 *  nạp) thành gốc để không mất dữ liệu. Vòng lặp cha-con bị cắt. */
export function buildTree(
  rows: readonly AnalysisRow[],
  idField: string, parentField: string,
  rowId: (row: AnalysisRow, index: number) => string,
): TreeNode[] {
  const nodes = new Map<string, TreeNode>();
  rows.forEach((row, index) => {
    const id = String(cellValue(row, idField) ?? rowId(row, index));
    if (!nodes.has(id)) {
      nodes.set(id, {
        id, row, children: [],
        hasChildren: row.hasChildren === true,
      });
    }
  });
  const roots: TreeNode[] = [];
  rows.forEach((row, index) => {
    const id = String(cellValue(row, idField) ?? rowId(row, index));
    const node = nodes.get(id) as TreeNode;
    const parentRaw = cellValue(row, parentField);
    const parentId = parentRaw === null || parentRaw === undefined
      || parentRaw === '' ? '' : String(parentRaw);
    const parent = parentId && parentId !== id
      ? nodes.get(parentId) : undefined;
    if (parent && !isDescendant(node, parent)) {
      if (!parent.children.includes(node)) parent.children.push(node);
      parent.hasChildren = true;
    } else if (!roots.includes(node)) {
      roots.push(node);
    }
  });
  return roots;
}

function isDescendant(node: TreeNode, candidate: TreeNode): boolean {
  if (node === candidate) return true;
  return node.children.some((child) => isDescendant(child, candidate));
}

/** Gắn con nạp lazy vào nút cha, bỏ trùng id đã có. */
export function mergeTreeChildren(
  roots: TreeNode[], parentId: string, children: TreeNode[],
): TreeNode[] {
  const walk = (nodes: TreeNode[]): TreeNode[] => nodes.map((node) => {
    if (node.id !== parentId) {
      return { ...node, children: walk(node.children) };
    }
    const existing = new Set(node.children.map((child) => child.id));
    const fresh = children.filter((child) => {
      if (existing.has(child.id)) return false;
      existing.add(child.id);
      return true;
    });
    const merged = [...node.children, ...fresh];
    return { ...node, children: merged, hasChildren: merged.length > 0 };
  });
  return walk(roots);
}

/* ------------------------------------------------------------------ */
/* Selection giữ qua trang                                             */
/* ------------------------------------------------------------------ */

/** Hợp nhất selection khi đổi trang: giữ khóa trang khác, áp trạng
 *  thái chọn của trang hiện tại (bỏ chọn trên trang = xoá khóa đó). */
export function mergePageSelection(
  previous: readonly string[],
  pageKeys: readonly string[],
  selectedOnPage: readonly string[],
): string[] {
  const page = new Set(pageKeys);
  const kept = previous.filter((key) => !page.has(key));
  const next = [...kept];
  for (const key of selectedOnPage) {
    if (!next.includes(key)) next.push(key);
  }
  return next;
}

/* ------------------------------------------------------------------ */
/* Export đúng view + view đặt tên                                     */
/* ------------------------------------------------------------------ */

function csvCell(value: unknown): string {
  let text = value === null || value === undefined ? '' : String(value);
  // Chống formula injection khi mở bằng Excel/Sheets.
  if (/^[=+\-@\t\r]/.test(text)) text = `'${text}`;
  return /[",\n\r;]/.test(text)
    ? `"${text.replace(/"/g, '""')}"` : text;
}

/** CSV đúng view: cột đang hiện đúng thứ tự + dòng đang thấy (đã lọc/
 *  nhóm). BOM để Excel đọc đúng tiếng Việt. */
export function exportViewCsv(
  columns: readonly AnalysisColumn[],
  display: readonly DisplayRow[],
  format: (row: AnalysisRow, column: AnalysisColumn) => string,
): string {
  const lines = [columns.map((column) => csvCell(column.label)).join(',')];
  for (const item of display) {
    if (item.kind === 'group') {
      const cells = columns.map((column, index) => {
        if (index === 0) {
          return csvCell(`${'  '.repeat(item.level)}${item.label} (${item.count})`);
        }
        const sum = item.sums[column.key];
        return sum === undefined ? '' : csvCell(sum);
      });
      lines.push(cells.join(','));
    } else {
      lines.push(columns.map(
        (column) => csvCell(format(item.row, column))).join(','));
    }
  }
  return `\uFEFF${lines.join('\r\n')}`;
}

export interface NamedView<T> { name: string; state: T }

export function parseNamedViews<T>(raw: string | null): NamedView<T>[] {
  if (!raw) return [];
  try {
    const parsed = JSON.parse(raw) as unknown;
    if (!Array.isArray(parsed)) return [];
    return parsed.filter((item): item is NamedView<T> => Boolean(item)
      && typeof item === 'object'
      && typeof (item as NamedView<T>).name === 'string'
      && 'state' in (item as NamedView<T>));
  } catch {
    return [];
  }
}

export function upsertNamedView<T>(
  views: readonly NamedView<T>[], name: string, state: T,
): NamedView<T>[] {
  const trimmed = name.trim();
  if (!trimmed) return [...views];
  return [
    ...views.filter((view) => view.name !== trimmed),
    { name: trimmed, state },
  ];
}

/* ------------------------------------------------------------------ */
/* Virtual window + contract server                                    */
/* ------------------------------------------------------------------ */

/** Cửa sổ dòng/cột nhìn thấy cho virtualization (overscan hai đầu). */
export function visibleWindow(
  scrollOffset: number, viewportSize: number,
  itemSize: number, count: number, overscan = 5,
): { start: number; end: number } {
  if (count <= 0 || itemSize <= 0) return { start: 0, end: 0 };
  const start = Math.max(0,
    Math.floor(scrollOffset / itemSize) - overscan);
  const end = Math.min(count,
    Math.ceil((scrollOffset + viewportSize) / itemSize) + overscan);
  return { start, end: Math.max(start, end) };
}

/** Cửa sổ cột theo độ rộng thật từng cột (column virtualization). */
export function visibleColumnWindow(
  widths: readonly number[], scrollLeft: number,
  viewportWidth: number, overscanPx = 240,
): { start: number; end: number; leftSpacer: number; rightSpacer: number } {
  const from = Math.max(0, scrollLeft - overscanPx);
  const to = scrollLeft + viewportWidth + overscanPx;
  let offset = 0;
  let start = widths.length;
  let end = widths.length;
  let leftSpacer = 0;
  for (let index = 0; index < widths.length; index += 1) {
    const next = offset + widths[index];
    if (next > from && start === widths.length) {
      start = index;
      leftSpacer = offset;
    }
    if (offset >= to) { end = index; break; }
    offset = next;
  }
  if (start === widths.length) {
    start = Math.max(0, widths.length - 1);
    leftSpacer = widths.slice(0, start).reduce((a, b) => a + b, 0);
  }
  const rightSpacer = widths.slice(end).reduce((a, b) => a + b, 0);
  return { start, end: Math.max(start, end), leftSpacer, rightSpacer };
}

export interface AnalysisServerContract {
  groupBy?: string[];
  aggregates?: { field: string; agg: PivotAgg }[];
  pivot?: PivotConfig;
  checklist?: ChecklistFilter;
  filterTree?: QueryNode;
}

/** Phần body gửi kèm POST query-table để backend tính group/pivot/
 *  lọc trên toàn tập (client chỉ tính trên dữ liệu đã cấp khi backend
 *  chưa hỗ trợ — hai đường cho cùng một contract). Chỉ gửi phần đang
 *  bật để không đổi hành vi truy vấn thường. */
export function analysisServerContract(input: {
  groupBy?: readonly string[];
  sumKeys?: readonly string[];
  pivot?: PivotConfig | null;
  checklist?: ChecklistFilter;
  filterTree?: QueryNode | null;
}): AnalysisServerContract {
  const contract: AnalysisServerContract = {};
  if (input.groupBy?.length) {
    contract.groupBy = [...input.groupBy];
    contract.aggregates = (input.sumKeys ?? []).map(
      (field) => ({ field, agg: 'sum' as const }));
  }
  if (input.pivot && (input.pivot.rows.length || input.pivot.cols.length)) {
    contract.pivot = input.pivot;
  }
  const checklist = Object.fromEntries(Object.entries(input.checklist ?? {})
    .filter(([, values]) => values.length > 0));
  if (Object.keys(checklist).length > 0) contract.checklist = checklist;
  if (input.filterTree) contract.filterTree = input.filterTree;
  return contract;
}
