import { describe, expect, it } from 'vitest';
import { nextAutoSelection } from './workSelectionLogic';

const items = [{ id: 'a' }, { id: 'b' }];
const keyOf = (item: { id: string }) => item.id;

describe('nextAutoSelection', () => {
  it('chọn mục đầu tiên khi chưa có lựa chọn', () => {
    expect(nextAutoSelection(items, null, keyOf)).toEqual({ id: 'a' });
  });

  it('giữ lựa chọn còn trong danh sách khi filter/search/sort đổi', () => {
    expect(nextAutoSelection(items, 'b', keyOf)).toBeUndefined();
  });

  it('chọn mục đầu mới khi lựa chọn cũ không còn trong danh sách', () => {
    expect(nextAutoSelection(items, 'gone', keyOf)).toEqual({ id: 'a' });
  });

  it('forceFirst khi vừa vào section chọn lại mục đầu tiên', () => {
    expect(nextAutoSelection(items, 'b', keyOf, { forceFirst: true }))
      .toEqual({ id: 'a' });
  });

  it('không tự chọn lại sau khi user chủ động đóng detail', () => {
    expect(nextAutoSelection(items, null, keyOf, { suppressed: true }))
      .toBeUndefined();
  });

  it('danh sách rỗng xoá lựa chọn để hiện empty state', () => {
    expect(nextAutoSelection([], 'a', keyOf)).toBeNull();
  });
});

import { workDetailEmptyVariant } from './workSelectionLogic';

describe('workDetailEmptyVariant', () => {
  it('search rỗng: panel chi tiết yên tĩnh, empty state duy nhất ở cột list', () => {
    expect(workDetailEmptyVariant({
      hasError: false, listEmpty: true, listSearch: 'army-zzz',
    })).toBe('search');
  });

  it('lỗi tải + list rỗng thắng search: hiện lỗi + thử lại', () => {
    expect(workDetailEmptyVariant({
      hasError: true, listEmpty: true, listSearch: 'army-zzz',
    })).toBe('error');
  });

  it('search có kết quả nhưng chưa chọn: gợi ý chọn mục', () => {
    expect(workDetailEmptyVariant({
      hasError: false, listEmpty: false, listSearch: 'loan',
    })).toBe('select');
  });

  it('không search, list rỗng: gợi ý chọn mục như cũ', () => {
    expect(workDetailEmptyVariant({
      hasError: false, listEmpty: true, listSearch: '',
    })).toBe('select');
  });
});
