// Độ sâu logic thuần cho input doanh nghiệp (desktop): mask, đếm ký tự,
// tiền/số viết tắt, khoảng ngày, lookup cascade/fill, file/PDF/chữ ký,
// trạng thái nút/menu action. Không phụ thuộc React/antd — integrator wiring
// vào AntdFormView/FormBuilder. Mọi thông điệp lỗi tiếng Việt, không mã kỹ thuật.

/* ------------------------------------------------------------------ Mask */

// Pattern: '9' = chữ số, 'A' = chữ cái (kể cả có dấu), '*' = chữ hoặc số.
// Ký tự khác trong pattern là literal (khoảng trắng, '-', '/', ...).
export type MaskPattern = string;

const SLOT_TEST: Record<string, (ch: string) => boolean> = {
  '9': (ch) => ch >= '0' && ch <= '9',
  A: (ch) => /\p{L}/u.test(ch),
  '*': (ch) => /[\p{L}\p{N}]/u.test(ch),
};

function isSlot(ch: string): boolean {
  return ch === '9' || ch === 'A' || ch === '*';
}

/** Số ô nhập (slot) trong pattern. */
export function maskSlotCount(pattern: MaskPattern): number {
  return [...pattern].filter(isSlot).length;
}

/**
 * Áp mask lên giá trị thô: bỏ ký tự không khớp ô kế tiếp, chèn literal
 * chỉ khi phía sau còn ô đã điền (không để literal thừa ở cuối khi gõ dở).
 * applyMask('0901234567', '9999 999 999') === '0901 234 567'
 * applyMask('0901', '9999 999 999') === '0901'
 */
export function applyMask(value: string, pattern: MaskPattern): string {
  const slots = [...pattern].filter(isSlot);
  const filled: string[] = [];
  for (const ch of value ?? '') {
    if (filled.length >= slots.length) break;
    if (SLOT_TEST[slots[filled.length]](ch)) filled.push(ch);
  }
  let out = '';
  let idx = 0;
  for (const p of pattern) {
    if (idx >= filled.length) break;
    if (isSlot(p)) {
      out += filled[idx];
      idx += 1;
    } else {
      out += p;
    }
  }
  return out;
}

/** Gỡ mask: lấy lại ký tự ở các ô nhập, dùng được cho cả giá trị đã mask lẫn thô. */
export function unmask(value: string, pattern: MaskPattern): string {
  const slots = [...pattern].filter(isSlot);
  const out: string[] = [];
  for (const ch of value ?? '') {
    if (out.length >= slots.length) break;
    if (SLOT_TEST[slots[out.length]](ch)) out.push(ch);
  }
  return out.join('');
}

export interface MaskValidation {
  valid: boolean;
  complete: boolean;
  error: string | null;
}

/** Kiểm tra giá trị theo mask. Rỗng là hợp lệ trừ khi required. */
export function validateMask(
  value: string,
  pattern: MaskPattern,
  opts: { required?: boolean; label?: string } = {},
): MaskValidation {
  const label = opts.label ?? 'Giá trị';
  const raw = unmask(value ?? '', pattern);
  const total = maskSlotCount(pattern);
  if (raw.length === 0) {
    return opts.required
      ? { valid: false, complete: false, error: `${label} là bắt buộc` }
      : { valid: true, complete: false, error: null };
  }
  if (raw.length < total) {
    return {
      valid: false,
      complete: false,
      error: `${label} chưa đủ ${total} ký tự (đang có ${raw.length})`,
    };
  }
  return { valid: true, complete: true, error: null };
}

/** Mask sẵn Việt Nam. */
export const VN_MASKS = {
  /** Số điện thoại di động 10 số: 0901 234 567 */
  phone: '9999 999 999',
  /** Mã số thuế 10 số (doanh nghiệp) */
  taxCode10: '9999999999',
  /** Mã số thuế 13 số (đơn vị phụ thuộc): 0123456789-001 */
  taxCode13: '9999999999-999',
  /** Căn cước công dân 12 số: 0012 3456 7890 */
  cccd: '9999 9999 9999',
} as const;

/** Mask MST tự chọn 10/13 theo số chữ số đã nhập. */
export function maskTaxCode(value: string): string {
  const digits = (value ?? '').replace(/\D/g, '');
  return applyMask(digits, digits.length > 10 ? VN_MASKS.taxCode13 : VN_MASKS.taxCode10);
}

export function validateTaxCode(value: string, opts: { required?: boolean } = {}): MaskValidation {
  const digits = (value ?? '').replace(/\D/g, '');
  if (digits.length === 0) {
    return opts.required
      ? { valid: false, complete: false, error: 'Mã số thuế là bắt buộc' }
      : { valid: true, complete: false, error: null };
  }
  if (digits.length === 10 || digits.length === 13) {
    return { valid: true, complete: true, error: null };
  }
  return {
    valid: false,
    complete: false,
    error: `Mã số thuế phải có 10 hoặc 13 số (đang có ${digits.length})`,
  };
}

export function validateCccd(value: string, opts: { required?: boolean } = {}): MaskValidation {
  const digits = (value ?? '').replace(/\D/g, '');
  if (digits.length === 0) {
    return opts.required
      ? { valid: false, complete: false, error: 'Số căn cước công dân là bắt buộc' }
      : { valid: true, complete: false, error: null };
  }
  if (digits.length !== 12) {
    return {
      valid: false,
      complete: false,
      error: `Số căn cước công dân phải có 12 số (đang có ${digits.length})`,
    };
  }
  return { valid: true, complete: true, error: null };
}

export function validatePhoneVN(value: string, opts: { required?: boolean } = {}): MaskValidation {
  const digits = (value ?? '').replace(/[\s.]/g, '').replace(/^\+84/, '0');
  if (digits.length === 0) {
    return opts.required
      ? { valid: false, complete: false, error: 'Số điện thoại là bắt buộc' }
      : { valid: true, complete: false, error: null };
  }
  if (!/^0\d{9}$/.test(digits)) {
    return {
      valid: false,
      complete: false,
      error: 'Số điện thoại phải có 10 số và bắt đầu bằng 0',
    };
  }
  return { valid: true, complete: true, error: null };
}

/* ------------------------------------------------------------ Đếm ký tự */

export interface CharCountState {
  count: number;
  remaining: number;
  over: boolean;
  nearLimit: boolean;
}

/**
 * Trạng thái đếm ký tự cho textarea/input có giới hạn.
 * count tính theo code point (ký tự có dấu/emoji tính 1).
 * nearLimit: còn lại <= softLimit (mặc định max(10, 10% của max), làm tròn lên).
 */
export function charCountState(value: string, max: number, softLimit?: number): CharCountState {
  const count = [...(value ?? '')].length;
  const remaining = max - count;
  const soft = softLimit ?? Math.max(10, Math.ceil(max * 0.1));
  return {
    count,
    remaining,
    over: count > max,
    nearLimit: remaining >= 0 && remaining <= soft,
  };
}

/* --------------------------------------------------------- Tiền và số */

export type RoundMode = 'half-up' | 'banker' | 'truncate';

/**
 * Làm tròn tiền: half-up = .5 lên xa 0 (thói quen kế toán VN),
 * banker = .5 về số chẵn, truncate = cắt bỏ về 0.
 */
export function roundMoney(value: number, decimals = 0, mode: RoundMode = 'half-up'): number {
  if (!Number.isFinite(value)) return value;
  const factor = 10 ** decimals;
  // Khử nhiễu dấu phẩy động (1.005 * 100 = 100.49999...) trước khi làm tròn.
  const scaled = Number((value * factor).toPrecision(15));
  let rounded: number;
  if (mode === 'truncate') {
    rounded = Math.trunc(scaled);
  } else if (mode === 'banker') {
    const floor = Math.floor(scaled);
    const diff = scaled - floor;
    if (diff > 0.5) rounded = floor + 1;
    else if (diff < 0.5) rounded = floor;
    else rounded = floor % 2 === 0 ? floor : floor + 1;
  } else {
    rounded = Math.sign(scaled) * Math.round(Math.abs(scaled));
  }
  const result = rounded / factor;
  return result === 0 ? 0 : result; // tránh -0
}

const SHORTHAND_UNITS: Array<{ re: RegExp; mult: number }> = [
  { re: /(tỷ|tỉ|ty|ti)$/i, mult: 1e9 },
  { re: /(triệu|trieu|tr)$/i, mult: 1e6 },
  { re: /(nghìn|nghin|ngàn|ngan|k)$/i, mult: 1e3 },
];

/**
 * Đọc số viết tắt kiểu Việt Nam: '1,5tr' -> 1500000, '2k' -> 2000,
 * '1.5 tỷ' -> 1500000000, '500 nghìn' -> 500000.
 * Không có đơn vị: hiểu theo định dạng VN (chấm = nhóm nghìn, phẩy = thập phân),
 * vd '1.500.000' -> 1500000, '1,5' -> 1.5. Có đơn vị: chấm/phẩy đều là thập phân.
 * Trả null nếu không đọc được. Chấp nhận hậu tố đ/vnd và số âm.
 */
export function parseShorthandNumber(input: string): number | null {
  if (input == null) return null;
  let s = String(input).trim().toLowerCase().replace(/\s+/g, ' ');
  if (!s) return null;
  s = s.replace(/\s*(đ|vnd|vnđ)$/i, '').trim();
  let mult = 1;
  let hasUnit = false;
  for (const u of SHORTHAND_UNITS) {
    if (u.re.test(s)) {
      mult = u.mult;
      hasUnit = true;
      s = s.replace(u.re, '').trim();
      break;
    }
  }
  if (!s) return null;
  let num: number;
  if (hasUnit) {
    if (!/^-?\d+([.,]\d+)?$/.test(s)) return null;
    num = Number(s.replace(',', '.'));
  } else if (/^-?\d{1,3}(\.\d{3})+(,\d+)?$/.test(s)) {
    num = Number(s.replace(/\./g, '').replace(',', '.'));
  } else if (/^-?\d+(,\d+)?$/.test(s)) {
    num = Number(s.replace(',', '.'));
  } else if (/^-?\d+\.\d+$/.test(s)) {
    num = Number(s);
  } else {
    return null;
  }
  if (!Number.isFinite(num)) return null;
  const result = num * mult;
  return result === 0 ? 0 : result;
}

export interface FormattedMoney {
  text: string;
  negative: boolean;
}

/**
 * Định dạng tiền VN: nhóm nghìn dấu chấm, thập phân dấu phẩy.
 * formatMoneyVN(1234567.89, 2).text === '1.234.567,89'
 * Cờ negative để UI tô đỏ số âm.
 */
export function formatMoneyVN(value: number, decimals = 0): FormattedMoney {
  if (!Number.isFinite(value)) return { text: '', negative: false };
  const rounded = roundMoney(value, decimals, 'half-up');
  const negative = rounded < 0;
  const abs = Math.abs(rounded);
  const [intPart, fracPart = ''] = abs.toFixed(decimals).split('.');
  const grouped = intPart.replace(/\B(?=(\d{3})+(?!\d))/g, '.');
  const text = (negative ? '-' : '') + grouped + (decimals > 0 ? `,${fracPart}` : '');
  return { text, negative };
}

/* ---------------------------------------------------------- Khoảng ngày */

export type DateRangePresetName =
  | 'today'
  | 'thisWeek'
  | 'thisMonth'
  | 'thisQuarter'
  | 'lastMonth'
  | 'custom';

export interface DateRangeValue {
  from: string | null;
  to: string | null;
}

function isoDate(d: Date): string {
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${y}-${m}-${day}`;
}

/**
 * Preset khoảng ngày theo ngày địa phương của `now`.
 * Tuần bắt đầu thứ Hai. 'custom' trả {from:null,to:null} để người dùng tự chọn.
 */
export function dateRangePreset(name: DateRangePresetName, now: Date = new Date()): DateRangeValue {
  const y = now.getFullYear();
  const m = now.getMonth();
  switch (name) {
    case 'today':
      return { from: isoDate(now), to: isoDate(now) };
    case 'thisWeek': {
      const dow = (now.getDay() + 6) % 7; // 0 = thứ Hai
      const monday = new Date(y, m, now.getDate() - dow);
      const sunday = new Date(y, m, now.getDate() - dow + 6);
      return { from: isoDate(monday), to: isoDate(sunday) };
    }
    case 'thisMonth':
      return { from: isoDate(new Date(y, m, 1)), to: isoDate(new Date(y, m + 1, 0)) };
    case 'thisQuarter': {
      const qStart = Math.floor(m / 3) * 3;
      return { from: isoDate(new Date(y, qStart, 1)), to: isoDate(new Date(y, qStart + 3, 0)) };
    }
    case 'lastMonth':
      return { from: isoDate(new Date(y, m - 1, 1)), to: isoDate(new Date(y, m, 0)) };
    case 'custom':
    default:
      return { from: null, to: null };
  }
}

export interface DateRangeOptions {
  required?: boolean;
  /** Ngày bắt đầu tối thiểu lấy từ giá trị trường khác (ISO yyyy-mm-dd). */
  minFromVariableValue?: string | null;
  /** Ngày kết thúc tối đa lấy từ giá trị trường khác (ISO yyyy-mm-dd). */
  maxToVariableValue?: string | null;
  /** Số ngày tối đa của khoảng, tính cả hai đầu. */
  maxDays?: number;
  /** Cho phép để trống ngày kết thúc (khoảng mở). Mặc định false khi đã có from. */
  allowOpenEnd?: boolean;
}

function parseIsoDay(s: string): number | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(s);
  if (!match) return null;
  const [, yy, mm, dd] = match;
  const t = Date.UTC(Number(yy), Number(mm) - 1, Number(dd));
  const d = new Date(t);
  if (d.getUTCFullYear() !== Number(yy) || d.getUTCMonth() !== Number(mm) - 1 || d.getUTCDate() !== Number(dd)) {
    return null;
  }
  return t;
}

const DAY_MS = 86_400_000;

/** Kiểm tra khoảng ngày; trả danh sách lỗi tiếng Việt (rỗng = hợp lệ). */
export function validateDateRange(
  from: string | null | undefined,
  to: string | null | undefined,
  opts: DateRangeOptions = {},
): string[] {
  const errors: string[] = [];
  const fromT = from ? parseIsoDay(from) : null;
  const toT = to ? parseIsoDay(to) : null;
  if (from && fromT === null) errors.push('Ngày bắt đầu không hợp lệ');
  if (to && toT === null) errors.push('Ngày kết thúc không hợp lệ');
  if (errors.length > 0) return errors;

  if (!from && !to) {
    if (opts.required) errors.push('Vui lòng chọn khoảng ngày');
    return errors;
  }
  if (!from && to) errors.push('Vui lòng chọn ngày bắt đầu');
  if (from && !to && !opts.allowOpenEnd) errors.push('Vui lòng chọn ngày kết thúc');
  if (fromT !== null && toT !== null && fromT > toT) {
    errors.push('Ngày bắt đầu phải trước hoặc bằng ngày kết thúc');
  }
  if (opts.minFromVariableValue && fromT !== null) {
    const minT = parseIsoDay(opts.minFromVariableValue);
    if (minT !== null && fromT < minT) {
      errors.push(`Ngày bắt đầu không được trước ${opts.minFromVariableValue}`);
    }
  }
  if (opts.maxToVariableValue && toT !== null) {
    const maxT = parseIsoDay(opts.maxToVariableValue);
    if (maxT !== null && toT > maxT) {
      errors.push(`Ngày kết thúc không được sau ${opts.maxToVariableValue}`);
    }
  }
  if (opts.maxDays != null && fromT !== null && toT !== null && fromT <= toT) {
    const span = Math.round((toT - fromT) / DAY_MS) + 1;
    if (span > opts.maxDays) {
      errors.push(`Khoảng ngày tối đa ${opts.maxDays} ngày (đang chọn ${span} ngày)`);
    }
  }
  return errors;
}

/* ------------------------------------------------------ Lookup / tagbox */

/**
 * Khi trường cha đổi, các trường con phụ thuộc (trực tiếp + bắc cầu) cần xoá.
 * dependencies: khóa trường cha -> danh sách trường con phụ thuộc trực tiếp.
 * An toàn với vòng lặp phụ thuộc; không gồm chính trường đã đổi.
 */
export function cascadeReset(
  changedKey: string,
  dependencies: Record<string, string[]>,
): string[] {
  const result: string[] = [];
  const seen = new Set<string>([changedKey]);
  const queue: string[] = [changedKey];
  while (queue.length > 0) {
    const current = queue.shift() as string;
    for (const child of dependencies[current] ?? []) {
      if (!seen.has(child)) {
        seen.add(child);
        result.push(child);
        queue.push(child);
      }
    }
  }
  return result;
}

/**
 * Nạp biến từ bản ghi lookup đã chọn: fillMap = biến đích -> trường nguồn.
 * Trường nguồn thiếu/null thì nạp null để xoá giá trị cũ, tránh dữ liệu stale.
 * selected null (bỏ chọn) -> mọi biến đích về null.
 */
export function mergeLookupFill(
  selected: Record<string, unknown> | null | undefined,
  fillMap: Record<string, string>,
): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const [target, source] of Object.entries(fillMap)) {
    const v = selected ? selected[source] : undefined;
    out[target] = v === undefined ? null : v;
  }
  return out;
}

export interface LimitedSelection {
  selected: string[];
  dropped: string[];
  overLimit: boolean;
}

/** Chống trùng + giới hạn số lượng chọn (tagbox/multi-select), giữ thứ tự chọn. */
export function limitSelection(selected: string[], max: number): LimitedSelection {
  const seen = new Set<string>();
  const deduped: string[] = [];
  const dropped: string[] = [];
  for (const item of selected ?? []) {
    if (seen.has(item)) {
      dropped.push(item);
    } else {
      seen.add(item);
      deduped.push(item);
    }
  }
  const cap = Math.max(0, max);
  const kept = deduped.slice(0, cap);
  const overflow = deduped.slice(cap);
  return {
    selected: kept,
    dropped: [...dropped, ...overflow],
    overLimit: overflow.length > 0,
  };
}

/* ---------------------------------------------- File / PDF / chữ ký */

export type FileKind = 'pdf' | 'image' | 'office' | 'other';

export interface FileKindInfo {
  kind: FileKind;
  canPreview: boolean;
}

const OFFICE_EXTS = new Set([
  'doc', 'docx', 'xls', 'xlsx', 'ppt', 'pptx', 'odt', 'ods', 'odp', 'csv', 'rtf',
]);
const IMAGE_EXTS = new Set(['png', 'jpg', 'jpeg', 'gif', 'webp', 'bmp', 'svg', 'avif']);

/** Phân loại file theo mime (ưu tiên) rồi đuôi file; pdf/ảnh xem trước được ngay. */
export function fileKind(name: string, mime?: string | null): FileKindInfo {
  const ext = (name ?? '').split('.').pop()?.toLowerCase() ?? '';
  const m = (mime ?? '').toLowerCase();
  if (m === 'application/pdf' || ext === 'pdf') return { kind: 'pdf', canPreview: true };
  if (m.startsWith('image/') || IMAGE_EXTS.has(ext)) return { kind: 'image', canPreview: true };
  if (
    OFFICE_EXTS.has(ext) ||
    m.includes('officedocument') ||
    m.includes('msword') ||
    m.includes('ms-excel') ||
    m.includes('ms-powerpoint') ||
    m.includes('opendocument') ||
    m === 'text/csv'
  ) {
    return { kind: 'office', canPreview: false };
  }
  return { kind: 'other', canPreview: false };
}

export interface FileCandidate {
  name: string;
  size: number; // byte
  mime?: string | null;
}

export interface FileSelectionOptions {
  maxSizeMB?: number;
  /** Danh sách chấp nhận: '.pdf', 'image/*', hoặc mime đầy đủ. */
  accept?: string[];
  maxCount?: number;
  /** Số file đã có sẵn, tính vào maxCount. */
  existingCount?: number;
}

export interface FileSelectionResult {
  valid: boolean;
  accepted: FileCandidate[];
  errors: Array<{ name: string; error: string }>;
}

function matchesAccept(file: FileCandidate, accept: string[]): boolean {
  const ext = '.' + ((file.name ?? '').split('.').pop()?.toLowerCase() ?? '');
  const mime = (file.mime ?? '').toLowerCase();
  return accept.some((raw) => {
    const a = raw.trim().toLowerCase();
    if (!a) return false;
    if (a.startsWith('.')) return ext === a;
    if (a.endsWith('/*')) return mime.startsWith(a.slice(0, -1));
    return mime === a;
  });
}

/** Kiểm tra loạt file chọn: dung lượng, loại, số lượng. Lỗi theo từng file. */
export function validateFileSelection(
  files: FileCandidate[],
  opts: FileSelectionOptions = {},
): FileSelectionResult {
  const errors: Array<{ name: string; error: string }> = [];
  const accepted: FileCandidate[] = [];
  const maxBytes = opts.maxSizeMB != null ? opts.maxSizeMB * 1024 * 1024 : null;
  for (const file of files ?? []) {
    let ok = true;
    if (maxBytes !== null && file.size > maxBytes) {
      errors.push({
        name: file.name,
        error: `File "${file.name}" vượt quá ${opts.maxSizeMB} MB`,
      });
      ok = false;
    }
    if (opts.accept && opts.accept.length > 0 && !matchesAccept(file, opts.accept)) {
      errors.push({ name: file.name, error: `File "${file.name}" không đúng định dạng cho phép` });
      ok = false;
    }
    if (ok) accepted.push(file);
  }
  if (opts.maxCount != null) {
    const total = (opts.existingCount ?? 0) + accepted.length;
    if (total > opts.maxCount) {
      errors.push({
        name: '',
        error: `Tối đa ${opts.maxCount} file (đang có ${total})`,
      });
    }
  }
  return { valid: errors.length === 0, accepted, errors };
}

/** Phiên bản file tiếp theo: rỗng -> 1, ngược lại max + 1. */
export function nextFileVersion(versions: Array<{ version: number }> | number[]): number {
  const nums = (versions ?? []).map((v) => (typeof v === 'number' ? v : v.version));
  if (nums.length === 0) return 1;
  return Math.max(...nums) + 1;
}

/** Sắp xếp phiên bản file (mặc định mới nhất trước), không sửa mảng gốc. */
export function sortVersions<T extends { version: number }>(
  versions: T[],
  direction: 'desc' | 'asc' = 'desc',
): T[] {
  const copy = [...(versions ?? [])];
  copy.sort((a, b) => (direction === 'desc' ? b.version - a.version : a.version - b.version));
  return copy;
}

export interface SignatureMetaInput {
  signer?: string | null;
  signedAt?: string | null;
  contentHash?: string | null;
}

export interface SignatureMetaResult {
  valid: boolean;
  errors: string[];
  meta: { signer: string; signedAt: string; contentHash: string } | null;
}

/** Kiểm tra đủ trường siêu dữ liệu chữ ký: người ký, thời điểm ký, hash nội dung. */
export function signatureMeta(
  input: SignatureMetaInput,
  now: Date = new Date(),
): SignatureMetaResult {
  const errors: string[] = [];
  const signer = (input.signer ?? '').trim();
  const signedAt = (input.signedAt ?? '').trim();
  const contentHash = (input.contentHash ?? '').trim().toLowerCase();
  if (!signer) errors.push('Thiếu người ký');
  if (!signedAt) {
    errors.push('Thiếu thời điểm ký');
  } else {
    const t = Date.parse(signedAt);
    if (Number.isNaN(t)) errors.push('Thời điểm ký không hợp lệ');
    else if (t > now.getTime()) errors.push('Thời điểm ký không được ở tương lai');
  }
  if (!contentHash) {
    errors.push('Thiếu mã băm nội dung');
  } else if (!/^[0-9a-f]{32,}$/.test(contentHash)) {
    errors.push('Mã băm nội dung không hợp lệ');
  }
  return {
    valid: errors.length === 0,
    errors,
    meta: errors.length === 0 ? { signer, signedAt, contentHash } : null,
  };
}

/* ------------------------------------------------- Nút / menu action */

export interface ActionConfig {
  /** Nhóm được phép thấy/dùng; rỗng/thiếu = mọi người. */
  permissionGroups?: string[];
  /** Kết quả biểu thức hiển thị (caller đã đánh giá); false = ẩn. */
  visibleWhen?: boolean;
  /** Kết quả biểu thức bật; false = vô hiệu kèm lý do. */
  enabledWhen?: boolean;
  disabledReason?: string;
}

export interface ActionState {
  state: 'hidden' | 'disabled' | 'enabled';
  reason: string | null;
}

/**
 * Trạng thái nút/menu: không đủ quyền hoặc visibleWhen=false -> ẩn;
 * enabledWhen=false -> vô hiệu kèm lý do; còn lại -> bật.
 */
export function resolveActionState(cfg: ActionConfig, userGroups: string[]): ActionState {
  if (cfg.permissionGroups && cfg.permissionGroups.length > 0) {
    const groups = new Set(userGroups ?? []);
    if (!cfg.permissionGroups.some((g) => groups.has(g))) {
      return { state: 'hidden', reason: null };
    }
  }
  if (cfg.visibleWhen === false) return { state: 'hidden', reason: null };
  if (cfg.enabledWhen === false) {
    return { state: 'disabled', reason: cfg.disabledReason?.trim() || 'Chưa đủ điều kiện' };
  }
  return { state: 'enabled', reason: null };
}

/** Xác nhận kèm lý do (duyệt/từ chối/huỷ): bắt buộc thì phải đủ dài tối thiểu. */
export function validateConfirmReason(
  reason: string | null | undefined,
  required: boolean,
  minLength = 3,
): { valid: boolean; error: string | null } {
  const text = (reason ?? '').trim();
  if (!required) return { valid: true, error: null };
  if (text.length < minLength) {
    return { valid: false, error: `Vui lòng nhập lý do (tối thiểu ${minLength} ký tự)` };
  }
  return { valid: true, error: null };
}
