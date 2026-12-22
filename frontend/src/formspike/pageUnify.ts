import {
  FormComponent, LocalizedText, PageBlock, PageDatasource, PageSchema,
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

export function resolveLocalized(
  text: LocalizedText | undefined, locale: 'vi' | 'en', ctx: PageContext,
): string {
  if (text === undefined || text === null) return '';
  const raw = typeof text === 'string' ? text : (text[locale] ?? text.vi ?? text.en ?? '');
  return resolveExpression(raw, ctx);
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
  };
  switch (block.type) {
    case 'heading': return { ...base, type: 'heading' };
    case 'text': return { ...base, type: 'label', text: block.text ?? block.label };
    case 'filterBar':
      return {
        ...base, type: 'text', variable: 'keyword',
        placeholder: block.label,
      };
    case 'detail': return { ...base, type: 'scopeDetail' };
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
  };
}

export function isUnifiedPage(value: unknown): value is UnifiedPageSchema {
  return typeof value === 'object' && value !== null
    && (value as { modelType?: unknown }).modelType === 'page'
    && Array.isArray((value as { components?: unknown }).components);
}

/** Datasource hiệu dụng của component dữ liệu trên page. */
export function componentPageDatasource(
  component: FormComponent,
): PageDatasource | undefined {
  if (component.pageDatasource) return component.pageDatasource;
  const ds = component.datasource;
  if (ds && 'type' in ds && ds.type !== 'static') {
    return ds as unknown as PageDatasource;
  }
  return undefined;
}
