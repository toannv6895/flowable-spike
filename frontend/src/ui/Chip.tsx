import type { ButtonHTMLAttributes, Ref } from 'react';

export interface ChipProps
  extends Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'aria-pressed'> {
  /** Chip lọc đang chọn: aria-pressed luôn phản ánh đúng active. */
  active?: boolean;
  /** Số đếm hiển thị sau nhãn (vd số hồ sơ của bộ lọc). */
  count?: number;
  ref?: Ref<HTMLButtonElement>;
}

/**
 * Chip lọc pill trên <button> native thật, type mặc định 'button'.
 * Thay .work-chip/.hub-chip/.lifecycle-chip tự chế (design.md §4.3).
 */
export function Chip({
  active = false,
  count,
  type = 'button',
  className,
  children,
  ref,
  ...rest
}: ChipProps) {
  const classes = ['ds-chip', active ? 'is-active' : undefined, className]
    .filter(Boolean)
    .join(' ');
  return (
    <button
      {...rest}
      ref={ref}
      type={type}
      className={classes}
      aria-pressed={active}
    >
      {children}
      {count != null && <span className="ds-chip__count">{count}</span>}
    </button>
  );
}
