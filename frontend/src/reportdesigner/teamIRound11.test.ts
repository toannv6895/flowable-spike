import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  createEmptyReport, defaultElement, mapModeOf,
  parameterValueIssues, stripEmptyParameterValues,
  validateLocal,
} from "./designerModel";
import type { ReportDefinition } from "./reportTypes";

/** R11 seeded: R10Q-01 blank/null x options x preview,
 *  R10Q-02/03 density reclassification, R10Q-04 segmented
 *  link + TOC anchor cell, R10Q-05 break in title band,
 *  R10Q-06 map coordinate picker. */
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");
const designer = read("./ReportDesigner.tsx");
const css = read("./reportDesigner.css");
const messages = read("./messages/designerMessages.ts");

function defWithParam(param: Record<string, unknown>):
    ReportDefinition {
  const def = createEmptyReport("r11p", "R11P");
  def.parameters = [param] as never;
  return def;
}

describe("R11 R10Q-01 parameter blank/null/options", () => {
  const options = [{ value: "A", label: "A" },
    { value: "B", label: "B" }];
  it("allowBlank blank bypasses options, outside still fails",
    () => {
      const def = defWithParam({ key: "p1", label: "P1",
        type: "STRING", required: true, allowBlank: true,
        options });
      expect(parameterValueIssues(def, { p1: "" }))
        .toHaveLength(0);
      expect(parameterValueIssues(def, { p1: "A" }))
        .toHaveLength(0);
      expect(parameterValueIssues(def, { p1: "C" }))
        .toHaveLength(1);
    });
  it("blank denied and optional blank", () => {
    const denied = defWithParam({ key: "p1", label: "P1",
      type: "STRING", required: true, options });
    expect(parameterValueIssues(denied, { p1: "" }))
      .toHaveLength(1);
    const optional = defWithParam({ key: "p1", label: "P1",
      type: "STRING", required: false, options });
    expect(parameterValueIssues(optional, { p1: "" }))
      .toHaveLength(0);
  });
  it("allowNull covers null and missing, denied fails", () => {
    const allowed = defWithParam({ key: "p1", label: "P1",
      type: "STRING", required: true, allowNull: true });
    expect(parameterValueIssues(allowed, { p1: null }))
      .toHaveLength(0);
    expect(parameterValueIssues(allowed, {})).toHaveLength(0);
    const denied = defWithParam({ key: "p1", label: "P1",
      type: "STRING", required: true });
    expect(parameterValueIssues(denied, { p1: null }))
      .toHaveLength(1);
    expect(parameterValueIssues(denied, {})).toHaveLength(1);
    const withDefault = defWithParam({ key: "p1", label: "P1",
      type: "STRING", required: true, defaultValue: "A" });
    expect(parameterValueIssues(withDefault, {}))
      .toHaveLength(0);
  });
  it("typed blank strips to absent, string blank stays", () => {
    const def = createEmptyReport("r11s", "R11S");
    def.parameters = [
      { key: "n1", label: "N1", type: "NUMBER",
        required: true, allowBlank: true },
      { key: "s1", label: "S1", type: "STRING",
        required: true, allowBlank: true },
      { key: "e1", label: "E1", type: "ENUM",
        required: true, allowBlank: true,
        options: [{ value: "A", label: "A" }] },
    ] as never;
    expect(parameterValueIssues(def,
      { n1: "", s1: "", e1: "" })).toHaveLength(0);
    expect(stripEmptyParameterValues(def,
      { n1: "", s1: "", e1: "" }))
      .toEqual({ s1: "", e1: "" });
    expect(stripEmptyParameterValues(def, { n1: null }))
      .toEqual({ n1: null });
  });
  it("preview init/clear keep blank and null distinct", () => {
    expect(designer).toContain(
      "p.allowNull && !p.allowBlank ? null : \"\"");
    expect(designer).toContain(
      "param.allowNull && !param.allowBlank");
  });
});

describe("R11 R10Q-02/03 density reclassification", () => {
  it("thin panels sparse, full panels normal pitch", () => {
    expect(designer).toContain(
      '"GAUGE", "TOC", "HYPERLINK", "RICH_TEXT"');
    expect(designer).not.toContain(
      '"CROSSTAB", "BARCODE", "QR_CODE", "SUBREPORT"');
    expect(designer).toContain("R10Q-02/03 round11 density");
  });
  it("folded sub-section pitch and TOC row tracks", () => {
    expect(css).toContain(
      ".rd-prop-body--table .rd-prop-sub { padding-top: 0; }");
    expect(css).toContain(".rd-toc-entry-row");
    expect(css).toContain("minmax(0, 1.35fr)");
  });
});

describe("R11 R10Q-04 link segmented + TOC anchor", () => {
  it("short segmented labels both locales", () => {
    expect(messages).toContain(
      "'reportDesigner.linkTargetUrl': \"Web\"");
    expect(messages).toContain(
      "'reportDesigner.linkTargetBookmark': \"Mốc\"");
    expect(messages).toContain(
      "'reportDesigner.linkTargetBookmark': \"Bookmark\"");
    expect(messages).not.toContain("Mốc trong báo cáo");
  });
  it("TOC entry row class + narrow level", () => {
    expect(designer).toContain("rd-toc-entry-row");
    expect(designer).toContain("label: String(n)");
  });
});

describe("R11 R10Q-05 break in title band", () => {
  function defWithBreak(bandType: string, disabled: boolean):
      ReportDefinition {
    const def = createEmptyReport("r11b", "R11B");
    const mm = (value: number) => ({ value, unit: "mm" as const });
    for (const band of def.bands) {
      band.elements = band.type === bandType ? [{
        key: "brk", type: "PAGE_BREAK" as const,
        x: mm(0), y: mm(0), width: mm(80), height: mm(4),
        pageBreak: { disabled },
      }] : [];
    }
    return def;
  }
  it("enabled title break is a local error, disabled is not",
    () => {
      const codes = (def: ReportDefinition) =>
        validateLocal(def).map((i) => i.code);
      expect(codes(defWithBreak("TITLE", false)))
        .toContain("ELEMENT_PLACEMENT");
      expect(codes(defWithBreak("TITLE", true)))
        .not.toContain("ELEMENT_PLACEMENT");
      expect(codes(defWithBreak("SUMMARY", false)))
        .not.toContain("ELEMENT_PLACEMENT");
    });
  it("panel warns in title band", () => {
    expect(designer).toContain("pageBreakTitleWarning");
    expect(messages).toContain("mất nội dung trước ngắt");
  });
});

describe("R11 R10Q-06 map coordinate picker", () => {
  it("one mode reading: blank region is point mode", () => {
    expect(mapModeOf({ regionField: "" })).toBe("POINT");
    expect(mapModeOf({ regionField: "nhom" })).toBe("REGION");
    expect(mapModeOf({ regionField: "nhom",
      latitudeField: "vi_do" })).toBe("POINT");
    expect(mapModeOf({ latitudeField: "vi_do" })).toBe("POINT");
    expect(mapModeOf(undefined)).toBe("POINT");
    expect(designer).toContain("mapModeOf(primary.map)");
  });
  it("vi_do/kinh_do default to coordinate map", () => {
    const def = createEmptyReport("r11m", "R11M");
    def.dataset.fields = [
      { key: "ten", label: "Ten", type: "STRING" },
      { key: "vi_do", label: "Vi do", type: "NUMBER" },
      { key: "kinh_do", label: "Kinh do", type: "NUMBER" },
    ] as never;
    const map = defaultElement("MAP", def);
    expect(map.map?.latitudeField).toBe("vi_do");
    expect(map.map?.longitudeField).toBe("kinh_do");
    expect(map.map?.regionField).toBeUndefined();
  });
});
