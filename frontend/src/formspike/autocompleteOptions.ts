/**
 * R124 autocomplete value/label/fill architecture.
 *
 * Root cause mất hiển thị tên sau select/reorder: Ant Select chỉ hiện
 * label khi value còn nằm trong options đang load (danh sách đã bị
 * search-filter/paging cắt). Appsmith cache nhãn option đã chọn,
 * DevExpress lookup editor resolve display member từ row data,
 * Budibase giữ label đi kèm value. Ở đây: option đã chọn luôn được
 * giữ/ghép synthetic từ label hint của dòng (sibling labelField) nên
 * reorder/remount/search-filter không làm trống cell, và fill mapping
 * không bao giờ ghi đè biến của chính cột autocomplete.
 */
export type AutocompleteMatchMode =
  | 'contains' | 'prefix' | 'startsWith' | 'endsWith' | 'exact';

export interface AutocompleteOptionLike {
  label: string;
  value: string;
  raw?: Record<string, unknown>;
}

/** Khớp chuỗi theo matchMode (không phân biệt hoa/thường, bỏ dấu? không:
 *  server quyết định bỏ dấu; client static chỉ lower-case).
 *  contains = LIKE %x% (không dùng được B-tree index thường, chậm khi
 *  bảng lớn — cần trigram/full-text), prefix/startsWith = LIKE x%
 *  (dùng được index), endsWith = LIKE %x, exact = =. */
export function matchAutocompleteText(
  text: string, query: string,
  mode: AutocompleteMatchMode | undefined,
): boolean {
  const haystack = text.trim().toLowerCase();
  const needle = query.trim().toLowerCase();
  if (!needle) return true;
  switch (mode) {
    case 'prefix':
    case 'startsWith': return haystack.startsWith(needle);
    case 'endsWith': return haystack.endsWith(needle);
    case 'exact': return haystack === needle;
    case 'contains':
    default: return haystack.includes(needle);
  }
}

/**
 * Ghép option cho giá trị đang chọn nếu options hiện tại không có nó
 * (search-filter/paging/reorder/remount). labelHint lấy từ sibling
 * row[labelField] (fill đã ghi tên vào dòng) hoặc chính value khi
 * labelField === valueField. Không sửa value, chỉ bảo toàn label.
 */
export function withSelectedOptions<T extends AutocompleteOptionLike>(
  options: T[],
  currentValue: unknown,
  labelHint?: (value: string) => string | undefined,
): T[] {
  const selected = (Array.isArray(currentValue)
    ? currentValue
    : currentValue != null && currentValue !== ''
      ? [currentValue] : []).map(String);
  const missing = selected.filter(
    (value) => !options.some((option) => option.value === value));
  if (!missing.length) return options;
  return [
    ...missing.map((value) => ({
      label: labelHint?.(value) || value,
      value,
    }) as T),
    ...options,
  ];
}

/** Fill mapping không ghi đè biến của chính cột đang chọn: cột Tên
 *  autocomplete fill Mã/đơn vị/giá, không tự xoá/ghi lại Tên. */
export function fillWithoutSelf(
  fill: Record<string, string> | undefined,
  selfVariable: string | undefined,
): Record<string, string> | undefined {
  if (!fill) return undefined;
  if (!selfVariable || !(selfVariable in fill)) return fill;
  const { [selfVariable]: _self, ...rest } = fill;
  return rest;
}

/** R125 vị trí popup autocomplete cấu hình designer (DevExpress
 *  LookupEdit popup align theo editor + flip khi chạm mép; Appsmith
 *  Select dropdown tự flip/shift trong viewport; Budibase dropdown
 *  neo theo field). auto = neo trái-dưới, tự lật phải/trên khi tràn
 *  mép container/viewport; left/right cố định neo tương ứng. */
export type AutocompletePopupPlacement =
  | 'auto' | 'bottomLeft' | 'bottomRight' | 'topLeft' | 'topRight';

export function resolvePopupPlacement(
  placement: AutocompletePopupPlacement | undefined,
  anchor: { left: number; right: number; top: number; bottom: number },
  popupWidth: number,
  viewport: { width: number; height: number },
  popupHeight = 340,
): Exclude<AutocompletePopupPlacement, 'auto'> {
  if (placement && placement !== 'auto') return placement;
  const overflowRight = anchor.left + popupWidth > viewport.width - 8;
  const overflowBottom = anchor.bottom + popupHeight > viewport.height - 8;
  const vertical = overflowBottom && anchor.top > popupHeight
    ? 'top' : 'bottom';
  const horizontal = overflowRight ? 'Right' : 'Left';
  return `${vertical}${horizontal}` as
    Exclude<AutocompletePopupPlacement, 'auto'>;
}

/** Rộng popup: designer đặt popupWidth thì dùng, không thì theo tổng
 *  cột hiển thị; luôn clamp trong viewport để không lệch ra ngoài
 *  container cha/màn hình (cuộn ngang trong popup xem cột còn lại). */
export function resolvePopupWidth(
  configured: number | undefined,
  columnsWidth: number,
  viewportWidth: number,
): number {
  const desired = configured && configured > 0
    ? configured
    : Math.min(760, Math.max(520, columnsWidth));
  return Math.max(280, Math.min(desired, viewportWidth - 16));
}
