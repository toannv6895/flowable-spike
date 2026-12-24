import {
  BarcodeConfig, CardListConfig, CodeEditorConfig, FormComponent,
  Locale, MapPickerConfig, resolveLabel, SmartInputConfig,
  UnitDurationConfig,
} from './schema';

// Element P1 cụm B layout/input: logic thuần cho cardList/smartInput/
// barcode/mapPicker/unitDuration/codeEditor. Schema riêng là nguồn sự
// thật; adapter antd (components/elements/P1bElementField, lazy-load)
// chỉ render. Không import React/antd, không thư viện ngoài (QR/mã
// vạch/lưới toạ độ tự vẽ svg), không tile/CDN.

export const P1B_ELEMENT_TYPES = [
  'cardList', 'smartInput', 'barcode', 'mapPicker', 'unitDuration',
  'codeEditor',
] as const;
export type P1bElementType = (typeof P1B_ELEMENT_TYPES)[number];

export function isP1bElementType(type: string): type is P1bElementType {
  return (P1B_ELEMENT_TYPES as readonly string[]).includes(type);
}

// ------------------------------------------------------------- cardList

export interface CardView {
  id: string;
  title: string;
  subtitle: string;
  description: string;
  avatarText: string;
  imageSrc?: string;
  badge: string;
  status?: string;
  progress?: number;
  disabled: boolean;
}

function initials(title: string): string {
  const words = title.trim().split(/\s+/).filter(Boolean);
  if (words.length === 0) return '?';
  return words.slice(0, 2).map((w) => w[0].toUpperCase()).join('');
}

/** Thẻ hiển thị: items tĩnh trong schema; không có thì option
 *  datasource đã nạp (label/value) thành thẻ tối thiểu. */
export function cardViews(
  config: CardListConfig | undefined, locale: Locale,
  options: { label: string; value: string }[] = [],
): CardView[] {
  const items = config?.items ?? [];
  if (items.length > 0) {
    return items.map((item) => {
      const title = resolveLabel(item.title, locale) || item.id;
      return {
        id: item.id,
        title,
        subtitle: resolveLabel(item.subtitle, locale),
        description: resolveLabel(item.description, locale),
        avatarText: item.avatarText?.slice(0, 3) || initials(title),
        imageSrc: item.imageSrc,
        badge: resolveLabel(item.badge, locale),
        status: item.status,
        progress: typeof item.progress === 'number'
          ? Math.max(0, Math.min(100, item.progress)) : undefined,
        disabled: item.disabled === true,
      };
    });
  }
  return options.map((option) => ({
    id: option.value,
    title: option.label || option.value,
    subtitle: '',
    description: '',
    avatarText: initials(option.label || option.value),
    badge: '',
    disabled: false,
  }));
}

export function validateCardSelection(
  value: unknown, config: CardListConfig | undefined,
): boolean {
  if (value === null || value === undefined || value === '') return true;
  if (typeof value !== 'string') return false;
  if (config?.selectable === false) return false;
  const items = config?.items ?? [];
  if (items.length === 0) return true; // datasource động: backend kiểm
  return items.some((item) => item.id === value && !item.disabled);
}

// ------------------------------------------------------------ smartInput

const VN_MOBILE = /^(?:\+84|84|0)([35789]\d{8})$/;

/** Chuẩn hoá số di động VN về dạng 0xxxxxxxxx; null nếu không hợp lệ.
 *  Chấp nhận khoảng trắng/dấu chấm/gạch và tiền tố +84/84/0084. */
export function normalizeVnPhone(input: unknown): string | null {
  if (typeof input !== 'string') return null;
  let text = input.replace(/[\s.\-()]/g, '');
  if (text.startsWith('0084')) text = `+84${text.slice(4)}`;
  const match = VN_MOBILE.exec(text);
  return match ? `0${match[1]}` : null;
}

export function formatVnPhone(input: unknown): string {
  const normalized = normalizeVnPhone(input);
  if (!normalized) return typeof input === 'string' ? input : '';
  return `${normalized.slice(0, 4)} ${normalized.slice(4, 7)} `
    + normalized.slice(7);
}

const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/;
const COLOR_RE = /^#[0-9a-fA-F]{6}$/;

export function normalizeSmartInput(
  value: unknown, config: SmartInputConfig | undefined,
): string {
  if (typeof value !== 'string') return '';
  const kind = config?.kind ?? 'phone';
  if (kind === 'phone') return normalizeVnPhone(value) ?? value.trim();
  if (kind === 'email') return value.trim().toLowerCase();
  if (kind === 'color') return value.trim().toLowerCase();
  if (kind === 'otp') return value.replace(/\D/g, '');
  return value.trim();
}

export function validateSmartInput(
  value: unknown, config: SmartInputConfig | undefined,
): boolean {
  if (value === null || value === undefined || value === '') return true;
  if (typeof value !== 'string') return false;
  const kind = config?.kind ?? 'phone';
  const maxLength = config?.maxLength && config.maxLength > 0
    ? Math.min(2000, config.maxLength) : 2000;
  if (value.length > maxLength) return false;
  switch (kind) {
    case 'phone': return normalizeVnPhone(value) !== null;
    case 'email': return EMAIL_RE.test(value.trim());
    case 'address': return value.trim().length >= 5;
    case 'otp': {
      const length = config?.otpLength && config.otpLength >= 4
        && config.otpLength <= 10 ? config.otpLength : 6;
      return new RegExp(`^\\d{${length}}$`).test(value.trim());
    }
    case 'segmented':
      return (config?.options ?? []).some((o) => o.value === value);
    case 'color': return COLOR_RE.test(value.trim());
    default: return false;
  }
}

// --------------------------------------------------------------- barcode

/** Mã quét hợp lệ: chuỗi không rỗng, không ký tự điều khiển, khớp
 *  pattern cấu hình khi khai (full-match, pattern hỏng = từ chối). */
/** Pattern nguy hiểm ReDoS: lượng hoá lồng nhau/backreference. */
export function dangerousBarcodePattern(pattern: string): boolean {
  if (/\\[1-9]/.test(pattern)) return true;
  const group = /\((?:\?[:=!<>a-zA-Z-]+)?([^()]*)\)(?:[+*]|\{\d+,?\d*\})/g;
  let match: RegExpExecArray | null;
  while ((match = group.exec(pattern)) !== null) {
    if (/[+*]|\{\d+,?\d*\}/.test(match[1])) return true;
  }
  return /(\.\*|\.\+)\s*(\.\*|\.\+)/.test(pattern);
}

export function validateBarcodeValue(
  value: unknown, config: BarcodeConfig | undefined,
): boolean {
  if (value === null || value === undefined || value === '') return true;
  if (typeof value !== 'string') return false;
  const text = value.trim();
  if (!text || text.length > 512 || /[\u0000-\u001f\u007f]/.test(text)) {
    return false;
  }
  if (config?.pattern) {
    if (config.pattern.length > 200
      || dangerousBarcodePattern(config.pattern)) return false;
    try {
      return new RegExp(`^(?:${config.pattern})$`).test(text);
    } catch {
      return false;
    }
  }
  return true;
}

// QR hiển thị do adapter vẽ svg (antd QRCode, MIT đã pin) từ chuỗi
// displayValue/giá trị; mã vạch Code39 tự vẽ svg ở dưới, không thêm
// thư viện ngoài và schema không lưu định dạng thư viện.

// Code39 subset: mỗi ký tự 9 phần tử (5 vạch/4 khoảng), rộng/hẹp.
const CODE39: Record<string, string> = {
  '0': 'nnnwwnwnn', '1': 'wnnwnnnnw', '2': 'nnwwnnnnw', '3': 'wnwwnnnnn',
  '4': 'nnnwwnnnw', '5': 'wnnwwnnnn', '6': 'nnwwwnnnn', '7': 'nnnwnnwnw',
  '8': 'wnnwnnwnn', '9': 'nnwwnnwnn', A: 'wnnnnwnnw', B: 'nnwnnwnnw',
  C: 'wnwnnwnnn', D: 'nnnnwwnnw', E: 'wnnnwwnnn', F: 'nnwnwwnnn',
  G: 'nnnnnwwnw', H: 'wnnnnwwnn', I: 'nnwnnwwnn', J: 'nnnnwwwnn',
  K: 'wnnnnnnww', L: 'nnwnnnnww', M: 'wnwnnnnwn', N: 'nnnnwnnww',
  O: 'wnnnwnnwn', P: 'nnwnwnnwn', Q: 'nnnnnnwww', R: 'wnnnnnwwn',
  S: 'nnwnnnwwn', T: 'nnnnwnwwn', U: 'wwnnnnnnw', V: 'nwwnnnnnw',
  W: 'wwwnnnnnn', X: 'nwnnwnnnw', Y: 'wwnnwnnnn', Z: 'nwwnwnnnn',
  '-': 'nwnnnnwnw', '.': 'wwnnnnwnn', ' ': 'nwwnnnwnn', '*': 'nwnnwnwnn',
};

/** Vạch mã vạch: mảng {x,width} theo đơn vị hẹp=1, rộng=2. Ký tự
 *  ngoài tập Code39 thay bằng '-'. Bao bởi '*' bắt đầu/kết thúc. */
export function barcodeBars(
  value: string,
): { x: number; width: number; total: number }[] {
  const text = `*${(value || '').toUpperCase().slice(0, 64)}*`;
  const bars: { x: number; width: number; total: number }[] = [];
  let x = 0;
  for (const ch of text) {
    const pattern = CODE39[ch] ?? CODE39['-'];
    [...pattern].forEach((part, index) => {
      const width = part === 'w' ? 2 : 1;
      if (index % 2 === 0) bars.push({ x, width, total: 0 });
      x += width;
    });
    x += 1; // khoảng giữa ký tự
  }
  return bars.map((bar) => ({ ...bar, total: x }));
}

// ------------------------------------------------------------- mapPicker

export interface MapValue {
  lat: number;
  lng: number;
  address: string;
}

export function normalizeMapValue(value: unknown): MapValue | null {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return null;
  }
  const record = value as Record<string, unknown>;
  const lat = typeof record.lat === 'number' ? record.lat
    : typeof record.lat === 'string' ? Number(record.lat) : NaN;
  const lng = typeof record.lng === 'number' ? record.lng
    : typeof record.lng === 'string' ? Number(record.lng) : NaN;
  if (!Number.isFinite(lat) || !Number.isFinite(lng)) return null;
  return {
    lat: Math.round(lat * 1e6) / 1e6,
    lng: Math.round(lng * 1e6) / 1e6,
    address: typeof record.address === 'string'
      ? record.address.trim().slice(0, 500) : '',
  };
}

export function validateMapValue(
  value: unknown, config: MapPickerConfig | undefined,
): boolean {
  if (value === null || value === undefined || value === '') return true;
  const map = normalizeMapValue(value);
  if (!map) return false;
  if (map.lat < -90 || map.lat > 90 || map.lng < -180 || map.lng > 180) {
    return false;
  }
  if (config?.requireAddress && map.address.length < 5) return false;
  return true;
}

/** Toạ độ từ vị trí bấm trên lưới (tỉ lệ 0-1) quanh tâm cấu hình. */
export function mapPointFromRatio(
  ratioX: number, ratioY: number, config: MapPickerConfig | undefined,
): { lat: number; lng: number } {
  const centerLat = config?.centerLat ?? 10.7769;
  const centerLng = config?.centerLng ?? 106.7009;
  const span = config?.spanDegrees && config.spanDegrees > 0
    ? Math.min(10, config.spanDegrees) : 0.05;
  const clamp = (v: number) => Math.max(0, Math.min(1, v));
  return {
    lat: Math.round((centerLat + (0.5 - clamp(ratioY)) * span) * 1e6) / 1e6,
    lng: Math.round((centerLng + (clamp(ratioX) - 0.5) * span) * 1e6) / 1e6,
  };
}

/** Tỉ lệ 0-1 của điểm trên lưới; null khi ngoài khung. */
export function mapRatioOfPoint(
  lat: number, lng: number, config: MapPickerConfig | undefined,
): { x: number; y: number } | null {
  const centerLat = config?.centerLat ?? 10.7769;
  const centerLng = config?.centerLng ?? 106.7009;
  const span = config?.spanDegrees && config.spanDegrees > 0
    ? Math.min(10, config.spanDegrees) : 0.05;
  const x = 0.5 + (lng - centerLng) / span;
  const y = 0.5 - (lat - centerLat) / span;
  if (x < 0 || x > 1 || y < 0 || y > 1) return null;
  return {
    x: Math.round(x * 1e6) / 1e6, y: Math.round(y * 1e6) / 1e6,
  };
}

// ----------------------------------------------------------- unitDuration

export const DURATION_UNITS = ['minute', 'hour', 'day', 'week'] as const;
export const RECURRING_FREQUENCIES = ['daily', 'weekly', 'monthly'] as const;

export function validateUnitDuration(
  value: unknown, config: UnitDurationConfig | undefined,
): boolean {
  if (value === null || value === undefined || value === '') return true;
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return false;
  }
  const record = value as Record<string, unknown>;
  const mode = config?.mode ?? 'unit';
  const inRange = (n: unknown): n is number =>
    typeof n === 'number' && Number.isFinite(n)
    && (config?.min === undefined || n >= config.min)
    && (config?.max === undefined || n <= config.max);
  if (mode === 'unit') {
    const units = (config?.units ?? []).map((u) => u.value);
    return inRange(record.quantity)
      && typeof record.unit === 'string'
      && (units.length === 0 || units.includes(record.unit));
  }
  if (mode === 'duration') {
    return inRange(record.amount)
      && (record.amount as number) > 0
      && (DURATION_UNITS as readonly string[])
        .includes(String(record.unit));
  }
  // recurring
  if (!(RECURRING_FREQUENCIES as readonly string[])
    .includes(String(record.frequency))) return false;
  if (!Number.isInteger(record.interval)
    || (record.interval as number) < 1
    || (record.interval as number) > 365) return false;
  if (record.weekdays !== undefined) {
    if (!Array.isArray(record.weekdays)
      || record.weekdays.length > 7
      || !record.weekdays.every((d) => Number.isInteger(d)
        && (d as number) >= 1 && (d as number) <= 7)
      || new Set(record.weekdays).size !== record.weekdays.length) {
      return false;
    }
    if (record.frequency === 'weekly' && record.weekdays.length === 0) {
      return false;
    }
  } else if (record.frequency === 'weekly') {
    return false;
  }
  if (record.time !== undefined
    && !/^([01]\d|2[0-3]):[0-5]\d$/.test(String(record.time))) {
    return false;
  }
  if (record.endDate !== undefined
    && !/^\d{4}-\d{2}-\d{2}$/.test(String(record.endDate))) {
    return false;
  }
  return true;
}

/** Tổng phút của duration (quy đổi hiển thị/kiểm tra). */
export function durationMinutes(value: unknown): number | null {
  if (!value || typeof value !== 'object') return null;
  const record = value as Record<string, unknown>;
  const amount = record.amount;
  if (typeof amount !== 'number' || !Number.isFinite(amount)) return null;
  const factor: Record<string, number> = {
    minute: 1, hour: 60, day: 1440, week: 10080,
  };
  const unit = factor[String(record.unit)];
  return unit ? amount * unit : null;
}

// ------------------------------------------------------------ codeEditor

const FORMULA_FUNCTIONS = new Set([
  'min', 'max', 'abs', 'round', 'ceil', 'floor', 'sum', 'avg', 'if',
  'len', 'upper', 'lower', 'trim', 'coalesce', 'today', 'now',
]);

/** Tham chiếu biến trong formula: định danh không phải hàm/chuỗi/số. */
export function formulaRefs(formula: string): string[] {
  const withoutStrings = formula.replace(/'[^']*'|"[^"]*"/g, "''");
  const refs: string[] = [];
  const pattern = /[A-Za-z_$][A-Za-z0-9_$]*/g;
  let match: RegExpExecArray | null;
  while ((match = pattern.exec(withoutStrings)) !== null) {
    const name = match[0];
    const rest = withoutStrings.slice(pattern.lastIndex).trimStart();
    if (rest.startsWith('(')) continue; // tên hàm
    if (['true', 'false', 'null'].includes(name)) continue;
    if (!refs.includes(name)) refs.push(name);
  }
  return refs;
}

export function validateCodeValue(
  value: unknown, config: CodeEditorConfig | undefined,
): boolean {
  if (value === null || value === undefined || value === '') return true;
  if (typeof value !== 'string') return false;
  const maxLength = config?.maxLength && config.maxLength > 0
    ? Math.min(100000, config.maxLength) : 20000;
  if (value.length > maxLength) return false;
  const kind = config?.kind ?? 'formula';
  if (kind === 'json') {
    try {
      JSON.parse(value);
      return true;
    } catch {
      return false;
    }
  }
  if (kind === 'markdown') {
    // Sanitize khi lưu (server khử lại): còn nội dung sau khi khử.
    return sanitizeMarkdown(value).trim().length > 0;
  }
  // formula: cân ngoặc, không lệnh/chuỗi lạ, ref trong allowlist.
  const text = value.trim();
  if (!text || /[;{}[\]\\]/.test(text.replace(/'[^']*'|"[^"]*"/g, ''))) {
    return false;
  }
  let depth = 0;
  for (const ch of text.replace(/'[^']*'|"[^"]*"/g, '')) {
    if (ch === '(') depth += 1;
    if (ch === ')') depth -= 1;
    if (depth < 0) return false;
  }
  if (depth !== 0) return false;
  const functionNames = [...text.matchAll(/([A-Za-z_$][A-Za-z0-9_$]*)\s*\(/g)]
    .map((m) => m[1]);
  if (!functionNames.every((name) => FORMULA_FUNCTIONS.has(name))) {
    return false;
  }
  const allowed = config?.refs ?? [];
  if (allowed.length > 0) {
    return formulaRefs(text).every((ref) => allowed.includes(ref));
  }
  return true;
}

/** Định dạng JSON đẹp khi parse được; giữ nguyên khi hỏng. */
export function formatJsonValue(value: string): string {
  try {
    return JSON.stringify(JSON.parse(value), null, 2);
  } catch {
    return value;
  }
}

function escapeHtml(text: string): string {
  return text.replace(/&/g, '&amp;').replace(/</g, '&lt;')
    .replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}

function inlineMarkdown(text: string): string {
  return escapeHtml(text)
    .replace(/`([^`]+)`/g, '<code>$1</code>')
    .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
    .replace(/\*([^*]+)\*/g, '<em>$1</em>');
}

/** Khử HTML thô + scheme link nguy hiểm khỏi markdown khi lưu;
 *  giữ khối code fence. Mirror của server sanitizeMarkdown. */
export function sanitizeMarkdown(raw: string): string {
  const cleanSegment = (segment: string) => segment
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/<\s*(script|style|iframe|object|embed|form|link|meta|base)\b[^>]*>[\s\S]*?<\s*\/\s*\1\s*>/gi, '')
    .replace(/<\s*\/?\s*(script|style|iframe|object|embed|form|link|meta|base)\b[^>]*>/gi, '')
    .replace(/<\s*\/?\s*[a-zA-Z][a-zA-Z0-9-]*(?:\s[^>]*)?\/?\s*>/g, '')
    .replace(/(\]\()\s*(?:javascript|data|vbscript)\s*:[^)]*(\))/gi, '$1#$2')
    .replace(/^(\s*\[[^\]]+\]:\s*)(?:javascript|data|vbscript)\s*:\S+/gim, '$1#');
  const out: string[] = [];
  let segment: string[] = [];
  let inFence = false;
  for (const line of (raw ?? '').split('\n')) {
    if (line.trim().startsWith('```')) {
      if (!inFence) {
        out.push(cleanSegment(segment.join('\n')));
        segment = [];
      }
      inFence = !inFence;
      out.push(line);
    } else if (inFence) {
      out.push(line);
    } else {
      segment.push(line);
    }
  }
  out.push(cleanSegment(segment.join('\n')));
  return out.join('\n');
}

/** Markdown -> HTML đã khử: escape toàn bộ HTML thô trước, chỉ sinh
 *  thẻ h1-h3/p/ul/li/code/pre/strong/em từ cú pháp markdown. */
export function markdownToSafeHtml(markdown: string): string {
  const lines = (markdown ?? '').split('\n');
  const out: string[] = [];
  let inList = false;
  let inCode = false;
  const codeLines: string[] = [];
  const closeList = () => {
    if (inList) { out.push('</ul>'); inList = false; }
  };
  for (const line of lines) {
    if (line.trim().startsWith('```')) {
      if (inCode) {
        out.push(`<pre>${escapeHtml(codeLines.join('\n'))}</pre>`);
        codeLines.length = 0;
        inCode = false;
      } else {
        closeList();
        inCode = true;
      }
      continue;
    }
    if (inCode) { codeLines.push(line); continue; }
    const heading = /^(#{1,3})\s+(.*)$/.exec(line);
    if (heading) {
      closeList();
      const level = heading[1].length;
      out.push(`<h${level}>${inlineMarkdown(heading[2])}</h${level}>`);
      continue;
    }
    const item = /^\s*[-*]\s+(.*)$/.exec(line);
    if (item) {
      if (!inList) { out.push('<ul>'); inList = true; }
      out.push(`<li>${inlineMarkdown(item[1])}</li>`);
      continue;
    }
    closeList();
    if (line.trim()) out.push(`<p>${inlineMarkdown(line)}</p>`);
  }
  if (inCode) out.push(`<pre>${escapeHtml(codeLines.join('\n'))}</pre>`);
  closeList();
  return out.join('');
}

/** Kiểm giá trị một component cụm B (rỗng = hợp lệ, required riêng). */
export function validateP1bValue(
  component: FormComponent, value: unknown,
): boolean {
  switch (component.type) {
    case 'cardList':
      return validateCardSelection(value, component.cardList);
    case 'smartInput':
      return validateSmartInput(value, component.smartInput);
    case 'barcode':
      return validateBarcodeValue(value, component.barcode);
    case 'mapPicker':
      return validateMapValue(value, component.mapPicker);
    case 'unitDuration':
      return validateUnitDuration(value, component.unitDuration);
    case 'codeEditor':
      return validateCodeValue(value, component.codeEditor);
    default:
      return true;
  }
}
