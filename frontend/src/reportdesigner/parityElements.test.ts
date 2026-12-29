import { describe, expect, it } from "vitest";
import { seriesTotals } from "./elementRender";
import {
  BARCODE_SYMBOLOGIES, BARCODE_SYMBOLOGY_LABELS, CHART_TYPES,
} from "./reportTypes";
import { chartTypeLabel } from "./designerUi";

describe("parity elements C", () => {
  it("chart catalog has stacked/scatter/time-series with labels", () => {
    for (const type of ["STACKED_BAR", "STACKED_LINE",
      "STACKED_AREA", "SCATTER", "TIME_SERIES", "AREA",
      "PIE", "DOUGHNUT", "COLUMN_3D", "BAR_3D", "PIE_3D",
      "GANTT"]) {
      expect(CHART_TYPES).toContain(type);
      expect(chartTypeLabel(type)).toBeTruthy();
      expect(chartTypeLabel(type)).not.toBe(type);
    }
  });
  it("barcode catalog covers CODE39/UPC/EAN/ITF/DataMatrix", () => {
    expect(BARCODE_SYMBOLOGIES).toEqual([
      "CODE128", "CODE39", "EAN13", "EAN8", "UPCA", "UPCE", "ITF",
      "DATAMATRIX",
    ]);
    for (const s of BARCODE_SYMBOLOGIES) {
      expect(BARCODE_SYMBOLOGY_LABELS[s]).toBeTruthy();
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
