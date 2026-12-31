import { t as tr } from '../i18n';
import {
  ComponentValidation, FormComponent, isDisplayComponent, Locale,
  resolveLabel,
} from './schema';
import {
  ExpressionOptions, conditionVariables, evaluateCondition,
  evaluateExpression, expressionVariables, isEmptyValue,
} from './expression';
import { validateAttachmentValue } from './attachment';
import {
  isMaskComplete, maskedDisplayValue, normalizeTags,
  validateCurrencyValue, validateDateRangeValue,
} from './p0Elements';
import { hasElementPermission, validatePropertyGrid } from './p0Grid';
import {
  isP1WorkflowEmpty, P1_WORKFLOW_TYPES, validateP1WorkflowValue,
} from './p1Workflow';
import { isP1bElementType, validateP1bValue } from './p1bElements';
import { validateChatValue } from './p1Viz';
import { richTextTooLong, validateQuery } from './p0eElements';

// Validation cấu hình (validations[]) + required, dùng chung cho Form.Item
// rules, wizard step, validationPanel và kiểm tra trước action trên page.
// Thuần hàm, không React/antd.

export type ValidationErrorCode =
  | 'required' | 'pattern' | 'min' | 'max' | 'minLength' | 'maxLength'
  | 'email' | 'url' | 'custom' | 'invalidValue'
  | 'gridMinRows' | 'gridMaxRows';

export interface ValidationRuleMeta {
  code: ValidationErrorCode;
  severity: 'error';
  scope: 'both';
  /** Gợi ý sửa cho người dùng, {label} = nhãn trường. Không chứa mã thô. */
  suggestion: { vi: string; en: string };
}

/**
 * Catalog rule validation dùng chung Page/Form — một nguồn sự thật.
 * Semantic registry (semanticRegistry.ts) sinh từ catalog này; sửa
 * catalog mà không regen manifest thì drift test đỏ.
 */
export const VALIDATION_RULE_CATALOG: readonly ValidationRuleMeta[] =
  Object.freeze([
    { code: 'required', severity: 'error', scope: 'both', suggestion: {
      vi: 'Nhập giá trị cho {label} rồi thử lại.',
      en: 'Enter a value for {label} and try again.' } },
    { code: 'pattern', severity: 'error', scope: 'both', suggestion: {
      vi: 'Kiểm tra định dạng của {label} theo mẫu được yêu cầu.',
      en: 'Check the format of {label} against the required format.' } },
    { code: 'min', severity: 'error', scope: 'both', suggestion: {
      vi: 'Tăng giá trị {label} lên mức tối thiểu được yêu cầu.',
      en: 'Increase {label} to at least the required minimum.' } },
    { code: 'max', severity: 'error', scope: 'both', suggestion: {
      vi: 'Giảm giá trị {label} xuống mức tối đa cho phép.',
      en: 'Reduce {label} to at most the allowed maximum.' } },
    { code: 'minLength', severity: 'error', scope: 'both', suggestion: {
      vi: 'Nhập thêm ký tự cho {label}.',
      en: 'Enter more characters for {label}.' } },
    { code: 'maxLength', severity: 'error', scope: 'both', suggestion: {
      vi: 'Rút ngắn nội dung {label}.',
      en: 'Shorten the content of {label}.' } },
    { code: 'email', severity: 'error', scope: 'both', suggestion: {
      vi: 'Kiểm tra địa chỉ thư của {label}, gồm phần trước và sau dấu @.',
      en: 'Check the address in {label}, including the part after @.' } },
    { code: 'url', severity: 'error', scope: 'both', suggestion: {
      vi: 'Nhập địa chỉ web đầy đủ cho {label}, bắt đầu bằng https://.',
      en: 'Enter a full web address for {label}, starting with https://.' } },
    { code: 'custom', severity: 'error', scope: 'both', suggestion: {
      vi: 'Điều chỉnh {label} để thỏa điều kiện của biểu mẫu.',
      en: 'Adjust {label} so it satisfies the form condition.' } },
    { code: 'invalidValue', severity: 'error', scope: 'both', suggestion: {
      vi: 'Kiểm tra lại giá trị {label} và chọn hoặc nhập lại.',
      en: 'Review the value of {label} and enter or choose it again.' } },
    { code: 'gridMinRows', severity: 'error', scope: 'both', suggestion: {
      vi: 'Thêm dòng vào {label} cho đủ số dòng tối thiểu.',
      en: 'Add rows to {label} to reach the minimum row count.' } },
    { code: 'gridMaxRows', severity: 'error', scope: 'both', suggestion: {
      vi: 'Xóa bớt dòng trong {label} cho vừa số dòng tối đa.',
      en: 'Remove rows from {label} to fit the maximum row count.' } },
  ]);

export function validationSuggestion(
  code: ValidationErrorCode, label: string, locale: Locale,
): string {
  const meta = VALIDATION_RULE_CATALOG.find((rule) => rule.code === code);
  const template = meta?.suggestion[locale]
    ?? (locale === 'vi'
      ? 'Kiểm tra lại {label}.' : 'Review {label}.');
  return template.replace('{label}', label);
}

export interface StructuredValidationError {
  code: ValidationErrorCode;
  message: string;
  suggestion: string;
}

export interface FieldValidationError {
  variable?: string;
  componentId?: string;
  label: string;
  message: string;
  /** Mã máy cho API/log/test; UI không hiện mã thô này. */
  code?: ValidationErrorCode;
  /** Đường dẫn element trong definition, vd components[0].components[1]. */
  path?: string;
  /** Gợi ý sửa người dùng đọc được. */
  suggestion?: string;
}

export interface StructuredFieldValidationError extends FieldValidationError {
  code: ValidationErrorCode;
  path: string;
  suggestion: string;
}

const MESSAGES = {
  vi: {
    required: (label: string) => tr('form.isRequired', [label]),
    pattern: (label: string) => tr('form.isNotInTheCorrectFormat', [label]),
    min: (label: string, value: number) => tr('form.mustBe0dd8', [label, value]),
    max: (label: string, value: number) => tr('form.mustBe', [label, value]),
    minLength: (label: string, value: number) =>
      tr('form.mustHaveAtLeastCharacters', [label, value]),
    maxLength: (label: string, value: number) =>
      tr('form.mustNotExceedCharacters', [label, value]),
    email: (label: string) => tr('form.mustBeAValidEmail', [label]),
    url: (label: string) => tr('form.mustBeAValidURL', [label]),
    custom: (label: string) => tr('form.isInvalid', [label]),
  },
  en: {
    required: (label: string) => `${label} is required.`,
    pattern: (label: string) => `${label} has an invalid format.`,
    min: (label: string, value: number) => `${label} must be >= ${value}.`,
    max: (label: string, value: number) => `${label} must be <= ${value}.`,
    minLength: (label: string, value: number) =>
      `${label} must be at least ${value} characters.`,
    maxLength: (label: string, value: number) =>
      `${label} must be at most ${value} characters.`,
    email: (label: string) => `${label} must be a valid email.`,
    url: (label: string) => `${label} must be a valid URL.`,
    custom: (label: string) => `${label} is invalid.`,
  },
} as const;

const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const MAX_PATTERN_LENGTH = 500;

/** Regex cấu hình: chặn quá dài / không compile được (rule bị bỏ qua
 *  thay vì làm vỡ form; backend validate lúc deploy). Full-match như
 *  HTML pattern và backend (Matcher.matches). */
export function compilePattern(pattern: string | undefined): RegExp | null {
  if (!pattern || pattern.length > MAX_PATTERN_LENGTH) return null;
  try {
    return new RegExp(`^(?:${pattern})$`);
  } catch {
    return null;
  }
}

function isValidUrl(value: string): boolean {
  try {
    const url = new URL(value);
    return url.protocol === 'http:' || url.protocol === 'https:';
  } catch {
    return false;
  }
}

function ruleMessage(
  rule: ComponentValidation, label: string, locale: Locale,
): string {
  const custom = resolveLabel(rule.message, locale);
  if (custom) return custom;
  const msg = MESSAGES[locale];
  switch (rule.type) {
    case 'pattern': return msg.pattern(label);
    case 'min': return msg.min(label, rule.value ?? 0);
    case 'max': return msg.max(label, rule.value ?? 0);
    case 'minLength': return msg.minLength(label, rule.value ?? 0);
    case 'maxLength': return msg.maxLength(label, rule.value ?? 0);
    case 'email': return msg.email(label);
    case 'url': return msg.url(label);
    default: return msg.custom(label);
  }
}

/** Một rule trên giá trị không rỗng; true = hợp lệ. */
export function checkValidationRule(
  rule: ComponentValidation,
  value: unknown,
  values: Record<string, unknown>,
  options?: ExpressionOptions,
): boolean {
  switch (rule.type) {
    case 'pattern': {
      const regex = compilePattern(rule.pattern);
      return regex ? regex.test(String(value)) : true;
    }
    case 'min': {
      const num = Number(value);
      return Number.isFinite(num) && num >= (rule.value ?? 0);
    }
    case 'max': {
      const num = Number(value);
      return Number.isFinite(num) && num <= (rule.value ?? 0);
    }
    case 'minLength':
      return String(value).length >= (rule.value ?? 0);
    case 'maxLength':
      return String(value).length <= (rule.value ?? 0);
    case 'email':
      return EMAIL_RE.test(String(value).trim());
    case 'url':
      return isValidUrl(String(value).trim());
    case 'custom': {
      if (rule.condition === undefined) return true;
      const scope = { ...values, value };
      if (typeof rule.condition === 'string') {
        try {
          const result = evaluateExpression(rule.condition, scope, options);
          // v2: điều kiện custom phải boolean; null = không hợp lệ.
          return options?.semanticsVersion === 2
            ? result === true : Boolean(result);
        } catch {
          return true;
        }
      }
      return evaluateCondition(rule.condition, scope, true, options);
    }
    default:
      return true;
  }
}

export interface ValidateValueOptions {
  /** required hiệu dụng (required + requiredWhen) do caller tính;
   *  mặc định đọc component.required. */
  required?: boolean;
  /** Bỏ qua required (chỉ kiểm validations). */
  skipRequired?: boolean;
  /** Nhãn dùng trong message (vd kèm tiền tố dòng subform). */
  label?: string;
  /** Cờ ngữ nghĩa biểu thức của định nghĩa (custom rule). */
  expressionOptions?: ExpressionOptions;
}

/**
 * Lỗi của một field: required trước, rồi từng rule trong validations.
 * Giá trị rỗng + không bắt buộc thì bỏ qua mọi rule (như antd).
 * Checkbox/switch bắt buộc = phải true; richText rỗng HTML = rỗng.
 */
export function validateValueStructured(
  component: FormComponent,
  value: unknown,
  values: Record<string, unknown> = {},
  locale: Locale = 'vi',
  options: ValidateValueOptions = {},
): StructuredValidationError[] {
  const label = options.label
    || resolveLabel(component.label, locale)
    || component.variable || component.id;
  const required = !options.skipRequired
    && (options.required ?? Boolean(component.required));
  const empty = isEmptyValue(value)
    || (component.type === 'tagbox'
      && normalizeTags(value, component.tagbox).length === 0)
    || ((P1_WORKFLOW_TYPES as readonly string[]).includes(component.type)
      && isP1WorkflowEmpty(component, value))
    || (component.type === 'dateRange'
      && (value === null || value === undefined
        || (typeof value === 'object' && !Array.isArray(value)
          && !(value as { from?: string }).from
          && !(value as { to?: string }).to)))
    || ((component.type === 'mapPicker'
      || component.type === 'unitDuration')
      && (value === null || value === undefined
        || (typeof value === 'object' && !Array.isArray(value)
          && Object.keys(value as object).length === 0)))
    || ((component.type === 'checkbox' || component.type === 'switch')
      && value !== true)
    || (component.type === 'richText' && typeof value === 'string'
      && value.replace(/<[^>]*>/g, '').trim() === '')
    || (component.type === 'queryBuilder'
      && validateQuery(component, value).includes('empty'));
  // DOC-06 file field: count/extension/size/content-model rules; the
  // min-files message covers required (effective min >= 1).
  if (component.type === 'file') {
    const attachmentErrors = validateAttachmentValue(
      component, value, locale, required);
    if (attachmentErrors.length > 0) {
      return attachmentErrors.map((message) => ({
        code: 'invalidValue' as const, message,
        suggestion: validationSuggestion('invalidValue', label, locale),
      }));
    }
    if (empty) return [];
  } else if (component.type === 'propertyGrid') {
    const propertyErrors = validatePropertyGrid(
      component, value, locale);
    if (propertyErrors.length > 0) {
      return propertyErrors.map((message) => ({
        code: 'invalidValue' as const, message,
        suggestion: validationSuggestion('invalidValue', label, locale),
      }));
    }
    if (empty) {
      return required ? [{
        code: 'required' as const,
        message: MESSAGES[locale].required(label),
        suggestion: validationSuggestion('required', label, locale),
      }] : [];
    }
  } else if (empty) {
    return required ? [{
        code: 'required' as const,
        message: MESSAGES[locale].required(label),
        suggestion: validationSuggestion('required', label, locale),
      }] : [];
  }
  const errors: StructuredValidationError[] = [];
  const push = (code: ValidationErrorCode, message: string): void => {
    errors.push({
      code, message,
      suggestion: validationSuggestion(code, label, locale),
    });
  };
  // Element P0 lát A: định dạng riêng kiểm trước rule cấu hình.
  if (component.type === 'masked' && component.masked?.mask
    && typeof value === 'string' && value
    && !isMaskComplete(maskedDisplayValue(value, component.masked),
      component.masked.mask)) {
    push('pattern', MESSAGES[locale].pattern(label));
  }
  if (component.type === 'currency'
    && validateCurrencyValue(value, component.currency) !== null) {
    push('invalidValue', MESSAGES[locale].pattern(label));
  }
  if (component.type === 'dateRange'
    && validateDateRangeValue(value, component.dateRange) !== null) {
    push('invalidValue', MESSAGES[locale].pattern(label));
  }
  if (((P1_WORKFLOW_TYPES as readonly string[]).includes(component.type)
      && validateP1WorkflowValue(component, value) !== null)
    || (isP1bElementType(component.type)
      && !validateP1bValue(component, value))
    || (component.type === 'chatThread'
      && validateChatValue(value, component.chatThread) !== null)) {
    push('invalidValue', MESSAGES[locale].pattern(label));
  }
  if (component.type === 'tagbox'
    && component.tagbox?.maxTags
    && Array.isArray(value) && value.length > component.tagbox.maxTags) {
    push('maxLength', MESSAGES[locale].maxLength(label, component.tagbox.maxTags));
  }
  if (component.type === 'queryBuilder'
    && validateQuery(component, value).length > 0) {
    push('invalidValue', locale === 'vi'
      ? tr('element.queryInvalid', [label])
      : `${label} has an invalid condition.`);
  }
  if (component.type === 'richText' && typeof value === 'string'
    && richTextTooLong(component, value)) {
    const max = component.richText?.maxLength ?? 0;
    push('maxLength', locale === 'vi'
      ? tr('element.richTooLong', [label, max])
      : `${label} exceeds ${max} characters.`);
  }
  for (const rule of component.validations ?? []) {
    if (!checkValidationRule(rule, value, values, options.expressionOptions)) {
      push(rule.type, ruleMessage(rule, label, locale));
    }
  }
  return errors;
}

/** Message-only view của validateValueStructured (API cũ, một nguồn). */
export function validateValue(
  component: FormComponent,
  value: unknown,
  values: Record<string, unknown> = {},
  locale: Locale = 'vi',
  options: ValidateValueOptions = {},
): string[] {
  return validateValueStructured(component, value, values, locale, options)
    .map((error) => error.message);
}

export function hasValidations(component: FormComponent): boolean {
  return Boolean(component.validations?.length);
}

/**
 * Bound số chặt nhất cho InputNumber: hợp của min/max cấu hình trực tiếp
 * trên component và rule validations min/max (vd fee/amount min 0 chặn
 * nhập âm ngay tại ô, thay vì chỉ báo lỗi lúc submit). Rule không phải
 * số hữu hạn bị bỏ qua; backend vẫn re-check khi submit.
 */
export function numericBounds(
  component: FormComponent,
): { min?: number; max?: number } {
  let min = Number.isFinite(component.min) ? component.min : undefined;
  let max = Number.isFinite(component.max) ? component.max : undefined;
  for (const rule of component.validations ?? []) {
    if (!Number.isFinite(rule.value)) continue;
    if (rule.type === 'min') {
      min = min === undefined ? rule.value : Math.max(min, rule.value as number);
    } else if (rule.type === 'max') {
      max = max === undefined ? rule.value : Math.min(max, rule.value as number);
    }
  }
  return { min, max };
}

/**
 * Validate mọi field phẳng (panel/tabs/wizard/accordion/modal đệ quy,
 * subform theo dòng) có required/requiredWhen/validations, tôn trọng
 * visibleWhen/enabledWhen/disabled/ignored. Dùng trước action trên page
 * và cho validationPanel.
 */
export interface ValidateComponentsContext {
  /**
   * Nhóm của người dùng hiện tại. Khi caller biết nhóm, element ẩn vì
   * permissionGroups không bắt required/rule (khớp backend
   * suppressRequired khi nộp). Vắng = hành vi cũ (vẫn validate) để
   * caller chưa biết nhóm không làm mất lỗi.
   * Precedence: ignored > permission-hidden/visibleWhen >
   * disabled/enabledWhen > required/rule.
   */
  userGroups?: readonly string[];
}

export function validateComponents(
  components: FormComponent[],
  values: Record<string, unknown>,
  locale: Locale = 'vi',
  options?: ExpressionOptions,
  context: ValidateComponentsContext = {},
): StructuredFieldValidationError[] {
  const errors: StructuredFieldValidationError[] = [];
  const walk = (
    list: FormComponent[], scope: Record<string, unknown>, prefix: string,
    pathPrefix: string,
  ): void => {
    list.forEach((component, index) => {
      const path = `${pathPrefix}[${index}]`;
      if (component.ignored) return;
      if (context.userGroups !== undefined
        && !hasElementPermission(
          component.permissionGroups, [...context.userGroups])) return;
      if (!evaluateCondition(component.visibleWhen, scope, true, options)) return;
      // Container/field disabled: không bắt required con (khớp backend
      // suppressRequired; UI truyền disabled xuống con).
      if (component.disabled
        || !evaluateCondition(component.enabledWhen, scope, true, options)) return;
      const sections = component.type === 'tabs' ? component.tabs
        : component.type === 'wizard' ? component.steps
          : (component.type === 'accordion'
            || component.type === 'splitter')
            ? component.sections : undefined;
      if (sections) {
        const sectionKey = component.type === 'tabs' ? 'tabs'
          : component.type === 'wizard' ? 'steps' : 'sections';
        sections.forEach((section, sectionIndex) => {
          if (context.userGroups !== undefined
            && !hasElementPermission(
              (section as { permissionGroups?: string[] }).permissionGroups,
              [...context.userGroups])) return;
          if (!evaluateCondition(section.visibleWhen, scope, true, options)) return;
          if (section.disabled
            || !evaluateCondition(section.enabledWhen, scope, true, options)) return;
          walk(section.components, scope, prefix,
            `${path}.${sectionKey}[${sectionIndex}].components`);
        });
        return;
      }
      if ((component.type === 'panel' || component.type === 'modal'
        || component.type === 'sidePanel')
        && component.components) {
        walk(component.components, scope, prefix, `${path}.components`);
        return;
      }
      if (isDisplayComponent(component.type) || !component.variable
        || component.ignored) return;
      const label = prefix + (resolveLabel(component.label, locale)
        || component.variable);
      const value = scope[component.variable];
      if (component.type === 'subform') {
        const subRequired = Boolean(component.required)
          || evaluateCondition(component.requiredWhen, scope, false, options);
        const rows = component.repeat
          ? (Array.isArray(value) ? value : [])
          : [value];
        const subEmpty = component.repeat
          ? rows.length === 0
          : !value || typeof value !== 'object' || Array.isArray(value)
            || Object.keys(value as Record<string, unknown>).length === 0;
        if (component.repeat && component.grid?.minRows !== undefined
          && rows.length < component.grid.minRows) {
          errors.push({
            variable: component.variable,
            componentId: component.id,
            label,
            code: 'gridMinRows', path,
            message: tr('form.gridMinRows',
              [String(component.grid.minRows)]),
            suggestion: validationSuggestion('gridMinRows', label, locale),
          });
        }
        if (component.repeat && component.grid?.maxRows !== undefined
          && rows.length > component.grid.maxRows) {
          errors.push({
            variable: component.variable,
            componentId: component.id,
            label,
            code: 'gridMaxRows', path,
            message: tr('form.gridMaxRows',
              [String(component.grid.maxRows)]),
            suggestion: validationSuggestion('gridMaxRows', label, locale),
          });
        }
        if (subRequired && subEmpty) {
          errors.push({
            variable: component.variable,
            componentId: component.id,
            label,
            code: 'required', path,
            message: MESSAGES[locale].required(label),
            suggestion: validationSuggestion('required', label, locale),
          });
          return;
        }
        rows.forEach((row, index) => {
          if (row && typeof row === 'object' && !Array.isArray(row)) {
            walk(component.components ?? [],
              { ...scope, ...(row as Record<string, unknown>) },
              `${label} · ${tr('common.row')} ${index + 1}: `,
              `${path}.components`);
          }
        });
        return;
      }
      const required = Boolean(component.required)
        || evaluateCondition(component.requiredWhen, scope, false, options);
      if (!required && !hasValidations(component)
        && component.type !== 'file'
        && component.type !== 'propertyGrid'
        && component.type !== 'chatThread') return;
      for (const structured of validateValueStructured(
        component, value, scope, locale,
        { required, expressionOptions: options })) {
        errors.push({
          variable: component.variable,
          componentId: component.id,
          label,
          path,
          ...structured,
        });
      }
    });
  };
  walk(components, values ?? {}, '', 'components');
  return errors;
}

/**
 * Biến khác mà validation/điều kiện của field đọc: sửa biến đó phải
 * revalidate field này (validation chéo, vd end >= start).
 */
export function validationDependencies(
  component: FormComponent,
  options?: ExpressionOptions,
): string[] {
  const found = new Set<string>();
  for (const rule of component.validations ?? []) {
    if (rule.type !== 'custom' || rule.condition === undefined) continue;
    const vars = typeof rule.condition === 'string'
      ? expressionVariables(rule.condition, options)
      : conditionVariables(rule.condition, options);
    vars.forEach((v) => found.add(v));
  }
  conditionVariables(component.requiredWhen, options).forEach((v) => found.add(v));
  conditionVariables(component.visibleWhen, options).forEach((v) => found.add(v));
  conditionVariables(component.enabledWhen, options).forEach((v) => found.add(v));
  if (component.variable) found.delete(component.variable);
  found.delete('value');
  return [...found];
}

/**
 * Chữ ký lỗi cho modal tự mở lại khi submit lỗi (ui-4): gồm cả lần nộp
 * (attempt) vì nộp lại cùng một lỗi phải mở modal lại lần nữa — chỉ
 * dựa vào tên trường thì lần nộp thứ hai không đổi chữ ký và modal
 * ở yên đóng, người dùng không được dẫn tới trường lỗi.
 */
export function modalReopenKey(
  errors: { name: string }[], attempt: number,
): string {
  return `${attempt}:${errors.map((e) => e.name).join(',')}`;
}

/** Lỗi submit có chạm trường trong modal không (kể cả trường con lồng). */
export function errorsTouchFields(
  errors: { name: string }[], innerNames: string[],
): boolean {
  return errors.some((e) => innerNames.some(
    (name) => e.name === name || e.name.startsWith(`${name}.`)));
}
