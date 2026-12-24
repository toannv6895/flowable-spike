// Query builder logic thuần (desktop): cây điều kiện AND/OR lồng nhau cho
// lọc nâng cao / saved filter. Không phụ thuộc React/antd — integrator wiring UI.
// Biến động: '@me' = người dùng hiện tại, '@myDepartment' = phòng ban của tôi.

export type FieldType = 'text' | 'number' | 'date' | 'boolean' | 'select';

export type QueryOperator =
  | 'eq'
  | 'neq'
  | 'contains'
  | 'gt'
  | 'gte'
  | 'lt'
  | 'lte'
  | 'between'
  | 'in'
  | 'isEmpty'
  | 'isNotEmpty';

export type QueryNode =
  | { kind: 'group'; op: 'and' | 'or'; children: QueryNode[] }
  | { kind: 'cond'; field: string; operator: QueryOperator; value?: unknown };

export interface QueryField {
  key: string;
  type: FieldType;
  label?: string;
}

export interface DynamicVars {
  currentUser?: string;
  myDepartment?: string;
}

/** Toán tử hợp lệ theo loại trường — nguồn sự thật cho cả UI lẫn validate. */
export const OPERATORS_BY_TYPE: Record<FieldType, QueryOperator[]> = {
  text: ['eq', 'neq', 'contains', 'in', 'isEmpty', 'isNotEmpty'],
  number: ['eq', 'neq', 'gt', 'gte', 'lt', 'lte', 'between', 'in', 'isEmpty', 'isNotEmpty'],
  date: ['eq', 'neq', 'gt', 'gte', 'lt', 'lte', 'between', 'isEmpty', 'isNotEmpty'],
  boolean: ['eq', 'neq', 'isEmpty', 'isNotEmpty'],
  select: ['eq', 'neq', 'in', 'isEmpty', 'isNotEmpty'],
};

export const OPERATOR_LABELS: Record<QueryOperator, string> = {
  eq: 'bằng',
  neq: 'khác',
  contains: 'chứa',
  gt: 'lớn hơn',
  gte: 'lớn hơn hoặc bằng',
  lt: 'nhỏ hơn',
  lte: 'nhỏ hơn hoặc bằng',
  between: 'trong khoảng',
  in: 'thuộc',
  isEmpty: 'trống',
  isNotEmpty: 'có giá trị',
};

const VALUELESS: QueryOperator[] = ['isEmpty', 'isNotEmpty'];

/* ------------------------------------------------------------- Validate */

/** Kiểm tra cây điều kiện theo danh sách trường; lỗi tiếng Việt, rỗng = hợp lệ. */
export function validateQuery(node: QueryNode, fields: QueryField[]): string[] {
  const errors: string[] = [];
  const byKey = new Map(fields.map((f) => [f.key, f]));
  const walk = (n: QueryNode): void => {
    if (!n || typeof n !== 'object') {
      errors.push('Điều kiện không hợp lệ');
      return;
    }
    if (n.kind === 'group') {
      if (!Array.isArray(n.children) || n.children.length === 0) {
        errors.push('Nhóm điều kiện chưa có điều kiện nào');
        return;
      }
      n.children.forEach(walk);
      return;
    }
    const field = byKey.get(n.field);
    const label = field?.label ?? n.field;
    if (!field) {
      errors.push(`Trường "${n.field}" không tồn tại`);
      return;
    }
    if (!OPERATORS_BY_TYPE[field.type].includes(n.operator)) {
      errors.push(
        `Toán tử "${OPERATOR_LABELS[n.operator] ?? n.operator}" không dùng được cho trường "${label}"`,
      );
      return;
    }
    if (VALUELESS.includes(n.operator)) return;
    if (n.operator === 'between') {
      const v = n.value;
      if (!Array.isArray(v) || v.length !== 2 || v[0] == null || v[1] == null || v[0] === '' || v[1] === '') {
        errors.push(`Điều kiện "${label}" cần đủ giá trị từ–đến`);
      }
      return;
    }
    if (n.operator === 'in') {
      if (!Array.isArray(n.value) || n.value.length === 0) {
        errors.push(`Điều kiện "${label}" cần chọn ít nhất một giá trị`);
      }
      return;
    }
    if (n.value === undefined || n.value === null || n.value === '') {
      errors.push(`Điều kiện "${label}" chưa có giá trị so sánh`);
    }
  };
  walk(node);
  return errors;
}

/* ------------------------------------------------------------- Evaluate */

function resolveDynamic(value: unknown, vars: DynamicVars): unknown {
  if (value === '@me') return vars.currentUser;
  if (value === '@myDepartment') return vars.myDepartment;
  if (Array.isArray(value)) return value.map((v) => resolveDynamic(v, vars));
  return value;
}

function isEmptyValue(v: unknown): boolean {
  return v === undefined || v === null || v === '' || (Array.isArray(v) && v.length === 0);
}

/** Bỏ dấu tiếng Việt + thường hoá để so khớp contains/eq không phân biệt dấu. */
function foldText(s: string): string {
  return s
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd')
    .replace(/Đ/g, 'D')
    .toLowerCase()
    .trim();
}

function toComparable(v: unknown): number | string | boolean | null {
  if (typeof v === 'number' || typeof v === 'boolean') return v;
  if (typeof v === 'string') {
    // Ngày ISO so sánh theo chuỗi là đúng thứ tự; số dạng chuỗi ép về số.
    if (/^-?\d+(\.\d+)?$/.test(v.trim())) return Number(v);
    return v;
  }
  return null;
}

function valuesEqual(a: unknown, b: unknown): boolean {
  if (typeof a === 'string' && typeof b === 'string') {
    return foldText(a) === foldText(b);
  }
  const ca = toComparable(a);
  const cb = toComparable(b);
  if (ca === null || cb === null) return a === b;
  return ca === cb;
}

function compare(a: unknown, b: unknown): number | null {
  const ca = toComparable(a);
  const cb = toComparable(b);
  if (ca === null || cb === null || typeof ca === 'boolean' || typeof cb === 'boolean') {
    return null;
  }
  if (typeof ca === 'number' && typeof cb === 'number') return ca - cb;
  return String(ca) < String(cb) ? -1 : String(ca) > String(cb) ? 1 : 0;
}

function evaluateCond(
  node: Extract<QueryNode, { kind: 'cond' }>,
  row: Record<string, unknown>,
  vars: DynamicVars,
): boolean {
  const actual = row[node.field];
  const expected = resolveDynamic(node.value, vars);
  switch (node.operator) {
    case 'isEmpty':
      return isEmptyValue(actual);
    case 'isNotEmpty':
      return !isEmptyValue(actual);
    case 'eq':
      return !isEmptyValue(actual) && valuesEqual(actual, expected);
    case 'neq':
      return isEmptyValue(actual) || !valuesEqual(actual, expected);
    case 'contains':
      if (Array.isArray(actual)) return actual.some((v) => valuesEqual(v, expected));
      return foldText(String(actual ?? '')).includes(foldText(String(expected ?? '')));
    case 'in':
      return Array.isArray(expected) && expected.some((v) => valuesEqual(actual, v));
    case 'between': {
      if (!Array.isArray(expected) || expected.length !== 2) return false;
      const lo = compare(actual, expected[0]);
      const hi = compare(actual, expected[1]);
      return lo !== null && hi !== null && lo >= 0 && hi <= 0;
    }
    case 'gt': {
      const c = compare(actual, expected);
      return c !== null && c > 0;
    }
    case 'gte': {
      const c = compare(actual, expected);
      return c !== null && c >= 0;
    }
    case 'lt': {
      const c = compare(actual, expected);
      return c !== null && c < 0;
    }
    case 'lte': {
      const c = compare(actual, expected);
      return c !== null && c <= 0;
    }
    default:
      return false;
  }
}

/**
 * Đánh giá cây điều kiện trên một bản ghi.
 * eq/contains với chuỗi: không phân biệt hoa thường và dấu tiếng Việt.
 * Nhóm rỗng coi như đúng (không lọc).
 */
export function evaluateQuery(
  node: QueryNode,
  row: Record<string, unknown>,
  dynamicVars: DynamicVars = {},
): boolean {
  if (node.kind === 'cond') return evaluateCond(node, row, dynamicVars);
  if (!node.children || node.children.length === 0) return true;
  return node.op === 'and'
    ? node.children.every((c) => evaluateQuery(c, row, dynamicVars))
    : node.children.some((c) => evaluateQuery(c, row, dynamicVars));
}

/* -------------------------------------------------------------- Summary */

function formatValue(v: unknown): string {
  if (v === '@me') return 'tôi';
  if (v === '@myDepartment') return 'phòng ban của tôi';
  if (typeof v === 'boolean') return v ? 'có' : 'không';
  return String(v ?? '');
}

/** Chuỗi tóm tắt tiếng Việt đọc được, vd: '(Trạng thái bằng Duyệt và Số tiền lớn hơn 1000) hoặc Người tạo bằng tôi'. */
export function queryToSummary(node: QueryNode, labels: Record<string, string> = {}): string {
  if (node.kind === 'cond') {
    const label = labels[node.field] ?? node.field;
    const op = OPERATOR_LABELS[node.operator] ?? node.operator;
    if (VALUELESS.includes(node.operator)) return `${label} ${op}`;
    if (node.operator === 'between' && Array.isArray(node.value)) {
      return `${label} từ ${formatValue(node.value[0])} đến ${formatValue(node.value[1])}`;
    }
    if (node.operator === 'in' && Array.isArray(node.value)) {
      return `${label} ${op} [${node.value.map(formatValue).join(', ')}]`;
    }
    return `${label} ${op} ${formatValue(node.value)}`;
  }
  if (!node.children || node.children.length === 0) return '';
  const joiner = node.op === 'and' ? ' và ' : ' hoặc ';
  const parts = node.children.map((c) => {
    const s = queryToSummary(c, labels);
    // Nhóm con khác toán tử với nhóm cha thì bọc ngoặc cho rõ nghĩa.
    return c.kind === 'group' && c.op !== node.op ? `(${s})` : s;
  });
  return parts.join(joiner);
}

/* ---------------------------------------------------------- Saved filter */

export const SAVED_FILTER_VERSION = 1;

export interface SavedFilter {
  version: number;
  name?: string;
  node: QueryNode;
}

/** Tuần tự hoá bộ lọc đã lưu thành JSON có version. */
export function serializeQuery(node: QueryNode, name?: string): string {
  const payload: SavedFilter = { version: SAVED_FILTER_VERSION, node };
  if (name) payload.name = name;
  return JSON.stringify(payload);
}

function isValidNode(n: unknown): n is QueryNode {
  if (!n || typeof n !== 'object') return false;
  const obj = n as Record<string, unknown>;
  if (obj.kind === 'group') {
    return (
      (obj.op === 'and' || obj.op === 'or') &&
      Array.isArray(obj.children) &&
      obj.children.every(isValidNode)
    );
  }
  if (obj.kind === 'cond') {
    return (
      typeof obj.field === 'string' &&
      obj.field.length > 0 &&
      typeof obj.operator === 'string' &&
      obj.operator in OPERATOR_LABELS
    );
  }
  return false;
}

/** Đọc bộ lọc đã lưu; JSON hỏng/sai version/sai cấu trúc -> null (không ném lỗi). */
export function deserializeQuery(json: string): SavedFilter | null {
  try {
    const parsed = JSON.parse(json) as unknown;
    if (!parsed || typeof parsed !== 'object') return null;
    const obj = parsed as Record<string, unknown>;
    if (obj.version !== SAVED_FILTER_VERSION) return null;
    if (!isValidNode(obj.node)) return null;
    const result: SavedFilter = { version: SAVED_FILTER_VERSION, node: obj.node };
    if (typeof obj.name === 'string') result.name = obj.name;
    return result;
  } catch {
    return null;
  }
}
