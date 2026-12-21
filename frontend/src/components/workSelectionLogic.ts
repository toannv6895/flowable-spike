// Quyết định tự chọn mục đầu tiên cho cột danh sách Work/Tasks.
// Trả về undefined = giữ nguyên lựa chọn hiện tại; null = danh sách
// rỗng nên xoá lựa chọn; còn lại là mục cần chọn.
export function nextAutoSelection<T>(
  items: readonly T[],
  selectedKey: string | null,
  keyOf: (item: T) => string,
  options: { forceFirst?: boolean; suppressed?: boolean } = {},
): T | null | undefined {
  if (items.length === 0) return null;
  if (options.suppressed) return undefined;
  if (!options.forceFirst && selectedKey
      && items.some((item) => keyOf(item) === selectedKey)) {
    return undefined;
  }
  return items[0];
}

// Biến thể placeholder của panel chi tiết khi chưa chọn mục nào.
// Tìm kiếm không có kết quả: cột danh sách (cạnh ô tìm kiếm) là nơi
// duy nhất hiện empty state + hành động xoá tìm kiếm; panel chi tiết
// chỉ giữ placeholder yên tĩnh, không lặp lại thông điệp/hành động
// (sổ tay §5.3: không trùng lối vào trên cùng màn hình).
export type WorkDetailEmptyVariant = 'error' | 'search' | 'select';

export function workDetailEmptyVariant(options: {
  hasError: boolean;
  listEmpty: boolean;
  listSearch: string;
}): WorkDetailEmptyVariant {
  if (options.hasError && options.listEmpty) return 'error';
  if (options.listSearch && options.listEmpty) return 'search';
  return 'select';
}
