import {
  Children,
  cloneElement,
  isValidElement,
  useId,
  type ReactElement,
  type ReactNode,
} from 'react';

export interface FieldProps {
  label?: string;
  hint?: string;
  error?: string;
  /** Dấu * cạnh nhãn + required native trên control con. */
  required?: boolean;
  /** id của control khi children không phải một element duy nhất
   *  (trường hợp thường Field tự suy id từ control con). */
  htmlFor?: string;
  children: ReactNode;
  className?: string;
}

interface ControlProps {
  id?: string;
  required?: boolean;
  'aria-describedby'?: string;
  'aria-invalid'?: boolean | 'true' | 'false' | 'grammar' | 'spelling';
}

/**
 * Khung nhãn/hint/lỗi dùng chung: tự sinh id, nối htmlFor,
 * aria-describedby (hint + error, giữ describedby nơi gọi đã có),
 * aria-invalid khi có error. Nhãn/hint/lỗi nối đúng bằng cấu trúc,
 * không bằng nhắc dev (design.md §4.3).
 */
export function Field({
  label,
  hint,
  error,
  required = false,
  htmlFor,
  children,
  className,
}: FieldProps) {
  const uid = useId().replace(/:/g, '');
  const hintId = hint ? `${uid}-hint` : undefined;
  const errorId = error ? `${uid}-error` : undefined;

  let controlId = htmlFor;
  let content: ReactNode = children;
  if (Children.count(children) === 1 && isValidElement(children)) {
    const child = children as ReactElement<ControlProps>;
    controlId = child.props.id ?? htmlFor ?? `${uid}-control`;
    const describedBy = [
      child.props['aria-describedby'],
      hintId,
      errorId,
    ]
      .filter(Boolean)
      .join(' ');
    content = cloneElement(child, {
      id: controlId,
      'aria-describedby': describedBy || undefined,
      'aria-invalid': error ? true : child.props['aria-invalid'],
      required: required || child.props.required,
    });
  }

  const classes = ['ds-field', className].filter(Boolean).join(' ');
  return (
    <div className={classes}>
      {label && (
        <label className="ds-field__label" htmlFor={controlId}>
          {label}
          {required && (
            <span className="ds-field__required" aria-hidden="true">
              {' *'}
            </span>
          )}
        </label>
      )}
      {content}
      {hint && (
        <span className="ds-field__hint" id={hintId}>
          {hint}
        </span>
      )}
      {error && (
        <span className="ds-field__error" id={errorId}>
          {error}
        </span>
      )}
    </div>
  );
}
