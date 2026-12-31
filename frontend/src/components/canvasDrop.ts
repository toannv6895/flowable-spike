// Điểm chèn gần nhất trong flow lưới 12 cột (P1-C canvas DnD):
// thuần hình học, không absolute x/y — schema chỉ nhận index chèn
// trong danh sách cha. Dùng cho kéo qua vùng trống của canvas/paper
// (HTML5 DnD hiện hữu); nếu sau này chốt Pointer Events cho touch,
// sensor chỉ việc cấp x/y cho cùng helper này.

export interface DropRect {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

/**
 * Index chèn gần nhất với điểm (x, y) trong danh sách item flow:
 * chọn hàng gần nhất theo trục dọc, trong hàng chọn theo trung điểm
 * ngang từng item. Trên hàng đầu -> đầu hàng đó theo x; dưới hàng
 * cuối -> cuối danh sách; danh sách rỗng -> 0.
 */
export function nearestInsertionIndex(
  rects: DropRect[], x: number, y: number,
): number {
  if (rects.length === 0) return 0;
  // Gom hàng theo thứ tự flow: item cùng hàng khi chồng lấn trục dọc.
  const rows: { top: number; bottom: number; items: number[] }[] = [];
  rects.forEach((rect, index) => {
    const row = rows[rows.length - 1];
    if (row && rect.top < row.bottom - 1 && rect.bottom > row.top + 1) {
      row.items.push(index);
      row.top = Math.min(row.top, rect.top);
      row.bottom = Math.max(row.bottom, rect.bottom);
    } else {
      rows.push({ top: rect.top, bottom: rect.bottom, items: [index] });
    }
  });
  const lastRow = rows[rows.length - 1];
  if (y > lastRow.bottom) return rects.length;
  // Hàng chứa y, hoặc hàng gần nhất khi y nằm khe giữa hai hàng.
  let row = rows[0];
  let bestDistance = Number.POSITIVE_INFINITY;
  for (const candidate of rows) {
    const distance = y < candidate.top
      ? candidate.top - y
      : y > candidate.bottom ? y - candidate.bottom : 0;
    if (distance < bestDistance) {
      bestDistance = distance;
      row = candidate;
    }
  }
  for (const index of row.items) {
    const rect = rects[index];
    if (x < (rect.left + rect.right) / 2) return index;
  }
  return row.items[row.items.length - 1] + 1;
}
