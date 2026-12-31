import type { FormAction, FormActionKind } from './schema';

// P0-3 Wave A: preview trong designer là dry-run. Người thiết kế bấm thử
// outcome/nút hành động không được tạo bản ghi thật, không rời trang,
// không gọi API ghi; dữ liệu đọc (datasource) và hành động cục bộ vẫn
// chạy để xem trước có ý nghĩa. Runtime thật không truyền dryRun nên
// hành vi không đổi.

/** Action gọi hệ thống ngoài / rời trang: chặn trong preview. */
export const PREVIEW_BLOCKED_ACTION_KINDS: ReadonlySet<FormActionKind> =
  new Set(['service', 'event', 'createInstance', 'navigation']);

/** Action chỉ đổi giá trị cục bộ / nạp lại dữ liệu đọc: cho chạy. */
export const PREVIEW_ALLOWED_ACTION_KINDS: ReadonlySet<FormActionKind> =
  new Set(['script', 'assign', 'reload']);

/** true khi action phải bị chặn vì đang xem trước dry-run. */
export function previewActionBlocked(
  dryRun: boolean | undefined, action: Pick<FormAction, 'kind'>,
): boolean {
  return dryRun === true && PREVIEW_BLOCKED_ACTION_KINDS.has(action.kind);
}

/** true khi nộp outcome phải dừng trước mọi upload/POST/điều hướng. */
export function previewSubmitBlocked(
  dryRun: boolean | undefined,
): boolean {
  return dryRun === true;
}

/** true khi điều hướng (outcome/action/link) phải dừng trong preview. */
export function previewNavigationBlocked(
  dryRun: boolean | undefined,
): boolean {
  return dryRun === true;
}

/** true khi nút user-event không được publish trong preview. */
export function previewUserEventBlocked(
  dryRun: boolean | undefined,
): boolean {
  return dryRun === true;
}
