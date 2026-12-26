package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;

/**
 * Slice E QA gate (2026-12-26), regression for real Office render
 * defects found by opening exported files in LibreOffice 24.2
 * Calc/Writer (parse-back alone was green):
 *
 * 1. XLSX: sheet pageSetup carries no paperSize/fitToPage and zero
 *    margins, so Calc defaults to Letter and the amount column is
 *    clipped at the right print edge (4 pages instead of A4 fit).
 * 2. DOCX: every table row is w:hRule="exact", so Writer clips
 *    wrapped multi-line cell text vertically when its font metrics
 *    differ from the fill metrics (descenders/second line cut).
 *
 * Oracle: an A4 report must export print setup that a real
 * spreadsheet/word processor honours: A4 + fit-to-width for XLSX,
 * row height atLeast/auto (never exact) for DOCX detail rows.
 */
class ReportQaGateOfficeRender20261226Test {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> definition() {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("key", "itemName");
        item.put("label", "Tên hàng hoá dịch vụ rất dài để kiểm tra"
                + " xuống dòng tiêu đề");
        item.put("width", mm(90));
        item.put("shrinkPriority", 2);
        item.put("expression", fld("itemName"));
        Map<String, Object> amount = new LinkedHashMap<>();
        amount.put("key", "amount");
        amount.put("label", "Thành tiền");
        amount.put("width", mm(60));
        amount.put("align", "RIGHT");
        amount.put("format", "#,##0");
        amount.put("expression", fld("amount"));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("headerMode", "REPEAT");
        table.put("widthMode", "CONTENT");
        table.put("overflowPolicy", "SHRINK_PROPORTIONAL");
        table.put("columns", List.of(item, amount));
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", "lines");
        element.put("type", "TABLE");
        element.put("x", mm(0));
        element.put("y", mm(0));
        element.put("width", mm(186));
        element.put("height", mm(28));
        element.put("table", table);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("key", "detail");
        detail.put("type", "DETAIL");
        detail.put("height", mm(30));
        detail.put("elements", List.of(element));
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("layout", Map.of("version", 2, "mode", "FLOW"));
        def.put("key", "qa-gate-office");
        def.put("name", "QA gate office render");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "qa_invoice_line", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "itemName", "label", "Tên hàng",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Thành tiền",
                                "type", "MONEY", "format", "#,##0"))));
        def.put("bands", List.of(detail));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 14; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("itemName", "Thiết bị công nghiệp chuyên dụng"
                    + " mô tả dài kiểm tra xuống dòng trong ô,"
                    + " bảo hành 24 tháng tại nơi sử dụng " + i);
            row.put("amount", BigDecimal.valueOf(987654321000L + i));
            rows.add(row);
        }
        return rows;
    }

    private static String part(byte[] zip, String suffix)
            throws Exception {
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            var entry = in.getNextEntry();
            while (entry != null) {
                byte[] bytes = in.readAllBytes();
                if (entry.getName().endsWith(suffix)) {
                    return new String(bytes, StandardCharsets.UTF_8);
                }
                entry = in.getNextEntry();
            }
        }
        return "";
    }

    @Test
    void xlsxCarriesA4FitToWidthPrintSetup() throws Exception {
        byte[] xlsx = renderer.render(definition(), rows(), Map.of(),
                JasperReportRenderer.Format.XLSX);
        String sheet = part(xlsx, "worksheets/sheet1.xml");
        assertTrue(sheet.contains("paperSize=\"9\""),
                "XLSX thiếu paperSize A4 (9): Calc/Excel mặc định"
                        + " Letter, cột tiền bị cắt mép phải khi in."
                        + " pageSetup hiện tại: "
                        + sheet.replaceAll("(?s).*?(<pageSetup[^>]*>).*",
                                "$1"));
        assertTrue(sheet.contains("fitToPage=\"1\"")
                        || sheet.contains("fitToWidth=\"1\""),
                "XLSX thiếu fitToPage/fitToWidth: bảng A4 tràn"
                        + " trang khi mở bằng Calc/Excel");
    }

    @Test
    void docxRowsAreNotExactHeight() throws Exception {
        byte[] docx = renderer.render(definition(), rows(), Map.of(),
                JasperReportRenderer.Format.DOCX);
        String document = part(docx, "word/document.xml");
        assertFalse(document.contains("w:hRule=\"exact\""),
                "DOCX còn w:hRule=exact: Writer/Word cắt chữ"
                        + " xuống dòng trong ô khi metric font khác"
                        + " lúc fill; cần atLeast/auto cho dòng bảng");
    }
}
