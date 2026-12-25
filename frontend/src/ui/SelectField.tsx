import type { ReactNode, Ref, SelectHTMLAttributes } from 'react';
import { Field, type FieldLabelPosition } from './Field';
import type { BtnSize } from './types';

export interface SelectOption {
  value: string;
  label: string;
  disabled?: boolean;
}

export interface SelectFieldProps
  extends Omit<SelectHTMLAttributes<HTMLSelectElement>, 'size'> {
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
  /** Option dạng dữ liệu; hoặc children <option>/<optgroup> (cả hai
   *  cùng lúc thì options đứng trước children). */
  options?: SelectOption[];
  /**
   * Option rỗng value="" mang nhãn placeholder. Mặc định KHÔNG
   * disabled — giữ nguyên ngữ nghĩa hiện tại (chọn rỗng là một giá
   * trị hợp lệ, phân biệt được với chưa chọn); muốn khoá thì khai
   * placeholderDisabled tường minh (design.md §4.3).
   */
  placeholder?: string;
  placeholderDisabled?: boolean;
  children?: ReactNode;
  /** className áp cho khung Field (layout); controlClassName cho select. */
  controlClassName?: string;
  ref?: Ref<HTMLSelectElement>;
}

/**
 * Chọn trên <select> native thật: type-ahead bàn phím, picker mobile
 * native, giá trị luôn là chuỗi — không đổi sang combobox/portal
 * (adversarial bẫy 3).
 */
export function SelectField({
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
  options,
  placeholder,
  placeholderDisabled = false,
  required,
  disabled,
  className,
  controlClassName,
  children,
  ref,
  ...rest
}: SelectFieldProps) {
  const classes = [
    'ds-select-field',
    `ds-select-field--${size}`,
    controlClassName,
  ]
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
      className={className}
    >
      <select
        {...rest}
        ref={ref}
        required={required}
        disabled={disabled}
        className={classes}
      >
        {placeholder != null && (
          <option value="" disabled={placeholderDisabled}>
            {placeholder}
          </option>
        )}
        {options?.map((option) => (
          <option
            key={option.value}
            value={option.value}
            disabled={option.disabled}
          >
            {option.label}
          </option>
        ))}
        {children}
      </select>
    </Field>
  );
}
