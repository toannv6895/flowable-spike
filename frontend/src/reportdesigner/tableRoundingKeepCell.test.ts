import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  aggregateDecimal, formatDecimalPattern, patternScale,
  roundDecimalText,
} from "./decimal";
import { aggregateGroupDecimal } from "./groupDisplay";
import { pagelessFooterValue } from "./pagelessWindow";
import type { DatasetField, Expression } from "./reportTypes";

/** Robert live ugly round 2: displayed lines must add up to the
 *  displayed total (accounting), HALF_UP on every surface. */
describe("table rounding accounting contract", () => {
  it("patternScale mirrors BE ReportMath", () => {
    expect(patternScale("#,##0.00")).toBe(2);
    expect(patternScale("#,##0")).toBe(0);
    expect(patternScale("#,##0.##")).toBe(2);
    expect(patternScale("0.00%")).toBe(4);
    expect(patternScale("#,##0 ₫")).toBe(0);
    expect(patternScale("dd/MM/yyyy")).toBeNull();
    expect(patternScale(undefined)).toBeNull();
  });

  it("HALF_UP line rounding, not HALF_EVEN", () => {
    expect(roundDecimalText("0.015", 2)).toBe("0.02");
    expect(roundDecimalText("0.025", 2)).toBe("0.03");
    expect(roundDecimalText("2.5", 0)).toBe("3");
    expect(roundDecimalText("-2.5", 0)).toBe("-3");
    expect(formatDecimalPattern("2.5", "#,##0")).toBe("3");
  });

  it("SUM footer adds rounded lines", () => {
    const amounts = ["0.015", "0.015", "0.015", "0.015", "0.015"];
    expect(aggregateDecimal(amounts, "SUM", 2)).toBe("0.1");
    expect(formatDecimalPattern(
      aggregateDecimal(amounts, "SUM", 2), "#,##0.00"))
      .toBe("0,10");
    expect(aggregateDecimal(
      ["2.5", "2.5", "2.5", "2.5", "2.5"], "SUM", 0)).toBe("15");
    // Non-SUM aggregates keep raw semantics.
    expect(aggregateDecimal(amounts, "AVERAGE", 2))
      .toBe("0.015");
    expect(aggregateGroupDecimal(amounts, "SUM", 2)).toBe("0.1");
  });

  it("pageless sample footer uses column format scale", () => {
    const fields: DatasetField[] = [{
      key: "amount", label: "Tiền", type: "MONEY",
    }];
    const sum: Expression = {
      kind: "FUNCTION", function: "SUM",
      args: [{ kind: "FIELD", ref: "amount" }],
    };
    const text = pagelessFooterValue(
      fields, sum, [0, 1, 2, 3, 4], () => "0,015",
      "vi-VN", undefined, "#,##0.00");
    expect(text).toBe("0,10");
  });
});

describe("keepWithNext panel + image cell wiring", () => {
  const designer = readFileSync(
    new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
  const pageless = readFileSync(
    new URL("./PagelessViewer.tsx", import.meta.url), "utf8");

  it("keepWithNext only on GROUP_HEADER, in basic band section", () => {
    expect(designer).toContain(
      'selectedBand.type === "GROUP_HEADER" && propRow(');
    expect(designer).toContain(
      'selectedBand.type === "GROUP_FOOTER" && propRow(');
    // The dead all-band checkboxes are gone.
    expect(designer).not.toContain(
      "keepWithNext\n                ?? selectedBand.type");
  });

  it("column panel offers IMAGE cell content", () => {
    expect(designer).toContain("reportTable.cellContent");
    expect(designer).toContain('value: "IMAGE"');
    expect(pageless).toContain(
      'leaf.column.contentType === "IMAGE"');
  });
});
