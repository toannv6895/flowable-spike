// Phân trang client dùng chung cho list API chưa hỗ trợ page/size.
// Thuần hàm để test; component Pager ở ui.tsx.

export const PAGE_SIZE = 25;

export function pageCount(total: number, perPage: number): number {
  return Math.max(1, Math.ceil(total / Math.max(1, perPage)));
}

export function clampPage(page: number, total: number, perPage: number): number {
  return Math.min(Math.max(0, page), pageCount(total, perPage) - 1);
}

export function pageSlice<T>(items: T[], page: number, perPage: number): T[] {
  const safe = clampPage(page, items.length, perPage);
  return items.slice(safe * perPage, safe * perPage + perPage);
}
