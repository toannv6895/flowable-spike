import { describe, expect, it } from "vitest";
import { validateLocal } from "./designerModel";
import {
  ELEMENT_TYPES, mm, type ElementType, type GroupDisplayMode,
  type ReportDefinition, type ReportElement,
} from "./reportTypes";

/** Matrix fixture (test data, not UI text): item-name grouping in
 * both display modes with all 25 element types + watermark, bold
 * company header with logo, parameter, calculated field and group
 * subtotal. The screenshot harness uses the same definition. */

const el = (
  key: string, type: ElementType,
  x: number, y: number, width: number, height: number,
  extra: Partial<ReportElement> = {},
): ReportElement => ({
  key, type, x: mm(x), y: mm(y), width: mm(width), height: mm(height),
  ...extra,
});
const field = (ref: string) => ({ kind: "FIELD" as const, ref });
const sum = (ref: string) => ({
  kind: "FUNCTION" as const, function: "SUM", args: [field(ref)],
});

function groupItemNameFixture(
  displayMode: GroupDisplayMode = "MERGE_ROWS",
): ReportDefinition {
  return {
    schemaVersion: 1,
    layout: { version: 2, mode: "FLOW" },
    key: "gom-ten-hang",
    name: "Gom theo Tên hàng",
    locale: "vi-VN",
    page: {
      size: "A4", orientation: "PORTRAIT",
      margins: { top: mm(12), right: mm(12), bottom: mm(12),
        left: mm(12) },
      watermark: "BẢN MẪU",
    },
    dataset: {
      sourceType: "RECORD_TYPE", sourceKey: "invoice_line",
      maxRows: 10000,
      fields: [
        { key: "company", label: "Công ty", type: "STRING" },
        { key: "logo", label: "Logo", type: "IMAGE_REF" },
        { key: "itemName", label: "Tên hàng", type: "STRING" },
        { key: "unit", label: "ĐVT", type: "STRING" },
        { key: "qty", label: "Số lượng", type: "NUMBER",
          format: "#,##0.##" },
        { key: "price", label: "Đơn giá", type: "MONEY",
          format: "#,##0" },
        { key: "amount", label: "Thành tiền", type: "MONEY",
          format: "#,##0" },
        { key: "note", label: "Ghi chú", type: "STRING" },
        { key: "customer", label: "Khách hàng", type: "STRING" },
        { key: "region", label: "Khu vực", type: "STRING" },
        { key: "lat", label: "Vĩ độ", type: "NUMBER" },
        { key: "lng", label: "Kinh độ", type: "NUMBER" },
        { key: "code", label: "Mã chứng từ", type: "STRING" },
        { key: "secret", label: "Giá vốn nội bộ", type: "MONEY",
          sensitive: true },
        { key: "approved", label: "Đã duyệt", type: "BOOLEAN" },
        { key: "docDate", label: "Ngày chứng từ", type: "DATE",
          format: "dd/MM/yyyy" },
        { key: "signer", label: "Người ký", type: "STRING" },
      ],
      sort: [{ field: "itemName", direction: "ASC" },
        { field: "docDate", direction: "ASC" }],
    },
    parameters: [
      { key: "fromDate", label: "Từ ngày", type: "DATE",
        required: false, defaultValue: "2026-12-01" },
      { key: "customerParam", label: "Khách hàng", type: "STRING",
        required: false, defaultValue: "Tất cả" },
    ],
    groups: [{
      key: "gItem", field: "itemName", label: "Tên hàng",
      repeatHeader: true, pageBreakPolicy: "CONTINUOUS",
      displayMode,
      ...(displayMode === "MERGE_ROWS"
        ? { mergeColumnKeys: ["itemName"] } : {}),
    }],
    variables: [
      { key: "groupQty", calculation: "SUM", resetScope: "GROUP",
        resetGroup: "gItem", evaluationTime: "NOW",
        expression: field("qty") },
      { key: "grandAmount", calculation: "SUM", resetScope: "REPORT",
        evaluationTime: "REPORT", expression: field("amount") },
    ],
    styles: [
      { key: "companyBold", fontSizePt: 16, bold: true,
        color: "#0e7490" },
      { key: "titleBold", fontSizePt: 14, bold: true },
    ],
    bands: [
      { key: "title", type: "TITLE", height: mm(52), elements: [
        el("logo", "IMAGE", 0, 0, 34, 20,
          { expression: field("logo") }),
        el("company", "TEXT", 38, 0, 148, 9, {
          text: "CÔNG TY TNHH VẬT LIỆU XÂY DỰNG TOÀN PHÁT",
          styleKey: "companyBold" }),
        el("docTitle", "TEXT", 38, 10, 148, 8, {
          text: "BẢNG KÊ GOM THEO TÊN HÀNG", styleKey: "titleBold" }),
        el("intro", "RICH_TEXT", 0, 22, 110, 12, {
          text: "<b>Kỳ báo cáo</b> theo tham số, <i>cộng nhóm</i> "
            + "trước ghi chú." }),
        el("paramFrom", "FIELD", 114, 22, 72, 6, {
          expression: { kind: "PARAMETER", ref: "fromDate" } }),
        el("link", "HYPERLINK", 114, 29, 72, 6, {
          text: "Xem chứng từ gốc",
          hyperlink: { url: "https://example.com/chung-tu" } }),
        el("toc", "TOC", 0, 35, 110, 16, {
          toc: { maxLevel: 2, entries: [
            { label: "Tổng quan", level: 1 },
            { label: "Chi tiết theo tên hàng", level: 1 },
            { label: "Cộng và ghi chú", level: 2 },
          ] } }),
      ] },
      { key: "pageHeader", type: "PAGE_HEADER", height: mm(10),
        elements: [
          el("phText", "TEXT", 0, 1, 120, 6,
            { text: "Gom theo Tên hàng" }),
          el("phDate", "DATE_TIME", 124, 1, 62, 6,
            { expression: field("docDate"),
              format: "dd/MM/yyyy" }),
        ] },
      ...(displayMode === "MASTER_DETAIL" ? [
        { key: "groupHeader", type: "GROUP_HEADER" as const,
          groupKey: "gItem", height: mm(10), elements: [
            el("ghLabel", "TEXT", 0, 1, 30, 6,
              { text: "Tên hàng:" }),
            el("ghValue", "FIELD", 32, 1, 154, 6,
              { expression: field("itemName") }),
          ] },
      ] : []),
      { key: "detail", type: "DETAIL", height: mm(56), elements: [
        el("lines", "TABLE", 0, 0, 186, 50, {
          table: {
            repeatHeader: true, headerMode: "REPEAT",
            footerMode: "SUMMARY",
            footerLabel: { text: "Tổng cộng", colSpan: 2 },
            groupFooterLabel: { text: "Cộng", colSpan: 2 },
            rowNumber: { enabled: true, scope: "REPORT",
              label: "STT", widthMm: 12 },
            style: { borderPreset: "GRID", zebra: false },
            columns: [
              { key: "itemName", label: "Tên hàng", width: mm(58),
                expression: field("itemName") },
              { key: "unit", label: "ĐVT", width: mm(20),
                align: "CENTER", expression: field("unit") },
              { key: "qty", label: "Số lượng", width: mm(24),
                align: "RIGHT", format: "#,##0.##",
                expression: field("qty"),
                groupFooterExpression: sum("qty"),
                footerExpression: sum("qty") },
              { key: "price", label: "Đơn giá", width: mm(38),
                align: "RIGHT", format: "#,##0",
                expression: field("price") },
              { key: "amount", label: "Thành tiền", width: mm(46),
                align: "RIGHT", format: "#,##0",
                expression: field("amount"),
                groupFooterExpression: sum("amount"),
                footerExpression: sum("amount") },
            ],
          },
        }),
      ] },
      { key: "groupFooter", type: "GROUP_FOOTER", groupKey: "gItem",
        height: mm(16), elements: [
          el("gfQty", "FIELD", 110, 0, 34, 6, {
            expression: { kind: "VARIABLE", ref: "groupQty" },
            format: "#,##0.##" }),
          el("gfNote", "TEXT", 0, 7, 186, 6,
            { text: "Ghi chú: {{note}}" }),
        ] },
      { key: "summary", type: "SUMMARY", height: mm(206), elements: [
        el("chart", "CHART", 0, 0, 92, 52, {
          chart: { chartType: "COLUMN",
            categoryExpression: field("itemName"),
            valueExpression: field("amount"),
            title: "Thành tiền theo tên hàng" } }),
        el("spark", "SPARKLINE", 96, 0, 90, 18, {
          sparkline: { categoryExpression: field("itemName"),
            valueExpression: field("qty") } }),
        el("gauge", "GAUGE", 96, 20, 90, 30, {
          expression: field("qty"),
          gauge: { min: 0, max: 100, label: "Số lượng" } }),
        el("matrix", "MATRIX", 0, 54, 92, 42, {
          matrix: { rowField: "region", colField: "unit",
            valueExpression: field("amount"), aggregation: "SUM" } }),
        el("crosstab", "CROSSTAB", 96, 54, 90, 42, {
          crosstab: { rowField: "region", columnField: "unit",
            measureField: "amount", aggregation: "SUM",
            showTotals: true, format: "#,##0" } }),
        el("map", "MAP", 0, 98, 92, 42, {
          map: { regionField: "region", valueField: "amount",
            aggregation: "SUM" } }),
        el("barcode", "BARCODE", 96, 98, 56, 20, {
          expression: field("code"),
          barcode: { symbology: "CODE128", showText: true } }),
        el("qr", "QR_CODE", 156, 98, 30, 30, {
          expression: field("code"),
          barcode: { symbology: "QR", showText: false } }),
        el("container", "CONTAINER", 0, 142, 92, 24, {
          container: { children: [
            el("cText", "TEXT", 2, 2, 86, 6,
              { text: "Thông tin nội bộ" }),
            el("cSecret", "FIELD", 2, 10, 86, 6,
              { expression: field("secret") }),
          ] } }),
        el("subreport", "SUBREPORT", 96, 142, 90, 24, {
          subreport: { reportKey: "chi-tiet-phu", parameters: [
            { key: "fromDate",
              expression: { kind: "PARAMETER", ref: "fromDate" } },
          ] } }),
        el("approved", "CHECKBOX", 0, 168, 60, 7, {
          expression: field("approved"),
          checkbox: { label: "Đã duyệt" } }),
        el("calc", "FIELD", 64, 168, 56, 7, {
          expression: { kind: "BINARY", operator: "DIVIDE",
            args: [field("amount"), field("qty")] },
          format: "#,##0" }),
        el("shape", "SHAPE", 124, 168, 28, 12,
          { shapeKind: "ROUNDED_RECTANGLE" }),
        el("signature", "SIGNATURE", 96, 182, 90, 14, {
          text: "Người lập bảng", expression: field("signer") }),
        el("line", "LINE", 0, 182, 92, 2,
          { direction: "HORIZONTAL" }),
        el("pageBreak", "PAGE_BREAK", 0, 188, 92, 4),
        el("amountWords", "SPI", 0, 196, 186, 8, {
          spi: { key: "amount-words-vi", version: 1,
            properties: { field: "amount", suffix: "đồng" } } }),
      ] },
      { key: "noData", type: "NO_DATA", height: mm(10), elements: [
        el("noDataText", "TEXT", 0, 1, 186, 6,
          { text: "Không có dữ liệu trong kỳ" }),
      ] },
      { key: "pageFooter", type: "PAGE_FOOTER", height: mm(10),
        elements: [
          el("pfText", "TEXT", 0, 1, 90, 6,
            { text: "Gom theo Tên hàng" }),
          el("pfTime", "DATE_TIME", 94, 1, 52, 6,
            { format: "dd/MM/yyyy HH:mm" }),
          el("pfPage", "PAGE_NUMBER", 150, 1, 36, 6,
            { pageNumber: { mode: "CURRENT_TOTAL" } }),
        ] },
    ],
  };
}

describe("group item-name matrix fixture", () => {
  it.each(["MERGE_ROWS", "MASTER_DETAIL"] as const)(
    "%s covers all 25 elements + watermark, no local errors",
    (mode) => {
      const def = groupItemNameFixture(mode);
      const types = new Set<string>();
      const walk = (elements: typeof def.bands[number]["elements"]) => {
        for (const element of elements) {
          types.add(element.type);
          walk(element.container?.children ?? []);
        }
      };
      def.bands.forEach((band) => walk(band.elements));
      expect([...types].sort()).toEqual([...ELEMENT_TYPES].sort());
      expect(def.page.watermark).toBeTruthy();
      expect(def.groups?.[0].displayMode).toBe(mode);
      if (mode === "MERGE_ROWS") {
        expect(def.groups?.[0].mergeColumnKeys).toEqual(["itemName"]);
      } else {
        expect(def.groups?.[0].mergeColumnKeys).toBeUndefined();
      }
      const errors = validateLocal(def)
        .filter((issue) => issue.severity === "error");
      expect(errors).toEqual([]);
    });
});
