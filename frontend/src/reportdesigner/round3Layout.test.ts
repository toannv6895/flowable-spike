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

  it("default form fits in one press, second press is a no-op, TEXT height follows font not band factor", () => {
    const def = createEmptyReport("r3c", "R3C");
    // Default authored content 18+12+12=42mm; seeded defect:
    // cap 3x filled only 126/277=45,5%, second press +134,4mm.
    def.bands[0].elements = [{
      key: "t", type: "TEXT", x: { value: 0, unit: "mm" },
      y: { value: 2, unit: "mm" },
      width: { value: 100, unit: "mm" },
      height: { value: 8, unit: "mm" }, text: "Hóa đơn",
      styleKey: "title12",
    } as never];
    def.styles = [{ key: "title12", fontSizePt: 12 }];
    const contentOf = (d: typeof def) => d.bands
      .filter((b) => b.type !== "PAGE_HEADER" && b.type !== "PAGE_FOOTER")
      .reduce((a, b) => a + b.height.value, 0);
    const fitted = fitContentToPage(def);
    expect(contentOf(fitted) / printableHeightMm(fitted))
      .toBeGreaterThan(0.9);
    expect(contentOf(fitted) / printableHeightMm(fitted))
      .toBeLessThanOrEqual(0.95);
    const again = fitContentToPage(fitted);
    expect(Math.abs(contentOf(again) - contentOf(fitted)))
      .toBeLessThan(0.2);
    const text = fitted.bands[0].elements[0];
    // Font 12pt caps at 16pt (x1,33): TEXT box must not stretch
    // by the 3x band factor to 24mm of empty box.
    expect(text.height.value).toBeLessThanOrEqual(11);
    expect(text.y.value + text.height.value)
      .toBeLessThanOrEqual(fitted.bands[0].height.value + 0.1);
  });

  it("pairwise sweep: every short content height fills once and is idempotent", () => {
    for (const total of [21, 42, 80, 112, 180, 240]) {
      const def = createEmptyReport(`s${total}`, "S");
      def.bands[0].height = { value: total * 0.4, unit: "mm" };
      def.bands[1].height = { value: total * 0.35, unit: "mm" };
      def.bands[2].height = { value: total * 0.25, unit: "mm" };
      def.bands[1].elements = [{
        key: "f", type: "FIELD", x: { value: 0, unit: "mm" },
        y: { value: 1, unit: "mm" },
        width: { value: 60, unit: "mm" },
        height: { value: 6, unit: "mm" },
        styleKey: "big20",
      } as never];
      def.styles = [{ key: "big20", fontSizePt: 20 }];
      const contentOf = (d: typeof def) => d.bands
        .filter((b) => b.type !== "PAGE_FOOTER")
        .reduce((a, b) => a + b.height.value, 0);
      const fitted = fitContentToPage(def);
      expect(contentOf(fitted) / printableHeightMm(fitted),
        `total ${total}`).toBeGreaterThan(0.9);
      const again = fitContentToPage(fitted);
      expect(Math.abs(contentOf(again) - contentOf(fitted)),
        `total ${total} second press`).toBeLessThan(0.2);
      // 20pt already above the 16pt cap: FIELD box must not
      // stretch at all while its band spreads.
      expect(fitted.bands[1].elements[0].height.value)
        .toBeLessThanOrEqual(6.1);
    }
  });

  it("preserves authored wide margins, narrows only default margins", () => {
    const def = createEmptyReport("r3d", "R3D");
    def.page.margins = {
      top: { value: 10, unit: "mm" }, bottom: { value: 10, unit: "mm" },
      left: { value: 29, unit: "mm" }, right: { value: 29, unit: "mm" },
    };
    def.bands[0].height = { value: 42, unit: "mm" };
    def.bands[1].height = { value: 40, unit: "mm" };
    def.bands[2].height = { value: 30, unit: "mm" };
    const fitted = fitContentToPage(def);
    expect(fitted.page.margins.left.value).toBe(29);
    expect(fitted.page.margins.right.value).toBe(29);
    const again = fitContentToPage(fitted);
    expect(again.page.margins.left.value).toBe(29);
    // Default 12mm margins still narrow to 10mm (existing contract).
    const def2 = createEmptyReport("r3e", "R3E");
    def2.bands[0].height = { value: 42, unit: "mm" };
    expect(fitContentToPage(def2).page.margins.left.value)
      .toBeLessThanOrEqual(10);
  });
});
