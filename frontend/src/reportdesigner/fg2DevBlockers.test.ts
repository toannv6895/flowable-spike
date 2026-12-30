import { describe, expect, it } from "vitest";
import { createEmptyReport, draftBlockingIssues, validateLocal } from "./designerModel";
import { contentProfileFromRows, solveTableLayout } from "./columnLayout";
import type { ReportDefinition, ReportElement } from "./reportTypes";

const mm = (value: number) => ({ value, unit: "mm" as const });
/** RETEST2-F blockers 2026-12-30: draft must survive layout
 *  validation, authored widths stay when they fit, touching
 *  edges are not overlap. */
function c1Def(): ReportDefinition {
  const def = createEmptyReport("fg2devc1", "FG2DEV C1");
  def.page.margins = { top: mm(15), right: mm(15), bottom: mm(15), left: mm(15) };
  const money: ReportElement = { key: "money", type: "TEXT", text: "1.234.567.890 đ",
    x: mm(0), y: mm(12), width: mm(90), height: mm(8) };
  const rate: ReportElement = { key: "rate", type: "TEXT", text: "8,5%",
    x: mm(90), y: mm(12), width: mm(90), height: mm(8) };
  def.bands = def.bands.map((b) => b.type === "TITLE"
    ? { ...b, height: mm(30), elements: [money, rate] } : b);
  return def;
}

describe("RETEST2-F blockers", () => {
  it("touching edges 90/90 in 180 printable are not overlap/overflow", () => {
    const codes = validateLocal(c1Def()).map((i) => i.code);
    expect(codes).not.toContain("ELEMENT_OVERLAP");
    expect(codes).not.toContain("ELEMENT_OVERFLOW");
  });

  it("draft saves with overlap/overflow; strict still flags", () => {
    const def = c1Def();
    def.bands = def.bands.map((b) => b.type === "TITLE" ? { ...b, elements: [
      { key: "a", type: "TEXT", text: "A", x: mm(0), y: mm(0), width: mm(120), height: mm(8) },
      { key: "b", type: "TEXT", text: "B", x: mm(60), y: mm(0), width: mm(140), height: mm(8) },
    ] } : b);
    const strict = validateLocal(def).map((i) => i.code);
    expect(strict).toContain("ELEMENT_OVERLAP");
    expect(strict).toContain("ELEMENT_OVERFLOW");
    const blocking = draftBlockingIssues(def).map((i) => i.code);
    expect(blocking).not.toContain("ELEMENT_OVERLAP");
    expect(blocking).not.toContain("ELEMENT_OVERFLOW");
  });

  it("case02 SUMMARY overlap draft saves, strict flags element", () => {
    const def = c1Def();
    def.bands = def.bands.map((b) => b.type === "SUMMARY" ? { ...b,
      height: mm(42), elements: [
        { key: "amountWords", type: "TEXT", text: "Số tiền bằng chữ",
          x: mm(0), y: mm(18), width: mm(180), height: mm(6) },
        { key: "buyer", type: "TEXT", text: "NGƯỜI MUA",
          x: mm(0), y: mm(26), width: mm(90), height: mm(5) },
        { key: "seller", type: "TEXT", text: "NGƯỜI BÁN",
          x: mm(90), y: mm(26), width: mm(90), height: mm(5) },
        { key: "signature", type: "SIGNATURE",
          text: "Chữ ký số (nếu có)",
          x: mm(90), y: mm(32), width: mm(90), height: mm(5) },
        { key: "note", type: "TEXT", text: "Ghi chú",
          x: mm(90), y: mm(36), width: mm(90), height: mm(5) },
      ] } : b);
    const strict = validateLocal(def);
    expect(strict.some((i) => i.code === "ELEMENT_OVERLAP"
      && i.elementKey === "note")).toBe(true);
    expect(draftBlockingIssues(def).map((i) => i.code))
      .not.toContain("ELEMENT_OVERLAP");
    // Reload contract: the saved draft definition still carries
    // every SUMMARY element (nothing dropped on save).
    const roundTrip = JSON.parse(JSON.stringify(def)) as ReportDefinition;
    expect(roundTrip.bands.find((b) => b.type === "SUMMARY")
      ?.elements).toHaveLength(5);
  });

  it("authored widths 45/75/60 stay when total fits usable 180", () => {
    const def = createEmptyReport("fg2devw", "FG2DEV W");
    def.page.margins = { top: mm(15), right: mm(15), bottom: mm(15), left: mm(15) };
    def.dataset.fields = [
      { key: "vung", label: "Vùng", type: "STRING" },
      { key: "ten", label: "Tên khách hàng dài", type: "STRING" },
      { key: "tien", label: "Doanh thu", type: "MONEY" },
    ];
    const col = (key: string, label: string, w: number) => ({
      key, label, width: mm(w), preferredWidth: mm(w),
      expression: { kind: "FIELD" as const, ref: key },
    });
    const table: ReportElement = { key: "tbl", type: "TABLE",
      x: mm(0), y: mm(0), width: mm(180), height: mm(30),
      table: { repeatHeader: true, columns: [col("vung", "Vùng", 45), col("ten", "Tên khách hàng dài", 75),
        col("tien", "Doanh thu", 60)] } };
    const rows = Array.from({ length: 12 }, (_, i) => ({
      vung: "Miền Bắc", ten: "Công ty TNHH Minh Phát " + i, tien: 657000000 }));
    const profile = contentProfileFromRows(table, def.dataset.fields, rows);
    const layout = solveTableLayout(table, def.dataset.fields, 180, 0, profile);
    expect(layout.leaves.map((l) => Math.round(l.widthMm * 10) / 10))
      .toEqual([45, 75, 60]);
    expect(layout.diagnostics.map((d) => d.code))
      .not.toContain("WIDTH_REDISTRIBUTED");
  });

  it("underfunded money still redistributes, with a warning", () => {
    const def = createEmptyReport("fg2devw2", "FG2DEV W2");
    def.dataset.fields = [
      { key: "ten", label: "Tên khách hàng", type: "STRING" },
      { key: "tien", label: "Doanh thu", type: "MONEY" },
    ];
    const col = (key: string, label: string, w: number) => ({
      key, label, width: mm(w), preferredWidth: mm(w),
      expression: { kind: "FIELD" as const, ref: key },
    });
    const table: ReportElement = { key: "tbl", type: "TABLE",
      x: mm(0), y: mm(0), width: mm(180), height: mm(30),
      table: { repeatHeader: true, columns: [col("ten", "Tên khách hàng", 162),
        col("tien", "Doanh thu", 18)] } };
    const rows = Array.from({ length: 6 }, () => ({
      ten: "Minh Phát", tien: 657000000 }));
    const profile = contentProfileFromRows(table, def.dataset.fields, rows);
    const layout = solveTableLayout(table, def.dataset.fields, 180, 0, profile);
    const money = layout.leaves.find((l) => l.key === "tien")!;
    expect(money.widthMm).toBeGreaterThan(18);
    expect(layout.diagnostics.map((d) => d.code))
      .toContain("WIDTH_REDISTRIBUTED");
  });
});
