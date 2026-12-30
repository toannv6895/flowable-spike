import { describe, expect, it } from "vitest";
import {
  effectiveTableQuery, filterCollapsedPlan, freezeLeftOffsets,
  groupToggleKey, interactiveOf, nextTableSort,
  sortIndicesWithinGroups, type CollapsiblePlanRow,
} from "./tableInteractive";

/** T2 seeded regression: per-table filter/toggle/sort/freeze
 * semantics (the four carry-over majors). */
describe("table interactive config", () => {
  it("defaults filter/toggle/sortable/freezeHeader on, no frozen columns", () => {
    expect(interactiveOf(undefined)).toEqual({
      filter: true, toggleGroups: true, sortable: true,
      freezeHeader: true, freezeColumns: 0, sort: [],
    });
    expect(interactiveOf({ interactive: {
      filter: false, freezeColumns: 99,
      sort: [{ field: "amount", direction: "DESC" },
        { field: "", direction: "ASC" }],
    } })).toMatchObject({
      filter: false, freezeColumns: 5,
      sort: [{ field: "amount", direction: "DESC" }],
    });
  });

  it("authored sort is initial; runtime wins; cleared stays cleared", () => {
    const authored = {
      sort: [{ field: "amount", direction: "DESC" as const }],
    };
    expect(effectiveTableQuery(authored, undefined).sort)
      .toEqual({ field: "amount", direction: "DESC" });
    expect(effectiveTableQuery(authored,
      { sort: { field: "name", direction: "ASC" } }).sort)
      .toEqual({ field: "name", direction: "ASC" });
    expect(effectiveTableQuery(authored, { sort: null }).sort)
      .toBeNull();
    expect(effectiveTableQuery(
      { ...authored, sortable: false }, undefined).sort).toBeNull();
    expect(effectiveTableQuery({ filter: false },
      { search: "abc" }).search).toBe("");
    expect(effectiveTableQuery(undefined,
      { search: "  abc " }).search).toBe("abc");
  });

  it("header click cycles ASC, DESC, cleared per field", () => {
    expect(nextTableSort(null, "amount"))
      .toEqual({ field: "amount", direction: "ASC" });
    expect(nextTableSort(
      { field: "amount", direction: "ASC" }, "amount"))
      .toEqual({ field: "amount", direction: "DESC" });
    expect(nextTableSort(
      { field: "amount", direction: "DESC" }, "amount")).toBeNull();
    expect(nextTableSort(
      { field: "amount", direction: "DESC" }, "name"))
      .toEqual({ field: "name", direction: "ASC" });
    // Authored DESC flips to ASC on first click, not clear.
    expect(nextTableSort(
      { field: "amount", direction: "DESC" }, "amount", true))
      .toEqual({ field: "amount", direction: "ASC" });
  });
});

describe("sort within groups", () => {
  const rows = [
    { dept: "A", amount: 30 }, { dept: "A", amount: 10 },
    { dept: "A", amount: null }, { dept: "B", amount: 5 },
    { dept: "B", amount: 50 }, { dept: "A", amount: 1 },
  ];
  const valueOf = (i: number, field: string) =>
    (rows[i] as Record<string, unknown>)[field];

  it("sorts inside each group run, never across groups", () => {
    expect(sortIndicesWithinGroups([0, 1, 2, 3, 4, 5],
      ["dept"], valueOf, { field: "amount", direction: "ASC" }))
      .toEqual([1, 0, 2, 3, 4, 5]);
    expect(sortIndicesWithinGroups([0, 1, 2, 3, 4, 5],
      ["dept"], valueOf, { field: "amount", direction: "DESC" }))
      .toEqual([0, 1, 2, 4, 3, 5]);
  });

  it("flat sort keeps empties last both ways and is stable", () => {
    expect(sortIndicesWithinGroups([0, 1, 2], [], valueOf,
      { field: "amount", direction: "DESC" })).toEqual([0, 1, 2]);
    expect(sortIndicesWithinGroups([0, 1, 2], [], valueOf, null))
      .toEqual([0, 1, 2]);
  });
});

describe("group toggle collapse", () => {
  const plan: (CollapsiblePlanRow & { id: string })[] = [
    { id: "hA", kind: "MASTER_HEADER", level: 0,
      groupKey: "dept", rowIndices: [0, 1] },
    { id: "d0", kind: "DETAIL", level: 0, groupKey: "dept",
      rowIndices: [0], detailIndex: 0 },
    { id: "d1", kind: "DETAIL", level: 0, groupKey: "dept",
      rowIndices: [1], detailIndex: 1 },
    { id: "sA", kind: "SUBTOTAL", level: 0,
      groupKey: "dept", rowIndices: [0, 1] },
    { id: "hB", kind: "MASTER_HEADER", level: 0,
      groupKey: "dept", rowIndices: [2] },
    { id: "d2", kind: "DETAIL", level: 0, groupKey: "dept",
      rowIndices: [2], detailIndex: 2 },
    { id: "sB", kind: "SUBTOTAL", level: 0,
      groupKey: "dept", rowIndices: [2] },
  ];
  const keyOf = (row: typeof plan[number]) =>
    groupToggleKey("tbl", row.groupKey,
      [row.rowIndices[0] < 2 ? "A" : "B"]);

  it("collapsing A hides its details, keeps header + subtotal + B", () => {
    const collapsed = new Map([[keyOf(plan[0]),
      { level: 0, rows: new Set([0, 1]) }]]);
    expect(filterCollapsedPlan(plan, collapsed, keyOf)
      .map((row) => row.id))
      .toEqual(["hA", "sA", "hB", "d2", "sB"]);
  });

  it("no collapse returns the plan unchanged", () => {
    expect(filterCollapsedPlan(plan, new Map(), keyOf))
      .toHaveLength(plan.length);
  });
});

describe("freeze columns", () => {
  it("cumulative px offsets incl. row-number column", () => {
    const offsets = freezeLeftOffsets([25.4, 50.8, 10], 2, 12.7);
    expect(offsets[0]).toBeCloseTo(48, 1);
    expect(offsets[1]).toBeCloseTo(144, 1);
    expect(offsets[2]).toBeNull();
    expect(freezeLeftOffsets([10, 10], 0)).toEqual([null, null]);
  });
});
