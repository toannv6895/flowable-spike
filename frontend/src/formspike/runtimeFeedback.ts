// P0-6 Wave C2: lỗi runtime không im lặng và chính sách stale tách
// read-surface khỏi write-surface. Host không gắn handler vẫn thấy lỗi
// inline trong chính form/trang; host có handler giữ kênh của host,
// không hiện trùng. Dữ liệu đọc cũ được giữ kèm dấu giờ HH:mm; form
// đang sửa có danh sách chọn lỗi/stale thì chặn submit tới khi tải lại.

/** Submit thất bại + host không onSubmit -> hiện problems inline. */
export function submitShowsInlineProblems(
  ok: boolean, hasOnSubmit: boolean,
): boolean {
  return !ok && !hasOnSubmit;
}

/** Lỗi API/action + host không onApiError -> hiện inline. */
export function apiErrorShowsInline(hasOnApiError: boolean): boolean {
  return !hasOnApiError;
}

export interface ReadSurfaceState {
  rowCount: number;
  error: string;
  loading: boolean;
  loadedAt: number | null;
}

/**
 * Read-surface stale: đã có dữ liệu của lần tải trước và lần tải mới
 * đang chạy hoặc đã lỗi. Chưa từng tải được (loadedAt null) hoặc rỗng
 * thật thì không phải stale — đó là trạng thái lỗi/rỗng riêng.
 */
export function readSurfaceStale(state: ReadSurfaceState): boolean {
  return state.loadedAt !== null && state.rowCount > 0
    && (state.error !== '' || state.loading);
}

/** Dấu giờ stale HH:mm giờ địa phương, đệm 0. */
export function formatStaleStamp(loadedAt: number): string {
  const at = new Date(loadedAt);
  const pad = (value: number) => String(value).padStart(2, '0');
  return `${pad(at.getHours())}:${pad(at.getMinutes())}`;
}

/**
 * Write-surface: còn trường danh sách chọn lỗi/stale thì chặn submit
 * (không nộp giá trị có thể đã cũ lặng lẽ). Preview dry-run đã chặn
 * submit bằng thông điệp riêng nên không chồng thêm lý do stale.
 */
export function staleBlocksSubmit(
  staleFieldCount: number, dryRun: boolean | undefined,
): boolean {
  return staleFieldCount > 0 && dryRun !== true;
}
