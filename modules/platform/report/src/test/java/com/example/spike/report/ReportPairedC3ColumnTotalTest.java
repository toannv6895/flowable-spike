package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportSpiRegistry;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportTableSemantics;

/**
 * PAIRED28-C3 seeded regression (VAT invoice, designer-built
 * shape): the Thành tiền column is a computed expression
 * (so_luong x don_gia) parked on the borrowed system field key
 * rowVersion, and its footer total was authored as the legacy
 * SUM(FIELD rowVersion). The footer must print 25.900.000 (the
 * column values), never 5 (rowVersion 1 x 5 rows). Amount-words
 * binds the aggregate expression with factor 1.1 and must read
 * the 28.490.000 payable total in words.
 */
class ReportPairedC3ColumnTotalTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> lineAmount() {
        return Map.of("kind", "BINARY", "operator", "MULTIPLY",
                "args", List.of(fld("so_luong"), fld("don_gia")));
    }

    private static Map<String, Object> col(String key, String label,
            double width, Map<String, Object> expression,
            Map<String, Object> extra) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(width));
        column.put("expression", expression);
        column.putAll(extra);
        return column;
    }

    private static Map<String, Object> definition() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "paired28-c3-vat-invoice");
        def.put("name", "PAIRED28-C3-VAT-INVOICE");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "PAIRED28_DS_C3_LINES",
                "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "ten_hang", "label", "Tên hàng",
                                "type", "STRING"),
                        Map.of("key", "so_luong", "label", "Số lượng",
                                "type", "NUMBER"),
                        Map.of("key", "don_gia", "label", "Đơn giá",
                                "type", "NUMBER"),
                        Map.of("key", "rowVersion",
                                "label", "rowVersion",
                                "type", "NUMBER"))));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("engine", "NATIVE");
        table.put("columns", List.of(
                col("ten_hang", "Tên hàng", 76, fld("ten_hang"),
                        Map.of()),
                col("so_luong", "Số lượng", 25, fld("so_luong"),
                        Map.of("align", "RIGHT",
                                "format", "#,##0.##")),
                col("don_gia", "Đơn giá", 35, fld("don_gia"),
                        Map.of("align", "RIGHT",
                                "format", "#,##0.##")),
                col("rowVersion", "Thành tiền", 50, lineAmount(),
                        Map.of("align", "RIGHT",
                                "format", "#,##0",
                                // Legacy designer shape (F2 seed).
                                "footerExpression", Map.of(
                                        "kind", "FUNCTION",
                                        "function", "SUM",
                                        "args", List.of(
                                                fld("rowVersion")))))));
        table.put("footerLabel", Map.of("text", "Tổng cộng",
                "colSpan", 3));
        Map<String, Object> tableElement = new LinkedHashMap<>();
        tableElement.put("key", "table1");
        tableElement.put("type", "TABLE");
        tableElement.put("x", mm(0));
        tableElement.put("y", mm(0));
        tableElement.put("width", mm(186));
        tableElement.put("height", mm(30));
        tableElement.put("table", table);

        Map<String, Object> words = new LinkedHashMap<>();
        words.put("key", "amountWords");
        words.put("type", "SPI");
        words.put("x", mm(0));
        words.put("y", mm(0));
        words.put("width", mm(186));
        words.put("height", mm(8));
        words.put("spi", Map.of("key", "amount-words-vi",
                "version", 1,
                "properties", Map.of(
                        "field", "rowVersion",
                        "expression", Map.of("kind", "FUNCTION",
                                "function", "SUM",
                                "args", List.of(lineAmount())),
                        "factor", 1.1,
                        "suffix", " đồng")));
        def.put("bands", List.of(
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(32),
                        "elements", List.of(tableElement)),
                Map.of("key", "summary", "type", "SUMMARY",
                        "height", mm(12),
                        "elements", List.of(words))));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(
                row("Máy tính", 2, 4_500_000),
                row("Máy in", 1, 8_500_000),
                row("Mực in", 3, 1_200_000),
                row("Giấy A4", 2, 1_500_000),
                row("Cáp mạng", 1, 1_800_000));
    }

    private static Map<String, Object> row(String name, long qty,
            long price) {
        return Map.of("ten_hang", name,
                "so_luong", BigDecimal.valueOf(qty),
                "don_gia", BigDecimal.valueOf(price),
                "rowVersion", BigDecimal.ONE);
    }

    @Test
    void legacyFooterSumsComputedColumnNotRawField()
            throws Exception {
        new ReportSpiRegistry();
        byte[] html = new JasperReportRenderer().render(
                definition(), rows(), Map.of(),
                JasperReportRenderer.Format.HTML, true);
        String text = new String(html, StandardCharsets.UTF_8);
        assertTrue(text.contains("25.900.000"),
                "footer total must be 25.900.000: " + text);
        assertTrue(text.contains(
                "Hai mươi tám triệu bốn trăm chín mươi nghìn đồng"),
                "amount-words must read 28.490.000: " + text);
    }

    @Test
    void normalizeRewritesLegacyArgumentWithoutMutating() {
        Map<String, Object> def = definition();
        Map<String, Object> normalized =
                ReportTableSemantics.normalizeColumnTotals(def);
        assertTrue(normalized.toString().contains("MULTIPLY"));
        assertFalse(def.toString().contains(
                "footerExpression={kind=FUNCTION, function=SUM, "
                        + "args=[{kind=BINARY"),
                "authored definition stays untouched");
    }

    @Test
    void validatorAcceptsBoundAggregateAndRejectsBadFactor() {
        var validator = new ReportDefinitionValidator();
        var ok = validator.validate(definition());
        assertTrue(ok.stream().noneMatch(e -> e.path() != null
                && e.path().contains("spi.properties")),
                ok.toString());
        Map<String, Object> bad = definition();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) bad.get("bands");
        @SuppressWarnings("unchecked")
        Map<String, Object> words = ((List<Map<String, Object>>)
                bands.get(1).get("elements")).get(0);
        words.put("spi", Map.of("key", "amount-words-vi",
                "version", 1,
                "properties", Map.of("field", "rowVersion",
                        "factor", 0)));
        var errors = validator.validate(bad);
        assertTrue(errors.stream().anyMatch(e -> e.path() != null
                && e.path().contains("spi.properties.factor")),
                errors.toString());
    }

    @Test
    void spiExpansionRefusesNonAllowlistedExpression() {
        ReportSpiRegistry registry = new ReportSpiRegistry();
        Map<String, Object> def = definition();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) def.get("bands");
        @SuppressWarnings("unchecked")
        Map<String, Object> words = ((List<Map<String, Object>>)
                bands.get(1).get("elements")).get(0);
        words.put("spi", Map.of("key", "amount-words-vi",
                "version", 1,
                "properties", Map.of("field", "rowVersion",
                        "expression", Map.of("kind", "FUNCTION",
                                "function", "AMOUNT_WORDS_VI",
                                "args", List.of(fld("don_gia"))))));
        assertThrows(IllegalArgumentException.class,
                () -> registry.expand(def, null));
    }
}
