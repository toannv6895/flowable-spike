import type {
  RecordFieldDef,
  RecordTypeDef,
  RecordView,
} from '../../api/recordReports';

/**
 * Logic thuần màn báo cáo/in + bản ghi (test không cần server):
 * trường hiện theo dữ liệu mặt nạ, bộ lọc tìm kiếm, định dạng giá
 * trị, thang biểu đồ. Không mặt nạ phía frontend thay cổng —
 * trường ẩn vắng khỏi dữ liệu server trả, logic chỉ không chào
 * trường sensitive làm cột/lọc.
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
): RecordFieldDef[] {
  return sortedFields(definition).filter((field) => field.searchable
    && !field.sensitive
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
): Record<string, unknown> | null {
  const value = keyword.trim();
  if (!value) return null;
  const fields = searchableFields(definition).filter((field) => {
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
  if (text.trim() !== '' && Number.isFinite(numeric)
    && /^-?\d+(\.\d+)?$/.test(text.trim())) {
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
