import { describe, expect, it } from "vitest";
import {
  buildGroupRowPlan, validateGroupDisplay,
} from "./groupDisplay";
import { mm, type ReportDefinition, type ReportGroup }
  from "./reportTypes";

const rows = [
  { customer: "Công ty Ánh Dương", item: "Xi măng PCB40", qty: 2 },
  { customer: "Công ty Ánh Dương", item: "Xi măng PCB40", qty: 3 },
  { customer: "Công ty Ánh Dương", item: "Thép cây D10", qty: 5 },
  { customer: "Công ty Ánh Dương", item: "Thép cây D10", qty: null },
  { customer: "Hộ kinh doanh Bảy", item: "Xi măng PCB40", qty: 7 },
  { customer: null, item: null, qty: 1 },
  { customer: null, item: null, qty: 1 },
  { customer: "  ", item: "Gạch ống", qty: 9 },
];
const valueOf = (i: number, field: string) =>
  (rows[i] as Record<string, unknown>)[field];
const merge = (key: string, field: string): ReportGroup => ({
  key, field, displayMode: "MERGE_ROWS", mergeColumnKeys: [field],
});
const master = (key: string, field: string): ReportGroup => ({
  key, field, displayMode: "MASTER_DETAIL",
});
const opts = { hasNote: () => true };

describe("buildGroupRowPlan multilevel merge", () => {
  it("merge+merge: outer segment breaks at inner Cộng, "
    + "continuation reprints, inner closes before outer", () => {
    const plan = buildGroupRowPlan(
      [merge("byCustomer", "customer"), merge("byItem", "item")],
      rows.map((_, i) => i), valueOf, opts);
    const detail = plan.filter((r) => r.kind === "DETAIL");
    // Customer segment = one item run, never crossing Cộng.
    // S7: null customer rows merge; the whitespace customer
    // is the same placeholder group, reprinted as a
    // continuation after the inner Cộng.
    // Inner named groups sort before the placeholder item
    // run, so the whitespace-customer row renders first.
    expect(detail.map((r) => r.merge.customer.span))
      .toEqual([2, 0, 2, 0, 1, 1, 2, 0]);
    expect(detail.map((r) => r.merge.customer.continuation))
      .toEqual([false, false, true, false, false, false,
        true, false]);
    // Same item under another customer is a new anchor.
    expect(detail.map((r) => r.merge.item.span))
      .toEqual([2, 0, 2, 0, 1, 1, 2, 0]);
    expect(detail[4].merge.item.continuation).toBe(false);
    const kinds = plan.map((r) => `${r.kind}:${r.level}`);
    expect(kinds).toEqual([
      "DETAIL:1", "DETAIL:1", "SUBTOTAL:1", "NOTE:1",
      "DETAIL:1", "DETAIL:1", "SUBTOTAL:1", "NOTE:1",
      "SUBTOTAL:0", "NOTE:0",
      "DETAIL:1", "SUBTOTAL:1", "NOTE:1", "SUBTOTAL:0", "NOTE:0",
      "DETAIL:1", "SUBTOTAL:1", "NOTE:1",
      "DETAIL:1", "DETAIL:1", "SUBTOTAL:1", "NOTE:1",
      "SUBTOTAL:0", "NOTE:0",
    ]);
    // Cộng strictly before Ghi chú at every level.
    plan.forEach((row, i) => {
      if (row.kind === "NOTE") {
        expect(plan[i - 1].kind).toBe("SUBTOTAL");
        expect(plan[i - 1].level).toBe(row.level);
      }
    });
  });

  it("master outer + merge inner, and merge outer + master inner",
    () => {
      const a = buildGroupRowPlan(
        [master("byCustomer", "customer"), merge("byItem", "item")],
        [0, 1, 2, 3, 4], valueOf, opts);
      expect(a.filter((r) => r.kind === "MASTER_HEADER")
        .map((r) => r.level)).toEqual([0, 0]);
      expect(a.filter((r) => r.kind === "DETAIL")
        .map((r) => r.merge.item.span)).toEqual([2, 0, 2, 0, 1]);

      const b = buildGroupRowPlan(
        [merge("byCustomer", "customer"), master("byItem", "item")],
        [0, 1, 2, 3, 4], valueOf, opts);
      expect(b.map((r) => r.kind)).toEqual([
        "MASTER_HEADER", "DETAIL", "DETAIL", "SUBTOTAL", "NOTE",
        "MASTER_HEADER", "DETAIL", "DETAIL", "SUBTOTAL", "NOTE",
        "SUBTOTAL", "NOTE",
        "MASTER_HEADER", "DETAIL", "SUBTOTAL", "NOTE",
        "SUBTOTAL", "NOTE",
      ]);
      const detail = b.filter((r) => r.kind === "DETAIL");
      expect(detail.map((r) => r.merge.customer.span))
        .toEqual([2, 0, 2, 0, 1]);
      expect(detail[2].merge.customer.continuation).toBe(true);
      expect(detail[4].merge.customer.continuation).toBe(false);
    });

  it("three levels, NFC equality, case/space stay split", () => {
    const data = [
      { a: "Cà phê", b: "X", c: "1" },
      { a: "Cà phê".normalize("NFD"), b: "X", c: "1" },
      { a: "cà phê", b: "X", c: "1" },
      { a: "Cà phê ", b: "X", c: "1" },
    ];
    const plan = buildGroupRowPlan(
      [merge("ga", "a"), merge("gb", "b"), merge("gc", "c")],
      [0, 1, 2, 3],
      (i, f) => (data[i] as Record<string, unknown>)[f], opts);
    const detail = plan.filter((r) => r.kind === "DETAIL");
    expect(detail.map((r) => r.merge.a.span)).toEqual([2, 0, 1, 1]);
    expect(detail.map((r) => r.runPath))
      .toEqual([[0, 0, 0], [0, 0, 0], [1, 1, 1], [2, 2, 2]]);
    expect(plan.filter((r) => r.kind === "SUBTOTAL")
      .map((r) => r.level)).toEqual([2, 1, 0, 2, 1, 0, 2, 1, 0]);
  });

  it("incomplete last outer run propagates to children", () => {
    const plan = buildGroupRowPlan(
      [merge("byCustomer", "customer"), merge("byItem", "item")],
      [0, 1, 4], valueOf, {
        ...opts,
        incompleteRun: (level, runIndex, runCount) =>
          level === 0 && runIndex === runCount - 1,
      });
    expect(plan.filter((r) => r.rowIndices.includes(4))
      .every((r) => r.incomplete)).toBe(true);
    expect(plan.filter((r) => r.rowIndices.includes(0))
      .every((r) => !r.incomplete)).toBe(true);
  });
});

function defWith(groups: ReportGroup[]): ReportDefinition {
  return {
    schemaVersion: 1, key: "r", name: "R", locale: "vi-VN",
    page: { size: "A4", orientation: "PORTRAIT",
      margins: { top: mm(12), right: mm(12), bottom: mm(12),
        left: mm(12) } },
    dataset: { sourceType: "SAMPLE", sourceKey: "s", maxRows: 100,
      fields: [
        { key: "customer", label: "Khách hàng", type: "STRING" },
        { key: "item", label: "Tên hàng", type: "STRING" },
        { key: "qty", label: "SL", type: "NUMBER" },
      ],
      sort: groups.map((g) => ({
        field: g.field, direction: "ASC" as const })) },
    groups,
    bands: [{ key: "detail", type: "DETAIL", height: mm(30),
      elements: [{ key: "t", type: "TABLE", x: mm(0), y: mm(0),
        width: mm(186), height: mm(30),
        table: { repeatHeader: true, columns: [
          { key: "customer", label: "Khách hàng", width: mm(60),
            expression: { kind: "FIELD", ref: "customer" } },
          { key: "item", label: "Tên hàng", width: mm(60),
            expression: { kind: "FIELD", ref: "item" } },
          { key: "qty", label: "SL", width: mm(30),
            expression: { kind: "FIELD", ref: "qty" } },
        ] } }] }],
  };
}

describe("validateGroupDisplay multilevel", () => {
  it("two merge levels and mixed modes are valid", () => {
    expect(validateGroupDisplay(defWith([
      merge("g1", "customer"), merge("g2", "item")]))).toEqual([]);
    expect(validateGroupDisplay(defWith([
      merge("g1", "customer"), master("g2", "item")]))).toEqual([]);
    expect(validateGroupDisplay(defWith([
      master("g1", "customer"), merge("g2", "item")]))).toEqual([]);
  });

  it("same merge column claimed by two groups is rejected", () => {
    const def = defWith([
      merge("g1", "customer"),
      { key: "g2", field: "customer", displayMode: "MERGE_ROWS",
        mergeColumnKeys: ["customer"] },
    ]);
    expect(validateGroupDisplay(def).map((i) => i.code))
      .toContain("GROUP_MERGE_COLUMN");
  });
});

describe("deferred final outer note", () => {
  it("defers only the last outer note; intermediate and inner notes stay", () => {
    const plan = buildGroupRowPlan(
      [master("byCustomer", "customer"), merge("byItem", "item")],
      [0, 1, 2, 3, 4], valueOf,
      { ...opts, deferFinalOuterNote: true });
    const notes = plan.filter((r) => r.kind === "NOTE");
    expect(notes.filter((r) => r.deferred)).toHaveLength(1);
    expect(plan[plan.length - 1].kind).toBe("NOTE");
    expect(plan[plan.length - 1].level).toBe(0);
    expect(plan[plan.length - 1].deferred).toBe(true);
    // The row before the deferred note is the outer subtotal of the
    // final group; the viewer renders the grand total between them.
    expect(plan[plan.length - 2].kind).toBe("SUBTOTAL");
    expect(plan[plan.length - 2].level).toBe(0);
    // Intermediate outer note and every inner note are not deferred.
    expect(notes.slice(0, -1).every((r) => !r.deferred)).toBe(true);
    expect(notes.filter((r) => r.level === 1)
      .every((r) => !r.deferred)).toBe(true);
  });

  it("predicate can refuse deferral (inferred field note)", () => {
    const plan = buildGroupRowPlan(
      [master("byCustomer", "customer")],
      [0, 4], valueOf,
      { ...opts, deferFinalOuterNote: () => false });
    expect(plan.some((r) => r.deferred)).toBe(false);
  });

  it("incomplete final run is never deferred", () => {
    const plan = buildGroupRowPlan(
      [master("byCustomer", "customer")],
      [0, 4], valueOf, {
        ...opts,
        deferFinalOuterNote: true,
        incompleteRun: (level, runIndex, runCount) =>
          level === 0 && runIndex === runCount - 1,
      });
    expect(plan.some((r) => r.deferred)).toBe(false);
  });
});
