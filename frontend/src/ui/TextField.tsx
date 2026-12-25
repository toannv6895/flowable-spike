import type { InputHTMLAttributes, Ref } from 'react';
import { Field, type FieldLabelPosition } from './Field';
import type { BtnSize } from './types';

/** Tập type native của chrome. file không qua TextField (design.md
 *  §4.4c: input ẩn + Btn kích hoạt bằng bàn phím); checkbox/radio
 *  dùng CheckboxField hoặc native trong cụm. */
export type TextFieldType =
  | 'text' | 'number' | 'search' | 'password' | 'email' | 'tel' | 'url'
  | 'date' | 'datetime-local' | 'time' | 'month' | 'week' | 'color';

export interface TextFieldProps
  extends Omit<InputHTMLAttributes<HTMLInputElement>, 'size' | 'type'> {
  label?: string;
  instructions?: string;
  /** @deprecated Alias cũ của instructions. */
  hint?: string;
  error?: string;
  labelPosition?: FieldLabelPosition;
  accessibilityText?: string;
  help?: string;
  helpLabel?: string;
  requiredText?: string;
  size?: BtnSize;
  type?: TextFieldType;
  /** className áp cho khung Field (layout); controlClassName cho input. */
  controlClassName?: string;
  ref?: Ref<HTMLInputElement>;
}

/**
 * Ô nhập trên <input> native thật: giá trị luôn là chuỗi theo event
 * native, giữ nguyên controlled/uncontrolled, onChange/onBlur, IME
 * composition — wrapper không biến đổi giá trị, không debounce
 * (adversarial bẫy 3). Nhãn/hint/lỗi nối qua Field.
 */
export function TextField({
  label,
  instructions,
  hint,
  error,
  labelPosition,
  accessibilityText,
  help,
  helpLabel,
  requiredText,
  size = 'md',
  type = 'text',
  required,
  disabled,
  readOnly,
  className,
  controlClassName,
  ref,
  ...rest
}: TextFieldProps) {
  const classes = ['ds-text-field', `ds-text-field--${size}`, controlClassName]
    .filter(Boolean)
    .join(' ');
  return (
    <Field
      label={label}
      instructions={instructions}
      hint={hint}
      error={error}
      labelPosition={labelPosition}
      accessibilityText={accessibilityText}
      help={help}
      helpLabel={helpLabel}
      requiredText={requiredText}
      required={required}
      disabled={disabled}
      readOnly={readOnly}
      className={className}
    >
      <input
        {...rest}
        ref={ref}
        type={type}
        required={required}
        disabled={disabled}
        readOnly={readOnly}
        className={classes}
      />
    </Field>
  );
}
