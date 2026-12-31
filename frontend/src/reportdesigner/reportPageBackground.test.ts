import { describe, expect, it } from "vitest";
import {
  guillocheSheetStyle, isGuillochePage, pageBackgroundColor,
  PAGE_BACKGROUND_DEFAULT_COLOR,
} from "./reportPageBackground";
import { createEmptyReport } from "./designerModel";

describe("G2-D page background guilloche", () => {
  it("absent pattern is off and style is undefined", () => {
    const def = createEmptyReport("bg1", "BG1");
    expect(isGuillochePage(def.page)).toBe(false);
    expect(guillocheSheetStyle(def.page)).toBeUndefined();
    expect(pageBackgroundColor(def.page))
      .toBe(PAGE_BACKGROUND_DEFAULT_COLOR);
  });

  it("guilloche style carries weave gradients and double frame", () => {
    const def = createEmptyReport("bg2", "BG2");
    def.page.backgroundPattern = "GUILLOCHE";
    def.page.backgroundPatternColor = "#2f7fc4";
    const style = guillocheSheetStyle(def.page);
    expect(isGuillochePage(def.page)).toBe(true);
    expect(String(style?.backgroundImage))
      .toContain("repeating-radial-gradient");
    expect(String(style?.boxShadow)).toContain("inset 0 0 0 2px");
    expect(pageBackgroundColor(def.page)).toBe("#2f7fc4");
  });

  it("invalid colour falls back to the default, never raw CSS", () => {
    const def = createEmptyReport("bg3", "BG3");
    def.page.backgroundPattern = "GUILLOCHE";
    def.page.backgroundPatternColor = "red; background:url(x)";
    expect(pageBackgroundColor(def.page))
      .toBe(PAGE_BACKGROUND_DEFAULT_COLOR);
    expect(String(guillocheSheetStyle(def.page)?.backgroundImage))
      .not.toContain("url(x)");
  });
});
