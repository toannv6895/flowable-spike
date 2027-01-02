import type {
  RecordFieldDef,
  RecordTypeDef,
  RecordView,
} from '../../api/recordReports';
import type {
  DateColumnConfig, NumericColumnConfig,
} from '../../formspike/columnFormat';

/**
 * Logic thuần màn báo cáo/in + bản ghi (test không cần server):
 * trường hiện theo dữ liệu mặt nạ, bộ lọc tìm kiếm, định dạng giá
 * trị, thang biểu đồ. Không mặt nạ phía frontend thay cổng —
 * trường ẩn vắng khỏi dữ liệu server trả, logic không chào trường
 * sensitive làm cột danh sách; tìm kiếm sensitive searchable vẫn
 * gửi lên server — cổng quyền quyết, thiếu quyền panel thử lại
 * không kèm trường nhạy cảm (CRM lát B).
 */

export function isSystemMaintained(field: RecordFieldDef): boolean {
  return Boolean(field.computedExpression?.source)
    || field.movement != null
    || field.rollup != null;
}

export function sortedFields(definition: RecordTypeDef): RecordFieldDef[] {
  return [...definition.fields].sort(
    (a, b) => (a.order ?? 999) - (b.order ?? 999));
}

/** Cột danh sách: trường vô hướng/tham chiếu không nhạy cảm, tối đa 6. */
export function listColumns(
  definition: RecordTypeDef,
  rows: RecordView[],
): RecordFieldDef[] {
  const present = new Set<string>();
  rows.forEach((row) => Object.keys(row.data).forEach(
    (key) => present.add(key)));
  return sortedFields(definition)
    .filter((field) => !field.sensitive
      && field.kind !== 'CHILD_COLLECTION'
      && field.kind !== 'RELATION'
      && (rows.length === 0 || present.has(field.name)))
    .slice(0, 6);
}

/** Trường chi tiết: chỉ trường có mặt trong dữ liệu đã mặt nạ. */
export function detailFields(
  definition: RecordTypeDef,
  record: RecordView,
): RecordFieldDef[] {
  return sortedFields(definition).filter(
    (field) => field.kind !== 'CHILD_COLLECTION'
      && field.kind !== 'RELATION'
      && Object.prototype.hasOwnProperty.call(record.data, field.name));
}

/**
 * Trường form tạo/sửa: bỏ hệ thống duy trì + tập con/quan hệ.
 * Sửa: chỉ trường có mặt trong bản ghi (ẩn theo hàng không hiện);
 * tạo: mọi trường ghi được, server chối trường cấm nêu tên.
 */
export function formFields(
  definition: RecordTypeDef,
  record: RecordView | null,
): RecordFieldDef[] {
  return sortedFields(definition).filter((field) => {
    if (field.kind === 'CHILD_COLLECTION' || field.kind === 'RELATION') {
      return false;
    }
    if (isSystemMaintained(field)) return false;
    if (record && !Object.prototype.hasOwnProperty.call(
      record.data, field.name)) {
      return false;
    }
    return true;
  });
}

export function searchableFields(
  definition: RecordTypeDef,
  includeSensitive = true,
): RecordFieldDef[] {
  return sortedFields(definition).filter((field) => field.searchable
    && (includeSensitive || !field.sensitive)
    && field.kind !== 'CHILD_COLLECTION'
    && field.kind !== 'RELATION');
}

export function sortableFields(
  definition: RecordTypeDef,
): RecordFieldDef[] {
  return sortedFields(definition).filter((field) => !field.sensitive
    && field.kind !== 'CHILD_COLLECTION'
    && field.kind !== 'RELATION'
    && (field.indexed || field.aggregatable || field.unique));
}

/**
 * Bộ lọc tìm kiếm: contains trên trường searchable dạng chữ,
 * HOẶC giữa các trường; không trường nào thì null (không lọc
 * trong bộ nhớ thay server).
 */
export function searchFilter(
  definition: RecordTypeDef,
  keyword: string,
  includeSensitive = true,
): Record<string, unknown> | null {
  const value = keyword.trim();
  if (!value) return null;
  const fields = searchableFields(definition, includeSensitive)
    .filter((field) => {
    const ref = (field.typeRef ?? '').toLowerCase();
    return field.kind === 'REFERENCE'
      || ['string', 'text', 'enum', ''].includes(ref);
  });
  if (fields.length === 0) return null;
  const clauses = fields.map((field) => ({
    field: field.name, op: 'contains', value,
  }));
  return clauses.length === 1 ? clauses[0] : { or: clauses };
}

export function combineFilters(
  ...filters: (Record<string, unknown> | null)[]
): Record<string, unknown> | null {
  const present = filters.filter(
    (filter): filter is Record<string, unknown> => filter != null);
  if (present.length === 0) return null;
  if (present.length === 1) return present[0];
  return { and: present };
}

export function statusFilter(
  status: string,
): Record<string, unknown> | null {
  return status ? { field: 'status', op: 'eq', value: status } : null;
}

/** Giá trị hiển thị: không UUID thô, boolean theo locale. */
export function displayValue(
  value: unknown,
  locale: string,
  referenceLabel?: string,
): string {
  if (value == null || value === '') return '—';
  if (referenceLabel != null) return referenceLabel;
  if (typeof value === 'boolean') {
    return value ? (locale === 'vi' ? 'Có' : 'Yes')
      : (locale === 'vi' ? 'Không' : 'No');
  }
  if (typeof value === 'object') return '—';
  const text = String(value);
  if (/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
    .test(text)) {
    return '—';
  }
  const numeric = Number(text);
  // R114: chuỗi bắt đầu bằng 0 (điện thoại/mã) giữ nguyên, không
  // định dạng số làm mất số 0 đầu (0901234567 -> 901.234.567).
  if (text.trim() !== '' && Number.isFinite(numeric)
    && /^-?\d+(\.\d+)?$/.test(text.trim())
    && !/^-?0\d/.test(text.trim())) {
    return numeric.toLocaleString(locale === 'vi' ? 'vi-VN' : 'en-US', {
      maximumFractionDigits: 10,
    });
  }
  return text;
}

/** Nhãn hàng cho select tham chiếu: mã nghiệp vụ hoặc trường chữ đầu. */
export function recordLabel(record: RecordView): string {
  if (record.businessKey) return record.businessKey;
  for (const value of Object.values(record.data)) {
    if (typeof value === 'string' && value.trim()
      && !/^[0-9a-f-]{36}$/i.test(value)) {
      return value;
    }
  }
  return record.status ?? '—';
}

/** Thang cột biểu đồ: tỉ lệ 0..1 theo giá trị lớn nhất tuyệt đối. */
export function barRatios(values: (number | null)[]): number[] {
  const max = Math.max(0, ...values.map(
    (value) => Math.abs(value ?? 0)));
  if (max === 0) return values.map(() => 0);
  return values.map((value) => Math.abs(value ?? 0) / max);
}

export function numericCell(value: unknown): number | null {
  if (value == null || value === '') return null;
  const parsed = Number(value);
  return Number.isFinite(parsed) ? parsed : null;
}

/** Mã tự sinh từ tên: bỏ dấu, chữ thường, gạch dưới. */
export function slugKey(name: string): string {
  const slug = name.normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd').replace(/Đ/g, 'D')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '');
  return slug ? (/^[a-z]/.test(slug) ? slug : `r_${slug}`) : '';
}

/** Cột khai trong recordBinding.columns (PageColumn rút gọn cấu trúc). */
export interface ConfiguredListColumn {
  name: string;
  label?: string | { vi?: string; en?: string };
  cellType?: string;
  sortable?: boolean;
  filterable?: boolean;
  hidden?: boolean;
  headerIcon?: string;
  badgeStyles?: Record<string, {
    background?: string; color?: string; icon?: string;
  }>;
  badgeColors?: Record<string, string>;
  /** R138 format cột date/numeric + legacy format string. */
  format?: string;
  date?: DateColumnConfig;
  numeric?: NumericColumnConfig;
}

/**
 * Cột cấu hình hiện được: bỏ cột ẩn, trường nhạy cảm/tập con/quan
 * hệ và trường không còn trong định nghĩa (cấu hình chết không chào
 * dữ liệu); cột status là trạng thái bản ghi, luôn hiện được.
 */
export function visibleConfiguredColumns(
  definition: RecordTypeDef,
  columns: ConfiguredListColumn[] | undefined,
): ConfiguredListColumn[] {
  if (!columns?.length) return [];
  const fields = new Map(definition.fields.map(
    (field) => [field.name, field]));
  return columns.filter((column) => {
    if (column.hidden) return false;
    if (column.name === "status") return true;
    const field = fields.get(column.name);
    return field != null && !field.sensitive
      && field.kind !== "CHILD_COLLECTION"
      && field.kind !== "RELATION";
  });
}

/**
 * Tìm kiếm theo đúng searchFields khai trong binding: contains HOẶC
 * giữa các trường chữ/tham chiếu không nhạy cảm; trường khai mà
 * không tìm được thì bỏ, không còn trường nào thì không lọc.
 */
export function searchFilterForFields(
  definition: RecordTypeDef,
  searchFields: string[] | undefined,
  keyword: string,
  includeSensitive = true,
): Record<string, unknown> | null {
  const value = keyword.trim();
  if (!value) return null;
  if (!searchFields?.length) {
    return searchFilter(definition, keyword, includeSensitive);
  }
  const wanted = new Set(searchFields);
  const fields = definition.fields.filter((field) => {
    if (!wanted.has(field.name)
      || (!includeSensitive && field.sensitive)
      || field.kind === "CHILD_COLLECTION"
      || field.kind === "RELATION") return false;
    const ref = (field.typeRef ?? "").toLowerCase();
    return field.kind === "REFERENCE"
      || ["string", "text", "enum", ""].includes(ref);
  });
  if (fields.length === 0) return null;
  const clauses = fields.map((field) => ({
    field: field.name, op: "contains", value,
  }));
  return clauses.length === 1 ? clauses[0] : { or: clauses };
}

/** Lọc theo cột filterable: chữ contains, số/ngày/bool/enum eq.
 *  R132: giá trị mã hoá `op:value` từ popup lọc typed (GridControl)
 *  -> clause operator thật của server (eq/ne/lt/lte/gt/gte/in/
 *  contains/startswith); between tách gte+lte. Giá trị trần giữ
 *  hành vi legacy. */
export function columnValueFilters(
  definition: RecordTypeDef,
  values: Record<string, string>,
  includeSensitive = true,
): Record<string, unknown> | null {
  const fields = new Map(definition.fields.map(
    (field) => [field.name, field]));
  const clauses: Record<string, unknown>[] = [];
  for (const [name, raw] of Object.entries(values)) {
    const value = raw.trim();
    if (!value || fields.get(name) == null
      || (!includeSensitive && fields.get(name)?.sensitive)) continue;
    const match = /^(contains|startsWith|eq|ne|gt|gte|lt|lte|between|in):([\s\S]*)$/
      .exec(value);
    if (match) {
      const [, operator, operand] = match;
      if (operator === "between") {
        const [from, to] = operand.split("..");
        if (from?.trim()) {
          clauses.push({ field: name, op: "gte", value: from.trim() });
        }
        if (to?.trim()) {
          clauses.push({ field: name, op: "lte", value: to.trim() });
        }
      } else if (operator === "in") {
        try {
          const list = JSON.parse(operand) as unknown[];
          if (Array.isArray(list) && list.length > 0) {
            clauses.push({ field: name, op: "in", value: list });
          }
        } catch { /* operand hỏng: bỏ clause, không gửi rác */ }
      } else if (operand.trim()) {
        clauses.push({
          field: name,
          op: operator === "startsWith" ? "startswith" : operator,
          value: operand.trim(),
        });
      }
      continue;
    }
    const ref = (fields.get(name)?.typeRef ?? "").toLowerCase();
    const exact = ["decimal", "integer", "long", "double", "float",
        "number", "money", "quantity", "date", "datetime",
        "timestamp", "instant", "date-time", "boolean",
        "bool", "enum"].includes(ref);
    clauses.push({
      field: name,
      op: exact ? "eq" : "contains",
      value,
    });
  }
  if (clauses.length === 0) return null;
  return clauses.length === 1 ? clauses[0] : { and: clauses };
}

/** R112 validation phía client cho form tạo/sửa bản ghi: required,
 *  pattern, số + min/max theo định nghĩa trường. Server vẫn là
 *  cổng cuối; client chặn sớm với lỗi theo từng trường. */
export type RecordFieldErrorKind =
  'required' | 'pattern' | 'number' | 'min' | 'max';
export function validateRecordFormValues(
  fields: RecordFieldDef[],
  values: Record<string, string>,
  readOnlyOf: (name: string) => boolean = () => false,
): { field: string; kind: RecordFieldErrorKind }[] {
  const errors: { field: string; kind: RecordFieldErrorKind }[] = [];
  for (const field of fields) {
    if (readOnlyOf(field.name)) continue;
    const raw = (values[field.name] ?? '').trim();
    if (!raw) {
      if (field.required) {
        errors.push({ field: field.name, kind: 'required' });
      }
      continue;
    }
    if (field.pattern) {
      try {
        if (!new RegExp(field.pattern).test(raw)) {
          errors.push({ field: field.name, kind: 'pattern' });
          continue;
        }
      } catch { /* pattern hỏng phía định nghĩa: server quyết */ }
    }
    const ref = (field.typeRef ?? '').toLowerCase();
    if (['decimal', 'integer', 'long', 'double', 'float', 'number',
      'money', 'quantity'].includes(ref)) {
      const num = Number(raw.replace(/\s/g, '').replace(',', '.'));
      if (!Number.isFinite(num)) {
        errors.push({ field: field.name, kind: 'number' });
        continue;
      }
      if (field.minValue != null && field.minValue !== ''
        && num < Number(field.minValue)) {
        errors.push({ field: field.name, kind: 'min' });
      } else if (field.maxValue != null && field.maxValue !== ''
        && num > Number(field.maxValue)) {
        errors.push({ field: field.name, kind: 'max' });
      }
    }
  }
  return errors;
}
