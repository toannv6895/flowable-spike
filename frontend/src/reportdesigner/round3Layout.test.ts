import { describe, expect, it } from "vitest";
import {
  createEmptyReport, fitContentToPage,
} from "./designerModel";
import { printableHeightMm } from "./reportTypes";

describe("round3 Must1 fitContentToPage", () => {
  it("scales a short form to fill printable height, idempotent", () => {
    const def = createEmptyReport("r3", "R3");
    // Form-like authored heights (title/detail/summary ~112mm).
    def.bands[0].height = { value: 42, unit: "mm" };
    def.bands[1].height = { value: 40, unit: "mm" };
    def.bands[2].height = { value: 30, unit: "mm" };
    def.bands[0].elements = [{
      key: "t", type: "TEXT", x: { value: 0, unit: "mm" },
      y: { value: 2, unit: "mm" },
      width: { value: 100, unit: "mm" },
      height: { value: 8, unit: "mm" }, text: "Hóa đơn",
      style: { fontSizePt: 12 },
    } as never];
    const before = def.bands.reduce((a, b) => a + b.height.value, 0);
    const fitted = fitContentToPage(def);
    const content = fitted.bands
      .filter((b) => b.type !== "PAGE_FOOTER")
      .reduce((a, b) => a + b.height.value, 0);
    expect(content).toBeGreaterThan(before);
    expect(content / printableHeightMm(fitted)).toBeGreaterThan(0.85);
    expect(fitted.page.margins.left.value).toBeLessThanOrEqual(10);
    const again = fitContentToPage(fitted);
    const content2 = again.bands
      .filter((b) => b.type !== "PAGE_FOOTER")
      .reduce((a, b) => a + b.height.value, 0);
    expect(Math.abs(content2 - content)).toBeLessThan(2);
  });

  it("no-op when content already fills the page", () => {
    const def = createEmptyReport("r3b", "R3B");
    def.bands[0].height = { value: 260, unit: "mm" };
    const fitted = fitContentToPage(def);
    expect(fitted.bands[0].height.value).toBe(260);
  });
});
