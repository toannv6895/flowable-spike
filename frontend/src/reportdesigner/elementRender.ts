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

export type AggregateKind = "SUM" | "COUNT" | "AVERAGE" | "MIN" | "MAX";

export function aggregateValues(
  values: (number | null)[], kind: AggregateKind,
): number | null {
  const nums = values.filter((v): v is number =>
    v != null && Number.isFinite(v));
  if (kind === "COUNT") return values.length;
  if (nums.length === 0) return null;
  const sum = nums.reduce((a, b) => a + b, 0);
  switch (kind) {
    case "SUM": return sum;
    case "AVERAGE": return sum / nums.length;
    case "MIN": return Math.min(...nums);
    case "MAX": return Math.max(...nums);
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
  const buckets = new Map<string, (number | null)[]>();
  const keyOf = (r: string, c: string) => r + "\u0000" + c;
  for (const row of rows) {
    const r = label(row[rowKey]);
    const c = label(row[colKey]);
    if (!rowLabels.includes(r)) rowLabels.push(r);
    if (!colLabels.includes(c)) colLabels.push(c);
    const k = keyOf(r, c);
    if (!buckets.has(k)) buckets.set(k, []);
    buckets.get(k)!.push(numeric(row[measureKey]));
  }
  const all = (pick: (r: string, c: string) => boolean) => {
    const values: (number | null)[] = [];
    for (const r of rowLabels) for (const c of colLabels) {
      if (pick(r, c)) values.push(...(buckets.get(keyOf(r, c)) ?? []));
    }
    return aggregateValues(values, kind);
  };
  return {
    rows: rowLabels, cols: colLabels,
    cell: (r, c) => aggregateValues(buckets.get(keyOf(r, c)) ?? [], kind),
    rowTotal: (r) => all((x) => x === r),
    colTotal: (c) => all((_x, y) => y === c),
    grand: all(() => true),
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
