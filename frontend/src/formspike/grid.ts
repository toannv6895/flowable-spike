import type { FormComponent, GridColumnConfig } from './schema';
import { resolveLabel, type Locale } from './schema';

// Logic thuần cho grid master-detail (subform repeat, display=grid):
// cột suy từ component con (variable=tên trường, label=tên cột,
// type=kiểu ô, required/validations giữ nguyên), grid.columns chỉ
// ghi đè nhãn/độ rộng/căn/tổng. Không fetch, unit test được.

export interface ResolvedGridColumn {
  variable: string;
  label: string;
  width?: number;
  align?: 'left' | 'center' | 'right';
  total: boolean;
  required: boolean;
  component: FormComponent;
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
        width: over?.width,
        align: over?.align
          ?? (child.type === 'number' ? 'right' as const : undefined),
        total: Boolean(over?.total),
        required: Boolean(child.required),
        component: child,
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
  const min = component.grid?.minRows;
  const max = component.grid?.maxRows;
  if (min !== undefined && count < min) return 'min';
  if (max !== undefined && count > max) return 'max';
  return null;
}
