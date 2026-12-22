import { ConditionalRule, PageColumn } from './schema';

export type Row = Record<string, unknown>;

/** Lựa chọn cột runtime của user: thứ tự + cột đang hiện. */
export interface ColumnConfig {
  order: string[];
  visible: string[];
}

export interface TableFavorite {
  name: string;
  columns?: ColumnConfig;
  sortField?: string;
  sortDir?: 'asc' | 'desc';
  keyword?: string;
  columnFilters?: Record<string, string>;
}

export interface TablePreference {
  columns?: ColumnConfig;
  favorites?: TableFavorite[];
}

export function cellText(value: unknown): string {
  if (value === null || value === undefined) return '';
  if (typeof value === 'boolean') return value ? '✓' : '—';
  if (typeof value === 'object') return JSON.stringify(value);
  return String(value);
}

export function rowField(row: Row, field: string): unknown {
  let current: unknown = row;
  for (const segment of field.split('.')) {
    if (!current || typeof current !== 'object') return undefined;
    current = (current as Row)[segment];
  }
  return current;
}

/** Template custom cell an toàn: chỉ {{ $item.field }} / {{ field }}. */
export function renderCellTemplate(template: string, row: Row): string {
  return template.replace(
    /\{\{\s*(?:\$item\.)?([A-Za-z_][A-Za-z0-9_.]*)\s*\}\}/g,
    (_m, field: string) => cellText(rowField(row, field)));
}

export function formatLocalDate(value: unknown, format?: string): string {
  if (value === null || value === undefined || value === '') return '';
  const date = value instanceof Date ? value : new Date(String(value));
  if (Number.isNaN(date.getTime())) return cellText(value);
  const pad = (n: number) => String(n).padStart(2, '0');
  const pattern = format && /[DMYHms]/.test(format) ? format : 'DD/MM/YYYY HH:mm';
  return pattern
    .replace('YYYY', String(date.getFullYear()))
    .replace('MM', pad(date.getMonth() + 1))
    .replace('DD', pad(date.getDate()))
    .replace('HH', pad(date.getHours()))
    .replace('mm', pad(date.getMinutes()))
    .replace('ss', pad(date.getSeconds()));
}

export function formatNumberCell(
  value: unknown, format?: string, currency = false, locale: 'vi' | 'en' = 'vi',
): string {
  const num = typeof value === 'number' ? value : Number(value);
  if (value === null || value === undefined || value === '' || Number.isNaN(num)) {
    return cellText(value);
  }
  const decimals = format !== undefined && /^\d+$/.test(format)
    ? Math.min(6, Number(format)) : currency ? 0 : undefined;
  return new Intl.NumberFormat(locale === 'vi' ? 'vi-VN' : 'en-US', {
    ...(currency ? { style: 'currency' as const, currency: locale === 'vi' ? 'VND' : 'USD' } : {}),
    ...(decimals !== undefined
      ? { minimumFractionDigits: decimals, maximumFractionDigits: decimals } : {}),
  }).format(num);
}

export function badgeColor(column: PageColumn, value: unknown): string {
  const mapped = column.badgeColors?.[cellText(value)];
  if (mapped) return mapped;
  return 'blue';
}

export function ruleMatches(rule: ConditionalRule, row: Row): boolean {
  const raw = rowField(row, rule.field);
  const text = cellText(raw).toLowerCase();
  const expected = (rule.value ?? '').toLowerCase();
  switch (rule.operator) {
    case 'empty': return raw === null || raw === undefined || text === '';
    case 'notEmpty': return !(raw === null || raw === undefined || text === '');
    case 'eq': return text === expected;
    case 'neq': return text !== expected;
    case 'contains': return text.includes(expected);
    case 'gt': return Number(raw) > Number(rule.value);
    case 'lt': return Number(raw) < Number(rule.value);
    default: return false;
  }
}

/** Style cho ô/dòng từ conditional rules (rule sau thắng rule trước). */
export function conditionalStyle(
  rules: ConditionalRule[] | undefined, row: Row, columnName?: string,
): { color?: string; background?: string; badgeColor?: string } {
  const style: { color?: string; background?: string; badgeColor?: string } = {};
  for (const rule of rules ?? []) {
    const applies = columnName === undefined
      ? !rule.column
      : !rule.column || rule.column === columnName;
    if (!applies || !ruleMatches(rule, row)) continue;
    if (rule.color) style.color = rule.color;
    if (rule.background) style.background = rule.background;
    if (rule.badgeColor) style.badgeColor = rule.badgeColor;
  }
  return style;
}

/** Áp cấu hình cột của user lên schema columns (giữ cột mới ở cuối). */
export function applyColumnConfig(
  columns: PageColumn[], config?: ColumnConfig,
): PageColumn[] {
  if (!config) return columns.filter((c) => !c.hidden);
  const byName = new Map(columns.map((c) => [c.name, c]));
  const ordered: PageColumn[] = [];
  for (const name of config.order) {
    const column = byName.get(name);
    if (column && config.visible.includes(name)) ordered.push(column);
  }
  for (const column of columns) {
    if (!config.order.includes(column.name) && !column.hidden
      && !ordered.includes(column)) {
      ordered.push(column);
    }
  }
  return ordered;
}

export function defaultColumnConfig(columns: PageColumn[]): ColumnConfig {
  return {
    order: columns.map((c) => c.name),
    visible: columns.filter((c) => !c.hidden).map((c) => c.name),
  };
}

export interface RowGroup { value: string; label: string; rows: Row[]; total?: number }

/** Gom dòng trang hiện tại theo groupBy; total lấy từ metadata server. */
export function groupRows(
  rows: Row[], groupBy: string,
  labels?: Record<string, string>,
  serverGroups?: { value: string; count: number }[],
): RowGroup[] {
  const groups = new Map<string, RowGroup>();
  for (const row of rows) {
    const value = cellText(rowField(row, groupBy));
    let group = groups.get(value);
    if (!group) {
      group = {
        value,
        label: labels?.[value] ?? (value || '—'),
        rows: [],
        total: serverGroups?.find((g) => g.value === value)?.count,
      };
      groups.set(value, group);
    }
    group.rows.push(row);
  }
  return [...groups.values()];
}

export function expandableVisible(
  expandableWhen: string | undefined, row: Row,
): boolean {
  if (!expandableWhen) return true;
  const [field, ...rest] = expandableWhen.split('=');
  const raw = rowField(row, field.trim());
  if (rest.length === 0) return raw !== null && raw !== undefined && cellText(raw) !== '';
  return cellText(raw).toLowerCase() === rest.join('=').trim().toLowerCase();
}

export function rowKeyOf(row: Row, index: number): string {
  const id = row.id ?? row.key ?? row.taskId ?? row.caseInstanceId
    ?? row.processInstanceId;
  if (id !== undefined && id !== null && id !== '') return `${cellText(id)}`;
  // Không id: khoá theo nội dung + vị trí (antd bỏ tham số index của
  // rowKey nên nơi gọi tự tính index qua indexOf).
  let hash = 0;
  const text = JSON.stringify(row);
  for (let i = 0; i < text.length; i++) {
    hash = (hash * 31 + text.charCodeAt(i)) | 0;
  }
  return `row-${index}-${hash}`;
}
