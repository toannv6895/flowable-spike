import {
  PageColumn,
  PageDatasource,
  PageDatasourceType,
  PageSchema,
} from './schema';

// Logic thuần cho page builder kéo-thả: cột (palette/thêm/sắp xếp/xoá/sửa),
// filter field, datasource theo type, payload deploy /api/pages.
// Không React, không fetch để unit test được.

export interface ColumnPaletteItem {
  name: string;
  label: { vi: string; en: string };
  sortable?: boolean;
}

/** Palette cột: cột trống tự đặt tên + các field hay gặp. */
export const COLUMN_PALETTE: ColumnPaletteItem[] = [
  { name: 'column', label: { vi: 'Cột mới', en: 'New column' } },
  { name: 'key', label: { vi: 'Key', en: 'Key' }, sortable: true },
  { name: 'name', label: { vi: 'Tên', en: 'Name' }, sortable: true },
  { name: 'status', label: { vi: 'Trạng thái', en: 'Status' }, sortable: true },
  { name: 'version', label: { vi: 'Phiên bản', en: 'Version' }, sortable: true },
  { name: 'createdAt', label: { vi: 'Tạo lúc', en: 'Created at' }, sortable: true },
  { name: 'updatedAt', label: { vi: 'Cập nhật lúc', en: 'Updated at' }, sortable: true },
];

export function uniqueColumnName(columns: PageColumn[], base: string): string {
  const taken = new Set(columns.map((column) => column.name));
  if (!taken.has(base)) {
    return base;
  }
  let n = 2;
  while (taken.has(`${base}${n}`)) {
    n += 1;
  }
  return `${base}${n}`;
}

export function createColumn(
  columns: PageColumn[],
  palette: ColumnPaletteItem = COLUMN_PALETTE[0],
): PageColumn {
  return {
    name: uniqueColumnName(columns, palette.name),
    label: { ...palette.label },
    ...(palette.sortable ? { sortable: true } : {}),
  };
}

function clampIndex(index: number, length: number): number {
  return Math.max(0, Math.min(index, length));
}

export function insertColumn(
  columns: PageColumn[],
  column: PageColumn,
  index: number,
): PageColumn[] {
  const at = clampIndex(index, columns.length);
  return [...columns.slice(0, at), column, ...columns.slice(at)];
}

/** Kéo cột từ vị trí from tới điểm chèn index (trước/sau item khi thả). */
export function moveColumnTo(
  columns: PageColumn[],
  from: number,
  index: number,
): PageColumn[] {
  if (from < 0 || from >= columns.length) {
    return columns;
  }
  const target = clampIndex(from < index ? index - 1 : index, columns.length - 1);
  if (target === from) {
    return columns;
  }
  const next = [...columns];
  const [moved] = next.splice(from, 1);
  next.splice(target, 0, moved);
  return next;
}

export function removeColumn(columns: PageColumn[], index: number): PageColumn[] {
  return columns.filter((_, i) => i !== index);
}

export function updateColumn(
  columns: PageColumn[],
  index: number,
  patch: Partial<PageColumn>,
): PageColumn[] {
  return columns.map((column, i) => {
    if (i !== index) {
      return column;
    }
    const next: Record<string, unknown> = { ...column };
    for (const [field, value] of Object.entries(patch)) {
      if (value === undefined) {
        delete next[field];
      } else {
        next[field] = value;
      }
    }
    return next as unknown as PageColumn;
  });
}

export function duplicateColumn(
  columns: PageColumn[],
  index: number,
): { columns: PageColumn[]; index: number } {
  const original = columns[index];
  if (!original) {
    return { columns, index: -1 };
  }
  const clone: PageColumn = {
    ...JSON.parse(JSON.stringify(original)) as PageColumn,
    name: uniqueColumnName(columns, `${original.name}Copy`),
  };
  return { columns: insertColumn(columns, clone, index + 1), index: index + 1 };
}

/** Đổi type datasource, giữ field đã nhập của type đích nếu quay lại. */
export function withDatasourceType(
  datasource: PageDatasource,
  type: PageDatasourceType,
): PageDatasource {
  if (datasource.type === type) {
    return datasource;
  }
  switch (type) {
    case 'slaDefinitions':
      return { type, url: datasource.url };
    case 'masterData':
      return { type, collectionKey: '', url: datasource.url };
    case 'serviceRegistry':
      return { type, serviceKey: '', operationKey: '', url: datasource.url };
    case 'static':
      return { type, items: [], url: datasource.url };
  }
}

/** Payload deploy/validate: bỏ url suy ra (backend tự resolve /data).
 *  Static: frontend giữ `items`, backend contract là `options`.
 *  Backend validator/data service đọc `components[]` chứa một datatable
 *  (như seed slaDefinitionsPage); giữ thêm field phẳng ở cấp page để
 *  normalize phía frontend đọc exportCsv/pollingSeconds/filterField. */
export function pageDefinitionPayload(page: PageSchema): Record<string, unknown> {
  const { url: _url, ...rest } = page.datasource;
  const datasource = rest.type === 'static'
    ? { type: 'static' as const, options: rest.items }
    : rest;
  const options = {
    filterField: page.filterField ?? 'keyword',
    ...(page.exportCsv ? { exportCsv: true } : {}),
    ...(page.sorts && page.sorts.length > 0 ? { sorts: page.sorts } : {}),
    ...(page.pollingSeconds && page.pollingSeconds > 0
      ? { pollingSeconds: page.pollingSeconds }
      : {}),
  };
  return {
    key: page.key,
    name: page.name,
    columns: page.columns,
    ...options,
    datasource,
    components: [{
      id: 'table',
      type: 'datatable',
      label: page.name,
      columns: page.columns,
      datasource,
      ...options,
    }],
  };
}

/** Kiểm tra local trước khi gọi validate backend. */
export function localPageProblems(page: PageSchema): string[] {
  const problems: string[] = [];
  if (!page.key.trim()) {
    problems.push('Key page không được trống.');
  }
  if (page.columns.length === 0) {
    problems.push('Page cần ít nhất một cột.');
  }
  const names = new Set<string>();
  for (const column of page.columns) {
    if (!column.name.trim()) {
      problems.push('Có cột chưa đặt name (field).');
    } else if (names.has(column.name)) {
      problems.push(`Cột "${column.name}" bị trùng name.`);
    }
    names.add(column.name);
  }
  const sortFields = new Set<string>();
  for (const sort of page.sorts ?? []) {
    if (!page.columns.some((column) => column.name === sort.field)) {
      problems.push(`Cột sort phụ "${sort.field}" không có trong danh sách cột.`);
    } else if (sortFields.has(sort.field)) {
      problems.push(`Cột sort phụ "${sort.field}" bị trùng.`);
    }
    sortFields.add(sort.field);
  }
  const ds = page.datasource;
  if (ds.type === 'masterData' && !ds.collectionKey.trim()) {
    problems.push('Datasource masterData cần collectionKey.');
  }
  if (ds.type === 'serviceRegistry' && (!ds.serviceKey.trim() || !ds.operationKey.trim())) {
    problems.push('Datasource serviceRegistry cần serviceKey và operationKey.');
  }
  return problems;
}

/** Parse JSON object cho parameters/static items trong UI; lỗi trả message. */
export function parseJsonObject(
  text: string,
): { value: Record<string, unknown> | null; error: string | null } {
  if (!text.trim()) {
    return { value: {}, error: null };
  }
  try {
    const parsed: unknown = JSON.parse(text);
    if (typeof parsed !== 'object' || parsed === null || Array.isArray(parsed)) {
      return { value: null, error: 'Phải là JSON object {…}.' };
    }
    return { value: parsed as Record<string, unknown>, error: null };
  } catch (error) {
    return {
      value: null,
      error: `JSON sai cú pháp: ${error instanceof Error ? error.message : String(error)}`,
    };
  }
}

export function parseStaticItems(
  text: string,
): { value: Record<string, unknown>[] | null; error: string | null } {
  if (!text.trim()) {
    return { value: [], error: null };
  }
  try {
    const parsed: unknown = JSON.parse(text);
    if (!Array.isArray(parsed)
      || parsed.some((item) => typeof item !== 'object' || item === null || Array.isArray(item))) {
      return { value: null, error: 'Phải là JSON array các object [{…}, …].' };
    }
    return { value: parsed as Record<string, unknown>[], error: null };
  } catch (error) {
    return {
      value: null,
      error: `JSON sai cú pháp: ${error instanceof Error ? error.message : String(error)}`,
    };
  }
}

export function blankPage(key: string, name: string): PageSchema {
  return {
    key,
    name: { vi: name, en: name },
    datasource: { type: 'slaDefinitions' },
    filterField: 'keyword',
    columns: [
      { name: 'key', label: { vi: 'Key', en: 'Key' }, sortable: true },
      { name: 'name', label: { vi: 'Tên', en: 'Name' }, sortable: true },
    ],
  };
}
