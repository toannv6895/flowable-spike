import { describe, expect, it } from 'vitest';
import {
  resolveActiveTabKey, tabBadge, tabErrorCount, tabFieldNames, tabKey,
  tabPermitted,
} from './tabs';
import type { FormTab } from './schema';

const tab = (patch: Partial<FormTab>): FormTab => ({
  label: 'T', components: [], ...patch,
});

describe('tab container doanh nghiệp', () => {
  it('khóa ổn định từ key khai báo, thiếu thì theo thứ tự', () => {
    expect(tabKey(tab({ key: 'hoa-don' }), 2)).toBe('hoa-don');
    expect(tabKey(tab({}), 1)).toBe('tab-2');
    expect(tabKey(tab({ key: '  ' }), 0)).toBe('tab-1');
  });

  it('permissionGroups ẩn tab với user ngoài nhóm', () => {
    expect(tabPermitted(tab({}), [])).toBe(true);
    expect(tabPermitted(tab({ permissionGroups: ['ke-toan'] }), ['ke-toan'])).toBe(true);
    expect(tabPermitted(tab({ permissionGroups: ['ke-toan'] }), ['sales'])).toBe(false);
  });

  it('badge từ biến mảng/số/chuỗi, badgeText tĩnh ưu tiên', () => {
    expect(tabBadge(tab({ badgeVariable: 'items' }), { items: [1, 2, 3] })).toBe('3');
    expect(tabBadge(tab({ badgeVariable: 'n' }), { n: 0 })).toBeUndefined();
    expect(tabBadge(tab({ badgeVariable: 'n' }), { n: 5 })).toBe('5');
    expect(tabBadge(tab({ badgeText: 'Mới', badgeVariable: 'n' }), { n: 5 })).toBe('Mới');
    expect(tabBadge(tab({}), {})).toBeUndefined();
  });

  it('đếm lỗi validation theo tab kể cả container lồng và subform', () => {
    const t = tab({
      components: [
        { id: 'a', type: 'text', label: 'A', variable: 'name' },
        {
          id: 'p', type: 'panel', label: 'P',
          components: [{ id: 'b', type: 'subform', label: 'B', variable: 'lines' }],
        },
      ],
    });
    expect(tabFieldNames(t.components)).toEqual(['name', 'lines']);
    expect(tabErrorCount(t, [
      { name: 'name', errors: ['bắt buộc'] },
      { name: 'lines.0.qty', errors: ['sai', 'thiếu'] },
      { name: 'other', errors: ['x'] },
    ])).toBe(3);
  });

  it('tab mặc định: biến active > defaultTabKey > tab đầu bật', () => {
    const tabs = [
      { key: 'a', disabled: true }, { key: 'b' }, { key: 'c' },
    ];
    expect(resolveActiveTabKey(tabs, 'c', 'b')).toBe('c');
    expect(resolveActiveTabKey(tabs, 'khong-co', 'c')).toBe('c');
    expect(resolveActiveTabKey(tabs, undefined, undefined)).toBe('b');
    expect(resolveActiveTabKey([], undefined, undefined)).toBeUndefined();
  });
});
