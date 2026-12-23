import type { InputHTMLAttributes, Ref } from 'react';
import { Field } from './Field';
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
  hint?: string;
  error?: string;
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
  hint,
  error,
  size = 'md',
  type = 'text',
  required,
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
      hint={hint}
      error={error}
      required={required}
      className={className}
    >
      <input
        {...rest}
        ref={ref}
        type={type}
        required={required}
        className={classes}
      />
    </Field>
  );
}
