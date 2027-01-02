import {
  ComponentType, ExcelMode, FormComponent, GridHeaderIconMode,
  PageColumn, RecordBinding,
  RecordBindingView, RecordSelectable, RefreshTrigger, ValueSource,
} from './schema';

// Logic thuần cho field-first define (lát A2): nguồn cập nhật giá trị
// (valueSource) và binding bản ghi (recordBinding) gắn trên element
// Biểu mẫu/Trang mẫu hiện có. Không dựng builder riêng: loại bản ghi,
// hành động, báo cáo, mẫu in vẫn là model Design, element chỉ giữ
// field tham chiếu tới chúng và runtime render component sẵn có.

export const RECORD_BINDING_VIEWS: readonly RecordBindingView[] = [
  'list', 'detail', 'action', 'excelExport', 'excelImport',
  'report', 'print', 'balances', 'history', 'kanban', 'timeline',
];

/** View cần một bản ghi cụ thể (recordId) để render. */
export const RECORD_BINDING_ID_VIEWS: readonly RecordBindingView[] = [
  'detail', 'action', 'print', 'balances', 'history', 'timeline',
];

/** Element hiện có nhận field recordBinding (bảng/chi tiết/nút/link)
 *  cộng element bản ghi tối thiểu `record`. Element khác không hiện
 *  field này trong editor để tránh cấu hình chết. */
export const RECORD_BINDING_TYPES: readonly ComponentType[] = [
  'record', 'datatable', 'list', 'masterDetail', 'scopeDetail',
  'queryTable', 'dataObjectTable', 'button', 'link',
];

export function supportsRecordBinding(type: ComponentType): boolean {
  return RECORD_BINDING_TYPES.includes(type);
}

/** Binding đủ để render thật: report cần reportKey; các view còn lại
 *  cần typeKey; view theo bản ghi cần thêm nguồn recordId. */
export function isRecordBindingComplete(
  binding: RecordBinding | undefined,
): boolean {
  if (!binding) return false;
  if (binding.view === 'report') return Boolean(binding.reportKey?.trim());
  if (!binding.typeKey?.trim()) return false;
  if (binding.view === 'timeline'
    && !(binding.sources ?? []).some((source) =>
      source.typeKey?.trim() && source.referenceField?.trim())) {
    return false;
  }
  if (RECORD_BINDING_ID_VIEWS.includes(binding.view)) {
    return Boolean(binding.recordIdVariable?.trim()
      || binding.recordId?.trim());
  }
  return true;
}

/** recordId hiệu dụng: biến form thắng; recordId tĩnh có thể chứa
 *  {{variable}} (một biến duy nhất) hoặc giá trị trần. Trả '' khi
 *  chưa xác định được bản ghi (runtime hiện trạng thái trống trung
 *  tính, không gọi API với id rỗng). */
export function resolveRecordId(
  binding: RecordBinding | undefined,
  values: Record<string, unknown>,
): string {
  if (!binding) return '';
  const fromVariable = binding.recordIdVariable?.trim()
    ? values[binding.recordIdVariable.trim()] : undefined;
  if (typeof fromVariable === 'string' && fromVariable.trim()) {
    return fromVariable.trim();
  }
  if (typeof fromVariable === 'number') return String(fromVariable);
  const raw = binding.recordId?.trim() ?? '';
  const template = /^\{\{\s*([A-Za-z_$][\w$]*)\s*\}\}$/.exec(raw);
  if (template) {
    const value = values[template[1]];
    return typeof value === 'string' ? value.trim()
      : typeof value === 'number' ? String(value) : '';
  }
  return raw;
}

/** Lối mở nhanh tới model loại bản ghi trong Design từ element. */
export function recordTypeDesignHash(typeKey: string): string {
  return `#/design/recordType/${encodeURIComponent(typeKey)}`;
}

/** Nguồn giá trị hiệu dụng: valueSource tường minh thắng; definition
 *  cũ chỉ có computed/defaultValue được suy ra để editor hiện đúng
 *  mà không cần migrate. */
export function inferValueSource(
  component: FormComponent,
): ValueSource | undefined {
  if (component.valueSource) return component.valueSource;
  if (component.computed) {
    return { kind: 'expression', expression: component.computed };
  }
  if (component.defaultValue !== undefined) {
    return { kind: 'static', value: component.defaultValue };
  }
  return undefined;
}

/** Patch khi đổi nguồn giá trị: đồng bộ defaultValue/computed cũ để
 *  backend validator + submit (computed ghi đè phía server) và
 *  definition cũ đọc lại vẫn đúng; record/recordField không có
 *  tương đương computed nên xoá cả hai, runtime tự nạp qua API. */
export function valueSourcePatch(
  source: ValueSource | undefined,
): Partial<FormComponent> {
  if (!source) {
    return { valueSource: undefined, defaultValue: undefined,
      computed: undefined };
  }
  switch (source.kind) {
    case 'static':
      return { valueSource: source, defaultValue: source.value,
        computed: undefined };
    case 'variable':
      return { valueSource: source, defaultValue: undefined,
        computed: source.variable?.trim() || undefined };
    case 'expression':
      return { valueSource: source, defaultValue: undefined,
        computed: source.expression?.trim() || undefined };
    default:
      return { valueSource: source, defaultValue: undefined,
        computed: undefined };
  }
}

/** Biểu thức computed hiệu dụng kể cả definition chỉ khai
 *  valueSource variable/expression (chưa đồng bộ computed). */
export function effectiveComputed(
  component: FormComponent,
): string | undefined {
  if (component.computed) return component.computed;
  const source = component.valueSource;
  if (source?.kind === 'variable') return source.variable?.trim() || undefined;
  if (source?.kind === 'expression') {
    return source.expression?.trim() || undefined;
  }
  return undefined;
}

/** Giá trị do nguồn ngoài cập nhật (biến/biểu thức/bản ghi) là
 *  chỉ đọc ở runtime: sửa tay sẽ bị nguồn ghi đè ở lần cập nhật sau. */
export function isValueSourceReadOnly(component: FormComponent): boolean {
  const kind = inferValueSource(component)?.kind;
  return kind !== undefined && kind !== 'static';
}

/** Giá trị tĩnh hiệu dụng cho applyDefaultValues. */
export function effectiveDefaultValue(
  component: FormComponent,
): unknown {
  if (component.defaultValue !== undefined) return component.defaultValue;
  return component.valueSource?.kind === 'static'
    ? component.valueSource.value : undefined;
}

/** Cấu hình bảng bản ghi hiệu dụng: field giàu trong recordBinding
 *  thắng field cấp element của datatable thường (columns/
 *  selectionVariable/pageSize/showTotal/selectable đã có từ trước),
 *  để definition cũ đặt ở cấp element vẫn chạy và bản publish từ
 *  gói template (đặt trong binding) không bị ghi đè. */
export interface RecordListConfig {
  columns?: PageColumn[];
  searchFields?: string[];
  selectionVariable?: string;
  pageSize?: number;
  showTotal?: boolean;
  selectable: RecordSelectable;
  excelMode?: ExcelMode;
  /** Lọc cố định đã giải giá trị (recordBinding.filter): trường
   *  bằng giá trị; value rỗng = chưa chọn bản ghi neo, bảng trống. */
  fixedFilter?: { field: string; value: string };
  /** Nhãn trạng thái theo locale từ recordBinding.statusLabels. */
  statusLabels?: Record<string, import('./schema').LocalizedText>;
  chrome?: 'full' | 'embedded';
  hideRowActions?: boolean;
  searchVariable?: string;
  hideSearch?: boolean;
  /** R137 icon header cột, mặc định 'menu' (chỉ ⋮). */
  headerIconMode?: GridHeaderIconMode;
}

/** Giải recordBinding.filter theo biến form hiện tại. */
export function resolveRecordListFilter(
  binding: RecordBinding | undefined,
  values: Record<string, unknown>,
): { field: string; value: string } | undefined {
  const filter = binding?.filter;
  if (!filter?.field?.trim()) return undefined;
  const fromVariable = filter.valueVariable?.trim()
    ? values[filter.valueVariable.trim()] : undefined;
  const value = typeof fromVariable === 'string'
    ? fromVariable.trim()
    : typeof fromVariable === 'number' ? String(fromVariable)
      : (filter.value ?? '').trim();
  return { field: filter.field.trim(), value };
}

export function effectiveRecordListConfig(
  component: FormComponent,
): RecordListConfig {
  const binding = component.recordBinding;
  const selectionVariable = binding?.selectionVariable?.trim()
    || component.selectionVariable?.trim() || undefined;
  return {
    columns: binding?.columns?.length ? binding.columns
      : component.columns,
    searchFields: binding?.searchFields?.length
      ? binding.searchFields : undefined,
    selectionVariable,
    pageSize: binding?.pageSize ?? component.pageSize,
    showTotal: binding?.showTotal ?? component.showTotal,
    selectable: binding?.selectable ?? component.selectable
      ?? (selectionVariable ? 'single' : 'none'),
    excelMode: component.excelMode,
    statusLabels: binding?.statusLabels,
    chrome: binding?.chrome,
    hideRowActions: binding?.hideRowActions,
    searchVariable: binding?.searchVariable,
    hideSearch: binding?.hideSearch,
    headerIconMode: binding?.headerIconMode
      ?? component.tableConfig?.headerIconMode,
  };
}

/** Giá trị ghi vào selectionVariable: single là id (rỗng khi bỏ
 *  chọn), multiple là mảng id, none không ghi. */
export function selectionValue(
  selectable: RecordSelectable,
  ids: string[],
): string | string[] | undefined {
  if (selectable === 'multiple') return [...ids];
  if (selectable === 'single') return ids[0] ?? '';
  return undefined;
}

/** Id đang chọn đọc lại từ biến form (single: chuỗi, multiple: mảng). */
export function selectedIdsFromValue(value: unknown): string[] {
  if (typeof value === 'string') return value.trim() ? [value.trim()] : [];
  if (Array.isArray(value)) {
    return value.filter((item): item is string =>
      typeof item === 'string' && item.trim() !== '');
  }
  return [];
}

/** valueSource có khai làm mới khi sự kiện nối này xảy ra không. */
export function refreshOnMatches(
  source: ValueSource | undefined,
  trigger: RefreshTrigger | null,
): boolean {
  return trigger !== null
    && (source?.refreshOn ?? []).includes(trigger);
}

/**
 * Resolve nguồn hệ thống trên field từ ngữ cảnh runtime: người dùng
 * hiện tại, Hồ sơ/Việc/quy trình/tài liệu đang mở, đơn vị tổ chức.
 * Thiếu ngữ cảnh trả undefined (trung tính, không bịa giá trị).
 */
export function resolveSystemValueSource(
  source: ValueSource,
  context: Record<string, unknown>,
): unknown {
  if (source.kind !== 'system' || !source.source) return undefined;
  const root = context[source.source];
  if (root === undefined || root === null) return undefined;
  if (!source.field) return root;
  if (typeof root === 'object') {
    return (root as Record<string, unknown>)[source.field];
  }
  return source.field === 'id' || source.field === 'name'
    ? root : undefined;
}
