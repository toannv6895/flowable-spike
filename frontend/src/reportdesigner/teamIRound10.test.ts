import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  createEmptyReport, elementDisplayName,
  parameterValueIssues, tocEntriesFromBookmarks,
} from "./designerModel";
import { displaySectionApplies } from "./propertiesRegistry";
import type { ReportDefinition } from "./reportTypes";

/** R10 seeded: R9Q-01 schema barcode (BE test owns render),
 *  R9Q-02 bound matrix/crosstab, R9Q-03/04 section pitch +
 *  SPI density, R9Q-05 QR duplicate/caption labels, K-01/02/05
 *  frame Basic, K-11 page-break disabled, K-04 parameter
 *  prompt/blank/null/available, K-08 bookmark target, K-06
 *  markup, K-12/13/14 spark/gauge/map, K-15 TOC bookmarks. */
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");
const designer = read("./ReportDesigner.tsx");
const css = read("./reportDesigner.css");
const messages = read("./messages/designerMessages.ts");
const schema = read(
  "../../../contracts/report/report-definition.schema.json");
const schemaResource = read(
  "../../../modules/platform/report/src/main/resources"
  + "/report/report-definition.schema.json");

describe("R10 R9Q-01 schema barcode both copies", () => {
  it("errorLevel + captionPosition declared in both schemas", () => {
    for (const text of [schema, schemaResource]) {
      expect(text).toContain('"errorLevel"');
      expect(text).toContain('"captionPosition"');
      expect(text).toContain('"name"');
      expect(text).toContain('"pageBreak"');
      expect(text).toContain('"borderStyle"');
      expect(text).toContain('"prompt"');
      expect(text).toContain('"allowBlank"');
      expect(text).toContain('"allowNull"');
      expect(text).toContain('"tickCount"');
      expect(text).toContain('"showMarkers"');
      expect(text).toContain('"showLegend"');
    }
  });
});

describe("R10 R9Q-02 bound every bound row", () => {
  it("matrix row/col/aggregation + crosstab 4 rows bound", () => {
    for (const id of ["matrix.row-field", "matrix.col-field",
      "matrix.measure", "matrix.aggregation",
      "crosstab.row-field", "crosstab.col-field",
      "crosstab.measure-field", "crosstab.aggregation"]) {
      expect(designer).toContain(`id: "${id}"`);
    }
    expect(css).toContain(".rd-prop-menu.bound");
  });
});

describe("R10 R9Q-03/04 section pitch + dead", () => {
  it("closed fold gap 0, sparse summary 38 no top padding", () => {
    expect(css).toContain(".rd-prop-fold:not([open]) { gap: 0; }");
    expect(css).toContain(".rd-prop-body--sparse .rd-prop-summary");
    expect(css).toContain("min-height: 38px; height: 38px;");
    expect(css).toContain(".rd-prop-body--spi .rd-row");
    expect(designer).toContain("rd-prop-body--spi");
  });
});

describe("R10 R9Q-05 QR duplicate + caption fit", () => {
  it("literal QR hides generic Data chip, labels short", () => {
    expect(designer).toContain(
      'primary.expression?.kind !== "LITERAL"');
    expect(messages).toContain("codeCaptionNone': \"Ẩn\"");
    expect(messages).not.toContain("Không hiện");
  });
});

describe("R10 K-01/02/05 frame Basic", () => {
  it("name/border/bg/dimensions in Basic, display deduped", () => {
    for (const key of ["elementName", "dimensions",
      "borderStyle", "borderColor", "borderWidth",
      "backgroundColor", "outlineBorder"]) {
      expect(designer).toContain(`reportDesigner.${key}`);
    }
    expect(displaySectionApplies("CONTAINER")).toBe(false);
    expect(displaySectionApplies("SHAPE")).toBe(false);
    expect(displaySectionApplies("LINE")).toBe(false);
    expect(displaySectionApplies("TEXT")).toBe(true);
  });
  it("authored name wins in display name", () => {
    const def = createEmptyReport("r10", "R10");
    const el = { key: "box1", type: "CONTAINER",
      name: "Khung tổng", x: { value: 0, unit: "mm" },
      y: { value: 0, unit: "mm" },
      width: { value: 50, unit: "mm" },
      height: { value: 20, unit: "mm" } } as never;
    expect(elementDisplayName(def, el)).toBe("Khung tổng");
  });
});

describe("R10 K-11/K-06/K-08 panel", () => {
  it("page-break location+disabled, markup, bookmark target", () => {
    for (const key of ["pageBreakLocation",
      "pageBreakDisabled", "markup", "markupRich",
      "markupPlain", "linkTarget", "linkTargetBookmark",
      "linkBookmark", "linkNoBookmark"]) {
      expect(designer).toContain(`reportDesigner.${key}`);
    }
    expect(designer).toContain("bookmarkAnchors(value)");
  });
});

describe("R10 K-04 parameter prompt/blank/null/available", () => {
  function defWithParam(param: Record<string, unknown>):
      ReportDefinition {
    const def = createEmptyReport("r10p", "R10P");
    def.parameters = [param] as never;
    return def;
  }
  it("required blank/null fail unless allowed", () => {
    const base = { key: "p1", label: "P1", type: "STRING",
      required: true };
    expect(parameterValueIssues(defWithParam(base),
      { p1: "" })).toHaveLength(1);
    expect(parameterValueIssues(
      defWithParam({ ...base, allowBlank: true }),
      { p1: "" })).toHaveLength(0);
    expect(parameterValueIssues(defWithParam(base),
      { p1: null })).toHaveLength(1);
    expect(parameterValueIssues(
      defWithParam({ ...base, allowNull: true }),
      { p1: null })).toHaveLength(0);
  });
  it("available options close the value set for STRING", () => {
    const def = defWithParam({ key: "p1", label: "P1",
      type: "STRING", required: false,
      options: [{ value: "A", label: "A" }] });
    expect(parameterValueIssues(def, { p1: "A" }))
      .toHaveLength(0);
    expect(parameterValueIssues(def, { p1: "B" }))
      .toHaveLength(1);
  });
  it("modal + preview prompt wired", () => {
    expect(designer).toContain("reportDesigner.paramPrompt");
    expect(designer).toContain("reportDesigner.paramAllowBlank");
    expect(designer).toContain("reportDesigner.paramAllowNull");
    expect(designer).toContain("param.prompt?.trim()");
  });
});

describe("R10 K-12/13/14/15", () => {
  it("spark/gauge/map rows wired", () => {
    for (const key of ["sparkMarkers", "sparkAxis",
      "gaugeTicks", "mapLegend"]) {
      expect(designer).toContain(`reportDesigner.${key}`);
    }
  });
  it("TOC entries from bookmarks in document order", () => {
    const def = createEmptyReport("r10t", "R10T");
    const mm = (value: number) => ({ value, unit: "mm" });
    def.bands = [{
      key: "title", type: "TITLE", height: mm(60),
      elements: [
        { key: "toc1", type: "TOC", x: mm(0), y: mm(0),
          width: mm(100), height: mm(30),
          toc: { maxLevel: 3, entries: [] } },
        { key: "h1", type: "TEXT", text: "Phần 1",
          x: mm(0), y: mm(32), width: mm(80), height: mm(7),
          bookmark: { anchor: "phan-1", label: "Phần 1",
            level: 1 } },
        { key: "h2", type: "TEXT", text: "Mục 1.1",
          x: mm(0), y: mm(40), width: mm(80), height: mm(7),
          bookmark: { anchor: "muc-11", label: "Mục 1.1",
            level: 2 } },
      ],
    }] as never;
    const next = tocEntriesFromBookmarks(def, "toc1");
    const toc = next.bands[0].elements[0];
    expect(toc.toc?.entries).toEqual([
      { label: "Phần 1", level: 1, anchorKey: "h1" },
      { label: "Mục 1.1", level: 2, anchorKey: "h2" },
    ]);
    // no bookmarks: unchanged, no fabricated entries
    const bare = createEmptyReport("r10b", "R10B");
    expect(tocEntriesFromBookmarks(bare, "toc1")).toBe(bare);
  });
});
