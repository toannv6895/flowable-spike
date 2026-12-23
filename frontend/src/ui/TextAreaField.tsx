import type { Ref, TextareaHTMLAttributes } from 'react';
import { Field } from './Field';

export interface TextAreaFieldProps
  extends TextareaHTMLAttributes<HTMLTextAreaElement> {
  label?: string;
  hint?: string;
  error?: string;
  /** JSON/XML: font mono + spellCheck=false (nơi gọi vẫn ghi đè được
   *  spellCheck tường minh). */
  mono?: boolean;
  /** className áp cho khung Field (layout); controlClassName cho textarea. */
  controlClassName?: string;
  ref?: Ref<HTMLTextAreaElement>;
}

/** Vùng văn bản trên <textarea> native thật, giá trị chuỗi nguyên vẹn. */
export function TextAreaField({
  label,
  hint,
  error,
  mono = false,
  required,
  spellCheck,
  className,
  controlClassName,
  ref,
  ...rest
}: TextAreaFieldProps) {
  const classes = [
    'ds-textarea-field',
    mono ? 'ds-textarea-field--mono' : undefined,
    controlClassName,
  ]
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
      <textarea
        {...rest}
        ref={ref}
        required={required}
        spellCheck={spellCheck ?? (mono ? false : undefined)}
        className={classes}
      />
    </Field>
  );
}
