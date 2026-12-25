import { createElement, type ReactNode } from 'react';

/** Cấp heading ngữ nghĩa (screen reader), độc lập cỡ chữ nhìn thấy. */
export type HeadingLevel = 1 | 2 | 3 | 4 | 5 | 6;
export type HeadingSize = 'sm' | 'md' | 'lg' | 'xl';

export interface HeadingProps {
  /** Cấp ngữ nghĩa thật h1-h6; không dùng rich text giả heading. */
  level?: HeadingLevel;
  /** Cỡ chữ; vắng mặt suy từ level, khai rõ để tách nghĩa khỏi hình. */
  size?: HeadingSize;
  /** Tên cho screen reader khi chữ nhìn thấy chưa đủ nghĩa. */
  accessibilityText?: string;
  id?: string;
  className?: string;
  children: ReactNode;
}

const SIZE_BY_LEVEL: Record<HeadingLevel, HeadingSize> = {
  1: 'xl', 2: 'lg', 3: 'lg', 4: 'md', 5: 'md', 6: 'sm',
};

/** Chuẩn hóa cấp heading từ definition lạ về 1-6 (fallback cấp 4,
 *  đúng mặc định heading hiện tại của runtime). */
export function normalizeHeadingLevel(value: unknown): HeadingLevel {
  const level = typeof value === 'number' ? Math.round(value) : NaN;
  return level >= 1 && level <= 6 ? (level as HeadingLevel) : 4;
}

export function Heading({
  level = 2,
  size,
  accessibilityText,
  id,
  className,
  children,
}: HeadingProps) {
  const classes = [
    'ds-heading',
    `ds-heading--${size ?? SIZE_BY_LEVEL[level]}`,
    className,
  ].filter(Boolean).join(' ');
  return createElement(
    `h${level}`,
    { id, className: classes, 'aria-label': accessibilityText },
    children,
  );
}
