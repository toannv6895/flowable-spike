import { describe, expect, it } from "vitest";
import {
  addElement, createEmptyReport, defaultElement, validateLocal,
  withChartType,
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

  it("GANTT without dates is refused; hidden value is kept (S2)", () => {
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
    // S2: the value binding is hidden on GANTT, not refused;
    // it restores when switching back to a flat type.
    const issues = validateLocal(addElement(def, "summary", withValue));
    expect(issues.map((i) => i.code))
      .not.toContain("CHART_GANTT_VALUE");
    expect(issues.filter((i) => i.severity === "error")).toEqual([]);
  });

  it("switching type keeps hidden bindings (S2)", () => {
    const def = project();
    // Natural path: palette chart auto-binds category + value,
    // then the user switches the type to GANTT and binds dates.
    const auto = defaultElement("CHART", def).chart!;
    expect(auto.valueExpression).toBeTruthy();
    const gantt = withChartType(auto, "GANTT");
    expect(gantt.chartType).toBe("GANTT");
    expect(gantt.valueExpression).toEqual(auto.valueExpression);
    expect(gantt.categoryExpression)
      .toEqual(auto.categoryExpression);
    const bound = {
      ...gantt,
      categoryExpression: { kind: "FIELD", ref: "task" } as const,
      startExpression: { kind: "FIELD", ref: "start" } as const,
      endExpression: { kind: "FIELD", ref: "end" } as const,
      progressExpression: { kind: "FIELD", ref: "progress" } as const,
    };
    const codes = validateLocal(addElement(def, "summary",
      chartElement(def, bound))).map((i) => i.code);
    expect(codes).not.toContain("CHART_GANTT_VALUE");
    expect(codes.filter((c) => c.startsWith("EXPR"))).toEqual([]);
    // Leaving GANTT keeps the Gantt-only bindings hidden too.
    const flat = withChartType(bound, "COLUMN");
    expect(flat.startExpression).toEqual(bound.startExpression);
    expect(flat.endExpression).toEqual(bound.endExpression);
    expect(flat.progressExpression)
      .toEqual(bound.progressExpression);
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
