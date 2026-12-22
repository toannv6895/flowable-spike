import { useSyncExternalStore } from 'react';
import dayjs from 'dayjs';
import 'dayjs/locale/vi';
import 'dayjs/locale/en';
import { messages } from './messages';

export type AppLocale = 'vi' | 'en';

export const LOCALE_STORAGE_KEY = 'orchestrate-locale';

const INTL_LOCALE: Record<AppLocale, string> = { vi: 'vi-VN', en: 'en-US' };

function loadLocale(): AppLocale {
  try {
    const saved = localStorage.getItem(LOCALE_STORAGE_KEY);
    if (saved === 'vi' || saved === 'en') return saved;
  } catch {
    // storage unavailable: fall through to default
  }
  return 'vi';
}

let current: AppLocale = loadLocale();
dayjs.locale(current);
const listeners = new Set<() => void>();

/** html lang must follow the UI locale (wave1b QA-2 regression):
 * a stale lang="vi" under EN makes screen readers pronounce the
 * page with the wrong language. */
function syncDocumentLang(locale: AppLocale): void {
  if (typeof document !== 'undefined') {
    document.documentElement.lang = locale;
  }
}
syncDocumentLang(current);

export function getLocale(): AppLocale {
  return current;
}

export function setLocale(locale: AppLocale): void {
  // Giá trị lạ (vd 'EN' hoa, '' từ select bị set ngoài) không được
  // làm current trỏ vào bảng messages không tồn tại -> trắng app
  // với pageerror đọc key trên undefined (ui-1).
  if (locale !== 'vi' && locale !== 'en') return;
  if (locale === current) return;
  current = locale;
  dayjs.locale(locale);
  syncDocumentLang(locale);
  try {
    localStorage.setItem(LOCALE_STORAGE_KEY, locale);
  } catch {
    // storage unavailable: locale still applies for this session
  }
  listeners.forEach((listener) => listener());
}

/** Đăng ký nghe đổi locale (toast cũ phải tắt theo ngôn ngữ cũ). */
export function subscribeLocale(listener: () => void): () => void {
  return subscribe(listener);
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

/** Locale hiện tại; component dùng hook này re-render khi đổi VI/EN. */
export function useLocale(): AppLocale {
  return useSyncExternalStore(subscribe, getLocale, getLocale);
}

export type MessageKey = keyof typeof messages.en;

/**
 * Tra dictionary tập trung theo key `module.tenKey`.
 * Thiếu key ở locale hiện tại -> fallback EN -> chính key (test coverage
 * chặn thiếu key trong dictionary; fallback chỉ là lưới an toàn runtime).
 * Tham số thay vào `{0}`, `{1}`, … theo thứ tự.
 */
export function t(key: MessageKey, params?: readonly unknown[]): string {
  const table = (messages[current] ?? messages.en) as Record<string, string>;
  const fallback = messages.en as Record<string, string>;
  const template = table[key] ?? fallback[key] ?? key;
  if (!params?.length) return template;
  return template.replace(/\{(\d+)\}/g, (match, index: string) => {
    const value = params[Number(index)];
    return value === undefined ? match : String(value);
  });
}

export function intlLocale(locale: AppLocale = current): string {
  return INTL_LOCALE[locale];
}

/**
 * Server timestamps without an offset are UTC (engine/DB clock);
 * `new Date('2026-12-20T18:22:54')` would read them as browser-local
 * and show a case started 01:22 in Vietnam as 18:22 the day before.
 * Parse naive ISO date-times as UTC, then render in the user's zone:
 * Asia/Ho_Chi_Minh for the VI locale, browser zone otherwise.
 */
export function parseServerDate(
  value: Date | string | number,
): Date {
  if (value instanceof Date) return value;
  if (typeof value === 'string'
    && /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2}(\.\d+)?)?$/.test(value)) {
    return new Date(`${value}Z`);
  }
  return new Date(value);
}

function withZone(
  options?: Intl.DateTimeFormatOptions,
): Intl.DateTimeFormatOptions {
  return {
    timeZone: current === 'vi' ? 'Asia/Ho_Chi_Minh' : undefined,
    ...options,
  };
}

export function formatDateTime(
  value: Date | string | number,
  options?: Intl.DateTimeFormatOptions,
): string {
  const date = parseServerDate(value);
  if (Number.isNaN(date.getTime())) return String(value);
  return date.toLocaleString(intlLocale(), withZone(options));
}

export function formatDate(
  value: Date | string | number,
  options?: Intl.DateTimeFormatOptions,
): string {
  const date = parseServerDate(value);
  if (Number.isNaN(date.getTime())) return String(value);
  return date.toLocaleDateString(intlLocale(), withZone(options));
}

export function formatTime(
  value: Date | string | number,
  options?: Intl.DateTimeFormatOptions,
): string {
  const date = parseServerDate(value);
  if (Number.isNaN(date.getTime())) return String(value);
  return date.toLocaleTimeString(intlLocale(), withZone(options));
}

export function formatNumber(
  value: number,
  options?: Intl.NumberFormatOptions,
): string {
  return new Intl.NumberFormat(intlLocale(), options).format(value);
}
