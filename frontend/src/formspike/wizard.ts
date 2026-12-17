import {
  Condition,
  ConditionNode,
  FormComponent,
  isDisplayComponent,
  Locale,
  resolveLabel,
} from './schema';
import { normalizeDatasource } from './antdAdapter';

// Validation thuần cho từng bước wizard (nút Next): kiểm required /
// requiredWhen / kiểu giá trị của component trong bước hiện tại theo giá
// trị form hiện tại. Không React, không antd — unit test trực tiếp.
// Semantics khớp condition.ts phía server: empty = null/''/mảng rỗng.

export interface StepValidationError {
  variable?: string;
  label: string;
  message: string;
}

export function isEmptyValue(value: unknown): boolean {
  return value === null || value === undefined || value === ''
    || (Array.isArray(value) && value.length === 0);
}

function compare(op: string, left: unknown, right: unknown): boolean {
  switch (op) {
    case 'eq': return left === right
      || (left !== null && left !== undefined && right !== null
        && right !== undefined && String(left) === String(right)
        && typeof left !== 'object' && typeof right !== 'object');
    case 'ne': return !compare('eq', left, right);
    case 'gt': return Number(left) > Number(right);
    case 'gte': return Number(left) >= Number(right);
    case 'lt': return Number(left) < Number(right);
    case 'lte': return Number(left) <= Number(right);
    default: return false;
  }
}

function lookupVariable(
  variable: string, values: Record<string, unknown>,
): unknown {
  // $temp.x trên page: values chứa $temp = state page; thiếu thì đọc phẳng.
  const parts = variable.split('.');
  let current: unknown = values;
  if (parts[0] === '$temp' && !('$temp' in values)) parts.shift();
  for (const part of parts) {
    if (current === null || typeof current !== 'object') return undefined;
    current = (current as Record<string, unknown>)[part];
  }
  return current;
}

function evaluateNode(node: ConditionNode, values: Record<string, unknown>): boolean {
  switch (node.op) {
    case 'and': return node.conditions.every((c) => evaluateNode(c, values));
    case 'or': return node.conditions.some((c) => evaluateNode(c, values));
    case 'not': return !evaluateNode(node.condition, values);
    case 'empty': return isEmptyValue(lookupVariable(node.variable, values));
    case 'notEmpty': return !isEmptyValue(lookupVariable(node.variable, values));
    case 'in': return node.values.some(
      (v) => compare('eq', lookupVariable(node.variable, values), v));
    default: return compare(node.op, lookupVariable(node.variable, values), node.value);
  }
}

/**
 * Đánh giá điều kiện theo giá trị hiện tại. Cây ConditionNode đánh giá đầy
 * đủ; chuỗi trần chỉ hỗ trợ dạng đơn giản hay gặp (flw.isEmpty(var),
 * flw.isNotEmpty(var), var === 'x' / !== / > / >= / < / <= số|chuỗi|boolean,
 * var trần = truthy). Chuỗi ngoài dạng này trả `fallback` (visibleWhen:
 * true = vẫn hiện; requiredWhen: false = không ép required) thay vì đoán.
 */
export function evaluateCondition(
  condition: Condition | undefined,
  values: Record<string, unknown>,
  fallback = true,
): boolean {
  if (condition === undefined || condition === null || condition === '') {
    return fallback;
  }
  if (typeof condition !== 'string') {
    return evaluateNode(condition, values);
  }
  let text = condition.trim();
  if (text.startsWith('${') && text.endsWith('}')) {
    text = text.slice(2, -1).trim();
  }
  const flw = /^flw\.(isEmpty|isNotEmpty)\s*\(\s*([A-Za-z_$][A-Za-z0-9_$.]*)\s*\)$/
    .exec(text);
  if (flw) {
    const empty = isEmptyValue(lookupVariable(flw[2], values));
    return flw[1] === 'isEmpty' ? empty : !empty;
  }
  const cmp = /^([A-Za-z_$][A-Za-z0-9_$.]*)\s*(===|!==|==|!=|>=|<=|>|<)\s*(.+)$/
    .exec(text);
  if (cmp) {
    const raw = cmp[3].trim();
    let right: unknown;
    if (/^'.*'$/.test(raw) || /^".*"$/.test(raw)) {
      right = raw.slice(1, -1);
    } else if (raw === 'true' || raw === 'false') {
      right = raw === 'true';
    } else if (raw === 'null') {
      right = null;
    } else if (!Number.isNaN(Number(raw))) {
      right = Number(raw);
    } else {
      return fallback;
    }
    const op = { '===': 'eq', '==': 'eq', '!==': 'ne', '!=': 'ne',
      '>': 'gt', '>=': 'gte', '<': 'lt', '<=': 'lte' }[cmp[2]] as string;
    return compare(op, lookupVariable(cmp[1], values), right);
  }
  if (/^[A-Za-z_$][A-Za-z0-9_$.]*$/.test(text)) {
    return Boolean(lookupVariable(text, values));
  }
  return fallback;
}

const MESSAGES = {
  vi: {
    required: 'Trường này là bắt buộc.',
    number: 'Phải là số hợp lệ.',
    date: 'Ngày không hợp lệ (YYYY-MM-DD).',
    option: 'Giá trị không nằm trong danh sách lựa chọn.',
    array: 'Phải là danh sách.',
    range: (min: number, max: number) => `Giá trị phải trong khoảng ${min}–${max}.`,
    row: (index: number) => `Dòng ${index + 1}: `,
  },
  en: {
    required: 'This field is required.',
    number: 'Must be a valid number.',
    date: 'Invalid date (YYYY-MM-DD).',
    option: 'Value is not one of the available options.',
    array: 'Must be a list.',
    range: (min: number, max: number) => `Value must be between ${min} and ${max}.`,
    row: (index: number) => `Row ${index + 1}: `,
  },
} as const;

function stripHtml(html: string): string {
  return html.replace(/<[^>]*>/g, '').trim();
}

/** Lỗi kiểu của một giá trị không rỗng; null nếu hợp lệ/không kiểm được. */
function typeError(
  component: FormComponent,
  value: unknown,
  locale: Locale,
): string | null {
  const msg = MESSAGES[locale];
  switch (component.type) {
    case 'number':
    case 'slider': {
      const num = typeof value === 'number' ? value : Number(value);
      if (!Number.isFinite(num) || typeof value === 'boolean') return msg.number;
      if (component.type === 'slider') {
        const min = component.min ?? 0;
        const max = component.max ?? 100;
        if (num < min || num > max) return msg.range(min, max);
      }
      return null;
    }
    case 'date': {
      if (typeof value !== 'string'
        || !/^\d{4}-\d{2}-\d{2}/.test(value)
        || Number.isNaN(Date.parse(value))) return msg.date;
      return null;
    }
    case 'select':
    case 'dataObjectSelect':
    case 'serviceModelSelect':
    case 'radio': {
      const ds = normalizeDatasource(component.datasource);
      if (ds?.type === 'static'
        && !ds.options.some((o) => String(o.value) === String(value))) {
        return msg.option;
      }
      return null;
    }
    case 'multiSelect':
    case 'checkboxGroup':
    case 'groupOfPeople': {
      if (!Array.isArray(value)) return msg.array;
      const ds = normalizeDatasource(component.datasource);
      if (ds?.type === 'static'
        && value.some((v) => !ds.options.some((o) => String(o.value) === String(v)))) {
        return msg.option;
      }
      return null;
    }
    case 'checkbox':
    case 'switch':
      return typeof value === 'boolean' ? null : msg.required;
    case 'richText':
      return typeof value === 'string' && stripHtml(value) !== ''
        ? null : msg.required;
    case 'file': {
      const ok = typeof value === 'string'
        || (typeof value === 'object' && value !== null
          && ('fileId' in value || 'id' in value || 'value' in value));
      return ok ? null : msg.required;
    }
    default:
      return null;
  }
}

function validateComponents(
  components: FormComponent[],
  values: Record<string, unknown>,
  locale: Locale,
  errors: StepValidationError[],
  prefix = '',
): void {
  for (const component of components) {
    // Ẩn theo visibleWhen hoặc disabled (enabledWhen sai) thì không
    // validate — khớp hành vi submit của antd.
    if (!evaluateCondition(component.visibleWhen, values, true)) {
      continue;
    }
    if (component.disabled
      || !evaluateCondition(component.enabledWhen, values, true)) {
      continue;
    }
    // Container phẳng: đệ quy cùng scope giá trị.
    const sections = component.type === 'tabs' ? component.tabs
      : component.type === 'wizard' ? component.steps
        : component.type === 'accordion' ? component.sections
          : undefined;
    if (sections) {
      for (const section of sections) {
        validateComponents(section.components, values, locale, errors, prefix);
      }
      continue;
    }
    if ((component.type === 'panel' || component.type === 'modal')
      && component.components) {
      validateComponents(component.components, values, locale, errors, prefix);
      continue;
    }
    if (isDisplayComponent(component.type) || !component.variable) {
      continue;
    }
    const label = prefix + (resolveLabel(component.label, locale)
      || component.variable);
    const value = values[component.variable];
    const required = Boolean(component.required)
      || evaluateCondition(component.requiredWhen, values, false);
    // Checkbox/switch bắt buộc = phải bật (true), false coi như rỗng.
    const empty = isEmptyValue(value)
      || ((component.type === 'checkbox' || component.type === 'switch')
        && value !== true)
      || (component.type === 'richText' && typeof value === 'string'
        && stripHtml(value) === '');
    if (empty) {
      if (required) {
        errors.push({
          variable: component.variable, label,
          message: MESSAGES[locale].required,
        });
      }
      continue;
    }
    if (component.type === 'subform') {
      const rows = component.repeat
        ? (Array.isArray(value) ? value : null)
        : [value];
      if (!rows || rows.some((r) => typeof r !== 'object' || r === null)) {
        errors.push({
          variable: component.variable, label,
          message: MESSAGES[locale].array,
        });
        continue;
      }
      rows.forEach((row, index) => {
        validateComponents(
          component.components ?? [],
          row as Record<string, unknown>,
          locale,
          errors,
          component.repeat ? `${label} · ${MESSAGES[locale].row(index)}` : `${label} · `,
        );
      });
      continue;
    }
    const error = typeError(component, value, locale);
    if (error) {
      errors.push({ variable: component.variable, label, message: error });
    }
  }
}

/**
 * Validate một bước wizard. Trả danh sách lỗi (rỗng = qua được Next).
 * Chỉ kiểm component của bước này; bước khác không chặn Next/Back.
 */
export function validateWizardStep(
  stepComponents: FormComponent[],
  values: Record<string, unknown>,
  locale: Locale = 'vi',
): StepValidationError[] {
  const errors: StepValidationError[] = [];
  validateComponents(stepComponents, values ?? {}, locale, errors);
  return errors;
}
