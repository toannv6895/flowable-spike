import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import {
  applyTableWizard, createEmptyReport, fitContentToPage,
} from "./designerModel";
import {
  sectionHeadingCss, summaryRowCss,
  type ReportDefinition,
} from "./reportTypes";

/** G2 product B: section heading interleaved above a table +
 *  summary-row style on the first detail row (case12). */
function base(): ReportDefinition {
  const def = createEmptyReport("g2prodb", "G2 product B");
  def.dataset = {
    sourceType: "RECORD_TYPE", sourceKey: "day_summary",
    maxRows: 10000,
    fields: [
      { key: "label", label: "Nhóm", type: "STRING" },
      { key: "amount", label: "Tổng thực thu", type: "MONEY" },
    ],
  };
  return def;
}
const tables = (def: ReportDefinition) => def.bands
  .flatMap((b) => b.elements).filter((e) => e.type === "TABLE");

describe("G2 product B section heading + summary row", () => {
  it("css helpers carry defaults and first-row-only summary", () => {
    const heading = sectionHeadingCss({ text: "Tổng kết" });
    expect(heading.fontWeight).toBe(700);
    expect(heading.fontSize).toBe("11pt");
    expect(heading.marginTop).toBe("4mm");
    expect(summaryRowCss(
      { backgroundColor: "#f5f0dc", bold: true }, true))
      .toEqual({ background: "#f5f0dc", fontWeight: 700 });
    expect(summaryRowCss(
      { backgroundColor: "#f5f0dc", bold: true }, false))
      .toEqual({});
    expect(summaryRowCss(undefined, true)).toEqual({});
  });

  it("wizard re-run preserves heading and summary row", () => {
    const first = applyTableWizard(base(), {
      fieldKeys: ["label", "amount"], groupFieldKeys: [],
      totals: [],
    }).def;
    const table = tables(first)[0];
    table.table!.sectionHeading = {
      text: "Tổng kết thu chi", bold: true, fontSizePt: 11,
    };
    table.table!.summaryRow = {
      backgroundColor: "#f5f0dc", bold: true,
    };
    const { def } = applyTableWizard(first, {
      fieldKeys: ["label", "amount"], groupFieldKeys: [],
      totals: [],
    });
    expect(tables(def)[0].table?.sectionHeading?.text)
      .toBe("Tổng kết thu chi");
    expect(tables(def)[0].table?.summaryRow?.backgroundColor)
      .toBe("#f5f0dc");
  });

  it("fit-to-page scales heading geometry within limits", () => {
    const first = applyTableWizard(base(), {
      fieldKeys: ["label", "amount"], groupFieldKeys: [],
      totals: [],
    }).def;
    tables(first)[0].table!.sectionHeading = {
      text: "Tổng kết", heightMm: 6, spacingBeforeMm: 4,
      spacingAfterMm: 2, fontSizePt: 11,
    };
    const fitted = fitContentToPage(first);
    const heading = tables(fitted)[0].table?.sectionHeading;
    expect(heading?.text).toBe("Tổng kết");
    expect(heading!.heightMm!).toBeGreaterThanOrEqual(3);
    expect(heading!.heightMm!).toBeLessThanOrEqual(40);
    expect(heading!.spacingBeforeMm!).toBeLessThanOrEqual(40);
  });

  it("panel, canvas and Pageless expose heading + summary", () => {
    const designer = readFileSync(
      new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
    expect(designer).toContain("reportTable.sectionHeadingText");
    expect(designer).toContain("reportTable.summaryRow");
    expect(designer).toContain("data-section-heading");
    expect(designer).toContain("data-summary-row");
    const pageless = readFileSync(
      new URL("./PagelessViewer.tsx", import.meta.url), "utf8");
    expect(pageless).toContain("data-section-heading");
    expect(pageless).toContain("summaryRowCss");
    const messages = readFileSync(
      new URL("../i18n/messages.ts", import.meta.url), "utf8");
    for (const key of ["sectionHeadingText", "summaryRow",
      "summaryRowBackground", "sectionHeadingSpacingBefore"]) {
      expect(messages.split(`"reportTable.${key}"`).length - 1)
        .toBe(2);
    }
  });
});
