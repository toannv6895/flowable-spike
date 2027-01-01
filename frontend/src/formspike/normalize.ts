import { t as tr } from '../i18n';
import { fileDownloadUrl, pageDataUrl } from './constants';
import {
  FormComponent,
  FormOutcome,
  FormSchema,
  LocalizedText,
  PageColumn,
  PageBlock,
  PageBlockType,
  PageDatasource,
  PageSchema,
  PageSort,
  UnifiedPageSchema,
} from './schema';
import { legacyPageToUnified } from './pageUnify';
import {
  canonicalPageSizeOptions, canonicalPollingSeconds, canonicalSorts,
} from './listViewPanel';
import type { SlaWorkIndicator } from '../api/types';

// Chuẩn hóa payload backend (definition bọc trong content/definition,
// cột page dạng field/title, file variable dạng string/object...) về
// schema của mình. Thuần hàm, không fetch, để unit test được.

export interface FormProblem {
  problemId?: string;
  variable?: string;
  description?: string;
  /** Structured error (P2): code/path cho máy, message/suggestion cho người. */
  code?: string;
  path?: string;
  message?: string;
  suggestion?: string;
  /** Gate B: element/field đích của structured error để UI chọn đúng
   *  thành phần; không hiện thô cho người dùng. */
  elementId?: string;
  field?: string;
}

export interface FileRef {
  fileId: string;
  name?: string;
  size?: number;
  contentType?: string;
  uploadedBy?: string;
  createdAt?: string;
  /** DOC-06: content type + submit state + scope from list/gallery. */
  definitionId?: string;
  definitionKey?: string;
  submitted?: boolean;
  scopeType?: string;
  scopeId?: string;
  downloadUrl?: string;
  metadataProperties?: Record<string, string>;
  /** DOC-08 rendition fields from content item views (gallery). */
  thumbnailUrl?: string | null;
  pdfUrl?: string | null;
  previewUrl?: string | null;
}

/** SLA indicator trên Work item (task/case/process). */
export type WorkTaskSla = SlaWorkIndicator;

export interface WorkTask {
  taskId: string;
  name: string;
  description?: string | null;
  assignee?: string | null;
  createTime?: string | null;
  dueDate?: string | null;
  endTime?: string | null;
  completedBy?: string | null;
  state?: 'open' | 'completed' | string | null;
  status?: string | null;
  overdue?: boolean;
  rootName?: string | null;
  rootKind?: string | null;
  parentName?: string | null;
  parentTaskId?: string | null;
  processInstanceId?: string | null;
  caseInstanceId?: string | null;
  owner?: string | null;
  priority?: number | null;
  formKey?: string | null;
  delegationState?: string | null;
  sla?: WorkTaskSla | null;
  /** Mức khẩn SLA, chỉ có khi sort=urgency (row.urgency). */
  urgency?: TaskUrgency | null;
  candidateUsers: string[];
  candidateGroups: string[];
}

export interface TaskUrgency {
  score: number | null;
  breakdown: { code: string; points: number }[];
  suspended?: boolean;
}

export function normalizeTaskUrgency(value: unknown): TaskUrgency | null {
  if (!isRecord(value)) return null;
  return {
    score: typeof value.score === 'number' ? value.score : null,
    breakdown: Array.isArray(value.breakdown)
      ? value.breakdown.filter(isRecord).map((part) => ({
        code: typeof part.code === 'string' ? part.code : '',
        points: typeof part.points === 'number' ? part.points : 0,
      })) : [],
    suspended: value.suspended === true,
  };
}

export function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function asString(value: unknown): string | undefined {
  return typeof value === 'string' && value !== '' ? value : undefined;
}

function asLocalizedText(value: unknown): LocalizedText | undefined {
  if (typeof value === 'string') {
    return value;
  }
  if (isRecord(value) && (typeof value.vi === 'string' || typeof value.en === 'string')) {
    return {
      ...(typeof value.vi === 'string' ? { vi: value.vi } : {}),
      ...(typeof value.en === 'string' ? { en: value.en } : {}),
    };
  }
  return undefined;
}

/** Definition có thể nằm thẳng ở body hoặc bọc trong content/definition/
 *  schema/page; key/name/version ở lớp ngoài được giữ làm fallback. */
export function unwrapDefinition(payload: unknown): Record<string, unknown> | null {
  if (!isRecord(payload)) {
    return null;
  }
  for (const field of ['content', 'definition', 'schema', 'page', 'form']) {
    const inner = payload[field];
    if (isRecord(inner)) {
      return {
        key: payload.key,
        name: payload.name,
        version: payload.version,
        ...inner,
      };
    }
  }
  return payload;
}

export function normalizeFormDefinition(
  payload: unknown,
  fallbackKey?: string,
): FormSchema | null {
  const record = unwrapDefinition(payload);
  if (!record || !Array.isArray(record.components)) {
    return null;
  }
  const key = asString(record.key) ?? fallbackKey;
  if (!key) {
    return null;
  }
  // components giữ nguyên object gốc: field mới (validations/actions/
  // onChange/defaultValue/computed/confirm/permissionGroups/
  // responseMapping) không bị strip khi đọc definition.
  return {
    key,
    name: asLocalizedText(record.name) ?? key,
    components: record.components as FormComponent[],
    outcomes: Array.isArray(record.outcomes) ? (record.outcomes as FormOutcome[]) : [],
    ...(record.modelType === 'page' || record.modelType === 'form'
      ? { modelType: record.modelType } : {}),
    ...(typeof record.schemaVersion === 'number'
      ? { schemaVersion: record.schemaVersion } : {}),
    // Cờ ngữ nghĩa biểu thức: chỉ 1/2 tường minh mới giữ; vắng mặt
    // nghĩa là form cũ v1 (không tự nâng khi đọc definition).
    ...(record.expressionSemanticsVersion === 1
      || record.expressionSemanticsVersion === 2
      ? { expressionSemanticsVersion: record.expressionSemanticsVersion }
      : {}),
    ...(record.favorite === true ? { favorite: true } : {}),
    ...(asLocalizedText(record.description)
      ? { description: asLocalizedText(record.description) } : {}),
    ...(Array.isArray(record.allowedGroups)
      ? { allowedGroups: record.allowedGroups.filter(
          (g): g is string => typeof g === 'string' && g.trim() !== '') }
      : {}),
    ...(['case', 'process', 'none'].includes(String(record.scopeType))
      ? { scopeType: record.scopeType as 'case' | 'process' | 'none' } : {}),
    ...(asString(record.scopeFormKey)
      ? { scopeFormKey: asString(record.scopeFormKey) } : {}),
    ...(typeof record.version === 'number'
      ? { version: record.version } : {}),
    // Known field: enterprise (chỉ báo chưa lưu/nháp Ctrl+S) không
    // bị strip khi mở definition rồi sửa qua JSON.
    ...(isRecord(record.enterprise)
      ? { enterprise: record.enterprise as FormSchema['enterprise'] }
      : {}),
  };
}

/** Payload GET task/start form: {definition, variables, outcomes, formKey}. */
export function normalizeRuntimeForm(
  payload: unknown,
  fallbackKey?: string,
): { schema: FormSchema | null; variables: Record<string, unknown>; formKey?: string } {
  const record = isRecord(payload) ? payload : {};
  const formKey = asString(record.formKey) ?? fallbackKey;
  const schema = normalizeFormDefinition(record.definition ?? payload, formKey);
  if (schema && Array.isArray(record.outcomes) && record.outcomes.length > 0) {
    schema.outcomes = record.outcomes as FormOutcome[];
  }
  return {
    schema,
    variables: isRecord(record.variables) ? record.variables : {},
    formKey,
  };
}

function normalizePageColumn(raw: unknown): PageColumn | null {
  if (typeof raw === 'string') {
    return { name: raw, label: raw };
  }
  if (!isRecord(raw)) {
    return null;
  }
  const name = asString(raw.name) ?? asString(raw.field) ?? asString(raw.key);
  if (!name) {
    return null;
  }
  const cellTypes = ['text', 'badge', 'link', 'userId', 'localDate',
    'number', 'currency', 'boolean', 'custom'];
  return {
    name,
    label: asLocalizedText(raw.label) ?? asLocalizedText(raw.title)
      ?? asLocalizedText(raw.header) ?? name,
    sortable: raw.sortable === true,
    ...(cellTypes.includes(raw.cellType as string)
      ? { cellType: raw.cellType as PageColumn['cellType'] }
      : {}),
    ...(asString(raw.linkTemplate)
      ? { linkTemplate: asString(raw.linkTemplate) }
      : {}),
    ...(raw.hidden === true ? { hidden: true } : {}),
    ...(typeof raw.width === 'number' ? { width: raw.width } : {}),
    ...(typeof raw.minWidth === 'number' ? { minWidth: raw.minWidth } : {}),
    ...(typeof raw.maxWidth === 'number' ? { maxWidth: raw.maxWidth } : {}),
    ...(raw.align === 'left' || raw.align === 'center' || raw.align === 'right'
      ? { align: raw.align } : {}),
    ...(raw.filterable === true ? { filterable: true } : {}),
    ...(asString(raw.format) ? { format: asString(raw.format) } : {}),
    ...(isRecord(raw.badgeColors)
      ? { badgeColors: Object.fromEntries(Object.entries(raw.badgeColors)
          .filter(([, v]) => typeof v === 'string')) as Record<string, string> }
      : {}),
    ...(isRecord(raw.valueLabels)
      ? { valueLabels: Object.fromEntries(Object.entries(raw.valueLabels)
          .flatMap(([k, v]) => {
            const label = asLocalizedText(v);
            return label ? [[k, label]] : [];
          })) as Record<string, LocalizedText> }
      : {}),
    ...(asString(raw.template) ? { template: asString(raw.template) } : {}),
    // editable=false là cấu hình thật (cột chỉ đọc khi sửa batch):
    // drop ở đây làm cột thành sửa được sau save/reload.
    ...(typeof raw.editable === 'boolean' ? { editable: raw.editable } : {}),
    // Cột computed phải sống qua normalize, nếu không mở builder rồi
    // lưu lại sẽ mất công thức server tính.
    ...(typeof raw.computed === 'string' && raw.computed
      ? { computed: raw.computed }
      : isRecord(raw.computed) && asString(raw.computed.source)
        ? { computed: raw.computed as unknown as PageColumn['computed'] }
        : {}),
  };
}

/**
 * Page definition từ GET /api/pages/{key}. Data luôn lấy từ contract
 * GET /api/pages/{key}/data (trừ khi definition khai dataUrl tường minh),
 * không phụ thuộc datasource.url cũ trong definition.
 */
export function normalizePageDefinition(
  payload: unknown,
  fallbackKey: string,
): PageSchema | null {
  const unwrapped = unwrapDefinition(payload);
  // Definition có thể lồng bảng trong datatable/table/body, hoặc trong
  // components[] dạng component type datatable/table (seed backend).
  const componentTable = unwrapped && Array.isArray(unwrapped.components)
    ? unwrapped.components.find((component) => isRecord(component)
      && (component.type === 'datatable' || component.type === 'table')
      && Array.isArray(component.columns))
    : undefined;
  const nested = unwrapped && !Array.isArray(unwrapped.columns)
    ? [unwrapped.datatable, unwrapped.table, unwrapped.body, componentTable]
      .find(isRecord)
    : undefined;
  const record = unwrapped && nested ? { ...unwrapped, ...nested } : unwrapped;
  if (!record) {
    return null;
  }
  const key = asString(record.key) ?? fallbackKey;
  const blocks = normalizePageBlocks(
    (unwrapped as Record<string, unknown> | null)?.components, key);
  const tableBlock = blocks.find((block) => block.type === 'datatable');
  const rawColumns = Array.isArray(record.columns) ? record.columns
    : tableBlock?.columns ?? [];
  const columns = rawColumns
    .map(normalizePageColumn)
    .filter((column): column is PageColumn => column !== null);
  if (columns.length === 0 && blocks.length === 0) {
    return null;
  }
  const filter = isRecord(record.filter) ? record.filter : undefined;
  return {
    key,
    name: asLocalizedText(record.name) ?? asLocalizedText(record.title) ?? key,
    datasource: normalizePageDatasource(
      record.datasource, asString(record.dataUrl) ?? pageDataUrl(key)),
    columns,
    filterField: asString(record.filterField) ?? asString(record.searchField)
      ?? asString(filter?.field) ?? 'keyword',
    ...(record.exportCsv === true ? { exportCsv: true } : {}),
    ...(normalizePageSorts(record.sorts).length > 0
      ? { sorts: normalizePageSorts(record.sorts) }
      : {}),
    ...(canonicalPollingSeconds(
        typeof record.pollingSeconds === 'number'
          ? record.pollingSeconds : undefined)
      ? { pollingSeconds: canonicalPollingSeconds(
          record.pollingSeconds as number) }
      : {}),
    ...(blocks.length > 0 ? { blocks } : {}),
    ...((unwrapped as Record<string, unknown> | null)?.favorite === true
      ? { favorite: true } : {}),
    ...(['case', 'process'].includes(
      String((unwrapped as Record<string, unknown> | null)?.scopeType))
      ? {
          scopeType: (unwrapped as Record<string, unknown>).scopeType as 'case' | 'process',
          ...(asString((unwrapped as Record<string, unknown>).scopeFormKey)
            ? { scopeFormKey: asString((unwrapped as Record<string, unknown>).scopeFormKey) }
            : {}),
        }
      : {}),
  };
}

/** Datasource page từ definition backend ({type: masterData|serviceRegistry|
 *  slaDefinitions|static, ...}; legacy {kind} hoặc {url} cũng nhận).
 *  url luôn là endpoint data suy ra từ key để antd CRUD gọi /data. */
/** sorts từ definition: [{field,direction}] hoặc ["field:asc", ...]. */
export function normalizePageSorts(raw: unknown): PageSort[] {
  if (!Array.isArray(raw)) {
    return [];
  }
  return raw.flatMap((item): PageSort[] => {
    if (typeof item === 'string') {
      const [field, direction] = item.split(':');
      return field
        ? [{ field, direction: direction === 'desc' ? 'desc' : 'asc' }]
        : [];
    }
    if (isRecord(item)) {
      const field = asString(item.field) ?? asString(item.name);
      if (!field) return [];
      return [{
        field,
        direction: item.direction === 'desc' || item.dir === 'desc'
          ? 'desc' : 'asc',
      }];
    }
    return [];
  });
}

export function normalizePageDatasource(raw: unknown, dataUrl: string): PageDatasource {
  const record = isRecord(raw) ? raw : {};
  const type = asString(record.type) ?? asString(record.kind);
  // parameters sống ở mọi kind (trước đây chỉ serviceRegistry giữ,
  // 10/11 kind còn lại mất khi mở builder rồi lưu lại). Field lạ của
  // từng kind cũng giữ qua spread để version mới không mất dữ liệu;
  // chỉ alias cũ kind/rows/options bị loại sau khi đã chuyển đổi.
  const { kind: _kind, rows: _rows, options: _options, ...rest } = record;
  const parameters = isRecord(record.parameters)
    ? { parameters: record.parameters } : {};
  switch (type) {
    case 'masterData':
      return {
        ...rest,
        type: 'masterData',
        collectionKey: asString(record.collectionKey) ?? '',
        ...parameters,
        url: dataUrl,
      } as PageDatasource;
    case 'serviceRegistry':
      return {
        ...rest,
        type: 'serviceRegistry',
        serviceKey: asString(record.serviceKey) ?? '',
        operationKey: asString(record.operationKey) ?? '',
        ...parameters,
        url: dataUrl,
      } as PageDatasource;
    case 'static': {
      const items = Array.isArray(record.items) ? record.items
        : Array.isArray(record.rows) ? record.rows
          : Array.isArray(record.options) ? record.options : [];
      return {
        ...rest,
        type: 'static',
        items: items.filter(isRecord),
        ...parameters,
        url: dataUrl,
      } as PageDatasource;
    }
    case 'dataObject':
      return {
        ...rest,
        type: 'dataObject',
        definitionKey: asString(record.definitionKey) ?? '',
        ...(asString(record.labelField) ? { labelField: asString(record.labelField) } : {}),
        ...(asString(record.valueField) ? { valueField: asString(record.valueField) } : {}),
        ...parameters,
        url: dataUrl,
      } as PageDatasource;
    case 'query': {
      const query = isRecord(record.query) ? record.query : {};
      return {
        ...rest,
        type: 'query',
        query: {
          ...query,
          source: query.source === 'processVariables' ? 'processVariables' : 'dataObject',
          ...(asString(query.definitionKey)
            ? { definitionKey: asString(query.definitionKey) } : {}),
          filters: Array.isArray(query.filters) ? query.filters.filter(isRecord)
            .map((f) => ({
              ...f,
              field: asString(f.field) ?? '',
              operator: asString(f.operator) ?? 'eq',
              value: f.value,
            })) : [],
        },
        ...parameters,
        url: dataUrl,
      } as PageDatasource;
    }
    case 'queryModel':
      return {
        ...rest,
        type: 'queryModel',
        queryKey: asString(record.queryKey) ?? '',
        ...(asString(record.sourceIndex)
          ? { sourceIndex: asString(record.sourceIndex) } : {}),
        ...parameters,
        url: dataUrl,
      } as PageDatasource;
    case 'registry':
      return {
        ...rest,
        type: 'registry',
        sourceId: asString(record.sourceId) ?? '',
        ...(Array.isArray(record.fields)
          ? { fields: record.fields.filter(
              (f): f is string => typeof f === 'string') }
          : {}),
        ...parameters,
        url: dataUrl,
      } as PageDatasource;
    case 'slaDefinitions':
    case 'tasks':
    case 'cases':
    case 'processes':
      return { ...rest, type, ...parameters, url: dataUrl } as PageDatasource;
    case undefined:
      // Không khai type: seed legacy mặc định slaDefinitions.
      return { type: 'slaDefinitions', ...parameters, url: dataUrl };
    default:
      // Type lạ: giữ nguyên + cảnh báo, tuyệt đối không ép về
      // slaDefinitions (mất datasource gốc khi lưu lại).
      console.warn(
        `[normalize] unknown page datasource type "${type}": kept as-is`);
      return { ...record, type, ...parameters, url: dataUrl } as PageDatasource;
  }
}

const PAGE_BLOCK_TYPES: PageBlockType[] = [
  'datatable', 'chart', 'kpi', 'list', 'detail', 'filterBar', 'heading', 'text',
];

export function normalizePageBlocks(
  raw: unknown, pageKey: string,
): PageBlock[] {
  if (!Array.isArray(raw)) return [];
  return raw.flatMap((item, index): PageBlock[] => {
    if (!isRecord(item)) return [];
    const type = PAGE_BLOCK_TYPES.includes(item.type as PageBlockType)
      ? item.type as PageBlockType : null;
    if (!type) return [];
    const columns = Array.isArray(item.columns)
      ? item.columns.map(normalizePageColumn)
        .filter((c): c is PageColumn => c !== null)
      : undefined;
    return [{
      id: asString(item.id) ?? `block${index + 1}`,
      type,
      label: asLocalizedText(item.label) ?? asLocalizedText(item.title) ?? type,
      ...(typeof item.span === 'number' ? { span: item.span } : {}),
      ...(typeof item.offset === 'number' ? { offset: item.offset } : {}),
      ...(asLocalizedText(item.text) ? { text: asLocalizedText(item.text) } : {}),
      ...(isRecord(item.datasource)
        ? { datasource: normalizePageDatasource(item.datasource, pageDataUrl(pageKey)) }
        : {}),
      ...(columns && columns.length > 0 ? { columns } : {}),
      ...(asString(item.filterField) ? { filterField: asString(item.filterField) } : {}),
      ...(item.exportCsv === true ? { exportCsv: true } : {}),
      ...(normalizePageSorts(item.sorts).length > 0
        ? { sorts: normalizePageSorts(item.sorts) } : {}),
      ...(canonicalPollingSeconds(
          typeof item.pollingSeconds === 'number'
            ? item.pollingSeconds : undefined)
        ? { pollingSeconds: canonicalPollingSeconds(
            item.pollingSeconds as number) } : {}),
      ...(item.chartType === 'bar' || item.chartType === 'line' || item.chartType === 'pie'
        ? { chartType: item.chartType } : {}),
      ...(asString(item.labelField) ? { labelField: asString(item.labelField) } : {}),
      ...(asString(item.valueField) ? { valueField: asString(item.valueField) } : {}),
      ...(item.aggregate === 'count' || item.aggregate === 'sum' || item.aggregate === 'avg'
        ? { aggregate: item.aggregate } : {}),
      // 5 field grid/ledger: drop ở đây làm mất cấu hình báo cáo
      // RowDef/ColumnDef/CellDef khi mở builder rồi lưu lại.
      ...(Array.isArray(item.rowDefs)
        ? { rowDefs: item.rowDefs.filter(isRecord) as unknown as PageBlock['rowDefs'] } : {}),
      ...(Array.isArray(item.columnDefs)
        ? { columnDefs: item.columnDefs.filter(isRecord) as unknown as PageBlock['columnDefs'] } : {}),
      ...(Array.isArray(item.cellDefs)
        ? { cellDefs: item.cellDefs.filter(isRecord) as unknown as PageBlock['cellDefs'] } : {}),
      ...(isRecord(item.params)
        ? { params: Object.fromEntries(Object.entries(item.params)
            .filter(([, v]) => ['string', 'number', 'boolean'].includes(typeof v),
            )) as PageBlock['params'] }
        : {}),
      ...(isRecord(item.ledger)
        ? { ledger: item.ledger as PageBlock['ledger'] } : {}),
    }];
  });
}

function asStringList(value: unknown): string[] {
  if (Array.isArray(value)) {
    return value.flatMap((item) => {
      if (typeof item === 'string' && item !== '') return [item];
      if (isRecord(item)) {
        const id = asString(item.id) ?? asString(item.userId)
          ?? asString(item.groupId) ?? asString(item.name);
        return id ? [id] : [];
      }
      return [];
    });
  }
  return typeof value === 'string' && value !== '' ? [value] : [];
}

const asNumber = (value: unknown): number | null =>
  typeof value === 'number' && Number.isFinite(value) ? value : null;

/** Chuẩn hoá field `sla` trên Work item; payload cũ thiếu field vẫn nhận. */
export function normalizeWorkSla(value: unknown): SlaWorkIndicator | null {
  if (!isRecord(value)) return null;
  return {
    definitionKey: asString(value.definitionKey) ?? null,
    definitionVersion: asNumber(value.definitionVersion),
    state: asString(value.state) ?? null,
    status: asString(value.status) ?? null,
    dueAt: asString(value.dueAt) ?? null,
    minutesRemaining: asNumber(value.minutesRemaining),
    completionDue: asString(value.completionDue) ?? null,
    reactionDue: asString(value.reactionDue) ?? null,
    breached: typeof value.breached === 'boolean' ? value.breached : null,
    timezone: asString(value.timezone) ?? null,
    suspendedAt: asString(value.suspendedAt) ?? null,
    suspendedTotalSeconds: asNumber(value.suspendedTotalSeconds),
    businessCalendarType: asString(value.businessCalendarType) ?? null,
    businessCalendarValue: asString(value.businessCalendarValue) ?? null,
    holidayCalendarKey: asString(value.holidayCalendarKey) ?? null,
  };
}

export function normalizeWorkTasks(payload: unknown): WorkTask[] {
  const items = Array.isArray(payload)
    ? payload
    : isRecord(payload) && Array.isArray(payload.items)
      ? payload.items
      : [];
  return items.filter(isRecord).map((item) => ({
    taskId: String(item.taskId ?? item.id ?? ''),
    name: asString(item.name) ?? asString(item.taskName) ?? tr('form.noName'),
    assignee: asString(item.assignee) ?? null,
    createTime: asString(item.createTime) ?? null,
    dueDate: asString(item.dueDate) ?? null,
    processInstanceId: asString(item.processInstanceId) ?? null,
    caseInstanceId: asString(item.caseInstanceId) ?? null,
    owner: asString(item.owner) ?? null,
    priority: typeof item.priority === 'number' ? item.priority : null,
    formKey: asString(item.formKey) ?? null,
    candidateUsers: asStringList(item.candidateUsers ?? item.candidateUserIds),
    candidateGroups: asStringList(item.candidateGroups ?? item.candidateGroupIds),
    sla: normalizeWorkSla(item.sla),
    urgency: normalizeTaskUrgency(item.urgency),
  })).filter((task) => task.taskId !== '');
}

export interface IdentityOption {
  label: string;
  value: string;
}

/** {items:[{id,label}]} -> options antd; group mang tiền tố group: để
 *  phân biệt với user id trùng tên (giữ quy ước mock cũ). */
export function identityItemsToOptions(
  payload: unknown,
  kind: 'user' | 'group',
): IdentityOption[] {
  const items = isRecord(payload) && Array.isArray(payload.items) ? payload.items : [];
  return items.filter(isRecord).flatMap((item) => {
    const id = asString(item.id) ?? asString(item.value) ?? asString(item.key);
    if (!id) {
      return [];
    }
    const label = asString(item.label) ?? asString(item.name) ?? asString(item.displayName) ?? id;
    const badges = Array.isArray(item.badges)
      ? item.badges.filter((b): b is string => typeof b === 'string')
      : [];
    const badgeText = badges.length ? ` [${badges.join(' · ')}]` : '';
    return [{
      label: kind === 'group' ? `${label} (group)` : `${label}${badgeText}`,
      value: kind === 'group' && !id.startsWith('group:') ? `group:${id}` : id,
    }];
  });
}

export function toFileRef(value: unknown): FileRef | null {
  if (typeof value === 'string' && value !== '') {
    // Chuỗi trần chỉ coi là fileId khi trông giống id, tránh nhặt mọi text.
    return /^[A-Za-z0-9][A-Za-z0-9._-]{2,}$/.test(value) && !value.includes(' ')
      ? { fileId: value }
      : null;
  }
  if (!isRecord(value)) {
    return null;
  }
  const fileId = asString(value.fileId) ?? asString(value.id)
    ?? (typeof value.fileId === 'number' ? String(value.fileId) : undefined)
    ?? (typeof value.id === 'number' ? String(value.id) : undefined);
  if (!fileId) {
    return null;
  }
  return {
    fileId,
    name: asString(value.name),
    size: typeof value.size === 'number' ? value.size : undefined,
    contentType: asString(value.contentType) ?? asString(value.mimeType),
    uploadedBy: asString(value.uploadedBy) ?? asString(value.createdBy),
    createdAt: asString(value.createdAt) ?? asString(value.uploadedAt),
    definitionId: asString(value.definitionId),
    definitionKey: asString(value.definitionKey),
    ...(typeof value.submitted === 'boolean'
      ? { submitted: value.submitted } : {}),
    scopeType: asString(value.scopeType),
    scopeId: asString(value.scopeId),
    downloadUrl: asString(value.downloadUrl),
    ...(value.thumbnailUrl === null || asString(value.thumbnailUrl)
      ? { thumbnailUrl: asString(value.thumbnailUrl) ?? null } : {}),
    ...(value.pdfUrl === null || asString(value.pdfUrl)
      ? { pdfUrl: asString(value.pdfUrl) ?? null } : {}),
    ...(value.previewUrl === null || asString(value.previewUrl)
      ? { previewUrl: asString(value.previewUrl) ?? null } : {}),
    ...(isRecord(value.metadataProperties)
      ? { metadataProperties: Object.fromEntries(
          Object.entries(value.metadataProperties)
            .filter(([, v]) => typeof v === 'string')) as Record<string, string> }
      : {}),
  };
}

/** GET /api/forms/files: {items:[{fileId|id,name,size,contentType,...}]}. */
export function normalizeFileList(payload: unknown): FileRef[] {
  const items = Array.isArray(payload)
    ? payload
    : isRecord(payload) && Array.isArray(payload.items)
      ? payload.items
      : [];
  return items.flatMap((item) => {
    const ref = toFileRef(item);
    return ref ? [ref] : [];
  });
}

/** Mọi fileId lồng trong variables/submission để hiện link download. */
export function extractFileRefs(value: unknown): FileRef[] {
  const refs = new Map<string, FileRef>();
  const visit = (node: unknown, depth: number): void => {
    if (depth > 6 || node === null || node === undefined) {
      return;
    }
    if (Array.isArray(node)) {
      node.forEach((item) => visit(item, depth + 1));
      return;
    }
    if (isRecord(node)) {
      const ref = toFileRef(node);
      if (ref && !refs.has(ref.fileId)) {
        refs.set(ref.fileId, ref);
      }
      Object.values(node).forEach((item) => visit(item, depth + 1));
    }
  };
  visit(value, 0);
  return [...refs.values()];
}

/** Biến file từ task có thể là fileId trần hoặc metadata object; antd
 *  input-file cần {value,url,name} để hiện tên + click được. */
export function normalizeFileValue(value: unknown, multiple = false): unknown {
  if (Array.isArray(value)) {
    const refs = value.map((item) => normalizeFileValue(item))
      .filter((item) => isRecord(item) && typeof item.fileId === 'string');
    return multiple ? refs : refs[0];
  }
  const ref = toFileRef(value);
  if (!ref) {
    return multiple ? [] : value;
  }
  const base = isRecord(value) ? value : {};
  const normalized = {
    ...base,
    fileId: ref.fileId,
    id: ref.fileId,
    name: ref.name ?? 'File',
    ...(ref.size !== undefined ? { size: ref.size } : {}),
    ...(ref.contentType ? { contentType: ref.contentType } : {}),
    ...(ref.definitionId ? { definitionId: ref.definitionId } : {}),
    ...(ref.definitionKey ? { definitionKey: ref.definitionKey } : {}),
    ...(ref.submitted !== undefined ? { submitted: ref.submitted } : {}),
    value: ref.fileId,
    url: fileDownloadUrl(ref.fileId),
  };
  return multiple ? [normalized] : normalized;
}

export function normalizeInitialVariables(
  schema: FormSchema,
  variables: Record<string, unknown>,
): Record<string, unknown> {
  const result = { ...variables };
  const applyTo = (components: FormComponent[], target: Record<string, unknown>): void => {
    for (const component of components) {
      // Container phẳng (panel/tabs/wizard/accordion/modal): biến con
      // cùng target.
      if ((component.type === 'panel' || component.type === 'modal'
        || component.type === 'sidePanel')
        && component.components) {
        applyTo(component.components, target);
        continue;
      }
      const sections = component.type === 'tabs' ? component.tabs
        : component.type === 'wizard' ? component.steps
          : component.type === 'accordion' ? component.sections
            : undefined;
      if (sections) {
        for (const section of sections) {
          applyTo(section.components, target);
        }
        continue;
      }
      if (!component.variable) {
        continue;
      }
      if (component.type === 'file' && component.variable in target) {
        target[component.variable] = normalizeFileValue(
          target[component.variable], component.multiple === true);
      }
      if (component.type === 'subform' && component.components) {
        const rows = target[component.variable];
        if (Array.isArray(rows)) {
          target[component.variable] = rows.map((row) => {
            if (!isRecord(row)) return row;
            const copy = { ...row };
            applyTo(component.components ?? [], copy);
            return copy;
          });
        } else if (isRecord(rows)) {
          const copy = { ...rows };
          applyTo(component.components ?? [], copy);
          target[component.variable] = copy;
        }
      }
    }
  };
  applyTo(schema.components, result);
  return result;
}

/**
 * Structured error từ publish/validate (gate B): chấp nhận các vỏ
 * {problems|validations|errors:[...]} và {error:{problems:[...]}},
 * chuẩn hoá alias elementId/componentId, field/property về một shape.
 * Phần tử không phải object bị bỏ, không làm vỡ dock.
 */
export function extractProblems(body: unknown): FormProblem[] {
  if (!isRecord(body)) {
    return [];
  }
  const nested = isRecord(body.error) ? body.error : null;
  const list = body.problems ?? body.validations ?? body.errors
    ?? nested?.problems ?? nested?.validations ?? nested?.errors;
  if (!Array.isArray(list)) return [];
  const str = (v: unknown): string | undefined =>
    typeof v === 'string' && v ? v : undefined;
  return list.filter(isRecord).map((raw) => ({
    problemId: str(raw.problemId) ?? str(raw.code),
    variable: str(raw.variable),
    description: str(raw.description),
    code: str(raw.code) ?? str(raw.problemId),
    path: str(raw.path),
    message: str(raw.message),
    suggestion: str(raw.suggestion),
    elementId: str(raw.elementId) ?? str(raw.componentId),
    field: str(raw.field) ?? str(raw.property),
  }));
}

// --- Form scope theo process/case instance + danh sách definition ---------

export type ScopeType = 'process' | 'case';

export interface WorkInstance {
  id: string;
  scopeType: ScopeType;
  /** processDefinitionKey hoặc caseDefinitionKey tùy scopeType. */
  definitionKey: string;
  name: string;
  startTime?: string | null;
  startedBy?: string | null;
  businessKey?: string | null;
  status?: string | null;
  endTime?: string | null;
  sla?: SlaWorkIndicator | null;
}

/** GET /api/work/process-instances | case-instances:
 *  {items:[{id,processDefinitionKey|caseDefinitionKey,name,startTime}]}. */
export function normalizeWorkInstances(
  payload: unknown,
  scopeType: ScopeType,
): WorkInstance[] {
  const items = Array.isArray(payload)
    ? payload
    : isRecord(payload) && Array.isArray(payload.items)
      ? payload.items
      : [];
  return items.filter(isRecord).map((item) => {
    const itemScope: ScopeType = item.scopeType === 'case'
      || item.kind === 'Case' ? 'case'
      : item.scopeType === 'process' || item.kind === 'Process'
        ? 'process' : scopeType;
    const keyField = itemScope === 'process'
      ? 'processDefinitionKey' : 'caseDefinitionKey';
    return {
    id: String(item.id ?? item.instanceId ?? ''),
    scopeType: itemScope,
    definitionKey: asString(item[keyField]) ?? asString(item.definitionKey) ?? '',
    name: asString(item.name) ?? asString(item[keyField]) ?? tr('form.noName'),
    startTime: asString(item.startTime) ?? asString(item.createTime) ?? null,
    startedBy: asString(item.startedBy) ?? null,
    businessKey: asString(item.businessKey) ?? null,
    status: asString(item.status) ?? null,
    endTime: asString(item.endTime) ?? null,
    sla: normalizeWorkSla(item.sla),
    };
  }).filter((instance) => instance.id !== '');
}

export interface ScopeForm {
  scopeType?: string;
  scopeId?: string;
  formKey?: string;
  schema: FormSchema | null;
  variables: Record<string, unknown>;
}

/** GET /api/forms/process-instances/{id} | case-instances/{id}:
 *  {scopeType,scopeId,formKey,definition,variables,outcomes}.
 *  Instance chưa gắn scope form: formKey/definition null, outcomes [] ->
 *  schema null, formKey undefined, variables vẫn giữ. */
export function normalizeScopeForm(payload: unknown): ScopeForm {
  const record = isRecord(payload) ? payload : {};
  const runtime = normalizeRuntimeForm(payload);
  return {
    scopeType: asString(record.scopeType),
    scopeId: asString(record.scopeId)
      ?? (typeof record.scopeId === 'number' ? String(record.scopeId) : undefined),
    formKey: runtime.formKey,
    schema: runtime.schema,
    variables: runtime.variables,
  };
}

export interface FormDefinitionSummary {
  key: string;
  name: LocalizedText;
  version?: number;
  /** Gate B: DRAFT = chưa từng xuất bản; vắng mặt = payload cũ. */
  status?: 'DRAFT' | 'PUBLISHED';
  /** Gate B: có bản nháp chưa xuất bản đè lên bản đang chạy. */
  hasDraft?: boolean;
}

/** GET /api/forms: {items:[{key,name,version}]} (mảng trần cũng nhận). */
/** GET /api/pages: cùng dạng {items:[{key,name,version}]} như /api/forms. */
export function normalizePageDefinitionList(
  payload: unknown,
): FormDefinitionSummary[] {
  return normalizeFormDefinitionList(payload);
}

export function normalizeFormDefinitionList(
  payload: unknown,
): FormDefinitionSummary[] {
  const items = Array.isArray(payload)
    ? payload
    : isRecord(payload) && Array.isArray(payload.items)
      ? payload.items
      : [];
  return items.filter(isRecord).flatMap((item) => {
    const key = asString(item.key);
    if (!key) {
      return [];
    }
    return [{
      key,
      name: asLocalizedText(item.name) ?? key,
      version: typeof item.version === 'number' ? item.version : undefined,
      ...(item.status === 'DRAFT' || item.status === 'PUBLISHED'
        ? { status: item.status } : {}),
      ...(typeof item.hasDraft === 'boolean'
        ? { hasDraft: item.hasDraft } : {}),
    }];
  });
}

const LEGACY_BLOCK_TYPES = new Set([
  'datatable', 'chart', 'kpi', 'list', 'detail', 'filterBar', 'heading', 'text',
]);

function normalizeUnifiedComponent(raw: unknown, pageKey = ''): FormComponent | null {
  if (!isRecord(raw) || typeof raw.type !== 'string') return null;
  const component = { ...raw } as unknown as FormComponent & Record<string, unknown>;
  if (Array.isArray(raw.columns)) {
    component.columns = raw.columns
      .map(normalizePageColumn)
      .filter((c): c is PageColumn => c !== null);
  }
  // Datasource page cũ nằm ở `datasource`; hợp nhất chuyển sang pageDatasource
  // cho component dữ liệu (select/radio giữ datasource form).
  if (isRecord(raw.pageDatasource)) {
    // Chuẩn hóa cả pageDatasource đã hợp nhất: static options (contract
    // backend) -> items (frontend), parameters/type lạ giữ nguyên.
    component.pageDatasource = normalizePageDatasource(
      raw.pageDatasource, pageDataUrl(pageKey));
  } else if (isRecord(raw.datasource)
      && ['datatable', 'kpi', 'chart', 'list', 'scopeDetail', 'detail']
        .includes(raw.type)) {
    component.pageDatasource = normalizePageDatasource(
      raw.datasource, pageDataUrl(pageKey));
  }
  const polling = canonicalPollingSeconds(
    typeof raw.pollingSeconds === 'number' ? raw.pollingSeconds : undefined);
  if (polling) component.pollingSeconds = polling;
  else delete component.pollingSeconds;
  if (raw.pageSizeOptions !== undefined) {
    const options = canonicalPageSizeOptions(raw.pageSizeOptions);
    if (options) component.pageSizeOptions = options;
    else delete component.pageSizeOptions;
  }
  if (raw.sorts !== undefined) {
    const sorts = canonicalSorts(raw.sorts);
    if (sorts) component.sorts = sorts;
    else delete component.sorts;
  }
  if (raw.keywordVariable !== undefined) {
    const name = typeof raw.keywordVariable === 'string'
      ? raw.keywordVariable.trim() : '';
    if (/^[A-Za-z_][A-Za-z0-9_]*$/.test(name)) {
      component.keywordVariable = name;
    } else {
      delete component.keywordVariable;
    }
  }
  if (raw.type === 'detail') component.type = 'scopeDetail';
  // L14 mixed legacy: một sibling non-legacy kéo cả page sang đường
  // unified, nhưng block legacy vẫn phải giữ nghĩa cũ — text đoạn
  // văn (có `text`, không variable) là label, không phải ô nhập;
  // filterBar là ô lọc keyword. Không đổi thì lưu lại là lật nghĩa.
  if (raw.type === 'text' && raw.text !== undefined
      && typeof raw.variable !== 'string') {
    component.type = 'label';
  }
  if (raw.type === 'filterBar') {
    component.type = 'text';
    if (typeof raw.variable !== 'string') {
      component.variable = 'keyword';
    }
    if (component.placeholder === undefined) {
      component.placeholder = asLocalizedText(raw.label);
    }
  }
  if (Array.isArray(raw.components)) {
    component.components = raw.components
      .map((c) => normalizeUnifiedComponent(c, pageKey))
      .filter((c): c is FormComponent => c !== null);
  }
  for (const key of ['tabs', 'steps', 'sections'] as const) {
    if (Array.isArray(raw[key])) {
      (component as Record<string, unknown>)[key] = (raw[key] as unknown[])
        .filter(isRecord)
        .map((section) => ({
          // L19: giữ mọi field section (description...) thay vì
          // dựng lại từ danh sách trắng làm mất cấu hình lặng lẽ.
          ...section,
          label: asLocalizedText(section.label) ?? '',
          // Giữ điều kiện section: backend tôn trọng khi submit, strip
          // ở đây làm runtime hiện mục đáng lẽ ẩn (mất dữ liệu lặng lẽ).
          ...(section.visibleWhen !== undefined
            ? { visibleWhen: section.visibleWhen } : {}),
          ...(section.enabledWhen !== undefined
            ? { enabledWhen: section.enabledWhen } : {}),
          ...(section.disabled === true ? { disabled: true } : {}),
          // Tab doanh nghiệp: giữ khóa/badge/quyền/đóng qua normalize,
          // strip ở đây làm runtime mất cấu hình lặng lẽ.
          ...(typeof section.key === 'string' ? { key: section.key } : {}),
          ...(typeof section.badgeText === 'string'
            ? { badgeText: section.badgeText } : {}),
          ...(typeof section.badgeVariable === 'string'
            ? { badgeVariable: section.badgeVariable } : {}),
          ...(Array.isArray(section.permissionGroups)
            ? { permissionGroups: section.permissionGroups } : {}),
          ...(section.closable === true ? { closable: true } : {}),
          components: (Array.isArray(section.components) ? section.components : [])
            .map((c) => normalizeUnifiedComponent(c, pageKey))
            .filter((c): c is FormComponent => c !== null),
        }));
    }
  }
  if (Array.isArray(raw.detailComponents)) {
    component.detailComponents = raw.detailComponents
      .map((c) => normalizeUnifiedComponent(c, pageKey))
      .filter((c): c is FormComponent => c !== null);
  }
  return component;
}

/**
 * Page hợp nhất từ backend: format mới (modelType=page hoặc component
 * ngoài 8 block cũ) đọc thẳng cây component; format cũ qua converter.
 */
export function normalizeUnifiedPageDefinition(
  payload: unknown, fallbackKey: string,
): UnifiedPageSchema | null {
  const record = unwrapDefinition(payload);
  if (!record) return null;
  const components = Array.isArray(record.components) ? record.components : [];
  const unified = record.modelType === 'page'
    || components.some((c) => isRecord(c)
      && typeof c.type === 'string' && !LEGACY_BLOCK_TYPES.has(c.type));
  if (!unified) {
    const legacy = normalizePageDefinition(payload, fallbackKey);
    return legacy ? legacyPageToUnified(legacy) : null;
  }
  const key = asString(record.key) ?? fallbackKey;
  return {
    key,
    name: asLocalizedText(record.name) ?? key,
    modelType: 'page',
    schemaVersion: 2,
    components: components
      .map((c) => normalizeUnifiedComponent(c, key))
      .filter((c): c is FormComponent => c !== null),
    outcomes: [],
    ...(record.expressionSemanticsVersion === 1
      || record.expressionSemanticsVersion === 2
      ? { expressionSemanticsVersion: record.expressionSemanticsVersion }
      : {}),
    ...(record.favorite === true ? { favorite: true } : {}),
    ...(asLocalizedText(record.description)
      ? { description: asLocalizedText(record.description) } : {}),
    ...(Array.isArray(record.allowedGroups)
      ? { allowedGroups: record.allowedGroups.filter(
          (g): g is string => typeof g === 'string' && g.trim() !== '') }
      : {}),
    ...(['case', 'process', 'none'].includes(String(record.scopeType))
      ? { scopeType: record.scopeType as 'case' | 'process' | 'none' } : {}),
    ...(asString(record.scopeFormKey)
      ? { scopeFormKey: asString(record.scopeFormKey) } : {}),
    ...(typeof record.version === 'number'
      ? { version: record.version } : {}),
  };
}
