/**
 * P1-5b kéo-thả tự nhiên: điểm chèn gần nhất theo hình học con trỏ
 * trong lưới flex-wrap 12 cột. Thuần hình học, không dependency.
 * Dùng khi con trỏ ở nền danh sách (khe giữa element, cột trống
 * cạnh element span<12, giấy trống phía dưới) thay vì âm thầm
 * append cuối danh sách.
 */
export interface ItemRect {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

export function nearestInsertionIndex(
  rects: ItemRect[],
  x: number,
  y: number,
): number {
  for (let index = 0; index < rects.length; index += 1) {
    const rect = rects[index];
    // Con trỏ ở trên hàng của element này (kể cả khe giữa hai hàng)
    // thì chèn trước element đầu tiên của hàng đó.
    if (y < rect.top) return index;
    // Cùng hàng: nửa trái chèn trước, nửa phải đi tiếp.
    if (y <= rect.bottom && x < (rect.left + rect.right) / 2) return index;
  }
  return rects.length;
}
