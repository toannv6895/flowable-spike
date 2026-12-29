import { getLocale, t as tr } from '../i18n';

// Sanitization tập trung cho lỗi API trước khi lên banner/toast
// (F5-B): backend vắng/proxy trả HTML 404, JSON dump kèm
// errorCode/status/path, message chứa UUID/mã lỗi/HTTP status —
// tất cả không được render thô lên UI (luật: không raw
// UUID/error code/HTTP status/HTML). Message nghiệp vụ tiếng
// người được giữ sau khi bóc phần kỹ thuật; còn lại thay bằng
// câu thân thiện theo loại lỗi (mạng/401/403/404/409/422/5xx).
// Chi tiết gốc chỉ đi console qua errorDetailForConsole().

const UUID_RE = /\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b/gi;
// "CODE (HTTP 400): " ở đầu hoặc sau dấu câu.
const CODE_HTTP_RE = /(^|[\s:;.]+)[A-Z][A-Z0-9_]{2,}\s*\(HTTP\s*\d{1,3}\)\s*:\s*/g;
// "CODE: " ở đầu / mã SCREAMING_SNAKE đứng giữa câu. Bắt buộc có
// gạch dưới để không ăn nhãn thường như "SLA: ...".
const CODE_PREFIX_RE = /^[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+:\s*/;
const CODE_TOKEN_RE = /\b[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+\b:?\s*/g;
const HTTP_PAREN_RE = /\s*\(HTTP\s*\d{1,3}\)/g;
const STATUS_PAREN_RE = /\s*\([45]\d{2}\)/g;
const HTTP_BARE_RE = /\bHTTP\s*\d{1,3}\b/g;
const CODE_PAREN_RE = /\s*\([A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+\)/g;
const STATUS_PREFIX_RE = /^[45]\d{2}\s*[:\-–]\s*/;
const URL_OR_API_PATH_RE = /(?:https?:\/\/|\/api\/)\S+/g;
const INLINE_TAG_RE = /<[^>]+>/g;
// Trang lỗi HTML nguyên khối (proxy/nginx/Vite khi backend vắng):
// không strip lấy text — text của nó ("404 Not Found", đường dẫn,
// tên server) vẫn là chi tiết kỹ thuật, thay hẳn theo status.
const HTML_DOCUMENT_RE = /<!doctype\s+html|<html[\s>]|<head[\s>]|<body[\s>]/i;
// statusText tiếng Anh trần của proxy/server, kèm mã nếu có.
const BARE_STATUS_TEXT_RE = /^(?:bad request|unauthorized|forbidden|not found|conflict|unprocessable entity|internal server error|bad gateway|service unavailable|gateway timeout)(?:\s*\(?\d{3}\)?)?$/i;
// Neo đầu câu (sau khi bóc mã lỗi): câu đã ghép tiền tố nghiệp vụ
// ("Danh sách có thể đã cũ. Không kết nối được máy chủ…") phải giữ
// nguyên, chỉ message mạng trần của fetch/server mới thay hẳn.
const NETWORK_TEXT_RE = /^(?:failed to fetch|networkerror|load failed|fetch failed|cannot connect|không kết nối được)/i;

/** Câu thân thiện theo loại lỗi; tra dictionary lúc gọi (locale). */
export function apiErrorFallback(status?: number): string {
  // Status 0 = fetch không tới được máy chủ (mất mạng/máy chủ tắt).
  if (status === 0) return tr('common.cannotConnectToTheBackendCheckThe');
  switch (status) {
    case 400:
    case 422:
      return tr('common.invalidData');
    case 401:
      return tr('common.notSignedInOrSessionExpired');
    case 403:
      return tr('common.youDoNotHavePermissionForThis');
    case 404:
      return tr('common.dataNotFound');
    case 409:
      return tr('common.conflictWithCurrentDataReloadAndTry');
    default:
      return status != null && status >= 500
        ? tr('common.serverErrorTryAgainLater')
        : tr('common.somethingWentWrongTryAgainLater');
  }
}

function isHtmlDocument(text: string): boolean {
  return text.trimStart().startsWith('<') || HTML_DOCUMENT_RE.test(text);
}

/**
 * Bóc phần kỹ thuật khỏi message lỗi thô; trả câu an toàn cho UI.
 * `raw` có thể là HTML, JSON dump, statusText trần, hoặc message
 * nghiệp vụ còn dính mã lỗi/UUID/HTTP status.
 */
export function sanitizeApiErrorMessage(
  raw: unknown, status?: number,
): string {
  if (typeof raw !== 'string' || !raw.trim()) {
    return apiErrorFallback(status);
  }
  const text = raw.trim();
  // Lỗi máy chủ/mạng: message gốc là chi tiết nội bộ, không tin.
  if (status === 0 || (status != null && status >= 500)) {
    return apiErrorFallback(status);
  }
  if (isHtmlDocument(text)) return apiErrorFallback(status);
  // JSON dump nguyên khối: lấy message nghiệp vụ bên trong nếu có
  // (sanitize tiếp), không thì câu theo status của dump/request.
  if ((text.startsWith('{') && text.endsWith('}'))
    || (text.startsWith('[') && text.endsWith(']'))) {
    try {
      const parsed: unknown = JSON.parse(text);
      if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
        const record = parsed as Record<string, unknown>;
        const dumpStatus = typeof record.status === 'number'
          ? record.status : status;
        if (typeof record.message === 'string' && record.message.trim()) {
          return sanitizeApiErrorMessage(record.message, dumpStatus);
        }
        const firstError = Array.isArray(record.errors)
          ? record.errors.find((e) => e && typeof e === 'object'
            && typeof (e as Record<string, unknown>).message === 'string')
          : undefined;
        if (firstError) {
          return sanitizeApiErrorMessage(
            (firstError as Record<string, unknown>).message as string,
            dumpStatus);
        }
        return apiErrorFallback(dumpStatus);
      }
      return apiErrorFallback(status);
    } catch { /* không phải JSON: xử lý như text thường */ }
  }
  if (BARE_STATUS_TEXT_RE.test(text)) return apiErrorFallback(status);
  // R8: raw schema-validator language ("Danh sách cần ít nhất
  // 1 phần tử" under a "Định nghĩa báo cáo không hợp lệ:"
  // prefix) is not a user sentence; the actionable reason is
  // already shown by the designer, so collapse to invalid-data.
  if (/danh sách cần ít nhất \d+ phần tử/i.test(text)) {
    return apiErrorFallback(400);
  }
  const networkProbe = text.replace(CODE_HTTP_RE, '$1')
    .replace(CODE_PREFIX_RE, '').trim();
  if (NETWORK_TEXT_RE.test(networkProbe)) return apiErrorFallback(0);
  // Stack trace / dump dài không phải câu cho người dùng.
  if (text.length > 400 || /\n\s*at\s+[\w$.]+\(/.test(text)) {
    return apiErrorFallback(status);
  }
  // 401/403/404 mà message tiếng Anh trần ở locale VI ("no deploy
  // permission", "Model 'x' not found"): câu dictionary theo loại
  // lỗi thay vì tiếng Anh của server (hai nhóm ngôn ngữ §5.3).
  if ((status === 401 || status === 403 || status === 404)
    && getLocale() !== 'en' && /^[\x00-\x7F]+$/.test(text)
    && /[a-z]{3,}/i.test(text)) {
    return apiErrorFallback(status);
  }
  // Dump dạng ClassName[code=, path=$..., message=...] (vd
  // ReportValidationError từ validator báo cáo, QA28-R-1): giữ
  // message nghiệp vụ, bóc khung kỹ thuật class/code/path.
  const dump = text.match(
    /[A-Z][A-Za-z0-9_]*(?:Error|Exception)\[([^\]]*)\]/);
  if (dump) {
    const inner = dump[1].match(/message=([^\]]*?)(?:,\s*(?:code|path)=|$)/);
    const prefix = text.slice(0, dump.index).replace(/[:\[\s]+$/, '').trim();
    const business = (inner?.[1] ?? '').trim().replace(/[,\]]+$/, '');
    if (business) {
      return sanitizeApiErrorMessage(
        prefix ? `${prefix}: ${business}` : business, status);
    }
    return apiErrorFallback(status);
  }
  const cleaned = text
    .replace(INLINE_TAG_RE, ' ')
    .replace(CODE_HTTP_RE, '$1')
    .replace(CODE_PREFIX_RE, '')
    .replace(STATUS_PREFIX_RE, '')
    .replace(HTTP_PAREN_RE, '')
    .replace(STATUS_PAREN_RE, '')
    .replace(HTTP_BARE_RE, '')
    .replace(CODE_PAREN_RE, '')
    .replace(CODE_TOKEN_RE, '')
    .replace(UUID_RE, '…')
    .replace(URL_OR_API_PATH_RE, '…')
    .replace(/\bpath=\$[^\s,\]]+/g, ' ')
    .replace(/\bcode=[A-Z0-9_]*,?/g, ' ')
    .replace(/\$\.[\w.]+/g, '…')
    .replace(/\s+([:;,.])/g, '$1')
    .replace(/:\s*([.;,])/g, '$1')
    .replace(/\s{2,}/g, ' ')
    .trim()
    .replace(/^[:;,.—-]\s*/, '')
    .trim();
  // Sau khi bóc chỉ còn mã kỹ thuật/mảnh vỡ: câu theo loại lỗi.
  if (!cleaned || /^[:;,.—-]+$/.test(cleaned)
    || /^[A-Z][A-Z0-9_]*$/.test(cleaned)
    || /unknown type/i.test(cleaned)) {
    return apiErrorFallback(status);
  }
  return cleaned;
}

interface ErrorLike {
  errorCode?: unknown;
  code?: unknown;
  status?: unknown;
  message?: unknown;
}

function asErrorLike(error: unknown): ErrorLike | null {
  return error && typeof error === 'object' ? error as ErrorLike : null;
}

/** Câu an toàn cho banner/toast từ một lỗi bất kỳ. */
export function sanitizeErrorForUi(error: unknown): string {
  const like = asErrorLike(error);
  const status = typeof like?.status === 'number' ? like.status : undefined;
  const code = typeof like?.errorCode === 'string'
    ? like.errorCode
    : typeof like?.code === 'string' ? like.code : undefined;
  if (code === 'NETWORK_ERROR') return apiErrorFallback(0);
  const raw = typeof like?.message === 'string'
    ? like.message
    : error instanceof Error ? error.message
      : typeof error === 'string' ? error : '';
  return sanitizeApiErrorMessage(raw, status);
}

/** Chi tiết kỹ thuật đầy đủ — chỉ cho console, không lên UI. */
export function errorDetailForConsole(error: unknown): string {
  const like = asErrorLike(error);
  if (like && (typeof like.errorCode === 'string'
    || typeof like.code === 'string'
    || typeof like.status === 'number')) {
    const parts = [
      typeof like.errorCode === 'string' ? like.errorCode
        : typeof like.code === 'string' ? like.code : null,
      typeof like.status === 'number' ? `HTTP ${like.status}` : null,
      typeof like.message === 'string' ? like.message : null,
    ].filter(Boolean);
    if (parts.length) return parts.join(' · ');
  }
  if (error instanceof Error) return error.message;
  return String(error);
}
