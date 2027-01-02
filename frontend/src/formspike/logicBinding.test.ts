import { describe, expect, it } from 'vitest';
import {
  bindingFieldOptions, buildLogicGroup, localizedMessage,
  moveLogicRow, parseLogicGroup, VALIDATOR_PRESETS,
  withLocalizedMessage,
} from './logicBinding';

describe('R56 logic builder', () => {
  it('round-trip nhóm AND nhiều hàng gồm gte/in/empty', () => {
    const group = { joiner: 'and' as const, rows: [
      { variable: 'amount', op: 'gte' as const, value: '1000000' },
      { variable: 'status', op: 'in' as const, value: 'new, pending' },
      { variable: 'note', op: 'notEmpty' as const, value: '' },
    ] };
    const built = buildLogicGroup(group);
    expect(built).toEqual({ op: 'and', conditions: [
      { op: 'gte', variable: 'amount', value: 1000000 },
      { op: 'in', variable: 'status', values: ['new', 'pending'] },
      { op: 'notEmpty', variable: 'note' },
    ] });
    expect(parseLogicGroup(built)).toEqual(group);
  });

  it('một hàng không bọc and/or, hàng trống bị bỏ, rỗng -> undefined', () => {
    expect(buildLogicGroup({ joiner: 'or', rows: [
      { variable: 'hasDebt', op: 'eq', value: 'true' },
      { variable: ' ', op: 'eq', value: 'x' },
    ] })).toEqual({ op: 'eq', variable: 'hasDebt', value: true });
    expect(buildLogicGroup({ joiner: 'and', rows: [] })).toBeUndefined();
  });

  it('điều kiện phức tạp/lồng sâu/chuỗi -> null giữ nguyên', () => {
    expect(parseLogicGroup('amount > 1')).toBeNull();
    expect(parseLogicGroup({ op: 'not',
      condition: { op: 'eq', variable: 'a', value: 1 } })).toBeNull();
    expect(parseLogicGroup({ op: 'and', conditions: [
      { op: 'or', conditions: [
        { op: 'eq', variable: 'a', value: 1 }] },
    ] })).toBeNull();
  });

  it('kéo sắp xếp hàng logic', () => {
    expect(moveLogicRow(['a', 'b', 'c'], 2, 0)).toEqual(['c', 'a', 'b']);
    expect(moveLogicRow(['a'], 0, 5)).toEqual(['a']);
  });
});

describe('R56 binding picker + validator', () => {
  it('gợi ý trường gồm trường thường, biến form, giá trị hiện tại', () => {
    const options = bindingFieldOptions('customField', ['amount']);
    expect(options).toContain('name');
    expect(options).toContain('amount');
    expect(options).toContain('customField');
    expect(new Set(options).size).toBe(options.length);
  });

  it('preset validator có message VI/EN và biểu thức đọc value', () => {
    for (const preset of VALIDATOR_PRESETS) {
      expect(preset.condition).toContain('value');
      expect(preset.message).toMatchObject({
        vi: expect.any(String), en: expect.any(String) });
    }
  });

  it('message đa ngôn ngữ sửa độc lập, xoá hết -> undefined', () => {
    let message = withLocalizedMessage(undefined, 'vi', 'Sai định dạng');
    message = withLocalizedMessage(message, 'en', 'Invalid format');
    expect(localizedMessage(message, 'vi')).toBe('Sai định dạng');
    expect(localizedMessage(message, 'en')).toBe('Invalid format');
    message = withLocalizedMessage(message, 'vi', '');
    expect(localizedMessage(message, 'en')).toBe('Invalid format');
    expect(withLocalizedMessage(message, 'en', '')).toBeUndefined();
    // Message chuỗi cũ coi là VI, thêm EN không mất VI.
    expect(withLocalizedMessage('Cũ', 'en', 'Old'))
      .toEqual({ vi: 'Cũ', en: 'Old' });
  });
});
