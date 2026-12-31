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

describe("G2 geometry case02 donor keep-bound", () => {
  it("text header not starved by content profile", () => {
    const def = createEmptyReport("fg2geo02", "FG2 GEO 02");
    const spec: [string, string, number, string][] = [
      ["stt", "STT", 10, "STRING"],
      ["tenhang", "Tên hàng hóa, dịch vụ", 38, "STRING"],
      ["dvt", "Đơn vị tính", 16, "STRING"],
      ["soluong", "Số lượng", 14, "NUMBER"],
      ["dongia", "Đơn giá", 20, "MONEY"],
      ["thuesuat", "Thuế suất", 14, "STRING"],
      ["chua", "Thành tiền chưa có thuế GTGT", 34, "MONEY"],
      ["thue", "Tiền thuế GTGT", 18, "MONEY"],
      ["co", "Thành tiền có thuế GTGT", 22, "MONEY"]];
    def.dataset.fields = spec.map(([key, label, , type]) =>
      ({ key, label, type })) as never;
    const table = { key: "t", type: "TABLE", x: mm(0), y: mm(0),
      width: mm(186), height: mm(60),
      table: { style: { fontSizePt: 9, cellPaddingPt: 2 },
        columns: spec.map(([key, label, w]) => ({ key, label,
          width: mm(w), preferredWidth: mm(w),
          expression: { kind: "FIELD", ref: key } })) } } as never;
    const rows = [
      { stt: "1", tenhang: "Hàng hóa A", dvt: "Cái", soluong: 2,
        dongia: 1000000, thuesuat: "10%", chua: 2000000,
        thue: 200000, co: 2200000 },
      { stt: "2", tenhang: "Hàng hóa B", dvt: "Cái", soluong: 1,
        dongia: 500000, thuesuat: "10%", chua: 500000,
        thue: 50000, co: 550000 }];
    const profile = contentProfileFromRows(table,
      def.dataset.fields, rows);
    const layout = solveTableLayout(table, def.dataset.fields,
      273, 0, profile);
    console.log("C02 PROFILE", [...profile.entries()].map(
      ([k, v]) => [k, v.desiredMm, v.floorMm, v.headerMm,
        v.headerFloorMm, v.numeric]));
    console.log("C02 LEAVES", layout.leaves.map(
      (l) => [l.key, l.widthMm, l.headerLines, l.headerFontPt]));
    const ten = layout.leaves.find((l) => l.key === "tenhang")!;
    expect(ten.headerLines, "tenhang w=" + ten.widthMm).toBe(1);
    expect(ten.widthMm).toBeGreaterThanOrEqual(30);
  });
});

describe("G2 next C header fit cap at shrink floor", () => {
  const build = (spec: [string, string, number, string][],
      rows: Record<string, unknown>[], usable: number) => {
    const def = createEmptyReport("g2nextc", "G2 NEXT C");
    def.dataset.fields = spec.map(([key, label, , type]) =>
      ({ key, label, type })) as never;
    const table = { key: "t", type: "TABLE", x: mm(0), y: mm(0),
      width: mm(usable), height: mm(60),
      table: { style: { fontSizePt: 9, cellPaddingPt: 2 },
        columns: spec.map(([key, label, w]) => ({ key, label,
          width: mm(w), preferredWidth: mm(w),
          expression: { kind: "FIELD", ref: key } })) } } as never;
    const profile = contentProfileFromRows(table,
      def.dataset.fields, rows);
    console.log("CNEXT PROFILE", [...profile.entries()].map(
      ([k, v]) => [k, v.desiredMm, v.headerFitMm]));
    const layout = solveTableLayout(table, def.dataset.fields,
      273, usable, profile);
    console.log("CNEXT LEAVES", layout.leaves.map(
      (l) => [l.key, +l.widthMm.toFixed(1), l.headerLines,
        l.headerFontPt]));
    return layout;
  };
  it("case02 chua header one line at shrink floor", () => {
    const layout = build([
      ["stt", "STT", 8, "STRING"],
      ["tenhang", "Tên hàng hóa, dịch vụ", 37, "STRING"],
      ["dvt", "Đơn vị tính", 14, "STRING"],
      ["soluong", "Số lượng", 12, "NUMBER"],
      ["dongia", "Đơn giá", 17, "MONEY"],
      ["thuesuat", "Thuế suất", 12, "STRING"],
      ["chua", "Thành tiền chưa có thuế GTGT", 48, "MONEY"],
      ["thue", "Tiền thuế GTGT", 17, "MONEY"],
      ["co", "Thành tiền có thuế GTGT", 21, "MONEY"]],
      [{ stt: "1", tenhang: "Hàng hóa A", dvt: "Cái", soluong: 2,
        dongia: 1000000, thuesuat: "10%", chua: 2000000,
        thue: 200000, co: 2200000 }], 186);
    for (const key of ["tenhang", "chua"]) {
      const leaf = layout.leaves.find((l) => l.key === key)!;
      expect(leaf.headerLines, key + " w=" + leaf.widthMm).toBe(1);
    }
  });
  it("case16 bilingual ten header one line at shrink floor", () => {
    const layout = build([
      ["stt", "STT (No)", 11, "STRING"],
      ["ten", "Tên hàng hóa (Name of goods)", 51, "STRING"],
      ["dvt", "Đơn vị tính (Unit of measurement)", 16, "STRING"],
      ["sl", "Số lượng (Quantity)", 16, "NUMBER"],
      ["dongia", "Đơn giá (Unit price)", 18, "MONEY"],
      ["thuesuat", "Thuế suất (Tax rate)", 16, "STRING"],
      ["ttchua", "Thành tiền chưa có thuế GTGT (Amount excluding VAT)", 23, "MONEY"],
      ["ttvat", "Tiền thuế GTGT (VAT)", 16, "MONEY"],
      ["ttco", "Thành tiền có thuế GTGT (Amount including VAT)", 19, "MONEY"]],
      [{ stt: "1", ten: "Hàng hóa A", dvt: "Cái", sl: 2,
        dongia: 1000000, thuesuat: "10%", ttchua: 2000000,
        ttvat: 200000, ttco: 2200000 }], 190);
    const ten = layout.leaves.find((l) => l.key === "ten")!;
    expect(ten.headerLines, "ten w=" + ten.widthMm).toBe(1);
    expect(ten.widthMm).toBeGreaterThanOrEqual(42);
  });
});

describe("G2 next A header sheds a line at the shrink floor", () => {
  it("3-line header that cannot reach one line wraps to 2", () => {
    // Invoice tax column: 17.3mm at 9pt bold wraps Tiền/thuế/
    // GTGT (3 lines, inflating the whole header row); at the
    // 7.5pt floor it wraps Tiền thuế/GTGT (2 lines).
    expect(headerLines("Tiền thuế GTGT", 17.3, 1.41, 9)).toBe(3);
    const fitted = fitHeaderFontPt("Tiền thuế GTGT", 17.3, 1.41, 9);
    expect(fitted).toBeLessThan(9);
    expect(fitted).toBeGreaterThanOrEqual(7.5);
    expect(headerLines("Tiền thuế GTGT", 17.3, 1.41, fitted))
      .toBe(2);
  });
  it("2-line header keeps the authored size", () => {
    expect(headerLines("Đơn vị tính", 14.2, 1.41, 9)).toBe(2);
    expect(fitHeaderFontPt("Đơn vị tính", 14.2, 1.41, 9)).toBe(9);
  });
});
