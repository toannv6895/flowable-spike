import type { FailedPendingSignal } from '../../api/slaClient';

/** Nhãn loại tín hiệu; kind lạ hiện nguyên (không bịa nhãn). */
export function failedSignalKindKey(kind: string): string | null {
  if (kind === 'COMPLETION') return 'sla.failedSignalCompletion';
  if (kind === 'ESCALATION_ACTION') return 'sla.failedSignalEscalation';
  return null;
}

const UUID_RE =
  /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/gi;
const LONG_TOKEN_RE = /\b[0-9a-f]{24,}\b/gi;

/**
 * Lỗi rút gọn cho một dòng UI: bỏ UUID/token dài, gộp khoảng trắng,
 * cắt 120 ký tự. Rỗng -> null (UI không hiện dòng lỗi trống).
 */
export function sanitizeSignalError(
  lastError: string | null | undefined,
): string | null {
  if (!lastError) return null;
  const flat = lastError
    .replace(UUID_RE, '…')
    .replace(LONG_TOKEN_RE, '…')
    .replace(/\s+/g, ' ')
    .trim();
  if (!flat) return null;
  return flat.length <= 120 ? flat : `${flat.slice(0, 120)}…`;
}

/** Bỏ dòng vừa requeue khỏi danh sách (không chờ tải lại). */
export function withoutSignal(
  rows: FailedPendingSignal[], id: number,
): FailedPendingSignal[] {
  return rows.filter((row) => row.id !== id);
}
