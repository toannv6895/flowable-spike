import { describe, expect, it } from "vitest";
import { REPORT_FONT_FAMILIES, reportFontCss } from "./reportTypes";

// devH Arial: catalogue shows Arial, canvas/Pageless render
// the bundled Arimo metric equivalent (OFL 1.1). Proprietary
// Arial is never bundled.
describe("fg2DevH Arial catalogue", () => {
  it("Arial is an authorable family", () => {
    expect(REPORT_FONT_FAMILIES).toContain("Arial");
  });
  it("canvas stack renders Arimo first for Arial", () => {
    expect(reportFontCss("Arial")).toMatch(/^'Arimo', Arial,/);
  });
});
