import { describe, expect, it } from "vitest";
import { isDarkBandColor, tableCellCss } from "./reportTypes";

/** F-close C3: dark header band top/bottom border takes the
 *  band colour on canvas/Pageless, mirroring print. */
describe("F-close C3 dark header band border", () => {
  const column = (headerCell: object) => ({
    key: "ten", label: "Tên hàng",
    width: { value: 76, unit: "mm" as const },
    expression: { kind: "FIELD" as const, ref: "ten" },
    headerCell,
  }) as never;

  it("dark band classification", () => {
    expect(isDarkBandColor("#0b5394")).toBe(true);
    expect(isDarkBandColor("#334155")).toBe(true);
    expect(isDarkBandColor("#ffffff")).toBe(false);
    expect(isDarkBandColor("#e2e8f0")).toBe(false);
    expect(isDarkBandColor("red")).toBe(false);
  });

  it("per-column dark headerCell recolours top/bottom only",
      () => {
    const css = tableCellCss(column({
      fontSizePt: 9, backgroundColor: "#0b5394",
      color: "#ffffff",
    }), "headerCell", { borderColor: "#94a3b8" });
    expect(css.borderTop).toContain("#0b5394");
    expect(css.borderBottom).toContain("#0b5394");
    expect(css.borderLeft).toContain("#0b5394");
    expect(css.borderRight).toContain("#0b5394");
  });

  it("table-level dark header without headerCell recolours",
      () => {
    const css = tableCellCss(column(undefined as never),
      "headerCell", { headerBackgroundColor: "#0b5394" });
    expect(css.borderTop).toContain("#0b5394");
  });

  it("authored border colour keeps the author frame", () => {
    const css = tableCellCss(column({
      backgroundColor: "#0b5394", borderColor: "#ff0000",
    }), "headerCell", {});
    expect(css.borderTop).toBeUndefined();
    const tableCss = tableCellCss(column({
      backgroundColor: "#0b5394",
    }), "headerCell", { borderColor: "#ff0000" });
    expect(tableCss.borderTop).toBeUndefined();
  });

  it("dark band default density pads 3pt vertical", () => {
    const css = tableCellCss(column({
      fontSizePt: 9, backgroundColor: "#0b5394",
      color: "#ffffff",
    }), "headerCell", { cellPaddingVerticalPt: 2 });
    expect(css.paddingTop).toBe("3pt");
    expect(css.paddingBottom).toBe("3pt");
    const authored = tableCellCss(column({
      backgroundColor: "#0b5394", paddingVerticalPt: 1,
    }), "headerCell", { cellPaddingVerticalPt: 2 });
    expect(authored.paddingTop).toBeUndefined();
    const light = tableCellCss(column({
      backgroundColor: "#e2e8f0",
    }), "headerCell", { cellPaddingVerticalPt: 2 });
    expect(light.paddingTop).toBeUndefined();
  });

  it("light header and detail cells unchanged", () => {
    expect(tableCellCss(column({
      backgroundColor: "#e2e8f0",
    }), "headerCell", {}).borderTop).toBeUndefined();
    expect(tableCellCss(column({
      backgroundColor: "#0b5394",
    }), "cell", {}).borderTop).toBeUndefined();
  });
});
