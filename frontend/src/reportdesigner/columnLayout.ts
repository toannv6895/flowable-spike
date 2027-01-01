import { modelT } from "./messages/modelT";
import { DONG_SIGN, DONG_SUFFIX } from "./messages/searchKeywords";
import { formatDecimalPattern } from "./decimal";
import type {
  ColumnGroup, DatasetField, Expression, OverflowPolicy, ReportElement,
  TableColumn, TableWrapMode,
} from "./reportTypes";

/**
 * Pure column-layout solver, mirror of the server
 * ReportColumnLayout/ReportTableLayout. Canvas, pageless view and
 * local validation all read this one result; the server re-solves
 * with a 1pt quantum at compile time, so printed geometry can differ
 * by at most the rounding residue dumped into the last flex column.
 * Overflow inside the declared policy is an error, never a silent cut.
 */

export type ColumnAlign = "LEFT" | "CENTER" | "RIGHT" | "JUSTIFY";

export type ColumnLeaf = {
  key: string;
  column: TableColumn;
  xMm: number;
  widthMm: number;
  minMm: number;
  align: ColumnAlign;
  headerAlign: ColumnAlign | "JUSTIFY";
  verticalAlign: "TOP" | "MIDDLE" | "BOTTOM";
  wrapMode: TableWrapMode;
  /** Resolved header wrap (headerWrapMode ?? wrapMode). */
  headerWrapMode: TableWrapMode;
  numeric: boolean;
  /** Body cells may wrap (text); numeric/date cells never split. */
  wrap: boolean;
  headerWrap: boolean;
  headerLines: number;
  headerFontPt: number;
  page: number;
};

export type ColumnSpan = {
  key: string;
  label: string;
  depth: number;
  xMm: number;
  widthMm: number;
  page: number;
  align: ColumnAlign;
  headerWrapMode: TableWrapMode;
  headerLines: number;
  headerFontPt: number;
};

export type ColumnDiagnostic = {
  code: string;
  error: boolean;
  message: string;
};

export type ColumnLayout = {
  ok: boolean;
  leaves: ColumnLeaf[];
  spans: ColumnSpan[];
  pages: string[][];
  /** Row-number (STT) column reserved inside the usable width, so
   *  header/body/footer/group share one x/width source. */
  rowNumberMm: number;
  totalMm: number;
  usableMm: number;
  leftoverMm: number;
  landscapeSuggested: boolean;
  diagnostics: ColumnDiagnostic[];
};

const NUMBER_FORMATS = new Set(["#,##0", "#,##0.##", "#,##0.00",
  "#,##0;(#,##0)", "#,##0;[Red](#,##0)", "0.00%",
  "0.0%", `#,##0 ${DONG_SIGN}`, `#,##0" ${DONG_SUFFIX}"`]);
export const REPORT_DATE_FORMATS = new Set(["dd/MM/yyyy", "dd/MM/yyyy HH:mm",
  "dd/MM/yyyy HH:mm:ss", "yyyy-MM-dd", "HH:mm", "HH:mm:ss",
  "dd-MM-yyyy", "dd-MM-yyyy HH:mm", "yyyy/MM/dd", "MM/dd/yyyy",
  "dd/MM/yy", "dd.MM.yyyy"]);
const DATE_FORMATS = REPORT_DATE_FORMATS;

/** Mirror of server dynamicFormat: per-field format wins, template
 *  format only within its type family, else a type default. */
export function dynamicFormat(
  templateFormat: string | undefined, field: DatasetField,
): string | undefined {
  if (field.format) return field.format;
  const numeric = field.type === "NUMBER" || field.type === "MONEY";
  const dated = field.type === "DATE" || field.type === "DATETIME";
  if (templateFormat
    && ((numeric && NUMBER_FORMATS.has(templateFormat))
      || (dated && DATE_FORMATS.has(templateFormat)))) {
    return templateFormat;
  }
  if (field.type === "MONEY") return "#,##0";
  if (field.type === "NUMBER") return "#,##0.##";
  if (field.type === "DATE") return "dd/MM/yyyy";
  if (field.type === "DATETIME") return "dd/MM/yyyy HH:mm";
  return undefined;
}

const EPS = 1e-9;
/** Default total horizontal cell padding, mm (4pt + 4pt). */
export const DEFAULT_CELL_PADDING_MM = 8 * 25.4 / 72;

/**
 * Real text measurement for the print font (DejaVu Sans, the family
 * the Jasper compiler embeds). In the browser this is canvas
 * measureText at 100px scaled to pt/mm; under node/tests a calibrated
 * DejaVu advance table is used. Either way the solver measures words,
 * never a flat mm-per-character estimate: that estimate is what let
 * "Số lượng" at 18mm be called one line while print wrapped it.
 */
const measureCache = new Map<string, number>();
let canvasCtx: CanvasRenderingContext2D | null | undefined;

function glyphEm(ch: string): number {
  const cp = ch.codePointAt(0) ?? 0;
  if (cp >= 0x300 && cp <= 0x36f) return 0; // combining marks
  if (ch === " ") return 0.31;
  if ("iljtf.,:;|'()[]".includes(ch)) return 0.34;
  if ("mwMW".includes(ch)) return 0.94;
  if (ch >= "0" && ch <= "9") return 0.64;
  if (cp >= 0x2e80) return 1.0; // CJK / wide
  if (ch >= "A" && ch <= "Z") return 0.74;
  return 0.63;
}

export function measureTextMm(text: string, bold = true,
  sizePt = 9): number {
  const key = `${bold ? "b" : "r"}${sizePt}:${text}`;
  const cached = measureCache.get(key);
  if (cached !== undefined) return cached;
  let mmValue: number | null = null;
  if (typeof document !== "undefined") {
    if (canvasCtx === undefined) {
      try {
        canvasCtx = document.createElement("canvas").getContext("2d");
      } catch { canvasCtx = null; }
    }
    if (canvasCtx) {
      canvasCtx.font = `${bold ? 700 : 400} 100px `
        + `"DejaVu Sans", sans-serif`;
      const px = canvasCtx.measureText(text).width;
      if (px > 0) mmValue = px / 100 * sizePt * 25.4 / 72;
    }
  }
  if (mmValue === null) {
    const em = [...text].reduce((sum, ch) => sum + glyphEm(ch), 0);
    mmValue = em * (bold ? 1.09 : 1) * sizePt * 25.4 / 72;
  }
  measureCache.set(key, mmValue);
  return mmValue;
}

const plainText = (text: string) =>
  (text ?? "").normalize("NFC");

/** Word-boundary header wrap, measured: greedy words per line, a
 *  token wider than the cell breaks by measured characters,
 *  explicit newlines force a line. Mirror of the server. */
/** Header safety grows with font size (BE mirror
 *  ReportIntrinsicSizing.headerSafetyMm): flat 0.8mm
 *  under-measured 14.4pt headers by 5-10% (G2 case06). */
export function headerSafetyMm(headerFontPt = 9): number {
  return 0.8 + Math.max(0, headerFontPt - 9) * 0.3;
}

export function headerLines(label: string, widthMm: number,
  cellPaddingMm = DEFAULT_CELL_PADDING_MM,
  headerFontPt = 9): number {
  if (!(label ?? "").trim()) return 1;
  const available = Math.max(1, widthMm - cellPaddingMm
    - headerSafetyMm(headerFontPt));
  let lines = 0;
  for (const paragraph of label.split("\n")) {
    const plain = plainText(paragraph).trim();
    if (!plain) { lines += 1; continue; }
    let paragraphLines = 1;
    let lineMm = 0;
    for (const word of plain.split(/\s+/)) {
      const wordMm = measureTextMm(word, true, headerFontPt);
      if (wordMm > available + EPS) {
        if (lineMm > 0) { paragraphLines += 1; lineMm = 0; }
        let rest = [...word];
        while (rest.length > 0) {
          let take = 0;
          let takeMm = 0;
          while (take < rest.length) {
            const chMm = measureTextMm(rest[take], true,
              headerFontPt);
            if (take > 0 && takeMm + chMm > available + EPS) break;
            takeMm += chMm;
            take += 1;
          }
          rest = rest.slice(Math.max(1, take));
          if (rest.length > 0) paragraphLines += 1;
          else lineMm = takeMm;
        }
        continue;
      }
      const needed = lineMm === 0 ? wordMm
        : lineMm + measureTextMm(" ", true, headerFontPt)
          + wordMm;
      if (needed > available + EPS) {
        paragraphLines += 1;
        lineMm = wordMm;
      } else {
        lineMm = needed;
      }
    }
    lines += paragraphLines;
  }
  return Math.max(1, lines);
}

/** Representative formatted value whose measured width floors a
 *  column, so a money/quantity/date cell never has to wrap mid-value
 *  or clip a digit at its minimum width. */
const FORMAT_SAMPLE: Record<string, string> = {
  "#,##0": "12.345.678",
  "#,##0.00": "12.345,67",
  "#,##0.##": "1.234,56",
  "0.00%": "100,00%",
  "0.0%": "100,0%",
  "dd/MM/yyyy": "25/12/2026",
  "yyyy-MM-dd": "2026-12-25",
  "dd/MM/yyyy HH:mm": "25/12/2026 23:59",
  "dd/MM/yyyy HH:mm:ss": "25/12/2026 23:59:59",
  "HH:mm": "23:59",
};

export function formatSample(format?: string): string | undefined {
  if (!format) return undefined;
  if (FORMAT_SAMPLE[format]) return FORMAT_SAMPLE[format];
  if (format.includes(DONG_SIGN)) return `12.345.678 ${DONG_SIGN}`;
  if (format.includes(DONG_SUFFIX)) return `12.345.678 ${DONG_SUFFIX}`;
  if (format.includes("%")) return "100,00%";
  if (format.includes("#")) return "12.345.678";
  return undefined;
}

/**
 * Min-content floor of a column (CSS table min-content semantics):
 * the header's longest word and a representative formatted value,
 * both measured, plus the cell padding print will use. This floor
 * is a real minimum: a column authored narrower is raised to it and
 * shrink/flex redistributes, unless the column is fixed or the
 * author declared an explicit minWidth (their decision wins).
 */
export function columnContentMinMm(
  column: TableColumn, field?: DatasetField,
  cellPaddingMm = DEFAULT_CELL_PADDING_MM,
): number {
  const words = plainText(column.label ?? "").split(/\s+/)
    .filter(Boolean);
  const longestWordMm = words.reduce(
    (max, word) => Math.max(max, measureTextMm(word, true)), 0);
  let needed = longestWordMm + cellPaddingMm;
  const sample = formatSample(column.format ?? field?.format)
    ?? (field?.type === "MONEY" ? FORMAT_SAMPLE["#,##0"]
      : field?.type === "NUMBER" ? FORMAT_SAMPLE["#,##0.##"]
      : field?.type === "DATE" ? FORMAT_SAMPLE["dd/MM/yyyy"]
      : field?.type === "DATETIME"
        ? FORMAT_SAMPLE["dd/MM/yyyy HH:mm"]
      : field?.type === "BOOLEAN" ? modelT("reportDesigner.no") : undefined);
  if (sample) {
    needed = Math.max(needed,
      measureTextMm(sample, false) + cellPaddingMm);
  }
  const floor = Math.max(5, Math.min(45, needed));
  return Math.round(floor * 10) / 10;
}

/** Server-mirror name: floor from label + format only. The
 *  preferred width no longer caps the floor (that cap is what let
 *  narrow columns stay broken); fixed/explicit-min opt out. */
export function contentMinMm(label: string, _preferredMm: number,
  format?: string, cellPaddingMm = DEFAULT_CELL_PADDING_MM): number {
  return columnContentMinMm(
    { label, format } as TableColumn, undefined, cellPaddingMm);
}

export function wrapModeOf(column: TableColumn): TableWrapMode {
  return column.wrapMode
    ?? (column.allowWrap === false ? "CLIP" : "WRAP");
}

/** Header wrap resolves independently of the detail wrapMode;
 *  absent headerWrapMode inherits it (server mirror). */
export function headerWrapModeOf(
  column: TableColumn,
): TableWrapMode {
  return column.headerWrapMode ?? wrapModeOf(column);
}

export function groupHeaderWrapModeOf(
  group: ColumnGroup,
): TableWrapMode {
  return group.headerWrapMode ?? "WRAP";
}


export function isNumericField(field?: DatasetField): boolean {
  return field?.type === "NUMBER" || field?.type === "MONEY";
}

/** A column whose cells are formatted values (money/number/date,
 *  including computed expressions like qty * price with a money
 *  format and no dataset field of their own). Such cells must
 *  never be ellipsised by default: the solver expands the column
 *  to the formatted maximum and rendering scales the font as the
 *  last resort, mirroring the print SCALE_FONT contract. Only an
 *  explicit ELLIPSIS/CLIP wrapMode may cut them. */
export function isFormattedValueColumn(
  column: TableColumn, field?: DatasetField,
): boolean {
  if (isNumericField(field) || field?.type === "DATE"
      || field?.type === "DATETIME") return true;
  const format = column.format ?? field?.format;
  return !!format && (format.includes("#") || format.includes("%")
    || format.includes("yyyy") || format.includes("HH:mm"));
}

/** Shared cell class for canvas + Pageless: explicit ELLIPSIS/CLIP
 *  is honoured, wrapping text wraps, formatted values stay on one
 *  line without an ellipsis (solver width + font scale instead). */
export function cellClassOf(leaf: ColumnLeaf): string {
  if (leaf.wrapMode === "ELLIPSIS") return "rd-cell-ellipsis";
  if (leaf.wrapMode === "CLIP") return "rd-cell-clip";
  if (leaf.numeric) return "rd-cell-num";
  return leaf.wrap ? "rd-cell-wrap" : "rd-cell-ellipsis";
}

/** Font size (pt) that fits the text inside the column at the print
 *  cell padding, scaling down from the authored size only when
 *  the solved column is still too narrow (fixed/authored widths,
 *  or more formatted columns than the page can fund). Never
 *  scales up; floor keeps digits legible instead of clipped. */
export function fitFontSizePt(text: string, widthMm: number,
  basePt = 9, bold = false,
  cellPaddingMm = DEFAULT_CELL_PADDING_MM): number {
  if (!text || !(widthMm > 0)) return basePt;
  const available = widthMm - cellPaddingMm - 0.4;
  if (available <= 0) return Math.min(basePt, 5.5);
  const measured = measureTextMm(text, bold, basePt);
  if (measured <= available) return basePt;
  return Math.max(5.5,
    Math.floor(basePt * available / measured * 10) / 10);
}

/** Authored align wins; otherwise derive from the field type so
 *  quantity/price/amount columns are right-aligned everywhere
 *  (canvas, Pageless, footer) without per-surface defaults. */
export function effectiveAlign(
  column: TableColumn, field?: DatasetField,
): ColumnAlign {
  if (column.align) return column.align;
  const format = column.format ?? field?.format;
  if (isNumericField(field)
      || (format && (format.includes("#") || format.includes("%")))) {
    return "RIGHT";
  }
  if (field?.type === "BOOLEAN" || field?.type === "DATE"
      || field?.type === "DATETIME"
      || (format && (format.includes("yyyy")
        || format.includes("HH:mm")))) return "CENTER";
  return "LEFT";
}


export const DEFAULT_REPORT_TIMEZONE = "Asia/Ho_Chi_Minh";

/** One datetime semantics (robert4), mirror of server ReportMath:
 *  offset/Z values convert into the report timezone, naive values
 *  are wall time in that zone, DATE is its calendar date. */
export function reportDateParts(
  value: unknown, timezone = DEFAULT_REPORT_TIMEZONE,
): { y: string; mo: string; d: string; h: string; mi: string;
     sec: string } | null {
  const text = String(value).trim();
  const naive = /^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}):(\d{2})(?::(\d{2}))?)?$/
    .exec(text);
  if (naive) {
    return { y: naive[1], mo: naive[2], d: naive[3],
      h: naive[4] ?? "00", mi: naive[5] ?? "00",
      sec: naive[6] ?? "00" };
  }
  const ms = Date.parse(text);
  if (!Number.isFinite(ms)) return null;
  try {
    const parts = new Intl.DateTimeFormat("en-GB", {
      timeZone: timezone || DEFAULT_REPORT_TIMEZONE,
      year: "numeric", month: "2-digit", day: "2-digit",
      hour: "2-digit", minute: "2-digit", second: "2-digit",
      hourCycle: "h23",
    }).formatToParts(new Date(ms));
    const get = (t: string) =>
      parts.find((x) => x.type === t)?.value ?? "00";
    return { y: get("year"), mo: get("month"), d: get("day"),
      h: get("hour"), mi: get("minute"), sec: get("second") };
  } catch {
    return null;
  }
}

/** Expand an allowlisted date pattern; unknown patterns return
 *  null so callers fall back visibly instead of silently. */
export function formatReportDatePattern(
  pattern: string, value: unknown,
  timezone = DEFAULT_REPORT_TIMEZONE,
): string | null {
  if (!REPORT_DATE_FORMATS.has(pattern)) return null;
  const p = reportDateParts(value, timezone);
  if (!p) return null;
  return pattern
    .replace("yyyy", p.y).replace("yy", p.y.slice(2))
    .replace("MM", p.mo).replace("dd", p.d)
    .replace("HH", p.h).replace("mm", p.mi)
    .replace("ss", p.sec);
}

/** Format one cell value with the column format (the same presets
 *  the properties panel offers). Unknown patterns fall back to a
 *  plain vi-VN rendering; dates accept ISO strings. */
export function formatCellValue(
  format: string | undefined, field: DatasetField | undefined,
  value: unknown, timezone = DEFAULT_REPORT_TIMEZONE,
): string {
  if (value == null || value === "") return "—";
  const pattern = format ?? field?.format
    ?? (field?.type === "NUMBER" ? "#,##0.##"
      : field?.type === "MONEY" ? "#,##0" : undefined);
  if (field?.type === "BOOLEAN") {
    return value === true || value === "true" ? modelT("reportDesigner.yes") : modelT("reportDesigner.no");
  }
  if (field?.type === "DATE" || field?.type === "DATETIME"
      || (pattern && DATE_FORMATS.has(pattern))) {
    const parts = reportDateParts(value, timezone);
    if (!parts) return String(value);
    if (pattern) {
      const formatted = formatReportDatePattern(
        pattern, value, timezone);
      if (formatted !== null) return formatted;
    }
    const date = `${parts.d}/${parts.mo}/${parts.y}`;
    return field?.type === "DATETIME"
      ? `${date} ${parts.h}:${parts.mi}` : date;
  }
  // S10: exact decimal formatting. Number(value) rounded
  // totals beyond 2^53 (987.653.461.680.111,61 -> ...,6).
  if ((isNumericField(field)
        || (pattern && NUMBER_FORMATS.has(pattern))
        || pattern?.includes("#") || pattern?.includes("%"))
      && pattern) {
    const text = formatDecimalPattern(value, pattern);
    if (text !== null) {
      if (pattern.includes("₫")) return `${text} ₫`;
      const quoted = /"([^"]*)"\s*$/.exec(pattern);
      return quoted ? text + quoted[1] : text;
    }
  }
  return String(value);
}

/** Expand the dynamic template; sensitive/explicit fields excluded
 *  with a count-only diagnostic (no key/label leak). */
export function expandColumns(
  columns: TableColumn[], fields: DatasetField[],
): { columns: TableColumn[]; diagnostics: ColumnDiagnostic[] } {
  const explicit = new Set<string>();
  const collectRefs = (expr: TableColumn["expression"]): void => {
    if (expr.kind === "FIELD" && expr.ref && expr.ref !== "*") {
      explicit.add(expr.ref);
    }
    for (const arg of expr.args ?? []) collectRefs(arg);
  };
  for (const c of columns) {
    if (!c.dynamic) collectRefs(c.expression);
  }
  const out: TableColumn[] = [];
  const diagnostics: ColumnDiagnostic[] = [];
  for (const column of columns) {
    if (!column.dynamic) {
      out.push(column);
      continue;
    }
    let excluded = 0;
    for (const field of fields) {
      if (field.sensitive || explicit.has(field.key)) {
        excluded++;
        continue;
      }
      const expanded: TableColumn = {
        ...column, dynamic: undefined, footerExpression: undefined,
        groupFooterExpression: undefined, key: field.key,
        label: field.label, format: dynamicFormat(column.format, field),
        expression: { kind: "FIELD", ref: field.key },
      };
      // The template's align describes the template, not every
      // expanded field: derive align from the type and let text
      // columns absorb surplus. Width is NOT raised to a type
      // floor: the server keeps the template preferred width and
      // only floors the shrink minimum at contentMinMm (capped at
      // preferred), so canvas/Pageless/PDF solve identically.
      expanded.align = effectiveAlign(
        { ...expanded, align: undefined }, field);
      if (!expanded.minWidth) {
        const preferred = expanded.preferredWidth?.value
          ?? expanded.width.value;
        expanded.minWidth = { value: contentMinMm(
          expanded.label, preferred, expanded.format), unit: "mm" };
      }
      if (expanded.flexWeight === undefined
          && field.type === "STRING") {
        expanded.flexWeight = 1;
      }
      out.push(expanded);
    }
    if (excluded > 0) {
      diagnostics.push({ code: "DYNAMIC_EXCLUDED", error: false,
        message: modelT("reportDesigner.columnDynamicExcluded",
          [excluded]) });
    }
  }
  return { columns: out, diagnostics };
}

type Spec = {
  column: TableColumn;
  field?: DatasetField;
  min: number;
  base: number;
  priority: number;
};

/** Intrinsic segments (mirror of server ReportIntrinsicSizing):
 *  break after - / _ \ : ; , and before ( [ {, never between two
 *  digits, so SKU HD-2026/001-A floors at its longest segment
 *  while 987.654.321.000 and 31/12/2026 stay whole. */
export function intrinsicSegments(text: string): string[] {
  const out: string[] = [];
  let current = "";
  const flush = () => {
    if (current) { out.push(current); current = ""; }
  };
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (/\s/.test(c)) { flush(); continue; }
    if ("([{".includes(c) && current) flush();
    current += c;
    const next = text[i + 1];
    const betweenDigits = i > 0 && /\d/.test(text[i - 1])
      && next !== undefined && /\d/.test(next);
    if ("-/_\\:;,".includes(c) && next !== undefined
        && !/\s/.test(next) && !betweenDigits) flush();
  }
  flush();
  return out;
}

/** Measured content for one column (mm, padding included),
 *  mirror of server ReportContentProfile.ColumnContent. */
export type ColumnContent = {
  desiredMm: number;
  floorMm: number;
  numeric: boolean;
  headerMm?: number;
  /** One-line header width at the 7.5pt shrink floor;
   *  0/absent when even that exceeds the 50mm feasible cap
   *  (cap applies at the floor size, not authored size:
   *  a 54mm@9pt header fits one line at 7.5pt in 47.5mm). */
  headerFitMm?: number;
  headerFloorMm?: number;
  /** Desired/floor come from the header alone (no measured
   *  rows): funds header geometry like print, but must never
   *  earn CONTENT_UNDERFUNDED, which is about measured values. */
  headerOnly?: boolean;
};

export function shrinkPriorityOf(
  column: TableColumn, field?: DatasetField,
): number {
  if (column.shrinkPriority !== undefined) {
    return Math.max(0, Math.min(2, column.shrinkPriority));
  }
  const format = column.format ?? field?.format;
  const numeric = isNumericField(field)
    || field?.type === "DATE" || field?.type === "DATETIME"
    || (format !== undefined && (format.includes("#")
      || format.includes("%") || format.includes("yyyy")));
  if (numeric) return 0;
  return wrapModeOf(column) === "WRAP" ? 2 : 1;
}

/**
 * Evaluate a detail expression against one data row for width
 * profiling. Computed columns (qty * price, amount * tax rate)
 * have no dataset field of their own; profiling only the field
 * ref left them at header width, which is how Thành tiền /
 * Tiền thuế ellipsised while plain field columns expanded.
 * Aggregates/variables/parameters return undefined (footer
 * totals are profiled separately below).
 */
/** PrintWhen comparisons: server compares typed values, the
 *  feed carries decimal strings; "5" must equal literal 5. */
function looseEqual(a: unknown, b: unknown): boolean {
  if (a === b) return true;
  if (a == null || b == null) return false;
  const na = Number(a);
  const nb = Number(b);
  if (Number.isFinite(na) && Number.isFinite(nb)
      && String(a).trim() !== "" && String(b).trim() !== "") {
    return na === nb;
  }
  return String(a) === String(b);
}

export function evalRowValue(
  expr: Expression | undefined, row: Record<string, unknown>,
  parameters: Record<string, unknown> = {},
): unknown {
  if (!expr) return undefined;
  switch (expr.kind) {
    case "FIELD": return expr.ref ? row[expr.ref] : undefined;
    case "PARAMETER":
      return expr.ref ? parameters[expr.ref] : undefined;
    case "LITERAL": return expr.value ?? undefined;
    case "BINARY": {
      const args = expr.args ?? [];
      if (expr.operator === "NOT") {
        const v = evalRowValue(args[0], row, parameters);
        return v === undefined ? undefined : !v;
      }
      const a = evalRowValue(args[0], row, parameters);
      const b = evalRowValue(args[1], row, parameters);
      if (a === undefined || b === undefined) return undefined;
      switch (expr.operator) {
        case "ADD": return Number(a) + Number(b);
        case "SUBTRACT": return Number(a) - Number(b);
        case "MULTIPLY": return Number(a) * Number(b);
        case "DIVIDE": return Number(b) ? Number(a) / Number(b)
          : undefined;
        case "EQ": return looseEqual(a, b);
        case "NE": return !looseEqual(a, b);
        case "GT": return Number(a) > Number(b);
        case "GTE": return Number(a) >= Number(b);
        case "LT": return Number(a) < Number(b);
        case "LTE": return Number(a) <= Number(b);
        case "AND": return Boolean(a) && Boolean(b);
        case "OR": return Boolean(a) || Boolean(b);
        default: return undefined;
      }
    }
    case "FUNCTION": {
      const args = expr.args ?? [];
      if (expr.function === "COALESCE") {
        for (const arg of args) {
          const v = evalRowValue(arg, row, {});
          if (v !== undefined && v !== null && v !== "") return v;
        }
        return undefined;
      }
      if (expr.function === "ABS" || expr.function === "ROUND") {
        const v = evalRowValue(args[0], row, parameters);
        if (typeof v !== "number" || !Number.isFinite(v)) {
          return undefined;
        }
        return expr.function === "ABS" ? Math.abs(v) : Math.round(v);
      }
      return undefined;
    }
    case "CONDITIONAL": {
      const args = expr.args ?? [];
      const cond = evalRowValue(args[0], row, parameters);
      if (cond === undefined) return undefined;
      return evalRowValue(cond ? args[1] : args[2], row, parameters);
    }
    default: return undefined;
  }
}

/** Aggregate one footer/group-footer expression over rows.
 *  FUNCTION aggregate (SUM..VARIANCE) over a field or computed
 *  argument; anything else falls back to summing the detail
 *  expression (the historical footer shape). */
function aggregateForProfile(
  expr: Expression | undefined, detail: Expression,
  rows: Record<string, unknown>[],
): number | undefined {
  const fn = expr?.kind === "FUNCTION" ? expr.function : "SUM";
  // PAIRED28-C3 F2: legacy SUM(FIELD columnKey) on a computed
  // column aggregates the detail expression values.
  const rawArg = expr?.kind === "FUNCTION" && expr.args?.[0]
    ? expr.args[0] : detail;
  const arg = rawArg.kind === "FIELD"
      && detail.kind !== "FIELD"
    ? detail : rawArg;
  const values: number[] = [];
  for (const row of rows) {
    const v = evalRowValue(arg, row, {});
    const n = typeof v === "number" ? v
      : typeof v === "string" && v.trim() !== "" ? Number(v) : NaN;
    if (Number.isFinite(n)) values.push(n);
  }
  if (!values.length) return undefined;
  switch (fn) {
    case "COUNT": return values.length;
    case "AVERAGE":
      return values.reduce((a, b) => a + b, 0) / values.length;
    case "MIN": return Math.min(...values);
    case "MAX": return Math.max(...values);
    case "DISTINCT_COUNT": return new Set(values).size;
    case "VARIANCE":
    case "STDDEV": {
      const mean = values.reduce((a, b) => a + b, 0)
        / values.length;
      const variance = values.reduce(
        (acc, v) => acc + (v - mean) ** 2, 0) / values.length;
      return fn === "VARIANCE" ? variance : Math.sqrt(variance);
    }
    default: return values.reduce((a, b) => a + b, 0);
  }
}

export type ContentProfileOptions = {
  /** Grand totals by column key from the server feed: the footer
   *  cell can be wider than any loaded detail row. */
  footerTotals?: Record<string, unknown>;
  /** Group field keys (outer first): per-group subtotals are
   *  profiled at every prefix level, so Cộng <group> cells fund
   *  their column too, not only the grand total. */
  groupFields?: string[];
};

/**
 * Content profile from rows that will print (sample rows in the
 * designer, loaded rows in Pageless; the server profiles the full
 * dataset at export). Numbers/dates/one-line text use the maximum
 * formatted width over detail + group footer + grand footer +
 * header, wrapping text the p95. A formatted column floor is its
 * full desired width: shrinking below it ellipsises digits, so
 * the solver takes the space from wrapping text instead and
 * reports overflow when even that cannot fund it.
 */
const clampFontPt = (pt: number) => Math.max(6, Math.min(24, pt));

/** Shrink a wrapping header toward one line (or one line
 *  fewer when one line is unreachable), never below the 9pt
 *  readable floor (7.5pt, dense-invoice size) and never when
 *  the floor still wraps. Only
 *  called when total one-line header demand exceeds usable. */
export function fitHeaderFontPt(label: string, widthMm: number,
  cellPaddingMm: number, authoredPt: number): number {
  if (authoredPt <= 7.5 || !label?.trim()
      || headerLines(label, widthMm, cellPaddingMm, authoredPt) <= 1) {
    return authoredPt;
  }
  const textMm = measureTextMm(label, true, authoredPt);
  if (!(textMm > 0)) return authoredPt;
  const available = widthMm - cellPaddingMm
    - headerSafetyMm(authoredPt);
  const fitted = Math.max(7.5, Math.floor(
    authoredPt * available / textMm * 10) / 10);
  if (fitted < authoredPt
      && headerLines(label, widthMm, cellPaddingMm, fitted) <= 1) {
    return fitted;
  }
  // A header that cannot reach one line may still shed a line:
  // a 3-line header at the authored size that wraps to 2 lines
  // at the 7.5pt floor otherwise inflates the whole header row
  // for every column. Shrink only as far as the line drop
  // needs (largest size that achieves it), never below floor.
  const authoredLines = headerLines(label, widthMm,
    cellPaddingMm, authoredPt);
  if (authoredLines >= 3
      && headerLines(label, widthMm, cellPaddingMm, 7.5) <= 2) {
    for (let pt = Math.floor((authoredPt - 0.1) * 10) / 10;
        pt >= 7.5; pt = Math.round((pt - 0.1) * 10) / 10) {
      if (headerLines(label, widthMm, cellPaddingMm, pt)
          < authoredLines) {
        return pt;
      }
    }
  }
  return authoredPt;
}

export function contentProfileFromRows(
  element: ReportElement, fields: DatasetField[],
  rows: Record<string, unknown>[],
  options: ContentProfileOptions = {},
): Map<string, ColumnContent> {
  const out = new Map<string, ColumnContent>();
  const table = element.table;
  // AUTHORED still profiles: geometry stays authored, but the
  // CONTENT_UNDERFUNDED warning must fire there too (BE mirror).
  // No rows is a header-only profile, not an empty one: print
  // profiles real rows and funds a feasible one-line header, so
  // the designer without sample rows must solve the same header
  // funding instead of warning TABLE_HEADER_WRAP for columns
  // print puts on one line (S8).
  if (!table) {
    return out;
  }
  const paddingMm = 2
    * Math.max(0, Math.min(12, table.style?.cellPaddingPt ?? 4))
    * 25.4 / 72;
  // DEV-C mirror: measure at the printed table font, not 9pt.
  const fontPt = Math.max(6, Math.min(24,
    table.style?.fontSizePt ?? 9));
  const headerFontPt = Math.max(6, Math.min(24,
    (table.style as { headerFontSizePt?: number } | undefined)
      ?.headerFontSizePt ?? fontPt));
  const expanded = expandColumns(table.columns, fields).columns;
  for (const column of expanded) {
    const colFontPt = Math.max(6, Math.min(24,
      column.cell?.fontSizePt ?? fontPt));
    const colHeaderFontPt = Math.max(6, Math.min(24,
      column.headerCell?.fontSizePt ?? headerFontPt));
    const field = fields.find(
      (f) => f.key === (column.expression.ref ?? column.key));
    const numeric = shrinkPriorityOf(column, field) === 0
      || isFormattedValueColumn(column, field);
    const oneLine = numeric || wrapModeOf(column) !== "WRAP";
    const widths: number[] = [];
    let longestWord = 0;
    for (const row of rows) {
      const value = evalRowValue(column.expression, row)
        ?? (field ? row[field.key] : undefined);
      if (value == null || value === "") continue;
      const text = formatCellValue(column.format, field, value);
      if (!text || text === "—") continue;
      widths.push(measureTextMm(text, false, colFontPt) + paddingMm);
      for (const segment of intrinsicSegments(text)) {
        longestWord = Math.max(longestWord,
          measureTextMm(segment, false, colFontPt) + paddingMm);
      }
    }
    // Border pens + pt rounding safety, mirror of the server
    // HEADER_SAFETY_MM: exact-fit headers wrap in print.
    const headerFull = measureTextMm(column.label ?? "", true,
        colHeaderFontPt)
      + paddingMm + headerSafetyMm(colHeaderFontPt);
    const headerMm = headerFull <= 45 ? headerFull
      : Math.max(...(column.label ?? "").split(/\s+/)
          .map((w) => measureTextMm(w, true, colHeaderFontPt)
            + paddingMm), 5);
    const fitPt = Math.min(colHeaderFontPt, 7.5);
    const headerFitRaw = measureTextMm(column.label ?? "", true,
        fitPt) + paddingMm + headerSafetyMm(fitPt);
    const headerFitMm = headerFitRaw <= 50 ? headerFitRaw : 0;
    const headerFloor = Math.max(0,
      ...intrinsicSegments(column.label ?? "")
        .map((seg) => measureTextMm(seg, true, colHeaderFontPt)
          + paddingMm + headerSafetyMm(colHeaderFontPt)));
    if (widths.length === 0) {
      // Header-only column (no sample rows, or every value
      // null): desired is the header term print would fund,
      // formatted columns also keep their format-sample width
      // (a short date header must not shrink a date column),
      // wrapping text keeps authored width on unknown content.
      // Floor mirrors the rows-present formula without the
      // unknown content term, so funding a header never earns
      // a false FLOOR_OVERFLOW / CONTENT_UNDERFUNDED.
      const authoredMm = column.preferredWidth?.value
        ?? column.width.value;
      const headerDesired = Math.max(
        Math.min(headerMm, 45), headerFitMm);
      const desiredMm = numeric
        ? Math.max(headerDesired,
            columnContentMinMm(column, field, paddingMm))
        : Math.max(authoredMm, headerDesired);
      const floorMm = numeric
        ? Math.max(10, headerFloor)
        : Math.max(5, Math.min(28,
            Math.min(headerFloor, desiredMm)));
      out.set(column.key, {
        desiredMm: Math.ceil(desiredMm * 10) / 10,
        floorMm: Math.round(floorMm * 10) / 10,
        numeric,
        headerMm: Math.ceil(headerMm * 10) / 10,
        headerFloorMm: Math.ceil(headerFloor * 10) / 10,
        headerFitMm: Math.ceil(headerFitMm * 10) / 10,
        headerOnly: true,
      });
      continue;
    }
    widths.sort((a, b) => a - b);
    let desired = oneLine ? widths[widths.length - 1]
      : widths[Math.min(widths.length - 1,
          Math.ceil(widths.length * 0.95) - 1)];
    const footerWidth = (value: number | undefined) => {
      if (value === undefined || !Number.isFinite(value)) return;
      desired = Math.max(desired,
        measureTextMm(formatCellValue(column.format, field, value),
          true, colFontPt) + paddingMm);
    };
    if (column.footerExpression) {
      footerWidth(aggregateForProfile(
        column.footerExpression, column.expression, rows));
      const feedTotal = options.footerTotals?.[column.key];
      if (typeof feedTotal === "number") footerWidth(feedTotal);
    }
    if (column.groupFooterExpression || column.footerExpression) {
      const expr = column.groupFooterExpression
        ?? column.footerExpression;
      const groupFields = options.groupFields ?? [];
      if (groupFields.length) {
        for (let level = 0; level < groupFields.length; level++) {
          const buckets = new Map<string, Record<string, unknown>[]>();
          for (const row of rows) {
            const key = groupFields.slice(0, level + 1)
              .map((f) => String(row[f] ?? "")).join("\u0001");
            const bucket = buckets.get(key);
            if (bucket) bucket.push(row);
            else buckets.set(key, [row]);
          }
          for (const bucket of buckets.values()) {
            footerWidth(aggregateForProfile(
              expr, column.expression, bucket));
          }
        }
      } else if (column.groupFooterExpression) {
        footerWidth(aggregateForProfile(
          expr, column.expression, rows));
      }
    }
    const contentDesired = desired;
    desired = Math.max(desired, Math.min(headerMm, 45),
      headerFitMm);
    const floorMm = numeric
      ? Math.max(10, contentDesired, headerFloor)
      : Math.max(5, Math.min(28,
          Math.min(Math.max(longestWord, headerFloor), desired)));
    out.set(column.key, {
      desiredMm: Math.ceil(desired * 10) / 10,
      floorMm: Math.round(floorMm * 10) / 10,
      numeric,
      headerMm: Math.ceil(headerMm * 10) / 10,
      headerFloorMm: Math.ceil(headerFloor * 10) / 10,
      headerFitMm: Math.ceil(headerFitMm * 10) / 10,
    });
  }
  return out;
}

/** Donor keep-bound for a feasible one-line header: never
 *  steal below the width that still prints the header on one
 *  line at the 7.5pt shrink floor; when the full-size header
 *  already exceeds authored, authored itself is the bound
 *  (content profile must not starve a text column to fund
 *  numeric columns, G2 case02). BE mirror headerKeepMm. */
export function headerKeepMm(
  content: ColumnContent | undefined, authored: number,
): number {
  if (!content?.headerFitMm || content.headerFitMm <= 0) return 0;
  return Math.min(authored, content.headerFitMm);
}

export function solveTableLayout(
  element: ReportElement, fields: DatasetField[],
  landscapeUsableMm: number, usableOverrideMm = 0,
  contentProfile?: Map<string, ColumnContent>,
): ColumnLayout {
  const table = element.table;
  const rowNumberMm = table?.rowNumber?.enabled
    ? Math.min(50, Math.max(4, table.rowNumber.widthMm ?? 12)) : 0;
  // STT lives inside the authored width; leaves solve in what is
  // left. Legacy definitions without an overflow policy keep the
  // old silent rescale as an explicit shrink (server mirror).
  const policy: OverflowPolicy = table?.overflowPolicy
    ?? (rowNumberMm > 0 ? "SHRINK_PROPORTIONAL" : "DESIGN_ERROR");
  const cellPaddingMm = 2
    * Math.max(0, Math.min(12, table?.style?.cellPaddingPt ?? 4))
    * 25.4 / 72;
  // Style header size only; per-column headerCell sizes are
  // resolved per leaf below (max-of-all made group spans and
  // small-header leaves measure at the largest font).
  const usable0 = Math.max(0, usableOverrideMm > 0
    ? usableOverrideMm : element.width.value);
  const expanded = expandColumns(table?.columns ?? [], fields);
  const diagnostics: ColumnDiagnostic[] = [...expanded.diagnostics];
  const visible = expanded.columns.filter((c) => c.visible !== false);
  const hidden = expanded.columns.length - visible.length;
  if (hidden > 0) {
    diagnostics.push({ code: "HIDDEN_COLUMNS", error: false,
      message: modelT("reportDesigner.columnHidden", [hidden]) });
  }
  if (visible.length === 0 || !(usable0 > rowNumberMm)) {
    diagnostics.push({ code: "NO_VISIBLE_COLUMNS", error: true,
      message: modelT("reportDesigner.columnNoneVisible") });
    return { ok: false, leaves: [], spans: [], pages: [],
      rowNumberMm, totalMm: 0,
      usableMm: usable0, leftoverMm: 0, landscapeSuggested: false,
      diagnostics };
  }
  const fieldOf = (column: TableColumn) => fields.find(
    (f) => f.key === (column.expression.ref ?? column.key));
  const specs: Spec[] = visible.map((column) => {
    const field = fieldOf(column);
    let preferred = column.preferredWidth?.value ?? column.width.value;
    const explicitMin = column.minWidth?.value;
    if (explicitMin !== undefined && explicitMin > preferred + EPS) {
      diagnostics.push({ code: "MIN_GT_PREFERRED", error: true,
        message: modelT("reportDesigner.columnMinGtPreferred") });
      preferred = explicitMin;
    }
    const max = column.maxWidth?.value ?? 0;
    const columnPaddingMm = column.cell?.paddingPt !== undefined
      ? 2 * Math.max(0, Math.min(12, column.cell.paddingPt)) * 25.4 / 72
      : cellPaddingMm;
    const contentMin = columnContentMinMm(column, field,
      columnPaddingMm);
    if (max > 0 && (explicitMin ?? contentMin) > max + EPS
        && !column.fixed) {
      diagnostics.push({ code: "MIN_GT_MAX", error: true,
        message: modelT("reportDesigner.columnMinGtMax") });
    }
    // Min-content floor: raised unless fixed or an explicit
    // minWidth declares the author's own floor; maxWidth caps.
    // AUTHORED (panel-typed) geometry stands exactly, even below
    // the derived content floor: the floor becomes a warning
    // (CONTENT_UNDERFUNDED / fixedTooNarrow), never a silent raise
    // that makes the typed width impossible to keep (RETEST3 C2).
    let base = column.fixed || explicitMin !== undefined
        || table?.widthMode === "AUTHORED"
      ? preferred : Math.max(preferred, contentMin);
    if (max > 0 && base > max + EPS) base = max;
    const min = column.fixed ? base
      : Math.min(base, explicitMin ?? contentMin);
    return { column, field, min, base,
      priority: shrinkPriorityOf(column, field) };
  });
  // Mirror of the server: a derived floor raise must not turn a
  // legacy authored table that fits into a design error.
  if (policy === "DESIGN_ERROR"
      && specs.reduce((sum, s) => sum + s.base, 0)
        > usable0 - rowNumberMm + EPS
      && specs.reduce((sum, s) => sum
          + (s.column.preferredWidth?.value ?? s.column.width.value),
          0) <= usable0 - rowNumberMm + EPS) {
    for (const spec of specs) {
      const authored = spec.column.preferredWidth?.value
        ?? spec.column.width.value;
      if (!spec.column.fixed && spec.column.minWidth === undefined
          && spec.base > authored + EPS) {
        spec.base = authored;
        spec.min = Math.min(spec.min, authored);
      }
    }
  }
  const width = specs.map((s) => s.base);
  // Content-aware redistribution, mirror of the server solver:
  // low-content columns release surplus, money/text expand toward
  // measured content capped relative to authored width.
  // RETEST2-F: authored widths that already fit the usable
  // width with every column at/above its content floor are the
  // author's geometry — keep them exactly (45/75/60 must not
  // drift to 45/44.1/90.9). Redistribution only funds a column
  // below its floor or solves a total past usable, and then it
  // reports WIDTH_REDISTRIBUTED instead of moving silently.
  const authoredWidths = specs.map((s) =>
    s.column.preferredWidth?.value ?? s.column.width.value);
  const usableLeaves0 = Math.max(0, usable0 - rowNumberMm);
  // DEV-C mirror: AUTHORED funds feasible one-line headers
  // from donor surplus only (desired' = max(header, authored)).
  const authoredMode = table?.widthMode === "AUTHORED";
  let effectiveProfile = contentProfile;
  if (authoredMode && effectiveProfile && effectiveProfile.size > 0) {
    // Surplus only for measured content (BE mirror): no
    // spare width -> authored geometry stands exactly,
    // header funding never steals from money. A header-only
    // profile (no sample rows) instead funds feasible
    // one-line headers from donor room inside the authored
    // total (S8 fclose), fixed/total exact.
    const headerOnly = [...effectiveProfile.values()]
      .every((c) => c.headerOnly);
    const surplus = usableLeaves0
      - authoredWidths.reduce((a, b) => a + b, 0);
    if (headerOnly) {
      const adjusted = new Map(effectiveProfile);
      specs.forEach((spec, i) => {
        const c = adjusted.get(spec.column.key);
        if (!c) return;
        const authored = authoredWidths[i];
        adjusted.set(spec.column.key, { ...c,
          desiredMm: Math.max(authored,
            Math.min(c.headerMm ?? 0, 45), c.headerFitMm ?? 0),
          floorMm: Math.min(c.floorMm, authored) });
      });
      effectiveProfile = adjusted;
    } else if (surplus <= 0.05) {
      effectiveProfile = undefined;
    } else {
      const headerNeed = specs.reduce((total, spec, i) => {
        const c = effectiveProfile!.get(spec.column.key);
        if (!c) return total;
        return total + Math.max(0, Math.max(
          Math.min(c.headerMm ?? 0, 45), c.headerFitMm ?? 0)
          - authoredWidths[i]);
      }, 0);
      const scale = headerNeed > surplus
        ? surplus / headerNeed : 1;
      const adjusted = new Map(effectiveProfile);
      specs.forEach((spec, i) => {
        const c = adjusted.get(spec.column.key);
        if (!c) return;
        const authored = authoredWidths[i];
        adjusted.set(spec.column.key, { ...c,
          desiredMm: authored + scale * Math.max(0, Math.max(
            Math.min(c.headerMm ?? 0, 45), c.headerFitMm ?? 0)
            - authored),
          floorMm: Math.min(c.floorMm, authored) });
      });
      effectiveProfile = adjusted;
    }
  }
  const keepAuthored = effectiveProfile !== undefined
    && effectiveProfile.size > 0
    && authoredWidths.reduce((a, b) => a + b, 0)
      <= usableLeaves0 + EPS
    && specs.every((spec, i) => {
      const content = effectiveProfile!.get(spec.column.key);
      if ((spec.column.minWidth?.value ?? 0)
          > authoredWidths[i] + 0.05) return false;
      if (!content) return true;
      // Numeric columns must fit their measured maximum, not
      // just the scale-font floor; wrapping text only its floor.
      if (!(authoredWidths[i] >= (content.numeric
        ? content.desiredMm : content.floorMm) - 0.05)) {
        return false;
      }
      // DEV-C mirror: feasible one-line header must fit too.
      return (!content.headerMm || content.headerMm >= 45
        || authoredWidths[i] >= content.headerMm - 0.05)
        && (!content.headerFitMm
          || authoredWidths[i] >= content.headerFitMm - 0.05);
    });
  if (keepAuthored) {
    specs.forEach((spec, i) => {
      spec.base = authoredWidths[i];
      width[i] = authoredWidths[i];
    });
  }
  const contentAware = effectiveProfile !== undefined
    && effectiveProfile.size > 0 && !keepAuthored;
  if (contentAware) {
    const usableLeaves = Math.max(0, usable0 - rowNumberMm);
    const target = [...width];
    const authoredWidths = [...width];
    specs.forEach((spec, i) => {
      const content = effectiveProfile!.get(spec.column.key);
      if (!content || spec.column.fixed) return;
      const authoredWidth = width[i];
      const wrap = wrapModeOf(spec.column) === "WRAP"
        && spec.priority === 2;
      // Formatted values (priority 0) expand to their measured
      // maximum: capping at authoredWidth * 1.35 kept a narrow
      // authored Thanh tien narrow and ellipsised 85.000. The
      // page share + maxWidth still bound runaway columns;
      // wrapping text keeps the gentler cap and donates space.
      // Readable fund cap (BE mirror): a formatted column is
      // funded to at most 36mm at full font size (authored wider
      // stays); beyond that the font scales and
      // CONTENT_UNDERFUNDED warns instead of starving text.
      // A feasible one-line header (<45mm) is exempt from the
      // 36mm readable-money cap: safety margin at 10pt put
      // case07 header at 36.2mm and the cap left it wrapping.
      let cap = spec.priority === 0
        ? Math.min(usableLeaves * 0.8,
            Math.max(36, authoredWidth,
              Math.min(content.headerMm ?? 0, 45),
              content.headerFitMm ?? 0))
        : Math.min(authoredWidth * (wrap ? 1.6 : 1.35),
            usableLeaves * (wrap ? 0.5 : 0.8));
      const max = spec.column.maxWidth?.value ?? 0;
      if (max > 0) cap = Math.min(cap, max);
      const headerKeep = Math.min(
        headerKeepMm(content, authoredWidth),
        max > 0 ? max : Number.POSITIVE_INFINITY);
      const floorBound = Math.max(
        Math.min(Math.max(content.floorMm,
          content.headerFloorMm ?? 0), cap),
        Math.min(authoredWidth * 0.6, cap), headerKeep);
      target[i] = Math.max(floorBound,
        Math.min(content.desiredMm, cap));
      spec.min = Math.min(target[i], Math.max(
        Math.min(Math.max(content.floorMm,
          content.headerFloorMm ?? 0), cap),
        spec.column.minWidth !== undefined
          ? Math.min(spec.column.minWidth.value, cap) : 0,
        headerKeep));
      spec.base = target[i];
      if (target[i] < authoredWidth) width[i] = target[i];
    });
    // Fund formatted columns first by transferring from wrapping
    // / one-line text donors down to their measured floor. Pool
    // funding alone cannot do this when every column wants more
    // than authored (A5 invoice): pool is negative, tiered shrink
    // then only reaches the usable total and money stays narrow.
    // Overflow-only relax: when hard mins alone exceed the
    // usable width, wrapping-text headerKeep (one-line header
    // preference) yields to its content floor so the header
    // wraps instead of money ellipsising / OVERFLOW_CONTENT
    // (A5 invoice). Feasible tables keep the header floor.
    const moneyDesired = specs.reduce((a, sp, i) =>
      a + (sp.priority === 0 ? target[i] : 0), 0);
    const otherFloor = specs.reduce((a, sp) => a
      + (sp.priority === 0 ? 0 : Math.max(
        effectiveProfile!.get(sp.column.key)?.floorMm ?? 0,
        effectiveProfile!.get(sp.column.key)?.headerFloorMm ?? 0,
        sp.column.minWidth?.value ?? 0)), 0);
    const overflowMins = specs.reduce((a, sp) => a + sp.min, 0)
        > usableLeaves + EPS
      && moneyDesired + otherFloor <= usableLeaves + EPS;
    if (overflowMins) {
      specs.forEach((spec) => {
        if (spec.priority !== 2 || spec.column.fixed) return;
        const content = effectiveProfile!.get(spec.column.key);
        if (!content) return;
        spec.min = Math.min(spec.min, Math.max(
          content.floorMm, content.headerFloorMm ?? 0,
          spec.column.minWidth?.value ?? 0));
      });
    }
    // Money first (Report Gate: money funded first, no
    // ellipsis): formatted columns reclaim donor width before
    // header-only text recipients, which otherwise starve
    // money when every column wants more than authored.
    // Feasible tables keep the mixed proportional reclaim;
    // money-first phases only under overflow (above).
    for (const moneyPhase of overflowMins
      ? [true, false] : [null]) {
    for (const donorTier of [2, 1]) {
      const recipient = (spec: Spec, i: number) =>
        !spec.column.fixed && target[i] > width[i]
        && (moneyPhase === true
          ? spec.priority === 0
          : moneyPhase === false
            ? spec.priority !== 0
              && (((effectiveProfile!.get(spec.column.key)?.headerMm ?? 0)
                > width[i] && (effectiveProfile!.get(spec.column.key)
                  ?.headerMm ?? 0) < 45)
              || (effectiveProfile!.get(spec.column.key)
                ?.headerFitMm ?? 0) > width[i])
            : spec.priority === 0
              || ((effectiveProfile!.get(spec.column.key)?.headerMm ?? 0)
                > width[i] && (effectiveProfile!.get(spec.column.key)
                  ?.headerMm ?? 0) < 45)
              || (effectiveProfile!.get(spec.column.key)
                ?.headerFitMm ?? 0) > width[i]);
      const need = specs.reduce((total, spec, i) =>
        recipient(spec, i)
          ? total + target[i] - width[i] : total, 0);
      if (need <= EPS) break;
      // Reclaim keep-bound (BE mirror): a text donor never drops
      // below max(floor, header floor, explicit minWidth,
      // min(55% of authored, 40mm)) to fund money.
      const donorRoom = specs.map((spec, i) => {
        if (spec.priority !== donorTier || spec.column.fixed
            || spec.column.allowShrink === false) return 0;
        const content = effectiveProfile!.get(spec.column.key);
        // spec.min embeds headerKeep; money phase recomputes
        // the keep bound without it (see below).
        const keepBound = Math.max(moneyPhase && overflowMins ? 0 : spec.min,
          content?.floorMm ?? 0, content?.headerFloorMm ?? 0,
          spec.column.minWidth?.value ?? 0,
          Math.min(authoredWidths[i] * 0.55, 40),
          // Money phase: a wrappable one-line header does not
          // outrank money digits (no ellipsis); header keep
          // only bounds the header phase.
          moneyPhase && overflowMins ? 0
            : headerKeepMm(content, authoredWidths[i]));
        return Math.max(0, width[i] - keepBound);
      });
      const capacity = donorRoom.reduce((a, b) => a + b, 0);
      if (capacity <= EPS) continue;
      const moved = Math.min(need, capacity);
      specs.forEach((_spec, i) => {
        if (donorRoom[i] > EPS) {
          width[i] -= moved * donorRoom[i] / capacity;
        }
      });
      specs.forEach((spec, i) => {
        if (recipient(spec, i)) {
          width[i] += moved * (target[i] - width[i]) / need;
        }
      });
    }
    }
    let pool = usableLeaves
      - width.reduce((a, b) => a + b, 0);
    // Fund one-line headers before extreme content tails (server
    // mirror): "Số lượng" must not wrap because a money maximum
    // claimed the surplus first.
    if (pool > EPS) {
      const headerTarget = specs.map((spec, i) => Math.min(
        target[i], Math.max(
          effectiveProfile!.get(spec.column.key)?.headerMm ?? 0,
          effectiveProfile!.get(spec.column.key)?.headerFitMm ?? 0)));
      const headerNeed = headerTarget.reduce((total, value, i) =>
        value > width[i] ? total + value - width[i] : total, 0);
      if (headerNeed > EPS) {
        const grant = Math.min(pool, headerNeed);
        specs.forEach((_spec, i) => {
          if (headerTarget[i] > width[i]) {
            width[i] += grant * (headerTarget[i] - width[i])
              / headerNeed;
          }
        });
        pool -= grant;
      }
    }
    for (let tier = 0; tier <= 2 && pool > EPS; tier++) {
      const needTotal = specs.reduce((total, spec, i) =>
        spec.priority === tier && target[i] > width[i]
          ? total + target[i] - width[i] : total, 0);
      if (needTotal <= EPS) continue;
      const grant = Math.min(pool, needTotal);
      specs.forEach((spec, i) => {
        if (spec.priority === tier && target[i] > width[i]) {
          width[i] += grant * (target[i] - width[i]) / needTotal;
        }
      });
      pool -= grant;
    }
  }
  if (contentAware && width.some((w, i) =>
      Math.abs(w - authoredWidths[i]) > 0.05)) {
    diagnostics.push({ code: "WIDTH_REDISTRIBUTED", error: false,
      message: modelT("reportDesigner.columnWidthRedistributed") });
  }
  if (table?.widthMode === "AUTHORED") {
    const authoredTotal = authoredWidths.reduce((a, b) => a + b, 0);
    if (authoredTotal < usableLeaves0 - 0.05) {
      diagnostics.push({ code: "WIDTH_LEFTOVER", error: false,
        message: modelT("reportDesigner.columnWidthLeftover",
          [Math.round((usableLeaves0 - authoredTotal) * 10) / 10]) });
    }
  }
  const sum = (values: number[]) => values.reduce((a, b) => a + b, 0);
  const shrinkable = (i: number) =>
    !specs[i].column.fixed && specs[i].column.allowShrink !== false;
  const shrink = (usable: number): boolean => {
    const deficit = sum(width) - usable;
    let capacity = 0;
    specs.forEach((s, i) => {
      if (shrinkable(i)) capacity += Math.max(0, width[i] - s.min);
    });
    if (capacity < deficit - EPS) return false;
    const preferred = [...width];
    specs.forEach((s, i) => {
      if (!shrinkable(i) || capacity <= EPS) return;
      const room = Math.max(0, width[i] - s.min);
      if (room <= EPS) return; // below min already: never raise
      const cut = deficit * room / capacity;
      width[i] = Math.max(s.min, Math.floor((width[i] - cut) * 100) / 100);
    });
    // Hand the quantum-flooring residue back (widest room first,
    // never above preferred) so the table fills its width exactly.
    let residue = usable - sum(width);
    while (residue > EPS) {
      let best = -1;
      let bestRoom = EPS;
      specs.forEach((_spec, i) => {
        const room = preferred[i] - width[i];
        if (shrinkable(i) && room > bestRoom) {
          best = i;
          bestRoom = room;
        }
      });
      if (best < 0) break;
      const add = Math.min(bestRoom, residue);
      width[best] += add;
      residue -= add;
    }
    return sum(width) <= usable + 0.01;
  };

  // Leaves solve inside usable minus STT (server mirror).
  let usable = Math.max(0, usable0 - rowNumberMm);
  // Intrinsic floor diagnostic (mirror of server FLOOR_OVERFLOW):
  // measured min-content floors alone exceed the usable width.
  // Warning only; the overflow policy still governs.
  if (effectiveProfile && effectiveProfile.size > 0) {
    const totalFloor = visible.reduce((total, column) =>
      total + (effectiveProfile.get(column.key)?.floorMm ?? 0), 0);
    if (totalFloor > usable + 0.05) {
      diagnostics.push({ code: "FLOOR_OVERFLOW", error: false,
        message: modelT("reportDesigner.columnOverflowMin") });
    }
  }
  let landscapeSuggested = false;
  const pageOf = specs.map(() => 0);
  let ok = !diagnostics.some((d) => d.error);
  if (sum(width) > usable + EPS && contentAware
      && policy !== "SPLIT_HORIZONTAL" && policy !== "LANDSCAPE") {
    // Tiered shrink: wrapping text first, numbers last.
    for (let tier = 2; tier >= 0; tier--) {
      const deficit = sum(width) - usable;
      if (deficit <= EPS) break;
      const capacity = specs.reduce((total, spec, i) =>
        shrinkable(i) && spec.priority === tier
          ? total + Math.max(0, width[i] - spec.min) : total, 0);
      if (capacity <= EPS) continue;
      const cutTotal = Math.min(deficit, capacity);
      specs.forEach((spec, i) => {
        if (!shrinkable(i) || spec.priority !== tier) return;
        const room = Math.max(0, width[i] - spec.min);
        // A column already below its floor (narrow authored text)
        // must not be raised to the floor mid-shrink: that grew
        // the total past the page while shrinking.
        if (room <= EPS) return;
        width[i] = Math.max(spec.min,
          Math.floor((width[i] - cutTotal * room / capacity)
            * 100) / 100);
      });
    }
    if (sum(width) > usable + 0.01) {
      diagnostics.push({ code: "OVERFLOW_CONTENT", error: true,
        message: modelT("reportDesigner.columnOverflowMin") });
      ok = false;
    }
  } else if (sum(width) > usable + EPS) {
    if (policy === "DESIGN_ERROR") {
      diagnostics.push({ code: "OVERFLOW", error: true,
        message: modelT("reportDesigner.columnOverflowIssue",
          [Math.round(sum(width) * 10) / 10,
           Math.round(usable * 10) / 10]) });
      ok = false;
    } else if (policy === "SHRINK_PROPORTIONAL"
        || policy === "HEADER_WRAP") {
      if (!shrink(usable)) {
        diagnostics.push({ code: "OVERFLOW_MIN", error: true,
          message: modelT("reportDesigner.columnOverflowMin") });
        ok = false;
      }
    } else if (policy === "LANDSCAPE") {
      const minTotal = sum(specs.map((s) => s.min));
      const landscapeUsable = Math.max(0,
        landscapeUsableMm - rowNumberMm);
      if (landscapeUsable >= minTotal - EPS
          && landscapeUsable > usable) {
        usable = landscapeUsable;
        landscapeSuggested = true;
        if (sum(width) > usable + EPS && !shrink(usable)) {
          ok = false;
        }
      } else {
        diagnostics.push({ code: "OVERFLOW_LANDSCAPE", error: true,
          message: modelT("reportDesigner.columnOverflowLandscape") });
        ok = false;
      }
    } else if (policy === "SPLIT_HORIZONTAL") {
      let page = 0;
      let used = 0;
      specs.forEach((s, i) => {
        if (width[i] > usable + EPS) {
          if (shrinkable(i) && s.min <= usable + EPS) {
            width[i] = usable;
          } else {
            diagnostics.push({ code: "OVERFLOW_COLUMN", error: true,
              message: modelT("reportDesigner.columnOverflowColumn") });
            ok = false;
          }
        }
        if (used > 0 && used + width[i] > usable + EPS) {
          page++;
          used = 0;
        }
        pageOf[i] = page;
        used += width[i];
      });
    }
  }
  if (ok && contentAware && policy !== "SPLIT_HORIZONTAL"
      && sum(width) < usable - EPS) {
    for (let tier = 2; tier >= 0; tier--) {
      const surplus = usable - sum(width);
      if (surplus <= EPS) break;
      const weight = specs.reduce((total, spec, i) =>
        !spec.column.fixed && spec.priority === tier
          ? total + Math.max(width[i], 1) : total, 0);
      if (weight <= EPS) continue;
      specs.forEach((spec, i) => {
        if (spec.column.fixed || spec.priority !== tier) return;
        const max = spec.column.maxWidth?.value ?? 0;
        const room = max > 0 ? Math.max(0, max - width[i])
          : Infinity;
        width[i] += Math.min(room,
          surplus * Math.max(width[i], 1) / weight);
      });
    }
  }
  if (ok && policy !== "SPLIT_HORIZONTAL"
      && table?.widthMode !== "AUTHORED"
      && sum(width) < usable - EPS) {
    // Flex surplus respects maxWidth ceilings; AUTHORED totals
    // below usable stay leftover (empty space) instead of being
    // silently filled into flex columns (RETEST3 C2). capped surplus is
    // redistributed to uncapped flex columns, the rest is leftover.
    for (let round = 0; round <= specs.length; round++) {
      if (usable - sum(width) <= EPS) break;
      const flex = specs.map((_, i) => i)
        .filter((i) => !specs[i].column.fixed
          && (specs[i].column.flexWeight ?? 0) > 0
          && ((specs[i].column.maxWidth?.value ?? 0) <= 0
            || width[i] < (specs[i].column.maxWidth?.value ?? 0) - EPS));
      const weightTotal = flex.reduce(
        (total, i) => total + (specs[i].column.flexWeight ?? 0), 0);
      if (flex.length === 0 || weightTotal <= EPS) break;
      const surplus = usable - sum(width);
      let cappedAny = false;
      flex.forEach((i, f) => {
        const max = specs[i].column.maxWidth?.value ?? 0;
        const room = max > 0 ? Math.max(0, max - width[i]) : Infinity;
        const share = surplus * (specs[i].column.flexWeight ?? 0)
          / weightTotal;
        let add: number;
        if (f === flex.length - 1) {
          add = Math.min(room, usable - sum(width));
          if (room < usable - sum(width) - EPS) cappedAny = true;
        } else {
          add = Math.min(room, Math.floor(share * 100) / 100);
          if (room < share - EPS) cappedAny = true;
        }
        width[i] += Math.max(0, add);
      });
      if (!cappedAny) break;
    }
  }

  const styleHeaderPt = clampFontPt(
    (table?.style as { headerFontSizePt?: number } | undefined)
      ?.headerFontSizePt ?? table?.style?.fontSizePt ?? 9);
  const authoredHeaderPt = specs.map((s) => clampFontPt(
    s.column.headerCell?.fontSizePt ?? styleHeaderPt));
  const headerDemandMm = specs.reduce((sum, s, i) => sum + Math.min(45,
    measureTextMm(s.column.label ?? "", true, authoredHeaderPt[i])
      + cellPaddingMm + headerSafetyMm(authoredHeaderPt[i])), 0);
  const shrinkHeaders = headerDemandMm > usableLeaves0 + EPS;
  const leaves: ColumnLeaf[] = [];
  let x = rowNumberMm;
  let currentPage = 0;
  specs.forEach((s, i) => {
    if (pageOf[i] !== currentPage) {
      currentPage = pageOf[i];
      x = rowNumberMm;
    }
    const leafPaddingMm = s.column.cell?.paddingPt !== undefined
      ? 2 * Math.max(0, Math.min(12, s.column.cell.paddingPt))
        * 25.4 / 72
      : cellPaddingMm;
    const leafHeaderPt = shrinkHeaders
      ? fitHeaderFontPt(s.column.label, width[i], leafPaddingMm,
          authoredHeaderPt[i])
      : authoredHeaderPt[i];
    const lines = headerLines(s.column.label, width[i],
      leafPaddingMm, leafHeaderPt);
    const numeric = isFormattedValueColumn(s.column, s.field);
    const wrapMode = wrapModeOf(s.column);
    const headerWrapMode = headerWrapModeOf(s.column);
    leaves.push({
      key: s.column.key, column: s.column, xMm: x, widthMm: width[i],
      minMm: s.min, align: effectiveAlign(s.column, s.field),
      headerAlign: s.column.headerAlign ?? "CENTER",
      verticalAlign: s.column.verticalAlign ?? "MIDDLE",
      wrapMode,
      headerWrapMode,
      numeric,
      wrap: wrapMode === "WRAP" && !numeric
        && s.field?.type !== "DATE" && s.field?.type !== "DATETIME",
      headerLines: headerWrapMode === "WRAP" ? lines : 1,
      headerFontPt: leafHeaderPt,
      headerWrap: headerWrapMode === "WRAP"
        && (lines > 1 || (width[i] < s.base - EPS
          && policy === "HEADER_WRAP")),
      page: pageOf[i],
    });
    x += width[i];
  });
  const pages: string[][] = [];
  for (const leaf of leaves) {
    while (pages.length <= leaf.page) pages.push([]);
    pages[leaf.page].push(leaf.key);
  }
  const spans: ColumnSpan[] = [];
  const byKey = new Map(leaves.map((leaf) => [leaf.key, leaf]));
  const order = new Map(leaves.map((leaf, i) => [leaf.key, i]));
  const collect = (group: ColumnGroup, into: string[]): void => {
    for (const child of group.children) {
      if (typeof child === "string") {
        if (byKey.has(child)) {
          into.push(child);
        } else {
          // Hidden/unknown/dynamic-template leaf: design error,
          // never a silently dropped group header (server mirror).
          diagnostics.push({ code: "GROUP_LEAF", error: true,
            message: modelT("reportDesigner.columnGroupInvalid") });
          ok = false;
        }
      } else {
        collect(child, into);
      }
    }
  };
  const walk = (group: ColumnGroup, depth: number): void => {
    if (depth >= 3) {
      diagnostics.push({ code: "GROUP_DEPTH", error: true,
        message: modelT("reportDesigner.columnGroupDepth") });
      ok = false;
      return;
    }
    const keys: string[] = [];
    collect(group, keys);
    keys.sort((a, b) => (order.get(a) ?? 0) - (order.get(b) ?? 0));
    for (let i = 1; i < keys.length; i++) {
      if ((order.get(keys[i]) ?? 0) !== (order.get(keys[i - 1]) ?? 0) + 1) {
        diagnostics.push({ code: "GROUP_NOT_CONTIGUOUS", error: true,
          message: modelT("reportDesigner.columnGroupContiguous") });
        ok = false;
        break;
      }
    }
    for (const child of group.children) {
      if (typeof child !== "string") walk(child, depth + 1);
    }
    if (keys.length > 0) {
      let page = -1;
      let startX = 0;
      let spanWidth = 0;
      for (const key of keys) {
        const leaf = byKey.get(key)!;
        if (leaf.page !== page) {
          if (page >= 0) {
            spans.push(spanOf(group, depth, startX, spanWidth, page,
              cellPaddingMm, Math.max(...keys.map(
                (key) => byKey.get(key)?.headerFontPt ?? 9))));
          }
          page = leaf.page;
          startX = leaf.xMm;
          spanWidth = 0;
        }
        spanWidth += leaf.widthMm;
      }
      spans.push(spanOf(group, depth, startX, spanWidth, page,
        cellPaddingMm, Math.max(...keys.map(
          (key) => byKey.get(key)?.headerFontPt ?? 9))));
    }
  };
  for (const group of table?.columnGroups ?? []) walk(group, 0);

  // A formatted column solved below its measured maximum will
  // scale its font at render; surface it instead of silently
  // ellipsising digits. Explicit SCALE_FONT is the author
  // choosing that outcome, so it stays quiet.
  if (contentProfile && contentProfile.size > 0) {
    specs.forEach((spec, i) => {
      const content = contentProfile.get(spec.column.key);
      // Fixed/AUTHORED geometry stands still, but the warning
      // still fires (BE CONTENT_UNDERFUNDED contract).
      if (!content || !content.numeric || content.headerOnly
          || wrapModeOf(spec.column) === "SCALE_FONT") return;
      if (width[i] < content.desiredMm - 0.05) {
        diagnostics.push({ code: "CONTENT_UNDERFUNDED",
          error: false,
          message: modelT("reportDesigner.columnNumericNarrow",
            [spec.column.label]) });
      }
    });
  }
  const totalMm = rowNumberMm + (policy === "SPLIT_HORIZONTAL"
    ? Math.max(0, ...pages.map((page) => page.reduce(
        (total, key) => total + (byKey.get(key)?.widthMm ?? 0), 0)))
    : sum(width));
  return {
    ok, leaves, spans, pages, rowNumberMm, totalMm,
    usableMm: usable + rowNumberMm,
    leftoverMm: Math.max(0, usable - sum(width)), landscapeSuggested,
    diagnostics,
  };
}

/** One span segment with the group's align/wrap contract; only
 *  WRAP grows the group row (server mirror). */
function spanOf(group: ColumnGroup, depth: number, xMm: number,
  widthMm: number, page: number, cellPaddingMm: number,
  headerFontPt = 9): ColumnSpan {
  const headerWrapMode = groupHeaderWrapModeOf(group);
  const effectivePt = headerWrapMode === "WRAP"
    ? fitHeaderFontPt(group.label, widthMm, cellPaddingMm,
        headerFontPt)
    : headerFontPt;
  return {
    key: group.key, label: group.label, depth, xMm, widthMm, page,
    align: group.align ?? "CENTER", headerWrapMode,
    headerLines: headerWrapMode === "WRAP"
      ? headerLines(group.label, widthMm, cellPaddingMm,
        effectivePt) : 1,
    headerFontPt: effectivePt,
  };
}

/** Leaf keys under a group, in authored child order. */
export function columnGroupLeafKeys(group: ColumnGroup): string[] {
  const out: string[] = [];
  for (const child of group.children) {
    if (typeof child === "string") out.push(child);
    else out.push(...columnGroupLeafKeys(child));
  }
  return out;
}

function mapGroup(groups: ColumnGroup[], key: string,
  fn: (group: ColumnGroup) => ColumnGroup | null): ColumnGroup[] {
  const out: ColumnGroup[] = [];
  for (const group of groups) {
    if (group.key === key) {
      const next = fn(group);
      if (next) out.push(next);
      continue;
    }
    const children: ColumnGroup["children"] = [];
    for (const child of group.children) {
      if (typeof child === "string") children.push(child);
      else children.push(...mapGroup([child], key, fn));
    }
    out.push({ ...group, children });
  }
  return out;
}

function findGroup(groups: ColumnGroup[],
  key: string): ColumnGroup | undefined {
  for (const group of groups) {
    if (group.key === key) return group;
    const nested = group.children.filter(
      (c): c is ColumnGroup => typeof c !== "string");
    const found = findGroup(nested, key);
    if (found) return found;
  }
  return undefined;
}

/** Remove leaf keys from every group (single membership: a leaf
 *  added to one group leaves the others, solver contract). A
 *  group emptied by the removal is dropped; the target group of
 *  an edit is exempted by key so it survives its own re-pick. */
function stripLeaves(groups: ColumnGroup[], keys: Set<string>,
  keepKey?: string): ColumnGroup[] {
  const out: ColumnGroup[] = [];
  for (const group of groups) {
    const children: ColumnGroup["children"] = [];
    for (const child of group.children) {
      if (typeof child === "string") {
        if (!keys.has(child) || group.key === keepKey) {
          children.push(child);
        }
      } else {
        children.push(...stripLeaves([child], keys, keepKey));
      }
    }
    if (children.length > 0 || group.key === keepKey) {
      out.push({ ...group, children });
    }
  }
  return out;
}

let groupSeq = 0;
/** Create a top-level group over the first contiguous ungrouped
 *  columns (or the first columns); children sort by column order
 *  so the span is always rectangular. Returns groups unchanged
 *  when there are no visible columns. */
export function addColumnGroup(groups: ColumnGroup[],
  columns: TableColumn[], label: string): ColumnGroup[] {
  const visible = columns.filter((c) => c.visible !== false);
  if (visible.length === 0) return groups;
  const grouped = new Set(groups.flatMap(columnGroupLeafKeys));
  const free = visible.filter((c) => !grouped.has(c.key));
  // Never steal leaves from an existing group to seed a new
  // one: that silently shrank the first group. With fewer than
  // two free columns there is nothing rectangular to group.
  if (free.length < 2) return groups;
  const seed = free.slice(0, 2).map((c) => c.key);
  const order = new Map(columns.map((c, i) => [c.key, i]));
  seed.sort((a, b) => (order.get(a) ?? 0) - (order.get(b) ?? 0));
  const used = new Set<string>();
  const collectKeys = (list: ColumnGroup[]) => list.forEach((g) => {
    used.add(g.key);
    g.children.forEach((c) => {
      if (typeof c !== "string") collectKeys([c]);
    });
  });
  collectKeys(groups);
  let key = `colGroup${++groupSeq}`;
  while (used.has(key)) key = `colGroup${++groupSeq}`;
  return [...stripLeaves(groups, new Set(seed)),
    { key, label, children: seed }];
}

/** Patch one group (label/align/headerWrapMode/children) at any
 *  depth. Leaf children are de-duplicated, sorted by column
 *  order and stripped from other groups; nested subgroups of
 *  the target survive a leaf re-pick. */
export function updateColumnGroup(groups: ColumnGroup[], key: string,
  patch: Partial<ColumnGroup>, columns: TableColumn[] = [],
): ColumnGroup[] {
  let next = groups;
  if (patch.children) {
    const order = new Map(columns.map((c, i) => [c.key, i]));
    const leaves = [...new Set(patch.children.filter(
      (c): c is string => typeof c === "string"))].sort(
      (a, b) => (order.get(a) ?? 0) - (order.get(b) ?? 0));
    const nested = patch.children.filter(
      (c): c is ColumnGroup => typeof c !== "string");
    next = stripLeaves(groups, new Set(leaves), key);
    const keptNested = nested.length > 0 ? nested
      : (findGroup(next, key)?.children.filter(
          (c): c is ColumnGroup => typeof c !== "string") ?? []);
    // Interleave leaves and subgroups by column position: a
    // subgroup spanning columns 1-2 must precede a leaf at
    // column 3, otherwise authored child order contradicts the
    // header geometry (case10 3-tier header).
    const startOf = (child: string | ColumnGroup): number =>
      typeof child === "string" ? (order.get(child) ?? 0)
        : Math.min(...columnGroupLeafKeys(child)
            .map((k) => order.get(k) ?? 0));
    patch = { ...patch,
      children: [...leaves, ...keptNested]
        .sort((a, b) => startOf(a) - startOf(b)) };
  }
  return mapGroup(next, key, (g) => ({ ...g, ...patch, key: g.key }));
}

export function removeColumnGroup(groups: ColumnGroup[],
  key: string): ColumnGroup[] {
  return mapGroup(groups, key, () => null);
}

/** Reorder a group among its siblings (top level or nested). */
export function moveColumnGroup(groups: ColumnGroup[], key: string,
  delta: -1 | 1): ColumnGroup[] {
  const moveIn = (list: ColumnGroup[]): ColumnGroup[] | null => {
    const index = list.findIndex((g) => g.key === key);
    if (index >= 0) {
      const target = index + delta;
      if (target < 0 || target >= list.length) return list;
      const next = [...list];
      [next[index], next[target]] = [next[target], next[index]];
      return next;
    }
    for (let i = 0; i < list.length; i++) {
      const nested = list[i].children.filter(
        (c): c is ColumnGroup => typeof c !== "string");
      const moved = moveIn(nested);
      if (moved && moved !== nested) {
        const next = [...list];
        let n = 0;
        next[i] = { ...list[i], children: list[i].children.map(
          (c) => typeof c === "string" ? c : moved[n++]) };
        return next;
      }
    }
    return null;
  };
  return moveIn(groups) ?? groups;
}

/** Percentage geometry shared by canvas and Pageless: denominator
 *  is the solved row (STT + every leaf), so header, body, footer
 *  and group spans land on identical x/width in both surfaces. */
export function layoutPercents(layout: ColumnLayout): {
  rowNumberPct: number;
  leafPct: Map<string, number>;
  spanPct: (span: ColumnSpan) => { leftPct: number; widthPct: number };
} {
  const denominator = layout.rowNumberMm
    + layout.leaves.reduce((sum, leaf) => sum + leaf.widthMm, 0) || 1;
  const pct = (mmValue: number) => (mmValue / denominator) * 100;
  return {
    rowNumberPct: pct(layout.rowNumberMm),
    leafPct: new Map(layout.leaves.map(
      (leaf) => [leaf.key, pct(leaf.widthMm)])),
    spanPct: (span) => ({
      leftPct: pct(span.xMm), widthPct: pct(span.widthMm),
    }),
  };
}

/** Resize one authored column (properties stepper): width and
 *  preferredWidth move together (editing only `width` was a no-op
 *  when preferredWidth was set), clamped to the column minimum and
 *  to what the other columns' minimums leave; overflow is absorbed
 *  by the widest flexible neighbour instead of pushing the table
 *  past its usable width. */
export function setColumnWidth(
  columns: TableColumn[], index: number, widthMm: number,
  usableMm: number, fields: DatasetField[] = [],
): TableColumn[] {
  const target = columns[index];
  if (!target || target.fixed) return columns;
  void fields;
  // A width typed in the panel is authored geometry: keep it
  // exactly (including shrinking a money column), never clamp it
  // by other columns' content floors and never compensate a
  // neighbour down to its floor. The old clamp+compensate made
  // authored 45/75/60 impossible to reach one edit at a time —
  // every edit re-solved the table back to a full 180 with the
  // surplus dumped on the money column (RETEST3 C2:
  // 14.1/75/90.9, 3 pages). Totals below usable stay leftover
  // (WIDTH_LEFTOVER warning); totals past usable surface as the
  // solver overflow diagnostic in the issue list. Only the
  // physical bounds apply: at least 5mm, at most the usable width.
  const clamped = Math.round(Math.min(
    Math.max(widthMm, 5), Math.max(5, usableMm)) * 10) / 10;
  return columns.map((c, i) => i === index ? {
    ...c,
    width: { value: clamped, unit: "mm" as const },
    preferredWidth: { value: clamped, unit: "mm" as const },
    ...(c.minWidth && c.minWidth.value > clamped
      ? { minWidth: { value: clamped, unit: "mm" as const } }
      : {}),
  } : c);
}

/** Group-header row cells in leaf order for one depth: a span
 *  cell at its first leaf, an empty cell over every ungrouped
 *  leaf, covered leaves skipped. Authored group order (reorder
 *  in the editor) must never shift a span over wrong columns. */
export function groupRowCells(leaves: ColumnLeaf[],
  spans: ColumnSpan[], depth: number,
): ({ span: ColumnSpan; colSpan: number } | { gapKey: string })[] {
  const atDepth = spans.filter((span) => span.depth === depth)
    .sort((a, b) => a.xMm - b.xMm);
  const covered = new Set<string>();
  const startAt = new Map<string, { span: ColumnSpan;
    colSpan: number }>();
  for (const span of atDepth) {
    const mine = leaves.filter((leaf) => leaf.page === span.page
      && leaf.xMm >= span.xMm - 0.01
      && leaf.xMm + leaf.widthMm <= span.xMm + span.widthMm + 0.01);
    if (mine.length === 0) continue;
    startAt.set(mine[0].key, { span, colSpan: mine.length });
    mine.forEach((leaf) => covered.add(leaf.key));
  }
  const cells: ({ span: ColumnSpan; colSpan: number }
    | { gapKey: string })[] = [];
  for (const leaf of leaves) {
    const start = startAt.get(leaf.key);
    if (start) cells.push(start);
    else if (!covered.has(leaf.key)) cells.push({ gapKey: leaf.key });
  }
  return cells;
}
