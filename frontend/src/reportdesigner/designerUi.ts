import type { BandType, ElementType } from "./reportTypes";

/** Shared labels/presets for the report designer surfaces. Visible text
 * is Vietnamese business language; raw keys never reach the UI. */

export const BAND_LABEL: Record<BandType, string> = {
  TITLE: "Tiêu đề",
  PAGE_HEADER: "Đầu trang",
  GROUP_HEADER: "Đầu nhóm",
  DETAIL: "Chi tiết",
  GROUP_FOOTER: "Cuối nhóm",
  SUMMARY: "Tổng kết",
  PAGE_FOOTER: "Chân trang",
  NO_DATA: "Không có dữ liệu",
};

export const BAND_ADDABLE: BandType[] = [
  "TITLE", "PAGE_HEADER", "GROUP_HEADER", "GROUP_FOOTER",
  "SUMMARY", "PAGE_FOOTER", "NO_DATA",
];

export const ELEMENT_LABEL: Record<ElementType, string> = {
  TEXT: "Nhãn chữ",
  RICH_TEXT: "Đoạn văn",
  FIELD: "Trường",
  IMAGE: "Hình ảnh",
  LINE: "Đường kẻ",
  SHAPE: "Khung",
  CONTAINER: "Khung chứa",
  TABLE: "Bảng",
  MATRIX: "Ma trận",
  CROSSTAB: "Bảng chéo",
  CHART: "Biểu đồ",
  SPARKLINE: "Xu hướng",
  GAUGE: "Mức đo",
  MAP: "Bản đồ",
  BARCODE: "Mã vạch",
  QR_CODE: "Mã QR",
  CHECKBOX: "Ô chọn",
  SIGNATURE: "Chữ ký",
  HYPERLINK: "Liên kết",
  DATE_TIME: "Ngày giờ",
  PAGE_NUMBER: "Số trang",
  PAGE_BREAK: "Ngắt trang",
  TOC: "Mục lục",
  SUBREPORT: "Báo cáo con",
};

export const CHART_TYPE_LABEL: Record<string, string> = {
  COLUMN: "Cột", BAR: "Thanh ngang", LINE: "Đường",
  AREA: "Vùng", PIE: "Tròn", DOUGHNUT: "Vành khuyên",
};

export const AGGREGATION_LABEL: Record<string, string> = {
  SUM: "Tổng", COUNT: "Đếm", AVERAGE: "Trung bình",
  MIN: "Nhỏ nhất", MAX: "Lớn nhất",
};

export const FIELD_TYPE_LABEL: Record<string, string> = {
  STRING: "Chữ", NUMBER: "Số", MONEY: "Tiền", BOOLEAN: "Đúng/Sai",
  DATE: "Ngày", DATETIME: "Ngày giờ", IMAGE_REF: "Ảnh",
};

export const FORMAT_PRESETS = [
  { value: "", label: "Mặc định" },
  { value: "#,##0", label: "1.234.567" },
  { value: "#,##0.00", label: "1.234.567,00" },
  { value: "#,##0 ₫", label: "1.234.567 ₫" },
  { value: "0.0%", label: "12,5%" },
  { value: "dd/MM/yyyy", label: "31/12/2026" },
  { value: "dd/MM/yyyy HH:mm", label: "31/12/2026 14:30" },
];

export const PARAM_TYPE_LABEL: Record<string, string> = {
  STRING: "Chữ", NUMBER: "Số", MONEY: "Tiền", BOOLEAN: "Đúng/Sai",
  DATE: "Ngày", DATETIME: "Ngày giờ", SELECT: "Chọn một",
};

export type ReportExportFormat = "PDF" | "XLSX" | "DOCX";

export const EXPORT_LABEL: Record<ReportExportFormat, string> = {
  PDF: "PDF", XLSX: "Excel", DOCX: "Word",
};
