import type { ResolvedGridColumn } from './grid';
import { guardSpreadsheetFormula } from './p0Grid';
import type { GridViewState } from './p0Grid';

// Logic thuần enterprise cho grid master-detail (subform repeat,
// display=grid), bổ sung cho grid.ts hiện có (resolveGridColumns,
// gridTotals, parseGridImport CSV/TSV theo tiêu đề, resolveGridToolbar,
// nextGridCellIndex, parseGridXlsx). File này không render, không fetch:
// integrator (AntdFormView) nối sự kiện paste/phím tắt/toolbar vào đây.
//
// Mô hình khớp code hiện có: một dòng là Record<string, unknown> khoá
// theo variable của component con; cột ở đây dùng { key, type } với
// key = variable, type = kiểu ô (xem toGridEnterpriseColumns để chuyển
// từ ResolvedGridColumn của grid.ts). Mọi hàm không sửa dữ liệu gốc:
// mảng/dòng/cột/layout đầu vào giữ nguyên, kết quả là bản mới (dòng
// không bị chạm giữ nguyên tham chiếu để React khỏi render lại thừa).

export type GridRow = Record<string, unknown>;

export type GridCellType =
  | 'text' | 'textarea' | 'number' | 'date' | 'datetime'
  | 'checkbox' | 'switch' | 'select';

export interface GridEnterpriseColumn {
  /** = variable của component con trong subform. */
  key: string;
  label?: string;
  type: GridCellType;
  width?: number;
}

/** Chuyển cột đã resolve của grid.ts sang cột enterprise. Kiểu ô lạ
 *  (userPicker, file, richText...) coi như text khi dán. */
export function toGridEnterpriseColumns(
  columns: readonly ResolvedGridColumn[],
): GridEnterpriseColumn[] {
  return columns.map((column) => {
    const type = column.component.type;
    const cellType: GridCellType =
      type === 'number' ? 'number'
        : type === 'date' ? 'date'
          : type === 'checkbox' || type === 'switch' ? type
            : type === 'select' || type === 'radio'
              || type === 'multiSelect' || type === 'checkboxGroup'
              ? 'select'
              : type === 'textarea' || type === 'richText' ? 'textarea'
                : 'text';
    return {
      key: column.variable, label: column.label,
      type: cellType, width: column.width,
    };
  });
}

// ---------------------------------------------------------------------
// Dán nhiều ô từ Excel (TSV)
// ---------------------------------------------------------------------

/** Tách text clipboard Excel thành lưới ô: tab ngăn cột, xuống dòng
 *  ngăn hàng, ô bọc nháy kép chứa được tab/xuống dòng và "" là một
 *  dấu nháy. Không trim ô (ép kiểu ở applyPaste mới trim). Chuỗi rỗng
 *  trả []; một dấu xuống dòng cuối (Excel luôn kèm) không tạo hàng
 *  rỗng thừa, nhưng hàng rỗng ở giữa vẫn giữ để dán xoá đúng vị trí. */
export function parseClipboardGrid(text: string): string[][] {
  if (text === '') return [];
  const src = text.replace(/^\uFEFF/, '');
  const rows: string[][] = [];
  let row: string[] = [];
  let cell = '';
  let inQuotes = false;
  let atCellStart = true;
  let endedWithNewline = false;
  for (let i = 0; i < src.length; i += 1) {
    const ch = src[i];
    if (inQuotes) {
      endedWithNewline = false;
      if (ch === '"') {
        if (src[i + 1] === '"') { cell += '"'; i += 1; } else inQuotes = false;
      } else cell += ch;
    } else if (ch === '"' && atCellStart) {
      inQuotes = true;
      atCellStart = false;
      endedWithNewline = false;
    } else if (ch === '\t') {
      row.push(cell); cell = ''; atCellStart = true;
      endedWithNewline = false;
    } else if (ch === '\n' || ch === '\r') {
      if (ch === '\r' && src[i + 1] === '\n') i += 1;
      row.push(cell); rows.push(row);
      row = []; cell = ''; atCellStart = true;
      endedWithNewline = true;
    } else {
      cell += ch;
      atCellStart = false;
      endedWithNewline = false;
    }
  }
  if (!endedWithNewline) {
    row.push(cell);
    rows.push(row);
  }
  return rows;
}

export type PasteErrorCode =
  | 'invalid-number' | 'invalid-date' | 'invalid-checkbox'
  | 'out-of-range-column' | 'max-rows';

export type GridCellCoercion =
  | { ok: true; value: unknown }
  | { ok: false; code: PasteErrorCode; message: string };

/** Số kiểu Excel VN/EN: 1.234.567,89 và 1,234,567.89 đều đọc được;
 *  một dấu phẩy/chấm duy nhất là thập phân (1,5 = 1.5; 1.234 = 1.234
 *  như parseGridImport hiện có); nhiều dấu cùng loại theo nhóm 3 là
 *  ngăn nghìn. (1.234) là số âm kế toán. Hậu tố % không nhận (tránh
 *  đoán 12% là 12 hay 0,12) — báo lỗi để người dùng sửa. */
function parseGridNumber(raw: string): number | null {
  let s = raw.trim().replace(/[\s\u00A0\u202F]/g, '');
  if (s === '') return null;
  let negative = false;
  if (/^\(.*\)$/.test(s)) {
    negative = true;
    s = s.slice(1, -1);
  }
  if (s.startsWith('+')) s = s.slice(1);
  else if (s.startsWith('-')) { negative = !negative; s = s.slice(1); }
  if (/^[0-9]*[.,][0-9]+[eE][+-]?[0-9]+$/.test(s)
    || /^[0-9]+[eE][+-]?[0-9]+$/.test(s)) {
    const num = Number(s.replace(',', '.'));
    return Number.isFinite(num) ? (negative ? -num : num) : null;
  }
  if (!/^[0-9.,]+$/.test(s)) return null;
  const lastDot = s.lastIndexOf('.');
  const lastComma = s.lastIndexOf(',');
  let intPart = s;
  let fracPart = '';
  if (lastDot >= 0 && lastComma >= 0) {
    const decimalAt = Math.max(lastDot, lastComma);
    const thousand = s[decimalAt] === '.' ? ',' : '.';
    intPart = s.slice(0, decimalAt);
    fracPart = s.slice(decimalAt + 1);
    if (!/^[0-9]+$/.test(fracPart)) return null;
    const groups = intPart.split(thousand);
    if (!validThousandGroups(groups)) return null;
    intPart = groups.join('');
  } else if (lastDot >= 0 || lastComma >= 0) {
    const sep = lastDot >= 0 ? '.' : ',';
    const parts = s.split(sep);
    if (parts.length > 2) {
      if (!validThousandGroups(parts)) return null;
      intPart = parts.join('');
    } else {
      [intPart, fracPart] = parts;
      if (intPart !== '' && !/^[0-9]+$/.test(intPart)) return null;
      if (fracPart !== '' && !/^[0-9]+$/.test(fracPart)) return null;
      if (intPart === '' && fracPart === '') return null;
    }
  }
  const num = Number(fracPart === '' ? intPart : `${intPart || '0'}.${fracPart}`);
  return Number.isFinite(num) ? (negative ? -num : num) : null;
}

function validThousandGroups(groups: string[]): boolean {
  return groups.length > 1
    && /^[0-9]{1,3}$/.test(groups[0])
    && groups.slice(1).every((group) => /^[0-9]{3}$/.test(group));
}

/** Ngày dán từ Excel: yyyy-mm-dd hoặc dd/mm/yyyy (cũng dd-mm-yyyy,
 *  dd.mm.yyyy), kèm giờ HH:mm[:ss] tuỳ chọn. Kiểm ngày thật trên lịch
 *  (31/02 là lỗi). Cột date trả yyyy-mm-dd (bỏ phần giờ); cột datetime
 *  trả yyyy-mm-ddTHH:mm:ss giờ địa phương, không đổi múi giờ. */
function parseGridDate(raw: string, withTime: boolean): string | null {
  const s = raw.trim();
  const iso = /^(\d{4})-(\d{1,2})-(\d{1,2})(?:[T ](\d{1,2}):(\d{2})(?::(\d{2}))?)?$/.exec(s);
  const vn = iso ? null
    : /^(\d{1,2})[/.-](\d{1,2})[/.-](\d{4})(?:[ ](\d{1,2}):(\d{2})(?::(\d{2}))?)?$/.exec(s);
  const match = iso ?? vn;
  if (!match) return null;
  const year = Number(iso ? match[1] : match[3]);
  const month = Number(match[2]);
  const day = Number(iso ? match[3] : match[1]);
  const hour = match[4] === undefined ? 0 : Number(match[4]);
  const minute = match[5] === undefined ? 0 : Number(match[5]);
  const second = match[6] === undefined ? 0 : Number(match[6]);
  if (hour > 23 || minute > 59 || second > 59) return null;
  const check = new Date(Date.UTC(year, month - 1, day));
  if (check.getUTCFullYear() !== year || check.getUTCMonth() !== month - 1
    || check.getUTCDate() !== day) return null;
  const pad = (n: number) => String(n).padStart(2, '0');
  const date = `${year}-${pad(month)}-${pad(day)}`;
  return withTime
    ? `${date}T${pad(hour)}:${pad(minute)}:${pad(second)}` : date;
}

const CHECKBOX_TRUE = new Set([
  'true', '1', 'x', '✓', '✔', 'có', 'yes', 'y', 'on', 'đúng',
]);
const CHECKBOX_FALSE = new Set([
  'false', '0', 'không', 'no', 'n', 'off', 'sai',
]);

/** Ép một ô text theo kiểu cột. Ô rỗng (toàn khoảng trắng) là xoá ô
 *  -> null với mọi kiểu. Text/select được trim hai đầu. Lỗi trả mã +
 *  thông điệp tiếng Việt sẵn sàng hiện cạnh ô; UI không hiện mã. */
export function coerceGridCell(
  raw: string, type: GridCellType,
): GridCellCoercion {
  if (raw.trim() === '') return { ok: true, value: null };
  switch (type) {
    case 'number': {
      const num = parseGridNumber(raw);
      return num === null
        ? { ok: false, code: 'invalid-number', message: `Không phải số: "${raw.trim()}"` }
        : { ok: true, value: num };
    }
    case 'date':
    case 'datetime': {
      const date = parseGridDate(raw, type === 'datetime');
      return date === null
        ? { ok: false, code: 'invalid-date', message: `Không phải ngày hợp lệ: "${raw.trim()}"` }
        : { ok: true, value: date };
    }
    case 'checkbox':
    case 'switch': {
      const value = raw.trim().toLowerCase();
      if (CHECKBOX_TRUE.has(value)) return { ok: true, value: true };
      if (CHECKBOX_FALSE.has(value)) return { ok: true, value: false };
      return {
        ok: false, code: 'invalid-checkbox',
        message: `Không phải giá trị đúng/sai: "${raw.trim()}"`,
      };
    }
    default:
      return { ok: true, value: raw.trim() };
  }
}

export interface PasteCellError {
  /** Chỉ số dòng/cột đích trong lưới (0-based), không phải trong clipboard. */
  row: number;
  col: number;
  /** key cột đích; null khi dán vượt quá cột cuối. */
  key: string | null;
  raw: string;
  code: PasteErrorCode;
  message: string;
}

export interface ApplyPasteOptions<T extends GridRow = GridRow> {
  /** Trần số dòng của lưới (grid.maxRows). Dòng đã có vượt trần vẫn
   *  dán đè được, chỉ không thêm dòng mới quá trần. */
  maxRows?: number;
  /** Tạo dòng mới khi dán vượt cuối lưới; integrator truyền factory
   *  áp default/computed của field con (vd newSubformRow). Mặc định {}. */
  createRow?: () => T;
}

export interface ApplyPasteResult<T extends GridRow = GridRow> {
  rows: T[];
  errors: PasteCellError[];
  /** Số ô ghi thành công (kể cả ô rỗng xoá giá trị). */
  appliedCells: number;
  /** Số dòng mới được thêm (kể cả dòng trống lấp khoảng cách). */
  addedRows: number;
  /** Số ô bị cắt vì vượt maxRows. */
  truncatedCells: number;
}

/** Dán lưới clipboard vào lưới dòng bắt đầu tại (startRow, startCol).
 *  clipboard nhận string[][] từ parseClipboardGrid hoặc text thô.
 *  Ô lỗi ép kiểu giữ nguyên giá trị cũ, ô khác vẫn ghi; lỗi liệt kê
 *  từng ô. Dán vượt cuối lưới tự thêm dòng (tôn trọng maxRows, phần
 *  vượt bị cắt và báo lỗi từng ô); dán rộng hơn số cột thì ô thừa báo
 *  lỗi, ô thừa rỗng bỏ qua lặng. Không ô nào ghi được thì không thêm
 *  dòng trống nào. startRow/startCol âm được kẹp về 0. */
export function applyPaste<T extends GridRow>(
  rows: readonly T[],
  startRow: number,
  startCol: number,
  clipboard: string | readonly (readonly string[])[],
  columns: readonly GridEnterpriseColumn[],
  options: ApplyPasteOptions<T> = {},
): ApplyPasteResult<T> {
  const grid = typeof clipboard === 'string'
    ? parseClipboardGrid(clipboard) : clipboard;
  const baseRow = Math.max(0, Math.floor(startRow) || 0);
  const baseCol = Math.max(0, Math.floor(startCol) || 0);
  const cap = options.maxRows === undefined
    ? Number.POSITIVE_INFINITY
    : Math.max(rows.length, Math.max(0, Math.floor(options.maxRows) || 0));
  const errors: PasteCellError[] = [];
  const planned: { row: number; key: string; value: unknown }[] = [];
  let truncatedCells = 0;
  grid.forEach((cells, r) => {
    cells.forEach((raw, c) => {
      const row = baseRow + r;
      const col = baseCol + c;
      const column = columns[col];
      if (!column) {
        if (raw.trim() !== '') {
          errors.push({
            row, col, key: null, raw, code: 'out-of-range-column',
            message: 'Vượt quá cột cuối của lưới',
          });
        }
        return;
      }
      if (row >= cap) {
        truncatedCells += 1;
        errors.push({
          row, col, key: column.key, raw, code: 'max-rows',
          message: `Vượt quá số dòng tối đa (${options.maxRows})`,
        });
        return;
      }
      const coerced = coerceGridCell(raw, column.type);
      if (!coerced.ok) {
        errors.push({
          row, col, key: column.key, raw,
          code: coerced.code, message: coerced.message,
        });
        return;
      }
      planned.push({ row, key: column.key, value: coerced.value });
    });
  });
  const result = rows.slice();
  if (planned.length === 0) {
    return {
      rows: result, errors, appliedCells: 0, addedRows: 0, truncatedCells,
    };
  }
  const createRow = options.createRow ?? (() => ({}) as T);
  const lastRow = planned.reduce((max, cell) => Math.max(max, cell.row), 0);
  let addedRows = 0;
  while (result.length <= lastRow) {
    result.push(createRow());
    addedRows += 1;
  }
  const cloned = new Set<number>();
  for (const cell of planned) {
    if (cell.row < rows.length && !cloned.has(cell.row)) {
      result[cell.row] = { ...result[cell.row] };
      cloned.add(cell.row);
    }
    (result[cell.row] as GridRow)[cell.key] = cell.value;
  }
  return {
    rows: result, errors,
    appliedCells: planned.length, addedRows, truncatedCells,
  };
}

// ---------------------------------------------------------------------
// Undo/redo
// ---------------------------------------------------------------------

export interface UndoStack<T> {
  push(value: T): void;
  /** Lùi một bước, trả trạng thái sau khi lùi; hết đường lùi trả
   *  undefined và giữ nguyên trạng thái. */
  undo(): T | undefined;
  redo(): T | undefined;
  canUndo(): boolean;
  canRedo(): boolean;
  current(): T | undefined;
  clear(initial?: T): void;
  readonly size: number;
}

/** Ngăn xếp undo/redo cho trạng thái lưới (thường là mảng dòng).
 *  limit = số trạng thái tối đa giữ lại kể cả hiện tại (mặc định 50,
 *  tối thiểu 1); quá limit thì trạng thái cũ nhất bị bỏ. push sau khi
 *  undo sẽ xoá nhánh redo. push đúng tham chiếu hiện tại là no-op để
 *  khỏi tạo bước undo thừa. initial (nếu có) là trạng thái gốc,
 *  chưa undo được cho tới push đầu tiên. */
export function createUndoStack<T>(limit = 50, initial?: T): UndoStack<T> {
  const cap = Number.isFinite(limit) ? Math.max(1, Math.floor(limit)) : 50;
  let states: T[] = initial === undefined ? [] : [initial];
  let index = states.length - 1;
  return {
    push(value: T) {
      if (index >= 0 && Object.is(states[index], value)) return;
      states = states.slice(0, index + 1);
      states.push(value);
      while (states.length > cap) states.shift();
      index = states.length - 1;
    },
    undo() {
      if (index <= 0) return undefined;
      index -= 1;
      return states[index];
    },
    redo() {
      if (index >= states.length - 1) return undefined;
      index += 1;
      return states[index];
    },
    canUndo: () => index > 0,
    canRedo: () => index < states.length - 1,
    current: () => (index >= 0 ? states[index] : undefined),
    clear(next?: T) {
      states = next === undefined ? [] : [next];
      index = states.length - 1;
    },
    get size() { return states.length; },
  };
}

// ---------------------------------------------------------------------
// Nhóm + tổng nhóm
// ---------------------------------------------------------------------

export const EMPTY_GROUP_KEY = '(Trống)';

export interface GridRowGroup<T extends GridRow = GridRow> {
  key: string;
  rows: T[];
  count: number;
  /** Tổng từng khoá trong sumKeys; khoá luôn có mặt, thiếu/không phải
   *  số coi như 0 (chuỗi số kiểu VN/EN vẫn cộng). */
  sums: Record<string, number>;
}

export interface GridGrouping<T extends GridRow = GridRow> {
  groups: GridRowGroup<T>[];
  totalCount: number;
  grandSums: Record<string, number>;
}

function groupKeyOf(value: unknown): string {
  if (value === null || value === undefined) return EMPTY_GROUP_KEY;
  if (typeof value === 'string') {
    return value.trim() === '' ? EMPTY_GROUP_KEY : value.trim();
  }
  if (value instanceof Date) {
    return Number.isNaN(value.getTime())
      ? EMPTY_GROUP_KEY : value.toISOString().slice(0, 10);
  }
  if (typeof value === 'object') {
    try { return JSON.stringify(value); } catch { return String(value); }
  }
  return guardSpreadsheetFormula(String(value));
}

function numericValue(value: unknown): number {
  if (typeof value === 'number') return Number.isFinite(value) ? value : 0;
  if (typeof value === 'string' && value.trim() !== '') {
    return parseGridNumber(value) ?? 0;
  }
  return 0;
}

/** Nhóm dòng theo groupKey, giữ thứ tự xuất hiện đầu tiên của nhóm và
 *  thứ tự dòng gốc; dòng thiếu/rỗng khoá vào nhóm '(Trống)'. Trả kèm
 *  tổng chung (totalCount + grandSums) cho chân bảng. */
export function groupRows<T extends GridRow>(
  rows: readonly T[],
  groupKey: string,
  sumKeys: readonly string[] = [],
): GridGrouping<T> {
  const groups: GridRowGroup<T>[] = [];
  const byKey = new Map<string, GridRowGroup<T>>();
  const grandSums: Record<string, number> = {};
  for (const key of sumKeys) grandSums[key] = 0;
  for (const row of rows) {
    const key = groupKeyOf(row[groupKey]);
    let group = byKey.get(key);
    if (!group) {
      group = { key, rows: [], count: 0, sums: {} };
      for (const sumKey of sumKeys) group.sums[sumKey] = 0;
      byKey.set(key, group);
      groups.push(group);
    }
    group.rows.push(row);
    group.count += 1;
    for (const sumKey of sumKeys) {
      const value = numericValue(row[sumKey]);
      group.sums[sumKey] += value;
      grandSums[sumKey] += value;
    }
  }
  return { groups, totalCount: rows.length, grandSums };
}

// ---------------------------------------------------------------------
// Chọn cột + layout người dùng (ẩn/hiện, thứ tự, ghim, độ rộng)
// ---------------------------------------------------------------------

export interface GridColumnLayout {
  hidden?: string[];
  /** Thứ tự cột mong muốn; cột không liệt kê giữ thứ tự gốc, xếp sau. */
  order?: string[];
  /** Cột ghim trái; hiển thị trước cột thường, thứ tự trong nhóm ghim
   *  theo thứ tự hiển thị hiệu lực (không theo thứ tự mảng này). */
  pinned?: string[];
  widths?: Record<string, number>;
}

export type LaidOutColumn<T> = T & { pinned: boolean };

function orderedKeys(
  allKeys: readonly string[], order: readonly string[] | undefined,
): string[] {
  const known = new Set(allKeys);
  const seen = new Set<string>();
  const result: string[] = [];
  for (const key of order ?? []) {
    if (known.has(key) && !seen.has(key)) {
      seen.add(key);
      result.push(key);
    }
  }
  for (const key of allKeys) {
    if (!seen.has(key)) {
      seen.add(key);
      result.push(key);
    }
  }
  return result;
}

/** Áp layout người dùng lên danh sách cột: bỏ cột ẩn (ẩn thắng ghim),
 *  xếp theo order, cột ghim đưa lên đầu, widths ghi đè độ rộng (chỉ
 *  số dương hữu hạn). Khoá lạ/trùng trong layout bị bỏ; cột trùng key
 *  trong đầu vào giữ bản đầu. Trả bản sao cột kèm cờ pinned. */
export function applyColumnLayout<T extends { key: string; width?: number }>(
  columns: readonly T[],
  layout: GridColumnLayout = {},
): LaidOutColumn<T>[] {
  const byKey = new Map<string, T>();
  for (const column of columns) {
    if (!byKey.has(column.key)) byKey.set(column.key, column);
  }
  const hidden = new Set(layout.hidden ?? []);
  const pinned = new Set(layout.pinned ?? []);
  const visible = orderedKeys([...byKey.keys()], layout.order)
    .filter((key) => !hidden.has(key))
    .map((key) => byKey.get(key) as T);
  const laidOut = visible.map((column) => {
    const width = layout.widths?.[column.key];
    return {
      ...column,
      ...(width !== undefined && Number.isFinite(width) && width > 0
        ? { width } : {}),
      pinned: pinned.has(column.key),
    };
  });
  return [
    ...laidOut.filter((column) => column.pinned),
    ...laidOut.filter((column) => !column.pinned),
  ];
}

/** Đọc layout cột từ GridViewState đã lưu của p0Grid (trạng thái trình
 *  bày người dùng, version 1). Chỉ ghim trái ('start') được hỗ trợ ở
 *  đây; ghim phải ('end') bỏ qua khi đọc. */
export function columnLayoutFromViewState(
  state: Pick<GridViewState,
    'columnOrder' | 'columnWidths' | 'hiddenColumns' | 'pinnedColumns'>,
): GridColumnLayout {
  return {
    hidden: state.hiddenColumns.slice(),
    order: state.columnOrder.slice(),
    pinned: Object.entries(state.pinnedColumns)
      .filter(([, side]) => side === 'start')
      .map(([key]) => key),
    widths: { ...state.columnWidths },
  };
}

/** Ghi layout cột trở lại GridViewState để lưu, giữ nguyên sort/
 *  filters/phân trang và các ghim phải sẵn có (trừ cột vừa ghim trái). */
export function viewStateWithColumnLayout(
  state: GridViewState, layout: GridColumnLayout,
): GridViewState {
  const pinnedLeft = layout.pinned ?? [];
  const pinnedColumns: GridViewState['pinnedColumns'] = {};
  for (const [key, side] of Object.entries(state.pinnedColumns)) {
    if (side === 'end' && !pinnedLeft.includes(key)) {
      pinnedColumns[key] = side;
    }
  }
  for (const key of pinnedLeft) pinnedColumns[key] = 'start';
  return {
    ...state,
    columnOrder: (layout.order ?? []).slice(),
    columnWidths: { ...(layout.widths ?? {}) },
    hiddenColumns: (layout.hidden ?? []).slice(),
    pinnedColumns,
  };
}

function copyLayout(layout: GridColumnLayout): GridColumnLayout {
  return {
    ...layout,
    hidden: layout.hidden?.slice(),
    order: layout.order?.slice(),
    pinned: layout.pinned?.slice(),
    widths: layout.widths ? { ...layout.widths } : undefined,
  };
}

function toggleInList(
  layout: GridColumnLayout,
  field: 'hidden' | 'pinned',
  key: string,
): GridColumnLayout {
  const next = copyLayout(layout);
  const list = next[field] ?? [];
  next[field] = list.includes(key)
    ? list.filter((item) => item !== key) : [...list, key];
  return next;
}

/** Bật/tắt hiển thị một cột trong layout (thuần, trả layout mới). */
export function toggleColumn(
  layout: GridColumnLayout, key: string,
): GridColumnLayout {
  return toggleInList(layout, 'hidden', key);
}

/** Ghim/bỏ ghim trái một cột trong layout (thuần). */
export function togglePinnedColumn(
  layout: GridColumnLayout, key: string,
): GridColumnLayout {
  return toggleInList(layout, 'pinned', key);
}

/** Đưa cột key tới vị trí toIndex trong thứ tự hiển thị (kẹp trong
 *  khoảng hợp lệ). allKeys = mọi khoá cột hiện có để tính thứ tự hiệu
 *  lực đầy đủ; bỏ trống thì chỉ xếp lại trong layout.order hiện tại
 *  (key chưa có sẽ được thêm vào trước khi di chuyển). Thuần. */
export function moveColumn(
  layout: GridColumnLayout,
  key: string,
  toIndex: number,
  allKeys?: readonly string[],
): GridColumnLayout {
  const base = allKeys
    ? orderedKeys(allKeys, layout.order)
    : [...new Set(layout.order ?? [])];
  if (!base.includes(key)) base.push(key);
  const from = base.indexOf(key);
  base.splice(from, 1);
  const target = Math.min(
    base.length, Math.max(0, Math.floor(toIndex) || 0));
  base.splice(target, 0, key);
  return { ...copyLayout(layout), order: base };
}

/** Dịch cột key đi delta vị trí (âm = sang trái) — cho nút ◀ ▶ của
 *  column chooser. Thuần. */
export function moveColumnBy(
  layout: GridColumnLayout,
  key: string,
  delta: number,
  allKeys?: readonly string[],
): GridColumnLayout {
  const base = allKeys
    ? orderedKeys(allKeys, layout.order)
    : [...new Set(layout.order ?? [])];
  const from = base.indexOf(key);
  if (from < 0) return copyLayout(layout);
  return moveColumn(layout, key, from + Math.trunc(delta || 0), base);
}

/** Đặt độ rộng cột trong layout; width không dương/không hữu hạn thì
 *  xoá ghi đè (về độ rộng mặc định của cột). Thuần. */
export function setColumnWidth(
  layout: GridColumnLayout, key: string, width: number,
): GridColumnLayout {
  const next = copyLayout(layout);
  const widths = { ...(next.widths ?? {}) };
  if (Number.isFinite(width) && width > 0) widths[key] = width;
  else delete widths[key];
  next.widths = widths;
  return next;
}

// ---------------------------------------------------------------------
// Fill-down + sửa hàng loạt
// ---------------------------------------------------------------------

function cloneValue(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(cloneValue);
  if (value instanceof Date) return new Date(value.getTime());
  if (value !== null && typeof value === 'object') {
    const copy: GridRow = {};
    for (const [k, v] of Object.entries(value as GridRow)) {
      copy[k] = cloneValue(v);
    }
    return copy;
  }
  return value;
}

function validIndexes(
  rowCount: number, rowIndexes: readonly number[],
): number[] {
  return [...new Set(rowIndexes
    .map((index) => Math.floor(index))
    .filter((index) => index >= 0 && index < rowCount))]
    .sort((a, b) => a - b);
}

/** Fill-down: lấy giá trị key của dòng được chọn trên cùng (chỉ số nhỏ
 *  nhất) chép xuống các dòng được chọn còn lại. Chỉ số lạ/trùng bị bỏ;
 *  dưới 2 dòng hợp lệ thì trả bản sao mảng không đổi. Giá trị object/
 *  mảng được nhân bản cho từng dòng, không dùng chung tham chiếu. */
export function fillDown<T extends GridRow>(
  rows: readonly T[],
  rowIndexes: readonly number[],
  key: string,
): T[] {
  const indexes = validIndexes(rows.length, rowIndexes);
  const result = rows.slice();
  if (indexes.length < 2) return result;
  const source = rows[indexes[0]][key];
  for (const index of indexes.slice(1)) {
    result[index] = { ...rows[index], [key]: cloneValue(source) };
  }
  return result;
}

/** Gán cùng một giá trị cho key ở mọi dòng được chọn (bulk edit).
 *  Chỉ số lạ/trùng bị bỏ; giá trị object/mảng nhân bản riêng từng
 *  dòng. Không sửa rows gốc. */
export function bulkSet<T extends GridRow>(
  rows: readonly T[],
  rowIndexes: readonly number[],
  key: string,
  value: unknown,
): T[] {
  const result = rows.slice();
  for (const index of validIndexes(rows.length, rowIndexes)) {
    result[index] = { ...rows[index], [key]: cloneValue(value) };
  }
  return result;
}

// ---------------------------------------------------------------------
// Xuất đúng phần đang thấy (dòng đã lọc + cột đang hiện)
// ---------------------------------------------------------------------

export interface VisibleRowsExport {
  headers: string[];
  data: string[][];
}

function formatExportCell(value: unknown): string {
  if (value === null || value === undefined) return '';
  if (typeof value === 'boolean') return value ? 'TRUE' : 'FALSE';
  if (typeof value === 'number') {
    return Number.isFinite(value) ? String(value) : '';
  }
  if (value instanceof Date) {
    return Number.isNaN(value.getTime())
      ? '' : value.toISOString().slice(0, 10);
  }
  if (typeof value === 'object') {
    try { return JSON.stringify(value); } catch { return String(value); }
  }
  return guardSpreadsheetFormula(String(value));
}

/** Chuẩn bị xuất CSV đúng phần đang thấy: caller truyền rows đã lọc/
 *  sắp xếp và visibleColumns là cột đang hiện đúng thứ tự (kết quả của
 *  applyColumnLayout dùng thẳng được; cũng nhận mảng key trần).
 *  headers lấy label, thiếu label lấy key. Ô định dạng text sẵn sàng
 *  cho bộ ghi CSV: rỗng = '', boolean TRUE/FALSE, số giữ dấu chấm
 *  thập phân, Date -> yyyy-mm-dd, object/mảng -> JSON. */
export function exportVisibleRows<T extends GridRow>(
  rows: readonly T[],
  visibleColumns: readonly (GridEnterpriseColumn | string)[],
): VisibleRowsExport {
  const columns = visibleColumns.map((column) => (
    typeof column === 'string'
      ? { key: column, label: column }
      : { key: column.key, label: column.label ?? column.key }
  ));
  return {
    headers: columns.map((column) => guardSpreadsheetFormula(column.label)),
    data: rows.map((row) => columns.map(
      (column) => formatExportCell(row[column.key]))),
  };
}
