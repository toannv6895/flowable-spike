package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportDatasetResolver;
import com.example.spike.report.application.ReportSpiRegistry;
import com.example.spike.report.domain.ReportDefinitionValidator;

/** Team B close: secondary HEADER joins LINES per invoice
 *  (joinField/masterField), zero LINES keeps the header, and a
 *  line whose invoice has no header never inherits another
 *  invoice's seller. Oracle total 28.490.000 unchanged. */
class ReportTeamBCloseMasterDetailTest {

    private static final ActorContext ACTOR = new ActorContext(
            "tenant-a", "user-a", Set.of("access-design"),
            ActorContext.Source.UI);

    private static RecordTypeDefinition type(String key,
            String... fields) {
        List<com.example.spike.recordmodel.api.FieldDef> defs =
                new ArrayList<>();
        for (String field : fields) {
            defs.add(ReportTestSupport.field(field,
                    field.equals("thanh_tien") ? "decimal" : "text",
                    false));
        }
        return new RecordTypeDefinition("tenant-a", key, 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                defs, List.of("access-design"), "DRAFT", "hash",
                Map.of());
    }

    /** Lines returned verbatim; header query honours EQ so_hd. */
    private static RecordStore store(List<Map<String, Object>> lines,
            List<Map<String, Object>> headers,
            List<RecordQuery> headerQueries) {
        return (RecordStore) Proxy.newProxyInstance(
                ReportTeamBCloseMasterDetailTest.class.getClassLoader(),
                new Class<?>[] {RecordStore.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "definition" -> Optional.of(
                            "invoice_header".equals(args[1])
                                    ? type("invoice_header", "so_hd",
                                            "seller")
                                    : type("lines", "so_hd",
                                            "ten_hang", "thanh_tien"));
                    case "query" -> {
                        String sourceKey = (String) args[1];
                        RecordQuery query = (RecordQuery) args[2];
                        List<Map<String, Object>> source =
                                "invoice_header".equals(sourceKey)
                                        ? headers : lines;
                        if ("invoice_header".equals(sourceKey)) {
                            headerQueries.add(query);
                            if (query.filter() instanceof
                                    RecordQuery.FilterNode.Comparison c) {
                                source = source.stream().filter(row ->
                                        String.valueOf(row.get(c.field()))
                                                .equals(String.valueOf(
                                                        c.value())))
                                        .toList();
                            }
                        }
                        List<RecordView> views = source.stream()
                                .limit(query.limit())
                                .map(ReportTestSupport::view).toList();
                        yield new RecordPage(views, null,
                                source.size());
                    }
                    case "toString" -> "fake-join-store";
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
    }

    private static ReportDatasetResolver resolver(
            List<Map<String, Object>> lines,
            List<Map<String, Object>> headers,
            List<RecordQuery> headerQueries) {
        return new ReportDatasetResolver(
                store(lines, headers, headerQueries),
                ReportTestSupport.gate(Set.of("so_hd", "ten_hang",
                        "thanh_tien", "seller"), Set.of(), null));
    }

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> definition(boolean withJoin,
            boolean withFilter) {
        Map<String, Object> secondary = new LinkedHashMap<>();
        secondary.put("name", "header");
        secondary.put("sourceType", "RECORD_TYPE");
        secondary.put("sourceKey", "invoice_header");
        if (withJoin) {
            secondary.put("joinField", "so_hd");
            secondary.put("masterField", "so_hd");
        }
        secondary.put("fields", List.of(
                Map.of("key", "so_hd", "label", "Số hoá đơn",
                        "type", "STRING"),
                Map.of("key", "seller", "label", "Người bán",
                        "type", "STRING")));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "lines");
        dataset.put("maxRows", 10000);
        dataset.put("fields", List.of(
                Map.of("key", "so_hd", "label", "Số hoá đơn",
                        "type", "STRING"),
                Map.of("key", "ten_hang", "label", "Tên hàng",
                        "type", "STRING"),
                Map.of("key", "thanh_tien", "label", "Thành tiền",
                        "type", "MONEY")));
        dataset.put("secondaryDatasets", List.of(secondary));
        if (withFilter) {
            dataset.put("filters", List.of(Map.of(
                    "field", "so_hd", "parameter", "so_hd",
                    "operator", "EQ")));
        }
        Map<String, Object> seller = new LinkedHashMap<>();
        seller.put("key", "seller"); seller.put("type", "FIELD");
        seller.put("x", mm(0)); seller.put("y", mm(0));
        seller.put("width", mm(186)); seller.put("height", mm(8));
        seller.put("expression", Map.of("kind", "FIELD",
                "ref", "header__seller"));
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
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "teamb-close-masterdetail");
        def.put("name", "TEAMB-CLOSE");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", dataset);
        if (withFilter) {
            def.put("parameters", List.of(Map.of(
                    "key", "so_hd", "label", "Số hoá đơn",
                    "type", "STRING", "required", true)));
        }
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(10), "elements", List.of(seller)),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(32), "elements", List.of(tableEl)),
                Map.of("key", "summary", "type", "SUMMARY",
                        "height", mm(12), "elements", List.of(words))));
        return def;
    }

    private static Map<String, Object> line(String invoice, String name,
            long amount) {
        return Map.of("so_hd", invoice, "ten_hang", name,
                "thanh_tien", BigDecimal.valueOf(amount));
    }

    private static final List<Map<String, Object>> HEADERS = List.of(
            Map.of("so_hd", "HD-1", "seller", "CÔNG TY MỘT"),
            Map.of("so_hd", "HD-2", "seller", "CÔNG TY HAI"));

    @Test
    void joinBindsEachLineToItsOwnInvoiceHeader() {
        List<RecordQuery> queries = new ArrayList<>();
        var resolver = resolver(List.of(
                line("HD-2", "Máy in", 8_500_000),
                line("HD-1", "Máy tính", 9_000_000),
                line("HD-9", "Hàng lạ", 100_000)), HEADERS, queries);
        var result = resolver.resolve(ACTOR, definition(true, false),
                Map.of(), Operation.EXPORT, 10000, false, List.of(),
                false);
        assertEquals(3, result.rows().size());
        assertEquals("CÔNG TY HAI",
                result.rows().get(0).get("header__seller"));
        assertEquals("CÔNG TY MỘT",
                result.rows().get(1).get("header__seller"));
        // No header for HD-9: null, never HD-1's seller.
        assertNull(result.rows().get(2).get("header__seller"));
        // One EQ query per distinct invoice, not first-row reads.
        assertEquals(3, queries.size());
        assertTrue(queries.stream().allMatch(q -> q.filter()
                instanceof RecordQuery.FilterNode.Comparison c
                && c.field().equals("so_hd")
                && c.op() == RecordQuery.FilterOp.EQ), queries.toString());
    }

    @Test
    void zeroLinesKeepsScopedHeaderAndRealTotalZero()
            throws Exception {
        new ReportSpiRegistry();
        List<RecordQuery> queries = new ArrayList<>();
        var resolver = resolver(List.of(), HEADERS, queries);
        Map<String, Object> def = definition(true, true);
        var result = resolver.resolve(ACTOR, def,
                Map.of("so_hd", "HD-2"), Operation.EXPORT, 10000,
                false, List.of(), false);
        assertEquals(0, result.totalCount());
        assertEquals(1, result.rows().size());
        assertEquals(Boolean.TRUE,
                result.rows().get(0).get("__headerOnly"));
        assertEquals("CÔNG TY HAI",
                result.rows().get(0).get("header__seller"));
        // Rendered document still shows the header, total reads 0.
        byte[] html = new JasperReportRenderer().render(def,
                result.rows(), Map.of("so_hd", "HD-2"),
                JasperReportRenderer.Format.HTML, true);
        String text = new String(html, StandardCharsets.UTF_8);
        assertTrue(text.contains("CÔNG TY HAI"), text);
        assertTrue(text.contains("Không đồng")
                || text.contains("không đồng"), text);
        // Pageless carries the same header-only row.
        var page = resolver.resolvePage(ACTOR, def,
                Map.of("so_hd", "HD-2"), List.of(),
                new ReportDatasetResolver.PageRequest(
                        null, 100, null, List.of(), null, null, true));
        assertEquals(0, page.totalCount());
        assertEquals("CÔNG TY HAI",
                page.rows().get(0).get("header__seller"));
    }

    @Test
    void zeroLinesWithoutScopeNeverGuessesAnotherInvoice() {
        var resolver = resolver(List.of(), HEADERS, new ArrayList<>());
        var result = resolver.resolve(ACTOR, definition(true, false),
                Map.of(), Operation.EXPORT, 10000, false, List.of(),
                false);
        assertEquals(1, result.rows().size());
        assertNull(result.rows().get(0).get("header__seller"));
    }

    @Test
    void validatorRejectsHalfJoinAndUnknownJoinFields() {
        var validator = new ReportDefinitionValidator();
        assertTrue(validator.validate(definition(true, false)).stream()
                .noneMatch(e -> e.code().contains("SECONDARY")));
        @SuppressWarnings("unchecked")
        Map<String, Object> half = definition(true, false);
        @SuppressWarnings("unchecked")
        Map<String, Object> halfDataset =
                (Map<String, Object>) half.get("dataset");
        @SuppressWarnings("unchecked")
        Map<String, Object> halfSecondary = new LinkedHashMap<>(
                ((List<Map<String, Object>>) halfDataset
                        .get("secondaryDatasets")).get(0));
        halfSecondary.remove("masterField");
        halfDataset.put("secondaryDatasets", List.of(halfSecondary));
        assertTrue(validator.validate(half).stream().anyMatch(
                e -> e.code().contains("SECONDARY")));
        @SuppressWarnings("unchecked")
        Map<String, Object> unknown = definition(true, false);
        @SuppressWarnings("unchecked")
        Map<String, Object> unknownDataset =
                (Map<String, Object>) unknown.get("dataset");
        @SuppressWarnings("unchecked")
        Map<String, Object> unknownSecondary = new LinkedHashMap<>(
                ((List<Map<String, Object>>) unknownDataset
                        .get("secondaryDatasets")).get(0));
        unknownSecondary.put("masterField", "khong_co");
        unknownDataset.put("secondaryDatasets",
                List.of(unknownSecondary));
        assertTrue(validator.validate(unknown).stream().anyMatch(
                e -> e.code().contains("SECONDARY")));
    }

    @Test
    void customFormatOutsidePresetsValidatesButFenceHolds() {
        var validator = new ReportDefinitionValidator();
        @SuppressWarnings("unchecked")
        Map<String, Object> def = definition(true, false);
        @SuppressWarnings("unchecked")
        var bands = (List<Map<String, Object>>) def.get("bands");
        @SuppressWarnings("unchecked")
        var detail = (Map<String, Object>) bands.get(1);
        @SuppressWarnings("unchecked")
        var tableEl = ((List<Map<String, Object>>) detail
                .get("elements")).get(0);
        @SuppressWarnings("unchecked")
        var table = (Map<String, Object>) tableEl.get("table");
        @SuppressWarnings("unchecked")
        var columns = (List<Map<String, Object>>) table
                .get("columns");
        columns.get(1).put("format", "#,##0.00\" \u0111\"");
        assertTrue(validator.validate(def).stream()
                .noneMatch(e -> e.code().equals("REPORT_FORMAT")),
                validator.validate(def).toString());
        columns.get(1).put("format", "#,##0;DROP");
        assertTrue(validator.validate(def).stream()
                .anyMatch(e -> e.code().equals("REPORT_FORMAT")));
        columns.get(1).put("format", "yyyy\"evil");
        assertTrue(validator.validate(def).stream()
                .anyMatch(e -> e.code().equals("REPORT_FORMAT")));
    }
}
