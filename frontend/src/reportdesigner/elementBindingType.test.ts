import { describe, expect, it } from "vitest";
import { createEmptyReport, validateLocal } from "./designerModel";
import { mm, type ReportDefinition } from "./reportTypes";

/** Retest 2026-12-25: local validation mirrors the server
 * binding-type gate so a wrong-type element is flagged where it
 * can be fixed, not at export. */
function def(): ReportDefinition {
  const base = createEmptyReport("retest", "Retest");
  base.dataset = {
    sourceType: "RECORD_TYPE", sourceKey: "sales", maxRows: 1000,
    fields: [
      { key: "region", label: "Vùng", type: "STRING" },
      { key: "amount", label: "Số tiền", type: "MONEY" },
      { key: "approved", label: "Đã duyệt", type: "BOOLEAN" },
    ],
  };
  return base;
}

describe("element binding types", () => {
  it("flags chart/gauge/checkbox bound to the wrong field type", () => {
    const value = def();
    const summary = value.bands.find((b) => b.type === "SUMMARY")!;
    summary.elements = [
      { key: "c", type: "CHART", x: mm(0), y: mm(0),
        width: mm(90), height: mm(60),
        chart: { chartType: "COLUMN", title: "x",
          categoryExpression: { kind: "FIELD", ref: "region" },
          valueExpression: { kind: "FIELD", ref: "region" } } },
      { key: "g", type: "GAUGE", x: mm(0), y: mm(62),
        width: mm(56), height: mm(40),
        expression: { kind: "FIELD", ref: "region" },
        gauge: { min: 0, max: 100 } },
    ];
    const detail = value.bands.find((b) => b.type === "DETAIL")!;
    detail.elements = [
      { key: "cb", type: "CHECKBOX", x: mm(0), y: mm(0),
        width: mm(56), height: mm(7),
        expression: { kind: "FIELD", ref: "region" },
        checkbox: { label: "Chọn" } },
    ];
    const codes = validateLocal(value)
      .filter((i) => i.code === "BINDING_TYPE")
      .map((i) => i.elementKey);
    expect(codes.sort()).toEqual(["c", "cb", "g"]);
  });

  it("accepts correctly typed bindings", () => {
    const value = def();
    const summary = value.bands.find((b) => b.type === "SUMMARY")!;
    summary.elements = [
      { key: "c", type: "CHART", x: mm(0), y: mm(0),
        width: mm(90), height: mm(60),
        chart: { chartType: "COLUMN", title: "x",
          categoryExpression: { kind: "FIELD", ref: "region" },
          valueExpression: { kind: "FIELD", ref: "amount" } } },
    ];
    const detail = value.bands.find((b) => b.type === "DETAIL")!;
    detail.elements = [
      { key: "cb", type: "CHECKBOX", x: mm(0), y: mm(0),
        width: mm(56), height: mm(7),
        expression: { kind: "FIELD", ref: "approved" },
        checkbox: { label: "Chọn" } },
    ];
    expect(validateLocal(value)
      .filter((i) => i.code === "BINDING_TYPE")).toEqual([]);
  });
});
