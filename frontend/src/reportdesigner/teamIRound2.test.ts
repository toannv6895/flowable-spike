import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  PANEL_CONTROL_GATE, PANEL_CONTROL_MEASURE, PROP_SECTIONS,
  PROPERTY_OWNERS,
} from "./propertiesRegistry";

/**
 * Team I round 2 (I7) seeded regression — I6 findings:
 * table disclosure <= gate, image duplicate controls, S5
 * search full-width, S10 dead space, parameter affordance +
 * raw data-URI, bound dot, CỘT click-open, architect thước.
 */
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");
const designer = read("./ReportDesigner.tsx");
const css = read("./reportDesigner.css");
const section = read("./PropSection.tsx");

describe("architect thước panelControls", () => {
  it("gate + measure declared, search/toggle in, frame out", () => {
    expect(PANEL_CONTROL_GATE).toEqual({
      report: 8.4, text: 11.4, table: 7.8, chart: 7.8,
      image: 7.8,
    });
    expect(PANEL_CONTROL_MEASURE).toContain(
      "incl search+toggle");
    expect(PANEL_CONTROL_MEASURE).toContain("opacity-0");
    expect(PANEL_CONTROL_MEASURE).toContain("frame buttons");
  });
});

describe("I6-1 table disclosure mặc định <= cổng", () => {
  it("structure folded, chips inside Cột, levels collapsible", () => {
    const structure = PROP_SECTIONS.find(
      (s) => s.id === "table-structure");
    expect(structure?.defaultOpen).toBe(false);
    expect(structure?.tier).toBe("basic");
    // Chip strip no longer above the accordion: it renders
    // after the Cột level title, so default body = 3 actions
    // (thước 2 search/toggle + 3 = 5 <= 7.8).
    const chips = designer.indexOf("rd-column-picker-strip");
    const columnLevel = designer.indexOf(
      'id="table-level-column"');
    const tableLevel = designer.indexOf(
      'id="table-level-table"');
    expect(tableLevel).toBeGreaterThan(-1);
    expect(chips).toBeGreaterThan(columnLevel);
    // CỘT click mở + open level can collapse to none.
    expect(designer).toContain('"headerFooter" | "none"');
    expect(designer).toContain(
      'setTableLevel(open ? "table" : "none")');
    expect(designer).toContain(
      'if (!open) setTableLevel("none")');
  });
});

describe("I6-2 image trùng control", () => {
  it("one sizing owner, no fit/keepRatio duplicates", () => {
    expect(designer).not.toContain("imageKeepRatio");
    expect(designer).not.toContain(
      "t('reportDesigner.imageFit')");
    expect(designer).toContain(
      "t('reportDesigner.imageSizing')");
    // Align lives in frame section, after its opening.
    const frame = designer.indexOf('id="frame"');
    expect(designer.indexOf("imageAlignH"))
      .toBeGreaterThan(frame);
    expect(PROPERTY_OWNERS.find(
      (o) => o.key === "image.alignInFrame")?.owner)
      .toBe("frame");
    expect(PROPERTY_OWNERS.some(
      (o) => o.key === "image.keepRatio")).toBe(false);
  });
});

describe("I6-3 S5 search full-width + S10 dead space", () => {
  it("search/toggle stacked full width h32", () => {
    expect(css).toContain(
      ".rd-prop-level {\n  flex-direction: column;");
    expect(css).toContain(
      ".rd-prop-level .ant-input-affix-wrapper "
      + "{ height: 32px; }");
    expect(css).toContain(
      ".rd-prop-mode { width: 100%; flex: none; }");
  });
  it("advanced summaries folded-visible in Basic, click opens", () => {
    expect(section).toContain("rd-prop-folded-basic");
    expect(section).toContain(
      "PROP_ADVANCED_REQUEST_EVENT");
    expect(section).toContain(
      "foldedBasic ? null : children");
    expect(designer).toContain(
      'window.addEventListener(\n      PROP_ADVANCED_REQUEST_EVENT');
  });
});

describe("I6-4 parameter affordance + data-URI thô", () => {
  it("text add button above sample box", () => {
    const add = designer.indexOf(
      "t('reportDesigner.parametersCount'");
    const sample = designer.indexOf("rd-sample-box");
    expect(add).toBeGreaterThan(-1);
    expect(add).toBeLessThan(sample);
    const block = designer.slice(add, add + 700);
    expect(block).toContain(
      "{t('reportDesigner.addParameter')}");
  });
  it("IMAGE_REF/data-URI renders thumbnail, never raw input", () => {
    expect(designer).toContain("rd-param-image");
    expect(designer).toContain(
      'param.type === "IMAGE_REF"');
    expect(designer).toContain(
      'paramDraft.type === "IMAGE_REF"');
    expect(designer).toContain("paramImageClear");
  });
});

describe("I6 S7 bound dot", () => {
  it("bound dot in label + expression rows changed", () => {
    expect(designer).toContain('className="rd-bound-dot"');
    expect(designer).toContain("data-bound-dot");
    expect(css).toContain(".rd-bound-dot {");
    const expr = designer.indexOf("const expressionRow");
    expect(designer.slice(expr, expr + 700))
      .toContain("changed: !!expr");
  });
});

describe("I8 COT click khong bi level dong ghi de", () => {
  it("controlled toggle guard: programmatic close ignored", () => {
    expect(section).toContain(
      "e.currentTarget.open !== controlledOpen");
  });
});
