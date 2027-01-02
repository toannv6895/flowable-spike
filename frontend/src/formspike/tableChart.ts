import { resolveTemplateValue } from './expression';
import type {
  ChartConfig, FormComponent, PageColumn, TableConfig,
} from './schema';

// R57: logic thuần cho table/chart editor kiểu Retool/Appsmith —
// format preset cột, format giá trị chart, sort mặc định, reset cột.

export const COLUMN_FORMAT_PRESETS = [
  { id: 'text', label: 'Văn bản' },
  { id: 'currency', label: 'Tiền (VND)' },
  { id: 'number', label: 'Số' },
  { id: 'percent', label: 'Phần trăm' },
  { id: 'date', label: 'Ngày' },
  { id: 'datetime', label: 'Ngày giờ' },
  { id: 'status', label: 'Trạng thái' },
] as const;
export type ColumnFormatPreset =
  (typeof COLUMN_FORMAT_PRESETS)[number]['id'];

/** Áp preset format vào cột, giữ tên/nhãn/width/sort/filter. */
export function applyColumnFormatPreset(
  column: PageColumn, preset: ColumnFormatPreset,
): PageColumn {
  const base = { ...column, format: undefined, badgeColors: undefined,
    date: undefined, numeric: undefined };
  switch (preset) {
    case 'currency':
      return { ...base, cellType: 'currency', align: 'right',
        numeric: { kind: 'currency' as const, decimals: 0 } };
    case 'number':
      return { ...base, cellType: 'number', align: 'right',
        numeric: { kind: 'float' as const, decimals: 0 } };
    case 'percent':
      return { ...base, cellType: 'percent', align: 'right',
        numeric: { kind: 'percent' as const, decimals: 1 } };
    case 'date':
      return { ...base, cellType: 'localDate',
        date: { format: 'dd/MM/yyyy' } };
    case 'datetime':
      return { ...base, cellType: 'localDate',
        date: { format: 'dd/MM/yyyy HH:mm', showTime: true } };
    case 'status':
      return { ...base, cellType: 'badge', align: 'center',
        badgeColors: { APPROVED: 'green', PENDING: 'gold',
          REJECTED: 'red', DRAFT: 'default' } };
    default:
      return { ...base, cellType: undefined, align: undefined };
  }
}

/** Preset đang khớp cấu hình cột (để select hiện đúng). */
export function columnFormatPreset(column: PageColumn): ColumnFormatPreset {
  if (column.cellType === 'currency') return 'currency';
  if (column.cellType === 'badge') return 'status';
  if (column.cellType === 'localDate') {
    return column.date?.showTime
      || (column.date?.format ?? column.format)?.includes('HH')
      ? 'datetime' : 'date';
  }
  if (column.cellType === 'percent'
    || column.numeric?.kind === 'percent') return 'percent';
  if (column.cellType === 'number') {
    return column.format?.includes('%') ? 'percent' : 'number';
  }
  return 'text';
}

/** Reset cột về mặc định, giữ tên + nhãn. */
export function resetColumn(column: PageColumn): PageColumn {
  return { name: column.name, label: column.label };
}

/** Format giá trị chart theo cấu hình series. */
export function formatChartValue(
  value: number, config?: ChartConfig,
): string {
  if (!Number.isFinite(value)) return '—';
  switch (config?.valueFormat) {
    case 'currency':
      return `${new Intl.NumberFormat('vi-VN').format(value)} ₫`;
    case 'percent':
      return `${new Intl.NumberFormat('vi-VN',
        { maximumFractionDigits: 1 }).format(value)}%`;
    case 'compact':
      return new Intl.NumberFormat('vi-VN',
        { notation: 'compact', maximumFractionDigits: 1 }).format(value);
    default:
      return new Intl.NumberFormat('vi-VN',
        { maximumFractionDigits: 2 }).format(value);
  }
}

/** Sort mặc định hợp lệ từ tableConfig (field phải là cột thật). */
export function defaultTableSort(
  config: TableConfig | undefined, columns: PageColumn[],
): { field: string; dir: 'asc' | 'desc' } | null {
  const field = config?.defaultSortField;
  if (!field || !columns.some((column) => column.name === field)) {
    return null;
  }
  return { field, dir: config?.defaultSortDir ?? 'asc' };
}

/** R58 fx hàng phụ editor chuyên biệt: text chứa {{expr}} (tên
 *  chuỗi/trục chart) đánh giá với values runtime; lỗi -> giữ nguyên
 *  mẫu để không hiện trắng. */
export function resolveFxText(
  template: string | undefined,
  values: Record<string, unknown> = {},
): string | undefined {
  if (!template) return undefined;
  if (!template.includes('{{')) return template;
  const resolved = resolveTemplateValue(template, values);
  return typeof resolved === 'string' && resolved.trim()
    ? resolved : template;
}

/** R58 fx số dòng/trang bảng: propertyExpressions.pageSize thắng
 *  pageSize tĩnh; kẹp 1..200, lỗi -> giá trị tĩnh/mặc định. */
export function fxPageSize(
  component: FormComponent,
  values: Record<string, unknown> = {},
  fallback = 5,
): number {
  const expr = component.propertyExpressions?.pageSize?.trim();
  if (expr) {
    const resolved = resolveTemplateValue(`{{${expr}}}`, values);
    if (typeof resolved === 'number' && Number.isFinite(resolved)
      && resolved > 0) {
      return Math.min(200, Math.max(1, Math.round(resolved)));
    }
  }
  const base = component.pageSize;
  return typeof base === 'number' && Number.isFinite(base) && base > 0
    ? Math.min(200, Math.round(base)) : fallback;
}
