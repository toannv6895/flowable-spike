import { getLocale, t as tr } from '../i18n';
// Chuẩn hoá text lỗi cho UI thường: bỏ errorCode/HTTP status/UUID thô,
// giữ message người dùng hiểu được. Chi tiết kỹ thuật gốc vẫn giữ ở
// errorDetail() để console hoặc <details> gập, không hiện mặc định.

const UUID_RE = /\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b/gi;
// "CODE (HTTP 400): " ở đầu hoặc sau dấu ": " (vd "Deploy thất bại: CODE (HTTP 400): msg").
// Mã lỗi có thể đứng sau tiền tố câu (vd "Danh sách có thể đã cũ. "
// + "NETWORK_ERROR (HTTP 0): ..." khi list cũ còn hiện) nên biên là
// đầu chuỗi hoặc dấu câu, không chỉ đầu chuỗi / dấu hai chấm.
const CODE_HTTP_RE = /(^|[\s:;.]+)[A-Z][A-Z0-9_]{2,}\s*\(HTTP\s*\d{1,3}\)\s*:\s*/g;
// Mã SCREAMING_SNAKE đứng một mình giữa câu (không kèm HTTP):
// "... cũ. NETWORK_ERROR: Không kết nối..." — UI thường không bao
// giờ hiện mã như vậy, bỏ kèm dấu hai chấm theo sau nếu có.
const CODE_TOKEN_RE = /\b[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+\b:?\s*/g;
// "CODE: " ở đầu (vd "DESIGN_MODEL_IN_USE: ..."). Bắt buộc có gạch dưới
// để không ăn nhãn thường như "SLA: ..." hay "Validate thất bại: ...".
const CODE_PREFIX_RE = /^[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+:\s*/;
const HTTP_PAREN_RE = /\s*\(HTTP\s*\d{1,3}\)/g;
// "(404)" đứng một mình sau chữ (vd "trên server (404) — ...").
const STATUS_PAREN_RE = /\s*\([45]\d{2}\)/g;
const HTTP_BARE_RE = /\bHTTP\s*\d{1,3}\b/g;
// "(VERSION_CONFLICT)" trong ngoặc đơn sau chữ.
const CODE_PAREN_RE = /\s*\([A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+\)/g;

// Key theo status, tra dictionary tại thời điểm gọi: bảng chuỗi
// tính sẵn lúc import sẽ đóng băng locale ban đầu, đổi VI/EN xong
// banner vẫn hiện ngôn ngữ cũ (wave1 regression locale).
const STATUS_FALLBACK_KEYS: Record<number, Parameters<typeof tr>[0]> = {
  400: 'common.invalidData',
  401: 'common.notSignedInOrSessionExpired',
  403: 'common.youDoNotHavePermissionForThis',
  404: 'common.dataNotFound',
  409: 'common.conflictWithCurrentDataReloadAndTry',
  422: 'common.invalidData',
};

// Stable backend errorCodes with a plain-language text per
// locale (wave1b ui-4): the code itself never reaches the
// screen, and neither does the server's English message.
const ERROR_CODE_KEYS: Record<string, Parameters<typeof tr>[0]> = {
  HUB_INSTANCE_SUSPENDED: 'hub.instanceSuspended',
  HUB_VARIABLE_CONFLICT: 'hub.variableConflict',
  HUB_VARIABLE_TRUNCATED: 'hub.variableTruncated',
  HUB_UNAVAILABLE: 'audit.rebuildUnavailable',
  TENANT_HEADER_CONFLICT: 'hub.tenantConflict',
};

// Org approval reasons (ds-8): mã nội bộ của logic/BE không bao giờ
// render thô; map sang câu theo locale, bỏ id/số kỹ thuật kèm theo.
const ORG_REASON_KEYS: Record<string, Parameters<typeof tr>[0]> = {
  APPROVER_NOT_FOUND: 'org.reasonApproverNotFound',
  APPROVER_INACTIVE: 'org.reasonApproverInactive',
  INITIATOR_NOT_FOUND: 'org.reasonInitiatorNotFound',
  SEGREGATION_OF_DUTIES: 'org.reasonSegregation',
  NO_AUTHORITY: 'org.reasonNoAuthority',
  LIMIT_EXCEEDED: 'org.reasonLimitExceeded',
  WITHIN_LIMIT: 'org.reasonWithinLimit',
  NO_POSITION_COVERS_AMOUNT: 'org.reasonNoPositionCovers',
};

export function errorCodeText(code?: unknown): string | null {
  return typeof code === 'string' && ERROR_CODE_KEYS[code]
    ? tr(ERROR_CODE_KEYS[code]) : null;
}

export function statusFallback(status?: number): string {
  // Status 0 = fetch không tới được máy chủ (mất mạng/máy chủ tắt).
  if (status === 0) return tr('common.cannotConnectToTheBackendCheckThe');
  if (status != null && STATUS_FALLBACK_KEYS[status]) {
    return tr(STATUS_FALLBACK_KEYS[status]);
  }
  if (status != null && status >= 500) return tr('common.serverErrorTryAgainLater');
  return tr('common.somethingWentWrongTryAgainLater');
}

/** Bỏ phần kỹ thuật thô khỏi một chuỗi lỗi đã format sẵn. */
export function friendlyErrorText(text: string): string {
  // Raw JSON error dump (timestamp/status/error/path): never show it;
  // answer with the plain-language text for its status.
  const trimmed = text.trim();
  const orgReason = trimmed.match(/^([A-Z][A-Z0-9_]*)\b/)?.[1];
  if (orgReason && ORG_REASON_KEYS[orgReason]) {
    return tr(ORG_REASON_KEYS[orgReason]);
  }
  if (trimmed.startsWith('{') && trimmed.endsWith('}')) {
    try {
      const parsed = JSON.parse(trimmed) as Record<string, unknown>;
      if (typeof parsed.status === 'number'
        && ('path' in parsed || 'error' in parsed
          || 'timestamp' in parsed)) {
        return statusFallback(parsed.status);
      }
    } catch { /* not JSON: fall through to text cleaning */ }
  }
  // Lỗi kết nối mang tên công nghệ/cổng nội bộ (vd message cũ còn cache):
  // thay hẳn bằng câu tiếng người, không sửa từng mảnh.
  if (/spring boot|port 8080|cổng 8080|cannot connect to the .*backend|không kết nối được backend/i
    .test(text)) {
    return tr('common.cannotConnectToTheBackendCheckThe');
  }
  // Proxy/máy chủ tắt trả statusText tiếng Anh trần (vd "Internal Server
  // Error" sau khi bỏ mã): thay bằng câu tiếng người theo locale.
  const bare = text.replace(CODE_HTTP_RE, '$1').trim();
  if (/^(internal server error|bad gateway|service unavailable|gateway timeout)$/i
    .test(bare)) {
    return statusFallback(500);
  }
  // Câu tiếng Anh cố định của server (outsider mở form task, thiếu
  // quyền mở case) không được lọt vào locale VI: thay bằng câu
  // dictionary theo locale đang chọn (sổ tay §5.3, hai nhóm ngôn ngữ).
  if (/you are not involved in this task/i.test(bare)) {
    return tr('common.youAreNotInvolvedInThisTask');
  }
  if (/you do not have permission for this action/i.test(bare)) {
    return statusFallback(403);
  }
  if (/admin or access-identity-admin group required/i.test(bare)) {
    return statusFallback(403);
  }
  // Hub server phrases (older rows / no errorCode): same plain
  // locale text as the errorCode mapping above.
  if (/process instance is suspended/i.test(bare)) {
    return tr('hub.instanceSuspended');
  }
  if (/variable was changed by someone else/i.test(bare)) {
    return tr('hub.variableConflict');
  }
  if (/longer than the display limit/i.test(bare)) {
    return tr('hub.variableTruncated');
  }
  if (/operation is not allowed in the current state/i.test(bare)) {
    return tr('hub.stateNotAllowed');
  }
  if (/audit index is not available/i.test(bare)) {
    return tr('audit.rebuildUnavailable');
  }
  if (/from must not be after to/i.test(bare)) {
    return tr('hub.invalidDateRange');
  }
  if (/conflicting tenant headers/i.test(bare)) {
    return tr('hub.tenantConflict');
  }
  // XML parser internals -> plain language with position when known.
  if (/unparsable content|nested error|unclosed tag|ParseError/i.test(text)) {
    const line = text.match(/line:\s*(\d+)/i)?.[1];
    const column = text.match(/column:\s*(\d+)/i)?.[1];
    // Parser báo 0-based; người dùng đếm từ 1 như editor hiển thị.
    return line != null && column != null
      ? tr('cmmn.xmlInvalidAt', [Number(line) + 1, Number(column) + 1])
      : tr('cmmn.xmlInvalid');
  }
  // Downstream service transport internals ("Call to x failed:
  // HTTP/1.1 header parser received no bytes") -> plain language.
  if (/header parser|received no bytes|connection reset|econnreset|socket hang up|call to .* failed/i.test(text)) {
    return tr('common.serviceUnreachable');
  }
  // XML DOCTYPE rejection must not leak the parser feature URI.
  if (/doctype is disallowed|disallow-doctype/i.test(text)) {
    return tr('cmmn.xmlDoctypeNotAllowed');
  }
  // CMMN schema (XSD) wording -> plain language with position.
  if (/cvc-|does not match the cmmn schema/i.test(text)) {
    const line = text.match(/line[: ]+(\d+)/i)?.[1];
    const column = text.match(/column[: ]+(\d+)/i)?.[1];
    return line != null && column != null
      ? tr('cmmn.xmlSchemaInvalidAt', [line, column])
      : tr('cmmn.xmlSchemaInvalid');
  }
  // Moddle/diagram internals ("unknown type <sr:Service>") are never
  // user language: plain sentence saying the model could not be
  // read, check the marked elements and retry (ui-2, NN/g #9).
  if (/no auditType|no audit type/i.test(text)) {
    return tr('common.auditTypeMissing');
  }
  if (/sr:service|SERVICE_NOT_CONFIGURED|no service or operation/i
    .test(text)) {
    return tr('common.serviceNotConfigured');
  }
  if (/unknown type\s*</i.test(text)) {
    return tr('common.invalidData');
  }
  // Deploy blocked/failed carries the model key and raw validation
  // wording (expression text, positions): one plain locale sentence,
  // the marked problems in the panel say what to fix.
  if (/deploy (failed|blocked)|could not deploy/i.test(text)) {
    return tr('cmmn.deployBlocked');
  }
  // Start failure carrying engine internals ("No catching
  // boundary event found for error with errorCode ..."): one
  // plain locale sentence with the fix, never the raw wording
  // (wave1b ui-1, sổ tay §2, NN/g #9).
  if (/(process|case) start (failed|blocked)|could not be started|no catching boundary event|boundary event found for error/i
    .test(text)) {
    return tr('work.startFailedPlain');
  }
  // Expression parser internals ("Error parsing '${approved &&}':
  // syntax error at position 13") -> plain language, never raw EL.
  if (/error parsing|syntax error at position/i.test(text)) {
    return tr('form.invalidExpression');
  }
  // Permission errors carrying caller groups / internal permission
  // names, and deploy errors carrying model keys / element ids, are
  // replaced wholesale with plain locale text.
  if (/caller groups|permission .* is required|does not grant/i.test(text)
    || /security policy .* does not allow|case role check failed/i
      .test(text)) {
    return statusFallback(403);
  }
  // Backend "No cmmn definition 'x' in this tenant" is an internal
  // lookup miss, not user language: plain not-found text instead.
  if (/^no \w+ definition .* in this tenant$/i.test(text.trim())) {
    return statusFallback(404);
  }
  const cleaned = text
    .replace(CODE_HTTP_RE, '$1')
    .replace(CODE_PREFIX_RE, '')
    .replace(HTTP_PAREN_RE, '')
    .replace(STATUS_PAREN_RE, '')
    .replace(HTTP_BARE_RE, '')
    .replace(CODE_PAREN_RE, '')
    .replace(CODE_TOKEN_RE, '')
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

/**
 * Display name for a problem's element/reference, or '' when the raw
 * token is technical detail (UUID, SCREAMING_SNAKE code, HTTP/status,
 * URL, expression, overlong id) that must never reach the screen
 * (sổ tay §2, REG-RAWCODE). Normal keys are humanized to words.
 */
export function safeProblemName(raw: string): string {
  const value = (raw || '').trim();
  if (!value || value.length > 60) return '';
  if (/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
    .test(value)) return '';
  if (/^[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+$/.test(value)) return '';
  if (/^(?:https?:\/\/|www\.)/i.test(value)) return '';
  if (/^HTTP\s*\d{1,3}$/i.test(value) || /^\d{3}$/.test(value)) return '';
  if (/[${}<>]/.test(value)) return '';
  return value.replace(/([a-z0-9])([A-Z])/g, '$1 $2')
    .replace(/[-_]+/g, ' ')
    .replace(/^./, (c) => c.toUpperCase());
}

export interface ModelingProblemLike {
  id?: string;
  severity?: string;
  message?: string;
}

/**
 * Plain-language text for a modeling validation problem when the
 * caller has no graph to name the element (shared ProblemsList):
 * mapped by problem class to a localized sentence with the fix —
 * never the raw problem code, backend message, UUID or HTTP status
 * (sổ tay §2/§13, ERR-012). Editors with a graph use their own
 * problemText for the element-named variant.
 */
export function modelingProblemText(problem: ModelingProblemLike): string {
  const id = problem.id || '';
  if (id.includes('DECISION_SERVICE') && id.includes('NOT_FOUND')) {
    return tr('common.problemDecisionServiceNotFound');
  }
  if (id.includes('NOTIFICATION') && id.includes('NOT_FOUND')) {
    return tr('common.problemNotificationNotFound');
  }
  if (id.includes('REFERENCE_NOT_FOUND') || id.includes('NOT_FOUND')) {
    return tr('common.problemReferenceNotFound');
  }
  return tr('common.problemGeneric');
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
  const byCode = errorCodeText(like?.errorCode);
  if (byCode) return byCode;
  if (status === 0) return fallback ?? statusFallback(0);
  // Server faults: the raw message is internal detail (stack text,
  // engine wording) and never reaches the screen.
  if (status != null && status >= 500) {
    return fallback ?? statusFallback(status);
  }
  // Conflict (409): server wording is English engine text ("This
  // task was just changed by someone else..."); the locale text
  // says the same thing in the user's language (wave1 ui-1).
  if (status === 409 && getLocale() !== 'en') {
    return fallback ?? statusFallback(409);
  }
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
