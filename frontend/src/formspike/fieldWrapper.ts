import type { HeadingLevel } from '../ui/Heading';
import type { FieldLabelPosition, FieldProps } from '../ui/Field';
import type { StatusTone } from '../ui/StatusText';
import {
  resolveLabel,
  type BadgeLevel,
  type Condition,
  type FormComponent,
  type Locale,
} from './schema';

/**
 * Cầu nối schema Biểu mẫu/Trang mẫu -> contract FieldWrapper
 * (src/ui/Field.tsx). Tên canonical của contract và tên lưu trữ
 * trong definition đã có từ trước, không đổi shape đã lưu:
 *
 *   label             <- label
 *   instructions      <- description
 *   help              <- tooltip
 *   accessibilityText <- accessibilityText (additive, 2026-12-25)
 *   labelPosition     <- labelPosition (thêm 'hidden', additive)
 *   required/disabled <- required/disabled (+ điều kiện runtime)
 *   showWhen          <- visibleWhen (ngoài wrapper: renderer quyết
 *                        định ẩn/hiện, wrapper không tự quyết)
 *
 * Chủ sở hữu label/instructions/error trên đường runtime là antd
 * Form.Item (còn tiêm value/onChange/rules); Field sở hữu ở
 * primitive src/ui. Không chồng cả hai (double label). Mapper này
 * là nơi duy nhất dịch hai phía để hai đường không lệch nghĩa.
 */

/** Bảng alias contract <-> lưu trữ. Danh sách prop chung chính thức
 *  là COMMON_FIELD_PROPS trong element-registry (lát registry, khai
 *  một lần theo storageKey: label/description/tooltip/
 *  accessibilityText/labelPosition/required/disabled/visibleWhen);
 *  bảng này chỉ dịch tên canonical của FieldWrapper sang storageKey
 *  đó, không khai lại danh sách prop thứ hai. */
export interface FieldWrapperAlias {
  key: 'label' | 'instructions' | 'help' | 'accessibilityText'
    | 'labelPosition' | 'required' | 'disabled' | 'showWhen';
  storageKey: string;
}

export const FIELD_WRAPPER_ALIASES: readonly FieldWrapperAlias[] = [
  { key: 'label', storageKey: 'label' },
  { key: 'instructions', storageKey: 'description' },
  { key: 'help', storageKey: 'tooltip' },
  { key: 'accessibilityText', storageKey: 'accessibilityText' },
  { key: 'labelPosition', storageKey: 'labelPosition' },
  { key: 'required', storageKey: 'required' },
  { key: 'disabled', storageKey: 'disabled' },
  { key: 'showWhen', storageKey: 'visibleWhen' },
];

export const FIELD_LABEL_POSITIONS: readonly FieldLabelPosition[] = [
  'top', 'left', 'hidden',
];

/** Enum lạ từ definition mới hơn/cũ hơn: fallback trung tính 'top',
 *  validator phía server fail-closed lúc deploy (cùng tập giá trị). */
export function normalizeLabelPosition(
  value: unknown,
): FieldLabelPosition {
  return FIELD_LABEL_POSITIONS.includes(value as FieldLabelPosition)
    ? (value as FieldLabelPosition)
    : 'top';
}

export interface ResolvedFieldWrapper {
  label: string;
  instructions?: string;
  help?: string;
  tooltipPosition?: 'top' | 'bottom' | 'left' | 'right';
  accessibilityText?: string;
  labelPosition: FieldLabelPosition;
  required: boolean;
  disabled: boolean;
  readOnly: boolean;
  /** Điều kiện hiện (visibleWhen); renderer đánh giá, không phải wrapper. */
  showWhen?: Condition;
  error?: string;
}

function localized(
  text: FormComponent['label'] | undefined,
  locale: Locale,
): string | undefined {
  if (text === undefined) return undefined;
  const resolved = resolveLabel(text, locale);
  return resolved ? resolved : undefined;
}

/** Dịch một component + trạng thái runtime thành props contract. */
export function resolveFieldWrapper(
  component: FormComponent,
  locale: Locale,
  state: {
    required?: boolean;
    disabled?: boolean;
    readOnly?: boolean;
    error?: string;
  } = {},
): ResolvedFieldWrapper {
  return {
    label: resolveLabel(component.label, locale),
    instructions: localized(component.description, locale),
    help: localized(component.tooltip, locale),
    tooltipPosition: component.tooltipPosition,
    accessibilityText: localized(component.accessibilityText, locale),
    labelPosition: normalizeLabelPosition(component.labelPosition),
    required: state.required ?? Boolean(component.required),
    disabled: state.disabled ?? Boolean(component.disabled),
    readOnly: state.readOnly ?? Boolean(component.readonly),
    showWhen: component.visibleWhen,
    error: state.error,
  };
}

/** Props sẵn sàng truyền cho <Field> (primitive src/ui). */
export function fieldPropsOf(
  resolved: ResolvedFieldWrapper,
  texts: { requiredText?: string; helpLabel?: string } = {},
): Omit<FieldProps, 'children'> {
  return {
    label: resolved.label || undefined,
    instructions: resolved.instructions,
    help: resolved.help,
    helpLabel: texts.helpLabel,
    accessibilityText: resolved.accessibilityText,
    labelPosition: resolved.labelPosition,
    required: resolved.required,
    requiredText: texts.requiredText,
    disabled: resolved.disabled || undefined,
    readOnly: resolved.readOnly || undefined,
    error: resolved.error,
  };
}

/** Cấp heading ngữ nghĩa của element heading (mặc định 4 như cũ). */
export function headingLevelOf(component: FormComponent): HeadingLevel {
  const level = typeof component.headingLevel === 'number'
    ? Math.round(component.headingLevel) : NaN;
  return level >= 1 && level <= 6 ? (level as HeadingLevel) : 4;
}

/** Badge/alert level -> tone trạng thái (icon + chữ, không chỉ màu). */
export function statusToneOf(level: BadgeLevel | undefined): StatusTone {
  switch (level) {
    case 'success': return 'success';
    case 'warning': return 'warning';
    case 'danger': return 'danger';
    default: return 'info';
  }
}
