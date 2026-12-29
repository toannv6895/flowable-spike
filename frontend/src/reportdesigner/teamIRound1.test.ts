import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  createEmptyReport, parameterValueValid, placementNotice,
  sampleNumber,
} from "./designerModel";
import type { DatasetField } from "./reportTypes";

/**
 * Team I round 1 (I5) seeded regression — ledger I4-01/02/03/
 * 05/10 + I3b consensus S1/S6/S7 on UX head 6d885ed8.
 * R13 already shipped the parameter gate, container Summary
 * default and sample semantics; this file locks them plus
 * the round-1 panel/chart changes so they cannot regress
 * silently.
 */
const F = (key: string, label: string,
  type: DatasetField["type"] = "NUMBER"): DatasetField =>
  ({ key, label, type });
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");
const designer = read("./ReportDesigner.tsx");
const css = read("./reportDesigner.css");

describe("I4-01 parameter NUMBER validate (locked)", () => {
  it("abc-sai is invalid, numeric strings pass", () => {
    expect(parameterValueValid({ type: "NUMBER" }, "abc-sai"))
      .toBe(false);
    expect(parameterValueValid({ type: "NUMBER" }, "12.5"))
      .toBe(true);
    expect(designer).toContain("paramDraftDefaultInvalid");
    expect(designer).toContain("invalidParamIssues");
  });
});

describe("I4-02 container repeat notice at placement", () => {
  it("explicit Detail container repeats, Summary does not", () => {
    const def = createEmptyReport("ti1", "TI1");
    const explicit = placementNotice(def, "detail", "CONTAINER");
    expect(explicit.repeatsPerRow).toBe(true);
    expect(explicit.redirected).toBe(false);
    const summary = placementNotice(def, "summary", "CONTAINER");
    expect(summary.repeatsPerRow).toBe(false);
    // Implicit palette add still redirects to Summary (R13).
    const implicit = placementNotice(def, "detail", "CONTAINER",
      { implicit: true });
    expect(implicit.redirected).toBe(true);
    expect(implicit.repeatsPerRow).toBe(false);
    expect(designer).toContain("notice.repeatsPerRow");
    expect(designer)
      .toContain("validateContainerDetailRepeat");
  });
});

describe("I4-03 chart panel <=7 + C4 controls", () => {
  it("Basic chart has only type/group/value rows", () => {
    const start = designer.indexOf('primary.type === "CHART" && (');
    const end = designer.indexOf('primary.type === "SPARKLINE"',
      start);
    const basic = designer.slice(start, end);
    expect(basic).toContain("chartType");
    expect(basic).toContain("groupBy");
    // Title + add-series moved to folded advanced sections:
    // 3 basic rows + search + toggle = panelControls <=7.
    expect(basic).not.toContain("chartAddSeries");
    expect(basic).not.toContain("primary.chart?.title");
    const legend = designer.slice(
      designer.indexOf('id="chart-legend"'),
      designer.indexOf('id="chart-axis"'));
    expect(legend).toContain("chartAddSeries");
    expect(legend).toContain("chartLegendPosition");
    const axis = designer.slice(
      designer.indexOf('id="chart-axis"'),
      designer.indexOf('id="chart-labels"'));
    expect(axis).toContain("categoryAxisTitle");
    expect(axis).toContain("valueAxisTitle");
    expect(axis).toContain("valueAxisStep");
    const labels = designer.slice(
      designer.indexOf('id="chart-labels"'),
      designer.indexOf('id="frame"'));
    expect(labels).toContain("primary.chart?.title");
    expect(labels).toContain("showDataLabels");
    expect(labels).toContain("chartSeriesHex");
  });

  it("series colour hex is exact-lockable with reset", () => {
    expect(designer).toContain("rd-hex-input");
    expect(designer).toContain("/^#[0-9a-fA-F]{6}$/");
    expect(designer).toContain("CHART_SERIES_COLORS[i]");
  });
});

describe("I3b S1/S6 segmented + panel width", () => {
  it("justify is icon-only, panel 360, no overflow flex", () => {
    expect(designer).toContain("rd-align-justify-icon");
    expect(designer).not.toContain(
      'label: t(\'reportDesigner.alignJustify\')');
    expect(css).toContain("minmax(0, 1fr) 360px");
    expect(css).not.toContain("flex: 1.9 1 0");
    expect(css).toContain(".rd-align-seg .ant-segmented-item");
  });
});

describe("I3b S7 affordance + I4-05 disclosure ceiling", () => {
  it("basic rows carry hover/focus/bound menu with reset", () => {
    for (const id of ["text.font-family", "text.font-size",
      "text.align", "value-format.format"]) {
      const at = designer.indexOf(`id: "${id}"`);
      expect(at, id).toBeGreaterThan(-1);
      expect(designer.slice(at, at + 320)).toContain("menu:");
      expect(designer.slice(at, at + 320))
        .toContain("onReset");
    }
    expect(css).toContain(".rd-row:hover .rd-prop-menu");
    expect(css).toContain(".rd-prop-menu.bound::after");
  });

  it("advanced sections accordion-close each other", () => {
    const section = read("./PropSection.tsx");
    expect(section).toContain("PROP_SECTION_OPEN_EVENT");
    expect(section).toContain('def.tier === "advanced"');
    expect(section).toContain("setOpen(false)");
  });
});

describe("I4-10 filler 12/8 gone (locked)", () => {
  it("HR/Kho/unknown fields never read as 12/8 filler", () => {
    const seq = (f: DatasetField) =>
      [0, 1, 2, 3].map((r) => sampleNumber(f, r));
    expect(seq(F("phu_cap", "Phụ cấp", "MONEY")))
      .not.toEqual([12, 8, 12, 8]);
    expect(seq(F("phu_cap", "Phụ cấp", "MONEY"))[0])
      .toBeGreaterThan(100_000);
    expect(seq(F("thuc_linh", "Thực lĩnh", "MONEY"))[0])
      .toBeGreaterThan(100_000);
    expect(seq(F("ton_kho", "Tồn kho")))
      .not.toEqual([12, 8, 12, 8]);
    expect(seq(F("ton_kho", "Tồn kho"))[0])
      .toBeGreaterThan(20);
    const cols = Array.from({ length: 26 }, (_, i) =>
      sampleNumber(F(`chi_so_${i}`, `Chỉ số ${i}`), 0));
    expect(new Set(cols).size).toBeGreaterThan(13);
  });
});
