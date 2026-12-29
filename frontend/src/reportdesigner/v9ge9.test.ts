import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import {
  estimatedHeaderLines, sampleNumber,
} from "./designerModel";
import { propSection } from "./propertiesRegistry";
import type { DatasetField } from "./reportTypes";

const src = (name: string) => readFileSync(
  new URL(name, import.meta.url), "utf8");

describe("vòng9 ≥9 seeded Q8P9-F1..F4", () => {
  it("F1 footer sample sums visible synthetic rows, no dash", () => {
    const designer = src("./ReportDesigner.tsx");
    expect(designer).toContain("footerSample(def, column, synthetic)");
    expect(designer).not.toContain(
      "no entered sample rows -> no invented grand");
    const f = { key: "thanh_tien", label: "Thanh tien",
      type: "MONEY" } as DatasetField;
    expect(sampleNumber(f, 0) + sampleNumber(f, 1))
      .toBeGreaterThan(0);
  });

  it("F2 structure folded default, font basic + warning", () => {
    expect(propSection("table-structure").defaultOpen).toBe(false);
    const designer = src("./ReportDesigner.tsx");
    const fontAt = designer.indexOf(
      'propRow(t("reportTable.cellFontSize")');
    const advancedAt = designer.indexOf(
      'id="table-column-advanced"');
    expect(fontAt).toBeGreaterThan(0);
    expect(fontAt).toBeLessThan(advancedAt);
    expect(designer).toContain(
      "(selected.headerCell?.fontSizePt ?? 0) >= 12");
  });

  it("F3 manual zoom clamped to canvas while narrow", () => {
    const designer = src("./ReportDesigner.tsx");
    expect(designer).toContain("const ceiling = (canvasW - 56)");
    expect(designer).toContain(
      "return Math.min(wanted, Math.max(0.5, ceiling))");
  });

  it("F4 wide header compact lines estimate pairs words", () => {
    // 26-col label at balanced width: estimated 3 lines, not 6.
    expect(estimatedHeaderLines(
      "Cot so 1 tieu de dai", 10.8)).toBeLessThanOrEqual(3);
    const designer = src("./ReportDesigner.tsx");
    expect(designer).toContain("const wideHeader = leaves.length > 20");
    expect(designer).toContain("fontSize: 9, lineHeight: 1.15");
  });
});
