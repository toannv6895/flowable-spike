import type {
  GroupDisplayMode, NestedGroupConfig, ReportDefinition,
  ReportGroup, TableColumn,
} from "./reportTypes";
import { aggregateDecimal } from "./decimal";

/** Group display contract (groups[].displayMode / mergeColumnKeys).
 *
 * MASTER_DETAIL (default when absent, legacy definitions): the group
 * value is a master header above its detail rows, then the group
 * footer (Cộng) and only then the group note (Ghi chú).
 * MERGE_ROWS: the table stays flat and the named columns merge
 * vertically (rowspan) over consecutive rows of one group whose
 * value is equal; the Cộng/Ghi chú rows still close the group.
 *
 * Multilevel (2026-12-26): any level may merge and levels may mix
 * with MASTER_DETAIL. A merge segment never crosses a deeper
 * group boundary or a rendered header/subtotal/note row: the next
 * segment reprints the value as a continuation ("(tiếp)"), the
 * same segment geometry the Jasper print post-process produces
 * per page, so canvas, Pageless and PDF/XLSX/DOCX agree and a
 * merged column is never blank after an inner Cộng. One column
 * may be claimed by only one merge group.
 *
 * Equality is NFC-normalised, never trimmed and case-sensitive, so
 * "Xi măng", "xi măng" and "Xi măng " stay three groups (silent
 * trim/casefold would merge different items). Null/empty/
 * whitespace are one placeholder group (S7): they display
 * identically as "(Không có giá trị)", so separate anchors
 * only duplicated the placeholder. */

export function displayModeOf(
  group: ReportGroup | undefined,
): GroupDisplayMode {
  // Unknown/future modes never merge: the validator rejects them
  // (fail-closed) and rendering falls back to the legacy shape.
  return group?.displayMode === "MERGE_ROWS"
    ? "MERGE_ROWS"
    : group?.displayMode === "NESTED_SUMMARY"
      ? "NESTED_SUMMARY" : "MASTER_DETAIL";
}

/** NESTED_SUMMARY: summary table (group value + aggregates,
 *  grand total TOP/BOTTOM) with an indented detail sub-table
 *  (own columns/header) under each group summary row. Single
 *  group level; authored GROUP_HEADER/GROUP_FOOTER bands are
 *  replaced by the synthesized summary/detail rows. */
export function nestedConfigOf(
  group: ReportGroup | undefined,
): NestedGroupConfig | undefined {
  return displayModeOf(group) === "NESTED_SUMMARY"
    ? group?.nested : undefined;
}

export function isNestedGroup(
  group: ReportGroup | undefined,
): boolean {
  return displayModeOf(group) === "NESTED_SUMMARY";
}

/** Default nested config from the flat table: summary columns
 *  are the aggregate columns (group+grand totals), detail
 *  columns are the remaining visible columns, widths authored
 *  (detail scaled into the indent). The designer panel then
 *  lets the author reorder/resize; nothing is case-specific. */
export function defaultNestedConfig(
  group: ReportGroup,
  columns: readonly TableColumn[],
  tableWidthMm: number,
): NestedGroupConfig {
  const visible = columns.filter((c) => c.visible !== false
    && !c.dynamic && c.contentType !== "IMAGE");
  const widthOf = (c: TableColumn) => Math.max(8,
    c.width?.unit === "pt" ? c.width.value * 25.4 / 72
      : c.width?.value ?? 30);
  const summary = visible.filter((c) =>
    c.groupFooterExpression && c.footerExpression);
  const summaryKeys = new Set(summary.map((c) => c.key));
  const detail = visible.filter((c) => !summaryKeys.has(c.key)
    || c.expression?.ref !== group.field);
  const detailCols = (detail.length ? detail : visible)
    .filter((c) => c.expression?.ref !== group.field);
  const indent = 6;
  const detailTotal = detailCols.reduce(
    (sum, c) => sum + widthOf(c), 0) || 1;
  const detailAvail = Math.max(20, tableWidthMm - indent);
  const summaryTotal = summary.reduce(
    (sum, c) => sum + widthOf(c), 0);
  return {
    summaryLabel: group.label ?? "",
    summaryLabelWidthMm: Math.max(20,
      tableWidthMm - summaryTotal),
    summaryColumns: summary.map((c) => ({
      key: c.key, widthMm: Math.round(widthOf(c) * 10) / 10 })),
    detailColumns: detailCols.map((c) => ({
      key: c.key,
      widthMm: Math.round(
        widthOf(c) * detailAvail / detailTotal * 10) / 10 })),
    detailIndentMm: indent,
    grandTotalPosition: "BOTTOM",
  };
}

export function groupValueKey(value: unknown): string {
  // Null/empty/whitespace are one placeholder group (BE
  // mirror, S7).
  if (value === null || value === undefined
    || (typeof value === "string" && value.trim() === "")) {
    return "empty:";
  }
  if (typeof value === "string") return `s:${value.normalize("NFC")}`;
  if (value instanceof Date) return `d:${value.getTime()}`;
  return `${typeof value}:${String(value)}`;
}

/** Every value merges over its equal run, including the
 * null/empty/whitespace placeholder group (S7, BE mirror). */
export function isMergeableValue(_value: unknown): boolean {
  return true;
}

export type GroupRun<T> = {
  value: unknown;
  rows: T[];
  startIndex: number;
};

/** Consecutive runs of equal group value. Callers feed rows already
 * sorted by the group fields (dataset sort contract); runs are
 * never re-sorted here, so a mis-sorted feed shows as split groups
 * instead of silently reordering reported rows. */
export function groupRuns<T>(
  rows: readonly T[], valueOf: (row: T) => unknown,
): GroupRun<T>[] {
  const runs: GroupRun<T>[] = [];
  rows.forEach((row, index) => {
    const value = valueOf(row);
    const last = runs[runs.length - 1];
    if (last && groupValueKey(last.value) === groupValueKey(value)) {
      last.rows.push(row);
    } else {
      runs.push({ value, rows: [row], startIndex: index });
    }
  });
  return runs;
}

export type MergeCell = { span: number; hidden: boolean };

/** Rowspan plan for one group's detail rows: per row, per merge
 * column key. A cell merges only over consecutive equal mergeable
 * values inside this group, so a merge can never cross a Cộng /
 * Ghi chú / master boundary. */
export function mergeCellPlan(
  rowValues: readonly Record<string, unknown>[],
  mergeColumnKeys: readonly string[],
): Record<string, MergeCell>[] {
  const plan = rowValues.map(() => ({} as Record<string, MergeCell>));
  for (const key of mergeColumnKeys) {
    let start = 0;
    while (start < rowValues.length) {
      const value = rowValues[start][key];
      let end = start + 1;
      if (isMergeableValue(value)) {
        while (end < rowValues.length
          && groupValueKey(rowValues[end][key]) === groupValueKey(value)) {
          end += 1;
        }
      }
      plan[start][key] = { span: end - start, hidden: false };
      for (let i = start + 1; i < end; i += 1) {
        plan[i][key] = { span: 0, hidden: true };
      }
      start = end;
    }
  }
  return plan;
}


export type MergeSegmentCell = MergeCell & {
  continuation: boolean;
  level: number;
  groupKey: string;
};

export type GroupPlanRow = {
  kind: "MASTER_HEADER" | "DETAIL" | "SUBTOTAL" | "NOTE";
  level: number;
  groupKey: string;
  rowIndices: number[];
  detailIndex?: number;
  /** Run index per group level, outermost first. */
  runPath: number[];
  incomplete: boolean;
  merge: Record<string, MergeSegmentCell>;
  /** Final outermost group note held back so the viewer can
   *  render it after the grand total: detail -> Cộng ->
   *  Tổng cộng -> Ghi chú. Intermediate notes stay in place. */
  deferred?: boolean;
};

export type GroupPlanOptions = {
  hasSubtotal?: (level: number, group: ReportGroup,
    rowIndices: number[]) => boolean;
  hasNote?: (level: number, group: ReportGroup,
    rowIndices: number[]) => boolean;
  incompleteRun?: (level: number, runIndex: number,
    runCount: number, rowIndices: number[]) => boolean;
  mergeValueOf?: (rowIndex: number, columnKey: string,
    group: ReportGroup) => unknown;
  /** Hold the final outermost NOTE out of the group flow.
   *  A function decides per final run (e.g. authored band note
   *  only, never an inferred field note). */
  deferFinalOuterNote?: boolean | ((group: ReportGroup,
    rowIndices: number[]) => boolean);
};

/** Flatten nested groups into rendered rows with merge segments.
 * Detail rows carry one segment cell per merge column of every
 * merge level; a segment spans one innermost run, so it can
 * never cross an inner master header, Cộng or Ghi chú row, and
 * the following segment of the same outer run is a continuation.
 * Equality stays NFC / no-trim / case-sensitive via groupRuns,
 * and null/empty/whitespace values merge as one placeholder. */
export function buildGroupRowPlan(
  groups: readonly ReportGroup[],
  rowIndices: readonly number[],
  valueOf: (rowIndex: number, field: string) => unknown,
  options: GroupPlanOptions = {},
): GroupPlanRow[] {
  const out: GroupPlanRow[] = [];
  if (!groups.length) {
    return rowIndices.map((detailIndex) => ({
      kind: "DETAIL" as const, level: -1, groupKey: "",
      rowIndices: [detailIndex], detailIndex, runPath: [],
      incomplete: false, merge: {},
    }));
  }
  const runCounters = groups.map(() => -1);
  let deferredNote: GroupPlanRow | null = null;
  // Segments already emitted inside the current run of each
  // level; reset when that level starts a new run.
  const segmentCounts = groups.map(() => 0);
  const mergeGroups = groups
    .map((group, level) => ({ group, level }))
    .filter(({ group }) => displayModeOf(group) === "MERGE_ROWS"
      && (group.mergeColumnKeys ?? []).length > 0);

  const emitDetailRun = (rows: number[], runPath: number[],
    incomplete: boolean) => {
    const keys = mergeGroups.flatMap(({ group }) =>
      group.mergeColumnKeys ?? []);
    const values = rows.map((rowIndex) => Object.fromEntries(
      mergeGroups.flatMap(({ group }) =>
        (group.mergeColumnKeys ?? []).map((key) => [key,
          options.mergeValueOf
            ? options.mergeValueOf(rowIndex, key, group)
            : valueOf(rowIndex, group.field)]))));
    const cells = mergeCellPlan(values, keys);
    const owner = new Map<string, { level: number;
      groupKey: string }>();
    for (const { group, level } of mergeGroups) {
      for (const key of group.mergeColumnKeys ?? []) {
        if (!owner.has(key)) {
          owner.set(key, { level, groupKey: group.key });
        }
      }
    }
    rows.forEach((detailIndex, i) => {
      const merge: Record<string, MergeSegmentCell> = {};
      for (const key of keys) {
        const cell = cells[i][key];
        const own = owner.get(key)!;
        merge[key] = {
          ...cell,
          continuation: !cell.hidden && cell.span > 0
            && isMergeableValue(values[i][key])
            && segmentCounts[own.level] > 0
            && cells.slice(0, i).every(
              (prev) => prev[key].hidden || prev[key].span === 0
                || groupValueKey(values[cells.indexOf(prev)][key])
                  === groupValueKey(values[i][key])),
          level: own.level, groupKey: own.groupKey,
        };
      }
      out.push({
        kind: "DETAIL", level: groups.length - 1,
        groupKey: groups[groups.length - 1].key,
        rowIndices: rows, detailIndex, runPath: [...runPath],
        incomplete, merge,
      });
    });
    for (const { level } of mergeGroups) {
      segmentCounts[level] += 1;
    }
  };

  const walk = (level: number, rows: number[],
    runPath: number[], incomplete: boolean) => {
    const group = groups[level];
    // Empty-ish groups close the level in one stable order on
    // every surface: named groups in feed order, then null,
    // then empty string, then whitespace. Pageless used to show
    // empty before null while PDF showed null before empty, and
    // both carried the same "(Khong co gia tri)" label.
    const emptyRank = (value: unknown) => value === null
      || value === undefined || value === "" ? 1
      : typeof value === "string" && value.trim() === "" ? 2 : 0;
    const runs = groupRuns(rows, (i) => valueOf(i, group.field))
      .map((run, index) => ({ run, index }))
      .sort((a, b) => emptyRank(a.run.value) - emptyRank(b.run.value)
        || a.index - b.index)
      .map(({ run }) => run);
    runs.forEach((run, runIndex) => {
      runCounters[level] += 1;
      segmentCounts[level] = 0;
      const path = [...runPath, runCounters[level]];
      const runIncomplete = incomplete || (options.incompleteRun
        ? options.incompleteRun(level, runIndex, runs.length,
          run.rows) : false);
      if (displayModeOf(group) === "MASTER_DETAIL") {
        out.push({
          kind: "MASTER_HEADER", level, groupKey: group.key,
          rowIndices: run.rows, runPath: path,
          incomplete: runIncomplete, merge: {},
        });
      }
      if (level < groups.length - 1) {
        walk(level + 1, run.rows, path, runIncomplete);
      } else {
        emitDetailRun(run.rows, path, runIncomplete);
      }
      // Cộng strictly before Ghi chú, inner level closing first.
      if (!options.hasSubtotal
          || options.hasSubtotal(level, group, run.rows)) {
        out.push({
          kind: "SUBTOTAL", level, groupKey: group.key,
          rowIndices: run.rows, runPath: path,
          incomplete: runIncomplete, merge: {},
        });
      }
      if (options.hasNote
          && options.hasNote(level, group, run.rows)) {
        const note: GroupPlanRow = {
          kind: "NOTE", level, groupKey: group.key,
          rowIndices: run.rows, runPath: path,
          incomplete: runIncomplete, merge: {},
        };
        const defer = level === 0
          && runIndex === runs.length - 1
          && !runIncomplete
          && (typeof options.deferFinalOuterNote === "function"
            ? options.deferFinalOuterNote(group, run.rows)
            : options.deferFinalOuterNote === true);
        if (defer) {
          deferredNote = { ...note, deferred: true };
        } else {
          out.push(note);
        }
      }
    });
  };
  walk(0, [...rowIndices], [], false);
  if (deferredNote) out.push(deferredNote);
  return out;
}

export type GroupAggregate = "SUM" | "COUNT" | "AVERAGE" | "MIN" | "MAX"
  | "DISTINCT_COUNT" | "STDDEV" | "VARIANCE";

/**
 * Parse a raw numeric value without ever re-reading formatted
 * text as canonical decimal. Server feed decimals arrive as
 * canonical strings ("125500000.50"); the old Pageless parse
 * treated them as vi-VN formatted, stripped the dot and summed
 * x100. Sample values arrive locale-formatted ("125.500.000,5").
 * Returns a canonical decimal string (BigInt-safe) or null.
 */
export function parseNumericValue(
  raw: unknown, options: { canonical?: boolean; locale?: string } = {},
): string | null {
  if (typeof raw === "number") {
    return Number.isFinite(raw) ? String(raw) : null;
  }
  if (typeof raw !== "string") return null;
  let text = raw.trim().replace(/[\s\u00a0]/g, "")
    .replace(/(\u20ab|\u0111|%|VND)$/i, "");
  if (!text) return null;
  const canonical = /^-?\d+(\.\d+)?([eE][+-]?\d+)?$/.test(text);
  if (options.canonical || (canonical && !text.includes(","))) {
    // A lone dot with exactly three trailing digits and no other
    // separator is ambiguous ("1.234"): canonical feed wins when
    // flagged; unflagged formatted sample text is vi grouping.
    if (options.canonical || !/^-?\d{1,3}\.\d{3}$/.test(text)) {
      return canonical ? text : null;
    }
  }
  const en = (options.locale ?? "").startsWith("en");
  if (en) {
    text = text.replace(/,/g, "");
  } else if (text.includes(",")) {
    text = text.replace(/\./g, "").replace(",", ".");
  } else {
    // vi grouping dots only: 1.234.567 -> 1234567
    text = text.replace(/\.(?=\d{3}(\.|$))/g, "");
  }
  return /^-?\d+(\.\d+)?$/.test(text) ? text : null;
}

function scaledDecimal(text: string): { scaled: bigint; scale: number } {
  const match = /^(-?)(\d+)(?:\.(\d+))?(?:[eE]([+-]?\d+))?$/
    .exec(text);
  if (!match) return { scaled: 0n, scale: 0 };
  const frac = match[3] ?? "";
  let scaled = BigInt(match[2] + frac);
  let scale = frac.length;
  const exp = Number(match[4] ?? 0);
  if (exp > 0) {
    if (exp >= scale) {
      scaled *= 10n ** BigInt(exp - scale);
      scale = 0;
    } else scale -= exp;
  } else if (exp < 0) scale += -exp;
  return { scaled: match[1] ? -scaled : scaled, scale };
}

/** Group subtotal over raw values, summed as scaled BigInt so
 *  decimal money (1.125.500.000,5) never accumulates binary
 *  float error or a x100 parse. Nulls are excluded; a group of
 *  only nulls yields null (rendered as a dash, never a fake 0).
 *  COUNT counts present values, matching the null exclusion. */
export function aggregateGroupValues(
  values: readonly unknown[], aggregate: GroupAggregate,
): number | null {
  const texts = values
    .map((v) => parseNumericValue(v, { canonical: true }))
    .filter((v): v is string => v !== null);
  if (aggregate === "COUNT") {
    return values.some((v) => v !== null && v !== undefined)
      ? texts.length : null;
  }
  if (aggregate === "DISTINCT_COUNT") {
    const present = values.filter(
      (v) => v !== null && v !== undefined && v !== "");
    return present.length === 0 ? null
      : new Set(present.map((v) => {
          const numeric = parseNumericValue(v,
            { canonical: true });
          return numeric !== null ? `N:${numeric}`
            : `${typeof v}:${String(v)}`;
        })).size;
  }
  if (texts.length === 0) return null;
  const parts = texts.map(scaledDecimal);
  const scale = Math.max(...parts.map((part) => part.scale));
  const scaled = parts.map((part) =>
    part.scaled * 10n ** BigInt(scale - part.scale));
  const toNumber = (value: bigint) => {
    const sign = value < 0n ? "-" : "";
    const digits = (value < 0n ? -value : value).toString()
      .padStart(scale + 1, "0");
    const text = scale === 0 ? sign + digits
      : sign + digits.slice(0, -scale) + "." + digits.slice(-scale);
    return Number(text);
  };
  switch (aggregate) {
    case "SUM":
      return toNumber(scaled.reduce((a, b) => a + b, 0n));
    case "AVERAGE":
      return toNumber(scaled.reduce((a, b) => a + b, 0n))
        / texts.length;
    case "MIN":
      return toNumber(scaled.reduce((a, b) => (b < a ? b : a)));
    case "MAX":
      return toNumber(scaled.reduce((a, b) => (b > a ? b : a)));
    case "VARIANCE":
    case "STDDEV": {
      const text = aggregateDecimal(texts, aggregate);
      return text === null ? null : Number(text);
    }
    default: return null;
  }
}

/** S10 exact group subtotal as a canonical decimal string.
 *  aggregateGroupValues returns Number and loses cents beyond
 *  2^53; Pageless rendering uses this string end to end. */
export function aggregateGroupDecimal(
  values: readonly unknown[], aggregate: GroupAggregate,
  displayScale?: number | null,
): string | null {
  if (aggregate === "DISTINCT_COUNT") {
    // Distinct over text codes too, not only numeric values.
    const count = aggregateGroupValues(values, aggregate);
    return count === null ? null : String(count);
  }
  return aggregateDecimal(
    values.map((v) => parseNumericValue(v, { canonical: true })),
    aggregate, displayScale);
}

/** Distinct note values in first-seen order (NFC equality). A group
 * whose rows carry different notes shows every note; taking the
 * first silently would drop delivery information. */
export function distinctValues(
  values: readonly unknown[],
): unknown[] {
  const seen = new Set<string>();
  const out: unknown[] = [];
  for (const value of values) {
    if (value === null || value === undefined
      || (typeof value === "string" && value.trim() === "")) continue;
    const key = groupValueKey(value);
    if (!seen.has(key)) {
      seen.add(key);
      out.push(value);
    }
  }
  return out;
}

/** Strip bidi overrides and C0 controls from displayed data text:
 * a crafted item name must not visually reorder the row around it.
 * React already escapes markup; this covers direction spoofing. */
export function sanitizeDisplayText(text: string): string {
  return text.replace(
    /[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f\u202a-\u202e\u2066-\u2069]/g,
    "");
}

export type GroupDisplayIssue = {
  code:
    | "GROUP_DISPLAY_MODE" | "GROUP_MASKED" | "GROUP_MERGE_POSITION"
    | "GROUP_MERGE_EMPTY" | "GROUP_MERGE_STALE" | "GROUP_MERGE_COLUMN"
    | "GROUP_NESTED";
  groupIndex: number;
  columnKey?: string;
};

function detailTableColumns(def: ReportDefinition): TableColumn[] {
  const detail = def.bands.find((b) => b.type === "DETAIL");
  const table = detail?.elements.find((e) => e.type === "TABLE");
  return table?.table?.columns ?? [];
}

/** Fail-closed mirror of the server group-display validator.
 * Masked/sensitive group or merge fields are rejected outright:
 * grouping by a hidden value still leaks the number of groups and
 * rows per group through headers, rowspans and subtotals. */
export function validateGroupDisplay(
  def: ReportDefinition,
): GroupDisplayIssue[] {
  const issues: GroupDisplayIssue[] = [];
  // PARITY28-B: root groups validate against the first table
  // inheriting them; own-group tables validate separately
  // below against their own columns/fields.
  const inheriting = def.bands.flatMap((b) => b.elements)
    .find((e) => e.type === "TABLE"
      && e.table?.groups == null);
  const groups = inheriting ? (def.groups ?? []) : [];
  const fields = [...def.dataset.fields,
    ...(def.dataset.detail?.fields ?? [])];
  const columns = inheriting?.table?.columns
    ?? detailTableColumns(def);
  const claimedMergeColumns = new Map<string, number>();
  groups.forEach((group, groupIndex) => {
    if (group.displayMode !== undefined
      && group.displayMode !== "MASTER_DETAIL"
      && group.displayMode !== "MERGE_ROWS"
      && group.displayMode !== "NESTED_SUMMARY") {
      issues.push({ code: "GROUP_DISPLAY_MODE", groupIndex });
    }
    if (fields.find((f) => f.key === group.field)?.sensitive) {
      issues.push({ code: "GROUP_MASKED", groupIndex });
    }
    const mergeKeys = group.mergeColumnKeys ?? [];
    if (displayModeOf(group) === "MERGE_ROWS"
        && def.bands.some((b) => b.type === "GROUP_HEADER"
          && b.groupKey === group.key)) {
      issues.push({ code: "GROUP_MERGE_COLUMN", groupIndex });
    }
    if (displayModeOf(group) === "NESTED_SUMMARY") {
      if (mergeKeys.length > 0) {
        issues.push({ code: "GROUP_MERGE_STALE", groupIndex });
      }
      validateNestedGroup(def, group, groupIndex, columns,
        fields, groups.length, issues);
      return;
    }
    if (group.nested !== undefined) {
      issues.push({ code: "GROUP_NESTED", groupIndex });
    }
    if (displayModeOf(group) !== "MERGE_ROWS") {
      if (mergeKeys.length > 0) {
        issues.push({ code: "GROUP_MERGE_STALE", groupIndex });
      }
      return;
    }
    // Multilevel merge is defined geometry (segment +
    // continuation per deeper boundary); the only cross-level
    // conflict is two groups claiming the same column, whose
    // segments would fight over one cell.
    if (mergeKeys.length === 0) {
      issues.push({ code: "GROUP_MERGE_EMPTY", groupIndex });
    }
    const seen = new Set<string>();
    for (const key of mergeKeys) {
      const column = columns.find((c) => c.key === key);
      const field = column?.expression?.kind === "FIELD"
        ? fields.find((f) => f.key === column.expression.ref)
        : undefined;
      const claimedBy = claimedMergeColumns.get(key);
      if (claimedBy !== undefined && claimedBy !== groupIndex) {
        issues.push({
          code: "GROUP_MERGE_COLUMN", groupIndex, columnKey: key,
        });
      } else {
        claimedMergeColumns.set(key, groupIndex);
      }
      const invalid = seen.has(key) || !column
        || column.visible === false || column.dynamic === true
        || column.expression?.kind !== "FIELD" || !field
        || column.expression.ref !== group.field
        || field.sensitive === true;
      if (invalid) {
        issues.push({
          code: "GROUP_MERGE_COLUMN", groupIndex, columnKey: key,
        });
      }
      seen.add(key);
    }
  });
  // Own-group tables (multi-table): same contract per table.
  for (const element of def.bands.flatMap((b) => b.elements)) {
    if (element.type !== "TABLE" || !element.table?.groups) {
      continue;
    }
    const ownFields = element.table.dataset
      ? [...element.table.dataset.fields,
          ...(element.table.dataset.detail?.fields ?? [])]
      : fields;
    const ownColumns = element.table.columns ?? [];
    element.table.groups.forEach((group, groupIndex) => {
      if (ownFields.find((f) => f.key === group.field)
          ?.sensitive) {
        issues.push({ code: "GROUP_MASKED", groupIndex });
      }
      const mergeKeys = group.mergeColumnKeys ?? [];
      if (displayModeOf(group) === "NESTED_SUMMARY"
          || group.nested !== undefined) {
        // Own-group (multi-table) nested is not lowered yet:
        // fail closed instead of silently flattening it wrong.
        issues.push({ code: "GROUP_NESTED", groupIndex });
        return;
      }
      if (displayModeOf(group) !== "MERGE_ROWS") {
        if (mergeKeys.length > 0) {
          issues.push({ code: "GROUP_MERGE_STALE", groupIndex });
        }
        return;
      }
      if (mergeKeys.length === 0) {
        issues.push({ code: "GROUP_MERGE_EMPTY", groupIndex });
      }
      for (const key of mergeKeys) {
        const column = ownColumns.find((c) => c.key === key);
        const field = column?.expression?.kind === "FIELD"
          ? ownFields.find(
              (f) => f.key === column.expression.ref)
          : undefined;
        if (!column || column.visible === false
            || column.dynamic === true
            || column.expression?.kind !== "FIELD" || !field
            || column.expression.ref !== group.field
            || field.sensitive === true) {
          issues.push({ code: "GROUP_MERGE_COLUMN",
            groupIndex, columnKey: key });
        }
      }
    });
  }
  return issues;
}

const HEX_COLOR = /^#[0-9a-fA-F]{6}$/;

/** Fail-closed NESTED_SUMMARY contract (BE mirror): exactly one
 *  group level, a detail table, summary columns carrying both
 *  group and grand aggregate expressions, detail columns a
 *  non-empty subset, positive widths fitting the table, no
 *  authored group bands, no column groups / row numbers /
 *  dynamic / image / span columns in either sub-table. */
function validateNestedGroup(
  def: ReportDefinition,
  group: ReportGroup,
  groupIndex: number,
  columns: readonly TableColumn[],
  fields: readonly { key: string; sensitive?: boolean }[],
  groupCount: number,
  issues: GroupDisplayIssue[],
): void {
  const bad = (columnKey?: string) => issues.push(
    { code: "GROUP_NESTED", groupIndex, columnKey });
  const nested = group.nested;
  if (groupCount !== 1 || !nested) { bad(); return; }
  if (fields.find((f) => f.key === group.field)?.sensitive) {
    issues.push({ code: "GROUP_MASKED", groupIndex });
  }
  if (def.bands.some((b) =>
    (b.type === "GROUP_HEADER" || b.type === "GROUP_FOOTER")
    && b.groupKey === group.key && b.elements.length > 0)) {
    bad();
  }
  const table = def.bands.flatMap((b) => b.elements)
    .find((e) => e.type === "TABLE" && e.table?.groups == null);
  if (!table?.table) { bad(); return; }
  if ((table.table.columnGroups ?? []).length > 0
      || table.table.rowNumber?.enabled
      || table.table.carryForward?.pageTotal
      || table.table.carryForward?.broughtForward
      || table.table.headerMode === "NONE"
      || (table.table.footerMode !== undefined
        && table.table.footerMode !== "SUMMARY")) {
    bad();
  }
  const tableWidthMm = table.width?.unit === "pt"
    ? table.width.value * 25.4 / 72 : table.width?.value ?? 0;
  const byKey = new Map(columns.map((c) => [c.key, c]));
  const checkList = (
    list: { key: string; widthMm: number }[] | undefined,
    summary: boolean,
  ): number => {
    if (!list?.length) { bad(); return 0; }
    const seen = new Set<string>();
    let total = 0;
    for (const item of list) {
      const column = byKey.get(item.key);
      const field = column?.expression?.kind === "FIELD"
        ? fields.find((f) => f.key === column.expression.ref)
        : undefined;
      if (seen.has(item.key) || !column
          || column.visible === false || column.dynamic
          || column.contentType === "IMAGE"
          || (column.colSpan ?? 1) !== 1
          || (column.rowSpan ?? 1) !== 1
          || field?.sensitive
          || !(item.widthMm >= 5 && item.widthMm <= 400)
          || (summary && (!column.groupFooterExpression
              || !column.footerExpression))) {
        bad(item.key);
      }
      seen.add(item.key);
      total += item.widthMm || 0;
    }
    return total;
  };
  const summaryTotal = checkList(nested.summaryColumns, true);
  const detailTotal = checkList(nested.detailColumns, false);
  if (!(nested.summaryLabelWidthMm >= 10
        && nested.summaryLabelWidthMm <= 400)
      || !(nested.detailIndentMm >= 0
        && nested.detailIndentMm <= 40)
      || (nested.grandTotalPosition !== undefined
        && nested.grandTotalPosition !== "TOP"
        && nested.grandTotalPosition !== "BOTTOM")
      || (nested.summaryLabel !== undefined
        && nested.summaryLabel.length > 200)
      || [nested.detailHeaderBackgroundColor,
          nested.detailHeaderColor, nested.groupValueColor]
        .some((c) => c !== undefined && !HEX_COLOR.test(c))) {
    bad();
  }
  if (tableWidthMm > 0) {
    if (nested.summaryLabelWidthMm + summaryTotal
        > tableWidthMm + 0.6) bad();
    if (nested.detailIndentMm + detailTotal
        > tableWidthMm + 0.6) bad();
  }
}
