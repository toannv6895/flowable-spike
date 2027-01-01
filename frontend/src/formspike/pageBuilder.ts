import { t as tr } from '../i18n';
import {
  PageBlock,
  PageBlockType,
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
    case 'dataObject':
      return { type, definitionKey: '', url: datasource.url };
    case 'query':
      return {
        type,
        query: { source: 'dataObject', definitionKey: '', filters: [] },
        url: datasource.url,
      };
    case 'queryModel':
      return { type, queryKey: '', url: datasource.url };
    case 'registry':
      return { type, sourceId: '', fields: [], url: datasource.url };
    case 'tasks':
    case 'cases':
    case 'processes':
      return { type, url: datasource.url };
    default:
      // Type lạ giữ nguyên tên, chỉ giữ url suy ra.
      return { type, url: datasource.url } as PageDatasource;
  }
}

/** Payload deploy/validate: bỏ url suy ra (backend tự resolve /data).
 *  Static: frontend giữ `items`, backend contract là `options`.
 *  Backend validator/data service đọc `components[]` chứa một datatable
 *  (như seed slaDefinitionsPage); giữ thêm field phẳng ở cấp page để
 *  normalize phía frontend đọc exportCsv/pollingSeconds/filterField. */
function datasourcePayload(datasource: PageDatasource): Record<string, unknown> {
  const { url: _url, ...rest } = datasource;
  if (rest.type !== 'static') return { ...rest };
  const { items, ...staticRest } = rest;
  return { ...staticRest, type: 'static' as const, options: items };
}

export function pageDefinitionPayload(page: PageSchema): Record<string, unknown> {
  const datasource = datasourcePayload(page.datasource);
  const options = {
    filterField: page.filterField ?? 'keyword',
    ...(page.exportCsv ? { exportCsv: true } : {}),
    ...(page.sorts && page.sorts.length > 0 ? { sorts: page.sorts } : {}),
    ...(page.pollingSeconds && page.pollingSeconds > 0
      ? { pollingSeconds: page.pollingSeconds }
      : {}),
  };
  const blocks = effectiveBlocks(page);
  return {
    key: page.key,
    name: page.name,
    columns: page.columns,
    ...options,
    datasource,
    ...(page.favorite ? { favorite: true } : {}),
    ...(page.scopeType && page.scopeType !== 'none'
      ? { scopeType: page.scopeType, scopeFormKey: page.scopeFormKey }
      : {}),
    components: blocks.map((block) => ({
      ...block,
      ...(block.datasource
        ? { datasource: datasourcePayload(block.datasource) }
        : {}),
    })),
  };
}

/** Kiểm tra local trước khi gọi validate backend. */
export function localPageProblems(page: PageSchema): string[] {
  const problems: string[] = [];
  if (!page.key.trim()) {
    problems.push(tr('form.pageKeyMustNotBeBlank'));
  }
  if (page.columns.length === 0) {
    problems.push(tr('form.pageNeedsAtLeastOneColumn'));
  }
  const names = new Set<string>();
  for (const column of page.columns) {
    if (!column.name.trim()) {
      problems.push(tr('form.aColumnHasNoNameField'));
    } else if (names.has(column.name)) {
      problems.push(tr('form.columnHasADuplicateName', [column.name]));
    }
    names.add(column.name);
  }
  const sortFields = new Set<string>();
  for (const sort of page.sorts ?? []) {
    if (!page.columns.some((column) => column.name === sort.field)) {
      problems.push(tr('form.secondarySortColumnIsNotInThe', [sort.field]));
    } else if (sortFields.has(sort.field)) {
      problems.push(tr('form.secondarySortColumnIsDuplicated', [sort.field]));
    }
    sortFields.add(sort.field);
  }
  const ds = page.datasource;
  if (ds.type === 'masterData' && !ds.collectionKey.trim()) {
    problems.push(tr('form.datasourceMasterDataNeedsCollectionKey'));
  }
  if (ds.type === 'serviceRegistry' && (!ds.serviceKey.trim() || !ds.operationKey.trim())) {
    problems.push(tr('form.datasourceServiceRegistryNeedsServiceKeyAndOperation'));
  }
  if (ds.type === 'dataObject' && !ds.definitionKey.trim()) {
    problems.push(tr('form.datasourceDataObjectNeedsDefinitionKey'));
  }
  const ids = new Set<string>();
  for (const block of effectiveBlocks(page)) {
    if (ids.has(block.id)) problems.push(tr('form.blockHasADuplicateId', [block.id]));
    ids.add(block.id);
    const span = block.span ?? 12;
    const offset = block.offset ?? 0;
    if (span < 1 || span > 12 || offset < 0 || offset > 11 || span + offset > 12) {
      problems.push(tr('form.blockHasAnInvalidSpanOffset12', [block.id]));
    }
    if (['datatable', 'chart', 'kpi', 'list'].includes(block.type) && !block.datasource) {
      problems.push(tr('form.blockNeedsADatasource', [block.id]));
    }
    if (block.type === 'kpi' && block.aggregate && block.aggregate !== 'count'
      && !block.valueField?.trim()) {
      problems.push(tr('form.kPIBlockSumAvgNeedsAValueField', [block.id]));
    }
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
      return { value: null, error: tr('form.mustBeAJSONObject') };
    }
    return { value: parsed as Record<string, unknown>, error: null };
  } catch (error) {
    return {
      value: null,
      error: tr('form.jSONSyntaxError', [error instanceof Error ? error.message : String(error)]),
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
      return { value: null, error: tr('form.mustBeAJSONArrayOfObjects') };
    }
    return { value: parsed as Record<string, unknown>[], error: null };
  } catch (error) {
    return {
      value: null,
      error: tr('form.jSONSyntaxError', [error instanceof Error ? error.message : String(error)]),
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

// ---------- Block layout (page nhiều block, lưới 12 cột) ----------

export interface BlockPaletteItem {
  type: PageBlockType;
  label: { vi: string; en: string };
  span: number;
  icon: string;
}

export const BLOCK_PALETTE: BlockPaletteItem[] = [
  { type: 'heading', label: { vi: 'Tiêu đề', en: 'Heading' }, span: 12, icon: 'H' },
  { type: 'text', label: { vi: 'Văn bản', en: 'Text' }, span: 12, icon: '¶' },
  { type: 'kpi', label: { vi: 'KPI / thống kê', en: 'KPI / statistic' }, span: 4, icon: '#' },
  { type: 'chart', label: { vi: 'Biểu đồ', en: 'Chart' }, span: 6, icon: '▥' },
  { type: 'datatable', label: { vi: 'Bảng dữ liệu', en: 'Datatable' }, span: 12, icon: '▦' },
  { type: 'list', label: { vi: 'Danh sách', en: 'List' }, span: 6, icon: '☰' },
  { type: 'detail', label: { vi: 'Chi tiết scope', en: 'Scope detail' }, span: 8, icon: '▤' },
  { type: 'filterBar', label: { vi: 'Thanh lọc', en: 'Filter bar' }, span: 12, icon: '⧩' },
];

/** Blocks hiệu lực: page cũ không blocks = một datatable span 12. */
export function effectiveBlocks(page: PageSchema): PageBlock[] {
  if (page.blocks && page.blocks.length > 0) return page.blocks;
  return [{
    id: 'table', type: 'datatable', label: page.name, span: 12,
    datasource: page.datasource, columns: page.columns,
    filterField: page.filterField, exportCsv: page.exportCsv,
    sorts: page.sorts, pollingSeconds: page.pollingSeconds,
  }];
}

export function createBlock(
  blocks: PageBlock[], item: BlockPaletteItem, page: PageSchema,
): PageBlock {
  const base: string = item.type;
  let id = base;
  let n = 2;
  const taken = new Set(blocks.map((b) => b.id));
  while (taken.has(id)) { id = `${base}${n}`; n += 1; }
  const block: PageBlock = {
    id, type: item.type, label: { ...item.label }, span: item.span,
  };
  if (['datatable', 'chart', 'kpi', 'list'].includes(item.type)) {
    block.datasource = page.datasource;
  }
  if (item.type === 'datatable' || item.type === 'list') {
    block.columns = page.columns;
  }
  if (item.type === 'chart') {
    block.chartType = 'bar'; block.labelField = 'name'; block.valueField = 'version';
  }
  if (item.type === 'kpi') block.aggregate = 'count';
  if (item.type === 'text') block.text = { vi: 'Nội dung…', en: 'Content…' };
  return block;
}

export function insertBlock(blocks: PageBlock[], block: PageBlock, index: number): PageBlock[] {
  const at = Math.max(0, Math.min(index, blocks.length));
  return [...blocks.slice(0, at), block, ...blocks.slice(at)];
}

export function moveBlockTo(blocks: PageBlock[], from: number, index: number): PageBlock[] {
  if (from < 0 || from >= blocks.length) return blocks;
  const target = Math.max(0, Math.min(from < index ? index - 1 : index, blocks.length - 1));
  if (target === from) return blocks;
  const next = [...blocks];
  const [moved] = next.splice(from, 1);
  next.splice(target, 0, moved);
  return next;
}

export function removeBlock(blocks: PageBlock[], index: number): PageBlock[] {
  return blocks.filter((_, i) => i !== index);
}

export function updateBlock(
  blocks: PageBlock[], index: number, patch: Partial<PageBlock>,
): PageBlock[] {
  return blocks.map((block, i) => {
    if (i !== index) return block;
    const next: Record<string, unknown> = { ...block };
    for (const [field, value] of Object.entries(patch)) {
      if (value === undefined) delete next[field];
      else next[field] = value;
    }
    return next as unknown as PageBlock;
  });
}

export function duplicateBlock(
  blocks: PageBlock[], index: number,
): { blocks: PageBlock[]; index: number } {
  const original = blocks[index];
  if (!original) return { blocks, index: -1 };
  const clone = JSON.parse(JSON.stringify(original)) as PageBlock;
  let id = `${original.id}Copy`;
  let n = 2;
  const taken = new Set(blocks.map((b) => b.id));
  while (taken.has(id)) { id = `${original.id}Copy${n}`; n += 1; }
  clone.id = id;
  return { blocks: insertBlock(blocks, clone, index + 1), index: index + 1 };
}

/** L21 oracle số dùng chung client/server: số thật hoặc chuỗi số
 *  (trim, không rỗng, hữu hạn) mới tính; null/boolean/chuỗi chữ
 *  không tính vào sum/avg (trước đây client Number(null)=0,
 *  Number(true)=1 còn server chỉ nhận isNumber -> lệch số). */
export function numericValue(value: unknown): number | undefined {
  if (typeof value === 'number') {
    return Number.isFinite(value) ? value : undefined;
  }
  if (typeof value === 'string' && value.trim() !== '') {
    const parsed = Number(value.trim());
    return Number.isFinite(parsed) ? parsed : undefined;
  }
  return undefined;
}

/** KPI aggregate trên rows: count / sum / avg của valueField (dotted path).
 *  Chỉ dùng cho preview/sample cục bộ; runtime lấy aggregate server
 *  (không bị trần perPage) — xem AntdDisplay useBlockAggregate. */
export function aggregateRows(
  rows: Record<string, unknown>[], aggregate: string | undefined,
  valueField: string | undefined,
): number {
  if (!aggregate || aggregate === 'count') return rows.length;
  const values = rows
    .map((row) => numericValue(pathValue(row, valueField ?? '')))
    .filter((value): value is number => value !== undefined);
  if (values.length === 0) return 0;
  const sum = values.reduce((a, b) => a + b, 0);
  return aggregate === 'avg' ? sum / values.length : sum;
}

export function pathValue(row: Record<string, unknown>, path: string): unknown {
  let current: unknown = row;
  for (const segment of path.split('.')) {
    if (typeof current !== 'object' || current === null) return undefined;
    current = (current as Record<string, unknown>)[segment];
  }
  return current;
}

/** Điểm biểu đồ: gom theo labelField, cộng valueField (thiếu = đếm 1). */
export function chartPoints(
  rows: Record<string, unknown>[], labelField: string | undefined,
  valueField: string | undefined,
): { label: string; value: number }[] {
  const totals = new Map<string, number>();
  for (const row of rows) {
    const label = String(pathValue(row, labelField ?? 'name') ?? tr('common.empty'));
    const raw = valueField ? numericValue(pathValue(row, valueField)) ?? 0 : 1;
    totals.set(label, (totals.get(label) ?? 0) + raw);
  }
  return [...totals.entries()].map(([label, value]) => ({ label, value }));
}
