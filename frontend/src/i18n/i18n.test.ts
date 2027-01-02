import { afterEach, describe, expect, it } from 'vitest';
import { messages } from './messages';
import {
  formatDate, formatDateTime, formatNumber, getLocale, setLocale, t,
} from './index';

afterEach(() => setLocale('vi'));

describe('i18n dictionary', () => {
  it('vi và en có cùng tập key, không key rỗng', () => {
    const viKeys = Object.keys(messages.vi).sort();
    const enKeys = Object.keys(messages.en).sort();
    expect(viKeys).toEqual(enKeys);
    expect(viKeys.length).toBeGreaterThan(1500);
    for (const key of viKeys) {
      expect(messages.vi[key as keyof typeof messages.vi].trim(), key)
        .not.toBe('');
      expect(messages.en[key as keyof typeof messages.en].trim(), key)
        .not.toBe('');
    }
  });

  it('key theo module và placeholder {n} khớp hai ngôn ngữ', () => {
    for (const key of Object.keys(messages.vi)) {
      // R109: key lồng một cấp hợp lệ cho nhãn động
      // (reportDesigner.systemField.<field>); vẫn cấm key trần.
      expect(key, key).toMatch(/^[a-z][A-Za-z]*(\.[a-zA-Z0-9_]+)+$/);
      const placeholders = (text: string) =>
        [...text.matchAll(/\{(\d+)\}/g)].map((m) => m[1]).sort();
      expect(
        placeholders(messages.vi[key as keyof typeof messages.vi]),
        key,
      ).toEqual(placeholders(messages.en[key as keyof typeof messages.en]));
    }
  });

  it('cùng element cùng nhãn: việc người Lifecycle/Diagram, Tìm nhanh VI', () => {
    // Lifecycle panel dùng common.humanTask, Diagram/palette dùng
    // cmmn.humanTask: hai key phải cho cùng một nhãn ở cả hai locale.
    expect(messages.vi['cmmn.humanTask'])
      .toBe(messages.vi['common.humanTask']);
    expect(messages.en['cmmn.humanTask'])
      .toBe(messages.en['common.humanTask']);
    expect(messages.vi['design.workspaceApplicationModelDocument'])
      .toBe('Không gian làm việc, ứng dụng, mô hình, tài liệu…');
  });

  it('thuật ngữ chốt VI: Case/Form/Page/Dashboard không còn trong chuỗi hiển thị', () => {
    // Chốt Toàn 2026-12-22: Case=Hồ sơ, Form=Biểu mẫu,
    // Page=Trang, Dashboard=Tổng quan. Miễn trừ kỹ thuật:
    // tên phần tử XML cmmn:Case và enum case-instances.
    const exempt = new Set([
      'cmmn.xMLHasNoCmmnCaseCasePlanModel',
      'formBuilder.caseInstances',
    ]);
    const banned = /\b(case|form|page|dashboard|paused)\b/i;
    const rawField = /\b(definitionKey|businessKey|userId)\b/;
    for (const [key, value] of Object.entries(messages.vi)) {
      if (exempt.has(key)) continue;
      expect(value, key).not.toMatch(banned);
      expect(value, key).not.toMatch(rawField);
    }
    expect(messages.vi['work.stages']).toBe('Giai đoạn');
    expect(messages.vi['work.businessKey']).toBe('Mã nghiệp vụ');
  });

  it('t() theo locale, thay tham số, fallback key lạ', () => {
    setLocale('vi');
    expect(t('common.refresh')).toBe('Tải lại');
    setLocale('en');
    expect(getLocale()).toBe('en');
    expect(t('common.refresh')).toBe('Refresh');
    expect(t('common.savedV', ['loan', 3])).toContain('3');
    // Key không tồn tại: fallback chính key, không throw.
    expect(t('common.khongTonTai' as never)).toBe('common.khongTonTai');
  });

  it('locale lạ không làm trắng app (ui-1)', () => {
    setLocale('vi');
    setLocale('EN' as never);
    expect(getLocale()).toBe('vi');
    setLocale('' as never);
    expect(getLocale()).toBe('vi');
    expect(t('app.orchestrateStudio')).toBe('Orchestrate Studio');
    setLocale('en');
    expect(t('app.orchestrateStudio')).toBe('Orchestrate Studio');
  });

  it('lưu lựa chọn locale', () => {
    const store = new Map<string, string>();
    const original = globalThis.localStorage;
    Object.defineProperty(globalThis, 'localStorage', {
      configurable: true,
      value: {
        getItem: (k: string) => store.get(k) ?? null,
        setItem: (k: string, v: string) => store.set(k, v),
      },
    });
    try {
      setLocale('en');
      expect(store.get('orchestrate-locale')).toBe('en');
    } finally {
      Object.defineProperty(globalThis, 'localStorage', {
        configurable: true, value: original,
      });
    }
  });

  it('html lang đồng bộ locale (regression QA-2 wave1b)', () => {
    const original = globalThis.document;
    const documentElement = { lang: 'vi' };
    Object.defineProperty(globalThis, 'document', {
      configurable: true,
      value: { documentElement },
    });
    try {
      setLocale('en');
      expect(documentElement.lang).toBe('en');
      setLocale('vi');
      expect(documentElement.lang).toBe('vi');
    } finally {
      Object.defineProperty(globalThis, 'document', {
        configurable: true, value: original,
      });
    }
  });

  it('ngày/số theo locale', () => {
    const date = new Date(2026, 11, 19, 13, 5);
    setLocale('vi');
    expect(formatDate(date)).toContain('19/12/2026');
    expect(formatNumber(1234567.5)).toContain('1.234.567');
    setLocale('en');
    expect(formatDate(date)).toContain('12/19/2026');
    expect(formatNumber(1234567.5)).toContain('1,234,567');
    expect(formatDateTime('khong-phai-ngay')).toBe('khong-phai-ngay');
  });
});
