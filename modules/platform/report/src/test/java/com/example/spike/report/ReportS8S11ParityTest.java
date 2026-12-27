package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportDatasetResolver;
import com.example.spike.report.domain.ReportDatasetOrder;
import com.example.spike.report.domain.ReportDefinitionValidator;

import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/** S8-S11 pairwise evidence (QA4-01/05/06, QA1 P0):
 *  deterministic sort, crosstab domain order, orphan/header
 *  suppress/summary keep across FLATTEN x NATIVE x headerMode. */
class ReportS8S11ParityTest {

    private final ActorContext actor = new ActorContext(
            "tenant-a", "user-a", Set.of("access-design"),
            ActorContext.Source.UI);
    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    // ---------- S8 resolver deterministic sort ----------

    private static FieldDef indexed(String name, String type,
                                    boolean sensitive) {
        return new FieldDef(name, type, FieldKind.SCALAR, false,
                false, true, false, false, null, null, null, null,
                null, null, null, null, Map.of(), null, false,
                sensitive, null, null);
    }

    private static RecordTypeDefinition typeWithCode(
            boolean codeSensitive) {
        return new RecordTypeDefinition("tenant-a", "invoice", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(indexed("customer", "text", false),
                        indexed("itemCode", "text", codeSensitive),
                        indexed("amount", "decimal", false),
                        indexed("salary", "decimal", true),
                        indexed("note", "text", false)),
                List.of("access-design"), "DRAFT", "hash", Map.of());
    }

    private ReportDatasetResolver resolver(
            boolean codeSensitive,
            AtomicReference<RecordQuery> captured) {
        return new ReportDatasetResolver(
                ReportTestSupport.store(
                        Optional.of(typeWithCode(codeSensitive)),
                        new RecordPage(List.of(), null, 0), captured),
                ReportTestSupport.gate(
                        Set.of("customer", "itemCode", "amount"),
                        Set.of("note"), null));
    }

    private static Map<String, Object> sortDef(
            List<Map<String, Object>> sort) {
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("fields", List.of(
                Map.of("key", "customer", "label", "Khách",
                        "type", "STRING"),
                Map.of("key", "itemCode", "label", "Mã",
                        "type", "STRING"),
                Map.of("key", "amount", "label", "Tiền",
                        "type", "MONEY")));
        if (sort != null) {
            dataset.put("sort", sort);
        }
        return ReportTestSupport.definition(dataset);
    }

    private static List<String> sortFields(RecordQuery query) {
        return query.sort().stream()
                .map(k -> k.field() + (k.ascending() ? " ASC" : " DESC"))
                .toList();
    }

    @Test
    void noDeclaredSortDefaultsToCodeThenCreatedAt() {
        var captured = new AtomicReference<RecordQuery>();
        resolver(false, captured).resolve(actor, sortDef(null),
                Map.of(), Operation.READ, 500, true);
        assertEquals(List.of("itemCode ASC", "createdAt ASC"),
                sortFields(captured.get()));
    }

    @Test
    void declaredSortGainsCodeAndCreatedAtTieBreakers() {
        var captured = new AtomicReference<RecordQuery>();
        resolver(false, captured).resolve(actor,
                sortDef(List.of(Map.of("field", "amount",
                        "direction", "DESC"))),
                Map.of(), Operation.READ, 500, true);
        assertEquals(List.of("amount DESC", "itemCode ASC",
                "createdAt ASC"), sortFields(captured.get()));
    }

    @Test
    void maskedCodeFieldNeverOrdersRows() {
        var captured = new AtomicReference<RecordQuery>();
        resolver(true, captured).resolve(actor, sortDef(null),
                Map.of(), Operation.READ, 500, true);
        assertEquals(List.of("createdAt ASC"),
                sortFields(captured.get()));
    }

    @Test
    void pagelessRuntimeSortGainsTieBreakerWithinCap() {
        var captured = new AtomicReference<RecordQuery>();
        resolver(false, captured).resolvePage(actor, sortDef(null),
                Map.of(), List.of(),
                new ReportDatasetResolver.PageRequest(
                        null, 50, null, List.of(),
                        "customer", "ASC", false));
        assertEquals(List.of("customer ASC", "itemCode ASC",
                "createdAt ASC"), sortFields(captured.get()));
        assertTrue(captured.get().sort().size() <= 3);
    }

    @Test
    void codeLikeVocabulary() {
        for (String name : List.of("itemCode", "sku", "maHang",
                "soChungTu", "businessKey", "lineNo", "code", "ma")) {
            assertTrue(ReportDatasetOrder.isCodeLike(name), name);
        }
        for (String name : List.of("customer", "amount", "mango",
                "note", "summary")) {
            assertFalse(ReportDatasetOrder.isCodeLike(name), name);
        }
    }

    // ---------- render fixtures ----------

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> el(String key, String type,
            double x, double y, double w, double h) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key);
        e.put("type", type);
        e.put("x", mm(x));
        e.put("y", mm(y));
        e.put("width", mm(w));
        e.put("height", mm(h));
        return e;
    }

    private static Map<String, Object> band(String key, String type,
            double h, List<Map<String, Object>> elements) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("key", key);
        b.put("type", type);
        b.put("height", mm(h));
        b.put("elements", elements);
        return b;
    }

    private static Map<String, Object> base(String key) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", key);
        def.put("name", key);
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sale", "maxRows", 100000,
                "fields", List.of(
                        Map.of("key", "customer", "label", "Khách",
                                "type", "STRING"),
                        Map.of("key", "itemCode", "label", "Mã",
                                "type", "STRING"),
                        Map.of("key", "bucket", "label", "Nhóm tuổi",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Tiền",
                                "type", "MONEY"))));
        return def;
    }

    private static List<String> pageTexts(JasperPrint print, int i) {
        List<String> out = new ArrayList<>();
        collect(print.getPages().get(i).getElements(), out);
        return out;
    }

    private static void collect(
            List<? extends net.sf.jasperreports.engine
                    .JRPrintElement> elements,
            List<String> out) {
        for (var element : elements) {
            if (element instanceof JRPrintText text) {
                out.add(text.getFullText());
            } else if (element instanceof JRPrintFrame frame) {
                collect(frame.getElements(), out);
            }
        }
    }

    private static String allText(JasperPrint print) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < print.getPages().size(); i++) {
            pageTexts(print, i).forEach(t -> sb.append(t).append('\n'));
        }
        return sb.toString();
    }

    // ---------- S8 crosstab domain order ----------

    private Map<String, Object> crosstabDef(List<String> columnOrder) {
        Map<String, Object> def = base("s8-crosstab");
        Map<String, Object> ct = el("ct", "CROSSTAB", 0, 0, 186, 60);
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("rowField", "customer");
        spec.put("columnField", "bucket");
        spec.put("measureField", "amount");
        spec.put("aggregation", "SUM");
        spec.put("format", "#,##0");
        spec.put("showTotals", true);
        if (columnOrder != null) {
            spec.put("columnOrder", columnOrder);
        }
        ct.put("crosstab", spec);
        Map<String, Object> detail = el("d", "FIELD", 0, 0, 60, 6);
        detail.put("expression",
                Map.of("kind", "FIELD", "ref", "customer"));
        def.put("bands", List.of(
                band("detail", "DETAIL", 6, List.of(detail)),
                band("summary", "SUMMARY", 64, List.of(ct))));
        return def;
    }

    private static List<Map<String, Object>> bucketRows() {
        // First-seen order is deliberately shuffled.
        return List.of(
                Map.of("customer", "A", "bucket", ">90",
                        "itemCode", "SKU-3",
                        "amount", new BigDecimal(30)),
                Map.of("customer", "A", "bucket", "0-30",
                        "itemCode", "SKU-1",
                        "amount", new BigDecimal(10)),
                Map.of("customer", "A", "bucket", "61-90",
                        "itemCode", "SKU-2",
                        "amount", new BigDecimal(20)),
                Map.of("customer", "A", "bucket", "31-60",
                        "itemCode", "SKU-4",
                        "amount", new BigDecimal(40)));
    }

    @Test
    void crosstabAuthoredColumnOrderWinsUnlistedLast()
            throws Exception {
        Map<String, Object> def = crosstabDef(
                List.of("0-30", "31-60", "61-90"));
        assertEquals(List.of(), validator.validate(def),
                () -> validator.validate(def).toString());
        String text = allText(renderer.fill(def, bucketRows(),
                Map.of()));
        int i0 = text.indexOf("0-30");
        int i1 = text.indexOf("31-60");
        int i2 = text.indexOf("61-90");
        int i3 = text.indexOf(">90");
        assertTrue(i0 >= 0 && i0 < i1 && i1 < i2 && i2 < i3,
                "authored order, unlisted >90 last, none lost:\n"
                        + text);
    }

    @Test
    void crosstabDefaultBucketOrderIsAscendingNotFirstSeen()
            throws Exception {
        String text = allText(renderer.fill(crosstabDef(null),
                bucketRows(), Map.of()));
        assertTrue(text.indexOf("0-30") < text.indexOf("31-60")
                && text.indexOf("31-60") < text.indexOf("61-90"),
                text);
    }

    @Test
    void validatorRejectsDuplicateAndOversizeOrderLists() {
        assertFalse(validator.validate(crosstabDef(
                List.of("0-30", "0-30"))).isEmpty());
        List<String> big = new ArrayList<>();
        for (int i = 0; i < 65; i++) {
            big.add("b" + i);
        }
        assertFalse(validator.validate(crosstabDef(big)).isEmpty());
    }

    // ---------- S9 orphan / header suppress / summary keep ----------

    private Map<String, Object> tableDef(String engine,
            String headerMode, boolean grouped) {
        Map<String, Object> def = base("s9-" + engine + headerMode);
        if (grouped) {
            def.put("groups", List.of(Map.of(
                    "key", "byCustomer", "field", "customer",
                    "displayMode", "MASTER_DETAIL",
                    "pageBreakPolicy", "CONTINUOUS",
                    "repeatHeader", false)));
            @SuppressWarnings("unchecked")
            Map<String, Object> dataset = new LinkedHashMap<>(
                    (Map<String, Object>) def.get("dataset"));
            dataset.put("sort", List.of(Map.of(
                    "field", "customer", "direction", "ASC")));
            def.put("dataset", dataset);
        }
        Map<String, Object> amountCol = new LinkedHashMap<>();
        amountCol.put("key", "amount");
        amountCol.put("label", "HDRAMT");
        amountCol.put("width", mm(46));
        amountCol.put("align", "RIGHT");
        amountCol.put("format", "#,##0");
        amountCol.put("expression",
                Map.of("kind", "FIELD", "ref", "amount"));
        amountCol.put("footerExpression", Map.of(
                "kind", "FUNCTION", "function", "SUM",
                "args", List.of(Map.of("kind", "FIELD",
                        "ref", "amount"))));
        if (grouped) {
            amountCol.put("groupFooterExpression", Map.of(
                    "kind", "FUNCTION", "function", "SUM",
                    "args", List.of(Map.of("kind", "FIELD",
                            "ref", "amount"))));
        }
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("engine", engine);
        table.put("headerMode", headerMode);
        table.put("repeatHeader", "REPEAT".equals(headerMode));
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "GRANDTOTAL",
                "colSpan", 2, "align", "RIGHT"));
        if (grouped) {
            table.put("groupFooterLabel", Map.of("text", "SUBTOTAL",
                    "colSpan", 2, "align", "RIGHT"));
        }
        table.put("columns", List.of(
                Map.of("key", "itemCode", "label", "HDRCODE",
                        "width", mm(60), "expression",
                        Map.of("kind", "FIELD", "ref", "itemCode")),
                Map.of("key", "customer", "label", "HDRCUST",
                        "width", mm(80), "expression",
                        Map.of("kind", "FIELD", "ref", "customer")),
                amountCol));
        Map<String, Object> tableEl = el("tbl", "TABLE", 0, 0, 186, 6);
        tableEl.put("table", table);
        List<Map<String, Object>> bands = new ArrayList<>();
        Map<String, Object> title = el("t", "TEXT", 0, 0, 186, 8);
        title.put("text", "TITLEX");
        bands.add(band("title", "TITLE", 10, List.of(title)));
        if (grouped) {
            Map<String, Object> gh = el("gh", "TEXT", 0, 0, 186, 7);
            gh.put("text", "GROUPHDR {{customer}}");
            Map<String, Object> ghBand = band("ghb", "GROUP_HEADER",
                    8, List.of(gh));
            ghBand.put("groupKey", "byCustomer");
            bands.add(ghBand);
        }
        bands.add(band("detail", "DETAIL", 6, List.of(tableEl)));
        if (grouped) {
            Map<String, Object> note = el("gn", "TEXT", 0, 0, 186, 6);
            note.put("text", "GROUPNOTE");
            Map<String, Object> gfBand = band("gfb", "GROUP_FOOTER",
                    7, List.of(note));
            gfBand.put("groupKey", "byCustomer");
            bands.add(gfBand);
        }
        Map<String, Object> summary = el("sx", "TEXT", 0, 0, 186, 8);
        summary.put("text", "SUMMARYX");
        bands.add(band("summary", "SUMMARY", 10, List.of(summary)));
        def.put("bands", bands);
        return def;
    }

    private static List<Map<String, Object>> manyRows(int groups,
            int perGroup) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int g = 0; g < groups; g++) {
            for (int i = 0; i < perGroup; i++) {
                rows.add(Map.of(
                        "customer", "Cust-" + g,
                        "itemCode", String.format("SKU-%03d-%03d", g, i),
                        "bucket", "0-30",
                        "amount", new BigDecimal(1000)));
            }
        }
        return rows;
    }

    /** Pairwise: engine x headerMode x grouped. Invariants:
     *  no page ends with a lone group header, no summary-only
     *  page repeats the column header, grand total present. */
    @Test
    void pairwiseOrphanAndHeaderSuppress() throws Exception {
        int combos = 0;
        for (String engine : List.of("FLATTEN", "NATIVE")) {
            for (String mode : List.of("REPEAT", "FIRST", "NONE")) {
                for (boolean grouped : List.of(false, true)) {
                    combos++;
                    Map<String, Object> def = tableDef(engine, mode,
                            grouped);
                    var issues = validator.validate(def);
                    assertEquals(List.of(), issues,
                            engine + "/" + mode + "/" + grouped
                                    + " " + issues);
                    JasperPrint print = renderer.fill(def,
                            manyRows(grouped ? 6 : 1, 25), Map.of());
                    String all = allText(print);
                    assertTrue(all.contains("GRANDTOTAL"),
                            engine + "/" + mode + "/" + grouped);
                    for (int p = 0; p < print.getPages().size(); p++) {
                        List<String> texts = pageTexts(print, p);
                        boolean hasDetail = texts.stream().anyMatch(
                                t -> t.startsWith("SKU-"));
                        boolean hasHeader = texts.contains("HDRCODE");
                        boolean summaryOnly = !hasDetail
                                && (texts.contains("SUMMARYX")
                                        || texts.contains(
                                                "GRANDTOTAL"));
                        if (summaryOnly && "REPEAT".equals(mode)) {
                            assertFalse(hasHeader,
                                    engine + " summary-only page "
                                            + (p + 1)
                                            + " repeats header: "
                                            + texts);
                        }
                        if (grouped) {
                            long groupHeaders = texts.stream()
                                    .filter(t -> t.startsWith(
                                            "GROUPHDR")).count();
                            if (groupHeaders > 0) {
                                assertTrue(hasDetail,
                                        engine + "/" + mode
                                                + " group header "
                                                + "orphan page "
                                                + (p + 1) + ": "
                                                + texts);
                            }
                        }
                    }
                }
            }
        }
        assertEquals(12, combos);
    }
}
