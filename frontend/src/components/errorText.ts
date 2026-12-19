import { t as tr } from '../i18n';
// Chuẩn hoá text lỗi cho UI thường: bỏ errorCode/HTTP status/UUID thô,
// giữ message người dùng hiểu được. Chi tiết kỹ thuật gốc vẫn giữ ở
// errorDetail() để console hoặc <details> gập, không hiện mặc định.

const UUID_RE = /\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b/gi;
// "CODE (HTTP 400): " ở đầu hoặc sau dấu ": " (vd "Deploy thất bại: CODE (HTTP 400): msg").
const CODE_HTTP_RE = /(^|:\s*)[A-Z][A-Z0-9_]{2,}\s*\(HTTP\s*\d{3}\)\s*:\s*/g;
// "CODE: " ở đầu (vd "DESIGN_MODEL_IN_USE: ..."). Bắt buộc có gạch dưới
// để không ăn nhãn thường như "SLA: ..." hay "Validate thất bại: ...".
const CODE_PREFIX_RE = /^[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+:\s*/;
const HTTP_PAREN_RE = /\s*\(HTTP\s*\d{3}\)/g;
// "(404)" đứng một mình sau chữ (vd "trên server (404) — ...").
const STATUS_PAREN_RE = /\s*\([45]\d{2}\)/g;
const HTTP_BARE_RE = /\bHTTP\s*[45]\d{2}\b/g;
// "(VERSION_CONFLICT)" trong ngoặc đơn sau chữ.
const CODE_PAREN_RE = /\s*\([A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+\)/g;

const STATUS_FALLBACK: Record<number, string> = {
  400: tr('common.invalidData'),
  401: tr('common.notSignedInOrSessionExpired'),
  403: tr('common.youDoNotHavePermissionForThis'),
  404: tr('common.dataNotFound'),
  409: tr('common.conflictWithCurrentDataReloadAndTry'),
  422: tr('common.invalidData'),
};

export function statusFallback(status?: number): string {
  if (status != null && STATUS_FALLBACK[status]) return STATUS_FALLBACK[status];
  if (status != null && status >= 500) return tr('common.serverErrorTryAgainLater');
  return tr('common.somethingWentWrongTryAgainLater');
}

/** Bỏ phần kỹ thuật thô khỏi một chuỗi lỗi đã format sẵn. */
export function friendlyErrorText(text: string): string {
  const cleaned = text
    .replace(CODE_HTTP_RE, '$1')
    .replace(CODE_PREFIX_RE, '')
    .replace(HTTP_PAREN_RE, '')
    .replace(STATUS_PAREN_RE, '')
    .replace(HTTP_BARE_RE, '')
    .replace(CODE_PAREN_RE, '')
    .replace(UUID_RE, '…')
    .replace(/\s+([:;,.])/g, '$1')
    .replace(/:\s*([.;,])/g, '$1')
    .replace(/\s{2,}/g, ' ')
    .trim()
    .replace(/^[:;,.—-]\s*/, '')
    .trim();
  // Sau khi bỏ mã mà không còn nội dung (vd chỉ "HTTP 400") thì dùng
  // câu chung thay vì hiện mảnh vỡ.
  if (!cleaned || /^[:;,.—-]+$/.test(cleaned)) return statusFallback();
  return cleaned;
}

interface ErrorLike {
  errorCode?: unknown;
  status?: unknown;
  message?: unknown;
}

function asErrorLike(error: unknown): ErrorLike | null {
  return error && typeof error === 'object' ? error as ErrorLike : null;
}

/** Chi tiết kỹ thuật đầy đủ (errorCode/status/message) cho console/details. */
export function errorDetail(error: unknown): string {
  const like = asErrorLike(error);
  if (like && (typeof like.errorCode === 'string'
    || typeof like.status === 'number')) {
    const parts = [
      typeof like.errorCode === 'string' ? like.errorCode : null,
      typeof like.status === 'number' ? `HTTP ${like.status}` : null,
      typeof like.message === 'string' ? like.message : null,
    ].filter(Boolean);
    if (parts.length) return parts.join(' · ');
  }
  if (error instanceof Error) return error.message;
  return String(error);
}

/** Message thân thiện từ một lỗi bất kỳ; fallback theo HTTP status. */
export function friendlyError(error: unknown, fallback?: string): string {
  const like = asErrorLike(error);
  const status = typeof like?.status === 'number' ? like.status : undefined;
  const raw = typeof like?.message === 'string'
    ? like.message
    : error instanceof Error ? error.message : '';
  const cleaned = raw ? friendlyErrorText(raw) : '';
  // Message chỉ là mã lỗi hoặc rỗng: dùng fallback/status thay vì mã thô.
  if (!cleaned || cleaned === statusFallback()
    || /^[A-Z][A-Z0-9_]{2,}$/.test(cleaned)) {
    return fallback ?? statusFallback(status);
  }
  return cleaned;
}
