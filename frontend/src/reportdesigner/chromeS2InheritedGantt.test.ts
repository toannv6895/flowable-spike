import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  addElement, buildBlankTableElement, chartHasAxisSection,
  createEmptyReport, defaultElement, fontSizeOverrideChanged,
  validateLocal, withChartType, withHeaderFontSize,
} from "./designerModel";
import { tableStyleOf, type ReportElement } from "./reportTypes";

/** S2 seeded regression (chrome audit sections 1+2): inherited font
 * markers, GANTT hidden-expression round-trips, pie-family
 * axis section hidden with model values kept. */

const tsx = () => readFileSync(
  "src/reportdesigner/ReportDesigner.tsx", "utf8");

describe("S2 inherited font marker", () => {
  it("new blank-table columns carry no font-size seed", () => {
    const table = buildBlankTableElement(
      createEmptyReport("s2blank", "Bảng"));
    for (const col of table.table!.columns) {
      expect(col.cell?.fontSizePt).toBeUndefined();
      expect(col.headerCell?.fontSizePt).toBeUndefined();
      expect(col.footerCell?.fontSizePt).toBeUndefined();
      // Resolved inherited size is still the table default.
      expect(tableStyleOf(table.table).fontSizePt).toBe(9);
      expect(fontSizeOverrideChanged(
        col.cell?.fontSizePt, 9)).toBe(false);
    }
  });

  it("marker means differs-from-inherited, explicit equal is clearable but unmarked", () => {
    expect(fontSizeOverrideChanged(undefined, 9)).toBe(false);
    expect(fontSizeOverrideChanged(9, 9)).toBe(false);
    expect(fontSizeOverrideChanged(11, 9)).toBe(true);
    expect(fontSizeOverrideChanged(11, 11)).toBe(false);
    expect(fontSizeOverrideChanged(14, 11)).toBe(true);
  });

  it("header font reset clears every column back to inherited", () => {
    const table = buildBlankTableElement(
      createEmptyReport("s2hdr", "Bảng")).table!;
    const set = withHeaderFontSize(table, 12);
    expect(set.columns.every(
      (c) => c.headerCell?.fontSizePt === 12)).toBe(true);
    const cleared = withHeaderFontSize(set, undefined);
    expect(cleared.columns.every(
      (c) => c.headerCell?.fontSizePt === undefined)).toBe(true);
  });

  it("panel wires dimmed inherited rows, default table font and back-to-inherited", () => {
    const src = tsx();
    expect(src).toContain("column.header-font-size-override");
    expect(src).toContain("table.font-family");
    expect(src).toContain("propResetToInherited");
    expect(src).toContain("inheritedFromTable");
    expect(src).toContain("rd-inherited");
    // Element size reset goes to undefined, never back to 11.
    expect(src).not.toContain("fontSizePt: 11 })");
    expect(src).toContain("fontSizePt: undefined");
  });
});

describe("S2 GANTT hidden expressions", () => {
  const column = {
    chartType: "COLUMN" as const,
    categoryExpression: { kind: "FIELD", ref: "task" } as const,
    valueExpression: { kind: "FIELD", ref: "amount" } as const,
    categoryAxisTitle: "Nhóm",
    valueAxisTitle: "Giá trị",
  };
  const gantt = {
    chartType: "GANTT" as const,
    categoryExpression: { kind: "FIELD", ref: "task" } as const,
    startExpression: { kind: "FIELD", ref: "start" } as const,
    endExpression: { kind: "FIELD", ref: "end" } as const,
    progressExpression: { kind: "FIELD", ref: "progress" } as const,
  };

  it("COLUMN->GANTT->COLUMN restores the value binding", () => {
    const back = withChartType(withChartType(column, "GANTT"),
      "COLUMN");
    expect(back).toEqual(column);
  });

  it("GANTT->COLUMN->GANTT restores start/end/progress", () => {
    const back = withChartType(withChartType(gantt, "COLUMN"),
      "GANTT");
    expect(back).toEqual(gantt);
  });

  it("hidden expressions do not block local validation either way", () => {
    const def = createEmptyReport("s2gantt", "Dự án");
    def.dataset = {
      sourceType: "RECORD_TYPE", sourceKey: "project_task",
      maxRows: 1000,
      fields: [
        { key: "task", label: "Công việc", type: "STRING" },
        { key: "start", label: "Bắt đầu", type: "DATE" },
        { key: "end", label: "Kết thúc", type: "DATE" },
        { key: "progress", label: "Tiến độ", type: "NUMBER" },
        { key: "amount", label: "Doanh thu", type: "MONEY" },
      ],
    };
    const el = (chart: ReportElement["chart"]): ReportElement => ({
      ...defaultElement("CHART", def), key: "chart1", chart });
    const hiddenValue = { ...gantt,
      valueExpression: column.valueExpression };
    const hiddenDates = { ...column,
      startExpression: gantt.startExpression,
      endExpression: gantt.endExpression,
      progressExpression: gantt.progressExpression };
    for (const chart of [hiddenValue, hiddenDates]) {
      const errors = validateLocal(
        addElement(def, "summary", el(chart)))
        .filter((i) => i.severity === "error");
      expect(errors).toEqual([]);
    }
  });
});

describe("S2 pie-family axis section", () => {
  it("axis section only for chart types with axes", () => {
    for (const t of ["PIE", "DOUGHNUT", "PIE_3D"] as const) {
      expect(chartHasAxisSection(t)).toBe(false);
    }
    for (const t of ["COLUMN", "BAR", "LINE", "AREA", "GANTT",
      "SCATTER", "TIME_SERIES", "COLUMN_3D"] as const) {
      expect(chartHasAxisSection(t)).toBe(true);
    }
    expect(chartHasAxisSection(undefined)).toBe(true);
  });

  it("axis values survive a pie round-trip in the model", () => {
    const column = {
      chartType: "COLUMN" as const,
      categoryExpression: { kind: "FIELD", ref: "task" } as const,
      valueExpression: { kind: "FIELD", ref: "amount" } as const,
      showGridlines: true,
      categoryAxisTitle: "TrucNhom",
      valueAxisTitle: "TrucGiaTri",
      valueAxisStep: 5, valueAxisMin: 0, valueAxisMax: 100,
    };
    for (const pie of ["PIE", "DOUGHNUT", "PIE_3D"] as const) {
      expect(withChartType(withChartType(column, pie), "COLUMN"))
        .toEqual(column);
    }
  });

  it("panel hides only the axis section, not legend/labels/colors", () => {
    const src = tsx();
    expect(src).toContain(
      "chartHasAxisSection(primary.chart?.chartType)");
    // Legend, data labels and series colors stay unconditional.
    expect(src).toContain('id="chart-legend"');
    expect(src).toContain('id="chart-labels"');
    expect(src).toContain("chartSeriesColor");
  });
});
