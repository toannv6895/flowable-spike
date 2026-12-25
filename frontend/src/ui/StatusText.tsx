import type { ReactNode } from 'react';

/** Tone trạng thái ngữ nghĩa; màu không bao giờ là tín hiệu duy nhất. */
export type StatusTone = 'info' | 'success' | 'warning' | 'danger' | 'neutral';

export interface StatusTextProps {
  tone?: StatusTone;
  /** Chữ screen-reader nêu tone (vd "Cảnh báo"/"Warning", qua i18n)
   *  khi nội dung nhìn thấy chưa tự nói rõ mức độ. */
  toneLabel?: string;
  className?: string;
  children: ReactNode;
}

const ICON_PATHS: Record<StatusTone, ReactNode> = {
  info: (
    <>
      <circle cx="12" cy="12" r="9" />
      <path d="M12 11v5" />
      <circle cx="12" cy="8" r="0.6" fill="currentColor" />
    </>
  ),
  success: (
    <>
      <circle cx="12" cy="12" r="9" />
      <path d="m8.5 12.2 2.4 2.4 4.6-5" />
    </>
  ),
  warning: (
    <>
      <path d="M12 4 2.8 20h18.4L12 4z" />
      <path d="M12 10v4.4" />
      <circle cx="12" cy="17.2" r="0.6" fill="currentColor" />
    </>
  ),
  danger: (
    <>
      <circle cx="12" cy="12" r="9" />
      <path d="m9 9 6 6M15 9l-6 6" />
    </>
  ),
  neutral: <circle cx="12" cy="12" r="4" />,
};

/**
 * Trạng thái kèm icon hình dạng riêng theo tone + chữ: phân biệt
 * được cả khi không nhìn màu (WCAG 1.4.1), không chỉ đổi màu Tag.
 */
export function StatusText({
  tone = 'info',
  toneLabel,
  className,
  children,
}: StatusTextProps) {
  const classes = ['ds-status', `ds-status--${tone}`, className]
    .filter(Boolean)
    .join(' ');
  return (
    <span className={classes} data-status-tone={tone}>
      <svg
        className="ds-status__icon"
        width="14" height="14" viewBox="0 0 24 24" fill="none"
        stroke="currentColor" strokeWidth="2" strokeLinecap="round"
        strokeLinejoin="round" aria-hidden="true" focusable="false"
      >
        {ICON_PATHS[tone]}
      </svg>
      {toneLabel ? <span className="sr-only">{`${toneLabel}: `}</span> : null}
      <span>{children}</span>
    </span>
  );
}
