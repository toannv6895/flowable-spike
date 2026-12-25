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
  FIELD: "Trường dữ liệu",
  TABLE: "Bảng",
  LINE: "Đường kẻ",
  SHAPE: "Khung",
  IMAGE: "Hình ảnh",
  CHART: "Biểu đồ",
  BARCODE: "Mã vạch",
  QR_CODE: "Mã QR",
  SIGNATURE: "Chữ ký",
  PAGE_NUMBER: "Số trang",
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
