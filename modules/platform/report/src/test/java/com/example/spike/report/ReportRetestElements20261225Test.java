package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Retest 2026-12-25, element cluster: ugly bindings must be refused
 * at design time with a code, never crash the fill with a raw
 * ClassCastException or silently print the wrong state.
 */
class ReportRetestElements20261225Test {

    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();
    private final JasperReportRenderer renderer = new JasperReportRenderer();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> ref(String kind, String r) {
        return Map.of("kind", kind, "ref", r);
    }

    private static Map<String, Object> lit(Object v) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("kind", "LITERAL");
        e.put("value", v);
        return e;
    }

    private static Map<String, Object> el(String key, String type,
                                          Map<String, Object> extra) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key);
        e.put("type", type);
        e.put("x", mm(0));
        e.put("y", mm(0));
        e.put("width", mm(120));
        e.put("height", mm(40));
        e.putAll(extra);
        return e;
    }

    private static Map<String, Object> field(String key, String type) {
        return Map.of("key", key, "label", key, "type", type);
    }

    private Map<String, Object> defWith(String bandType,
                                        Map<String, Object> element) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "retest-elements");
        def.put("name", "Retest phần tử");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12)),
                "watermark", "BẢN NHÁP"));
        def.put("parameters", List.of());
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sales", "maxRows", 10000,
                "fields", List.of(
                        field("region", "STRING"),
                        field("product", "STRING"),
                        field("amount", "MONEY"),
                        field("approved", "BOOLEAN"),
                        field("lat", "NUMBER"), field("lon", "NUMBER"),
                        field("when", "DATETIME"))));
        def.put("variables", List.of(Map.of("key", "grandTotal",
                "calculation", "SUM", "resetScope", "REPORT",
                "evaluationTime", "REPORT",
                "expression", ref("FIELD", "amount"))));
        List<Map<String, Object>> bands = new ArrayList<>();
        if (!"DETAIL".equals(bandType)) {
            bands.add(Map.of("key", "detail", "type", "DETAIL",
                    "height", mm(7), "elements", List.of(
                            el("d1", "FIELD", Map.of("expression",
                                    ref("FIELD", "region"))))));
        }
        bands.add(Map.of("key", "b1", "type", bandType, "height", mm(80),
                "elements", List.of(element)));
        def.put("bands", bands);
        return def;
    }

    private List<String> codes(Map<String, Object> def) {
        return validator.validate(def).stream().map(e -> e.code()).toList();
    }

    private static List<Map<String, Object>> rows() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("region", "Bắc");
        row.put("product", "SP1");
        row.put("amount", new BigDecimal("-50000"));
        row.put("approved", true);
        row.put("lat", new BigDecimal("21.03"));
        row.put("lon", new BigDecimal("105.85"));
        row.put("when", java.time.LocalDateTime.of(2026, 12, 25, 9, 30));
        return List.of(row);
    }

    @Test
    void numericElementsRejectNonNumericBindings() {
        // Chart value bound to STRING / BOOLEAN crashed the fill.
        for (String badField : List.of("region", "approved", "when")) {
            assertTrue(codes(defWith("SUMMARY", el("c", "CHART",
                    Map.of("chart", Map.of("chartType", "COLUMN",
                            "title", "x",
                            "categoryExpression", ref("FIELD", "region"),
                            "valueExpression",
                            ref("FIELD", badField))))))
                    .contains("REPORT_CHART_PROPS"), badField);
        }
        // Chart category bound to DATETIME crashed the fill.
        assertTrue(codes(defWith("SUMMARY", el("c", "CHART",
                Map.of("chart", Map.of("chartType", "COLUMN", "title", "x",
                        "categoryExpression", ref("FIELD", "when"),
                        "valueExpression", ref("FIELD", "amount"))))))
                .contains("REPORT_CHART_PROPS"));
        assertTrue(codes(defWith("SUMMARY", el("g", "GAUGE",
                Map.of("expression", ref("FIELD", "region"),
                        "gauge", Map.of("min", 0, "max", 100)))))
                .contains("REPORT_GAUGE_PROPS"));
        assertTrue(codes(defWith("SUMMARY", el("s", "SPARKLINE",
                Map.of("sparkline", Map.of(
                        "categoryExpression", ref("FIELD", "product"),
                        "valueExpression", ref("FIELD", "region"))))))
                .contains("REPORT_SPARKLINE_PROPS"));
        assertTrue(codes(defWith("SUMMARY", el("mx", "MATRIX",
                Map.of("matrix", Map.of("rowField", "region",
                        "colField", "product",
                        "valueExpression", ref("FIELD", "region"),
                        "aggregation", "SUM")))))
                .contains("REPORT_MATRIX_PROPS"));
        // COUNT matrix over a string value stays legal.
        assertFalse(codes(defWith("SUMMARY", el("mx", "MATRIX",
                Map.of("matrix", Map.of("rowField", "region",
                        "colField", "product",
                        "valueExpression", ref("FIELD", "region"),
                        "aggregation", "COUNT")))))
                .contains("REPORT_MATRIX_PROPS"));
        // Variable total (SUM of money) is a legal gauge binding.
        assertEquals(List.of(), codes(defWith("SUMMARY", el("g", "GAUGE",
                Map.of("expression", ref("VARIABLE", "grandTotal"),
                        "gauge", Map.of("min", 0, "max", 100))))));
    }

    @Test
    void checkboxDateTimeAndFormatRejectWrongType() {
        assertTrue(codes(defWith("DETAIL", el("cb", "CHECKBOX",
                Map.of("expression", ref("FIELD", "region"),
                        "checkbox", Map.of("label", "Chọn")))))
                .contains("REPORT_CHECKBOX_PROPS"));
        assertEquals(List.of(), codes(defWith("DETAIL", el("cb", "CHECKBOX",
                Map.of("expression", ref("FIELD", "approved"),
                        "checkbox", Map.of("label", "Chọn"))))));
        assertTrue(codes(defWith("DETAIL", el("d", "DATE_TIME",
                Map.of("expression", ref("FIELD", "amount"),
                        "format", "dd/MM/yyyy"))))
                .contains("REPORT_DATE_TIME_PROPS"));
        assertEquals(List.of(), codes(defWith("DETAIL", el("d", "DATE_TIME",
                Map.of("expression", ref("FIELD", "when"),
                        "format", "dd/MM/yyyy")))));
        // Date pattern on money printed blank; number pattern on
        // text was silently ignored.
        assertTrue(codes(defWith("DETAIL", el("f", "FIELD",
                Map.of("expression", ref("FIELD", "amount"),
                        "format", "dd/MM/yyyy"))))
                .contains("REPORT_FORMAT"));
        assertTrue(codes(defWith("DETAIL", el("f", "FIELD",
                Map.of("expression", ref("FIELD", "region"),
                        "format", "#,##0"))))
                .contains("REPORT_FORMAT"));
        assertEquals(List.of(), codes(defWith("DETAIL", el("f", "FIELD",
                Map.of("expression", ref("FIELD", "amount"),
                        "format", "#,##0")))));
    }

    @Test
    void barcodeLiteralMustBeEncodable() {
        // CODE128 is ASCII-only; Vietnamese literal crashed the fill.
        assertTrue(codes(defWith("TITLE", el("b", "BARCODE",
                Map.of("expression", lit("Hoá đơn 001"),
                        "barcode", Map.of("symbology", "CODE128",
                                "showText", true)))))
                .contains("REPORT_BARCODE_PROPS"));
        assertEquals(List.of(), codes(defWith("TITLE", el("b", "BARCODE",
                Map.of("expression", lit("INV-2026-001"),
                        "barcode", Map.of("symbology", "CODE128",
                                "showText", true))))));
        // EAN13 wrong check digit crashed the fill; 12 digits and a
        // correct 13-digit code stay legal. QR keeps Unicode.
        assertTrue(codes(defWith("TITLE", el("b", "BARCODE",
                Map.of("expression", lit("5901234123458"),
                        "barcode", Map.of("symbology", "EAN13",
                                "showText", true)))))
                .contains("REPORT_BARCODE_PROPS"));
        assertEquals(List.of(), codes(defWith("TITLE", el("b", "BARCODE",
                Map.of("expression", lit("5901234123457"),
                        "barcode", Map.of("symbology", "EAN13",
                                "showText", true))))));
        assertEquals(List.of(), codes(defWith("TITLE", el("q", "QR_CODE",
                Map.of("expression", lit("Hoá đơn ✓ ①"))))));
    }

    @Test
    void tocLevelMustNotExceedMaxLevel() {
        assertTrue(codes(defWith("TITLE", el("toc", "TOC",
                Map.of("toc", Map.of("maxLevel", 1, "entries", List.of(
                        Map.of("label", "Mục sâu", "level", 3)))))))
                .contains("REPORT_TOC_ENTRY"));
        assertEquals(List.of(), codes(defWith("TITLE", el("toc", "TOC",
                Map.of("toc", Map.of("maxLevel", 3, "entries", List.of(
                        Map.of("label", "Mục sâu", "level", 3))))))));
    }

    @Test
    void negativeChartStillRendersAllFormats() throws Exception {
        Map<String, Object> def = defWith("SUMMARY", el("c", "CHART",
                Map.of("chart", Map.of("chartType", "COLUMN", "title", "Âm",
                        "categoryExpression", ref("FIELD", "region"),
                        "valueExpression", ref("FIELD", "amount")))));
        assertEquals(List.of(), codes(def));
        for (JasperReportRenderer.Format format
                : JasperReportRenderer.Format.values()) {
            if (format == JasperReportRenderer.Format.CSV) {
                // CSV is a data export: the chart image is not
                // CSV data, the detail row is. Content oracle
                // instead of a byte threshold (BOM + one short
                // row is exactly 10 bytes; empty is BOM only).
                String csv = new String(renderer.render(def, rows(),
                        Map.of(), format),
                        java.nio.charset.StandardCharsets.UTF_8);
                assertTrue(csv.contains("Bắc"), "CSV detail row: " + csv);
                assertTrue(renderer.render(def, List.of(), Map.of(),
                        format).length >= 3, "CSV empty BOM");
                continue;
            }
            int minBytes = format
                    == JasperReportRenderer.Format.TEXT
                    ? 10 : 1_000;
            assertTrue(renderer.render(def, rows(), Map.of(), format).length
                    > minBytes, format.name());
            assertTrue(renderer.render(def, List.of(), Map.of(), format).length
                    > minBytes, format + " empty");
        }
    }

    @Test
    void validateNullIsCodedNotNpe() {
        assertEquals(List.of("REPORT_EMPTY"),
                validator.validate(null).stream().map(e -> e.code()).toList());
    }
}
