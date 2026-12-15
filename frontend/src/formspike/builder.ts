import {
  ComponentType,
  Condition,
  ConditionNode,
  FormComponent,
  FormOutcome,
  isDisplayComponent,
  Locale,
  LocalizedText,
} from './schema';

// Logic cây component thuần cho builder kéo-thả: không React, không fetch,
// mọi thao tác trả mảng/object mới (không mutate input) để unit test được
// và preview amis cập nhật theo state. Builder chỉ sửa schema của mình;
// amis-editor không dùng vì nó sửa amis schema (nguồn sự thật là schema này).

export interface PaletteItem {
  type: ComponentType;
  label: { vi: string; en: string };
  /** Tiền tố variable mặc định khi tạo mới (display component không có). */
  variableBase?: string;
}

export const PALETTE: PaletteItem[] = [
  { type: 'text', label: { vi: 'Văn bản', en: 'Text' }, variableBase: 'text' },
  { type: 'textarea', label: { vi: 'Văn bản dài', en: 'Textarea' }, variableBase: 'textarea' },
  { type: 'number', label: { vi: 'Số', en: 'Number' }, variableBase: 'number' },
  { type: 'date', label: { vi: 'Ngày', en: 'Date' }, variableBase: 'date' },
  { type: 'select', label: { vi: 'Chọn một (select)', en: 'Select' }, variableBase: 'select' },
  { type: 'radio', label: { vi: 'Radio', en: 'Radio' }, variableBase: 'radio' },
  { type: 'checkbox', label: { vi: 'Checkbox', en: 'Checkbox' }, variableBase: 'checkbox' },
  { type: 'switch', label: { vi: 'Công tắc', en: 'Switch' }, variableBase: 'switch' },
  { type: 'file', label: { vi: 'Tệp đính kèm', en: 'File' }, variableBase: 'file' },
  { type: 'userPicker', label: { vi: 'Chọn người/nhóm', en: 'User picker' }, variableBase: 'user' },
  { type: 'subform', label: { vi: 'Subform / lặp', en: 'Subform / repeat' }, variableBase: 'items' },
  { type: 'heading', label: { vi: 'Tiêu đề', en: 'Heading' } },
  { type: 'label', label: { vi: 'Nhãn / đoạn text', en: 'Label' } },
  { type: 'divider', label: { vi: 'Đường kẻ', en: 'Divider' } },
];

function collectIds(components: FormComponent[], into = new Set<string>()): Set<string> {
  for (const component of components) {
    into.add(component.id);
    if (component.components) {
      collectIds(component.components, into);
    }
  }
  return into;
}

export function uniqueId(components: FormComponent[], base = 'c'): string {
  const ids = collectIds(components);
  let n = components.length + 1;
  while (ids.has(`${base}${n}`)) {
    n += 1;
  }
  return `${base}${n}`;
}

/** Variable của các component cấp trên (display/hidden vẫn tính để tránh trùng). */
export function collectVariables(components: FormComponent[]): string[] {
  return components
    .map((c) => c.variable)
    .filter((variable): variable is string => Boolean(variable));
}

export function uniqueVariable(components: FormComponent[], base: string): string {
  const taken = new Set(collectVariables(components));
  if (!taken.has(base)) {
    return base;
  }
  let n = 2;
  while (taken.has(`${base}${n}`)) {
    n += 1;
  }
  return `${base}${n}`;
}

/** Tạo component mặc định từ palette, id/variable không trùng với cây hiện có. */
export function createComponent(
  type: ComponentType,
  existing: FormComponent[] = [],
): FormComponent {
  const palette = PALETTE.find((item) => item.type === type);
  const label = palette
    ? { vi: palette.label.vi, en: palette.label.en }
    : { vi: type, en: type };
  const component: FormComponent = { id: uniqueId(existing), type, label };
  if (isDisplayComponent(type)) {
    return component;
  }
  component.variable = uniqueVariable(existing, palette?.variableBase ?? type);
  switch (type) {
    case 'select':
    case 'radio':
      component.datasource = {
        type: 'static',
        options: [
          { label: { vi: 'Lựa chọn 1', en: 'Option 1' }, value: 'option1' },
          { label: { vi: 'Lựa chọn 2', en: 'Option 2' }, value: 'option2' },
        ],
      };
      break;
    case 'userPicker':
      component.pickerKind = 'userGroup';
      break;
    case 'file':
      component.maxSize = 5_000_000;
      break;
    case 'subform':
      component.repeat = true;
      component.components = [{
        id: uniqueId([...existing, component], 'c'),
        type: 'text',
        label: { vi: 'Tên', en: 'Name' },
        variable: 'name',
        required: true,
      }];
      break;
    default:
      break;
  }
  return component;
}

function clampIndex(index: number, length: number): number {
  return Math.max(0, Math.min(index, length));
}

/** Chèn component tại vị trí index (0..length), ngoài khoảng thì kẹp lại. */
export function insertComponent(
  components: FormComponent[],
  component: FormComponent,
  index: number,
): FormComponent[] {
  const at = clampIndex(index, components.length);
  return [...components.slice(0, at), component, ...components.slice(at)];
}

/**
 * Di chuyển component từ vị trí from tới vị trí đích to (vị trí cuối cùng
 * trong mảng kết quả). UI kéo-thả tính to từ điểm thả (trước/sau item).
 */
export function moveComponent(
  components: FormComponent[],
  from: number,
  to: number,
): FormComponent[] {
  if (from < 0 || from >= components.length) {
    return components;
  }
  const target = clampIndex(to, components.length - 1);
  if (target === from) {
    return components;
  }
  const next = [...components];
  const [moved] = next.splice(from, 1);
  next.splice(target, 0, moved);
  return next;
}

export function removeComponent(
  components: FormComponent[],
  id: string,
): FormComponent[] {
  return components.filter((c) => c.id !== id);
}

function cloneWithNewIds(
  component: FormComponent,
  existing: FormComponent[],
): FormComponent {
  const clone: FormComponent = JSON.parse(JSON.stringify(component)) as FormComponent;
  const taken = collectIds(existing);
  const reassign = (node: FormComponent): void => {
    let n = 1;
    while (taken.has(`c${n}`)) {
      n += 1;
    }
    node.id = `c${n}`;
    taken.add(node.id);
    node.components?.forEach(reassign);
  };
  reassign(clone);
  return clone;
}

/**
 * Nhân bản component ngay sau bản gốc: id mới (kể cả component con của
 * subform), variable mới không trùng (variable con giữ nguyên vì thuộc
 * scope của subform), label giữ nguyên.
 */
export function duplicateComponent(
  components: FormComponent[],
  id: string,
): { components: FormComponent[]; duplicateId: string | null } {
  const index = components.findIndex((c) => c.id === id);
  if (index < 0) {
    return { components, duplicateId: null };
  }
  const original = components[index];
  const clone = cloneWithNewIds(original, components);
  if (clone.variable) {
    clone.variable = uniqueVariable(components, `${clone.variable}Copy`);
  }
  return {
    components: insertComponent(components, clone, index + 1),
    duplicateId: clone.id,
  };
}

/** Cập nhật thuộc tính một component theo id; patch undefined = xóa field. */
export function updateComponent(
  components: FormComponent[],
  id: string,
  patch: Partial<FormComponent>,
): FormComponent[] {
  return components.map((component) => {
    if (component.id !== id) {
      return component;
    }
    const next: Record<string, unknown> = { ...component };
    for (const [field, value] of Object.entries(patch)) {
      if (value === undefined) {
        delete next[field];
      } else {
        next[field] = value;
      }
    }
    return next as unknown as FormComponent;
  });
}

export function findComponent(
  components: FormComponent[],
  id: string | null,
): FormComponent | null {
  if (!id) {
    return null;
  }
  return components.find((c) => c.id === id) ?? null;
}

/** Đọc một locale của LocalizedText (chuỗi trần coi như cả hai locale). */
export function localizedValue(
  text: LocalizedText | undefined,
  locale: Locale,
): string {
  if (text === undefined || text === null) {
    return '';
  }
  return typeof text === 'string' ? text : (text[locale] ?? '');
}

/** Ghi một locale, giữ nguyên locale còn lại; chuỗi trần được nâng thành {vi,en}. */
export function withLocalizedValue(
  text: LocalizedText | undefined,
  locale: Locale,
  value: string,
): LocalizedText {
  if (typeof text === 'string') {
    return { vi: text, en: text, [locale]: value };
  }
  return { ...(text ?? {}), [locale]: value };
}

// --- Điều kiện đơn giản cho panel thuộc tính -------------------------------
// Chỉ một phép so sánh: variable + toán tử + giá trị. Điều kiện phức tạp
// (and/or/not/in/gte/lte/chuỗi trần) không parse được thành dạng đơn giản
// thì panel hiển thị nguyên trạng và giữ nguyên nếu người dùng không sửa.

export type SimpleConditionOp = 'eq' | 'ne' | 'gt' | 'lt' | 'empty' | 'notEmpty';

export const SIMPLE_CONDITION_OPS: { op: SimpleConditionOp; label: string }[] = [
  { op: 'eq', label: '= (eq)' },
  { op: 'ne', label: '≠ (ne)' },
  { op: 'gt', label: '> (gt)' },
  { op: 'lt', label: '< (lt)' },
  { op: 'empty', label: 'rỗng (empty)' },
  { op: 'notEmpty', label: 'không rỗng (notEmpty)' },
];

export interface SimpleCondition {
  variable: string;
  op: SimpleConditionOp;
  /** Giá trị dạng text trong UI; buildSimpleCondition tự suy boolean/number. */
  value: string;
}

export function parseSimpleCondition(
  condition: Condition | undefined,
): SimpleCondition | null {
  if (!condition || typeof condition === 'string') {
    return null;
  }
  const node = condition as ConditionNode;
  if (node.op === 'empty' || node.op === 'notEmpty') {
    return { variable: node.variable, op: node.op, value: '' };
  }
  if (node.op === 'eq' || node.op === 'ne' || node.op === 'gt' || node.op === 'lt') {
    return { variable: node.variable, op: node.op, value: String(node.value) };
  }
  return null;
}

export function isComplexCondition(condition: Condition | undefined): boolean {
  return condition !== undefined && condition !== ''
    && parseSimpleCondition(condition) === null;
}

function coerceConditionValue(value: string): string | number | boolean {
  const trimmed = value.trim();
  if (trimmed === 'true') return true;
  if (trimmed === 'false') return false;
  if (trimmed !== '' && !Number.isNaN(Number(trimmed))) return Number(trimmed);
  return value;
}

export function buildSimpleCondition(simple: SimpleCondition): ConditionNode {
  if (simple.op === 'empty' || simple.op === 'notEmpty') {
    return { op: simple.op, variable: simple.variable };
  }
  return {
    op: simple.op,
    variable: simple.variable,
    value: coerceConditionValue(simple.value),
  };
}

// --- Outcome ----------------------------------------------------------------

export function createOutcome(existing: FormOutcome[]): FormOutcome {
  const taken = new Set(existing.map((o) => o.value));
  let n = existing.length + 1;
  while (taken.has(`outcome${n}`)) {
    n += 1;
  }
  return {
    value: `outcome${n}`,
    label: { vi: `Kết quả ${n}`, en: `Outcome ${n}` },
  };
}

export function updateOutcome(
  outcomes: FormOutcome[],
  index: number,
  patch: Partial<FormOutcome>,
): FormOutcome[] {
  return outcomes.map((outcome, i) => {
    if (i !== index) {
      // Chỉ một outcome primary: chọn primary mới thì bỏ primary cũ.
      return patch.primary ? { ...outcome, primary: undefined } : outcome;
    }
    const next: Record<string, unknown> = { ...outcome };
    for (const [field, value] of Object.entries(patch)) {
      if (value === undefined) {
        delete next[field];
      } else {
        next[field] = value;
      }
    }
    return next as unknown as FormOutcome;
  });
}

export function removeOutcome(outcomes: FormOutcome[], index: number): FormOutcome[] {
  return outcomes.filter((_, i) => i !== index);
}
