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
