import { formatNumber, intlLocale } from "../i18n";
import { liveArray, modelT } from "./messages/modelT";
import { modelMessages } from "./messages/modelMessages";
import type { DatasetField, Expression } from "./reportTypes";
import { aggregateDecimal, formatDecimalPattern, patternScale } from "./decimal";
import { evalRowValue } from "./columnLayout";

/** Pure windowing/filter/footer math for the pageless (continuous scroll)
 * viewer. Kept free of React/DOM so the large-data behaviour (bounded DOM
 * at 100k rows, exact filter counts, footer totals over the filtered set)
 * is unit-testable without a browser.
 *
 * Rows may grow taller than PAGELESS_ROW_HEIGHT when long text wraps.
 * The window therefore uses the height as an estimate plus a generous
 * overscan: spacer rows stay in normal flow, so a taller rendered row
 * can shift the scrollbar thumb but can never overlap or blank out the
 * viewport, and the end window is clamped so the last row is always
 * reachable. */


export const PAGELESS_ROW_HEIGHT = 33;
export const PAGELESS_OVERSCAN = 16;

/** Sample-row choices. The ceiling matches the dataset contract
 * (maxRows <= 100_000); rendering stays windowed at every size. */
export function pagelessRowOptions(): { value: number; label: string }[] {
  return [24, 1000, 10000, 100000].map((value) => ({
    value,
    label: modelT("reportDesigner.pagelessRows", [formatNumber(value)]),
  }));
}

/** @deprecated Prefer pagelessRowOptions(); kept as a live array
 * (labels resolve at read time) for existing direct readers. */
export const PAGELESS_ROW_OPTIONS = liveArray(pagelessRowOptions);

export type PagelessWindow = {
  start: number;
  end: number;
  topSpacer: number;
  bottomSpacer: number;
};

export function computePagelessWindow(
  total: number,
  scrollTop: number,
  viewportHeight: number,
  tableTop = 0,
): PagelessWindow {
  if (total <= 0) {
    return { start: 0, end: 0, topSpacer: 0, bottomSpacer: 0 };
  }
  const visible = Math.ceil(Math.max(viewportHeight, 0)
    / PAGELESS_ROW_HEIGHT) + 1;
  const size = Math.min(total, visible + PAGELESS_OVERSCAN * 2);
  const relative = Math.max(0, scrollTop - Math.max(0, tableTop));
  const firstVisible = Math.floor(relative / PAGELESS_ROW_HEIGHT);
  let start = Math.max(0, firstVisible - PAGELESS_OVERSCAN);
  start = Math.min(start, total - size);
  const end = start + size;
  return {
    start,
    end,
    topSpacer: start * PAGELESS_ROW_HEIGHT,
    bottomSpacer: (total - end) * PAGELESS_ROW_HEIGHT,
  };
}

/** Indices of sample rows matching the runtime filter. Semantics match
 * the original viewer: a row matches when any field label or any sampled
 * cell value contains the query (case-insensitive). A label hit matches
 * every row, which short-circuits the 100k scan. */
export function filterSampleRows(
  rowCount: number,
  query: string,
  fields: DatasetField[],
  valueOf: (field: DatasetField, row: number) => string,
): number[] {
  const all = Array.from({ length: rowCount }, (_, i) => i);
  const q = query.trim().toLowerCase();
  if (!q) return all;
  if (fields.some((f) => f.label.toLowerCase().includes(q))) return all;
  return all.filter((row) => fields.some(
    (f) => valueOf(f, row).toLowerCase().includes(q)));
}

function sampleNumeric(
  field: DatasetField,
  row: number,
  valueOf: (field: DatasetField, row: number) => string,
): string {
  // Locale sample text (1.250.000,50) -> canonical decimal.
  const raw = valueOf(field, row).trim()
    .replace(/\s/g, "").replace(/\./g, "").replace(",", ".");
  return /^-?\d+(\.\d+)?$/.test(raw) ? raw : "0";
}

/** Footer aggregate over the currently filtered sample rows, mirroring
 * the design-canvas footer sample but over the whole filtered set
 * instead of three rows. Returns "" when the column has no aggregate. */
export function pagelessFooterValue(
  fields: DatasetField[],
  footerExpression: Expression | undefined,
  rows: number[],
  valueOf: (field: DatasetField, row: number) => string,
  locale = intlLocale(),
  detailExpression?: Expression,
  columnFormat?: string,
): string {
  const expr = footerExpression;
  if (!expr?.function) return "";
  if (expr.function === "COUNT") {
    return new Intl.NumberFormat(locale).format(rows.length);
  }
  const field = fields.find((f) => f.key === expr.args?.[0]?.ref);
  // PAIRED28-C3 F2: computed column total aggregates the detail
  // expression; legacy SUM(FIELD columnKey) included.
  const arg = expr.args?.[0];
  const effectiveArg = arg && detailExpression
      && detailExpression.kind !== "FIELD"
      && (arg.kind !== "FIELD" || !field
        || detailExpression.ref !== arg.ref)
    ? (arg.kind === "FIELD" ? detailExpression : arg)
    : arg;
  if (rows.length === 0) return "—";
  if (!field && effectiveArg?.kind === "FIELD") return "—";
  if (expr.function === "DISTINCT_COUNT"
      && (!effectiveArg || effectiveArg.kind === "FIELD")) {
    if (field?.sensitive) return "•••";
    const distinct = new Set(rows
      .map((row) => field ? valueOf(field, row) : "")
      .filter((v) => v !== null && v !== undefined && v !== ""));
    return new Intl.NumberFormat(locale).format(distinct.size);
  }
  // Tong mau tren truong nhay cam: che, khong hien 0 gay hieu
  // nham la tong that bang khong.
  if (field?.sensitive) return "•••";
  // S10 exact decimal footer (no float round-trip).
  const kind = (["SUM", "AVERAGE", "MIN", "MAX", "DISTINCT_COUNT",
    "STDDEV", "VARIANCE"].includes(expr.function)
    ? expr.function : "MAX") as Parameters<
      typeof aggregateDecimal>[1];
  const value = aggregateDecimal(
    rows.map((row) => {
      if (!effectiveArg || effectiveArg.kind === "FIELD") {
        return field ? sampleNumeric(field, row, valueOf) : "0";
      }
      const record: Record<string, unknown> = {};
      for (const f of fields) {
        record[f.key] = Number(sampleNumeric(f, row, valueOf));
      }
      const evaluated = evalRowValue(effectiveArg, record);
      return typeof evaluated === "number"
        ? String(evaluated) : "0";
    }), kind, patternScale(columnFormat));
  if (value === null) return "—";
  return locale.startsWith("en") && !columnFormat
    ? formatDecimalLocale(value, locale)
    : formatDecimalPattern(value, columnFormat ?? "#,##0.##")
      ?? value;
}

/** RG-PAG-001: distance from the scroll container's real bottom at
 * which the next cursor page loads. The window estimate alone is not
 * a safe trigger: grouped rendering has no total spacer (scrollHeight
 * covers loaded rows only) and real rows are shorter than
 * PAGELESS_ROW_HEIGHT, so win.end never reached loaded-20 at the
 * true bottom and a 300-row report stranded at 200 (QA28-E-4). */
export const PAGELESS_LOAD_MORE_THRESHOLD_PX = 480;

export function shouldLoadMorePageless(input: {
  hasNext: boolean;
  loading: boolean;
  loaded: number;
  windowEnd: number;
  /** Fresh DOM distance to the bottom; null when unmeasured. */
  distanceToBottomPx: number | null;
}): boolean {
  if (!input.hasNext || input.loading) return false;
  if (input.windowEnd >= input.loaded - 20) return true;
  return input.distanceToBottomPx !== null
    && input.distanceToBottomPx <= PAGELESS_LOAD_MORE_THRESHOLD_PX;
}

/** Idempotent cursor append: a page fetched for a cursor that is no
 * longer current (duplicate in-flight request, or a stale page from
 * before a search/sort reset) must not duplicate or shift rows. */
export function appendPagelessRows<T>(
  prevRows: T[],
  prevCursor: string | null,
  requestedCursor: string,
  pageRows: T[],
): T[] {
  return prevCursor !== requestedCursor
    ? prevRows
    : [...prevRows, ...pageRows];
}

/** Server row feed contract (POST /pageless/rows): cursor keyset,
 * one page at a time, totals over the whole filtered set. */
export type PagelessFeedRequest = {
  cursor?: string | null;
  pageSize?: number;
  search?: string;
  sort?: { field: string; direction: "ASC" | "DESC" } | null;
  includeTotals?: boolean;
  /** T2 per-table runtime query by element key: that table's
   * own filter text and sort (grouped sort stays inside the
   * group server-side). The answer lands in tableRows[key]. */
  tableQueries?: Record<string, {
    search?: string;
    sort?: { field: string; direction: "ASC" | "DESC" } | null;
  }>;
};

export type PagelessFeedPage = {
  mode: string;
  rows: Record<string, unknown>[];
  nextCursor: string | null;
  totalCount: number;
  maskedFields: string[];
  totals: Record<string, unknown>;
  totalsTruncated: boolean;
  /** PARITY28-B own-dataset table feeds by element key. */
  tableRows?: Record<string, {
    rows: Record<string, unknown>[];
    totalCount: number;
    maskedFields: string[];
    totals: Record<string, unknown>;
    truncated: boolean;
    mode: string;
  }>;
};

export type PagelessFeedFn = (
  definition: import("./reportTypes").ReportDefinition,
  parameters: Record<string, unknown>,
  request: PagelessFeedRequest,
) => Promise<PagelessFeedPage>;

/** Format one real feed cell. Numbers arrive as decimal strings
 * (exact), dates ISO; masked fields render as bullets, never the
 * underlying value (the server already sent null). */
export function formatPagelessCell(
  field: DatasetField | undefined,
  value: unknown,
  masked = false,
  locale = intlLocale(),
): string {
  if (masked) return "•••";
  if (value == null || value === "") return "—";
  switch (field?.type) {
    case "MONEY":
    case "NUMBER":
      return formatDecimalLocale(value, locale);
    case "DATE":
    case "DATETIME": {
      const m = /^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}):(\d{2}))?/
        .exec(String(value));
      if (!m) return String(value);
      const date = new Date(Date.UTC(
        Number(m[1]), Number(m[2]) - 1, Number(m[3]),
        Number(m[4] ?? 0), Number(m[5] ?? 0)));
      const day = new Intl.DateTimeFormat(locale, {
        day: "2-digit", month: "2-digit", year: "numeric",
        timeZone: "UTC",
      }).format(date);
      return field?.type === "DATETIME"
        ? day + " " + m[4] + ":" + m[5] : day;
    }
    case "BOOLEAN": {
      const yes = value === true || value === "true";
      return modelMessages[locale.startsWith("en") ? "en" : "vi"][
        yes ? "reportDesigner.boolYes" : "reportDesigner.boolNo"];
    }
    default:
      return String(value);
  }
}

/** Exact vi-VN decimal formatting from the server string: group
 * the integer part with "." and keep the fraction digits as sent
 * (trailing zeros trimmed). A float round-trip would silently
 * round amounts beyond 2^53 and fractions beyond 2 digits. */
export function formatDecimalVi(value: unknown): string {
  const text = String(value).trim();
  const match = /^(-?)(\d+)(?:\.(\d+))?$/.exec(text);
  if (!match) {
    const n = Number(value);
    return Number.isFinite(n)
      ? new Intl.NumberFormat("vi-VN",
        { maximumFractionDigits: 2 }).format(n)
      : text;
  }
  const [, sign, intPart, fracRaw] = match;
  const grouped = intPart.replace(/^0+(?=\d)/, "")
    .replace(/\B(?=(\d{3})+(?!\d))/g, ".");
  const frac = (fracRaw ?? "").replace(/0+$/, "");
  return sign + grouped + (frac ? `,${frac}` : "");
}

/** Exact decimal formatting honouring locale grouping (vi: 1.234,5;
 * en: 1,234.5) without a float round-trip. */
export function formatDecimalLocale(
  value: unknown, locale = intlLocale(),
): string {
  if (!locale.startsWith("en")) return formatDecimalVi(value);
  const text = String(value).trim();
  const match = /^(-?)(\d+)(?:\.(\d+))?$/.exec(text);
  if (!match) {
    const n = Number(value);
    return Number.isFinite(n)
      ? new Intl.NumberFormat(locale,
        { maximumFractionDigits: 2 }).format(n)
      : text;
  }
  const [, sign, intPart, fracRaw] = match;
  const grouped = intPart.replace(/^0+(?=\d)/, "")
    .replace(/\B(?=(\d{3})+(?!\d))/g, ",");
  const frac = (fracRaw ?? "").replace(/0+$/, "");
  return sign + grouped + (frac ? `.${frac}` : "");
}

/** Footer total from the server (decimal string or count). */
export function formatPagelessTotal(
  value: unknown, locale = intlLocale(),
): string {
  if (value == null) return "—";
  return formatDecimalLocale(value, locale);
}
