import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { effectiveAlign } from "./columnLayout";
import { buildBlankTableElement, createEmptyReport }
  from "./designerModel";

/** F31 devB seeded (QA C3/C4): numeric columns bound into a
 *  blank table printed LEFT (placeholder align stamp won over
 *  derivation) and neither cell-align nor legend position was
 *  a settable labelled control in the panel. */
describe("f31 devB cell align + legend position controls", () => {
  it("blank table does not stamp align LEFT on placeholders", () => {
    const table = buildBlankTableElement(
      createEmptyReport("f31b", "F31B"));
    expect(table.table!.columns.map((c) => c.align))
      .toEqual([undefined, undefined, undefined]);
    const bound = { ...table.table!.columns[0],
      expression: { kind: "FIELD" as const, ref: "so_luong" } };
    expect(effectiveAlign(bound,
      { key: "so_luong", label: "Số lượng", type: "NUMBER" }))
      .toBe("RIGHT");
  });

  it("panel cell align is a labelled searchable Select", () => {
    const tsx = readFileSync(
      "src/reportdesigner/ReportDesigner.tsx", "utf8");
    const row = tsx.slice(tsx.indexOf(
      'propRow(t("reportTable.align")'));
    expect(row.slice(0, 900)).toContain("<Select");
    expect(row.slice(0, 900))
      .toContain('aria-label={t("reportTable.align")}');
    expect(row.slice(0, 900)).toContain('value: "RIGHT"');
    expect(row.slice(0, 900))
      .toContain("patchColumn(selectedIndex");
    const messages = readFileSync(
      "src/i18n/messages.ts", "utf8");
    expect(messages).toContain('"reportTable.align": "Căn ô"');
    expect(messages)
      .toContain('"reportTable.align": "Cell alignment"');
  });

  it("chart legend position is a labelled Select", () => {
    const tsx = readFileSync(
      "src/reportdesigner/ReportDesigner.tsx", "utf8");
    const row = tsx.slice(tsx.indexOf(
      "t('reportDesigner.chartLegendPosition')"));
    expect(row.slice(0, 1100)).toContain("<Select");
    expect(row.slice(0, 1100)).toContain('value: "RIGHT"');
    expect(row.slice(0, 1100)).toContain("legendPosition");
  });
});
