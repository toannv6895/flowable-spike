import { describe, expect, it } from "vitest";
import { seriesTotals } from "./elementRender";
import { CHART_TYPES } from "./reportTypes";
import { chartTypeLabel } from "./designerUi";

describe("parity elements C", () => {
  it("chart catalog has stacked/scatter/time-series with labels", () => {
    for (const type of ["STACKED_BAR", "STACKED_LINE",
      "STACKED_AREA", "SCATTER", "TIME_SERIES", "AREA",
      "PIE", "DOUGHNUT"]) {
      expect(CHART_TYPES).toContain(type);
      expect(chartTypeLabel(type)).toBeTruthy();
      expect(chartTypeLabel(type)).not.toBe(type);
    }
  });
  it("seriesTotals sums duplicate category x series cells", () => {
    const rows = [
      { month: "01", region: "Bắc", amount: 100 },
      { month: "01", region: "Nam", amount: 300 },
      { month: "01", region: "Bắc", amount: 50 },
      { month: "02", region: "Bắc", amount: 500 },
    ];
    const grid = seriesTotals(rows, "month", "region", "amount",
      (v) => typeof v === "number" ? v : null,
      (v) => String(v ?? ""));
    expect(grid.categories).toEqual(["01", "02"]);
    expect(grid.series).toEqual(["Bắc", "Nam"]);
    expect(grid.cells.get("01Bắc")).toBe(150);
    expect(grid.cells.get("01Nam")).toBe(300);
  });
});
