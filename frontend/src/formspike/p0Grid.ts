import {
  FormComponent, Locale, MasterDetailConfig, PropertyField,
  resolveLabel, SplitterConfig,
} from './schema';

/** Logic thuần lát B P0 desktop: gridData server-side, master-detail
 *  splitter, property grid MVP, splitter. Adapter antd lazy-load ở
 *  components/elements/P0GridField.tsx; schema là nguồn sự thật. */

export type Row = Record<string, unknown>;

export interface SplitterLayout {
  orientation: 'horizontal' | 'vertical';
  sizes: [number, number];
  minSizes: [number, number];
  collapsible: [boolean, boolean];
  height: number;
}

function clampPercent(value: unknown, fallback: number): number {
  return typeof value === 'number' && Number.isFinite(value)
    ? Math.max(5, Math.min(95, value)) : fallback;
}

/** Chuẩn hoá tỉ lệ hai pane: tổng 100, mỗi pane không dưới min. */
export function normalizeSplitterSizes(
  sizes: [number, number] | undefined,
  minSizes: [number, number] | undefined,
): [number, number] {
  const minA = clampPercent(minSizes?.[0], 20);
  const minB = clampPercent(minSizes?.[1], 20);
  let first = clampPercent(sizes?.[0], 50);
  first = Math.max(minA, Math.min(100 - minB, first));
  return [Math.round(first * 10) / 10, Math.round((100 - first) * 10) / 10];
}

export function splitterLayout(
  config: SplitterConfig | MasterDetailConfig | undefined,
  fallbackHeight = 420,
): SplitterLayout {
  const minSizes: [number, number] = [
    clampPercent(config?.minSizes?.[0], 20),
    clampPercent(config?.minSizes?.[1], 20),
  ];
  return {
    orientation: config?.orientation === 'vertical'
      ? 'vertical' : 'horizontal',
    sizes: normalizeSplitterSizes(config?.sizes, minSizes),
    minSizes,
    collapsible: [
      Boolean(config?.collapsible?.[0]),
      Boolean(config?.collapsible?.[1]),
    ],
    height: typeof config?.height === 'number'
      && Number.isFinite(config.height) && config.height >= 160
      ? Math.min(1200, config.height) : fallbackHeight,
  };
}

/** masterDetail dùng đường splitter/server khi khai config hoặc query;
 *  definition cũ (chỉ datasource) giữ renderer cũ. */
export function isUpgradedMasterDetail(component: FormComponent): boolean {
  return component.type === 'masterDetail'
    && (component.masterDetail !== undefined
      || component.query !== undefined);
}

export function hasElementPermission(
  permissionGroups: string[] | undefined, userGroups: string[],
): boolean {
  const groups = (permissionGroups ?? []).filter(Boolean);
  return groups.length === 0
    || groups.some((group) => userGroups.includes(group));
}

export interface GridSort {
  key: string;
  direction: 'asc' | 'desc';
}

export interface GridQueryState {
  page: number;
  perPage: number;
  keyword?: string;
  sortField?: string;
  sortDirection?: 'asc' | 'desc';
  /** Sắp nhiều cột (ưu tiên theo thứ tự), thắng sortField đơn. */
  sort?: GridSort[];
  /** Lọc theo cột phía server: field -> giá trị contains. */
  filters?: Record<string, string>;
}

/** Trạng thái trình bày lưới của người dùng (GRID-SPIKE mục 8.1):
 *  tách khỏi definition, version hóa, cột lạ bị bỏ qua khi áp. */
export interface GridViewState {
  version: 1;
  sort: GridSort[];
  filters: Record<string, string>;
  columnOrder: string[];
  columnWidths: Record<string, number>;
  hiddenColumns: string[];
  pinnedColumns: Record<string, 'start' | 'end'>;
  page: number;
  pageSize: number;
  keyword?: string;
}

export function defaultGridViewState(pageSize = 10): GridViewState {
  return {
    version: 1, sort: [], filters: {}, columnOrder: [],
    columnWidths: {}, hiddenColumns: [], pinnedColumns: {},
    page: 1, pageSize,
  };
}

export function gridViewStateKey(
  tenant: string, user: string, definitionKey: string,
  componentId: string,
): string {
  return `grid-view:${tenant}:${user}:${definitionKey}:${componentId}`;
}

/** Đọc trạng thái đã lưu; sai version/hỏng -> mặc định, không vỡ lưới. */
export function parseGridViewState(
  raw: string | null, pageSize = 10,
): GridViewState {
  if (!raw) return defaultGridViewState(pageSize);
  try {
    const parsed = JSON.parse(raw) as Partial<GridViewState>;
    if (parsed.version !== 1) return defaultGridViewState(pageSize);
    return { ...defaultGridViewState(pageSize), ...parsed, version: 1 };
  } catch {
    return defaultGridViewState(pageSize);
  }
}

/** Body POST /api/forms/query-table cho gridData/masterDetail:
 *  tìm/sắp/phân trang đều phía server, không lọc tại client. */
export function gridQueryBody(
  component: FormComponent, state: GridQueryState,
  componentRef?: { definitionKey: string; modelType: 'form' | 'page'; componentId: string },
): Record<string, unknown> {
  const query = component.query
    ?? { source: 'dataObject' as const, definitionKey: '', filters: [] };
  const searchFields = component.type === 'masterDetail'
    ? component.masterDetail?.searchFields
    : component.gridData?.searchFields;
  const sorts = state.sort?.length
    ? state.sort.map((item) => `${item.key}:${item.direction}`)
    : state.sortField
      ? [`${state.sortField}:${state.sortDirection ?? 'asc'}`] : [];
  const columnFilters = Object.entries(state.filters ?? {})
    .filter(([, value]) => value.trim())
    .map(([field, value]) => ({
      field, operator: 'contains', value: value.trim(),
    }));
  return {
    source: query.source,
    ...(query.definitionKey ? { definitionKey: query.definitionKey } : {}),
    filters: [...(query.filters ?? []), ...columnFilters],
    page: Math.max(1, state.page),
    perPage: Math.max(1, Math.min(200, state.perPage)),
    ...(state.keyword?.trim()
      ? { keyword: state.keyword.trim(), searchFields: searchFields ?? [] }
      : {}),
    ...(sorts.length ? { sorts } : {}),
    ...(componentRef ? { componentRef } : {}),
    // Cột computed khai trên element; server validate DAG và tính
    // trước filter/sort/paginate, aggregate trên tập đã lọc.
    ...((component.columns ?? []).some((column) => column.computed)
      ? {
          computedColumns: (component.columns ?? [])
            .filter((column) => column.computed)
            .map((column) => ({
              name: column.name, computed: column.computed,
            })),
        }
      : {}),
    ...(component.gridParams ? { params: component.gridParams } : {}),
  };
}

export function rowKeyOf(
  row: Row, rowKeyField: string | undefined, index = 0,
): string {
  const field = rowKeyField?.trim() || 'id';
  const value = row[field] ?? row.id ?? row.value ?? index;
  return String(value);
}

export function selectionFromRows(
  rows: Row[], rowKeyField: string | undefined, multiple: boolean,
): unknown {
  const keys = rows.map((row, index) => rowKeyOf(row, rowKeyField, index));
  return multiple ? keys : (keys[0] ?? undefined);
}

/** Giá trị fill biến anh em từ dòng đang chọn (như autocomplete fill). */
export function fillFromRow(
  component: FormComponent, row: Row | null,
): Record<string, unknown> {
  const fill = component.gridData?.fill ?? {};
  const out: Record<string, unknown> = {};
  if (!row) return out;
  for (const [target, source] of Object.entries(fill)) {
    if (source in row) out[target] = row[source];
  }
  return out;
}

export function propertyFieldsOf(component: FormComponent): PropertyField[] {
  return component.propertyGrid?.fields ?? [];
}

export function visiblePropertyFields(
  component: FormComponent, userGroups: string[],
): PropertyField[] {
  return propertyFieldsOf(component).filter(
    (field) => hasElementPermission(field.permissionGroups, userGroups));
}

/** Nhóm thuộc tính theo group, giữ thứ tự khai báo đầu tiên. */
export function propertyFieldGroups(
  fields: PropertyField[], locale: Locale,
): { label: string; fields: PropertyField[] }[] {
  const groups: { label: string; fields: PropertyField[] }[] = [];
  for (const field of fields) {
    const label = field.group ? resolveLabel(field.group, locale) : '';
    const found = groups.find((group) => group.label === label);
    if (found) found.fields.push(field);
    else groups.push({ label, fields: [field] });
  }
  return groups;
}

function isEmpty(value: unknown): boolean {
  return value === undefined || value === null
    || (typeof value === 'string' && value.trim() === '');
}

/** Lỗi propertyGrid theo field; rỗng = hợp lệ. Nhóm quyền bị ẩn
 *  không bắt required (backend cũng loại giá trị của chúng). */
export function validatePropertyGrid(
  component: FormComponent, value: unknown, locale: Locale,
  userGroups: string[] = [],
): string[] {
  const fields = propertyFieldsOf(component);
  if (fields.length === 0) return [];
  const record = value && typeof value === 'object' && !Array.isArray(value)
    ? value as Row : {};
  const errors: string[] = [];
  for (const field of visiblePropertyFields(component, userGroups)) {
    const label = field.label
      ? resolveLabel(field.label, locale) : field.name;
    const fieldValue = record[field.name];
    if (field.required && isEmpty(fieldValue)
      && !(field.type === 'switch' && fieldValue === false)) {
      errors.push(locale === 'vi'
        ? `${label} là bắt buộc.` : `${label} is required.`);
      continue;
    }
    if (isEmpty(fieldValue)) continue;
    if (field.type === 'number') {
      const numeric = typeof fieldValue === 'number'
        ? fieldValue : Number(fieldValue);
      if (!Number.isFinite(numeric)) {
        errors.push(locale === 'vi'
          ? `${label} phải là số.` : `${label} must be a number.`);
      } else if (field.min !== undefined && numeric < field.min) {
        errors.push(locale === 'vi'
          ? `${label} phải từ ${field.min}.`
          : `${label} must be at least ${field.min}.`);
      } else if (field.max !== undefined && numeric > field.max) {
        errors.push(locale === 'vi'
          ? `${label} phải tới ${field.max}.`
          : `${label} must be at most ${field.max}.`);
      }
    }
    if (field.type === 'select' && field.options?.length
      && !field.options.some((option) => option.value === String(fieldValue))) {
      errors.push(locale === 'vi'
        ? `${label} không thuộc lựa chọn đã cấu hình.`
        : `${label} is not one of the configured options.`);
    }
    if (field.type === 'date' && typeof fieldValue === 'string'
      && !/^\d{4}-\d{2}-\d{2}$/.test(fieldValue)) {
      errors.push(locale === 'vi'
        ? `${label} phải là ngày YYYY-MM-DD.`
        : `${label} must be a YYYY-MM-DD date.`);
    }
  }
  return errors;
}

/** Object nộp đi: chỉ field đã khai, bỏ field trái quyền; số giữ số. */
export function sanitizePropertyValue(
  component: FormComponent, value: unknown, userGroups: string[] = [],
): Row {
  const record = value && typeof value === 'object' && !Array.isArray(value)
    ? value as Row : {};
  const out: Row = {};
  for (const field of visiblePropertyFields(component, userGroups)) {
    const fieldValue = record[field.name];
    if (fieldValue === undefined) continue;
    out[field.name] = field.type === 'number'
      && typeof fieldValue === 'string' && fieldValue.trim() !== ''
      && Number.isFinite(Number(fieldValue))
      ? Number(fieldValue) : fieldValue;
  }
  return out;
}

/** Keyboard row navigation model (AG Grid / react-data-grid pattern):
 *  ArrowUp/Down move, Home/End jump, PageUp/PageDown step 10. */
export function nextRowIndex(
  current: number, key: string, count: number,
): number {
  if (count <= 0) return -1;
  const base = current < 0 ? 0 : current;
  switch (key) {
    case 'ArrowDown': return Math.min(count - 1, base + 1);
    case 'ArrowUp': return Math.max(0, base - 1);
    case 'Home': return 0;
    case 'End': return count - 1;
    case 'PageDown': return Math.min(count - 1, base + 10);
    case 'PageUp': return Math.max(0, base - 10);
    default: return current;
  }
}

/** TSV clipboard payload (Tabulator/Glide pattern): header + rows,
 *  tab/newline inside cells flattened so paste into Excel stays aligned. */
/** Trung hoà formula injection khi dán TSV/CSV vào Excel/Sheets:
 *  ô chuỗi mở đầu =, +, -, @ (sau khoảng trắng/tab/CR đầu) được
 *  tiền tố dấu nháy đơn, khớp bộ ghi CSV phía server
 *  (JdbcProjectionService.csvCell). Số âm thật (-5) giữ nguyên vì
 *  chỉ áp cho chuỗi không phải số. */
export function guardSpreadsheetFormula(text: string): string {
  const trimmed = text.replace(/^[\s\uFEFF]+/, '');
  if (!/^[=+\-@]/.test(trimmed)) return text;
  if (/^-\d+(\.\d+)?$/.test(trimmed)) return text;
  return `'${text}`;
}

export function rowsToTsv(
  headers: string[], fields: string[], rows: Row[],
): string {
  const cell = (value: unknown) => guardSpreadsheetFormula(
    String(value ?? '').replace(/[\t\r\n]+/g, ' '));
  const lines = [headers.map(cell).join('\t')];
  for (const row of rows) {
    lines.push(fields.map((field) => cell(
      field.split('.').reduce<unknown>(
        (current, part) => (current && typeof current === 'object'
          ? (current as Row)[part] : undefined), row))).join('\t'));
  }
  return lines.join('\n');
}
