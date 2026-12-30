import type { TableInteractive, TableSortKey } from "./reportTypes";

/** T2 table interactive (Pageless/runtime): per-table filter,
 * group toggle/drill, sort (grouped + authorable) and freeze
 * (header + columns). Pure helpers so the semantics are seeded-
 * testable without a browser; PagelessViewer owns the state.
 *
 * Authored defaults (Bold/Active interactive table): filter,
 * toggle and header sort are on unless the author turns them
 * off in the panel; the header stays frozen (the pre-T2 sticky
 * behaviour) unless turned off; no column is frozen unless the
 * author picks a count. Print/PDF ignore all of it. */

export type TableRuntimeQuery = {
  search?: string;
  sort?: TableSortKey | null;
};

export function interactiveOf(
    table?: { interactive?: TableInteractive } | null):
    Required<Omit<TableInteractive, "sort">> & {
      sort: TableSortKey[];
    } {
  const authored = table?.interactive ?? {};
  return {
    filter: authored.filter !== false,
    toggleGroups: authored.toggleGroups !== false,
    sortable: authored.sortable !== false,
    freezeHeader: authored.freezeHeader !== false,
    freezeColumns: Math.max(0, Math.min(5,
      Math.floor(authored.freezeColumns ?? 0))),
    sort: (authored.sort ?? []).filter((key) =>
      key && typeof key.field === "string" && key.field !== ""
      && (key.direction === "ASC" || key.direction === "DESC")),
  };
}

/** Effective runtime query for one table: the viewer's own
 * search/sort for that element wins; the authored sort is the
 * initial sort until the viewer clicks a header (sort === null
 * in runtime means the viewer explicitly cleared it). */
export function effectiveTableQuery(
    authored: TableInteractive | undefined,
    runtime: TableRuntimeQuery | undefined):
    { search: string; sort: TableSortKey | null } {
  const config = interactiveOf({ interactive: authored });
  return {
    search: config.filter ? (runtime?.search ?? "").trim() : "",
    sort: !config.sortable ? null
      : runtime && "sort" in runtime
        ? runtime.sort ?? null
        : config.sort[0] ?? null,
  };
}

/** Header click cycle per table: none -> ASC -> DESC ->
 * cleared. An authored DESC (viewer has not clicked yet)
 * flips to ASC on first click instead of clearing: the
 * viewer asked to re-sort, not to drop the authored order. */
export function nextTableSort(
    current: TableSortKey | null,
    field: string,
    authored = false): TableSortKey | null {
  if (!current || current.field !== field) {
    return { field, direction: "ASC" };
  }
  if (current.direction === "ASC") {
    return { field, direction: "DESC" };
  }
  return authored ? { field, direction: "ASC" } : null;
}

function compareValues(a: unknown, b: unknown): number {
  const aEmpty = a === null || a === undefined || a === "";
  const bEmpty = b === null || b === undefined || b === "";
  if (aEmpty || bEmpty) return aEmpty === bEmpty ? 0 : aEmpty ? 1 : -1;
  const aNum = typeof a === "number" ? a
    : /^-?\d+(\.\d+)?$/.test(String(a).trim())
      ? Number(String(a).trim()) : NaN;
  const bNum = typeof b === "number" ? b
    : /^-?\d+(\.\d+)?$/.test(String(b).trim())
      ? Number(String(b).trim()) : NaN;
  if (Number.isFinite(aNum) && Number.isFinite(bNum)) {
    return aNum - bNum;
  }
  return String(a).localeCompare(String(b), "vi",
    { numeric: true, sensitivity: "base" });
}

/** Sort row indices by the sort field INSIDE each group run:
 * group order and group membership never change (the server
 * does the same via mergeGroupSort for real rows; this is the
 * sample/client path). Stable for equal keys; empties last in
 * both directions. */
export function sortIndicesWithinGroups(
    indices: number[],
    groupFields: string[],
    valueOf: (index: number, field: string) => unknown,
    sort: TableSortKey | null): number[] {
  if (!sort) return indices;
  const sign = sort.direction === "DESC" ? -1 : 1;
  const out: number[] = [];
  let run: number[] = [];
  const sameGroup = (a: number, b: number) =>
    groupFields.every((field) =>
      String(valueOf(a, field) ?? "")
        === String(valueOf(b, field) ?? ""));
  const flush = () => {
    out.push(...run
      .map((index, order) => ({ index, order }))
      .sort((a, b) => {
        const av = valueOf(a.index, sort.field);
        const bv = valueOf(b.index, sort.field);
        const aEmpty = av === null || av === undefined || av === "";
        const bEmpty = bv === null || bv === undefined || bv === "";
        if (aEmpty || bEmpty) {
          return aEmpty === bEmpty
            ? a.order - b.order : aEmpty ? 1 : -1;
        }
        return sign * compareValues(av, bv) || a.order - b.order;
      })
      .map((entry) => entry.index));
    run = [];
  };
  for (const index of indices) {
    if (run.length && groupFields.length
        && !sameGroup(run[0], index)) {
      flush();
    }
    run.push(index);
  }
  flush();
  return out;
}

/** Structural view of one group-plan row (groupDisplay). */
export type CollapsiblePlanRow = {
  kind: "MASTER_HEADER" | "DETAIL" | "SUBTOTAL" | "NOTE";
  level: number;
  groupKey: string;
  rowIndices: number[];
  detailIndex?: number;
};

/** Stable identity of one group instance for toggle state:
 * element + group + the group path values, so collapsing
 * survives a refetch that returns the same groups. */
export function groupToggleKey(
    elementKey: string,
    groupKey: string,
    pathValues: unknown[]): string {
  return JSON.stringify([elementKey, groupKey,
    ...pathValues.map((value) => String(value ?? ""))]);
}

/** Hide the detail (and deeper group) rows of collapsed group
 * instances; the collapsed header itself and its own subtotal/
 * note stay visible so the reader keeps the group total while
 * drilled up. */
export function filterCollapsedPlan<T extends CollapsiblePlanRow>(
    plan: T[],
    collapsed: Map<string, { level: number; rows: Set<number> }>,
    keyOf: (row: T) => string): T[] {
  if (!collapsed.size) return plan;
  const entries = [...collapsed.entries()];
  return plan.filter((row) => {
    const ownKey = keyOf(row);
    for (const [key, entry] of entries) {
      // The collapsed instance's own header/subtotal/note stay;
      // its detail rows share the toggle key but must hide.
      if (key === ownKey && row.kind !== "DETAIL"
          && row.level === entry.level) continue;
      const covered = row.kind === "DETAIL"
        ? row.detailIndex !== undefined
          && entry.rows.has(row.detailIndex)
        : row.rowIndices.length > 0
          && row.rowIndices.every((index) => entry.rows.has(index));
      if (!covered) continue;
      if (row.kind === "DETAIL" || row.level > entry.level) {
        return false;
      }
      if (row.kind === "MASTER_HEADER"
          && row.level === entry.level) {
        return false;
      }
    }
    return true;
  });
}

/** Frozen-column left offsets (px) from solved column widths:
 * cumulative width of the row-number column plus every frozen
 * leaf before it. Columns past the authored count get null. */
export function freezeLeftOffsets(
    leafWidthsMm: number[],
    freezeColumns: number,
    rowNumberMm = 0): (number | null)[] {
  const pxPerMm = 96 / 25.4;
  let left = rowNumberMm * pxPerMm;
  return leafWidthsMm.map((widthMm, index) => {
    if (index >= freezeColumns) return null;
    const offset = Math.round(left * 100) / 100;
    left += widthMm * pxPerMm;
    return offset;
  });
}
