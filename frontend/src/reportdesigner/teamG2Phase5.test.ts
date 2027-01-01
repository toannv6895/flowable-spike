import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  addPaletteElement, defaultElement, footerLabelSpan,
  headerTokenWarnings, placementBandKey,
} from "./designerModel";
import type { ReportDefinition, TableColumn } from "./reportTypes";
import { mm } from "./reportTypes";

const src = (name: string) =>
  readFileSync(new URL(name, import.meta.url), "utf8");

/** G2 PATCH-SPEC P2/P3/P6 + P1 (phase5 local): footer label
 *  auto-spans the non-total columns when colSpan is not
 *  authored (typing "Cộng" used to stamp colSpan=1, trapping
 *  the label in the 10-14mm STT column where it split
 *  Cộn/g); SUMMARY tiles land in the selected SUMMARY band;
 *  chart series colour is authorable; a single unbreakable
 *  header token wider than its column warns instead of
 *  silently splitting in print. */
const col = (key: string, label: string, width: number,
  total = false): TableColumn => ({
  key, label, width: mm(width),
  expression: { kind: "FIELD", ref: key },
  ...(total ? { footerExpression: {
    kind: "FUNCTION" as const, function: "SUM",
    args: [{ kind: "FIELD" as const, ref: key }],
  } } : {}),
});

describe("G2 P2 footer label auto-span", () => {
  const cols = [col("stt", "STT", 10), col("ten", "Tên hàng", 34),
    col("dvt", "ĐVT", 14), col("tien", "Thành tiền", 20, true)];

  it("absent colSpan spans up to the first total column", () => {
    expect(footerLabelSpan(cols, { text: "Cộng" })).toBe(3);
    expect(footerLabelSpan(cols,
      { text: "Tổng cộng (Total):" })).toBe(3);
  });

  it("auto-span clamps to a column-group boundary "
      + "(FG2 case 10/14 export refusal)", () => {
    const wide = [col("c01", "STT", 10), col("c02", "Tên", 30),
      col("c03", "Bậc", 16), col("c04", "Hệ số", 12),
      col("c05", "Số SP", 14), col("c06", "Số tiền", 20, true)];
    const groups = [{ key: "g1", label: "Lương sản phẩm",
      children: ["c05", "c06"] }];
    // Raw auto-span 5 cuts group [4,6): clamped to 4.
    expect(footerLabelSpan(wide, { text: "Cộng" }, false,
      groups)).toBe(4);
    // Authored colSpan stays exact.
    expect(footerLabelSpan(wide, { text: "Cộng", colSpan: 5 },
      false, groups)).toBe(5);
    // Group starting at the first column: 0.
    expect(footerLabelSpan(
      [col("sl", "SL", 14), col("tt", "Tiền", 20, true)],
      { text: "Cộng" }, false,
      [{ key: "g0", label: "Theo sổ",
        children: ["sl", "tt"] }])).toBe(0);
  });

  it("authored colSpan is kept exactly (clamped)", () => {
    expect(footerLabelSpan(cols, { text: "Cộng", colSpan: 1 }))
      .toBe(1);
    expect(footerLabelSpan(cols, { text: "Cộng", colSpan: 99 }))
      .toBe(4);
  });

  it("no label / first column total yields no label cell", () => {
    // Absent grand label defaults like the server
    // (FG5-F C2/FG3); group/blank stay 0.
    expect(footerLabelSpan(cols, undefined)).toBe(3);
    expect(footerLabelSpan(cols, undefined, true)).toBe(0);
    expect(footerLabelSpan(cols, { text: "  " })).toBe(0);
    // First column total: span 0, the total is never eaten
    // by the auto/default label (seeded regression).
    expect(footerLabelSpan(
      [col("tien", "Tiền", 20, true), col("ten", "Tên", 30)],
      { text: "Cộng" })).toBe(0);
    expect(footerLabelSpan(
      [col("tien", "Tiền", 20, true), col("ten", "Tên", 30)],
      undefined)).toBe(0);
    expect(footerLabelSpan(
      [col("a", "A", 30), col("b", "B", 30)],
      { text: "Cộng" })).toBe(2);
  });

  it("group footer spans to first group-total column", () => {
    const grouped = cols.map((c, i) => i === 2 ? {
      ...c, groupFooterExpression: c.footerExpression
        ?? { kind: "FUNCTION" as const, function: "SUM",
          args: [{ kind: "FIELD" as const, ref: c.key }] },
    } : c);
    expect(footerLabelSpan(grouped, { text: "Cộng" }, true))
      .toBe(2);
  });

  it("typing a label no longer stamps colSpan=1", () => {
    const designer = src("./ReportDesigner.tsx");
    expect(designer).not.toContain(
      "colSpan: primary.table!.footerLabel?.colSpan\n"
      + "                          ?? 1");
    expect(designer).toContain("footerLabelSpan(");
    expect(src("./PagelessViewer.tsx"))
      .toContain("footerLabelSpan(");
  });
});

function fixture(): ReportDefinition {
  return {
    key: "g2-fixture", name: "G2 fixture", locale: "vi-VN",
    page: { size: "A4", orientation: "PORTRAIT",
      margins: { top: mm(12), bottom: mm(12),
        left: mm(12), right: mm(12) } },
    dataset: { sourceType: "RECORD_TYPE", sourceKey: "g2src",
      fields: [{ key: "amount", label: "Số tiền",
        type: "MONEY" }] },
    bands: [
      { key: "title", type: "TITLE", height: mm(14),
        elements: [] },
      { key: "detail", type: "DETAIL", height: mm(30),
        elements: [{ key: "table1", type: "TABLE",
          x: mm(0), y: mm(0), width: mm(186), height: mm(30),
          table: { columns: [col("amount", "Số tiền", 40, true)] },
        }] },
      { key: "summary", type: "SUMMARY", height: mm(28),
        elements: [] },
    ],
  } as ReportDefinition;
}

describe("G2 P3 SUMMARY tile placement", () => {
  it("TEXT/SPI clicked with SUMMARY selected stay in SUMMARY",
    () => {
      const def = fixture();
      expect(placementBandKey(def, "summary", "TEXT",
        { implicit: true })).toBe("summary");
      const withText = addPaletteElement(def, "summary",
        defaultElement("TEXT", def), { implicit: true });
      expect(withText.bands.find((b) => b.key === "summary")
        ?.elements.some((e) => e.type === "TEXT")).toBe(true);
      const withAmount = addPaletteElement(withText, "summary",
        defaultElement("SPI", withText), { implicit: true });
      expect(withAmount.bands.find((b) => b.key === "summary")
        ?.elements.some((e) => e.type === "SPI")).toBe(true);
    });

  it("implicit DETAIL click still redirects once-only tiles",
    () => {
      const def = fixture();
      expect(placementBandKey(def, "detail", "TEXT",
        { implicit: true })).toBe("title");
      expect(placementBandKey(def, "detail", "SPI",
        { implicit: true })).toBe("summary");
    });
});

describe("G2 P6 chart series colour authorable", () => {
  it("series colour rows write chart.seriesColors hex", () => {
    const designer = src("./ReportDesigner.tsx");
    expect(designer).toContain("chartSeriesColor");
    expect(designer).toContain("seriesColors");
    const chart = defaultElement("CHART", fixture());
    expect(chart.chart?.seriesColors?.length).toBeGreaterThan(0);
  });
});

describe("G2 P1 unbreakable header token warning", () => {
  it("Q4.2025 in a narrow column warns, wide column does not",
    () => {
      const narrow = headerTokenWarnings(
        [col("q", "Q4.2025", 10)]);
      expect(narrow).toHaveLength(1);
      expect(narrow[0].token).toBe("Q4.2025");
      expect(headerTokenWarnings(
        [col("q", "Q4.2025", 28)])).toHaveLength(0);
      expect(headerTokenWarnings(
        [col("t", "Theo sổ kế toán", 39)])).toHaveLength(0);
    });

  it("validateLocal surfaces the warning", () => {
    expect(src("./designerModel.ts"))
      .toContain("HEADER_TOKEN_OVERFLOW");
  });
});
