import {
  FormComponent, PageBlock, PageSchema,
  UnifiedPageSchema,
} from './schema';

// Hợp nhất Page/Form: converter page cũ (blocks) -> cây component dùng
// chung + resolver biểu thức {{...}} cho ngữ cảnh page ($temp là state
// nhập liệu của page, $currentUser, $route). Không eval: chỉ tra cứu
// đường dẫn biến an toàn.

export interface PageContext {
  temp: Record<string, unknown>;
  currentUser: { id: string; groups: string[] };
  route: { appUrl: string; pageUrl: string };
}

export const EMPTY_PAGE_CONTEXT: PageContext = {
  temp: {}, currentUser: { id: '', groups: [] }, route: { appUrl: '', pageUrl: '' },
};

/** L24: biến lọc mặc định cho definition cũ chưa khai keywordVariable. */
export const DEFAULT_KEYWORD_VARIABLE = 'keyword';

/** Từ khoá lọc của một component dữ liệu: đọc biến đã khai
 *  (keywordVariable), không khai thì biến mặc định 'keyword' để
 *  filterBar legacy vẫn lọc như cũ. Tên biến không hợp lệ -> mặc định. */
export function keywordForComponent(
  component: { keywordVariable?: string },
  scope: Record<string, unknown>,
): string | undefined {
  const name = component.keywordVariable?.trim();
  const variable = name && /^[A-Za-z_][A-Za-z0-9_]*$/.test(name)
    ? name : DEFAULT_KEYWORD_VARIABLE;
  const value = scope[variable];
  return typeof value === 'string' && value ? value : undefined;
}

const EXPRESSION_RE = /\{\{\s*([^{}]+?)\s*\}\}/g;
const PATH_RE = /^\$?(?:temp|currentUser|route)?(?:\.[A-Za-z_][A-Za-z0-9_]*)*$|^[A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)*$/;

function lookup(path: string, ctx: PageContext, values: Record<string, unknown>): unknown {
  const parts = path.split('.');
  let current: unknown;
  if (parts[0] === '$temp') {
    current = ctx.temp; parts.shift();
  } else if (parts[0] === '$currentUser') {
    current = ctx.currentUser; parts.shift();
  } else if (parts[0] === '$route') {
    current = ctx.route; parts.shift();
  } else if (parts[0] === 'currentUser') {
    current = ctx.currentUser; parts.shift();
  } else {
    current = values;
  }
  for (const part of parts) {
    if (current === null || typeof current !== 'object') return undefined;
    current = (current as Record<string, unknown>)[part];
  }
  return current;
}

/** Thay {{path}} bằng giá trị; path lạ/không hợp lệ -> chuỗi rỗng. */
export function resolveExpression(
  text: string, ctx: PageContext, values: Record<string, unknown> = ctx.temp,
): string {
  return text.replace(EXPRESSION_RE, (_m, raw: string) => {
    const path = raw.trim();
    if (!PATH_RE.test(path)) return '';
    const value = lookup(path, ctx, values);
    return value === null || value === undefined ? '' : String(value);
  });
}


/** Resolve parameters bind động: chuỗi chứa {{...}} được thay, còn lại giữ nguyên. */
export function resolveParameters(
  parameters: Record<string, unknown> | undefined, ctx: PageContext,
): Record<string, string> {
  const out: Record<string, string> = {};
  for (const [key, value] of Object.entries(parameters ?? {})) {
    if (!/^[A-Za-z_][A-Za-z0-9_.]*$/.test(key)) continue;
    const resolved = typeof value === 'string'
      ? resolveExpression(value, ctx)
      : value === null || value === undefined ? '' : String(value);
    if (resolved !== '') out[key] = resolved;
  }
  return out;
}

function blockToComponent(block: PageBlock): FormComponent {
  const base: FormComponent = {
    id: block.id,
    type: 'label',
    label: block.label,
    ...(block.span ? { span: block.span } : {}),
    ...(block.offset ? { offset: block.offset } : {}),
  };
  const data = {
    ...(block.datasource ? { pageDatasource: block.datasource } : {}),
    ...(block.columns ? { columns: block.columns } : {}),
    ...(block.filterField ? { filterField: block.filterField } : {}),
    ...(block.exportCsv ? { exportCsv: true } : {}),
    ...(block.sorts ? { sorts: block.sorts } : {}),
    ...(block.pollingSeconds ? { pollingSeconds: block.pollingSeconds } : {}),
    // 5 field grid/ledger của block cũ: params -> gridParams (tên ở
    // FormComponent), còn lại copy nguyên; drop là mất cấu hình báo cáo.
    ...(block.rowDefs ? { rowDefs: block.rowDefs } : {}),
    ...(block.columnDefs ? { columnDefs: block.columnDefs } : {}),
    ...(block.cellDefs ? { cellDefs: block.cellDefs } : {}),
    ...(block.params ? { gridParams: block.params } : {}),
    ...(block.ledger ? { ledger: block.ledger } : {}),
  };
  switch (block.type) {
    case 'heading': return { ...base, type: 'heading' };
    case 'text': return { ...base, type: 'label', text: block.text ?? block.label };
    case 'filterBar':
      return {
        ...base, type: 'text', variable: 'keyword',
        placeholder: block.label,
      };
    case 'detail': return { ...base, type: 'scopeDetail', ...data };
    case 'kpi':
      return {
        ...base, type: 'kpi', ...data,
        aggregate: block.aggregate ?? 'count',
        ...(block.valueField ? { valueField: block.valueField } : {}),
      };
    case 'chart':
      return {
        ...base, type: 'chart', ...data,
        chartType: block.chartType ?? 'bar',
        ...(block.labelField ? { labelField: block.labelField } : {}),
        ...(block.valueField ? { valueField: block.valueField } : {}),
      };
    case 'list': return { ...base, type: 'list', ...data };
    case 'datatable':
    default: return { ...base, type: 'datatable', ...data };
  }
}

/** Page cũ (blocks hoặc 1 datatable phẳng) -> schema hợp nhất. */
export function legacyPageToUnified(page: PageSchema): UnifiedPageSchema {
  const blocks: PageBlock[] = page.blocks && page.blocks.length > 0
    ? page.blocks
    : [{
        id: 'table', type: 'datatable', label: page.name, span: 12,
        datasource: page.datasource, columns: page.columns,
        filterField: page.filterField, exportCsv: page.exportCsv,
        sorts: page.sorts, pollingSeconds: page.pollingSeconds,
      }];
  return {
    key: page.key,
    name: page.name,
    modelType: 'page',
    schemaVersion: 2,
    components: blocks.map(blockToComponent),
    outcomes: [],
    ...(page.favorite ? { favorite: true } : {}),
    ...(page.scopeType ? { scopeType: page.scopeType } : {}),
    ...(page.scopeFormKey ? { scopeFormKey: page.scopeFormKey } : {}),
    ...(typeof page.version === 'number' ? { version: page.version } : {}),
    ...(page.expressionSemanticsVersion === 1
      || page.expressionSemanticsVersion === 2
      ? { expressionSemanticsVersion: page.expressionSemanticsVersion }
      : {}),
  };
}

/** L20: field hợp lệ theo từng kind datasource page (khớp union
 *  PageDatasource trong schema.ts). Đổi kind mà giữ field kind cũ
 *  (items/query/sourceId/collectionKey...) là definition incoherent:
 *  panel hiện một đằng, backend đọc một nẻo. */
const PAGE_DATASOURCE_FIELDS: Record<string, readonly string[]> = {
  tasks: [], cases: [], processes: [], slaDefinitions: [],
  masterData: ['collectionKey'],
  dataObject: ['definitionKey', 'labelField', 'valueField'],
  serviceRegistry: ['serviceKey', 'operationKey'],
  query: ['query'],
  static: ['items', 'options'],
  queryModel: ['queryKey', 'sourceIndex'],
  registry: ['sourceId', 'fields'],
};

/** Chuẩn hoá datasource về đúng field của kind của nó (+ type/url/
 *  parameters dùng chung). Kind lạ (version mới hơn) giữ nguyên để
 *  không mất dữ liệu; kind đã biết thì field ngoại lai bị loại. */
export function canonicalPageDatasource(
  ds: Record<string, unknown>,
): Record<string, unknown> {
  const type = typeof ds.type === 'string' ? ds.type : '';
  const fields = PAGE_DATASOURCE_FIELDS[type];
  if (!fields) return ds;
  const keep = new Set(['type', 'url', 'parameters', ...fields]);
  return Object.fromEntries(
    Object.entries(ds).filter(([key]) => keep.has(key)));
}

/** Datasource khi đổi kind ở panel: field kind cũ bị loại, kind mới
 *  được gieo mặc định canonical để sửa/deploy ngay được. */
export function switchPageDatasourceKind(
  ds: Record<string, unknown>, type: string,
): Record<string, unknown> {
  const next = canonicalPageDatasource({ ...ds, type });
  if (type === 'static' && !Array.isArray(next.items)) next.items = [];
  if (type === 'query' && !(next.query && typeof next.query === 'object')) {
    next.query = { source: 'dataObject', filters: [] };
  }
  if (type === 'registry' && typeof next.sourceId !== 'string') {
    next.sourceId = '';
    if (!Array.isArray(next.fields)) next.fields = [];
  }
  return next;
}

/** Datasource deploy: static frontend giữ `items`, backend contract là
 *  `options`; parameters/field khác giữ nguyên. */
function deployDatasource(value: unknown): unknown {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return value;
  const ds = canonicalPageDatasource(value as Record<string, unknown>);
  if (ds.type !== 'static' || !Array.isArray(ds.items)) return deployValue(ds);
  const { items, ...rest } = ds;
  return {
    ...deployValue(rest) as Record<string, unknown>,
    options: items.length > 0 ? items : (rest.options ?? items),
  };
}

function deployValue(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(deployValue);
  if (!value || typeof value !== 'object') return value;
  return Object.fromEntries(Object.entries(value as Record<string, unknown>)
    .map(([key, entry]) => [
      key,
      key === 'pageDatasource' || key === 'datasource'
        ? deployDatasource(entry)
        : deployValue(entry),
    ]));
}

/**
 * Payload deploy/validate page (format hợp nhất): converter legacy +
 * map static items -> options ở mọi cấp lồng (tabs/sections/detail...),
 * không mutate schema đang sửa trong builder.
 */
export function deployPagePayload(
  page: PageSchema | UnifiedPageSchema,
): UnifiedPageSchema {
  const unified = 'modelType' in page && page.modelType === 'page'
    ? { ...page, outcomes: [] }
    : legacyPageToUnified(page as PageSchema);
  return deployValue(unified) as UnifiedPageSchema;
}
