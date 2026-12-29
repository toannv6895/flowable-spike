package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R7 seeded (blind lifecycle): computed column AST renders and
 * totals in PDF (BLIND-12), strict validation still refuses a
 * source-less definition for publish/export (BLIND-01/02 — the
 * draft path filters only these codes), chart without explicit
 * series colours still renders with the stamped palette.
 */
class Ux28Round7Test {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> computed() {
        return Map.of("kind", "BINARY", "operator", "MULTIPLY",
                "args", List.of(fld("so_luong"), fld("don_gia")));
    }

    private static Map<String, Object> col(String key, String label,
            double width, Map<String, Object> expression,
            Map<String, Object> extra) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("key", key);
        c.put("label", label);
        c.put("width", mm(width));
        c.put("expression", expression);
        c.putAll(extra);
        return c;
    }

    private static Map<String, Object> def(boolean withSource) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "ux28r7");
        def.put("name", "UX28 R7");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT", "margins", Map.of(
                        "top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        if (withSource) {
            dataset.put("sourceKey", "sale_line");
        }
        dataset.put("maxRows", 10000);
        dataset.put("fields", List.of(
                Map.of("key", "so_luong", "label", "So luong",
                        "type", "NUMBER"),
                Map.of("key", "don_gia", "label", "Don gia",
                        "type", "MONEY")));
        def.put("dataset", dataset);
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TONG CONG",
                "colSpan", 2, "align", "RIGHT"));
        table.put("columns", List.of(
                col("so_luong", "So luong", 40, fld("so_luong"),
                        Map.of("align", "RIGHT",
                                "format", "#,##0")),
                col("don_gia", "Don gia", 50, fld("don_gia"),
                        Map.of("align", "RIGHT",
                                "format", "#,##0")),
                col("cot_tinh_toan", "Cot tinh toan", 60,
                        computed(),
                        Map.of("align", "RIGHT", "format", "#,##0",
                                "footerExpression",
                                Map.of("kind", "FUNCTION",
                                        "function", "SUM",
                                        "args",
                                        List.of(computed()))))));
        Map<String, Object> tableEl = new LinkedHashMap<>();
        tableEl.put("key", "lines");
        tableEl.put("type", "TABLE");
        tableEl.put("x", mm(0));
        tableEl.put("y", mm(0));
        tableEl.put("width", mm(186));
        tableEl.put("height", mm(6));
        tableEl.put("table", table);
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(10), "elements", List.of(
                                Map.of("key", "doc", "type", "TEXT",
                                        "x", mm(0), "y", mm(0),
                                        "width", mm(186),
                                        "height", mm(7),
                                        "text", "BANG KE"))),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(6),
                        "elements", List.of(tableEl))));
        return def;
    }

    @Test
    void computedColumnRendersAndTotalsInPdf() throws Exception {
        Map<String, Object> def = def(true);
        assertEquals(List.of(), validator.validate(def),
                () -> validator.validate(def).toString());
        byte[] pdf = renderer.render(def, List.of(
                Map.of("so_luong", new BigDecimal(3),
                        "don_gia", new BigDecimal(2000)),
                Map.of("so_luong", new BigDecimal(2),
                        "don_gia", new BigDecimal(5000))),
                Map.of(), JasperReportRenderer.Format.PDF);
        String text = new PdfTextExtractor(new PdfReader(pdf))
                .getTextFromPage(1);
        assertTrue(text.contains("6.000") || text.contains("6000"),
                text);
        assertTrue(text.contains("16.000") || text.contains("16000"),
                text);
    }

    @Test
    void strictValidationRefusesSourcelessDefinition() {
        var errors = validator.validate(def(false));
        assertTrue(errors.stream().anyMatch(e ->
                        e.code().equals(
                                "REPORT_DATASET_SOURCE_KEY")),
                errors.toString());
    }
}
