import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  applyTableWizard, createEmptyReport,
} from "./designerModel";
import type { DatasetField, ReportDefinition } from "./reportTypes";

/** R10 seeded regression: QA r9 PARTIALs (zoom 1093, toast
 * draft generic) + wide-header readability + justify label. */
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");
const designer = read("./ReportDesigner.tsx");
const css = read("./reportDesigner.css");
const editor = read("./ReportModelEditor.tsx");
const messages = read("./messages/designerMessages.ts");

const F = (key: string, label: string,
  type: DatasetField["type"] = "STRING"): DatasetField =>
  ({ key, label, type });
function defWith(fields: DatasetField[]): ReportDefinition {
  const def = createEmptyReport("r10", "R10");
  return { ...def, dataset: { ...def.dataset,
    sourceKey: "don_hang", fields } };
}

describe("ux28 round10", () => {
  it("zoom <=1100 auto fit-to-width + narrow palette/panels", () => {
    expect(designer).toContain("window.innerWidth > 1100");
    expect(designer).toContain("narrowFitRef");
    const narrow = css.slice(css.indexOf("R10 narrow"));
    expect(narrow).toContain("@media (max-width: 1100px)");
    expect(narrow).toContain("grid-template-columns: 1fr");
    expect(narrow).toContain("216px");
    expect(narrow).toContain("252px");
  });

  it("justify icon-only, never cut (Team I S6 supersedes R10)", () => {
    expect(messages).toContain(
      "'reportDesigner.alignJustify': \"Căn đều\"");
    expect(messages).not.toContain("Căn đều hai bên");
    expect(designer).toContain('className="rd-align-seg"');
    // I3b measured the text item overflowing the 320px panel;
    // consensus S6 is icon-only 4 cells + tooltip/aria label.
    expect(designer).toContain("rd-align-justify-icon");
    expect(css).not.toContain("flex: 1.9 1 0");
  });

  it("draft save no-source specific, no generic contradiction", () => {
    expect(editor).toContain(
      "if (!dirty && !definition.dataset.sourceKey)");
    expect(editor).toContain("modelDraftNoSource");
    // Report-store rejection swallowed only without a source.
    expect(editor).toContain(
      "if (definition.dataset.sourceKey) throw e;");
  });

  it("26 columns: landscape, 8mm margins, readable header", () => {
    const fields = Array.from({ length: 26 }, (_, i) =>
      F(`cot_${String(i + 1).padStart(2, "0")}`,
        `Cot so ${i + 1} tieu de dai`,
        i % 3 === 0 ? "STRING" : "NUMBER"));
    const { def: next } = applyTableWizard(defWith(fields), {
      fieldKeys: fields.map((f) => f.key),
      groupFieldKeys: [], totals: [],
    });
    expect(next.page.orientation).toBe("LANDSCAPE");
    expect(next.page.margins.left.value).toBe(8);
    expect(next.page.margins.right.value).toBe(8);
    const band = next.bands.find((b) => b.type === "DETAIL")!;
    const table = band.elements.find((e) => e.type === "TABLE")!;
    const cols = table.table!.columns;
    expect(cols).toHaveLength(26);
    for (const col of cols) {
      expect(col.headerCell).toMatchObject({
        fontSizePt: 8, bold: true, paddingPt: 1 });
      expect(col.cell?.fontSizePt).toBe(7.5);
    }
    expect(table.table!.style?.cellPaddingPt).toBe(1);
    const total = cols.reduce((s, c) => s + c.width.value, 0);
    // A4 landscape printable with 8mm sides = 281mm, 1 page wide.
    expect(total).toBeLessThanOrEqual(281.11);
    expect(total).toBeGreaterThan(273);
  });
});
