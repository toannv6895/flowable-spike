import { aggregateDecimal, parseDecimalParts } from "./decimal";

/** Pure helpers shared by canvas mock and Pageless rendering so
 * both show the same content the print renderer produces:
 * rich text limited to b/i/u/br (server sanitizer allowlist) and
 * matrix/crosstab/chart aggregation over the rows actually shown
 * (real feed page or labelled sample), never fabricated values. */

export type RichSegment = {
  text: string; bold?: boolean; italic?: boolean; underline?: boolean;
  br?: boolean;
};

export function parseRichText(input: string | undefined): RichSegment[] {
  const out: RichSegment[] = [];
  const stack: string[] = [];
  const parts = (input ?? "").split(/(<\/?(?:b|i|u|br)\s*\/?>)/gi);
  for (const part of parts) {
    const tag = /^<(\/?)(b|i|u|br)\s*\/?>$/i.exec(part);
    if (tag) {
      const name = tag[2].toLowerCase();
      if (name === "br") { out.push({ text: "", br: true }); continue; }
      if (tag[1]) {
        const at = stack.lastIndexOf(name);
        if (at >= 0) stack.splice(at, 1);
      } else stack.push(name);
      continue;
    }
    // Any other markup is shown as text stripped of tags, matching
    // the server sanitizer dropping disallowed elements.
    const text = part.replace(/<[^>]*>/g, "");
    if (text) {
      out.push({ text, bold: stack.includes("b"),
        italic: stack.includes("i"), underline: stack.includes("u") });
    }
  }
  return out;
}

export type AggregateKind = "SUM" | "COUNT" | "AVERAGE" | "MIN" | "MAX"
  | "DISTINCT_COUNT" | "STDDEV" | "VARIANCE";

export function aggregateValues(
  values: (number | null)[], kind: AggregateKind,
): number | null {
  const nums = values.filter((v): v is number =>
    v != null && Number.isFinite(v));
  if (kind === "COUNT") return values.length;
  if (nums.length === 0) return null;
  let sum = 0; let min = nums[0]; let max = nums[0];
  for (const v of nums) {
    sum += v; if (v < min) min = v; if (v > max) max = v;
  }
  switch (kind) {
    case "SUM": return sum;
    case "AVERAGE": return sum / nums.length;
    case "MIN": return min;
    case "MAX": return max;
    case "DISTINCT_COUNT": return new Set(nums).size;
    case "VARIANCE":
    case "STDDEV": {
      // Population forms, matching the Jasper PDF variable.
      const mean = sum / nums.length;
      const variance = nums.reduce(
        (acc, v) => acc + (v - mean) ** 2, 0) / nums.length;
      return kind === "VARIANCE" ? variance : Math.sqrt(variance);
    }
  }
}

export type Pivot = {
  rows: string[]; cols: string[];
  cell: (row: string, col: string) => number | null;
  rowTotal: (row: string) => number | null;
  colTotal: (col: string) => number | null;
  grand: number | null;
};

/** Pivot rows (already authorised/sample) by two keys. Null and
 * long labels are kept distinct and truncated only by CSS. */
export function pivotRows(
  rows: Record<string, unknown>[],
  rowKey: string, colKey: string, measureKey: string,
  kind: AggregateKind,
  numeric: (value: unknown) => number | null,
  label: (value: unknown) => string,
): Pivot {
  const rowLabels: string[] = [];
  const colLabels: string[] = [];
  const seenRows = new Set<string>();
  const seenCols = new Set<string>();
  const buckets = new Map<string, (number | null)[]>();
  const rowBuckets = new Map<string, (number | null)[]>();
  const colBuckets = new Map<string, (number | null)[]>();
  const allValues: (number | null)[] = [];
  const keyOf = (r: string, c: string) => r + "\u0000" + c;
  const push = (map: Map<string, (number | null)[]>, k: string,
      v: number | null) => {
    const bucket = map.get(k);
    if (bucket) bucket.push(v); else map.set(k, [v]);
  };
  for (const row of rows) {
    const r = label(row[rowKey]);
    const c = label(row[colKey]);
    if (!seenRows.has(r)) { seenRows.add(r); rowLabels.push(r); }
    if (!seenCols.has(c)) { seenCols.add(c); colLabels.push(c); }
    const v = numeric(row[measureKey]);
    push(buckets, keyOf(r, c), v);
    push(rowBuckets, r, v);
    push(colBuckets, c, v);
    allValues.push(v);
  }
  const all = (pick: (r: string, c: string) => boolean) => {
    // Totals come from the pre-grouped buckets: the old scan was
    // O(rows x cols x values) per total and froze Pageless on
    // large crosstabs (10k rows x 100 labels).
    void pick;
    return aggregateValues(allValues, kind);
  };
  return {
    rows: sortDomainLabels(rowLabels),
    cols: sortDomainLabels(colLabels),
    cell: (r, c) => aggregateValues(buckets.get(keyOf(r, c)) ?? [], kind),
    rowTotal: (r) => aggregateValues(rowBuckets.get(r) ?? [], kind),
    colTotal: (c) => aggregateValues(colBuckets.get(c) ?? [], kind),
    grand: all(() => true),
  };
}

/** S8 domain order for crosstab/matrix bucket labels.
 *  Authored order wins (unlisted last, stable); otherwise
 *  chronological/natural: ISO dates and yyyy-MM, dd/MM/yyyy,
 *  month labels (Tháng 1..12 / T1..T12 / Jan..Dec), aging
 *  buckets by lower bound (0-30, 31-60, 61-90, >90 / 90+),
 *  plain numbers numerically, then locale text. First-seen
 *  order shuffled columns whenever input rows shuffled. */
export function compareDomainLabel(
  a: string, b: string, order?: readonly string[],
): number {
  if (order && order.length) {
    const ia = order.indexOf(a);
    const ib = order.indexOf(b);
    if (ia >= 0 || ib >= 0) {
      return (ia < 0 ? order.length : ia)
        - (ib < 0 ? order.length : ib);
    }
  }
  const ka = domainKey(a);
  const kb = domainKey(b);
  if (ka && kb && ka.kind === kb.kind) {
    return ka.value - kb.value
      || a.localeCompare(b, "vi", { numeric: true });
  }
  return a.localeCompare(b, "vi", { numeric: true });
}

function domainKey(
  label: string,
): { kind: string; value: number } | null {
  const text = label.trim();
  let m = /^(\d{4})[-/](\d{1,2})(?:[-/](\d{1,2}))?$/.exec(text);
  if (m) {
    return { kind: "date", value: Number(m[1]) * 372
      + Number(m[2]) * 31 + Number(m[3] ?? 0) };
  }
  m = /^(\d{1,2})\/(\d{1,2})\/(\d{4})$/.exec(text);
  if (m) {
    return { kind: "date", value: Number(m[3]) * 372
      + Number(m[2]) * 31 + Number(m[1]) };
  }
  m = /^(?:tháng|thang|t)\s*(\d{1,2})(?:\s*[-/](\d{4}))?$/i
    .exec(text);
  if (m) {
    return { kind: "month", value: Number(m[2] ?? 0) * 12
      + Number(m[1]) };
  }
  const months: Record<string, number> = {
    jan: 1, feb: 2, mar: 3, apr: 4, may: 5, jun: 6, jul: 7,
    aug: 8, sep: 9, oct: 10, nov: 11, dec: 12,
  };
  m = /^([a-z]{3})[a-z]*(?:\s+(\d{4}))?$/i.exec(text);
  if (m && months[m[1].toLowerCase()]) {
    return { kind: "month", value: Number(m[2] ?? 0) * 12
      + months[m[1].toLowerCase()] };
  }
  m = /^(?:>|≥|>=)?\s*(\d+)\s*(?:[-–]\s*(\d+)|\+)?\s*(?:ngày|ngay|days?)?$/i
    .exec(text);
  if (m && /[-–+>]/.test(text)) {
    return { kind: "bucket", value: Number(m[1]) };
  }
  const decimal = parseDecimalParts(text.replace(/,/g, "."));
  if (decimal) {
    return { kind: "number",
      value: Number(decimal.scaled) / 10 ** decimal.scale };
  }
  return null;
}

export function sortDomainLabels(
  labels: string[], order?: readonly string[],
): string[] {
  return [...labels].sort((a, b) =>
    compareDomainLabel(a, b, order));
}

export type DecimalPivot = {
  rows: string[]; cols: string[];
  cell: (row: string, col: string) => string | null;
  rowTotal: (row: string) => string | null;
  colTotal: (col: string) => string | null;
  grand: string | null;
};

/** S8+S10 pivot: domain-ordered axes, exact decimal cells. */
export function pivotRowsDecimal(
  rows: Record<string, unknown>[],
  rowKey: string, colKey: string, measureKey: string,
  kind: AggregateKind,
  numeric: (value: unknown) => string | null,
  label: (value: unknown) => string,
  rowOrder?: readonly string[],
  colOrder?: readonly string[],
): DecimalPivot {
  const rowLabels = new Set<string>();
  const colLabels = new Set<string>();
  const buckets = new Map<string, (string | null)[]>();
  const rowBuckets = new Map<string, (string | null)[]>();
  const colBuckets = new Map<string, (string | null)[]>();
  const allValues: (string | null)[] = [];
  const push = (map: Map<string, (string | null)[]>,
      k: string, v: string | null) => {
    const bucket = map.get(k);
    if (bucket) bucket.push(v); else map.set(k, [v]);
  };
  for (const row of rows) {
    const r = label(row[rowKey]);
    const c = label(row[colKey]);
    rowLabels.add(r);
    colLabels.add(c);
    const v = numeric(row[measureKey]);
    push(buckets, r + "\u0000" + c, v);
    push(rowBuckets, r, v);
    push(colBuckets, c, v);
    allValues.push(v);
  }
  return {
    rows: sortDomainLabels([...rowLabels], rowOrder),
    cols: sortDomainLabels([...colLabels], colOrder),
    cell: (r, c) => aggregateDecimal(
      buckets.get(r + "\u0000" + c) ?? [], kind),
    rowTotal: (r) => aggregateDecimal(rowBuckets.get(r) ?? [], kind),
    colTotal: (c) => aggregateDecimal(colBuckets.get(c) ?? [], kind),
    grand: aggregateDecimal(allValues, kind),
  };
}

/** Category totals for chart/sparkline, in first-seen order. */
export function categoryTotals(
  rows: Record<string, unknown>[],
  categoryKey: string, valueKey: string,
  numeric: (value: unknown) => number | null,
  label: (value: unknown) => string,
): { label: string; value: number }[] {
  const order: string[] = [];
  const sums = new Map<string, number>();
  for (const row of rows) {
    const name = label(row[categoryKey]);
    const value = numeric(row[valueKey]);
    if (value == null) continue;
    if (!sums.has(name)) { sums.set(name, 0); order.push(name); }
    sums.set(name, sums.get(name)! + value);
  }
  return order.map((name) => ({ label: name, value: sums.get(name)! }));
}

/** Category x series totals for stacked/time-series charts:
 * first-appearance order on both axes, duplicate cells summed. */
export function seriesTotals(
  rows: Record<string, unknown>[],
  categoryKey: string, seriesKey: string, valueKey: string,
  numeric: (value: unknown) => number | null,
  label: (value: unknown) => string,
): { categories: string[]; series: string[];
     cells: Map<string, number> } {
  const categories: string[] = [];
  const series: string[] = [];
  const cells = new Map<string, number>();
  for (const row of rows) {
    const category = label(row[categoryKey]);
    const name = seriesKey ? label(row[seriesKey]) : "";
    const value = numeric(row[valueKey]);
    if (value == null) continue;
    if (!categories.includes(category)) categories.push(category);
    if (!series.includes(name)) series.push(name);
    const key = category + "\u0001" + name;
    cells.set(key, (cells.get(key) ?? 0) + value);
  }
  return { categories, series, cells };
}
