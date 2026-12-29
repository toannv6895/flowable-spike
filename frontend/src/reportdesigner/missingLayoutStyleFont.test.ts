import { describe, expect, it } from "vitest";
import {
  resolveStyleProps, validateLocal,
} from "./designerModel";
import { latestSharedStyles } from "./StyleBookmarkPanel";
import {
  columnWidthMm, isTenantFontRef, rotationCss,
  type ReportDefinition,
} from "./reportTypes";

/** MISSING lane D: page columns, rotation, shared style,
 * tenant font reference (designer mirror of server rules). */

function def(
  page: Partial<ReportDefinition["page"]> = {},
): ReportDefinition {
  return {
    schemaVersion: 1, key: "lane_d", name: "Lane D",
    locale: "vi-VN",
    page: {
      size: "A4", orientation: "PORTRAIT",
      margins: {
        top: { value: 10, unit: "mm" },
        right: { value: 10, unit: "mm" },
        bottom: { value: 10, unit: "mm" },
        left: { value: 10, unit: "mm" },
      },
      ...page,
    },
    dataset: {
      sourceType: "SAMPLE", sourceKey: "sample", maxRows: 10,
      fields: [{ key: "name", label: "Tên", type: "STRING" }],
    },
    bands: [{
      key: "detail", type: "DETAIL",
      height: { value: 12, unit: "mm" },
      elements: [{
        key: "label", type: "TEXT", text: "Nhãn",
        x: { value: 0, unit: "mm" },
        y: { value: 0, unit: "mm" },
        width: { value: 80, unit: "mm" },
        height: { value: 8, unit: "mm" },
      }],
    }],
  };
}

describe("lane D page columns", () => {
  it("computes column width like the server", () => {
    expect(columnWidthMm(def())).toBe(190);
    expect(columnWidthMm(def({
      columnCount: 2, columnSpacingMm: 6,
    }))).toBe(92);
  });

  it("validates column bounds and element overflow", () => {
    const codes = (d: ReportDefinition) =>
      validateLocal(d).map((i) => i.code);
    expect(codes(def({ columnCount: 2 })))
      .not.toContain("REPORT_PAGE_COLUMNS");
    expect(codes(def({ columnCount: 9 })))
      .toContain("REPORT_PAGE_COLUMNS");
    expect(codes(def({
      columnCount: 8, columnSpacingMm: 20,
    }))).toContain("REPORT_PAGE_COLUMNS");
    const wide = def({ columnCount: 2 });
    wide.bands[0].elements[0].width = { value: 150, unit: "mm" };
    expect(codes(wide))
      .toContain("REPORT_ELEMENT_COLUMN_OVERFLOW");
  });
});

describe("lane D rotation", () => {
  it("maps degrees to CSS transform", () => {
    expect(rotationCss({})).toBeUndefined();
    expect(rotationCss({ rotationDeg: 0 })).toBeUndefined();
    expect(rotationCss({ rotationDeg: 90 })).toBe("rotate(90deg)");
    expect(rotationCss({ rotationDeg: -45 }))
      .toBe("rotate(-45deg)");
  });

  it("rejects unsupported rotation locally", () => {
    const d = def();
    (d.bands[0].elements[0] as { rotationDeg: number })
      .rotationDeg = 30;
    expect(validateLocal(d).map((i) => i.code))
      .toContain("REPORT_ELEMENT_ROTATION");
  });
});

describe("lane D shared style + tenant font", () => {
  it("resolves shared props under inline overrides", () => {
    const resolved = resolveStyleProps(
      { key: "heading", color: "#000000",
        sharedRef: { key: "brand-heading", version: 1 } },
      [{ key: "brand-heading", version: 1,
        props: { bold: true, color: "#1d4ed8",
          fontSizePt: 14 } }]);
    expect(resolved?.bold).toBe(true);
    expect(resolved?.color).toBe("#000000");
    expect(resolved?.fontSizePt).toBe(14);
  });

  it("picks latest shared version per key", () => {
    const latest = latestSharedStyles([
      { key: "a-style", version: 1, tenantScope: "t",
        props: {} },
      { key: "a-style", version: 3, tenantScope: "t",
        props: {} },
      { key: "b-style", version: 1, tenantScope: "t",
        props: {} },
    ]);
    expect(latest.map((s) => `${s.key}@${s.version}`))
      .toEqual(["a-style@3", "b-style@1"]);
  });

  it("accepts tenant font refs, rejects forged internal names",
    () => {
      expect(isTenantFontRef("tenant:brand-font@v1")).toBe(true);
      expect(isTenantFontRef("TenantFont-x-brand-font-v1"))
        .toBe(false);
      const ok = def();
      ok.styles = [{ key: "body",
        fontFamily: "tenant:brand-font@v1" }];
      expect(validateLocal(ok).map((i) => i.code))
        .not.toContain("STYLE_FONT_FAMILY");
      const forged = def();
      forged.styles = [{ key: "body",
        fontFamily: "TenantFont-deadbeef-brand-font-v1" }];
      expect(validateLocal(forged).map((i) => i.code))
        .toContain("STYLE_FONT_FAMILY");
    });
});
