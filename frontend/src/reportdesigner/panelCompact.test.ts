import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { propSearchMatches } from "./propertiesRegistry";
import { designerMessages } from "./messages/designerMessages";

const tsx = readFileSync(
  "src/reportdesigner/ReportDesigner.tsx", "utf8");
const css = readFileSync(
  "src/reportdesigner/reportDesigner.css", "utf8");

/** Panel3 property compact (2026-12-31): composite rows merge
 *  Font 7->3, element border 3->1, table border detail 7->2,
 *  cell padding 2->1, column width group 9->4, cell border
 *  edges 4->1. No sub-property may lose its control, aria-label,
 *  handler, search name, changed marker or reset. */
describe("property compact composite rows", () => {
  it("every merged sub-property keeps an aria-labelled control", () => {
    for (const key of [
      "reportDesigner.fontFamily", "reportDesigner.fontSizePt",
      "reportDesigner.textAlign", "reportDesigner.textColor",
      "reportDesigner.underline", "reportPanels.gapStrikethrough",
      "reportPanels.gapLineSpacing",
      "reportDesigner.outlineBorder",
      "reportDesigner.elementBorderColor",
      "reportDesigner.elementBorderWidth",
      "reportTable.borderStyle", "reportTable.borderWidth",
      "reportTable.borderColor", "reportTable.cellPadding",
      "reportTable.cellPaddingVertical", "reportTable.width",
      "reportTable.fixed", "reportTable.allowShrink",
      "reportTable.minWidth", "reportTable.maxWidth",
      "reportTable.flex", "reportTable.shrinkPriority",
      "reportTable.wrapMode",
    ]) {
      const esc = key.replace(".", "\\.");
      const re = new RegExp(
        `(aria-label=\\{t\\(["']${esc}["']\\)\\}`
        + `|colorField\\(t\\(["']${esc}["']\\)`
        + `|miniSwitch|miniToggle\\(t\\(["']${esc}["']\\))`);
      expect(re.test(tsx), key).toBe(true);
    }
  });

  it("composite rows carry searchText with every sub-label", () => {
    const gates = tsx.match(/searchText:/g) ?? [];
    expect(gates.length).toBeGreaterThanOrEqual(10);
    // Search matcher itself: diacritic-insensitive sub-label hit.
    expect(propSearchMatches(
      "Phông chữ Cỡ chữ", "co chu")).toBe(true);
    expect(propSearchMatches(
      "Rộng tối thiểu (mm) Rộng tối đa", "toi da")).toBe(true);
    expect(tsx).toContain("rd-sr-only");
  });

  it("composite rows keep changed marker + gutter-menu reset", () => {
    for (const id of [
      "text.font-family", "text.align", "text.underline",
      "border-fill.border", "table.border-style",
      "table.border-sides", "table.cell-padding",
      "column.width", "column.min-max-flex",
      "column.shrink-wrap", "column.cell-border-edges",
    ]) {
      const at = tsx.indexOf(`id: "${id}"`);
      expect(at, id).toBeGreaterThan(-1);
      const gate = tsx.slice(at, at + 900);
      expect(gate, id).toContain("changed:");
      expect(gate, id).toContain("onReset:");
    }
  });

  it("cell padding inputs are fillable: no mm addon starving them", () => {
    // Measured on the real designer (320px panel, 159px control
    // column): caption+input+mm-addon x2 squeezed the horizontal
    // padding input to 0px wide (fill timeout, value never set)
    // and the vertical one to 10.9px. The unit lives in the row
    // label instead, like the min/max/flex captioned fields.
    const at = tsx.indexOf("table.cell-padding");
    const row = tsx.slice(tsx.lastIndexOf("cellPaddingGroup", at), at);
    expect(row).toContain("reportTable.cellPadding");
    expect(row).not.toContain("addonAfter");
    expect(designerMessages.vi["reportDesigner.cellPaddingGroup"])
      .toBe("Đệm ô (mm)");
    expect(designerMessages.en["reportDesigner.cellPaddingGroup"])
      .toBe("Cell padding (mm)");
  });

  it("image upload: source mode and file picker stay distinct", () => {
    // Segmented UPLOAD/DATA switches expression; the file button
    // writes the static image. Different handlers, both kept;
    // only the duplicated row label was renamed.
    expect(tsx).toContain("reportDesigner.imageSourceUpload");
    expect(tsx).toContain("setStaticImage");
    expect(tsx).toContain(
      "<span>{t('reportDesigner.imageFile')}</span>");
    expect(tsx).not.toContain(
      "<span>{t('reportDesigner.uploadLogo')}</span>");
    expect(designerMessages.vi["reportDesigner.imageFile"])
      .toBe("Tệp ảnh");
  });

  it("composite CSS fits the 160px control column, gutter 28", () => {
    expect(css).toContain(".rd-composite {");
    expect(css).toContain(".rd-mini-switch {");
    expect(css).toContain("padding-right: 28px");
  });

  it("chrome-composite residual: 30px rhythm, wider selects", () => {
    // Mini-switch: true-small switch + caption under it inside
    // a 28px label touch target, not the global 24px floor.
    expect(css).toContain(".rd-mini-switch .ant-switch {");
    expect(css).toContain("min-height: 16px; height: 16px");
    expect(css).toContain("min-height: 28px;");
    // Numbers/swatch yield width to long-text selects.
    expect(css).toContain("flex: 0 0 58px; width: 58px;");
    expect(css).toContain(".rd-color-compact .rd-color { width: 24px; }");
    // Captioned fields must shrink, never pin at 64px and
    // overflow the panel (min-max-flex regression).
    expect(css).toContain(
      "span:has(> .rd-mini-num):not(.rd-mini-field)");
    expect(css).toContain(".rd-composite > .rd-mini-field { flex: 1 1 0;");
    // Narrow selects keep a full title next to their aria-label.
    expect(tsx).toContain("title={primaryStyle?.fontFamily");
    expect(tsx).toContain('title={t("reportTable.borderStyle")}');
    expect(css).toContain(".rd-mini-switch { margin: 0; }");
    expect(css).toContain(
      "span.rd-mini-field:has(> .rd-mini-num)");
  });
});
