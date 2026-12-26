import type {
  GroupDisplayMode, ReportDefinition, ReportGroup, TableColumn,
} from "./reportTypes";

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
 * trim/casefold would merge different items). null, "" and "   "
 * are three distinct groups too. */

export function displayModeOf(
  group: ReportGroup | undefined,
): GroupDisplayMode {
  // Unknown/future modes never merge: the validator rejects them
  // (fail-closed) and rendering falls back to the legacy shape.
  return group?.displayMode === "MERGE_ROWS"
    ? "MERGE_ROWS" : "MASTER_DETAIL";
}

export function groupValueKey(value: unknown): string {
  if (value === null) return "null:";
  if (value === undefined) return "undef:";
  if (typeof value === "string") return `s:${value.normalize("NFC")}`;
  if (value instanceof Date) return `d:${value.getTime()}`;
  return `${typeof value}:${String(value)}`;
}

/** Empty-ish values never merge: a blank rowspan hides how many
 * rows carry no item name, and null/empty/whitespace are distinct
 * groups that must stay individually traceable. */
export function isMergeableValue(value: unknown): boolean {
  return value !== null && value !== undefined
    && !(typeof value === "string" && value.trim() === "");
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
};

/** Flatten nested groups into rendered rows with merge segments.
 * Detail rows carry one segment cell per merge column of every
 * merge level; a segment spans one innermost run, so it can
 * never cross an inner master header, Cộng or Ghi chú row, and
 * the following segment of the same outer run is a continuation.
 * Equality stays NFC / no-trim / case-sensitive via groupRuns,
 * and null/empty/whitespace values never merge (span 1 each). */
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
    const runs = groupRuns(rows, (i) => valueOf(i, group.field));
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
        out.push({
          kind: "NOTE", level, groupKey: group.key,
          rowIndices: run.rows, runPath: path,
          incomplete: runIncomplete, merge: {},
        });
      }
    });
  };
  walk(0, [...rowIndices], [], false);
  return out;
}

export type GroupAggregate = "SUM" | "COUNT" | "AVERAGE" | "MIN" | "MAX";

/** Group subtotal over raw values. Nulls are excluded; a group of
 * only nulls yields null (rendered "—", never a fake 0). COUNT
 * counts present values, matching the null exclusion. */
export function aggregateGroupValues(
  values: readonly unknown[], aggregate: GroupAggregate,
): number | null {
  const numbers = values
    .map((v) => (v === null || v === undefined || v === ""
      ? null : Number(v)))
    .filter((n): n is number => n !== null && Number.isFinite(n));
  if (aggregate === "COUNT") {
    return values.some((v) => v !== null && v !== undefined)
      ? numbers.length : null;
  }
  if (numbers.length === 0) return null;
  switch (aggregate) {
    case "SUM": return numbers.reduce((a, b) => a + b, 0);
    case "AVERAGE":
      return numbers.reduce((a, b) => a + b, 0) / numbers.length;
    case "MIN": return Math.min(...numbers);
    case "MAX": return Math.max(...numbers);
    default: return null;
  }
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
    | "GROUP_MERGE_EMPTY" | "GROUP_MERGE_STALE" | "GROUP_MERGE_COLUMN";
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
  const groups = def.groups ?? [];
  const fields = [...def.dataset.fields,
    ...(def.dataset.detail?.fields ?? [])];
  const columns = detailTableColumns(def);
  const claimedMergeColumns = new Map<string, number>();
  groups.forEach((group, groupIndex) => {
    if (group.displayMode !== undefined
      && group.displayMode !== "MASTER_DETAIL"
      && group.displayMode !== "MERGE_ROWS") {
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
  return issues;
}
