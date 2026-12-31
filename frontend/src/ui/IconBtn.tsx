import type { ButtonHTMLAttributes, ReactNode, Ref } from 'react';
import { Tooltip } from 'antd';
import type { BtnSize, IconName } from './types';

export interface IconBtnProps
  extends Omit<
    ButtonHTMLAttributes<HTMLButtonElement>,
    'children' | 'aria-label' | 'title' | 'aria-pressed'
  > {
  /**
   * Bắt buộc, một nguồn duy nhất cho aria-label + title tooltip.
   * Không có đường nào tạo IconBtn thiếu nhãn (constitution:
   * utility icon-only + tooltip + aria-label).
   */
  label: string;
  /** Icon SVG design system (không glyph text). */
  icon: ReactNode;
  /** Tên canonical của hành động -> data-icon cho linter. */
  dataIcon: IconName;
  /** Trạng thái bật/tắt: aria-pressed + .is-active. Bỏ trống = nút
   *  hành động thường, không mang aria-pressed. */
  active?: boolean;
  danger?: boolean;
  size?: BtnSize;
  ref?: Ref<HTMLButtonElement>;
}

/** Nút icon-only trên <button> native thật, type mặc định 'button'. */
export function IconBtn({
  label,
  icon,
  dataIcon,
  active,
  danger = false,
  size = 'md',
  type = 'button',
  className,
  ref,
  ...rest
}: IconBtnProps) {
  const classes = [
    'ds-icon-btn',
    `ds-icon-btn--${size}`,
    active ? 'is-active' : undefined,
    danger ? 'is-danger' : undefined,
    className,
  ]
    .filter(Boolean)
    .join(' ');
  return (
    <Tooltip title={label} mouseEnterDelay={0.4}>
      <button
        {...rest}
        ref={ref}
        type={type}
        className={classes}
        aria-label={label}
        aria-pressed={active}
        data-icon={dataIcon}
      >
        <span className="ds-icon-btn__icon" aria-hidden="true">
          {icon}
        </span>
      </button>
    </Tooltip>
  );
}
