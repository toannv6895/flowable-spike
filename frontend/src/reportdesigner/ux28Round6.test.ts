import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  PROP_SECTIONS, dependentVisible, displaySectionApplies,
  frameSectionApplies, sectionVisibleInMode,
} from "./propertiesRegistry";

/**
 * R6 seeded gate: properties model (toggle/menu/dependent),
 * chart tasks-first sections, image frame, one-owner dedupe.
 * Fix spelled out per failure: declare sections in the
 * registry, keep Basic <= budget, never re-add a second owner.
 */
const designer = readFileSync(
  new URL("./ReportDesigner.tsx", import.meta.url), "utf8");

describe("ux28 round6 properties model", () => {
  it("toggle hides advanced in Basic, search spans both", () => {
    expect(sectionVisibleInMode("basic", "basic", false)).toBe(true);
    expect(sectionVisibleInMode("advanced", "basic", false))
      .toBe(false);
    expect(sectionVisibleInMode("advanced", "advanced", false))
      .toBe(true);
    expect(sectionVisibleInMode("advanced", "basic", true))
      .toBe(true);
    expect(designer).toContain("rd-prop-mode");
    expect(designer).toContain("propModeBasic");
  });

  it("per-property menu with bound state, dependent helper", () => {
    expect(designer).toContain("data-prop-menu");
    expect(designer).toContain("propBound");
    expect(dependentVisible(true)).toBe(true);
    expect(dependentVisible(false)).toBe(false);
  });

  it("chart legend/axis/labels sections folded advanced", () => {
    for (const id of ["chart-legend", "chart-axis", "chart-labels",
      "frame"]) {
      const def = PROP_SECTIONS.find((s) => s.id === id);
      expect(def, `declare ${id} in PROP_SECTIONS`).toBeTruthy();
      expect(def!.tier).toBe("advanced");
      expect(def!.defaultOpen).toBe(false);
    }
    // tasks-first: series dependent behind Add series
    expect(designer).toContain("chartAddSeries");
    expect(designer).toContain("chartShowLegend");
    expect(designer).toContain("chartShowDataLabels");
  });

  it("chart/image have no dead text block, frame instead", () => {
    expect(displaySectionApplies("CHART")).toBe(false);
    expect(displaySectionApplies("IMAGE")).toBe(false);
    expect(displaySectionApplies("TEXT")).toBe(true);
    expect(frameSectionApplies("CHART")).toBe(true);
    expect(frameSectionApplies("IMAGE")).toBe(true);
    expect(designer).toContain("imageSizing");
    expect(designer).toContain("imageAlt");
    expect(designer).not.toContain("imageKeepRatio"); // I6 dedup
  });

  it("one owner: no bands/style tail on report panel", () => {
    expect(PROP_SECTIONS.some((s) => s.id === "bands")).toBe(false);
    expect(designer).not.toContain('id="bands"');
    // conditional UI stays reachable in Basic (folded, not hidden)
    const structure = PROP_SECTIONS.find(
      (s) => s.id === "table-structure");
    expect(structure!.tier).toBe("basic");
    expect(designer).toContain("TableSemanticsPanel");
  });

  it("toolbar/status/global search/inline/context wiring", () => {
    expect(designer).toContain("rd-status-toggles");
    expect(designer).toContain("jumpProperty");
    expect(designer).toContain("jumpPalette");
    expect(designer).toContain("insertRowInsideGroup");
    expect(designer).toContain("insertRowOutsideGroup");
    expect(designer).toContain("rd-table-handles");
    expect(designer).toContain("wasSelected");
    // publish pinned, grid/snap/rulers out of overflow
    expect(designer).not.toContain('{ key: "grid",');
    expect(designer).not.toContain('{ key: "publish",');
  });

  it("footer sticky and always rendered (Q5-QA2-01)", () => {
    expect(designer).not.toContain("{!searching && (\n          <div className=\"rd-prop-foot\"");
  });
});
