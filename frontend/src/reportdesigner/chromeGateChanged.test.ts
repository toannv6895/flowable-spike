import { readFileSync } from "node:fs";
import { createElement } from "react";
import { renderToString } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { PropRowGate, PropSection } from "./PropSection";
import {
  chartAxisScaleChanged, chartAxisTitleChanged,
  chartDataLabelsChanged, chartGridlinesChanged,
  chartLegendPositionChanged, chartLegendShowChanged,
  groupDisplayChanged, styleKeyChanged, switchChanged,
} from "./propChanged";

const designer = readFileSync(
  new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
const stylePanel = readFileSync(
  new URL("./StyleBookmarkPanel.tsx", import.meta.url), "utf8");

/** Chrome residual R1-R3 (2026-12-31): gate.changed must cover
 *  chart legend/axis/labels, group-sort display rows, the
 *  style-library styleKey row and switchRow, so a non-default
 *  value surfaces in Basic with its marker (S6) while seeded
 *  defaults (chart seed, auto el_ style, blank table) do not
 *  drag their advanced section into Basic. */
describe("R1 chart legend/axis/labels changed predicates", () => {
  it("seeded chart defaults are not changed", () => {
    // designerModel CHART seed: COLUMN, showDataLabels true,
    // seriesColors = palette; legend/gridlines absent.
    const seed = { chartType: "COLUMN" as const,
      showDataLabels: true };
    expect(chartLegendShowChanged(seed)).toBe(false);
    expect(chartLegendPositionChanged(seed)).toBe(false);
    expect(chartGridlinesChanged(seed)).toBe(false);
    expect(chartAxisTitleChanged(undefined)).toBe(false);
    expect(chartAxisScaleChanged(undefined)).toBe(false);
    expect(chartDataLabelsChanged(seed)).toBe(false);
    // Explicitly re-picking the default is still not changed.
    expect(chartLegendShowChanged(
      { chartType: "COLUMN", showLegend: false })).toBe(false);
    expect(chartLegendPositionChanged(
      { chartType: "COLUMN", legendPosition: "BOTTOM" }))
      .toBe(false);
    expect(chartGridlinesChanged(
      { chartType: "COLUMN", showGridlines: false })).toBe(false);
    // Pie/doughnut/series default the legend ON.
    expect(chartLegendShowChanged({ chartType: "PIE" }))
      .toBe(false);
    expect(chartLegendShowChanged(
      { chartType: "PIE", showLegend: true })).toBe(false);
  });

  it("each chart change is changed", () => {
    expect(chartLegendShowChanged(
      { chartType: "COLUMN", showLegend: true })).toBe(true);
    expect(chartLegendShowChanged(
      { chartType: "PIE", showLegend: false })).toBe(true);
    expect(chartLegendPositionChanged(
      { chartType: "COLUMN", legendPosition: "TOP" })).toBe(true);
    expect(chartGridlinesChanged(
      { chartType: "COLUMN", showGridlines: true })).toBe(true);
    expect(chartAxisTitleChanged("Tháng")).toBe(true);
    expect(chartAxisScaleChanged(50)).toBe(true);
    expect(chartAxisScaleChanged(0)).toBe(true);
    expect(chartDataLabelsChanged(
      { chartType: "COLUMN", showDataLabels: false })).toBe(true);
  });

  it("chart rows carry gate ids + changed in the designer", () => {
    for (const id of ["chart.show-legend", "chart.legend-position",
      "chart.show-gridlines", "chart.category-axis-title",
      "chart.value-axis-title", "chart.show-data-labels"]) {
      const at = designer.indexOf(`id: "${id}"`);
      expect(at, id).toBeGreaterThan(-1);
      expect(designer.slice(at, at + 220), id)
        .toContain("changed:");
    }
    // Axis scale rows (step/min/max) share one mapped gate.
    expect(designer).toContain("chartAxisScaleChanged(");
    // Series colours compare against the palette default, so
    // the seeded palette does not surface the labels section.
    const colors = designer.indexOf("chartSeriesColor");
    expect(designer.slice(colors, colors + 900))
      .toContain("CHART_SERIES_COLORS[i])");
  });
});

describe("R2 group-sort + style-library styleKey", () => {
  it("group display defaults are not changed, edits are", () => {
    const base = { key: "g1", field: "region" };
    expect(groupDisplayChanged(base, "CONTINUOUS")).toBe(false);
    expect(groupDisplayChanged(
      { ...base, displayMode: "MASTER_DETAIL" }, "CONTINUOUS"))
      .toBe(false);
    expect(groupDisplayChanged(
      { ...base, repeatHeader: true }, "CONTINUOUS")).toBe(false);
    expect(groupDisplayChanged(
      { ...base, displayMode: "MERGE_ROWS" }, "CONTINUOUS"))
      .toBe(true);
    expect(groupDisplayChanged(
      { ...base, repeatHeader: false }, "CONTINUOUS")).toBe(true);
    expect(groupDisplayChanged(
      { ...base, pageBreakPolicy: "KEEP_TOGETHER" },
      "CONTINUOUS")).toBe(true);
    // Explicit CONTINUOUS differs from the master-detail
    // default NEW_PAGE_PER_GROUP, but not from CONTINUOUS.
    expect(groupDisplayChanged(
      { ...base, pageBreakPolicy: "CONTINUOUS" },
      "NEW_PAGE_PER_GROUP")).toBe(true);
    expect(groupDisplayChanged(
      { ...base, pageBreakPolicy: "CONTINUOUS" }, "CONTINUOUS"))
      .toBe(false);
  });

  it("group-sort rows + display block are stamped changed", () => {
    expect(designer).toContain("changed: !!(value.groups ?? [])[level]");
    expect(designer).toContain('id: "data.sort"');
    const block = designer.indexOf('className="rd-checks"');
    expect(block).toBeGreaterThan(-1);
    expect(designer.slice(block, block + 500))
      .toContain("groupDisplayChanged(");
    expect(designer.slice(block, block + 500))
      .toContain("data-ui-gate-prop-changed");
  });

  it("auto per-element styleKey is seed, named style is changed", () => {
    expect(styleKeyChanged({ key: "title1" })).toBe(false);
    // patchElementStyle seeds el_<elementKey> on first format.
    expect(styleKeyChanged(
      { key: "title1", styleKey: "el_title1" })).toBe(false);
    expect(styleKeyChanged(
      { key: "a-b.c", styleKey: "el_a_b_c" })).toBe(false);
    expect(styleKeyChanged(
      { key: "title1", styleKey: "heading" })).toBe(true);
    // Borrowing another element's auto style is a deliberate
    // shared-style pick, not this element's seed.
    expect(styleKeyChanged(
      { key: "title1", styleKey: "el_other" })).toBe(true);
  });

  it("style-library row gates on styleKeyChanged + marker", () => {
    expect(stylePanel).toContain("<PropRowGate");
    expect(stylePanel).toContain("styleKeyChanged(primary)");
    expect(stylePanel).toContain("data-ui-gate-prop-marker");
    expect(stylePanel).toContain('data-ui-gate-prop="element.style-key"');
    // The section scan cannot see inside the panel component,
    // so the designer passes the same predicate as the
    // surfaceChanged prop hasSurfaceChanged reads.
    expect(designer).toContain(
      "surfaceChanged={styleKeyChanged(primary)}");
  });
});

describe("R3 switchRow changed", () => {
  it("switch defaults both directions", () => {
    expect(switchChanged(false, false)).toBe(false);
    expect(switchChanged(true, false)).toBe(true);
    expect(switchChanged(true, true)).toBe(false);
    expect(switchChanged(false, true)).toBe(true);
  });

  it("switchRow renders marker + surface gate", () => {
    const at = designer.indexOf("const switchRow =");
    expect(at).toBeGreaterThan(-1);
    const def = designer.slice(at, at + 1400);
    expect(def).toContain("surfaceChanged={gate?.changed}");
    expect(def).toContain("data-ui-gate-prop-marker");
    expect(def).toContain("data-ui-gate-prop-changed");
  });

  it("every switchRow call site declares its default", () => {
    // zebra/interactive x4/rowNumber/cellBold/cellItalic/
    // visible/dynamic/headerBold/headerItalic/headerBorder/
    // footerBold/footerBorder = 15 call sites, each with a
    // changed: comparing against its seeded default.
    const calls = designer.split("{switchRow(").slice(1);
    expect(calls.length).toBeGreaterThanOrEqual(15);
    for (const call of calls) {
      expect(call.slice(0, 700)).toContain("changed:");
    }
    expect(designer).toContain("changed: switchChanged(tStyle.zebra, false)");
    expect(designer).toContain("changed: switchChanged("
      + "primary.table.interactive?.filter !== false, true)");
    expect(designer).toContain("changed: switchChanged("
      + "primary.table.rowNumber?.enabled ?? false, false)");
    expect(designer).toContain(
      "changed: switchChanged(selected.visible !== false, true)");
    expect(designer).toContain(
      "changed: switchChanged(selected.dynamic ?? false, false)");
    expect(designer).toContain(
      "changed: switchChanged(tStyle.headerBold, true)");
    expect(designer).toContain(
      "changed: switchChanged(tStyle.footerBold, true)");
  });
});

describe("R1-R3 changed rows surface in Basic (rendered)", () => {
  const row = (label: string, surfaceChanged: boolean) =>
    createElement(PropRowGate,
      { key: label, label, surfaceChanged, children: null },
      createElement("div", { className: "rd-row" },
        surfaceChanged
          ? createElement("i",
            { "data-ui-gate-prop-marker": "" })
          : null,
        label));
  const render = (id: string, title: string,
    rows: ReturnType<typeof row>[]) =>
    renderToString(createElement(PropSection, {
      id, title, mode: "basic", children: null,
    }, ...rows));

  it("changed chart legend surfaces, seeded chart does not", () => {
    const changed = render("chart-legend", "Chú giải",
      [row("Hiện chú giải", chartLegendShowChanged(
        { chartType: "COLUMN", showLegend: true })),
       row("Vị trí", chartLegendPositionChanged(
         { chartType: "COLUMN", legendPosition: "BOTTOM" }))]);
    expect(changed).toContain("Hiện chú giải");
    expect(changed).toContain("data-ui-gate-prop-marker");
    expect(changed).toContain("data-ui-gate-prop-section-changed");
    expect(changed).not.toContain("Vị trí");
    const seed = render("chart-legend", "Chú giải",
      [row("Hiện chú giải", chartLegendShowChanged(
        { chartType: "COLUMN" }))]);
    expect(seed).toBe("");
  });

  it("changed styleKey / group / switch surface in Basic", () => {
    expect(render("style-library", "Thư viện kiểu",
      [row("Tên kiểu", styleKeyChanged(
        { key: "t1", styleKey: "heading" }))]))
      .toContain("Tên kiểu");
    expect(render("style-library", "Thư viện kiểu",
      [row("Tên kiểu", styleKeyChanged(
        { key: "t1", styleKey: "el_t1" }))])).toBe("");
    expect(render("group-sort", "Nhóm và sắp xếp",
      [row("Hiển thị nhóm", groupDisplayChanged(
        { key: "g", field: "f", repeatHeader: false },
        "CONTINUOUS"))])).toContain("Hiển thị nhóm");
    expect(render("table-interactive", "Tương tác",
      [row("Bộ lọc", switchChanged(false, true))]))
      .toContain("Bộ lọc");
    expect(render("table-interactive", "Tương tác",
      [row("Bộ lọc", switchChanged(true, true))])).toBe("");
  });
});
