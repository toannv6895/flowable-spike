import type {
  AccessCmp, AccessCmpOp, AccessGroup, AccessNode, AccessPolicy,
  AccessRowRule, AccessScope, AccessSubject,
} from './api';

// Logic thuần cho editor Quyền truy cập (app + page/menu):
// normalize dữ liệu server/cũ -> AccessPolicy, serialize về đúng
// hợp đồng JSON, validate inline (field/value rỗng, regex sai).
// Không suy quyền ở client: server là nơi enforce + đồng bộ Permissions.

export const SUBJECT_TYPES = ['user', 'group', 'role'] as const;
export const SCOPE_TYPES = ['tenant', 'app', 'menu', 'page', 'org'] as const;
export const ROW_OPERATIONS = ['read', 'search', 'export'] as const;
export const CMP_OPS = [
  'eq', 'ne', 'in', 'startsWith', 'contains', 'endsWith',
  'like', 'matches', 'isNull', 'isNotNull',
] as const;

export const EMPTY_ACCESS: AccessPolicy = {
  mode: 'inherit', subjects: [], scopes: [], rowAccess: [],
};

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function text(value: unknown): string {
  return typeof value === 'string' ? value.trim() : '';
}

function dedupe<T>(items: T[], key: (item: T) => string): T[] {
  const seen = new Set<string>();
  return items.filter((item) => {
    const k = key(item);
    if (seen.has(k)) return false;
    seen.add(k);
    return true;
  });
}

export function normalizeCmp(raw: unknown): AccessCmp {
  const record = isRecord(raw) ? raw : {};
  const cmp = (CMP_OPS as readonly string[]).includes(String(record.cmp))
    ? record.cmp as AccessCmpOp : 'eq';
  let value: AccessCmp['value'];
  if (cmp === 'isNull' || cmp === 'isNotNull') {
    value = null;
  } else if (cmp === 'in') {
    value = Array.isArray(record.value)
      ? record.value.map((v) => String(v).trim()).filter(Boolean)
      : text(record.value).split(',').map((v) => v.trim()).filter(Boolean);
  } else if (Array.isArray(record.value)) {
    value = record.value.map((v) => String(v)).join(', ');
  } else if (record.value === null || record.value === undefined) {
    value = '';
  } else {
    value = String(record.value);
  }
  return { op: 'cmp', field: text(record.field), cmp, value };
}

export function normalizeNode(raw: unknown): AccessNode {
  if (isRecord(raw) && (raw.op === 'and' || raw.op === 'or')) {
    const args = Array.isArray(raw.args) ? raw.args.map(normalizeNode) : [];
    return { op: raw.op, args };
  }
  return normalizeCmp(raw);
}

export function normalizeRowRule(raw: unknown): AccessRowRule {
  const record = isRecord(raw) ? raw : {};
  const rawOps: unknown[] = Array.isArray(record.operations)
    ? record.operations : [];
  const operations = ROW_OPERATIONS.filter((op) => rawOps.includes(op));
  const predicate = isRecord(record.predicate)
    && (record.predicate.op === 'and' || record.predicate.op === 'or')
    ? normalizeNode(record.predicate) as AccessGroup
    : { op: 'and' as const, args: [] };
  return { typeKey: text(record.typeKey), operations, predicate };
}

/** Dữ liệu server bất kỳ -> AccessPolicy an toàn cho editor. */
export function normalizeAccess(raw: unknown): AccessPolicy {
  if (!isRecord(raw)) return { ...EMPTY_ACCESS };
  const subjects: AccessSubject[] = Array.isArray(raw.subjects)
    ? raw.subjects.flatMap((item) => {
      if (!isRecord(item)) return [];
      const type = (SUBJECT_TYPES as readonly string[])
        .includes(String(item.type))
        ? item.type as AccessSubject['type'] : null;
      const id = text(item.id);
      return type && id ? [{ type, id }] : [];
    }) : [];
  const scopes: AccessScope[] = Array.isArray(raw.scopes)
    ? raw.scopes.flatMap((item) => {
      if (!isRecord(item)) return [];
      const type = (SCOPE_TYPES as readonly string[])
        .includes(String(item.type))
        ? item.type as AccessScope['type'] : null;
      const key = text(item.key);
      return type && key ? [{ type, key }] : [];
    }) : [];
  return {
    mode: raw.mode === 'restricted' ? 'restricted' : 'inherit',
    subjects: dedupe(subjects, (s) => `${s.type}:${s.id}`),
    scopes: dedupe(scopes, (s) => `${s.type}:${s.key}`),
    rowAccess: Array.isArray(raw.rowAccess)
      ? raw.rowAccess.map(normalizeRowRule) : [],
  };
}

/**
 * Dữ liệu cũ (usersAccess/groupsAccess của app, accessPermissions
 * của page) -> AccessPolicy khi server chưa trả appAccess/access.
 * Có danh sách cũ = Giới hạn; rỗng = Kế thừa.
 */
export function accessFromLegacy(
  users: string[], groups: string[],
): AccessPolicy {
  const subjects: AccessSubject[] = [
    ...users.map((id) => ({ type: 'user' as const, id: id.trim() })),
    ...groups.map((id) => ({ type: 'group' as const, id: id.trim() })),
  ].filter((s) => s.id);
  return {
    mode: subjects.length ? 'restricted' : 'inherit',
    subjects: dedupe(subjects, (s) => `${s.type}:${s.id}`),
    scopes: [],
    rowAccess: [],
  };
}

/** Subject user/group -> trường cũ để backend cũ vẫn enforce được. */
export function legacyFromAccess(policy: AccessPolicy): {
  users: string[]; groups: string[];
} {
  if (policy.mode !== 'restricted') return { users: [], groups: [] };
  return {
    users: policy.subjects.filter((s) => s.type === 'user').map((s) => s.id),
    groups: policy.subjects
      .filter((s) => s.type === 'group' || s.type === 'role')
      .map((s) => s.id),
  };
}

function serializeNode(node: AccessNode): AccessNode {
  if (node.op === 'cmp') return normalizeCmp(node);
  return { op: node.op, args: node.args.map(serializeNode) };
}

/** AccessPolicy -> JSON đúng hợp đồng (trim, dedupe, value chuẩn hoá). */
export function serializeAccess(policy: AccessPolicy): AccessPolicy {
  const normalized = normalizeAccess(policy);
  return {
    ...normalized,
    rowAccess: normalized.rowAccess.map((rule) => ({
      typeKey: rule.typeKey,
      operations: [...rule.operations],
      predicate: serializeNode(rule.predicate) as AccessGroup,
    })),
  };
}

export type AccessErrorCode =
  | 'emptyTypeKey' | 'noOperations' | 'emptyField' | 'emptyValue'
  | 'invalidRegex' | 'emptyPredicate';

/** path dạng "rowAccess[0].predicate.args[1]" để UI gắn lỗi inline. */
export interface AccessError { path: string; code: AccessErrorCode }

function validateNode(
  node: AccessNode, path: string, errors: AccessError[],
): void {
  if (node.op !== 'cmp') {
    if (!node.args.length) {
      errors.push({ path, code: 'emptyPredicate' });
      return;
    }
    node.args.forEach((arg, i) => validateNode(arg, `${path}.args[${i}]`, errors));
    return;
  }
  if (!node.field.trim()) errors.push({ path, code: 'emptyField' });
  if (node.cmp === 'isNull' || node.cmp === 'isNotNull') return;
  const values = Array.isArray(node.value) ? node.value : [node.value ?? ''];
  if (!values.some((v) => String(v).trim())) {
    errors.push({ path, code: 'emptyValue' });
    return;
  }
  if (node.cmp === 'matches') {
    try {
      // Chỉ kiểm tra cú pháp; server mới là nơi chạy predicate.
      new RegExp(String(node.value));
    } catch {
      errors.push({ path, code: 'invalidRegex' });
    }
  }
}

/**
 * Lỗi chặn lưu. Kế thừa thì không xét nội dung bên trong (giữ lại
 * để bật Giới hạn không mất cấu hình; server bỏ qua khi inherit).
 */
export function validateAccess(policy: AccessPolicy): AccessError[] {
  if (policy.mode !== 'restricted') return [];
  const errors: AccessError[] = [];
  policy.rowAccess.forEach((rule, i) => {
    const path = `rowAccess[${i}]`;
    if (!rule.typeKey.trim()) {
      errors.push({ path, code: 'emptyTypeKey' });
    }
    if (!rule.operations.length) {
      errors.push({ path, code: 'noOperations' });
    }
    validateNode(rule.predicate, `${path}.predicate`, errors);
  });
  return errors;
}

export function errorAt(
  errors: AccessError[], path: string,
): AccessErrorCode | undefined {
  return errors.find((error) => error.path === path)?.code;
}

/** Giá trị hiển thị trong ô nhập: `in` nối bằng dấu phẩy. */
export function formatCmpValue(cmp: AccessCmp): string {
  if (Array.isArray(cmp.value)) return cmp.value.join(', ');
  return cmp.value === null || cmp.value === undefined
    ? '' : String(cmp.value);
}

/** Đổi operator giữ giá trị khi hợp lệ, `in` tách danh sách. */
export function withCmpOp(cmp: AccessCmp, op: AccessCmpOp): AccessCmp {
  const raw = formatCmpValue(cmp);
  if (op === 'isNull' || op === 'isNotNull') {
    return { ...cmp, cmp: op, value: null };
  }
  // `in` giữ nguyên chuỗi đang gõ (kể cả dấu phẩy cuối);
  // serializeAccess mới tách thành mảng.
  return { ...cmp, cmp: op, value: raw };
}

export function withCmpValue(cmp: AccessCmp, raw: string): AccessCmp {
  return { ...cmp, value: raw };
}

export function newCondition(): AccessCmp {
  return { op: 'cmp', field: '', cmp: 'eq', value: '' };
}

export function newGroup(): AccessGroup {
  return { op: 'and', args: [newCondition()] };
}

export function newRowRule(): AccessRowRule {
  return {
    typeKey: '',
    operations: ['read'],
    predicate: { op: 'and', args: [newCondition()] },
  };
}

/** Bỏ dấu + thường hoá để tìm kiếm danh bạ không dấu. */
export function foldSearchText(value: string): string {
  return value.normalize('NFD').replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd').replace(/Đ/g, 'D').toLowerCase().trim();
}

export function matchesSearch(query: string, ...parts: string[]): boolean {
  const folded = foldSearchText(query);
  if (!folded) return true;
  return folded.split(/\s+/).every((word) =>
    parts.some((part) => foldSearchText(part).includes(word)));
}

/**
 * Nhãn đọc được từ khoá kỹ thuật khi chưa có metadata nghiệp vụ:
 * donHang -> "Don Hang", don_hang -> "Don Hang". Chỉ là fallback,
 * nhãn thật từ danh bạ/định nghĩa bản ghi luôn thắng.
 */
export function humanizeKey(key: string): string {
  const words = key.trim()
    .replace(/([a-z0-9])([A-Z])/g, '$1 $2')
    .replace(/[_-]+/g, ' ')
    .split(/\s+/).filter(Boolean);
  if (!words.length) return key;
  return words.map((word) =>
    word.charAt(0).toUpperCase() + word.slice(1)).join(' ');
}

export type AccessWarningCode = 'noSubjects' | 'directUser' | 'exportEnabled';

/** Cảnh báo mở rộng quyền (không chặn lưu) cho cột tóm tắt hiệu lực. */
export function accessWarnings(policy: AccessPolicy): AccessWarningCode[] {
  if (policy.mode !== 'restricted') return [];
  const warnings: AccessWarningCode[] = [];
  if (!policy.subjects.length) warnings.push('noSubjects');
  if (policy.subjects.some((subject) => subject.type === 'user')) {
    warnings.push('directUser');
  }
  if (policy.rowAccess.some((rule) => rule.operations.includes('export'))) {
    warnings.push('exportEnabled');
  }
  return warnings;
}

export function countConditions(node: AccessNode): number {
  if (node.op === 'cmp') return 1;
  return node.args.reduce((sum, arg) => sum + countConditions(arg), 0);
}

/**
 * Câu điều kiện đọc được: "Mã bắt đầu bằng OUC- và (Đơn vị bằng A1
 * hoặc Đơn vị trong danh sách A2, A3)". Nhãn trường/toán tử do nơi
 * gọi cấp (metadata + i18n); logic thuần không tự suy nhãn.
 */
export function predicateText(
  node: AccessNode,
  fieldLabel: (field: string) => string,
  opLabel: (op: AccessCmpOp) => string,
  joiner: (op: 'and' | 'or') => string,
): string {
  if (node.op === 'cmp') {
    const head = `${fieldLabel(node.field)} ${opLabel(node.cmp).toLowerCase()}`;
    if (node.cmp === 'isNull' || node.cmp === 'isNotNull') return head;
    const value = formatCmpValue(node).trim();
    return value ? `${head} ${value}` : `${head} …`;
  }
  const parts = node.args.map((arg) => {
    const text = predicateText(arg, fieldLabel, opLabel, joiner);
    return arg.op !== 'cmp' && arg.op !== node.op ? `(${text})` : text;
  });
  return parts.join(` ${joiner(node.op).toLowerCase()} `);
}
