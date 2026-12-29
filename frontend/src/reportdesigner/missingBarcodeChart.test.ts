import { describe, expect, it } from "vitest";
import {
  addElement, createEmptyReport, defaultElement, validateLocal,
} from "./designerModel";
import type { ReportDefinition, ReportElement } from "./reportTypes";

function project(): ReportDefinition {
  const def = createEmptyReport("project", "Dự án");
  def.dataset = {
    sourceType: "RECORD_TYPE",
    sourceKey: "project_task",
    maxRows: 1000,
    fields: [
      { key: "task", label: "Công việc", type: "STRING" },
      { key: "start", label: "Bắt đầu", type: "DATE" },
      { key: "end", label: "Kết thúc", type: "DATE" },
      { key: "progress", label: "Tiến độ", type: "NUMBER" },
      { key: "amount", label: "Doanh thu", type: "MONEY" },
    ],
  };
  return def;
}

function chartElement(
  def: ReportDefinition,
  chart: ReportElement["chart"],
): ReportElement {
  return { ...defaultElement("CHART", def), key: "chart1", chart };
}

describe("missing barcode/chart lane B (designer validation)", () => {
  it("GANTT with task/start/end/progress validates clean", () => {
    const def = project();
    const el = chartElement(def, {
      chartType: "GANTT",
      categoryExpression: { kind: "FIELD", ref: "task" },
      startExpression: { kind: "FIELD", ref: "start" },
      endExpression: { kind: "FIELD", ref: "end" },
      progressExpression: { kind: "FIELD", ref: "progress" },
    });
    const codes = validateLocal(addElement(def, "summary", el))
      .map((i) => i.code);
    expect(codes).not.toContain("CHART_TYPE");
    expect(codes).not.toContain("CHART_GANTT_VALUE");
    expect(codes.filter((c) => c.startsWith("EXPR"))).toEqual([]);
  });

  it("GANTT without dates or with a value expression is refused", () => {
    const def = project();
    const noDates = chartElement(def, {
      chartType: "GANTT",
      categoryExpression: { kind: "FIELD", ref: "task" },
    });
    expect(validateLocal(addElement(def, "summary", noDates)).length)
      .toBeGreaterThan(0);
    const withValue = chartElement(def, {
      chartType: "GANTT",
      categoryExpression: { kind: "FIELD", ref: "task" },
      startExpression: { kind: "FIELD", ref: "start" },
      endExpression: { kind: "FIELD", ref: "end" },
      valueExpression: { kind: "FIELD", ref: "amount" },
    });
    expect(validateLocal(addElement(def, "summary", withValue))
      .map((i) => i.code)).toContain("CHART_GANTT_VALUE");
  });

  it("3D chart types validate like their flat counterparts", () => {
    for (const chartType of ["COLUMN_3D", "BAR_3D", "PIE_3D"] as const) {
      const def = project();
      const el = chartElement(def, {
        chartType,
        categoryExpression: { kind: "FIELD", ref: "task" },
        valueExpression: { kind: "FIELD", ref: "amount" },
      });
      const codes = validateLocal(addElement(def, "summary", el))
        .map((i) => i.code);
      expect(codes).not.toContain("CHART_TYPE");
    }
  });

  it("every barcode symbology is accepted by local validation", () => {
    for (const symbology of ["CODE39", "EAN8", "UPCA", "UPCE", "ITF",
      "DATAMATRIX"] as const) {
      const def = project();
      const el: ReportElement = {
        ...defaultElement("BARCODE", def),
        key: "bc1",
        expression: { kind: "FIELD", ref: "task" },
        barcode: { symbology, showText: true },
      };
      const codes = validateLocal(addElement(def, "summary", el))
        .map((i) => i.code);
      expect(codes).not.toContain("BARCODE_SYMBOLOGY");
    }
  });
});
