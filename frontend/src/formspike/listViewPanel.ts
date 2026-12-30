import type {
  ConditionalRule, FormQuery, LocalizedText, PageColumn, PageSort,
} from './schema';

// Logic thuần cho panel ListView/DataGrid (T3): một nguồn giới hạn dùng
// chung panel + normalize + runtime, khớp validator backend:
// - pollingSeconds: 0/trống = tắt, bật thì 5..3600 (BE Page/Form chặn
//   1-4, runtime clampPollingSeconds cũng sàn 5/trần 3600). Panel cũ
//   min=0 cho nhập 1-4 rồi save bị reject; nay canonical hoá ngay.
// - pageSize/pageSizeOptions: 1..200 (BE pageSize 1..200).
// - cột width/minWidth/maxWidth: 24..2000 (BE validateColumns).
// - sorts tối đa 5, query filters tối đa 20 (FormQueryTableService).
export const POLLING_MIN_SECONDS = 5;
export const POLLING_MAX_SECONDS = 3600;
export const PAGE_SIZE_MIN = 1;
export const PAGE_SIZE_MAX = 200;
export const COLUMN_WIDTH_MIN = 24;
export const COLUMN_WIDTH_MAX = 2000;
export const MAX_SORTS = 5;
export const MAX_QUERY_FILTERS = 20;
export const QUERY_OPERATORS = [
  'eq', 'ne', 'gt', 'gte', 'lt', 'lte', 'contains', 'notContains',
  'startsWith', 'endsWith', 'in', 'notIn', 'between', 'empty', 'notEmpty',
] as const;

/** Giá trị polling canonical: tắt -> undefined; 1-4 -> 5 (giá trị runtime
 *  thực chạy), >3600 -> 3600. Không bao giờ trả 1-4 để save bị reject. */
export function canonicalPollingSeconds(
  value: number | undefined | null,
): number | undefined {
  if (typeof value !== 'number' || !Number.isFinite(value) || value <= 0) {
    return undefined;
  }
  return Math.max(
    POLLING_MIN_SECONDS, Math.min(POLLING_MAX_SECONDS, Math.round(value)));
}

export function parsePollingInput(text: string): number | undefined {
  const trimmed = text.trim();
  if (!trimmed) return undefined;
  return canonicalPollingSeconds(Number(trimmed));
}

/** pageSizeOptions canonical: số nguyên 1..200, bỏ trùng giữ thứ tự. */
export function canonicalPageSizeOptions(
  raw: unknown,
): number[] | undefined {
  if (!Array.isArray(raw)) return undefined;
  const seen = new Set<number>();
  const out: number[] = [];
  for (const item of raw) {
    const n = typeof item === 'number' ? item : Number(item);
    if (!Number.isFinite(n)) continue;
    const v = Math.max(PAGE_SIZE_MIN,
      Math.min(PAGE_SIZE_MAX, Math.round(n)));
    if (!seen.has(v)) { seen.add(v); out.push(v); }
  }
  return out.length ? out : undefined;
}

export function parsePageSizeOptionsInput(
  text: string,
): number[] | undefined {
  return canonicalPageSizeOptions(
    text.split(/[,\s]+/).filter(Boolean).map(Number));
}

export function formatPageSizeOptions(
  options: number[] | undefined,
): string {
  return (options ?? []).join(', ');
}

/** sorts canonical: field hợp lệ, direction asc/desc, tối đa 5, một
 *  field chỉ một sort (sort sau cùng field bị bỏ, giữ sort đầu). */
export function canonicalSorts(raw: unknown): PageSort[] | undefined {
  if (!Array.isArray(raw)) return undefined;
  const seen = new Set<string>();
  const out: PageSort[] = [];
  for (const item of raw) {
    let field = '';
    let direction: 'asc' | 'desc' = 'asc';
    if (typeof item === 'string') {
      const [f, d] = item.split(':');
      field = (f ?? '').trim();
      direction = d?.trim() === 'desc' ? 'desc' : 'asc';
    } else if (item && typeof item === 'object') {
      const rec = item as Record<string, unknown>;
      field = String(rec.field ?? rec.name ?? '').trim();
      direction = rec.direction === 'desc' || rec.dir === 'desc'
        ? 'desc' : 'asc';
    }
    if (!/^[A-Za-z_][A-Za-z0-9_.]*$/.test(field) || seen.has(field)) continue;
    seen.add(field);
    out.push({ field, direction });
    if (out.length >= MAX_SORTS) break;
  }
  return out.length ? out : undefined;
}

export function clampColumnWidth(
  value: number | undefined | null,
): number | undefined {
  if (typeof value !== 'number' || !Number.isFinite(value) || value <= 0) {
    return undefined;
  }
  return Math.max(
    COLUMN_WIDTH_MIN, Math.min(COLUMN_WIDTH_MAX, Math.round(value)));
}

/** minWidth không vượt maxWidth (và ngược lại) khi cả hai cùng khai. */
export function canonicalColumnWidths(column: PageColumn): PageColumn {
  const minWidth = clampColumnWidth(column.minWidth);
  const maxWidth = clampColumnWidth(column.maxWidth);
  const width = clampColumnWidth(column.width);
  const next: PageColumn = { ...column };
  if (width !== undefined) next.width = width; else delete next.width;
  if (minWidth !== undefined) {
    next.minWidth = maxWidth !== undefined
      ? Math.min(minWidth, maxWidth) : minWidth;
  } else delete next.minWidth;
  if (maxWidth !== undefined) {
    next.maxWidth = minWidth !== undefined
      ? Math.max(maxWidth, minWidth) : maxWidth;
  } else delete next.maxWidth;
  return next;
}

/** valueLabels text <-> map: mỗi cặp `value=Nhãn VI|Label EN`, cách
 *  nhau bằng dấu phẩy; thiếu |EN thì nhãn dùng cho cả hai locale. */
export function parseValueLabelsInput(
  text: string,
): Record<string, LocalizedText> | undefined {
  const out: Record<string, LocalizedText> = {};
  for (const pair of text.split(',')) {
    const eq = pair.indexOf('=');
    if (eq <= 0) continue;
    const key = pair.slice(0, eq).trim();
    const rest = pair.slice(eq + 1).trim();
    if (!key || !rest) continue;
    const [vi, en] = rest.split('|').map((s) => s.trim());
    out[key] = en ? { vi: vi || en, en } : { vi, en: vi };
  }
  return Object.keys(out).length ? out : undefined;
}

export function formatValueLabels(
  labels: Record<string, LocalizedText> | undefined,
): string {
  return Object.entries(labels ?? {}).map(([key, label]) => {
    if (typeof label === 'string') return `${key}=${label}`;
    const vi = label.vi ?? label.en ?? '';
    const en = label.en ?? label.vi ?? '';
    return vi === en ? `${key}=${vi}` : `${key}=${vi}|${en}`;
  }).join(',');
}

/** badgeColors text <-> map (cùng cú pháp panel cột hiện tại). */
export function parseBadgeColorsInput(
  text: string,
): Record<string, string> | undefined {
  const out: Record<string, string> = {};
  for (const pair of text.split(',')) {
    const eq = pair.indexOf('=');
    if (eq <= 0) continue;
    const key = pair.slice(0, eq).trim();
    const color = pair.slice(eq + 1).trim();
    if (key && color) out[key] = color;
  }
  return Object.keys(out).length ? out : undefined;
}

export function formatBadgeColors(
  colors: Record<string, string> | undefined,
): string {
  return Object.entries(colors ?? {})
    .map(([k, v]) => `${k}=${v}`).join(',');
}

export type StaticItemsParse =
  | { ok: true; items: Record<string, unknown>[] }
  | { ok: false; error: 'json' | 'notArray' | 'notObjectRows' };

/** Static items editor: JSON mảng object; sai cú pháp/kiểu thì không
 *  patch (giữ text cho người dùng sửa), không mất dữ liệu cũ. */
export function parseStaticItemsInput(text: string): StaticItemsParse {
  const trimmed = text.trim();
  if (!trimmed) return { ok: true, items: [] };
  let parsed: unknown;
  try {
    parsed = JSON.parse(trimmed);
  } catch {
    return { ok: false, error: 'json' };
  }
  if (!Array.isArray(parsed)) return { ok: false, error: 'notArray' };
  if (parsed.some((row) => !row || typeof row !== 'object'
      || Array.isArray(row))) {
    return { ok: false, error: 'notObjectRows' };
  }
  return { ok: true, items: parsed as Record<string, unknown>[] };
}

export function formatStaticItems(
  items: Record<string, unknown>[] | undefined,
): string {
  return JSON.stringify(items ?? [], null, 1);
}

/** Giá trị filter query từ text: true/false/số giữ kiểu, còn lại chuỗi;
 *  operator mảng (in/notIn/between) tách phẩy thành mảng scalar. */
export function coerceQueryFilterValue(
  text: string, operator: string,
): unknown {
  const scalar = (raw: string): unknown => {
    const t = raw.trim();
    if (t === 'true') return true;
    if (t === 'false') return false;
    if (t !== '' && !Number.isNaN(Number(t))) return Number(t);
    return raw;
  };
  if (operator === 'empty' || operator === 'notEmpty') return '';
  if (operator === 'in' || operator === 'notIn'
      || operator === 'between') {
    return text.split(',').map((s) => s.trim()).filter(Boolean)
      .map(scalar);
  }
  return scalar(text);
}

export function formatQueryFilterValue(value: unknown): string {
  if (Array.isArray(value)) return value.map(String).join(',');
  return value === null || value === undefined ? '' : String(value);
}

/** Query canonical trước khi patch: source whitelist, filters trần 20,
 *  operator whitelist (lạ -> eq), definitionKey trim. */
export function canonicalQuery(query: FormQuery): FormQuery {
  return {
    source: query.source === 'processVariables'
      ? 'processVariables' : 'dataObject',
    ...(query.definitionKey?.trim()
      ? { definitionKey: query.definitionKey.trim() } : {}),
    filters: (query.filters ?? []).slice(0, MAX_QUERY_FILTERS)
      .map((filter) => ({
        ...filter,
        field: filter.field.trim(),
        operator: (QUERY_OPERATORS as readonly string[])
          .includes(filter.operator) ? filter.operator : 'eq',
      })),
  };
}

/** badgeColor của conditional rule: cùng pattern style BE cho phép. */
export function canonicalBadgeColor(
  value: string | undefined,
): string | undefined {
  const trimmed = value?.trim();
  if (!trimmed) return undefined;
  return /^[A-Za-z0-9#(),. %]{1,40}$/.test(trimmed) ? trimmed : undefined;
}

export function patchRuleBadgeColor(
  rule: ConditionalRule, value: string,
): ConditionalRule {
  const badgeColor = canonicalBadgeColor(value);
  const next = { ...rule };
  if (badgeColor) next.badgeColor = badgeColor;
  else delete next.badgeColor;
  return next;
}
