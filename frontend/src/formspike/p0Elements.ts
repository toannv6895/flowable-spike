import {
  CurrencyConfig, DateRangeConfig, FormComponent, Locale, MaskedConfig,
  resolveLabel, TagboxConfig, TreeNodeOption, TreeSelectConfig,
} from './schema';

// Element P0 đợt 1 lát A: logic thuần cho lookup/tagbox/tree-select/
// masked/currency/date-range. Schema riêng là nguồn sự thật; adapter
// antd (components/elements/P0ElementField, lazy-load) chỉ render.
// Không import React/antd ở đây để unit test nhanh.

export const P0_ELEMENT_TYPES = [
  'lookup', 'tagbox', 'treeSelect', 'masked', 'currency', 'dateRange',
] as const;
export type P0ElementType = (typeof P0_ELEMENT_TYPES)[number];

export function isP0ElementType(type: string): type is P0ElementType {
  return (P0_ELEMENT_TYPES as readonly string[]).includes(type);
}

/** Element chọn từ datasource (lookup/tagbox/tree-select). */
export function isDatasourceElementType(type: string): boolean {
  return type === 'lookup' || type === 'tagbox' || type === 'treeSelect';
}

// ---------------------------------------------------------------- masked
// Token mask: 0 = chữ số, A = chữ cái, * = chữ hoặc số; ký tự còn lại
// là literal cố định (khoảng trắng, '-', '/', '.', '(', ')'...).
// Giá trị lưu mặc định là chuỗi thô (chỉ ký tự khớp token), hiển thị
// chèn literal. storeRaw=false lưu cả chuỗi đã format.

const MASK_TOKENS: Record<string, RegExp> = {
  '0': /[0-9]/,
  A: /[A-Za-zÀ-ỹ]/,
  '*': /[0-9A-Za-zÀ-ỹ]/,
};

export function isMaskToken(ch: string): boolean {
  return ch in MASK_TOKENS;
}

/** Số vị trí nhập của mask; 0 = mask không hợp lệ. */
export function maskCapacity(mask: string | undefined): number {
  if (!mask) return 0;
  return [...mask].filter(isMaskToken).length;
}

export function isValidMask(mask: string | undefined): boolean {
  return Boolean(mask) && mask!.length <= 64 && maskCapacity(mask) > 0;
}

/** Lọc chuỗi thô: chỉ giữ ký tự khớp token theo thứ tự, cắt theo mask. */
export function extractMaskRaw(
  input: string, mask: string,
): string {
  const tokens = [...mask].filter(isMaskToken);
  let out = '';
  for (const ch of input) {
    if (out.length >= tokens.length) break;
    if (MASK_TOKENS[tokens[out.length]].test(ch)) out += ch;
  }
  return out;
}

/** Chèn literal của mask vào chuỗi thô để hiển thị. */
export function applyMask(raw: string, mask: string): string {
  const clean = extractMaskRaw(raw, mask);
  let out = '';
  let index = 0;
  for (const ch of mask) {
    if (index >= clean.length) break;
    if (isMaskToken(ch)) {
      out += clean[index];
      index += 1;
    } else {
      out += ch;
    }
  }
  return out;
}

export function isMaskComplete(raw: string, mask: string): boolean {
  return maskCapacity(mask) > 0
    && extractMaskRaw(raw, mask).length === maskCapacity(mask);
}

/** Placeholder suy từ mask: token -> ký tự gợi ý, literal giữ nguyên. */
export function maskPlaceholder(
  mask: string, placeholderChar = '_',
): string {
  return [...mask].map((ch) => (isMaskToken(ch) ? placeholderChar : ch))
    .join('');
}

/** Giá trị lưu từ chuỗi hiển thị theo cấu hình storeRaw. */
export function maskedStoredValue(
  display: string, config: MaskedConfig | undefined,
): string {
  const mask = config?.mask ?? '';
  if (!isValidMask(mask)) return display;
  const raw = extractMaskRaw(display, mask);
  return config?.storeRaw === false ? applyMask(raw, mask) : raw;
}

/** Chuỗi hiển thị từ giá trị đã lưu (thô hoặc đã format đều đọc được). */
export function maskedDisplayValue(
  stored: unknown, config: MaskedConfig | undefined,
): string {
  if (typeof stored !== 'string' || !stored) return '';
  const mask = config?.mask ?? '';
  return isValidMask(mask) ? applyMask(stored, mask) : stored;
}

// -------------------------------------------------------------- currency
// Tiền lưu decimal string chuẩn hoá ("1234567.89"), mã tiền ở schema
// (code) hoặc biến anh em (currencyVariable). Không lưu float.

const DECIMAL_RE = /^-?\d+(\.\d+)?$/;

export function isDecimalString(value: unknown): value is string {
  return typeof value === 'string' && DECIMAL_RE.test(value.trim());
}

/** Chuẩn hoá decimal string: bỏ số 0 thừa đầu, giữ scale cấu hình. */
export function normalizeDecimal(
  value: string, decimals = 0,
): string | null {
  const text = value.trim().replace(/\s/g, '');
  if (!DECIMAL_RE.test(text)) return null;
  const negative = text.startsWith('-');
  const [intPart, fracPart = ''] = text.replace(/^-/, '').split('.');
  const intClean = intPart.replace(/^0+(?=\d)/, '');
  // L36: excess scale must reach the validator (which
  // rejects it), never be silently truncated here
  // (USD 0.005 -> 0.00). Trailing zeros beyond scale are
  // value-preserving and still normalize.
  if (fracPart.length > decimals
      && /[1-9]/.test(fracPart.slice(decimals))) {
    return null;
  }
  const frac = decimals > 0
    ? fracPart.slice(0, decimals).padEnd(decimals, '0') : '';
  const isZero = /^0+$/.test(intClean) && /^0*$/.test(frac);
  return `${negative && !isZero ? '-' : ''}${intClean}`
    + (decimals > 0 ? `.${frac}` : '');
}

/** So sánh decimal string chính xác (không qua float): -1/0/1. */
export function compareDecimal(a: string, b: string): number {
  const norm = (v: string) => {
    const negative = v.trim().startsWith('-');
    const [i, f = ''] = v.trim().replace(/^-/, '').split('.');
    return { negative, i: i.replace(/^0+(?=\d)/, ''), f };
  };
  const x = norm(a);
  const y = norm(b);
  const xZero = /^0+$/.test(x.i) && /^0*$/.test(x.f);
  const yZero = /^0+$/.test(y.i) && /^0*$/.test(y.f);
  if (xZero && yZero) return 0;
  if (x.negative !== y.negative) return x.negative ? -1 : 1;
  let cmp = x.i.length - y.i.length;
  if (cmp === 0) cmp = x.i < y.i ? -1 : x.i > y.i ? 1 : 0;
  if (cmp === 0) {
    const width = Math.max(x.f.length, y.f.length);
    const xf = x.f.padEnd(width, '0');
    const yf = y.f.padEnd(width, '0');
    cmp = xf < yf ? -1 : xf > yf ? 1 : 0;
  }
  return x.negative ? -cmp : cmp;
}

export type CurrencyError = 'format' | 'scale' | 'negative' | 'min' | 'max';

export function validateCurrencyValue(
  value: unknown, config: CurrencyConfig | undefined,
): CurrencyError | null {
  if (value === null || value === undefined || value === '') return null;
  const text = typeof value === 'number' ? String(value) : value;
  if (!isDecimalString(text)) return 'format';
  const decimals = config?.decimals ?? defaultCurrencyDecimals(config?.code);
  const frac = text.trim().split('.')[1] ?? '';
  if (frac.length > decimals) return 'scale';
  if (config?.allowNegative !== true && compareDecimal(text, '0') < 0) {
    return 'negative';
  }
  if (config?.min && compareDecimal(text, config.min) < 0) return 'min';
  if (config?.max && compareDecimal(text, config.max) > 0) return 'max';
  return null;
}

/** Số thập phân mặc định theo mã tiền phổ biến; VND/JPY/KRW = 0. */
export function defaultCurrencyDecimals(code: string | undefined): number {
  return ['VND', 'JPY', 'KRW'].includes((code ?? 'VND').toUpperCase())
    ? 0 : 2;
}

export function currencyDecimals(config: CurrencyConfig | undefined): number {
  const raw = config?.decimals;
  if (typeof raw === 'number' && Number.isFinite(raw)) {
    return Math.max(0, Math.min(6, Math.round(raw)));
  }
  return defaultCurrencyDecimals(config?.code);
}

/** Hiển thị tiền theo locale: nhóm nghìn + mã tiền, từ decimal string. */
export function formatCurrencyDisplay(
  value: unknown, config: CurrencyConfig | undefined, locale: Locale,
  codeOverride?: string,
): string {
  if (!isDecimalString(value) && typeof value !== 'number') return '';
  const decimals = currencyDecimals(config);
  const normalized = normalizeDecimal(String(value), decimals)
    ?? String(value);
  const code = (codeOverride || config?.code || 'VND').toUpperCase();
  try {
    return new Intl.NumberFormat(locale === 'vi' ? 'vi-VN' : 'en-US', {
      style: 'currency', currency: code,
      minimumFractionDigits: decimals, maximumFractionDigits: decimals,
    }).format(Number(normalized));
  } catch {
    return `${normalized} ${code}`;
  }
}

// ------------------------------------------------------------ date-range
// Giá trị {from, to} chuỗi YYYY-MM-DD (showTime: YYYY-MM-DDTHH:mm).
// fromVariable/toVariable (tuỳ chọn) là biến anh em gương hai đầu.

export interface DateRangeValue {
  from: string;
  to: string;
}

const DATE_RE = /^\d{4}-\d{2}-\d{2}$/;
const DATETIME_RE = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2})?$/;

export function isDateRangeValue(value: unknown): value is DateRangeValue {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return false;
  }
  const record = value as Record<string, unknown>;
  return typeof record.from === 'string' && typeof record.to === 'string';
}

export function normalizeDateRange(value: unknown): DateRangeValue | null {
  if (isDateRangeValue(value)) {
    return { from: value.from.trim(), to: value.to.trim() };
  }
  if (Array.isArray(value) && value.length === 2
    && value.every((v) => typeof v === 'string')) {
    return { from: value[0].trim(), to: value[1].trim() };
  }
  return null;
}

function validDatePart(text: string, showTime: boolean): boolean {
  if (showTime ? !DATETIME_RE.test(text) : !DATE_RE.test(text)) return false;
  const parsed = new Date(showTime ? text : `${text}T00:00:00`);
  return !Number.isNaN(parsed.getTime());
}

export type DateRangeError = 'format' | 'order' | 'maxDays' | 'emptyEnd';

export function validateDateRangeValue(
  value: unknown, config: DateRangeConfig | undefined,
): DateRangeError | null {
  if (value === null || value === undefined || value === '') return null;
  const range = normalizeDateRange(value);
  if (!range || (!range.from && !range.to)) return 'format';
  const showTime = config?.showTime === true;
  if (!range.from || !validDatePart(range.from, showTime)) return 'format';
  if (!range.to) {
    return config?.allowEmptyEnd === true ? null : 'emptyEnd';
  }
  if (!validDatePart(range.to, showTime)) return 'format';
  if (range.from > range.to) return 'order';
  if (config?.maxDays && config.maxDays > 0 && !showTime) {
    const days = (Date.parse(range.to) - Date.parse(range.from)) / 86_400_000;
    if (days > config.maxDays) return 'maxDays';
  }
  return null;
}

// ---------------------------------------------------------------- tagbox

/** Chuẩn hoá mảng tag: chuỗi, cắt khoảng trắng, bỏ trùng/rỗng, trần số. */
export function normalizeTags(
  value: unknown, config: TagboxConfig | undefined,
): string[] {
  const raw = Array.isArray(value) ? value
    : typeof value === 'string' && value ? [value] : [];
  const maxTags = config?.maxTags && config.maxTags > 0
    ? Math.min(200, config.maxTags) : 200;
  const maxLength = config?.maxTagLength && config.maxTagLength > 0
    ? config.maxTagLength : 128;
  const seen = new Set<string>();
  const out: string[] = [];
  for (const item of raw) {
    const tag = String(item).trim().slice(0, maxLength);
    if (!tag || seen.has(tag)) continue;
    seen.add(tag);
    out.push(tag);
    if (out.length >= maxTags) break;
  }
  return out;
}

// ------------------------------------------------------------ tree-select

export interface TreeOptionNode {
  title: string;
  value: string;
  disabled?: boolean;
  children?: TreeOptionNode[];
}

/** Cây tĩnh trong schema -> node adapter (label theo locale). */
export function staticTreeNodes(
  options: TreeNodeOption[] | undefined, locale: Locale,
): TreeOptionNode[] {
  return (options ?? []).map((option) => ({
    title: resolveLabel(option.label, locale) || option.value,
    value: option.value,
    disabled: option.disabled || undefined,
    children: option.children?.length
      ? staticTreeNodes(option.children, locale) : undefined,
  }));
}

export interface FlatTreeRow {
  label: string;
  value: string;
  raw?: Record<string, unknown>;
}

/**
 * Dựng cây từ dòng phẳng của datasource: trường cha (parentField,
 * mặc định parentId) trong raw trỏ tới value của dòng cha. Dòng mồ côi
 * (cha không có trong tập) thành gốc; vòng lặp bị cắt (node đã thăm
 * không gắn lại) để dữ liệu xấu không treo renderer.
 */
export function buildTreeFromRows(
  rows: FlatTreeRow[], config: TreeSelectConfig | undefined,
): TreeOptionNode[] {
  const parentField = config?.parentField?.trim() || 'parentId';
  const nodes = new Map<string, TreeOptionNode>();
  for (const row of rows) {
    if (!nodes.has(row.value)) {
      nodes.set(row.value, { title: row.label || row.value, value: row.value });
    }
  }
  const roots: TreeOptionNode[] = [];
  const attached = new Set<string>();
  for (const row of rows) {
    const node = nodes.get(row.value)!;
    if (attached.has(row.value)) continue;
    const parentValue = row.raw?.[parentField];
    const parent = parentValue !== null && parentValue !== undefined
      && String(parentValue) !== row.value
      ? nodes.get(String(parentValue)) : undefined;
    attached.add(row.value);
    if (parent) {
      parent.children = parent.children ?? [];
      if (!parent.children.includes(node)) parent.children.push(node);
    } else {
      roots.push(node);
    }
  }
  // Cắt vòng: node không tới được từ gốc (chu trình cha) đưa lên gốc.
  const reachable = new Set<string>();
  const walk = (list: TreeOptionNode[]) => {
    for (const node of list) {
      if (reachable.has(node.value)) continue;
      reachable.add(node.value);
      walk(node.children ?? []);
    }
  };
  walk(roots);
  for (const node of nodes.values()) {
    if (!reachable.has(node.value)) {
      roots.push(node);
      walk([node]);
    }
  }
  // Cắt cạnh tạo vòng/trùng: DFS giữ mỗi node đúng một lần.
  const seen = new Set<string>();
  const prune = (list: TreeOptionNode[]): TreeOptionNode[] => list
    .filter((node) => {
      if (seen.has(node.value)) return false;
      seen.add(node.value);
      return true;
    })
    .map((node) => ({
      ...node,
      children: node.children?.length ? prune(node.children) : undefined,
    }));
  return prune(roots);
}

export function flattenTreeValues(nodes: TreeOptionNode[]): string[] {
  const out: string[] = [];
  const seen = new Set<string>();
  const walk = (list: TreeOptionNode[]) => {
    for (const node of list) {
      if (seen.has(node.value)) continue;
      seen.add(node.value);
      out.push(node.value);
      walk(node.children ?? []);
    }
  };
  walk(nodes);
  return out;
}

export function treeLeafValues(nodes: TreeOptionNode[]): string[] {
  const out: string[] = [];
  const seen = new Set<string>();
  const walk = (list: TreeOptionNode[]) => {
    for (const node of list) {
      if (seen.has(node.value)) continue;
      seen.add(node.value);
      if (!node.children?.length) out.push(node.value);
      else walk(node.children);
    }
  };
  walk(nodes);
  return out;
}

/** Giá trị tree-select hợp lệ theo cấu hình onlyLeaf/multiple. */
export function validateTreeSelection(
  value: unknown, nodes: TreeOptionNode[],
  config: TreeSelectConfig | undefined,
): boolean {
  const values = (Array.isArray(value) ? value : [value])
    .filter((v) => v !== null && v !== undefined && v !== '')
    .map(String);
  if (values.length === 0) return true;
  if (config?.multiple !== true && values.length > 1) return false;
  const allowed = new Set(config?.onlyLeaf === true
    ? treeLeafValues(nodes) : flattenTreeValues(nodes));
  return values.every((v) => allowed.has(v));
}

/** Component có cấu hình element P0 không (builder hiện panel riêng). */
export function hasElementConfig(component: FormComponent): boolean {
  return isP0ElementType(component.type);
}
