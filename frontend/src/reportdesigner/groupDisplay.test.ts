import { describe, expect, it } from "vitest";
import {
  aggregateGroupValues, distinctValues, displayModeOf, groupRuns,
  mergeCellPlan, sanitizeDisplayText, validateGroupDisplay,
} from "./groupDisplay";
import { mm, type ReportDefinition } from "./reportTypes";
import { setGroupDisplayMode, setGroups, validateLocal } from "./designerModel";

describe("group equality (NFC, no trim, case-sensitive)", () => {
  it("NFC and NFD spellings are one group; case/space differ", () => {
    const nfc = "Cà phê";
    const nfd = nfc.normalize("NFD");
    const runs = groupRuns(
      [nfc, nfd, "cà phê", `${nfc} `, null, "", "   ", null],
      (v) => v);
    // S7: null/empty/whitespace are one placeholder group
    // (BE mirror), including the later null in the same run.
    expect(runs.map((r) => r.rows.length))
      .toEqual([2, 1, 1, 4]);
  });

  it("non-consecutive repeats stay split runs (no silent re-sort)", () => {
    const runs = groupRuns(["A", "B", "A"], (v) => v);
    expect(runs.map((r) => r.value)).toEqual(["A", "B", "A"]);
  });
});

describe("mergeCellPlan", () => {
  it("rowspan over consecutive equal item names only", () => {
    const plan = mergeCellPlan([
      { itemName: "Xi măng", unit: "bao" },
      { itemName: "Xi măng", unit: "bao" },
      { itemName: "Xi măng", unit: "tấn" },
      { itemName: "Thép", unit: "cây" },
    ], ["itemName", "unit"]);
    expect(plan.map((p) => p.itemName.span)).toEqual([3, 0, 0, 1]);
    expect(plan.map((p) => p.itemName.hidden))
      .toEqual([false, true, true, false]);
    expect(plan.map((p) => p.unit.span)).toEqual([2, 0, 1, 1]);
  });

  it("null/empty/whitespace merge into one placeholder", () => {
    const plan = mergeCellPlan(
      [{ n: null }, { n: null }, { n: "" }, { n: "" },
        { n: "  " }, { n: "  " }], ["n"]);
    expect(plan.map((p) => p.n.span)).toEqual([6, 0, 0, 0, 0, 0]);
    expect(plan.map((p) => p.n.hidden))
      .toEqual([false, true, true, true, true, true]);
  });
});

describe("aggregateGroupValues", () => {
  it("sums with negatives and decimals, excludes nulls", () => {
    expect(aggregateGroupValues([10, -3, null, 2.5], "SUM")).toBe(9.5);
    expect(aggregateGroupValues([null, null], "SUM")).toBeNull();
    expect(aggregateGroupValues([null], "COUNT")).toBeNull();
    expect(aggregateGroupValues([1, null, 2], "COUNT")).toBe(2);
    expect(aggregateGroupValues([4, 8], "AVERAGE")).toBe(6);
  });
});

describe("distinctValues + sanitize", () => {
  it("keeps every distinct note in order", () => {
    expect(distinctValues(["giao sáng", null, "giao sáng", "gọi trước"]))
      .toEqual(["giao sáng", "gọi trước"]);
  });
  it("strips bidi override and controls, keeps Vietnamese", () => {
    expect(sanitizeDisplayText("Xi\u202emăng\u0007 PCB40"))
      .toBe("Ximăng PCB40");
  });
});

function defWith(
  groups: ReportDefinition["groups"],
  extra: Partial<ReportDefinition> = {},
): ReportDefinition {
  return {
    schemaVersion: 1, key: "r", name: "R", locale: "vi-VN",
    page: { size: "A4", orientation: "PORTRAIT",
      margins: { top: mm(12), right: mm(12), bottom: mm(12),
        left: mm(12) } },
    dataset: { sourceType: "SAMPLE", sourceKey: "s", maxRows: 100,
      fields: [
        { key: "itemName", label: "Tên hàng", type: "STRING" },
        { key: "qty", label: "SL", type: "NUMBER" },
        { key: "secret", label: "Bí mật", type: "STRING",
          sensitive: true },
      ],
      sort: (groups ?? []).map((g) => ({
        field: g.field, direction: "ASC" as const })) },
    groups,
    bands: [{ key: "detail", type: "DETAIL", height: mm(30),
      elements: [{ key: "t", type: "TABLE", x: mm(0), y: mm(0),
        width: mm(186), height: mm(30),
        table: { repeatHeader: true, columns: [
          { key: "itemName", label: "Tên hàng", width: mm(80),
            expression: { kind: "FIELD", ref: "itemName" } },
          { key: "qty", label: "SL", width: mm(30),
            expression: { kind: "FIELD", ref: "qty" } },
          { key: "secret", label: "Bí mật", width: mm(30),
            expression: { kind: "FIELD", ref: "secret" } },
          { key: "hidden", label: "Ẩn", width: mm(30),
            visible: false,
            expression: { kind: "FIELD", ref: "qty" } },
        ] } }] }],
    ...extra,
  };
}

describe("validateGroupDisplay (fail-closed)", () => {
  it("absent mode is MASTER_DETAIL and valid", () => {
    const def = defWith([{ key: "g", field: "itemName" }]);
    expect(displayModeOf(def.groups?.[0])).toBe("MASTER_DETAIL");
    expect(validateGroupDisplay(def)).toEqual([]);
  });

  it("valid MERGE_ROWS on the item-name column", () => {
    const def = defWith([{ key: "g", field: "itemName",
      displayMode: "MERGE_ROWS", mergeColumnKeys: ["itemName"] }]);
    expect(validateGroupDisplay(def)).toEqual([]);
  });

  it("rejects unknown mode, empty/stale/duplicate merge keys", () => {
    const unknown = defWith([{ key: "g", field: "itemName",
      displayMode: "FLAT" as never }]);
    expect(validateGroupDisplay(unknown).map((i) => i.code))
      .toContain("GROUP_DISPLAY_MODE");
    const empty = defWith([{ key: "g", field: "itemName",
      displayMode: "MERGE_ROWS", mergeColumnKeys: [] }]);
    expect(validateGroupDisplay(empty).map((i) => i.code))
      .toContain("GROUP_MERGE_EMPTY");
    const stale = defWith([{ key: "g", field: "itemName",
      displayMode: "MASTER_DETAIL",
      mergeColumnKeys: ["itemName"] }]);
    expect(validateGroupDisplay(stale).map((i) => i.code))
      .toContain("GROUP_MERGE_STALE");
    const dup = defWith([{ key: "g", field: "itemName",
      displayMode: "MERGE_ROWS",
      mergeColumnKeys: ["itemName", "itemName"] }]);
    expect(validateGroupDisplay(dup).map((i) => i.code))
      .toContain("GROUP_MERGE_COLUMN");
  });

  it("rejects masked group/merge, hidden and unknown columns", () => {
    const maskedGroup = defWith([{ key: "g", field: "secret" }]);
    expect(validateGroupDisplay(maskedGroup).map((i) => i.code))
      .toContain("GROUP_MASKED");
    for (const key of ["secret", "hidden", "nope"]) {
      const def = defWith([{ key: "g", field: "itemName",
        displayMode: "MERGE_ROWS", mergeColumnKeys: [key] }]);
      expect(validateGroupDisplay(def).map((i) => i.code),
        key).toContain("GROUP_MERGE_COLUMN");
    }
  });

  it("merge level may be outer with a master inner level", () => {
    const def = defWith([
      { key: "g1", field: "itemName", displayMode: "MERGE_ROWS",
        mergeColumnKeys: ["itemName"] },
      { key: "g2", field: "qty" },
    ]);
    expect(validateGroupDisplay(def)).toEqual([]);
  });
});


describe("designer integration", () => {
  it("validateLocal surfaces group display errors, property=groups", () => {
    const def = defWith([{ key: "g", field: "itemName",
      displayMode: "MERGE_ROWS", mergeColumnKeys: ["secret"] }]);
    const issues = validateLocal(def)
      .filter((i) => i.code === "GROUP_MERGE_COLUMN");
    expect(issues).toHaveLength(1);
    expect(issues[0].property).toBe("groups");
    expect(issues[0].severity).toBe("error");
  });

  it("switching to MERGE_ROWS drops the group header band", () => {
    const def = defWith([{ key: "g", field: "itemName" }]);
    const merged = setGroupDisplayMode(def, "g", "MERGE_ROWS");
    expect(merged.groups?.[0].mergeColumnKeys).toEqual(["itemName"]);
    expect(merged.bands.some((b) => b.type === "GROUP_HEADER"))
      .toBe(false);
    expect(validateLocal(merged).filter(
      (i) => i.code.startsWith("GROUP_"))).toEqual([]);
    const master = setGroupDisplayMode(merged, "g", "MASTER_DETAIL");
    expect(master.bands.some((b) => b.type === "GROUP_HEADER"))
      .toBe(true);
    expect(master.groups?.[0].mergeColumnKeys).toBeUndefined();
  });

  it("setGroups keeps display mode when the level field changes", () => {
    const def = defWith([{ key: "g", field: "itemName",
      displayMode: "MERGE_ROWS", mergeColumnKeys: ["itemName"] }]);
    const next = setGroups(def, ["qty"]);
    expect(next.groups?.[0].field).toBe("qty");
    expect(next.groups?.[0].displayMode).toBe("MERGE_ROWS");
    expect(next.groups?.[0].mergeColumnKeys).toEqual(["itemName"]);
  });
});
