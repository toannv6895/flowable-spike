import { useId, type InputHTMLAttributes, type Ref } from 'react';

export interface CheckboxFieldProps
  extends Omit<InputHTMLAttributes<HTMLInputElement>, 'type' | 'size'> {
  /** Nhãn bấm được cùng hàng với ô chọn (vùng chạm cả hàng). */
  label: string;
  hint?: string;
  error?: string;
  /** Trạng thái nửa chọn; đặt qua thuộc tính DOM indeterminate. */
  indeterminate?: boolean;
  ref?: Ref<HTMLInputElement>;
}

/**
 * Checkbox native thật trong <label> bấm được — một label duy nhất,
 * không lồng label trong label (bẫy click đúp toggle, adversarial
 * bẫy 3). checked/onChange giữ nguyên semantics native.
 */
export function CheckboxField({
  label,
  hint,
  error,
  indeterminate = false,
  disabled,
  className,
  ref,
  ...rest
}: CheckboxFieldProps) {
  const uid = useId().replace(/:/g, '');
  const hintId = hint ? `${uid}-hint` : undefined;
  const errorId = error ? `${uid}-error` : undefined;
  const describedBy =
    [rest['aria-describedby'], hintId, errorId].filter(Boolean).join(' ') ||
    undefined;

  const setRef = (node: HTMLInputElement | null) => {
    if (node) node.indeterminate = indeterminate;
    if (typeof ref === 'function') ref(node);
    else if (ref && typeof ref === 'object') {
      (ref as { current: HTMLInputElement | null }).current = node;
    }
  };

  const classes = ['ds-checkbox-field', className].filter(Boolean).join(' ');
  const rowClasses = [
    'ds-checkbox',
    disabled ? 'is-disabled' : undefined,
  ]
    .filter(Boolean)
    .join(' ');
  return (
    <div className={classes}>
      <label className={rowClasses}>
        <input
          {...rest}
          ref={setRef}
          type="checkbox"
          disabled={disabled}
          className="ds-checkbox__input"
          aria-describedby={describedBy}
          aria-invalid={error ? true : rest['aria-invalid']}
        />
        <span className="ds-checkbox__label">{label}</span>
      </label>
      {hint && (
        <span className="ds-checkbox-field__hint" id={hintId}>
          {hint}
        </span>
      )}
      {error && (
        <span className="ds-checkbox-field__error" id={errorId}>
          {error}
        </span>
      )}
    </div>
  );
}
