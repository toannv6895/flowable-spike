// Logic thuần của builder dữ liệu (Data Object / Dictionary / Master Data).
// Nguồn sự thật là draft object; tab JSON chỉ là một cách soạn khác của
// cùng draft (đồng bộ hai chiều ở shared.tsx). Mọi hàm ở đây không chạm
// DOM/mạng để test được bằng vitest node.
import type {
  DataDictionaryDefinition,
  DataObjectDefinition,
  DictionaryFieldDef,
  DictionaryTypeDef,
  MasterDataCollection,
} from '../../api/types';

/** Kiểu nguyên thủy backend chấp nhận (TypeKinds.PRIMITIVES). */
export const PRIMITIVE_TYPES = [
  'string', 'integer', 'long', 'double', 'decimal', 'float',
  'boolean', 'date', 'contentItem',
] as const;

export const TYPE_KINDS = ['object', 'array', 'enum', 'contentItem', 'primitive'] as const;

export interface FieldIssue {
  /** Đường dẫn ổn định để UI gắn lỗi vào đúng dòng, vd types[0].fields[2].name */
  path: string;
  messageKey: string;
  params?: (string | number)[];
}

const blank = (v: string | null | undefined) => !v || !v.trim();

export function emptyField(order: number): DictionaryFieldDef {
  return { name: '', typeRef: 'string', required: false, pattern: null, labels: null, order };
}

export function emptyType(name = ''): DictionaryTypeDef {
  return { name, kind: 'object', fields: [emptyField(1)], itemType: null, enumValues: null, labels: null };
}

export function newDictionary(tenant: string): DataDictionaryDefinition {
  return { key: '', name: '', tenantId: tenant, version: 0, types: [emptyType()] };
}

export function newDataObject(tenant: string): DataObjectDefinition {
  return {
    key: '', name: '', tenantId: tenant, version: 0,
    dictionaryKey: null, typeName: null, storageType: 'INTERNAL',
    serviceKey: null, operations: {}, lookupKeyField: null,
    externalIdField: null, allowedGroups: [], fieldMappings: [],
  };
}

export function newMasterData(tenant: string): MasterDataCollection {
  return { key: '', name: '', tenantId: tenant, version: 0, items: [] };
}

/** Chuẩn hoá trước khi gửi: version 0 (backend tự tăng), cắt khoảng trắng mã. */
export function normalizeDictionary(d: DataDictionaryDefinition): DataDictionaryDefinition {
  return {
    ...d,
    key: d.key.trim(),
    name: d.name?.trim() ? d.name.trim() : null,
    version: 0,
    types: (d.types ?? []).map((t) => ({
      ...t,
      name: t.name.trim(),
      kind: t.kind || 'object',
      fields: (t.fields ?? []).map((f, i) => ({
        ...f,
        name: f.name.trim(),
        order: i + 1,
        pattern: blank(f.pattern) ? null : f.pattern!.trim(),
        defaultExpression: blank(f.defaultExpression) ? null : f.defaultExpression!.trim(),
        referenceType: blank(f.referenceType) ? null : f.referenceType!.trim(),
      })),
      itemType: blank(t.itemType) ? null : t.itemType!.trim(),
      enumValues: t.enumValues ? t.enumValues.map((v) => v.trim()).filter(Boolean) : null,
    })),
  };
}

export function normalizeDataObject(d: DataObjectDefinition): DataObjectDefinition {
  const operations: Record<string, string> = {};
  for (const [k, v] of Object.entries(d.operations ?? {})) {
    if (k.trim() && v?.trim()) operations[k.trim()] = v.trim();
  }
  return {
    ...d,
    key: d.key.trim(),
    name: d.name?.trim() ? d.name.trim() : null,
    version: 0,
    storageType: (d.storageType || 'INTERNAL').toUpperCase(),
    dictionaryKey: blank(d.dictionaryKey) ? null : d.dictionaryKey!.trim(),
    typeName: blank(d.typeName) ? null : d.typeName!.trim(),
    serviceKey: blank(d.serviceKey) ? null : d.serviceKey!.trim(),
    lookupKeyField: blank(d.lookupKeyField) ? null : d.lookupKeyField!.trim(),
    externalIdField: blank(d.externalIdField) ? null : d.externalIdField!.trim(),
    allowedGroups: (d.allowedGroups ?? []).map((g) => g.trim()).filter(Boolean),
    operations,
    fieldMappings: (d.fieldMappings ?? [])
      .map((m) => ({ name: m.name.trim(), path: m.path.trim() }))
      .filter((m) => m.name || m.path),
  };
}

export function normalizeMasterData(c: MasterDataCollection): MasterDataCollection {
  return {
    ...c,
    key: c.key.trim(),
    name: c.name?.trim() ? c.name.trim() : null,
    version: 0,
    items: (c.items ?? []).map((item, i) => ({
      ...item,
      id: item.id.trim(),
      label: item.label.trim(),
      value: blank(item.value) ? null : item.value!.trim(),
      sortOrder: item.sortOrder ?? i + 1,
    })),
  };
}

export function validateDictionary(d: DataDictionaryDefinition): FieldIssue[] {
  const issues: FieldIssue[] = [];
  if (blank(d.key)) issues.push({ path: 'key', messageKey: 'dataBuilder.errKeyRequired' });
  const types = d.types ?? [];
  if (types.length === 0) issues.push({ path: 'types', messageKey: 'dataBuilder.errNoType' });
  const typeNames = new Set<string>();
  types.forEach((t, ti) => {
    if (blank(t.name)) {
      issues.push({ path: `types[${ti}].name`, messageKey: 'dataBuilder.errTypeNameRequired' });
    } else if (typeNames.has(t.name.trim())) {
      issues.push({ path: `types[${ti}].name`, messageKey: 'dataBuilder.errTypeDuplicate', params: [t.name.trim()] });
    } else typeNames.add(t.name.trim());
  });
  const resolvable = (ref: string | null | undefined) =>
    !!ref && !blank(ref)
    && ((PRIMITIVE_TYPES as readonly string[]).includes(ref.trim()) || typeNames.has(ref.trim()));
  types.forEach((t, ti) => {
    const kind = (t.kind || 'object').toLowerCase();
    if (kind === 'array' && !resolvable(t.itemType)) {
      issues.push({ path: `types[${ti}].itemType`, messageKey: 'dataBuilder.errItemType', params: [t.name || ti + 1] });
    }
    if (kind === 'enum' && !(t.enumValues ?? []).some((v) => v.trim())) {
      issues.push({ path: `types[${ti}].enumValues`, messageKey: 'dataBuilder.errEnumEmpty', params: [t.name || ti + 1] });
    }
    if (kind !== 'object') return;
    const fieldNames = new Set<string>();
    (t.fields ?? []).forEach((f, fi) => {
      const base = `types[${ti}].fields[${fi}]`;
      if (blank(f.name)) {
        issues.push({ path: `${base}.name`, messageKey: 'dataBuilder.errFieldNameRequired' });
      } else if (fieldNames.has(f.name.trim())) {
        issues.push({ path: `${base}.name`, messageKey: 'dataBuilder.errFieldDuplicate', params: [f.name.trim()] });
      } else fieldNames.add(f.name.trim());
      if (!resolvable(f.typeRef)) {
        issues.push({ path: `${base}.typeRef`, messageKey: 'dataBuilder.errTypeRefUnknown', params: [f.typeRef || '—'] });
      }
      if (!blank(f.referenceType) && !typeNames.has(f.referenceType!.trim())) {
        issues.push({ path: `${base}.referenceType`, messageKey: 'dataBuilder.errRelationUnknown', params: [f.referenceType!.trim()] });
      }
      if (!blank(f.pattern)) {
        try { new RegExp(f.pattern!); } catch {
          issues.push({ path: `${base}.pattern`, messageKey: 'dataBuilder.errPatternInvalid' });
        }
      }
    });
  });
  return issues;
}

export function validateDataObject(d: DataObjectDefinition): FieldIssue[] {
  const issues: FieldIssue[] = [];
  if (blank(d.key)) issues.push({ path: 'key', messageKey: 'dataBuilder.errKeyRequired' });
  const storage = (d.storageType || 'INTERNAL').toUpperCase();
  if (storage !== 'INTERNAL' && storage !== 'SERVICE') {
    issues.push({ path: 'storageType', messageKey: 'dataBuilder.errStorageUnknown', params: [d.storageType] });
  }
  if (storage === 'SERVICE' && blank(d.serviceKey)) {
    issues.push({ path: 'serviceKey', messageKey: 'dataBuilder.errServiceRequired' });
  }
  if (!blank(d.typeName) && blank(d.dictionaryKey)) {
    issues.push({ path: 'dictionaryKey', messageKey: 'dataBuilder.errDictionaryRequired' });
  }
  const seen = new Set<string>();
  (d.fieldMappings ?? []).forEach((m, i) => {
    if (!m.name.trim() && !m.path.trim()) return;
    if (blank(m.name)) issues.push({ path: `fieldMappings[${i}].name`, messageKey: 'dataBuilder.errMappingName' });
    else if (seen.has(m.name.trim())) {
      issues.push({ path: `fieldMappings[${i}].name`, messageKey: 'dataBuilder.errFieldDuplicate', params: [m.name.trim()] });
    } else seen.add(m.name.trim());
    if (blank(m.path)) issues.push({ path: `fieldMappings[${i}].path`, messageKey: 'dataBuilder.errMappingPath' });
  });
  return issues;
}

export function validateMasterData(c: MasterDataCollection): FieldIssue[] {
  const issues: FieldIssue[] = [];
  if (blank(c.key)) issues.push({ path: 'key', messageKey: 'dataBuilder.errKeyRequired' });
  const seen = new Set<string>();
  (c.items ?? []).forEach((item, i) => {
    if (blank(item.id)) issues.push({ path: `items[${i}].id`, messageKey: 'dataBuilder.errItemIdRequired' });
    else if (seen.has(item.id.trim())) {
      issues.push({ path: `items[${i}].id`, messageKey: 'dataBuilder.errItemDuplicate', params: [item.id.trim()] });
    } else seen.add(item.id.trim());
    if (blank(item.label)) issues.push({ path: `items[${i}].label`, messageKey: 'dataBuilder.errItemLabelRequired' });
  });
  return issues;
}

/** Parse JSON tab nâng cao: chỉ nhận object, lỗi trả messageKey thay vì ném. */
export function parseJsonDraft<T>(text: string): { value: T } | { error: string } {
  try {
    const parsed = JSON.parse(text) as unknown;
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      return { error: 'dataBuilder.errJsonNotObject' };
    }
    return { value: parsed as T };
  } catch (e) {
    return { error: e instanceof Error ? e.message : String(e) };
  }
}

export const toJsonText = (value: unknown) => JSON.stringify(value, null, 2);

/** So sánh draft với baseline để tính dirty (không phụ thuộc thứ tự key JSON). */
export function sameDraft(a: unknown, b: unknown): boolean {
  return stable(a) === stable(b);
}
function stable(v: unknown): string {
  if (Array.isArray(v)) return `[${v.map(stable).join(',')}]`;
  if (v && typeof v === 'object') {
    return `{${Object.keys(v as object).sort()
      .map((k) => `${JSON.stringify(k)}:${stable((v as Record<string, unknown>)[k])}`)
      .join(',')}}`;
  }
  return JSON.stringify(v) ?? 'null';
}

/** Giá trị mặc định dạng text -> giá trị bản ghi theo kiểu trường. */
export function coerceInstanceValue(typeRef: string, raw: string): unknown {
  const text = raw.trim();
  if (text === '') return undefined;
  if (typeRef === 'boolean') return text === 'true';
  if (['integer', 'long'].includes(typeRef)) {
    const n = Number(text);
    return Number.isFinite(n) ? Math.trunc(n) : text;
  }
  if (['double', 'decimal', 'float'].includes(typeRef)) {
    const n = Number(text.replace(',', '.'));
    return Number.isFinite(n) ? n : text;
  }
  return raw;
}

export function instanceValueToText(value: unknown): string {
  if (value == null) return '';
  if (typeof value === 'object') return JSON.stringify(value);
  return String(value);
}
