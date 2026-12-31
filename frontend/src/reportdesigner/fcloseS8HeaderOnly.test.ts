import { describe, expect, it } from "vitest";
import { contentProfileFromRows, solveTableLayout }
  from "./columnLayout";
import { buildTableElement, createEmptyReport, validateLocal }
  from "./designerModel";
import { mm, type DatasetField, type ReportDefinition }
  from "./reportTypes";

/** S8 close: without sample rows the designer must still fund a
 *  feasible one-line header the way print (profiled on real rows)
 *  does, instead of warning TABLE_HEADER_WRAP for columns print
 *  solves to one line. Header-only profile: desired from the
 *  header term (cap 45 / 7.5pt fit) plus the format-sample floor
 *  for formatted columns; wrapping text never shrinks below
 *  authored on unknown content. */
const FIELDS: DatasetField[] = [
  { key: "ten", label: "Tên hàng hoá dịch vụ rất dài để kiểm tra xuống dòng tiêu đề và ô", type: "STRING" },
  { key: "nhom", label: "Nhóm", type: "STRING" },
  { key: "so_luong", label: "Số lượng", type: "NUMBER" },
  { key: "don_gia", label: "Đơn giá", type: "NUMBER" },
  { key: "so_tien", label: "Số tiền", type: "NUMBER" },
  { key: "ty_le", label: "Tỷ lệ", type: "NUMBER" },
  { key: "ngay", label: "Ngày", type: "DATE" },
  { key: "trang_thai", label: "Trạng thái", type: "STRING" },
];
const WIDTHS = [30, 32, 16, 16, 16, 16, 22, 32];

function c7Like(): ReportDefinition {
  const def = createEmptyReport("s8", "S8");
  def.page.margins = { top: mm(15), right: mm(15),
    bottom: mm(15), left: mm(15) };
  def.dataset.fields = FIELDS;
  const table = buildTableElement(def, FIELDS.map((f) => f.key));
  table.table!.columns.forEach((column, i) => {
    column.width = mm(WIDTHS[i]);
    column.label = FIELDS[i].label;
    column.cell = { fontSizePt: 9 };
    column.headerCell = { fontSizePt: 9 };
  });
  table.width = mm(180);
  table.table!.widthMode = "CONTENT";
  table.table!.overflowPolicy = "SHRINK_PROPORTIONAL";
  table.table!.style = { ...table.table!.style, cellPaddingPt: 4 };
  def.bands.find((b) => b.type === "DETAIL")!.elements.push(table);
  return def;
}

const headerWarn = (def: ReportDefinition,
    rows?: Record<string, unknown>[]) =>
  validateLocal(def, rows)
    .filter((i) => i.code === "TABLE_HEADER_WRAP");

describe("S8 header-only profile without sample rows", () => {
  it("C7-like: only the genuinely long header warns", () => {
    const def = c7Like();
    const warned = headerWarn(def);
    expect(warned).toHaveLength(1);
    expect(warned[0].message).toContain("Tên hàng hoá dịch vụ");
    expect(warned[0].message).not.toContain("Số lượng");
    expect(warned[0].message).not.toContain("Đơn giá");
    const table = def.bands.find((b) => b.type === "DETAIL")!
      .elements[0];
    const layout = solveTableLayout(table, FIELDS, 180, 0,
      contentProfileFromRows(table, FIELDS, []));
    const leaf = (key: string) =>
      layout.leaves.find((l) => l.key === key)!;
    expect(leaf("so_luong").headerLines).toBe(1);
    expect(leaf("don_gia").headerLines).toBe(1);
    expect(leaf("ten").headerLines).toBeGreaterThan(1);
    // Date column keeps its format-sample width, not just the
    // short "Ngày" header.
    expect(leaf("ngay").widthMm).toBeGreaterThan(20);
  });

  it("unfundable fixed header still warns on the right column", () => {
    const def = c7Like();
    const table = def.bands.find((b) => b.type === "DETAIL")!
      .elements[0];
    for (const column of table.table!.columns) {
      column.fixed = true;
    }
    const warned = headerWarn(def);
    expect(warned).toHaveLength(1);
    expect(warned[0].message).toContain("Số lượng");
    const layout = solveTableLayout(table, FIELDS, 180, 0,
      contentProfileFromRows(table, FIELDS, []));
    expect(layout.leaves.map((l) => l.widthMm)).toEqual(WIDTHS);
  });

  it("sample rows keep the existing behaviour", () => {
    const def = c7Like();
    const rows = Array.from({ length: 45 }, (_, i) => ({
      ten: "Hàng hoá mẫu số " + i, nhom: "Nhóm A",
      so_luong: 12, don_gia: 150000, so_tien: 1800000,
      ty_le: 10, ngay: "2026-12-31", trang_thai: "Đã duyệt",
    }));
    const warned = headerWarn(def, rows);
    expect(warned).toHaveLength(1);
    expect(warned[0].message).toContain("Tên hàng hoá dịch vụ");
    expect(warned[0].message).not.toContain("Số lượng");
  });

  it("AUTHORED/fixed geometry is never widened silently", () => {
    const def = c7Like();
    const table = def.bands.find((b) => b.type === "DETAIL")!
      .elements[0];
    table.table!.widthMode = "AUTHORED";
    table.table!.columns[0].fixed = true;
    const layout = solveTableLayout(table, FIELDS, 180, 0,
      contentProfileFromRows(table, FIELDS, []));
    // Fixed column exact, table total exact: any header funding
    // comes only from donor room inside the authored total.
    expect(layout.leaves[0].widthMm).toBe(30);
    expect(layout.totalMm).toBeCloseTo(180, 1);
    const warned = headerWarn(def);
    expect(warned).toHaveLength(1);
    expect(warned[0].message).not.toContain("Số lượng");
  });
});
