import {
  coerceGridCell, type GridCellType, type GridEnterpriseColumn,
  type GridRow,
} from './gridEnterprise';

// Logic thuần cho editing lưới (subform grid + GridData batch):
// vùng chọn ô, di chuyển phím, copy TSV vùng, dirty tracking,
// lỗi tại ô, xoá/điền vùng, sửa/xoá hàng loạt, diff batch và
// adapter khoá dòng/presence. Không render, không fetch.
// Adopt-vs-build (2026-12-25): TanStack Table headless không có
// editing/clipboard; react-data-grid MIT nhưng v7 beta kéo dài;
// Glide canvas yếu a11y + bản ổn định cũ; AG Grid range/clipboard
// thuộc Enterprise thương mại + bundle nặng. Vì vậy wiring logic
// gridEnterprise đã có + adapter Ant Design, không thêm dependency.

export interface CellPos { row: number; col: number }

export interface CellRange {
  anchor: CellPos;
  focus: CellPos;
}

export interface NormalizedRange {
  top: number; left: number; bottom: number; right: number;
}

export function normalizeRange(range: CellRange): NormalizedRange {
  return {
    top: Math.min(range.anchor.row, range.focus.row),
    bottom: Math.max(range.anchor.row, range.focus.row),
    left: Math.min(range.anchor.col, range.focus.col),
    right: Math.max(range.anchor.col, range.focus.col),
  };
}

export function rangeContains(range: CellRange, pos: CellPos): boolean {
  const n = normalizeRange(range);
  return pos.row >= n.top && pos.row <= n.bottom
    && pos.col >= n.left && pos.col <= n.right;
}

export function rangeSize(range: CellRange): number {
  const n = normalizeRange(range);
  return (n.bottom - n.top + 1) * (n.right - n.left + 1);
}

export function rangeRowIndexes(range: CellRange): number[] {
  const n = normalizeRange(range);
  return Array.from(
    { length: n.bottom - n.top + 1 }, (_, i) => n.top + i);
}

function clampPos(pos: CellPos, rowCount: number, colCount: number): CellPos {
  return {
    row: Math.min(Math.max(0, pos.row), Math.max(0, rowCount - 1)),
    col: Math.min(Math.max(0, pos.col), Math.max(0, colCount - 1)),
  };
}

export type GridMoveKey =
  | 'ArrowUp' | 'ArrowDown' | 'ArrowLeft' | 'ArrowRight'
  | 'Home' | 'End' | 'PageUp' | 'PageDown';

/** Di chuyển ô theo phím điều hướng 2 chiều (WCAG grid pattern):
 *  mũi tên 1 ô, Home/End đầu/cuối hàng, Ctrl+Home/End góc lưới,
 *  PageUp/PageDown nhảy pageSize dòng. Kẹp trong lưới. */
export function moveCell(
  pos: CellPos, key: GridMoveKey,
  rowCount: number, colCount: number,
  options: { ctrl?: boolean; pageSize?: number } = {},
): CellPos {
  const page = Math.max(1, options.pageSize ?? 10);
  switch (key) {
    case 'ArrowUp': return clampPos({ row: pos.row - 1, col: pos.col }, rowCount, colCount);
    case 'ArrowDown': return clampPos({ row: pos.row + 1, col: pos.col }, rowCount, colCount);
    case 'ArrowLeft': return clampPos({ row: pos.row, col: pos.col - 1 }, rowCount, colCount);
    case 'ArrowRight': return clampPos({ row: pos.row, col: pos.col + 1 }, rowCount, colCount);
    case 'Home':
      return clampPos(
        { row: options.ctrl ? 0 : pos.row, col: 0 }, rowCount, colCount);
    case 'End':
      return clampPos(
        { row: options.ctrl ? rowCount - 1 : pos.row, col: colCount - 1 },
        rowCount, colCount);
    case 'PageUp':
      return clampPos({ row: pos.row - page, col: pos.col }, rowCount, colCount);
    case 'PageDown':
      return clampPos({ row: pos.row + page, col: pos.col }, rowCount, colCount);
    default: return pos;
  }
}

/** Ô kế tiếp theo thứ tự hàng-cột cho Enter/Tab; null khi hết lưới
 *  (caller tự thêm dòng nếu cấu hình autoAddRow). */
export function stepCell(
  pos: CellPos, backwards: boolean, rowCount: number, colCount: number,
): CellPos | null {
  if (rowCount <= 0 || colCount <= 0) return null;
  const index = pos.row * colCount + pos.col + (backwards ? -1 : 1);
  if (index < 0 || index >= rowCount * colCount) return null;
  return { row: Math.floor(index / colCount), col: index % colCount };
}

function tsvCell(value: unknown): string {
  if (value === null || value === undefined) return '';
  if (typeof value === 'boolean') return value ? 'TRUE' : 'FALSE';
  const text = value instanceof Date
    ? (Number.isNaN(value.getTime()) ? '' : value.toISOString().slice(0, 10))
    : typeof value === 'object' ? JSON.stringify(value) : String(value);
  return /[\t\n\r"]/.test(text) ? `"${text.replace(/"/g, '""')}"` : text;
}

/** Copy vùng chọn thành TSV dán được sang Excel (ô chứa tab/xuống
 *  dòng bọc nháy kép, khớp parseClipboardGrid). */
export function rangeToTsv<T extends GridRow>(
  rows: readonly T[],
  columns: readonly GridEnterpriseColumn[],
  range: CellRange,
): string {
  const n = normalizeRange(range);
  const lines: string[] = [];
  for (let r = n.top; r <= n.bottom; r += 1) {
    const cells: string[] = [];
    for (let c = n.left; c <= n.right; c += 1) {
      const column = columns[c];
      cells.push(column ? tsvCell(rows[r]?.[column.key]) : '');
    }
    lines.push(cells.join('\t'));
  }
  return lines.join('\n');
}

function cellEquals(a: unknown, b: unknown): boolean {
  if (Object.is(a, b)) return true;
  if (a === null || a === undefined) return b === null || b === undefined || b === '';
  if (b === null || b === undefined) return a === '';
  if (typeof a === 'object' || typeof b === 'object') {
    try { return JSON.stringify(a) === JSON.stringify(b); } catch { return false; }
  }
  return String(a) === String(b);
}

export interface DirtyState {
  /** Khoá `${row}:${columnKey}` của ô đã đổi so với baseline. */
  cells: Set<string>;
  rows: Set<number>;
  count: number;
}

/** Dirty tracking theo vị trí dòng (subform không có khoá dòng ổn
 *  định; dòng thêm mới = mọi ô có giá trị là dirty, dòng xoá không
 *  tính ô). Baseline là snapshot lúc mở/lưu gần nhất. */
export function dirtyCells<T extends GridRow>(
  baseline: readonly T[],
  rows: readonly T[],
  columns: readonly GridEnterpriseColumn[],
): DirtyState {
  const cells = new Set<string>();
  const dirtyRows = new Set<number>();
  rows.forEach((row, index) => {
    for (const column of columns) {
      if (!cellEquals(baseline[index]?.[column.key], row[column.key])) {
        cells.add(`${index}:${column.key}`);
        dirtyRows.add(index);
      }
    }
  });
  return { cells, rows: dirtyRows, count: cells.size };
}

export interface GridCellError {
  row: number;
  col: number;
  key: string;
  message: string;
}

export interface EditableColumn extends GridEnterpriseColumn {
  required?: boolean;
  readOnly?: boolean;
  min?: number;
  max?: number;
}

/** Lỗi tại ô: required trống, số ngoài min/max, ngày/số sai kiểu.
 *  Trả cả map theo `${row}:${key}` để tô ô và danh sách cho tóm tắt
 *  lỗi theo hàng. */
export function validateGridCells<T extends GridRow>(
  rows: readonly T[],
  columns: readonly EditableColumn[],
): { errors: GridCellError[]; byCell: Map<string, string>; byRow: Map<number, GridCellError[]> } {
  const errors: GridCellError[] = [];
  const byCell = new Map<string, string>();
  const byRow = new Map<number, GridCellError[]>();
  const push = (error: GridCellError) => {
    errors.push(error);
    byCell.set(`${error.row}:${error.key}`, error.message);
    byRow.set(error.row, [...(byRow.get(error.row) ?? []), error]);
  };
  rows.forEach((row, rowIndex) => {
    columns.forEach((column, colIndex) => {
      if (column.readOnly) return;
      const value = row[column.key];
      const empty = value === null || value === undefined
        || (typeof value === 'string' && value.trim() === '');
      if (empty) {
        if (column.required) {
          push({
            row: rowIndex, col: colIndex, key: column.key,
            message: `${column.label ?? column.key} là bắt buộc`,
          });
        }
        return;
      }
      if (column.type === 'number') {
        const num = typeof value === 'number' ? value
          : Number(String(value).replace(',', '.'));
        if (!Number.isFinite(num)) {
          push({
            row: rowIndex, col: colIndex, key: column.key,
            message: `${column.label ?? column.key} không phải số`,
          });
        } else if (column.min !== undefined && num < column.min) {
          push({
            row: rowIndex, col: colIndex, key: column.key,
            message: `${column.label ?? column.key} phải ≥ ${column.min}`,
          });
        } else if (column.max !== undefined && num > column.max) {
          push({
            row: rowIndex, col: colIndex, key: column.key,
            message: `${column.label ?? column.key} phải ≤ ${column.max}`,
          });
        }
      }
      if (column.type === 'date' || column.type === 'datetime') {
        const coerced = coerceGridCell(String(value), column.type);
        if (!coerced.ok) {
          push({
            row: rowIndex, col: colIndex, key: column.key,
            message: `${column.label ?? column.key} không phải ngày hợp lệ`,
          });
        }
      }
    });
  });
  return { errors, byCell, byRow };
}

function cloneRowsInRange<T extends GridRow>(
  rows: readonly T[], range: CellRange,
): T[] {
  const n = normalizeRange(range);
  return rows.map((row, index) => (
    index >= n.top && index <= n.bottom ? { ...row } : row));
}

/** Xoá giá trị mọi ô trong vùng (Delete/cut). Cột readOnly giữ nguyên. */
export function clearRange<T extends GridRow>(
  rows: readonly T[],
  columns: readonly EditableColumn[],
  range: CellRange,
): T[] {
  const n = normalizeRange(range);
  const result = cloneRowsInRange(rows, range);
  for (let r = n.top; r <= n.bottom; r += 1) {
    if (!result[r]) continue;
    for (let c = n.left; c <= n.right; c += 1) {
      const column = columns[c];
      if (column && !column.readOnly) {
        (result[r] as GridRow)[column.key] = null;
      }
    }
  }
  return result;
}

/** Fill-down trong vùng: hàng đầu vùng chép xuống các hàng còn lại,
 *  từng cột trong vùng (Ctrl+D / fill handle kéo xuống). */
export function fillRangeDown<T extends GridRow>(
  rows: readonly T[],
  columns: readonly EditableColumn[],
  range: CellRange,
): T[] {
  const n = normalizeRange(range);
  if (n.bottom <= n.top) return rows.slice();
  const result = cloneRowsInRange(rows, range);
  for (let r = n.top + 1; r <= n.bottom; r += 1) {
    if (!result[r] || !rows[n.top]) continue;
    for (let c = n.left; c <= n.right; c += 1) {
      const column = columns[c];
      if (column && !column.readOnly) {
        (result[r] as GridRow)[column.key] = rows[n.top][column.key];
      }
    }
  }
  return result;
}

/** Fill-right trong vùng: cột trái nhất chép sang phải (Ctrl+R /
 *  fill handle kéo ngang). */
export function fillRangeRight<T extends GridRow>(
  rows: readonly T[],
  columns: readonly EditableColumn[],
  range: CellRange,
): T[] {
  const n = normalizeRange(range);
  if (n.right <= n.left) return rows.slice();
  const result = cloneRowsInRange(rows, range);
  const source = columns[n.left];
  if (!source) return result;
  for (let r = n.top; r <= n.bottom; r += 1) {
    if (!result[r]) continue;
    for (let c = n.left + 1; c <= n.right; c += 1) {
      const column = columns[c];
      if (column && !column.readOnly) {
        (result[r] as GridRow)[column.key] = rows[r]?.[source.key];
      }
    }
  }
  return result;
}

/** Xoá hàng loạt dòng đã chọn, tôn trọng minRows (giữ lại đủ tối
 *  thiểu, xoá từ dưới lên). Trả rows mới + số dòng đã xoá. */
export function bulkDeleteRows<T extends GridRow>(
  rows: readonly T[],
  rowIndexes: readonly number[],
  minRows = 0,
): { rows: T[]; deleted: number } {
  const targets = [...new Set(rowIndexes)]
    .filter((index) => index >= 0 && index < rows.length)
    .sort((a, b) => b - a);
  const removable = Math.max(0, rows.length - Math.max(0, minRows));
  const toDelete = new Set(targets.slice(0, removable));
  return {
    rows: rows.filter((_, index) => !toDelete.has(index)),
    deleted: toDelete.size,
  };
}

/** Nhân bản hàng loạt dòng đã chọn chèn ngay sau từng dòng gốc,
 *  tôn trọng maxRows. createRow áp default/computed nếu caller có. */
export function bulkDuplicateRows<T extends GridRow>(
  rows: readonly T[],
  rowIndexes: readonly number[],
  options: { maxRows?: number; createRow?: (row: T) => T } = {},
): { rows: T[]; added: number } {
  const targets = new Set(rowIndexes
    .filter((index) => index >= 0 && index < rows.length));
  const cap = options.maxRows ?? Number.POSITIVE_INFINITY;
  const result: T[] = [];
  let added = 0;
  rows.forEach((row, index) => {
    result.push(row);
    if (targets.has(index) && result.length < cap) {
      result.push(options.createRow ? options.createRow(row) : { ...row });
      added += 1;
    }
  });
  return { rows: result, added };
}

// ---------------------------------------------------------------------
// Batch editing (GridData): thay đổi staged theo khoá dòng
// ---------------------------------------------------------------------

export interface BatchCellChange {
  rowKey: string;
  key: string;
  value: unknown;
  previous: unknown;
}

export interface BatchRowDelete { rowKey: string }

export interface BatchChanges {
  updates: BatchCellChange[];
  deletes: BatchRowDelete[];
  /** Tổng số ô/dòng thay đổi (cho thanh batch + dirty count). */
  count: number;
}

/** Diff baseline -> staged theo khoá dòng ổn định (GridData có
 *  rowKeyField). Dòng staged thiếu so với baseline = xoá; ô đổi giá
 *  trị = update kèm previous để backend optimistic-lock/hoàn tác. */
export function diffBatch<T extends GridRow>(
  baseline: readonly T[],
  staged: readonly T[],
  columns: readonly GridEnterpriseColumn[],
  rowKeyOf: (row: T, index: number) => string,
): BatchChanges {
  const stagedByKey = new Map(staged.map(
    (row, index) => [rowKeyOf(row, index), row]));
  const updates: BatchCellChange[] = [];
  const deletes: BatchRowDelete[] = [];
  baseline.forEach((row, index) => {
    const key = rowKeyOf(row, index);
    const next = stagedByKey.get(key);
    if (!next) {
      deletes.push({ rowKey: key });
      return;
    }
    for (const column of columns) {
      if (!cellEquals(row[column.key], next[column.key])) {
        updates.push({
          rowKey: key, key: column.key,
          value: next[column.key] ?? null, previous: row[column.key] ?? null,
        });
      }
    }
  });
  return { updates, deletes, count: updates.length + deletes.length };
}

// ---------------------------------------------------------------------
// Khoá dòng / presence (adapter; backend contract chưa có -> mock)
// ---------------------------------------------------------------------

export interface GridRowLock {
  rowKey: string;
  userId: string;
  userLabel?: string;
  /** Epoch ms; quá hạn coi như hết khoá. */
  expiresAt?: number;
}

export interface GridPresenceAdapter {
  /** Khoá hiện tại (mock hoặc từ backend khi contract sẵn). */
  locks: readonly GridRowLock[];
  acquire?: (rowKey: string) => void;
  release?: (rowKey: string) => void;
}

export type RowLockState =
  | { state: 'free' }
  | { state: 'mine'; lock: GridRowLock }
  | { state: 'other'; lock: GridRowLock };

export function resolveRowLock(
  locks: readonly GridRowLock[],
  rowKey: string,
  currentUserId: string | undefined,
  now: number = Date.now(),
): RowLockState {
  const lock = locks.find((item) => item.rowKey === rowKey
    && (item.expiresAt === undefined || item.expiresAt > now));
  if (!lock) return { state: 'free' };
  return lock.userId === currentUserId
    ? { state: 'mine', lock } : { state: 'other', lock };
}

export type { GridCellType };

/** R123 sắp xếp lại dòng (kéo thả grip / Alt+↑↓): chuyển dòng
 *  from -> to, giữ nguyên object dòng (binding/fill không đổi). */
export function moveGridRow<T extends GridRow>(
  rows: readonly T[], from: number, to: number,
): T[] {
  if (from === to || from < 0 || to < 0
    || from >= rows.length || to >= rows.length) return [...rows];
  const next = [...rows];
  const [row] = next.splice(from, 1);
  next.splice(to, 0, row);
  return next;
}
