import { describe, expect, it } from "vitest";
import { createEmptyReport } from "./designerModel";
import { contentProfileFromRows, fitHeaderFontPt, headerLines, headerSafetyMm, setColumnWidth, solveTableLayout } from "./columnLayout";
import type { ReportElement } from "./reportTypes";
const mm = (value: number) => ({ value, unit: "mm" as const });
function case07() {
  const def = createEmptyReport("fg2devc07", "FG2DEV C07");
  def.dataset.fields = [
    { key: "stt", label: "STT", type: "NUMBER" },
    { key: "ten", label: "Tên vật tư", type: "STRING" },
    { key: "maso", label: "Mã số", type: "STRING" },
    { key: "dvt", label: "ĐVT", type: "STRING" },
    { key: "theo", label: "SL theo chứng từ", type: "NUMBER" },
    { key: "thuc", label: "SL thực nhập", type: "NUMBER" },
    { key: "dongia", label: "Đơn giá", type: "MONEY" },
    { key: "thanhtien", label: "Thành tiền", type: "MONEY" },
  ];
  const spec: [string, string, number][] = [
    ["stt", "STT", 18], ["ten", "Tên, nhãn hiệu, quy cách, phẩm chất vật tư, dụng cụ sản phẩm, hàng hóa", 52],
    ["maso", "Mã số", 16], ["dvt", "ĐVT", 14], ["theo", "SL theo chứng từ", 22],
    ["thuc", "SL thực nhập", 22], ["dongia", "Đơn giá", 20], ["thanhtien", "Thành tiền", 22]];
  const table: ReportElement = { key: "t", type: "TABLE", x: mm(0), y: mm(0),
    width: mm(186), height: mm(60),
    table: { style: { fontSizePt: 10, cellPaddingPt: 2 },
      columns: spec.map(([key, label, w]) => ({ key, label,
      width: mm(w), preferredWidth: mm(w),
      expression: { kind: "FIELD", ref: key } })) } } as ReportElement;
  const rows = Array.from({ length: 10 }, (_, i) => ({ stt: i + 1,
    ten: "Vật tư mẫu số " + (i + 1), maso: "VT-00" + i, dvt: "cái",
    theo: 100, thuc: 98, dongia: 150000, thanhtien: 14700000 }));
  return { def, table, rows };
}
describe("DEV-C header wrap G2 case07", () => {
  it("probe solved widths + header lines", () => {
    const { def, table, rows } = case07();
    const profile = contentProfileFromRows(table, def.dataset.fields, rows);
    const layout = solveTableLayout(table, def.dataset.fields, 273, 0, profile);
    console.log("PROFILE", [...profile.entries()].map(([k, v]) => [k, v.desiredMm, v.floorMm, v.headerMm, v.headerFloorMm, v.numeric]));
    console.log("LEAVES", layout.leaves.map((l) => [l.key, l.widthMm, l.headerLines]));
    console.log("DIAG", layout.diagnostics.map((d) => d.code));
    for (const key of ["theo", "thuc", "dongia", "thanhtien"]) {
      const leaf = layout.leaves.find((l) => l.key === key)!;
      expect(leaf.headerLines, key + " w=" + leaf.widthMm).toBe(1);
    }
    const theo = layout.leaves.find((l) => l.key === "theo")!;
    expect(headerLines("SL theo chứng từ", theo.widthMm,
      2 * 2 * 25.4 / 72, 10)).toBe(1);
  });
});

describe("header safety margin scales with font", () => {
  it("flat at 9pt, grows at fit-to-page sizes", () => {
    expect(headerSafetyMm(9)).toBeCloseTo(0.8);
    expect(headerSafetyMm(10)).toBeCloseTo(1.1);
    expect(headerSafetyMm(14.4)).toBeCloseTo(2.42);
    expect(headerSafetyMm(6)).toBeCloseTo(0.8);
  });
});

describe("G2 next header font + authored min", () => {
  it("shrinks 14.4pt header to one line above 7.5pt floor", () => {
    const fitted = fitHeaderFontPt("Mã hóa đơn", 28, 1.41, 14.4);
    expect(fitted).toBeGreaterThanOrEqual(7.5);
    expect(fitted).toBeLessThan(14.4);
    expect(headerLines("Mã hóa đơn", 28, 1.41, fitted)).toBe(1);
    expect(fitHeaderFontPt("Doanh thu thuần rất dài", 12, 1.41, 14.4))
      .toBe(14.4);
  });
  it("group span inherits covered leaf header size", () => {
    const def = createEmptyReport("g2c10", "G2 C10");
    def.dataset.fields = [
      { key: "slso", label: "Số lượng", type: "NUMBER" },
      { key: "ttso", label: "Thành tiền", type: "MONEY" }];
    const table = { key: "t", type: "TABLE", x: mm(0), y: mm(0),
      width: mm(277), height: mm(60),
      table: { style: { cellPaddingPt: 2 },
        columnGroups: [{ key: "g1", label: "Theo sổ kế toán",
          children: ["slso", "ttso"] }],
        columns: [
          { key: "slso", label: "Số lượng", width: mm(15),
            preferredWidth: mm(15), headerCell: { fontSizePt: 7.5 },
            expression: { kind: "FIELD", ref: "slso" } },
          { key: "ttso", label: "Thành tiền", width: mm(24),
            preferredWidth: mm(24), headerCell: { fontSizePt: 7.5 },
            expression: { kind: "FIELD", ref: "ttso" } }] } } as never;
    const layout = solveTableLayout(table, def.dataset.fields, 277);
    expect(layout.spans[0].headerFontPt).toBe(7.5);
    expect(layout.spans[0].headerLines).toBe(1);
    expect(layout.leaves.map((l) => l.headerFontPt))
      .toEqual([7.5, 7.5]);
  });
  it("typing narrower width lowers wizard minWidth stamp", () => {
    const cols = [{ key: "maso", label: "Mã số", width: mm(21.3),
      preferredWidth: mm(21.3), minWidth: mm(21.3),
      expression: { kind: "FIELD", ref: "maso" } }] as never[];
    const out = setColumnWidth(cols as never, 0, 11, 277) as
      { width: { value: number }; minWidth: { value: number } }[];
    expect(out[0].width.value).toBe(11);
    expect(out[0].minWidth.value).toBe(11);
  });
});
