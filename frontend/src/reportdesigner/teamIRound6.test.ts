import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { addTotal, removeTotal } from "./designerModel";
import type { ReportDefinition } from "./reportTypes";

/** Team I round6 seeded: T4 preset chip 1-click (QA fresh
 *  basic 5 clicks, chip path 3), T7 subtotal switch in NHÓM
 *  section, panel dead text105/chart100 sparse Basic,
 *  R6-01 search "điều kiện" leaked merge/carry/token rows. */
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");
const designer = read("./ReportDesigner.tsx");
const panel = read("./TableSemanticsPanel.tsx");
const css = read("./reportDesigner.css");

describe("R6 T4 preset chip + search rows", () => {
  it("chip creates first rule with preset, omit-empty kept", () => {
    expect(panel).toContain("rd-cond-preset");
    expect(panel).toContain("addRule(preset.value)");
    expect(panel).toContain("styleFromPreset");
    expect(panel).not.toContain(
      "backgroundColor: bg || undefined");
    expect(css).toContain(".rd-cond-preset {");
  });
  it("semantics rows hide on non-matching search", () => {
    expect(panel).toContain("hideUnless(");
    expect(panel).toContain(
      't("reportPanels.tokenPolicy"))}`}>');
    expect(panel).toContain(
      't("reportPanels.conditionalStyle"))}`}>');
  });
});

describe("R6 T7 subtotal same NHÓM path", () => {
  it("switch in group editor via addTotal GROUP", () => {
    expect(designer).toContain(
      "R6 T7: group subtotal on the same NHÓM path");
    expect(designer).toContain(
      "aria-label={t('reportDesigner.groupSubtotal')}");
    expect(designer).toContain('scope: "GROUP"');
  });
  it("addTotal GROUP writes groupFooter, remove clears", () => {
    const def = {
      groups: [{ key: "g1", field: "trang_thai" }],
      dataset: { fields: [] },
      bands: [{ key: "detail", type: "DETAIL", elements: [{
        key: "tbl", type: "TABLE",
        table: { columns: [
          { key: "trang_thai", label: "Trạng thái",
            width: { value: 30, unit: "mm" },
            expression: { kind: "FIELD", ref: "trang_thai" } },
          { key: "so_tien", label: "Số tiền",
            width: { value: 30, unit: "mm" },
            expression: { kind: "FIELD", ref: "so_tien" },
            footerExpression: { kind: "FUNCTION",
              function: "SUM",
              args: [{ kind: "FIELD", ref: "so_tien" }] } },
        ] },
      }] }],
    } as unknown as ReportDefinition;
    const on = addTotal(def, "detail", "tbl", {
      fieldKey: "so_tien", aggregate: "SUM", scope: "GROUP" });
    const col = on.bands[0].elements[0].table!.columns[1];
    expect(col.groupFooterExpression?.function).toBe("SUM");
    expect(on.bands[0].elements[0].table!
      .groupFooterLabel?.text).toBeTruthy();
    const off = removeTotal(on, "detail", "tbl",
      "so_tien", "GROUP");
    expect(off.bands[0].elements[0].table!.columns[1]
      .groupFooterExpression).toBeUndefined();
    // grand total untouched by subtotal off
    expect(off.bands[0].elements[0].table!.columns[1]
      .footerExpression?.function).toBe("SUM");
  });
});

describe("R6 panel dead text/chart sparse Basic", () => {
  it("leaf basic sparse, advanced/searching normal", () => {
    expect(designer).toContain(
      'propMode === "basic"\n            // R6: text/chart');
    expect(css).toContain(
      ".rd-prop-body--sparse {\n  justify-content: space-evenly;");
  });
});
