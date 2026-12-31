import { describe, expect, it } from 'vitest';
import {
  applyMask, buildTreeFromRows, compareDecimal, extractMaskRaw,
  flattenTreeValues, formatCurrencyDisplay, isMaskComplete,
  maskedDisplayValue, maskedStoredValue, normalizeDateRange,
  normalizeDecimal, normalizeTags, staticTreeNodes, treeLeafValues,
  validateCurrencyValue, validateDateRangeValue, validateTreeSelection,
} from './p0Elements';
import { createComponent, PALETTE, paletteFor } from './builder';
import { validateValue } from './validation';
import { FormComponent } from './schema';

describe('p0 masked', () => {
  it('apply/extract/complete với mask số + chữ', () => {
    expect(applyMask('123456789012', '0000 0000 0000'))
      .toBe('1234 5678 9012');
    expect(extractMaskRaw('12ab-34', '00-AA-00')).toBe('12ab34');
    expect(extractMaskRaw('abcd', '0000')).toBe('');
    expect(isMaskComplete('1234 5678', '0000 0000')).toBe(true);
    expect(isMaskComplete('123', '0000')).toBe(false);
  });
  it('storeRaw mặc định lưu thô, hiển thị chèn literal', () => {
    const config = { mask: '000-000' };
    expect(maskedStoredValue('123-456', config)).toBe('123456');
    expect(maskedDisplayValue('123456', config)).toBe('123-456');
    expect(maskedStoredValue('123-456', { ...config, storeRaw: false }))
      .toBe('123-456');
  });
});

describe('p0 currency', () => {
  it('decimal string chuẩn hoá + so sánh chính xác', () => {
    expect(normalizeDecimal('001234.5', 2)).toBe('1234.50');
    expect(normalizeDecimal('-0.00', 2)).toBe('0.00');
    expect(normalizeDecimal('1.234,56', 2)).toBeNull();
    expect(normalizeDecimal('0.005', 2)).toBeNull();
    expect(normalizeDecimal('1.239', 2)).toBeNull();
    expect(normalizeDecimal('1.500', 2)).toBe('1.50');
    expect(compareDecimal('999999999999999999.99', '1000000000000000000'))
      .toBe(-1);
    expect(compareDecimal('1.10', '1.1')).toBe(0);
  });
  it('validate scale/âm/min/max', () => {
    expect(validateCurrencyValue('100.123', { code: 'USD' })).toBe('scale');
    expect(validateCurrencyValue('-5', { code: 'VND' })).toBe('negative');
    expect(validateCurrencyValue('-5',
      { code: 'VND', allowNegative: true })).toBeNull();
    expect(validateCurrencyValue('50', { code: 'VND', min: '100' }))
      .toBe('min');
    expect(validateCurrencyValue('1500000', { code: 'VND' })).toBeNull();
    expect(validateCurrencyValue('abc', { code: 'VND' })).toBe('format');
  });
  it('hiển thị theo locale có mã tiền', () => {
    expect(formatCurrencyDisplay('1500000', { code: 'VND' }, 'vi'))
      .toContain('1.500.000');
    expect(formatCurrencyDisplay('1234.5', { code: 'USD' }, 'en'))
      .toContain('1,234.50');
  });
});

describe('p0 dateRange', () => {
  it('chuẩn hoá + validate thứ tự/maxDays/rỗng cuối', () => {
    expect(normalizeDateRange(['2026-12-01', '2026-12-31']))
      .toEqual({ from: '2026-12-01', to: '2026-12-31' });
    expect(validateDateRangeValue(
      { from: '2026-12-31', to: '2026-12-01' }, {})).toBe('order');
    expect(validateDateRangeValue(
      { from: '2026-12-01', to: '2026-12-31' }, { maxDays: 7 }))
      .toBe('maxDays');
    expect(validateDateRangeValue(
      { from: '2026-12-01', to: '' }, {})).toBe('emptyEnd');
    expect(validateDateRangeValue(
      { from: '2026-12-01', to: '' }, { allowEmptyEnd: true })).toBeNull();
    expect(validateDateRangeValue(
      { from: '2026-12-01', to: '2026-12-31' }, {})).toBeNull();
  });
});

describe('p0 tagbox/treeSelect', () => {
  it('normalizeTags bỏ trùng/rỗng, trần số', () => {
    expect(normalizeTags([' a ', 'a', '', 'b'], { maxTags: 5 }))
      .toEqual(['a', 'b']);
    expect(normalizeTags(['a', 'b', 'c'], { maxTags: 2 }))
      .toEqual(['a', 'b']);
  });
  it('dựng cây từ dòng phẳng, mồ côi thành gốc, cắt vòng', () => {
    const tree = buildTreeFromRows([
      { label: 'Hà Nội', value: 'hn', raw: { parentId: 'vn' } },
      { label: 'Việt Nam', value: 'vn', raw: {} },
      { label: 'Ba Đình', value: 'bd', raw: { parentId: 'hn' } },
      { label: 'Mồ côi', value: 'orphan', raw: { parentId: 'missing' } },
      { label: 'Vòng A', value: 'a', raw: { parentId: 'b' } },
      { label: 'Vòng B', value: 'b', raw: { parentId: 'a' } },
    ], {});
    expect(flattenTreeValues(tree).sort())
      .toEqual(['a', 'b', 'bd', 'hn', 'orphan', 'vn']);
    expect(treeLeafValues(tree)).toContain('bd');
    expect(validateTreeSelection('bd', tree, { onlyLeaf: true })).toBe(true);
    expect(validateTreeSelection('hn', tree, { onlyLeaf: true })).toBe(false);
    expect(validateTreeSelection(['hn', 'bd'], tree, {})).toBe(false);
    expect(validateTreeSelection(['hn', 'bd'], tree, { multiple: true }))
      .toBe(true);
  });
  it('cây tĩnh theo locale', () => {
    const nodes = staticTreeNodes([
      { label: { vi: 'Nhóm', en: 'Group' }, value: 'g', children: [
        { label: { vi: 'Mục', en: 'Item' }, value: 'i' },
      ] },
    ], 'vi');
    expect(nodes[0].title).toBe('Nhóm');
    expect(nodes[0].children?.[0].title).toBe('Mục');
  });
});

describe('p0 builder + validation', () => {
  it('palette có 6 element, createComponent có mặc định', () => {
    const types = PALETTE.map((item) => item.type);
    for (const type of ['lookup', 'tagbox', 'treeSelect', 'masked',
      'currency', 'dateRange']) {
      expect(types).toContain(type);
      expect(paletteFor('form').map((i) => i.type)).toContain(type);
    }
    expect(createComponent('lookup', []).datasource)
      .toMatchObject({ type: 'static' });
    expect(createComponent('masked', []).masked?.mask).toBeTruthy();
    expect(createComponent('currency', []).currency?.code).toBe('VND');
    expect(createComponent('treeSelect', []).treeSelect?.treeOptions?.length)
      .toBeGreaterThan(0);
  });
  it('validateValue bắt mask chưa đủ / tiền sai / khoảng ngày ngược', () => {
    const masked: FormComponent = {
      id: 'm', type: 'masked', label: 'Mã', variable: 'code',
      masked: { mask: '0000' },
    };
    expect(validateValue(masked, '12', {}, 'vi').length).toBeGreaterThan(0);
    expect(validateValue(masked, '1234', {}, 'vi')).toEqual([]);
    const currency: FormComponent = {
      id: 'c', type: 'currency', label: 'Tiền', variable: 'amount',
      currency: { code: 'VND' },
    };
    expect(validateValue(currency, '-1', {}, 'vi').length)
      .toBeGreaterThan(0);
    const range: FormComponent = {
      id: 'd', type: 'dateRange', label: 'Khoảng', variable: 'range',
      dateRange: {}, required: true,
    };
    expect(validateValue(range,
      { from: '2026-12-31', to: '2026-12-01' }, {}, 'vi').length)
      .toBeGreaterThan(0);
    expect(validateValue(range, undefined, {}, 'vi').length)
      .toBeGreaterThan(0);
  });
});
