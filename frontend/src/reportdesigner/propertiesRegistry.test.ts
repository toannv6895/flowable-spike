import { describe, expect, it } from "vitest";
import {
  PROP_CONTROL_BUDGET, PROP_SECTIONS, PROPERTY_OWNERS,
  TEXT_BEARING_TYPES, TOOLBAR_BUTTON_BUDGET,
  displaySectionApplies, isSystemField, propSearchMatches,
  propSection, styleBookmarkApplies,
} from "./propertiesRegistry";
import { ELEMENT_CATALOG } from "./elementCatalog";

/**
 * Seeded gates for the UX28 panel model. Each failure message
 * states the fix: these rules exist because the panel drifted
 * into two models, duplicated editors and a style/bookmark tail
 * on every selection (finding ledger UX28-02..08).
 */
describe("properties registry (UX28)", () => {
  it("every section id is unique and declared once", () => {
    const ids = PROP_SECTIONS.map((s) => s.id);
    expect(new Set(ids).size,
      "Fix: remove the duplicate section declaration in "
      + "PROP_SECTIONS; one id = one section model.")
      .toBe(ids.length);
  });

  it("at most two Basic sections open by default per context", () => {
    for (const context of ["report", "band", "table", "leaf", "multi"] as const) {
      const open = PROP_SECTIONS.filter((s) =>
        s.contexts.includes(context) && s.defaultOpen
        && !s.id.startsWith("table-"));
      expect(open.length,
        `Fix: fold a default-open ${context} section into `
        + "Advanced in PROP_SECTIONS; the control budget is "
        + `${PROP_CONTROL_BUDGET[context]} visible fields.`)
        .toBeLessThanOrEqual(2);
    }
  });

  it("advanced sections never open by default", () => {
    for (const s of PROP_SECTIONS) {
      if (s.tier === "advanced") {
        expect(s.defaultOpen,
          `Fix: section ${s.id} is Advanced but opens by `
          + "default; fold it or re-tier it Basic with budget.")
          .toBe(false);
      }
    }
  });

  it("one owner per property (no duplicate editors)", () => {
    const keys = PROPERTY_OWNERS.map((p) => p.key);
    expect(new Set(keys).size,
      "Fix: a property has two editing surfaces; keep one owner "
      + "section in PROPERTY_OWNERS and remove or read-only the "
      + "other surface.")
      .toBe(keys.length);
    for (const p of PROPERTY_OWNERS) {
      expect(() => propSection(p.owner)).not.toThrow();
    }
  });

  it("style/bookmark tail only on text-bearing elements", () => {
    for (const entry of ELEMENT_CATALOG) {
      const applies = styleBookmarkApplies(entry.type);
      expect(applies,
        `Fix: style/bookmark must not attach to ${entry.type}; `
        + "see TEXT_BEARING_TYPES.")
        .toBe(TEXT_BEARING_TYPES.includes(entry.type));
    }
    expect(styleBookmarkApplies("TABLE")).toBe(false);
    expect(styleBookmarkApplies("IMAGE")).toBe(false);
    expect(styleBookmarkApplies("CHART")).toBe(false);
    expect(styleBookmarkApplies("TEXT")).toBe(true);
  });

  it("display section skips table/page break/chart/image (R6 frame)", () => {
    expect(displaySectionApplies("TABLE")).toBe(false);
    expect(displaySectionApplies("PAGE_BREAK")).toBe(false);
    // R6: chart/image text block was dead (UX28-05); bg/border
    // moved to the folded frame section instead.
    expect(displaySectionApplies("IMAGE")).toBe(false);
    expect(displaySectionApplies("CHART")).toBe(false);
    expect(displaySectionApplies("TEXT")).toBe(true);
  });

  it("system fields are recognised for folding/labelling", () => {
    for (const key of ["id", "businessKey", "rowVersion",
      "createdAt", "externalId"]) {
      expect(isSystemField(key)).toBe(true);
    }
    expect(isSystemField("itemName")).toBe(false);
    expect(isSystemField("amount")).toBe(false);
  });

  it("property search is diacritic-insensitive and exact-empty", () => {
    expect(propSearchMatches("Khổ giấy", "kho giay")).toBe(true);
    expect(propSearchMatches("Căn dọc ô", "can doc")).toBe(true);
    expect(propSearchMatches("Khổ giấy", "xyz-khong-co")).toBe(false);
    expect(propSearchMatches("Khổ giấy", "")).toBe(true);
  });

  it("toolbar budget stays inside the reference envelope", () => {
    expect(TOOLBAR_BUTTON_BUDGET).toBeLessThanOrEqual(12);
  });
});
