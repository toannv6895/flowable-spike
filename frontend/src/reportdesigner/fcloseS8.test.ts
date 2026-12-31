import { describe, expect, it } from "vitest";
import { createEmptyReport, validateLocal } from "./designerModel";
import { headerOnlyProfile, solveTableLayout }
  from "./columnLayout";
import type { ReportElement } from "./reportTypes";

const mm = (value: number) => ({ value, unit: "mm" as const });

/** F-close S8: C7-like table (A4 margins 15, usable 180,
 *  CONTENT/SHRINK_PROPORTIONAL, padding 4pt, header 9pt).
 *  "Số lượng"/"Đơn giá" authored 16mm wrap at authored width
 *  but print funds them to one line from text donors; the
 *  long first header wraps for real. Without sample rows the
 *  designer used to warn all three (sampleRows null ->
 *  no content profile); now only the real wrap warns. */
function c7Like(fixedNumeric = false) {
  const def = createEmptyReport("fclose-s8", "FClose S8");
  def.page.margins = { top: mm(15), right: mm(15),
    bottom: mm(15), left: mm(15) };
  const spec: [string, string, number, string][] = [
    ["ten", "Tên hàng hoá dịch vụ rất dài để kiểm tra "
      + "xuống dòng tiêu đề và ô", 30, "STRING"],
    ["nhom", "Nhóm hàng", 32, "STRING"],
    ["so_luong", "Số lượng", 16, "NUMBER"],
    ["don_gia", "Đơn giá", 16, "MONEY"],
    ["so_tien", "Số tiền", 16, "MONEY"],
    ["ty_le", "Tỷ lệ", 16, "NUMBER"],
    ["ngay", "Ngày chứng từ", 22, "DATE"],
    ["trang_thai", "Trạng thái", 32, "STRING"],
  ];
  def.dataset.fields = spec.map(([key, label, , type]) =>
    ({ key, label, type })) as never;
  const table = { key: "t", type: "TABLE", x: mm(0), y: mm(0),
    width: mm(180), height: mm(60),
    table: { widthMode: "CONTENT",
      overflowPolicy: "SHRINK_PROPORTIONAL",
      style: { fontSizePt: 9, cellPaddingPt: 4 },
      columns: spec.map(([key, label, w]) => ({ key, label,
        width: mm(w), preferredWidth: mm(w),
        ...(fixedNumeric && (key === "so_luong"
          || key === "don_gia") ? { fixed: true } : {}),
        expression: { kind: "FIELD", ref: key } })) },
  } as unknown as ReportElement;
  def.bands.find((b) => b.type === "DETAIL")!
    .elements.push(table);
  return { def, table };
}

const wrapWarnings = (def: ReturnType<typeof c7Like>["def"],
    rows?: Record<string, unknown>[] | null) =>
  validateLocal(def, rows)
    .filter((i) => i.code === "TABLE_HEADER_WRAP");

describe("F-close S8 header-only profile (sampleRows null)", () => {
  it("no sample: only the truly wrapping header warns", () => {
    const { def } = c7Like();
    const warned = wrapWarnings(def, null);
    expect(warned.length).toBe(1);
    expect(warned[0].message).toContain("Tên hàng hoá");
    expect(warned[0].message).not.toContain("Số lượng");
    expect(warned[0].message).not.toContain("Đơn giá");
  });

  it("solver without profile funds numeric headers to 1 line",
      () => {
    const { def, table } = c7Like();
    const layout = solveTableLayout(table, def.dataset.fields,
      180);
    for (const key of ["so_luong", "don_gia"]) {
      const leaf = layout.leaves.find((l) => l.key === key)!;
      expect(leaf.headerLines, key + " w=" + leaf.widthMm)
        .toBe(1);
      expect(leaf.widthMm).toBeGreaterThan(16);
    }
    const ten = layout.leaves.find((l) => l.key === "ten")!;
    expect(ten.headerLines).toBeGreaterThan(1);
  });

  it("headerOnlyProfile carries header demand, no content",
      () => {
    const { def, table } = c7Like();
    const profile = headerOnlyProfile(table,
      def.dataset.fields);
    expect(profile.size).toBe(8);
    expect(profile.get("so_luong")!.headerMm!)
      .toBeGreaterThan(16);
    expect(profile.get("so_luong")!.desiredMm)
      .toBeLessThanOrEqual(45);
  });

  it("fixed narrow numeric columns still warn (no silent "
      + "widening)", () => {
    const { def } = c7Like(true);
    const warned = wrapWarnings(def, null);
    expect(warned.length).toBe(1);
    expect(warned[0].message).toContain("Số lượng");
  });

  it("with sample rows behaviour is unchanged", () => {
    const { def } = c7Like();
    const rows = Array.from({ length: 45 }, (_, i) => ({
      ten: "Hàng " + i, nhom: "Nhóm A", so_luong: 10,
      don_gia: 150000, so_tien: 1500000, ty_le: 5,
      ngay: "2026-12-28", trang_thai: "Đã duyệt",
    }));
    const warned = wrapWarnings(def, rows);
    expect(warned.length).toBe(1);
    expect(warned[0].message).toContain("Tên hàng hoá");
    expect(warned[0].message).not.toContain("Số lượng");
  });
});
