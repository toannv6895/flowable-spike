import { t as tr } from '../i18n';
import {
  FormComponent,
  isDisplayComponent,
  Locale,
  resolveLabel,
} from './schema';
import { normalizeDatasource } from './antdAdapter';
import {
  ExpressionOptions, evaluateCondition, isEmptyValue,
} from './expression';
import { validateValue } from './validation';
import { richTextTooLong, validateQuery } from './p0eElements';

export { evaluateCondition, isEmptyValue };

// Validation thuần cho từng bước wizard (nút Next): kiểm required /
// requiredWhen / kiểu giá trị của component trong bước hiện tại theo giá
// trị form hiện tại. Không React, không antd — unit test trực tiếp.
// Semantics khớp condition.ts phía server: empty = null/''/mảng rỗng.

export interface StepValidationError {
  variable?: string;
  label: string;
  message: string;
}

const MESSAGES = {
  vi: {
    required: tr('form.thisFieldIsRequired'),
    number: tr('form.mustBeAValidNumber'),
    date: tr('form.invalidDateYYYYMMDD'),
    option: tr('form.valueIsNotInTheOptionList'),
    array: tr('form.mustBeAList'),
    range: (min: number, max: number) => tr('form.valueMustBeWithin', [min, max]),
    row: (index: number) => tr('form.row', [index + 1]),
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
      if (typeof value !== 'string' || stripHtml(value) === '') {
        return msg.required;
      }
      return richTextTooLong(component, value)
        ? (locale === 'vi'
          ? tr('element.richTooLong',
            [resolveLabel(component.label, locale) || component.variable || '',
              component.richText?.maxLength ?? 0])
          : 'Text is too long.')
        : null;
    case 'queryBuilder':
      return validateQuery(component, value).length === 0
        ? null
        : (locale === 'vi'
          ? tr('element.queryInvalid',
            [resolveLabel(component.label, locale) || component.variable || ''])
          : 'Invalid condition.');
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
  options?: ExpressionOptions,
): void {
  for (const component of components) {
    if (component.ignored) continue;
    // Ẩn theo visibleWhen hoặc disabled (enabledWhen sai) thì không
    // validate — khớp hành vi submit của antd.
    if (!evaluateCondition(component.visibleWhen, values, true, options)) {
      continue;
    }
    if (component.disabled
      || !evaluateCondition(component.enabledWhen, values, true, options)) {
      continue;
    }
    // Container phẳng: đệ quy cùng scope giá trị.
    const sections = component.type === 'tabs' ? component.tabs
      : component.type === 'wizard' ? component.steps
        : component.type === 'accordion' ? component.sections
          : undefined;
    if (sections) {
      for (const section of sections) {
        if (!evaluateCondition(section.visibleWhen, values, true, options)) continue;
        if (section.disabled
          || !evaluateCondition(section.enabledWhen, values, true, options)) continue;
        validateComponents(section.components, values, locale, errors, prefix, options);
      }
      continue;
    }
    if ((component.type === 'panel' || component.type === 'modal'
        || component.type === 'sidePanel')
      && component.components) {
      validateComponents(component.components, values, locale, errors, prefix, options);
      continue;
    }
    if (isDisplayComponent(component.type) || !component.variable) {
      continue;
    }
    const label = prefix + (resolveLabel(component.label, locale)
      || component.variable);
    const value = values[component.variable];
    const required = Boolean(component.required)
      || evaluateCondition(component.requiredWhen, values, false, options);
    // Checkbox/switch bắt buộc = phải bật (true), false coi như rỗng.
    const empty = isEmptyValue(value)
      || ((component.type === 'checkbox' || component.type === 'switch')
        && value !== true)
      || (component.type === 'richText' && typeof value === 'string'
        && stripHtml(value) === '')
      || (component.type === 'queryBuilder'
        && validateQuery(component, value).includes('empty'));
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
          { ...values, ...(row as Record<string, unknown>) },
          locale,
          errors,
          component.repeat ? `${label} · ${MESSAGES[locale].row(index)}` : `${label} · `,
          options,
        );
      });
      continue;
    }
    const error = typeError(component, value, locale);
    if (error) {
      errors.push({ variable: component.variable, label, message: error });
    }
    // Rule cấu hình (pattern/min/max/độ dài/email/url/custom); required
    // đã xử lý ở trên nên skipRequired.
    for (const message of validateValue(component, value, values, locale,
      { skipRequired: true, label, expressionOptions: options })) {
      errors.push({ variable: component.variable, label, message });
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
  options?: ExpressionOptions,
): StepValidationError[] {
  const errors: StepValidationError[] = [];
  validateComponents(stepComponents, values ?? {}, locale, errors, '', options);
  return errors;
}
