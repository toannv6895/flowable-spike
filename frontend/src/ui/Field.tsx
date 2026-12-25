import {
  Children,
  cloneElement,
  isValidElement,
  useId,
  type ReactElement,
  type ReactNode,
} from 'react';

/** Vị trí nhãn ngữ nghĩa (không phải class/CSS tự do trong schema). */
export type FieldLabelPosition = 'top' | 'left' | 'hidden';

/**
 * Contract FieldWrapper dùng chung (học pattern Sailwind/SAIL, tự sở
 * hữu implementation trên Ant Design + src/ui hiện có — không adopt
 * Sailwind/Tailwind/Radix runtime, xem báo cáo research 2026-12-25).
 *
 * Một chủ sở hữu duy nhất cho label/instructions/error trên mỗi
 * đường render: hoặc `Field` (primitive src/ui, form tự dựng), hoặc
 * antd `Form.Item` (runtime Biểu mẫu/Trang mẫu, nơi Form.Item còn
 * tiêm value/onChange/rules). Cấm chồng cả hai cùng sinh
 * label/error (double label). Mapper schema -> contract này nằm ở
 * formspike/fieldWrapper.ts; alias lưu trữ: description =
 * instructions, tooltip = help, visibleWhen = showWhen (showWhen
 * nằm ngoài wrapper, wrapper không tự quyết visibility).
 */
export interface FieldProps {
  label?: string;
  /** Hướng dẫn nhập, nối vào control bằng aria-describedby. */
  instructions?: string;
  /** @deprecated Alias cũ của instructions; một đường render duy nhất. */
  hint?: string;
  error?: string;
  /** Dấu * cạnh nhãn + required/aria-required trên control con. */
  required?: boolean;
  /** Chữ screen-reader cho dấu * (vd "bắt buộc"/"required", qua i18n). */
  requiredText?: string;
  labelPosition?: FieldLabelPosition;
  /**
   * Văn bản cho screen reader khi nhãn nhìn thấy chưa đủ nghĩa.
   * Có nhãn: thành mô tả (aria-describedby). Không nhãn: thành
   * accessible name (aria-label) của control/nhóm.
   */
  accessibilityText?: string;
  /** Trợ giúp dạng tooltip cạnh nhãn; nút có accessible name riêng. */
  help?: string;
  /** Accessible name của nút trợ giúp (qua i18n); mặc định là help. */
  helpLabel?: string;
  /** Trình bày trạng thái nhất quán; logic khóa vẫn ở control/server. */
  disabled?: boolean;
  readOnly?: boolean;
  /**
   * Ép ngữ nghĩa nhóm (fieldset/legend) kể cả khi children là một
   * composite duy nhất (radio group, dateRange...). Nhiều children
   * tự thành nhóm. Control con trong nhóm tự mang nhãn riêng.
   */
  group?: boolean;
  /** id của control khi children không phải một element duy nhất. */
  htmlFor?: string;
  children: ReactNode;
  className?: string;
}

interface ControlProps {
  id?: string;
  required?: boolean;
  disabled?: boolean;
  readOnly?: boolean;
  'aria-describedby'?: string;
  'aria-invalid'?: boolean | 'true' | 'false' | 'grammar' | 'spelling';
  'aria-required'?: boolean | 'true' | 'false';
  'aria-label'?: string;
}

function HelpButton({ help, helpLabel, describedById }: {
  help: string; helpLabel?: string; describedById?: string;
}) {
  return (
    <button
      type="button"
      className="ds-field__help"
      aria-label={helpLabel ?? help}
      aria-describedby={describedById}
      title={help}
    >
      <svg
        width="14" height="14" viewBox="0 0 24 24" fill="none"
        stroke="currentColor" strokeWidth="2" strokeLinecap="round"
        aria-hidden="true" focusable="false"
      >
        <circle cx="12" cy="12" r="9" />
        <path d="M9.5 9.2A2.6 2.6 0 1 1 12 12.4V14" />
        <circle cx="12" cy="17.2" r="0.6" fill="currentColor" />
      </svg>
    </button>
  );
}

function ErrorIcon() {
  return (
    <svg
      className="ds-field__error-icon"
      width="14" height="14" viewBox="0 0 24 24" fill="none"
      stroke="currentColor" strokeWidth="2" strokeLinecap="round"
      strokeLinejoin="round" aria-hidden="true" focusable="false"
    >
      <path d="M12 4 2.8 20h18.4L12 4z" />
      <path d="M12 10v4.4" />
      <circle cx="12" cy="17.2" r="0.6" fill="currentColor" />
    </svg>
  );
}

/**
 * Khung nhãn/instructions/lỗi dùng chung: tự sinh id, nối htmlFor,
 * aria-describedby (instructions + accessibilityText + error, giữ
 * describedby nơi gọi đã có), aria-invalid khi có error. Lỗi không
 * truyền chỉ bằng màu: icon + chữ + role="alert". Nhóm nhiều
 * control dùng fieldset/legend thật, không label mồ côi.
 */
export function Field({
  label,
  instructions,
  hint,
  error,
  required = false,
  requiredText,
  labelPosition = 'top',
  accessibilityText,
  help,
  helpLabel,
  disabled,
  readOnly,
  group = false,
  htmlFor,
  children,
  className,
}: FieldProps) {
  const uid = useId().replace(/:/g, '');
  const instructionText = instructions ?? hint;
  const instructionsId = instructionText ? `${uid}-instructions` : undefined;
  const errorId = error ? `${uid}-error` : undefined;
  const isGroup = group || Children.count(children) > 1;
  // Không nhãn nhìn thấy: accessibilityText là accessible name,
  // không lặp lại trong describedby.
  const accessibilityAsName = !label && Boolean(accessibilityText);
  const accessibilityId =
    accessibilityText && !accessibilityAsName
      ? `${uid}-accessibility`
      : undefined;
  const describedBy =
    [instructionsId, accessibilityId, errorId].filter(Boolean).join(' ')
    || undefined;
  // Nội dung help cho screen reader (title tooltip không đủ tin cậy).
  const helpId = help ? `${uid}-help` : undefined;

  const requiredMark = required ? (
    <>
      <span className="ds-field__required" aria-hidden="true">{' *'}</span>
      {requiredText ? (
        <span className="sr-only">{` (${requiredText})`}</span>
      ) : null}
    </>
  ) : null;

  const footer = (
    <>
      {instructionText && (
        <span className="ds-field__hint" id={instructionsId}>
          {instructionText}
        </span>
      )}
      {accessibilityId && (
        <span className="sr-only" id={accessibilityId}>
          {accessibilityText}
        </span>
      )}
      {helpId && (
        <span className="sr-only" id={helpId}>{help}</span>
      )}
      {error && (
        <span className="ds-field__error" id={errorId} role="alert">
          <ErrorIcon />
          <span>{error}</span>
        </span>
      )}
    </>
  );

  const stateClass = [
    'ds-field',
    labelPosition !== 'top' ? `ds-field--label-${labelPosition}` : undefined,
    disabled ? 'ds-field--disabled' : undefined,
    readOnly ? 'ds-field--readonly' : undefined,
    error ? 'ds-field--invalid' : undefined,
    className,
  ].filter(Boolean).join(' ');

  if (isGroup) {
    const legendText = label ?? accessibilityText;
    return (
      <fieldset
        className={`${stateClass} ds-field--group`}
        disabled={disabled}
        aria-describedby={describedBy}
      >
        {legendText && (
          <legend
            className={
              labelPosition === 'hidden' || !label
                ? 'ds-field__label sr-only'
                : 'ds-field__label'
            }
          >
            {legendText}
            {requiredMark}
            {help && label && labelPosition !== 'hidden' ? (
              <HelpButton help={help} helpLabel={helpLabel}
                describedById={helpId} />
            ) : null}
          </legend>
        )}
        <div className="ds-field__group-control">{children}</div>
        {footer}
      </fieldset>
    );
  }

  let controlId = htmlFor;
  let content: ReactNode = children;
  if (Children.count(children) === 1 && isValidElement(children)) {
    const child = children as ReactElement<ControlProps>;
    controlId = child.props.id ?? htmlFor ?? `${uid}-control`;
    const mergedDescribedBy = [
      child.props['aria-describedby'],
      describedBy,
    ].filter(Boolean).join(' ');
    content = cloneElement(child, {
      id: controlId,
      'aria-describedby': mergedDescribedBy || undefined,
      'aria-invalid': error ? true : child.props['aria-invalid'],
      'aria-required': required
        ? true
        : child.props['aria-required'],
      'aria-label': accessibilityAsName && !child.props['aria-label']
        ? accessibilityText
        : child.props['aria-label'],
      required: required || child.props.required,
      disabled: child.props.disabled ?? disabled,
      readOnly: child.props.readOnly ?? readOnly,
    });
  }

  return (
    <div className={stateClass}>
      {label && (
        <span className="ds-field__label-row">
          <label
            className={
              labelPosition === 'hidden'
                ? 'ds-field__label sr-only'
                : 'ds-field__label'
            }
            htmlFor={controlId}
          >
            {label}
            {requiredMark}
          </label>
          {help ? (
            <HelpButton help={help} helpLabel={helpLabel}
              describedById={helpId} />
          ) : null}
        </span>
      )}
      {content}
      {footer}
    </div>
  );
}
