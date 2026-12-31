import { describe, expect, it } from "vitest";
import {
  createEmptyReport, FUNCTION_CATALOG, validateLocal,
} from "./designerModel";
import { expressionCompletions } from "./designerUx";
import { formatPresets } from "./designerUi";
import { formatDecimalPattern } from "./decimal";
import type { Expression, ReportDefinition } from "./reportTypes";

// F-minor cluster C (2026-12-31), verdict f31-c57 C6/C7-S5:
// printWhen aggregate COUNTIF over the whole dataset in the
// expression catalogue/modal scope, negative parentheses/red
// format presets. Server render variants cong/khong are seeded
// in ReportFminorCTest; Pageless/designer retest covers the UI.
const mm = (value: number) => ({ value, unit: "mm" as const });

const countIfOverdue: Expression = {
  kind: "BINARY", operator: "GT",
  args: [
    { kind: "FUNCTION", function: "COUNTIF",
      args: [{ kind: "BINARY", operator: "EQ",
        args: [{ kind: "FIELD", ref: "trang_thai" },
          { kind: "LITERAL", value: "Quá hạn" }] }] },
    { kind: "LITERAL", value: 0 },
  ],
};

function def(): ReportDefinition {
  const d = createEmptyReport("fminorc", "F-minor C");
  d.dataset = {
    sourceType: "RECORD_TYPE", sourceKey: "fminorc_ds",
    maxRows: 100,
    fields: [
      { key: "khach_hang", label: "Khách hàng", type: "STRING" },
      { key: "so_tien", label: "Số tiền", type: "NUMBER" },
      { key: "trang_thai", label: "Trạng thái", type: "STRING" },
    ],
  };
  return d;
}

describe("fminorC COUNTIF catalogue + scope", () => {
  it("catalogue carries COUNTIF as aggregate", () => {
    const entry = FUNCTION_CATALOG.find((f) => f.key === "COUNTIF");
    expect(entry?.aggregate).toBe(true);
  });

  it("completion offers COUNTIF only with allowCountIf", () => {
    const d = def();
    const off = expressionCompletions(d, "COUNTIF", false, 12, false);
    const on = expressionCompletions(d, "COUNTIF", false, 12, true);
    expect(off.some((c) => c.key === "COUNTIF")).toBe(false);
    const hit = on.find((c) => c.key === "COUNTIF");
    expect(hit).toBeTruthy();
    // Default argument is a row condition, not a bare field.
    expect(hit?.expression.args?.[0]?.kind).toBe("BINARY");
  });

  it("validateLocal accepts COUNTIF in element printWhen", () => {
    const d = def();
    d.bands[0].elements = [{
      key: "warn", type: "TEXT", x: mm(0), y: mm(0),
      width: mm(180), height: mm(8),
      text: "Có khoản quá hạn", printWhen: countIfOverdue,
    }];
    const issues = validateLocal(d);
    expect(issues.filter((i) => i.code === "BINDING"))
      .toEqual([]);
  });

  it("validateLocal refuses COUNTIF in a plain expression", () => {
    const d = def();
    d.bands[0].elements = [{
      key: "n", type: "FIELD", x: mm(0), y: mm(0),
      width: mm(60), height: mm(8),
      expression: countIfOverdue.args?.[0],
    }];
    const issues = validateLocal(d);
    expect(issues.some((i) => i.code === "BINDING")).toBe(true);
  });
});

describe("fminorC negative format", () => {
  it("presets carry parentheses and red-parentheses", () => {
    const values = formatPresets().map((p) => p.value);
    expect(values).toContain("#,##0;(#,##0)");
    expect(values).toContain("#,##0;[Red](#,##0)");
  });

  it("formatDecimalPattern parentheses, no minus, no [Red] text", () => {
    expect(formatDecimalPattern(-380000, "#,##0;(#,##0)"))
      .toBe("(380.000)");
    expect(formatDecimalPattern(-380000, "#,##0;[Red](#,##0)"))
      .toBe("(380.000)");
    expect(formatDecimalPattern(380000, "#,##0;[Red](#,##0)"))
      .toBe("380.000");
    expect(formatDecimalPattern(0, "#,##0;[Red](#,##0)"))
      .toBe("0");
    // Rounds to zero: no parentheses around a printed zero.
    expect(formatDecimalPattern("-0.4", "#,##0;(#,##0)"))
      .toBe("0");
  });
});
