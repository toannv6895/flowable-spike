import type { ButtonHTMLAttributes, ReactNode, Ref } from 'react';
import type { BtnSize, IconName } from './types';

export type BtnVariant = 'primary' | 'secondary' | 'ghost' | 'danger';

export interface BtnProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  /** Mặc định 'secondary'. Một primary mỗi vùng (constitution). */
  variant?: BtnVariant;
  /** Mặc định 'md' (28/32/36; mobile ≥40 trong ui.css). */
  size?: BtnSize;
  /**
   * Icon SVG design system, chỉ dành cho primary khi icon đủ nghĩa
   * (icon + nhãn). Secondary/ghost/danger mặc định text-only; có icon
   * ở các variant đó là lỗi ratchet trừ allowlist có lý do (design.md
   * §4.3). Khi truyền icon phải truyền kèm dataIcon canonical.
   * Btn không có nhãn chữ thì dùng IconBtn, không dùng Btn icon-only.
   */
  icon?: ReactNode;
  dataIcon?: IconName;
  /** aria-busy + disabled, giữ nguyên nhãn và bề rộng nút. */
  loading?: boolean;
  /**
   * Đánh dấu primary chỉ định của vùng (data-primary cho linter).
   * Mặc định: variant primary tự mang data-primary; truyền false để
   * tắt khi vùng đã có primary chỉ định khác.
   */
  dataPrimary?: boolean;
  ref?: Ref<HTMLButtonElement>;
}

/**
 * Nút chrome trên <button> native thật: giữ nguyên submit/keyboard/
 * focus semantics. type mặc định 'button' — nơi nào thật sự submit
 * phải khai type="submit" tường minh khi di trú (design.md §4.3).
 */
export function Btn({
  variant = 'secondary',
  size = 'md',
  icon,
  dataIcon,
  loading = false,
  dataPrimary,
  type = 'button',
  disabled,
  className,
  children,
  ref,
  ...rest
}: BtnProps) {
  const classes = [
    'ds-btn',
    `ds-btn--${variant}`,
    `ds-btn--${size}`,
    className,
  ]
    .filter(Boolean)
    .join(' ');
  const primary = dataPrimary ?? variant === 'primary';
  return (
    <button
      {...rest}
      ref={ref}
      type={type}
      className={classes}
      disabled={disabled || loading}
      aria-busy={loading || undefined}
      data-primary={primary ? 'true' : undefined}
    >
      {icon != null && (
        <span className="ds-btn__icon" data-icon={dataIcon} aria-hidden="true">
          {icon}
        </span>
      )}
      {children}
    </button>
  );
}
