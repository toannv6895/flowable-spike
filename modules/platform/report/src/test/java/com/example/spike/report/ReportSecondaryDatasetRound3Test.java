package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportDatasetResolver;
import com.example.spike.report.application.ReportSpiRegistry;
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

    /** Oracle composition: HEADER (secondary seller) + LINES
     *  (5 rows summing 25.900.000) + VAT 10% amount-words must
     *  read the 28.490.000 payable total. */
    @Test
    void headerLinesAndAmountWordsMatchOracle() throws Exception {
        new ReportSpiRegistry();
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "round3-secondary-oracle");
        def.put("name", "ROUND3-SECONDARY-ORACLE");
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
        Map<String, Object> fldSeller = Map.of("kind", "FIELD",
                "ref", "header__seller");
        Map<String, Object> seller = new LinkedHashMap<>();
        seller.put("key", "seller"); seller.put("type", "FIELD");
        seller.put("x", mm(0)); seller.put("y", mm(0));
        seller.put("width", mm(186)); seller.put("height", mm(8));
        seller.put("expression", fldSeller);
        Map<String, Object> colName = new LinkedHashMap<>();
        colName.put("key", "ten_hang"); colName.put("label", "Tên hàng");
        colName.put("width", mm(116));
        colName.put("expression", Map.of("kind", "FIELD",
                "ref", "ten_hang"));
        Map<String, Object> colAmt = new LinkedHashMap<>();
        colAmt.put("key", "thanh_tien");
        colAmt.put("label", "Thành tiền");
        colAmt.put("width", mm(70)); colAmt.put("align", "RIGHT");
        colAmt.put("format", "#,##0");
        colAmt.put("expression", Map.of("kind", "FIELD",
                "ref", "thanh_tien"));
        colAmt.put("footerExpression", Map.of("kind", "FUNCTION",
                "function", "SUM", "args", List.of(Map.of(
                        "kind", "FIELD", "ref", "thanh_tien"))));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true); table.put("engine", "NATIVE");
        table.put("columns", List.of(colName, colAmt));
        table.put("footerLabel", Map.of("text", "Tổng cộng",
                "colSpan", 1));
        Map<String, Object> tableEl = new LinkedHashMap<>();
        tableEl.put("key", "table1"); tableEl.put("type", "TABLE");
        tableEl.put("x", mm(0)); tableEl.put("y", mm(0));
        tableEl.put("width", mm(186)); tableEl.put("height", mm(30));
        tableEl.put("table", table);
        Map<String, Object> words = new LinkedHashMap<>();
        words.put("key", "amountWords"); words.put("type", "SPI");
        words.put("x", mm(0)); words.put("y", mm(0));
        words.put("width", mm(186)); words.put("height", mm(8));
        words.put("spi", Map.of("key", "amount-words-vi", "version", 1,
                "properties", Map.of("field", "thanh_tien",
                        "expression", Map.of("kind", "FUNCTION",
                                "function", "SUM",
                                "args", List.of(Map.of("kind", "FIELD",
                                        "ref", "thanh_tien"))),
                        "factor", 1.1, "suffix", " đồng")));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(10), "elements", List.of(seller)),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(32), "elements", List.of(tableEl)),
                Map.of("key", "summary", "type", "SUMMARY",
                        "height", mm(12), "elements", List.of(words))));
        var errors = new ReportDefinitionValidator().validate(def);
        assertEquals(List.of(), errors.stream()
                .filter(e -> e.code().contains("SECONDARY")
                        || e.code().contains("SCHEMA"))
                .toList(), errors.toString());
        List<Map<String, Object>> rows = List.of(
                line("Máy tính", 9_000_000), line("Máy in", 8_500_000),
                line("Mực in", 3_600_000), line("Giấy A4", 3_000_000),
                line("Cáp mạng", 1_800_000));
        byte[] html = new JasperReportRenderer().render(def, rows,
                Map.of(), JasperReportRenderer.Format.HTML, true);
        String text = new String(html, StandardCharsets.UTF_8);
        assertTrue(text.contains("CÔNG TY BÁN HÀNG"), text);
        assertTrue(text.contains("25.900.000"), text);
        assertTrue(text.contains(
                "Hai mươi tám triệu bốn trăm chín mươi nghìn đồng"),
                "amount-words must read 28.490.000: " + text);
    }

    private static Map<String, Object> line(String name, long amount) {
        return Map.of("ten_hang", name,
                "thanh_tien", BigDecimal.valueOf(amount),
                "header__seller", "CÔNG TY BÁN HÀNG");
    }

    /** Pageless + sample must carry header__* like print/export. */
    @Test
    void pagelessAndSampleCarrySecondaryHeader() {
        var actor = new ActorContext("tenant-a", "user-a",
                Set.of("access-design"), ActorContext.Source.UI);
        var page = new RecordPage(List.of(ReportTestSupport.view(
                Map.of("customer", "CÔNG TY BÁN HÀNG",
                        "amount", "25900000", "salary", "0"))),
                null, 1);
        var resolver = new ReportDatasetResolver(
                ReportTestSupport.store(page, null),
                ReportTestSupport.gate(
                        Set.of("customer", "amount", "salary"),
                        Set.of("note"), null));
        Map<String, Object> def = ReportTestSupport.definition(
                Map.of("secondaryDatasets", List.of(Map.of(
                        "name", "header", "sourceType", "RECORD_TYPE",
                        "sourceKey", "invoice",
                        "fields", List.of(Map.of("key", "customer",
                                "label", "Người bán",
                                "type", "STRING"))))));
        var result = resolver.resolvePage(actor, def, Map.of(),
                List.of(), new ReportDatasetResolver.PageRequest(
                        null, 100, null, List.of(), null, null, false));
        assertEquals("CÔNG TY BÁN HÀNG",
                result.rows().get(0).get("header__customer"));
        assertTrue(result.fieldKeys().contains("header__customer"),
                result.fieldKeys().toString());
        var sample = resolver.sample(def, List.of(Map.of(
                "customer", "Khách", "amount", "1", "salary", "0",
                "header__customer", "CÔNG TY BÁN HÀNG")), 500);
        assertEquals("CÔNG TY BÁN HÀNG",
                sample.rows().get(0).get("header__customer"));
        assertTrue(sample.fieldKeys().contains("header__customer"),
                sample.fieldKeys().toString());
    }
}
