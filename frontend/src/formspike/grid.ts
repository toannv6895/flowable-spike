import type { FormComponent, GridColumnConfig, GridDirtyIndicatorStyle, GridEditingConfig } from './schema';
import { resolveLabel, type Locale } from './schema';
import type {
  DateColumnConfig, NumericColumnConfig,
} from './columnFormat';

// Logic thuần cho grid master-detail (subform repeat, display=grid):
// cột suy từ component con (variable=tên trường, label=tên cột,
// type=kiểu ô, required/validations giữ nguyên), grid.columns chỉ
// ghi đè nhãn/độ rộng/căn/tổng. Không fetch, unit test được.

export interface ResolvedGridColumn {
  variable: string;
  label: string;
  width?: number;
  widthMode?: 'fixed' | 'auto' | 'star';
  minWidth?: number;
  maxWidth?: number;
  resizable?: boolean;
  pinned?: 'none' | 'left' | 'right';
  align?: 'left' | 'center' | 'right';
  total: boolean;
  required: boolean;
  /** R138 format hiệu dụng: override cột thắng config component. */
  date?: DateColumnConfig;
  numeric?: NumericColumnConfig;
  component: FormComponent;
}

/** Một loại dirty indicator duy nhất; legacy boolean false = tắt. */
export function resolveDirtyIndicatorStyle(
  editing?: GridEditingConfig,
): GridDirtyIndicatorStyle {
  if (editing?.dirtyIndicatorStyle) return editing.dirtyIndicatorStyle;
  return editing?.dirtyIndicator === false ? 'none' : 'triangle';
}

export function resolveGridColumns(
  component: FormComponent, locale: Locale,
): ResolvedGridColumn[] {
  const overrides = new Map<string, GridColumnConfig>(
    (component.grid?.columns ?? []).map((c) => [c.variable, c]));
  return (component.components ?? [])
    .filter((child) => child.variable && child.type !== 'hidden')
    .map((child) => {
      const variable = child.variable as string;
      const over = overrides.get(variable);
      return {
        variable,
        label: over?.label !== undefined
          ? resolveLabel(over.label, locale)
          : resolveLabel(child.label, locale) || variable,
        width: over?.width, widthMode: over?.widthMode,
        minWidth: over?.minWidth, maxWidth: over?.maxWidth,
        resizable: over?.resizable, pinned: over?.pinned,
        align: over?.align
          ?? (child.type === 'number' ? 'right' as const : undefined),
        total: Boolean(over?.total),
        required: Boolean(child.required),
        date: over?.date ?? child.dateConfig,
        numeric: over?.numeric ?? child.numberConfig
          ?? (child.percent ? { kind: 'percent' as const } : undefined),
        // Editor ô đọc config từ component: gộp override vào bản
        // sao để date calendar/number decimals theo cột.
        component: {
          ...child,
          dateConfig: over?.date ?? child.dateConfig,
          numberConfig: over?.numeric ?? child.numberConfig,
        },
      };
    });
}

export function gridTotals(
  rows: unknown, columns: ResolvedGridColumn[],
): Record<string, number> {
  const totals: Record<string, number> = {};
  const list = Array.isArray(rows) ? rows : [];
  for (const column of columns) {
    if (!column.total) continue;
    totals[column.variable] = list.reduce((sum, row) => {
      const value = row && typeof row === 'object'
        ? (row as Record<string, unknown>)[column.variable] : undefined;
      const num = typeof value === 'number' ? value
        : typeof value === 'string' && value.trim() !== ''
          ? Number(value.replace(',', '.')) : NaN;
      return Number.isFinite(num) ? sum + num : sum;
    }, 0);
  }
  return totals;
}

/** Parse CSV/TSV dán hoặc file: dòng đầu là tiêu đề khớp variable
 *  hoặc nhãn cột; số ép theo kiểu cột number, checkbox theo
 *  true/1/x/có. Dòng rỗng bỏ qua; cột lạ bỏ qua. */
export function parseGridImport(
  text: string, columns: ResolvedGridColumn[],
): Record<string, unknown>[] {
  const lines = text.replace(/\r\n?/g, '\n').split('\n')
    .filter((line) => line.trim() !== '');
  if (lines.length < 2) return [];
  const delimiter = lines[0].includes('\t') ? '\t' : ',';
  const split = (line: string): string[] => {
    if (delimiter === '\t') return line.split('\t');
    const cells: string[] = [];
    let current = ''; let quoted = false;
    for (let i = 0; i < line.length; i += 1) {
      const ch = line[i];
      if (quoted) {
        if (ch === '"' && line[i + 1] === '"') { current += '"'; i += 1; }
        else if (ch === '"') quoted = false;
        else current += ch;
      } else if (ch === '"') quoted = true;
      else if (ch === ',') { cells.push(current); current = ''; }
      else current += ch;
    }
    cells.push(current);
    return cells;
  };
  const byKey = new Map<string, ResolvedGridColumn>();
  for (const column of columns) {
    byKey.set(column.variable.toLowerCase(), column);
    byKey.set(column.label.trim().toLowerCase(), column);
  }
  const header = split(lines[0]).map(
    (cell) => byKey.get(cell.trim().toLowerCase()));
  if (header.every((column) => !column)) return [];
  return lines.slice(1).map((line) => {
    const cells = split(line);
    const row: Record<string, unknown> = {};
    header.forEach((column, index) => {
      if (!column) return;
      const raw = (cells[index] ?? '').trim();
      if (raw === '') return;
      if (column.component.type === 'number') {
        const num = Number(raw.replace(/\s/g, '').replace(',', '.'));
        if (Number.isFinite(num)) row[column.variable] = num;
      } else if (column.component.type === 'checkbox'
        || column.component.type === 'switch') {
        row[column.variable] = ['true', '1', 'x', 'có', 'yes']
          .includes(raw.toLowerCase());
      } else {
        row[column.variable] = raw;
      }
    });
    return row;
  }).filter((row) => Object.keys(row).length > 0);
}

export function gridRowCountError(
  component: FormComponent, count: number,
): 'min' | 'max' | null {
  const min = component.repeatConfig?.minRows ?? component.grid?.minRows;
  const max = component.repeatConfig?.maxRows ?? component.grid?.maxRows;
  if (min !== undefined && count < min) return 'min';
  if (max !== undefined && count > max) return 'max';
  return null;
}

export interface ResolvedGridToolbar {
  import: boolean;
  importLabel?: string;
  importFormats: ('csv' | 'tsv' | 'xlsx')[];
  addRow: { enabled: boolean; label?: string };
  save: { enabled: boolean; label?: string };
  cancel: { enabled: boolean; label?: string };
  keyboard: { enterNext: boolean; tabNext: boolean; autoAddRow: boolean };
  rowActions: { label?: string; delete: boolean; duplicate: boolean };
}

/** Template toolbar/keyboard/cột Thao tác: admin cấu hình trong
 *  grid.toolbar/keyboard/rowActions; mặc định Thêm dòng + nhập theo
 *  importable cũ, Lưu/Huỷ tắt (trang tự có nút nộp), phím tắt bật. */
export function resolveGridToolbar(
  component: FormComponent, locale: Locale,
): ResolvedGridToolbar {
  const grid = component.grid;
  const toolbar = grid?.toolbar;
  const label = (value: unknown) => value === undefined
    ? undefined : resolveLabel(value as never, locale) || undefined;
  return {
    import: toolbar?.import ?? Boolean(grid?.importable),
    importLabel: label(toolbar?.importLabel),
    importFormats: toolbar?.importFormats?.length
      ? toolbar.importFormats : ['csv', 'tsv', 'xlsx'],
    addRow: {
      enabled: toolbar?.addRow?.enabled ?? true,
      label: label(toolbar?.addRow?.label),
    },
    save: {
      enabled: Boolean(toolbar?.save?.enabled),
      label: label(toolbar?.save?.label),
    },
    cancel: {
      enabled: Boolean(toolbar?.cancel?.enabled),
      label: label(toolbar?.cancel?.label),
    },
    keyboard: {
      enterNext: grid?.keyboard?.enterNext ?? true,
      tabNext: grid?.keyboard?.tabNext ?? true,
      autoAddRow: grid?.keyboard?.autoAddRow ?? true,
    },
    rowActions: {
      label: label(grid?.rowActions?.label),
      delete: grid?.rowActions?.delete ?? true,
      duplicate: Boolean(grid?.rowActions?.duplicate),
    },
  };
}

/** Ô kế tiếp theo thứ tự hàng-cột; -1 khi hết (caller tự thêm dòng). */
export function nextGridCellIndex(
  current: number, total: number, backwards: boolean,
): number {
  const next = backwards ? current - 1 : current + 1;
  return next >= 0 && next < total ? next : -1;
}

async function inflateRaw(data: Uint8Array): Promise<Uint8Array> {
  const stream = new Blob([data as BlobPart]).stream()
    .pipeThrough(new DecompressionStream('deflate-raw'));
  return new Uint8Array(await new Response(stream).arrayBuffer());
}

/** Đọc .xlsx tối thiểu (sheet đầu) thành TSV rồi dùng chung
 *  parseGridImport: zip central directory + sharedStrings + sheet XML.
 *  Không thêm thư viện; file hỏng trả []. */
export async function parseGridXlsx(
  buffer: ArrayBuffer, columns: ResolvedGridColumn[],
): Promise<Record<string, unknown>[]> {
  try {
    const bytes = new Uint8Array(buffer);
    const view = new DataView(buffer);
    let eocd = -1;
    for (let i = bytes.length - 22; i >= 0; i -= 1) {
      if (view.getUint32(i, true) === 0x06054b50) { eocd = i; break; }
    }
    if (eocd < 0) return [];
    const count = view.getUint16(eocd + 10, true);
    let offset = view.getUint32(eocd + 16, true);
    const entries = new Map<string, { method: number; size: number; local: number }>();
    const decoder = new TextDecoder();
    for (let i = 0; i < count; i += 1) {
      if (view.getUint32(offset, true) !== 0x02014b50) break;
      const method = view.getUint16(offset + 10, true);
      const size = view.getUint32(offset + 20, true);
      const nameLen = view.getUint16(offset + 28, true);
      const extraLen = view.getUint16(offset + 30, true);
      const commentLen = view.getUint16(offset + 32, true);
      const local = view.getUint32(offset + 42, true);
      const name = decoder.decode(bytes.subarray(offset + 46, offset + 46 + nameLen));
      entries.set(name, { method, size, local });
      offset += 46 + nameLen + extraLen + commentLen;
    }
    const readEntry = async (name: string): Promise<string> => {
      const entry = entries.get(name);
      if (!entry) return '';
      const nameLen = view.getUint16(entry.local + 26, true);
      const extraLen = view.getUint16(entry.local + 28, true);
      const start = entry.local + 30 + nameLen + extraLen;
      const data = bytes.subarray(start, start + entry.size);
      const raw = entry.method === 8 ? await inflateRaw(data) : data;
      return decoder.decode(raw);
    };
    const sharedXml = await readEntry('xl/sharedStrings.xml');
    const shared: string[] = [];
    if (sharedXml) {
      const doc = new DOMParser().parseFromString(sharedXml, 'text/xml');
      doc.querySelectorAll('si').forEach((si) => {
        shared.push([...si.querySelectorAll('t')]
          .map((t) => t.textContent ?? '').join(''));
      });
    }
    const sheetName = [...entries.keys()]
      .find((name) => /^xl\/worksheets\/sheet\d+\.xml$/.test(name));
    if (!sheetName) return [];
    const sheetXml = await readEntry(sheetName);
    const doc = new DOMParser().parseFromString(sheetXml, 'text/xml');
    const lines: string[] = [];
    doc.querySelectorAll('row').forEach((row) => {
      const cells: string[] = [];
      row.querySelectorAll('c').forEach((cell) => {
        const ref = cell.getAttribute('r') ?? '';
        const colLetters = ref.replace(/[0-9]/g, '');
        let col = 0;
        for (const ch of colLetters) col = col * 26 + (ch.charCodeAt(0) - 64);
        const type = cell.getAttribute('t');
        const inline = cell.querySelector('is t')?.textContent;
        const value = cell.querySelector('v')?.textContent ?? '';
        cells[Math.max(0, col - 1)] = inline
          ?? (type === 's' ? (shared[Number(value)] ?? '') : value);
      });
      lines.push(cells.map((cell) => (cell ?? '').replace(/\t/g, ' ')).join('\t'));
    });
    return parseGridImport(lines.join('\n'), columns);
  } catch {
    return [];
  }
}


/** R126 auto width theo nhãn + mẫu dữ liệu (ước lượng ký tự),
 *  kẹp min/max designer cấu hình. */
export function autoGridColumnWidth(
  column: ResolvedGridColumn, rows: readonly Record<string, unknown>[],
): number {
  const longest = rows.slice(0, 100).reduce((max, row) => Math.max(
    max, String(row[column.variable] ?? '').length), column.label.length);
  const estimated = Math.ceil(longest * 7.5) + 36;
  return Math.min(column.maxWidth ?? 420,
    Math.max(column.minWidth ?? 72, estimated));
}
