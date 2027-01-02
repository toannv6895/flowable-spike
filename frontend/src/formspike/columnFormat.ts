// R138 định dạng cột date/numeric dùng chung lưới sửa Form +
// Bảng dữ liệu Page + lưới bản ghi. Học Syncfusion (column
// format + editType datepickeredit/numericedit + edit.params
// decimals) và DevExpress (dataType + format/editorOptions):
// format là property của cột, editor theo data type, giá trị lưu
// vẫn ISO/number thô — format chỉ hiển thị + nhập.

export type NumericKind = 'integer' | 'float' | 'currency' | 'percent';
export type RoundingMode =
  'half-up' | 'half-even' | 'floor' | 'ceil' | 'truncate';

export interface DateColumnConfig {
  /** Mẫu hiển thị/nhập, token dd/MM/yyyy (chấp nhận DD/MM/YYYY
   *  legacy). Mặc định dd/MM/yyyy. */
  format?: string;
  /** Kèm giờ HH:mm, editor mở calendar + chọn giờ. */
  showTime?: boolean;
}

export interface NumericColumnConfig {
  /** integer = số nguyên, float = số thập phân, currency = tiền,
   *  percent = phần trăm (giá trị lưu là số % thô, vd 12.5 = 12,5%). */
  kind?: NumericKind;
  /** Số chữ số sau dấu phẩy hiển thị (0–6). integer ép 0,
   *  currency mặc định 0 (VND), percent mặc định 1, float mặc định 2. */
  decimals?: number;
  /** Cách làm tròn khi hiển thị + khi rời ô nhập. Mặc định half-up. */
  rounding?: RoundingMode;
  /** Mã tiền ISO khi kind=currency (mặc định VND). */
  currencyCode?: string;
}

export const DATE_FORMAT_PRESETS = [
  'dd/MM/yyyy', 'dd/MM/yyyy HH:mm', 'yyyy-MM-dd', 'MM/dd/yyyy',
  'dd-MM-yyyy', 'dd.MM.yyyy',
] as const;

const DATE_TOKENS = /(yyyy|YYYY|MM|dd|DD|HH|mm|ss)/g;

export function resolveDateFormat(
  config?: DateColumnConfig, legacyFormat?: string,
): string {
  const raw = config?.format?.trim() || legacyFormat?.trim()
    || (config?.showTime ? 'dd/MM/yyyy HH:mm' : 'dd/MM/yyyy');
  // Chỉ giữ mẫu có token ngày thật; mẫu hỏng rơi về mặc định
  // thay vì hiện nguyên chuỗi lạ trong ô.
  if (!/(yyyy|YYYY)/.test(raw) || !/MM/.test(raw)
    || !/(dd|DD)/.test(raw)) {
    return config?.showTime ? 'dd/MM/yyyy HH:mm' : 'dd/MM/yyyy';
  }
  return raw;
}

/** Token antd/dayjs (DD/MM/YYYY) từ mẫu designer (dd/MM/yyyy). */
export function antdDateFormat(
  config?: DateColumnConfig, legacyFormat?: string,
): string {
  return resolveDateFormat(config, legacyFormat)
    .replace(/yyyy/g, 'YYYY').replace(/dd/g, 'DD');
}

export function formatDateValue(
  value: unknown, config?: DateColumnConfig, legacyFormat?: string,
): string {
  if (value === null || value === undefined || value === '') return '';
  const date = value instanceof Date ? value : new Date(String(value));
  if (Number.isNaN(date.getTime())) return String(value);
  const pad = (n: number) => String(n).padStart(2, '0');
  const parts: Record<string, string> = {
    yyyy: String(date.getFullYear()), YYYY: String(date.getFullYear()),
    MM: pad(date.getMonth() + 1), dd: pad(date.getDate()),
    DD: pad(date.getDate()), HH: pad(date.getHours()),
    mm: pad(date.getMinutes()), ss: pad(date.getSeconds()),
  };
  return resolveDateFormat(config, legacyFormat)
    .replace(DATE_TOKENS, (token) => parts[token] ?? token);
}

export function resolveNumericConfig(
  config?: NumericColumnConfig, legacyFormat?: string,
  legacyKind?: NumericKind,
): Required<Omit<NumericColumnConfig, 'currencyCode'>>
  & { currencyCode: string } {
  const kind: NumericKind = config?.kind
    && ['integer', 'float', 'currency', 'percent'].includes(config.kind)
    ? config.kind : legacyKind ?? 'float';
  const legacyDecimals = legacyFormat !== undefined
    && /^\d+$/.test(legacyFormat) ? Number(legacyFormat) : undefined;
  const fallback = kind === 'integer' || kind === 'currency' ? 0
    : kind === 'percent' ? 1 : 2;
  const decimals = kind === 'integer' ? 0
    : Math.min(6, Math.max(0, Math.trunc(
      config?.decimals ?? legacyDecimals ?? fallback)));
  const rounding: RoundingMode = config?.rounding
    && ['half-up', 'half-even', 'floor', 'ceil', 'truncate']
      .includes(config.rounding) ? config.rounding : 'half-up';
  const currencyCode = /^[A-Z]{3}$/.test(config?.currencyCode ?? '')
    ? config!.currencyCode! : 'VND';
  return { kind, decimals, rounding, currencyCode };
}

/** Làm tròn theo mode designer chọn; half-up là mặc định kế toán. */
export function roundNumeric(
  value: number, decimals: number, mode: RoundingMode = 'half-up',
): number {
  if (!Number.isFinite(value)) return value;
  const factor = 10 ** decimals;
  const scaled = value * factor;
  // Khử sai số float (1.005*100=100.49999…) trước khi xét nửa.
  const nudged = scaled + Math.sign(scaled) * 1e-9;
  let rounded: number;
  switch (mode) {
    case 'floor': rounded = Math.floor(nudged); break;
    case 'ceil': rounded = Math.ceil(nudged); break;
    case 'truncate': rounded = Math.trunc(nudged); break;
    case 'half-even': {
      const floor = Math.floor(nudged);
      const diff = nudged - floor;
      rounded = diff > 0.5 + 1e-6 ? floor + 1
        : diff < 0.5 - 1e-6 ? floor
          : floor % 2 === 0 ? floor : floor + 1;
      break;
    }
    default:
      rounded = Math.sign(nudged) * Math.round(Math.abs(nudged));
  }
  return rounded / factor;
}

export function formatNumericValue(
  value: unknown, config?: NumericColumnConfig,
  options?: { legacyFormat?: string; legacyKind?: NumericKind;
    locale?: 'vi' | 'en' },
): string {
  if (value === null || value === undefined || value === '') return '';
  const num = typeof value === 'number' ? value : Number(value);
  if (Number.isNaN(num)) return String(value);
  const resolved = resolveNumericConfig(
    config, options?.legacyFormat, options?.legacyKind);
  const rounded = roundNumeric(num, resolved.decimals, resolved.rounding);
  const locale = options?.locale === 'en' ? 'en-US' : 'vi-VN';
  const text = new Intl.NumberFormat(locale, {
    minimumFractionDigits: resolved.decimals,
    maximumFractionDigits: resolved.decimals,
    ...(resolved.kind === 'currency'
      ? { style: 'currency' as const, currency: resolved.currencyCode }
      : {}),
  }).format(rounded);
  return resolved.kind === 'percent' ? `${text}%` : text;
}

/** Bước nhảy editor số theo decimals (integer = 1). */
export function numericStep(config?: NumericColumnConfig): number {
  const { decimals } = resolveNumericConfig(config);
  return 10 ** -decimals;
}
