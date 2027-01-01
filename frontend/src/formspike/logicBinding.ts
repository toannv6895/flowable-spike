// R56: logic builder + binding picker + custom validator helpers.
// Thuần logic, không React: ConditionEditor/DatasourceFieldMapping/
// ValidationEditor dùng chung, unit test phủ round-trip.
import type { Condition, ConditionNode, LocalizedText } from './schema';

export type LogicOp = 'eq' | 'ne' | 'gt' | 'gte' | 'lt' | 'lte'
  | 'empty' | 'notEmpty' | 'in';

export interface LogicRow {
  variable: string;
  op: LogicOp;
  /** Text UI; 'in' nhập cách nhau dấu phẩy. */
  value: string;
}

export interface LogicGroup {
  joiner: 'and' | 'or';
  rows: LogicRow[];
}

export const LOGIC_OPS: { op: LogicOp; label: string }[] = [
  { op: 'eq', label: '= bằng' },
  { op: 'ne', label: '≠ khác' },
  { op: 'gt', label: '> lớn hơn' },
  { op: 'gte', label: '≥ lớn hơn hoặc bằng' },
  { op: 'lt', label: '< nhỏ hơn' },
  { op: 'lte', label: '≤ nhỏ hơn hoặc bằng' },
  { op: 'in', label: '∈ thuộc danh sách' },
  { op: 'empty', label: 'trống' },
  { op: 'notEmpty', label: 'có giá trị' },
];

function coerce(value: string): string | number | boolean {
  const t = value.trim();
  if (t === 'true') return true;
  if (t === 'false') return false;
  if (t !== '' && !Number.isNaN(Number(t))) return Number(t);
  return value;
}

function parseLeaf(node: ConditionNode): LogicRow | null {
  if (node.op === 'empty' || node.op === 'notEmpty') {
    return { variable: node.variable, op: node.op, value: '' };
  }
  if (node.op === 'in') {
    return { variable: node.variable, op: 'in',
      value: node.values.join(', ') };
  }
  if (['eq', 'ne', 'gt', 'gte', 'lt', 'lte'].includes(node.op)) {
    const leaf = node as Extract<ConditionNode, { value: unknown }>;
    return { variable: leaf.variable, op: node.op as LogicOp,
      value: String(leaf.value) };
  }
  return null;
}

/** Điều kiện -> nhóm hàng builder; null nếu phức tạp (not/chuỗi/lồng sâu)
 *  để UI giữ nguyên dạng cũ, không phá definition. */
export function parseLogicGroup(
  condition: Condition | undefined,
): LogicGroup | null {
  if (!condition || typeof condition === 'string') return null;
  if (condition.op === 'and' || condition.op === 'or') {
    const rows: LogicRow[] = [];
    for (const child of condition.conditions) {
      const row = parseLeaf(child);
      if (!row) return null;
      rows.push(row);
    }
    return rows.length ? { joiner: condition.op, rows } : null;
  }
  const row = parseLeaf(condition);
  return row ? { joiner: 'and', rows: [row] } : null;
}

export function buildLogicGroup(group: LogicGroup): ConditionNode | undefined {
  const leaves: ConditionNode[] = group.rows
    .filter((row) => row.variable.trim())
    .map((row) => {
      if (row.op === 'empty' || row.op === 'notEmpty') {
        return { op: row.op, variable: row.variable.trim() };
      }
      if (row.op === 'in') {
        return { op: 'in', variable: row.variable.trim(),
          values: row.value.split(',').map((v) => v.trim())
            .filter(Boolean)
            .map((v) => (Number.isNaN(Number(v)) ? v : Number(v))) };
      }
      return { op: row.op, variable: row.variable.trim(),
        value: coerce(row.value) };
    });
  if (!leaves.length) return undefined;
  if (leaves.length === 1) return leaves[0];
  return { op: group.joiner, conditions: leaves };
}

export function moveLogicRow<T>(rows: T[], from: number, to: number): T[] {
  if (from === to || from < 0 || to < 0
    || from >= rows.length || to >= rows.length) return rows;
  const next = [...rows];
  const [moved] = next.splice(from, 1);
  next.splice(to, 0, moved);
  return next;
}

/** Trường nguồn thường gặp cho binding picker (Appsmith/Retool style):
 *  chọn nhanh thay gõ tay, vẫn cho nhập tự do qua datalist. */
export const BINDING_FIELDS = [
  'id', 'code', 'name', 'label', 'value', 'title', 'status',
  'branch', 'amount', 'createdAt', 'updatedAt', 'description',
] as const;

export function bindingFieldOptions(
  current: string | undefined, variables: string[] = [],
): string[] {
  const set = new Set<string>([...BINDING_FIELDS, ...variables]);
  if (current?.trim()) set.add(current.trim());
  return [...set];
}

/** Preset validator tuỳ biến: biểu thức an toàn đọc `value` + biến form,
 *  kèm message VI/EN mặc định sửa được. */
export interface ValidatorPreset {
  id: string;
  label: string;
  condition: string;
  message: LocalizedText;
}

export const VALIDATOR_PRESETS: ValidatorPreset[] = [
  { id: 'cccd', label: 'CCCD 12 số',
    condition: "len(value) == 12",
    message: { vi: 'CCCD phải gồm 12 chữ số',
      en: 'Citizen ID must be 12 digits' } },
  { id: 'phone', label: 'Số điện thoại VN',
    condition: "len(value) >= 10 && len(value) <= 11",
    message: { vi: 'Số điện thoại chưa đúng định dạng',
      en: 'Invalid phone number' } },
  { id: 'positive', label: 'Số dương',
    condition: 'value > 0',
    message: { vi: 'Giá trị phải lớn hơn 0',
      en: 'Value must be greater than 0' } },
  { id: 'notPast', label: 'Không ở quá khứ (so biến today)',
    condition: 'value >= today',
    message: { vi: 'Ngày không được ở quá khứ',
      en: 'Date must not be in the past' } },
  { id: 'matches', label: 'Khớp trường khác (confirmValue)',
    condition: 'value == confirmValue',
    message: { vi: 'Hai giá trị chưa khớp',
      en: 'Values do not match' } },
];

export function localizedMessage(
  message: LocalizedText | undefined, locale: 'vi' | 'en',
): string {
  if (!message) return '';
  if (typeof message === 'string') return locale === 'vi' ? message : '';
  return message[locale] ?? '';
}

export function withLocalizedMessage(
  message: LocalizedText | undefined,
  locale: 'vi' | 'en', value: string,
): LocalizedText | undefined {
  const base = typeof message === 'object' && message ? { ...message } : {};
  if (typeof message === 'string' && message && locale === 'en') {
    base.vi = message;
  }
  if (value) base[locale] = value;
  else delete base[locale];
  return Object.keys(base).length ? base : undefined;
}
