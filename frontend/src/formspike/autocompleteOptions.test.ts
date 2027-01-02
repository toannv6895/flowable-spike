import { describe, expect, it } from 'vitest';
import {
  fillWithoutSelf, matchAutocompleteText, withSelectedOptions,
} from './autocompleteOptions';

describe('R124 autocomplete value/label/fill', () => {
  it('giữ label tên khi options bị search-filter cắt mất dòng đã chọn', () => {
    const options = [{ label: 'Giấy in A4', value: 'Giấy in A4' }];
    const merged = withSelectedOptions(options, 'Mực in màu',
      () => 'Mực in màu');
    expect(merged[0]).toEqual(
      { label: 'Mực in màu', value: 'Mực in màu' });
    expect(merged).toHaveLength(2);
  });

  it('value=mã, label hint từ sibling tên (fill ngược)', () => {
    const merged = withSelectedOptions([], 'SP-001',
      () => 'Mực in màu');
    expect(merged).toEqual([{ label: 'Mực in màu', value: 'SP-001' }]);
  });

  it('không ghép trùng khi option đã có, giữ nguyên mảng', () => {
    const options = [{ label: 'A', value: 'a' }];
    expect(withSelectedOptions(options, 'a')).toBe(options);
    expect(withSelectedOptions(options, '')).toBe(options);
    expect(withSelectedOptions(options, undefined)).toBe(options);
  });

  it('fill mapping không ghi đè biến của chính cột autocomplete', () => {
    expect(fillWithoutSelf(
      { productName: 'productName', productCode: 'productCode' },
      'productName')).toEqual({ productCode: 'productCode' });
    expect(fillWithoutSelf({ unit: 'unit' }, 'productName'))
      .toEqual({ unit: 'unit' });
    expect(fillWithoutSelf(undefined, 'productName')).toBeUndefined();
  });

  it('matchMode prefix/startsWith/endsWith/exact/contains', () => {
    expect(matchAutocompleteText('Giấy in A4', 'giấy', 'prefix')).toBe(true);
    expect(matchAutocompleteText('Giấy in A4', 'in', 'prefix')).toBe(false);
    expect(matchAutocompleteText('Giấy in A4', 'in', 'contains')).toBe(true);
    expect(matchAutocompleteText('Giấy in A4', 'in', undefined)).toBe(true);
    expect(matchAutocompleteText('Giấy in A4', 'A4', 'endsWith')).toBe(true);
    expect(matchAutocompleteText('Giấy in A4', 'giấy in a4', 'exact'))
      .toBe(true);
    expect(matchAutocompleteText('Giấy in A4', 'Giấy', 'exact')).toBe(false);
    expect(matchAutocompleteText('SP-001', 'sp-', 'startsWith')).toBe(true);
  });
});

describe('R125 popup placement/width', () => {
  it('auto neo trái, tràn phải lật Right, tràn dưới lật top', async () => {
    const { resolvePopupPlacement, resolvePopupWidth } =
      await import('./autocompleteOptions');
    const vp = { width: 1440, height: 900 };
    expect(resolvePopupPlacement('auto',
      { left: 100, right: 300, top: 100, bottom: 140 }, 590, vp))
      .toBe('bottomLeft');
    expect(resolvePopupPlacement('auto',
      { left: 1100, right: 1300, top: 100, bottom: 140 }, 590, vp))
      .toBe('bottomRight');
    expect(resolvePopupPlacement('auto',
      { left: 100, right: 300, top: 700, bottom: 740 }, 590, vp))
      .toBe('topLeft');
    expect(resolvePopupPlacement('bottomRight',
      { left: 100, right: 300, top: 100, bottom: 140 }, 590, vp))
      .toBe('bottomRight');
    expect(resolvePopupWidth(undefined, 590, 1440)).toBe(590);
    expect(resolvePopupWidth(900, 590, 800)).toBe(784);
    expect(resolvePopupWidth(420, 590, 1440)).toBe(420);
  });
});
