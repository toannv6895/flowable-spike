import { describe, expect, it } from "vitest";
import {
  aggregateValues, categoryTotals, parseRichText, pivotRows,
} from "./elementRender";

describe("elementRender", () => {
  it("rich text keeps b/i/u/br and drops other markup", () => {
    const segs = parseRichText(
      "<b>Đậm <i>nghiêng</i></b><script>alert(1)</script><br>dòng 2");
    expect(segs.map((s) => s.text).join("|"))
      .toBe("Đậm |nghiêng|alert(1)||dòng 2");
    expect(segs[0].bold).toBe(true);
    expect(segs[1].italic).toBe(true);
    expect(segs.some((s) => s.br)).toBe(true);
  });

  it("aggregate empty/null/long/negative", () => {
    expect(aggregateValues([], "SUM")).toBeNull();
    expect(aggregateValues([null, null], "AVERAGE")).toBeNull();
    expect(aggregateValues([null, -5, 15], "SUM")).toBe(10);
    expect(aggregateValues([null, -5], "COUNT")).toBe(2);
    expect(aggregateValues([-5, 15], "MIN")).toBe(-5);
    expect(aggregateValues([-5, 15], "MAX")).toBe(15);
  });

  it("pivot matrix/crosstab totals incl null label", () => {
    const rows = [
      { r: "Bắc", c: "A", v: 10 }, { r: "Bắc", c: "B", v: -2 },
      { r: null, c: "A", v: 5 }, { r: "Bắc", c: "A", v: null },
    ];
    const pivot = pivotRows(rows, "r", "c", "v", "SUM",
      (v) => typeof v === "number" ? v : null,
      (v) => v == null ? "—" : String(v));
    expect(pivot.cell("Bắc", "A")).toBe(10);
    expect(pivot.rowTotal("Bắc")).toBe(8);
    expect(pivot.colTotal("A")).toBe(15);
    expect(pivot.grand).toBe(13);
    expect(pivot.rows).toContain("—");
  });

  it("category totals skip null values, keep order", () => {
    const rows = [
      { c: "X", v: 3 }, { c: "Y", v: null }, { c: "X", v: 4 },
      { c: "Y", v: 1 },
    ];
    expect(categoryTotals(rows, "c", "v",
      (v) => typeof v === "number" ? v : null, String))
      .toEqual([{ label: "X", value: 7 }, { label: "Y", value: 1 }]);
    expect(categoryTotals([], "c", "v", () => 1, String)).toEqual([]);
  });
});
