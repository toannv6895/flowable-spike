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
  const mergeIndexes = groups
    .map((g, i) => (g.displayMode === "MERGE_ROWS" ? i : -1))
    .filter((i) => i >= 0);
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
    // One merge level, innermost: nested rowspans over subtotal
    // rows have no defined geometry, so they are rejected rather
    // than rendered approximately.
    if (groupIndex !== groups.length - 1 || mergeIndexes.length > 1) {
      issues.push({ code: "GROUP_MERGE_POSITION", groupIndex });
    }
    if (mergeKeys.length === 0) {
      issues.push({ code: "GROUP_MERGE_EMPTY", groupIndex });
    }
    const seen = new Set<string>();
    for (const key of mergeKeys) {
      const column = columns.find((c) => c.key === key);
      const field = column?.expression?.kind === "FIELD"
        ? fields.find((f) => f.key === column.expression.ref)
        : undefined;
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
