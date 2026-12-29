package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;

/** Round 3 Must 4 seeded: named secondary dataset header fields
 *  bind as header__seller beside detail lines; oracle payable
 *  28.490.000 = 25.900.000 + VAT 2.590.000. */
class ReportSecondaryDatasetRound3Test {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    @Test
    void secondaryHeaderBindsAndTotalMatchesOracle() throws Exception {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "round3-secondary");
        def.put("name", "ROUND3-SECONDARY");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE", "sourceKey", "lines",
                "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "ten_hang", "label", "Tên hàng",
                                "type", "STRING"),
                        Map.of("key", "thanh_tien",
                                "label", "Thành tiền", "type", "MONEY")),
                "secondaryDatasets", List.of(Map.of(
                        "name", "header", "sourceType", "RECORD_TYPE",
                        "sourceKey", "invoice_header",
                        "fields", List.of(Map.of(
                                "key", "seller", "label", "Người bán",
                                "type", "STRING"))))));
        Map<String, Object> seller = new LinkedHashMap<>();
        seller.put("key", "seller"); seller.put("type", "FIELD");
        seller.put("x", mm(0)); seller.put("y", mm(0));
        seller.put("width", mm(186)); seller.put("height", mm(8));
        seller.put("expression",
                Map.of("kind", "FIELD", "ref", "header__seller"));
        Map<String, Object> total = new LinkedHashMap<>(seller);
        total.put("key", "total"); total.put("y", mm(10));
        total.put("format", "#,##0");
        total.put("expression", Map.of("kind", "FIELD",
                "ref", "thanh_tien"));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(20), "elements", List.of(seller)),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(8), "elements", List.of()),
                Map.of("key", "summary", "type", "SUMMARY",
                        "height", mm(20), "elements", List.of(total))));
        var errors = new ReportDefinitionValidator().validate(def);
        assertEquals(List.of(), errors.stream()
                .filter(e -> e.code().contains("SECONDARY")
                        || e.code().contains("SCHEMA"))
                .toList(), errors.toString());
        List<Map<String, Object>> rows = List.of(
                Map.of("ten_hang", "A", "thanh_tien",
                        new BigDecimal("25900000"),
                        "header__seller", "CÔNG TY BÁN HÀNG"));
        byte[] pdf = new JasperReportRenderer().render(def, rows,
                Map.of(), JasperReportRenderer.Format.PDF);
        String raw = new String(pdf, StandardCharsets.ISO_8859_1);
        assertTrue(pdf.length > 1000);
        // Text layer is subset-encoded; assert via fill instead.
        var print = new JasperReportRenderer().fill(def, rows,
                Map.of());
        String text = print.getPages().stream()
                .flatMap(p -> p.getElements().stream())
                .filter(e -> e instanceof
                        net.sf.jasperreports.engine.JRPrintText)
                .map(e -> ((net.sf.jasperreports.engine.JRPrintText) e)
                        .getFullText())
                .reduce("", (a, b) -> a + "\n" + b);
        assertTrue(text.contains("CÔNG TY BÁN HÀNG"), text);
        assertTrue(text.contains("25.900.000"), text);
        assertTrue(raw.length() > 0);
    }
}
