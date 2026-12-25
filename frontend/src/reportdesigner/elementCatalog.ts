import type { ElementType } from "./reportTypes";

/** Palette catalog. Only element types with a server renderer
 * (JasperDesignCompiler) are offered; adding a type here without a
 * renderer would let users design something that cannot print.
 *
 * Missing renderer (not in palette, tracked for the backend cluster):
 * crosstab/matrix, subreport, sparkline, gauge, map, rich text,
 * checkbox, hyperlink/action. */

export type ElementGroup = "basic" | "data" | "visual" | "page";

export type CatalogEntry = {
  type: ElementType;
  label: string;
  group: ElementGroup;
  /** Search aliases (Vietnamese, no diacritics needed at match time). */
  keywords: string;
};

export const ELEMENT_GROUPS: { key: ElementGroup; label: string }[] = [
  { key: "basic", label: "Cơ bản" },
  { key: "data", label: "Dữ liệu" },
  { key: "visual", label: "Trực quan" },
  { key: "page", label: "Trang" },
];

export const ELEMENT_CATALOG: CatalogEntry[] = [
  { type: "TEXT", label: "Nhãn chữ", group: "basic", keywords: "text label tieu de chu" },
  { type: "LINE", label: "Đường kẻ", group: "basic", keywords: "line ke ngang phan cach" },
  { type: "SHAPE", label: "Khung", group: "basic", keywords: "shape rectangle khung hop vien" },
  { type: "FIELD", label: "Trường", group: "data", keywords: "field truong du lieu cot" },
  { type: "TABLE", label: "Bảng", group: "data", keywords: "table bang danh sach dong" },
  { type: "CHART", label: "Biểu đồ", group: "visual", keywords: "chart bieu do cot duong tron" },
  { type: "BARCODE", label: "Mã vạch", group: "visual", keywords: "barcode ma vach" },
  { type: "QR_CODE", label: "Mã QR", group: "visual", keywords: "qr ma qr quet" },
  { type: "IMAGE", label: "Ảnh", group: "visual", keywords: "image anh hinh logo" },
  { type: "PAGE_NUMBER", label: "Số trang", group: "page", keywords: "page number so trang" },
  { type: "SIGNATURE", label: "Chữ ký", group: "page", keywords: "signature chu ky ky ten" },
];

export const MISSING_RENDERER = [
  "Bảng chéo (crosstab)", "Báo cáo con (subreport)", "Sparkline",
  "Đồng hồ đo (gauge)", "Bản đồ", "Chữ định dạng", "Hộp chọn",
] as const;

const strip = (s: string) =>
  s.toLowerCase().normalize("NFD").replace(/[\u0300-\u036f]/g, "")
    .replace(/đ/g, "d");

export function filterCatalog(query: string): CatalogEntry[] {
  const q = strip(query.trim());
  if (!q) return ELEMENT_CATALOG;
  return ELEMENT_CATALOG.filter((e) =>
    strip(e.label).includes(q) || e.keywords.includes(q));
}
