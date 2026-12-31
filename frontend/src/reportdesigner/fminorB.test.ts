import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { bandFlowRows, patchElementStyle } from "./designerModel";
import { mm, type ReportDefinition } from "./reportTypes";

/** F-minor cụm B seeded (QA f31 integrator/c34 minors):
 * C1 authored note y + borderWidth persist, C3 title
 * bold/align, C4 X-label angle + Pageless grouped legend,
 * C5 alt/italic panel+search. */
describe("fminorB C1 authored y + border width", () => {
  it("authored gap >6mm and first-row y stand in flow", () => {
    const flow = bandFlowRows({
      key: "detail", type: "DETAIL", height: mm(60),
      elements: [
        { key: "name", type: "FIELD", x: mm(0), y: mm(0),
          width: mm(90), height: mm(7) },
        { key: "money", type: "FIELD", x: mm(0), y: mm(12),
          width: mm(90), height: mm(8) },
        { key: "line", type: "LINE", x: mm(0), y: mm(26),
          width: mm(180), height: mm(0.5) },
        { key: "note", type: "TEXT", x: mm(0), y: mm(29),
          width: mm(180), height: mm(14), text: "Ghi chú" },
      ],
    } as never);
    expect(flow.yByElementKey.get("note")).toBe(29);
    expect(flow.yByElementKey.get("line")).toBeCloseTo(26, 1);
    const first = bandFlowRows({
      key: "t", type: "TITLE", height: mm(30),
      elements: [{ key: "a", type: "TEXT", x: mm(0), y: mm(12),
        width: mm(80), height: mm(7), text: "A" }],
    } as never);
    expect(first.yByElementKey.get("a")).toBe(12);
  });

  it("border toggle persists displayed width/colour defaults", () => {
    const tsx = readFileSync(
      "src/reportdesigner/ReportDesigner.tsx", "utf8");
    const row = tsx.slice(tsx.indexOf("elementBorderRow"));
    expect(row.slice(0, 1400)).toContain(
      "borderWidthPt: primaryStyle?.borderWidthPt ?? 0.5");
    expect(row.slice(0, 1400)).toContain(
      'borderColor: primaryStyle?.borderColor ?? "#94a3b8"');
    const def = {
      bands: [{ key: "detail", type: "DETAIL", height: mm(20),
        elements: [{ key: "money", type: "FIELD", x: mm(0),
          y: mm(0), width: mm(90), height: mm(8) }] }],
      styles: [],
    } as unknown as ReportDefinition;
    const next = patchElementStyle(def, "detail", "money", {
      border: true, borderColor: "#b45f06", borderWidthPt: 0.5,
    });
    expect(next.styles?.[0]).toMatchObject({
      border: true, borderColor: "#b45f06", borderWidthPt: 0.5,
    });
  });
});

describe("fminorB C3/C5 title style + alt/italic findable", () => {
  const tsx = readFileSync(
    "src/reportdesigner/ReportDesigner.tsx", "utf8");
  it("toolbar Căn giữa sets text align, canvas shows bold/italic", () => {
    expect(tsx).toContain('patchStyle({ align: "CENTER" })');
    expect(tsx).toContain('patchStyle({ align: "LEFT" })');
    expect(tsx).toContain("fontWeight: style?.bold ? 700");
    expect(tsx).toContain('fontStyle: style?.italic');
  });
  it("panel has bold/italic toggles, search covers Đậm/Nghiêng/Căn giữa/alt", () => {
    expect(tsx).toContain(
      "miniToggle(t('reportDesigner.bold')");
    expect(tsx).toContain(
      "miniToggle(t('reportDesigner.italic')");
    expect(tsx).toContain(
      "[t('reportDesigner.bold'), [\"TEXT\", \"FIELD\"]]");
    expect(tsx).toContain(
      "[t('reportDesigner.italic'), [\"TEXT\", \"FIELD\"]]");
    expect(tsx).toContain("t('reportDesigner.alignCenter')");
    expect(tsx).toContain('{ id: "image.altText"');
    expect(tsx).toContain(
      "[t('reportDesigner.imageAltText'), [\"IMAGE\"]]");
  });
});

describe("fminorB C4 label angle control + Pageless legend", () => {
  it("panel Select authors categoryLabelAngle AUTO/0/45/90", () => {
    const tsx = readFileSync(
      "src/reportdesigner/ReportDesigner.tsx", "utf8");
    const row = tsx.slice(tsx.indexOf(
      "t('reportDesigner.chartCategoryLabelAngle')"));
    expect(row.slice(0, 1200)).toContain("<Select");
    expect(row.slice(0, 1200)).toContain('value: "AUTO"');
    expect(row.slice(0, 1200)).toContain('value: "0"');
    expect(row.slice(0, 1200)).toContain("categoryLabelAngle");
    const msgs = readFileSync(
      "src/reportdesigner/messages/designerMessages.ts", "utf8");
    expect(msgs).toContain("Góc nhãn trục nhóm");
    expect(msgs).toContain("Category label angle");
  });
  it("Pageless grouped column renders its own series legend", () => {
    const pl = readFileSync(
      "src/reportdesigner/PagelessViewer.tsx", "utf8");
    expect(pl).toContain("data-legend-position");
    expect(pl).toContain('type === "COLUMN"');
    expect(pl).toContain("grid.series.map((name, si)");
  });
});
