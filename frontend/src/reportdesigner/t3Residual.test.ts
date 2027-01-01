import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { aggregateDecimal } from "./decimal";
import {
  mapRegionAlpha, pagelessHyperlinkHref,
} from "./designerModel";

// T3 residual L29/L32 seeded regression (31/12/2026).
describe("T3 L32 sample/Pageless null is never fabricated zero", () => {
  const values = ["100000", null, "300000", undefined, ""] as never[];
  it("COUNT counts non-null only", () => {
    expect(aggregateDecimal(values, "COUNT")).toBe("2");
  });
  it("AVERAGE/MIN/MAX exclude null", () => {
    expect(Number(aggregateDecimal(values, "AVERAGE"))).toBe(200000);
    expect(aggregateDecimal(values, "MIN")).toBe("100000");
    expect(aggregateDecimal(values, "MAX")).toBe("300000");
  });
  it("all-null aggregate is null (dash), not 0", () => {
    expect(aggregateDecimal([null, undefined], "SUM")).toBeNull();
    expect(aggregateDecimal([null], "COUNT")).toBeNull();
  });
  it("footerSample and Pageless SPI no longer coerce null to 0", () => {
    const designer = readFileSync(
      new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
    const pageless = readFileSync(
      new URL("./PagelessViewer.tsx", import.meta.url), "utf8");
    expect(designer).not.toContain("Number(row[argField]) || 0");
    expect(pageless).not.toContain(
      "spiExpr.args![0] as never, r)) ?? 0");
  });
});

describe("T3 L32 Pageless hyperlink mirrors print policy", () => {
  it("http/https/mailto/anchor are clickable", () => {
    expect(pagelessHyperlinkHref("https://example.com/a"))
      .toBe("https://example.com/a");
    expect(pagelessHyperlinkHref("http://example.com/a"))
      .toBe("http://example.com/a");
    expect(pagelessHyperlinkHref("mailto:ke.toan@example.com"))
      .toBe("mailto:ke.toan@example.com");
    expect(pagelessHyperlinkHref(undefined, "tong-hop"))
      .toBe("#tong-hop");
  });
  it("script/data/userinfo URLs stay plain text", () => {
    expect(pagelessHyperlinkHref("javascript:alert(1)")).toBeNull();
    expect(pagelessHyperlinkHref("data:text/html,x")).toBeNull();
    expect(pagelessHyperlinkHref("https://user@example.com/"))
      .toBeNull();
    expect(pagelessHyperlinkHref(undefined, "bad anchor!"))
      .toBeNull();
  });
});

describe("T3 L32 map region shading is signed, not abs()", () => {
  it("negative shades low, positive shades high", () => {
    expect(mapRegionAlpha(-100, -100, 100)).toBeCloseTo(0.25);
    expect(mapRegionAlpha(0, -100, 100)).toBeCloseTo(0.625);
    expect(mapRegionAlpha(100, -100, 100)).toBeCloseTo(1);
    expect(mapRegionAlpha(-100, -100, 100))
      .toBeLessThan(mapRegionAlpha(100, -100, 100));
  });
});

describe("T3 L29 per-cell panel authorable residual", () => {
  it("cell background + header/footer bold rows exist", () => {
    const designer = readFileSync(
      new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
    expect(designer).toContain("reportDesigner.cellBackground");
    expect(designer).toContain("reportDesigner.headerCellBold");
    expect(designer).toContain("reportDesigner.footerCellBold");
    expect(designer).toContain("backgroundColor: hex");
  });
});

describe("T3 pairwise footer function x null-shape (10 cells)", () => {
  const fns = ["SUM", "COUNT", "AVERAGE", "MIN", "MAX"] as const;
  it("mixed null: every function excludes null", () => {
    for (const fn of fns) {
      const out = aggregateDecimal(
        ["10", null, "30"] as never[], fn);
      expect(out, fn).not.toBeNull();
      expect(Number(out), fn).toBe(
        { SUM: 40, COUNT: 2, AVERAGE: 20, MIN: 10, MAX: 30 }[fn]);
    }
  });
  it("all null: every function is null (dash)", () => {
    for (const fn of fns) {
      expect(aggregateDecimal([null, null] as never[], fn), fn)
        .toBeNull();
    }
  });
});
