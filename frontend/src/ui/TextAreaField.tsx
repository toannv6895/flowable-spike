import type { Ref, TextareaHTMLAttributes } from 'react';
import { Field, type FieldLabelPosition } from './Field';

export interface TextAreaFieldProps
  extends TextareaHTMLAttributes<HTMLTextAreaElement> {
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
  instructions,
  hint,
  error,
  labelPosition,
  accessibilityText,
  help,
  helpLabel,
  requiredText,
  mono = false,
  required,
  disabled,
  readOnly,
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
      <textarea
        {...rest}
        ref={ref}
        required={required}
        disabled={disabled}
        readOnly={readOnly}
        spellCheck={spellCheck ?? (mono ? false : undefined)}
        className={classes}
      />
    </Field>
  );
}
