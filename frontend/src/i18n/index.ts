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

export function getLocale(): AppLocale {
  return current;
}

export function setLocale(locale: AppLocale): void {
  if (locale === current) return;
  current = locale;
  dayjs.locale(locale);
  try {
    localStorage.setItem(LOCALE_STORAGE_KEY, locale);
  } catch {
    // storage unavailable: locale still applies for this session
  }
  listeners.forEach((listener) => listener());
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
  const table = messages[current] as Record<string, string>;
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

export function formatDateTime(
  value: Date | string | number,
  options?: Intl.DateTimeFormatOptions,
): string {
  const date = value instanceof Date ? value : new Date(value);
  if (Number.isNaN(date.getTime())) return String(value);
  return date.toLocaleString(intlLocale(), options);
}

export function formatDate(
  value: Date | string | number,
  options?: Intl.DateTimeFormatOptions,
): string {
  const date = value instanceof Date ? value : new Date(value);
  if (Number.isNaN(date.getTime())) return String(value);
  return date.toLocaleDateString(intlLocale(), options);
}

export function formatTime(
  value: Date | string | number,
  options?: Intl.DateTimeFormatOptions,
): string {
  const date = value instanceof Date ? value : new Date(value);
  if (Number.isNaN(date.getTime())) return String(value);
  return date.toLocaleTimeString(intlLocale(), options);
}

export function formatNumber(
  value: number,
  options?: Intl.NumberFormatOptions,
): string {
  return new Intl.NumberFormat(intlLocale(), options).format(value);
}
