package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.recordstore.api.RecordQuery;
import com.example.spike.recordstore.api.RecordStore;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportDatasetResolver;
import com.example.spike.report.application.ReportRenderService;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

/**
 * Pageless server row feed: cursor tung trang (khong tai toan
 * tap), cung EXPORT/masking nhu export, loc/sap xep/tim nhanh
 * server chong oracle truong bi che, tong footer toan tap da
 * loc, audit, doi chieu cung dataset voi PDF/XLSX.
 */
class ReportPagelessFeedTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static FieldDef field(String name, String typeRef,
                                  boolean sensitive, boolean indexed,
                                  boolean searchable) {
        return new FieldDef(name, typeRef, FieldKind.SCALAR, false,
                false, indexed, searchable, indexed, null, null,
                null, null, null, null, null, null, Map.of(), null,
                false, sensitive, null, null);
    }

    private static RecordTypeDefinition invoiceType() {
        return new RecordTypeDefinition("tenant-a", "invoice", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(field("customer", "text", false, false, true),
                        field("amount", "decimal", false, true,
                                false),
                        field("salary", "decimal", true, true,
                                false),
                        field("note", "text", false, false, false)),
                List.of("access-design"), "DRAFT", "hash", Map.of());
    }

    private static List<RecordView> data() {
        List<RecordView> rows = new ArrayList<>();
        String[] customers = {"Khách A", "Khách B", "Khách C",
                "Đối tác D", "Khách E"};
        for (int i = 0; i < customers.length; i++) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("customer", customers[i]);
            data.put("amount", String.valueOf((i + 1) * 1000));
            data.put("salary", "777000");
            data.put("note", "ghi chu " + i);
            rows.add(new RecordView(
                    UUID.fromString("00000000-0000-0000-0000-"
                            + String.format("%012d", i + 1)),
                    "tenant-a", "invoice", 1, null, null,
                    "HD-" + (i + 1), null, "APPROVED", data, 1,
                    Instant.now(), "user-a", Instant.now(), "user-a",
                    null));
        }
        return rows;
    }

    /** Fake store: ap filter/sort/cursor that tren du lieu trong. */
    private static RecordStore store(List<RecordView> rows,
                                     List<RecordQuery> captured,
                                     long totalOverride) {
        return (RecordStore) Proxy.newProxyInstance(
                ReportPagelessFeedTest.class.getClassLoader(),
                new Class<?>[] {RecordStore.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "definition" -> Optional.of(invoiceType());
                    case "myOperations" -> List.of("EXPORT");
                    case "query" -> {
                        RecordQuery query = (RecordQuery) args[2];
                        captured.add(query);
                        List<RecordView> filtered = rows.stream()
                                .filter(view -> matches(
                                        query.filter(), view))
                                .toList();
                        List<RecordView> sorted =
                                new ArrayList<>(filtered);
                        if (query.sort() != null) {
                            for (int i = query.sort().size() - 1;
                                    i >= 0; i--) {
                                RecordQuery.SortKey key =
                                        query.sort().get(i);
                                Comparator<RecordView> cmp =
                                        Comparator.comparing(
                                                view -> sortValue(
                                                        view,
                                                        key.field()),
                                                Comparator
                                                        .nullsLast(
                                                                Comparator
                                                                        .naturalOrder()));
                                sorted.sort(key.ascending() ? cmp
                                        : cmp.reversed());
                            }
                        }
                        int offset = query.cursor() == null ? 0
                                : Integer.parseInt(query.cursor()
                                        .substring(4));
                        int limit = Math.min(query.limit(), 200);
                        int end = Math.min(sorted.size(),
                                offset + limit);
                        List<RecordView> items = offset >= sorted
                                .size() ? List.of()
                                : sorted.subList(offset, end);
                        String next = end < sorted.size()
                                ? "off:" + end : null;
                        long total = totalOverride >= 0
                                ? totalOverride : filtered.size();
                        yield new RecordPage(items, next, total);
                    }
                    case "toString" -> "fake-pageless-store";
                    default -> throw new UnsupportedOperationException(
                            method.getName());
                });
    }

    private static String sortValue(RecordView view, String field) {
        Object value = switch (field) {
            case "businessKey" -> view.businessKey();
            case "status" -> view.status();
            default -> view.data().get(field);
        };
        if (value == null) {
            return null;
        }
        // So sap theo gia tri so, khong theo chuoi.
        try {
            return String.format("%020.2f",
                    new BigDecimal(String.valueOf(value)));
        } catch (NumberFormatException e) {
            return String.valueOf(value);
        }
    }

    private static boolean matches(RecordQuery.FilterNode node,
                                   RecordView view) {
        if (node == null) {
            return true;
        }
        if (node instanceof RecordQuery.FilterNode.And and) {
            return and.children().stream()
                    .allMatch(child -> matches(child, view));
        }
        if (node instanceof RecordQuery.FilterNode.Or or) {
            return or.children().stream()
                    .anyMatch(child -> matches(child, view));
        }
        RecordQuery.FilterNode.Comparison cmp =
                (RecordQuery.FilterNode.Comparison) node;
        Object raw = switch (cmp.field()) {
            case "businessKey" -> view.businessKey();
            case "status" -> view.status();
            default -> view.data().get(cmp.field());
        };
        if (raw == null) {
            return cmp.op() == RecordQuery.FilterOp.NE;
        }
        String actual = String.valueOf(raw);
        String expected = String.valueOf(cmp.value());
        return switch (cmp.op()) {
            case EQ -> actual.equals(expected);
            case NE -> !actual.equals(expected);
            case CONTAINS -> actual.toLowerCase()
                    .contains(expected.toLowerCase());
            case STARTS_WITH -> actual.startsWith(expected);
            case GT -> new BigDecimal(actual)
                    .compareTo(new BigDecimal(expected)) > 0;
            case GTE -> new BigDecimal(actual)
                    .compareTo(new BigDecimal(expected)) >= 0;
            case LT -> new BigDecimal(actual)
                    .compareTo(new BigDecimal(expected)) < 0;
            case LTE -> new BigDecimal(actual)
                    .compareTo(new BigDecimal(expected)) <= 0;
            default -> throw new UnsupportedOperationException(
                    cmp.op().name());
        };
    }

    private static Map<String, Object> definition() {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "tbl");
        table.put("type", "TABLE");
        table.put("x", mm(0));
        table.put("y", mm(0));
        table.put("width", mm(186));
        table.put("height", mm(6));
        table.put("table", Map.of("columns", List.of(
                Map.of("key", "businessKey", "label", "Mã",
                        "width", mm(30),
                        "expression", fld("businessKey")),
                Map.of("key", "customer", "label", "Khách hàng",
                        "width", mm(56),
                        "expression", fld("customer"),
                        "footerExpression", Map.of("kind",
                                "FUNCTION", "function", "COUNT",
                                "args", List.of(fld("customer")))),
                Map.of("key", "amount", "label", "Số tiền",
                        "width", mm(50), "align", "RIGHT",
                        "format", "#,##0",
                        "expression", fld("amount"),
                        "footerExpression", Map.of("kind",
                                "FUNCTION", "function", "SUM",
                                "args", List.of(fld("amount")))),
                Map.of("key", "salary", "label", "Lương",
                        "width", mm(50), "align", "RIGHT",
                        "expression", fld("salary"),
                        "footerExpression", Map.of("kind",
                                "FUNCTION", "function", "SUM",
                                "args", List.of(fld("salary")))))));
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "hoa-don");
        def.put("name", "Hoá đơn");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation",
                "PORTRAIT", "margins", Map.of("top", mm(12),
                        "right", mm(12), "bottom", mm(12),
                        "left", mm(12))));
        def.put("parameters", List.of(Map.of("key", "minAmount",
                "type", "NUMBER", "filter", Map.of("field",
                        "amount", "op", "GTE"))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "invoice", "maxRows", 10_000,
                "fields", List.of(
                        Map.of("key", "businessKey", "label", "Mã",
                                "type", "STRING"),
                        Map.of("key", "customer",
                                "label", "Khách hàng",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Số tiền",
                                "type", "MONEY"),
                        Map.of("key", "salary", "label", "Lương",
                                "type", "MONEY"))));
        def.put("bands", List.of(Map.of("key", "detail", "type",
                "DETAIL", "height", mm(6), "elements",
                List.of(table))));
        return def;
    }

    private ReportRenderService service(
            List<RecordQuery> captured,
            List<AuditTrail.AuditEvent> events, long totalOverride) {
        AtomicReference<Operation> operation =
                new AtomicReference<>();
        return new ReportRenderService(
                store(data(), captured, totalOverride),
                ReportTestSupport.audit(events),
                ReportTestSupport.gate(
                        Set.of("customer", "amount", "salary",
                                "note"),
                        Set.of(), operation),
                ReportTestSupport.policyStore());
    }

    private static ReportDatasetResolver.PageRequest request(
            String cursor, int pageSize, String search,
            List<ReportDatasetResolver.RuntimeFilter> filters,
            String sortField, String sortDirection,
            boolean includeTotals) {
        return new ReportDatasetResolver.PageRequest(cursor,
                pageSize, search, filters, sortField, sortDirection,
                includeTotals);
    }

    @Test
    void cursorPagesMaskingAndWholeSetTotals() {
        List<RecordQuery> captured = new ArrayList<>();
        List<AuditTrail.AuditEvent> events = new ArrayList<>();
        var service = service(captured, events, -1);

        var first = service.pagelessRows("tenant-a", "user-a",
                Set.of("access-modeling-write"), definition(),
                Map.of(), request(null, 2, null, List.of(), null,
                        null, true)).page();
        assertEquals("real", first.mode());
        assertEquals(5, first.totalCount());
        assertEquals(2, first.rows().size());
        assertEquals("HD-1", first.rows().get(0).get("businessKey"));
        // Truong sensitive bi che du gate cho doc dong nhat.
        assertNull(first.rows().get(0).get("salary"));
        assertTrue(first.maskedFields().contains("salary"));
        assertTrue(first.rows().get(0).get("__rowId") != null);
        // Tong tren toan tap 5 dong, khong chi trang 2 dong.
        assertEquals(new BigDecimal("15000"),
                first.totals().get("amount"));
        assertEquals(5L, first.totals().get("customer"));
        // Tong tren truong bi che: null, khong oracle.
        assertNull(first.totals().get("salary"));
        assertEquals(false, first.totalsTruncated());
        // Moi query deu kep trang <= 200, khong tai toan tap.
        assertTrue(captured.stream()
                .allMatch(q -> q.limit() <= 200));

        var second = service.pagelessRows("tenant-a", "user-a",
                Set.of("access-modeling-write"), definition(),
                Map.of(), request(first.nextCursor(), 2, null,
                        List.of(), null, null, false)).page();
        assertEquals(List.of("HD-3", "HD-4"), second.rows()
                .stream().map(r -> r.get("businessKey")).toList());
        var third = service.pagelessRows("tenant-a", "user-a",
                Set.of("access-modeling-write"), definition(),
                Map.of(), request(second.nextCursor(), 2, null,
                        List.of(), null, null, false)).page();
        assertEquals(1, third.rows().size());
        assertNull(third.nextCursor());
        // Audit: action pageless.rows, SUCCESS, mode real.
        assertTrue(events.stream().anyMatch(e -> e.action()
                .equals("report.pageless.rows")
                && e.outcome().equals("SUCCESS")
                && e.detail().contains("mode=real")));
    }

    @Test
    void readOnlyGrantSeesRealPagelessButNoReadIs403() {
        // QA28-F-3 own-decision 2026-12-28: READ xem du lieu
        // that Pageless (masked), khong can EXPORT.
        List<AuditTrail.AuditEvent> events = new ArrayList<>();
        var service = new ReportRenderService(
                store(data(), new ArrayList<>(), -1),
                ReportTestSupport.audit(events),
                ReportTestSupport.gateAllowing(
                        Set.of(Operation.READ)),
                ReportTestSupport.policyStore());
        var page = service.pagelessRows("tenant-a", "user-a",
                Set.of("access-design"), definition(), Map.of(),
                request(null, 100, null, List.of(), null, null,
                        true)).page();
        assertEquals("real", page.mode());
        assertEquals(5, page.totalCount());
        assertNull(page.rows().get(0).get("salary"));
        // Khong READ: 403 + audit DENIED (FE fallback mau).
        List<AuditTrail.AuditEvent> deniedEvents =
                new ArrayList<>();
        var deniedService = new ReportRenderService(
                store(data(), new ArrayList<>(), -1),
                ReportTestSupport.audit(deniedEvents),
                ReportTestSupport.gateAllowing(Set.of()),
                ReportTestSupport.policyStore());
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> deniedService.pagelessRows("tenant-a",
                        "user-a", Set.of("access-design"),
                        definition(), Map.of(),
                        request(null, 100, null, List.of(), null,
                                null, true)));
        assertEquals(403, refused.status());
        assertTrue(deniedEvents.stream().anyMatch(e -> e.action()
                .equals("report.pageless.rows")
                && e.outcome().equals("DENIED")));
    }

    @Test
    void maskedFieldCannotSortFilterOrSearch() {
        List<RecordQuery> captured = new ArrayList<>();
        var service = service(captured, new ArrayList<>(), -1);
        var sortRefused = assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> service.pagelessRows("tenant-a", "user-a",
                        Set.of(), definition(), Map.of(),
                        request(null, 100, null, List.of(), "salary",
                                "ASC", false)));
        assertEquals(400, sortRefused.status());
        var filterRefused = assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> service.pagelessRows("tenant-a", "user-a",
                        Set.of(), definition(), Map.of(),
                        request(null, 100, null,
                                List.of(new ReportDatasetResolver
                                        .RuntimeFilter("salary",
                                                "GT", "1")),
                                null, null, false)));
        assertEquals(403, filterRefused.status());
        // Tim nhanh chi tren truong chu khong bi che: salary/note
        // khong vao nut OR, customer searchable -> CONTAINS.
        var searched = service.pagelessRows("tenant-a", "user-a",
                Set.of(), definition(), Map.of(),
                request(null, 100, "Khách", List.of(), null, null,
                        true)).page();
        assertEquals(4, searched.totalCount());
        assertEquals(new BigDecimal("11000"),
                searched.totals().get("amount"));
        RecordQuery last = captured.get(captured.size() - 2);
        assertTrue(String.valueOf(last.filter())
                .contains("customer"));
        assertTrue(!String.valueOf(last.filter())
                .contains("salary"));
    }

    @Test
    void parameterFilterRuntimeFilterAndSortCompose() {
        var service = service(new ArrayList<>(), new ArrayList<>(),
                -1);
        var page = service.pagelessRows("tenant-a", "user-a",
                Set.of(), definition(), Map.of("minAmount", 2000),
                request(null, 100, null,
                        List.of(new ReportDatasetResolver
                                .RuntimeFilter("amount", "LTE",
                                        "4000")),
                        "amount", "DESC", true)).page();
        assertEquals(List.of("HD-4", "HD-3", "HD-2"), page.rows()
                .stream().map(r -> r.get("businessKey")).toList());
        assertEquals(new BigDecimal("9000"),
                page.totals().get("amount"));
    }

    /** T2 per-table filter/sort: querying one table resolves
     * its own scoped feed; the report-level page is untouched,
     * totals follow the table filter, masked stays masked. */
    @Test
    void perTableQueryFiltersAndSortsOnlyThatTable() {
        var service = service(new ArrayList<>(), new ArrayList<>(),
                -1);
        Map<String, Object> def = definition();
        @SuppressWarnings("unchecked")
        Map<String, Object> band = (Map<String, Object>)
                ((List<Object>) def.get("bands")).get(0);
        @SuppressWarnings("unchecked")
        Map<String, Object> element = (Map<String, Object>)
                ((List<Object>) band.get("elements")).get(0);
        Map<String, Object> table = new LinkedHashMap<>(
                (Map<String, Object>) element.get("table"));
        table.put("interactive", Map.of(
                "filter", true, "toggleGroups", true,
                "freezeHeader", true, "freezeColumns", 1,
                "sort", List.of(Map.of("field", "amount",
                        "direction", "DESC"))));
        element.put("table", table);

        var result = service.pagelessRows("tenant-a", "user-a",
                Set.of(), def, Map.of(),
                request(null, 100, null, List.of(), null, null,
                        true),
                null,
                Map.of("tbl", new ReportRenderService.TableQuery(
                        "Đối tác", "amount", "DESC")));
        assertEquals(5, result.page().totalCount());
        var tablePage = result.tableRows().get("tbl");
        assertTrue(tablePage != null);
        assertEquals(1, tablePage.totalCount());
        assertEquals("HD-4",
                tablePage.rows().get(0).get("businessKey"));
        assertEquals(new BigDecimal("4000"),
                tablePage.totals().get("amount"));
        assertNull(tablePage.rows().get(0).get("salary"));

        var sorted = service.pagelessRows("tenant-a", "user-a",
                Set.of(), def, Map.of(),
                request(null, 100, null, List.of(), null, null,
                        true),
                null,
                Map.of("tbl", new ReportRenderService.TableQuery(
                        null, "amount", "DESC")));
        assertEquals(List.of("HD-5", "HD-4", "HD-3", "HD-2",
                "HD-1"), sorted.tableRows().get("tbl").rows()
                .stream().map(r -> r.get("businessKey")).toList());
        assertEquals(List.of("HD-1", "HD-2", "HD-3", "HD-4",
                "HD-5"), sorted.page().rows().stream()
                .map(r -> r.get("businessKey")).toList());

        // Invalid authored interactive fails validation closed.
        table.put("interactive", Map.of("freezeColumns", 9));
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> service.pagelessRows("tenant-a", "user-a",
                        Set.of(), def, Map.of(),
                        request(null, 100, null, List.of(), null,
                                null, true)));
        assertEquals(400, refused.status());
    }

    @Test
    void totalsTruncatedBeyondScanCapNotPartial() {
        var service = service(new ArrayList<>(), new ArrayList<>(),
                20_000);
        var page = service.pagelessRows("tenant-a", "user-a",
                Set.of(), definition(), Map.of(),
                request(null, 2, null, List.of(), null, null,
                        true)).page();
        assertEquals(20_000, page.totalCount());
        assertEquals(true, page.totalsTruncated());
        assertNull(page.totals().get("amount"));
        assertEquals(20_000L, page.totals().get("customer"));
    }

    @Test
    void sameDatasetMatchesPdfAndXlsx() throws Exception {
        var service = service(new ArrayList<>(), new ArrayList<>(),
                -1);
        var page = service.pagelessRows("tenant-a", "user-a",
                Set.of(), definition(), Map.of(),
                request(null, 200, null, List.of(), null, null,
                        true)).page();
        List<Object> feedKeys = page.rows().stream()
                .map(r -> r.get("businessKey")).toList();
        assertEquals(List.of("HD-1", "HD-2", "HD-3", "HD-4",
                "HD-5"), feedKeys);

        var pdf = service.render("tenant-a", "user-a", Set.of(),
                definition(), Map.of(),
                JasperReportRenderer.Format.PDF, "export");
        String pdfText;
        try (PdfReader reader = new PdfReader(pdf.bytes())) {
            pdfText = new PdfTextExtractor(reader)
                    .getTextFromPage(1);
        }
        var xlsx = service.render("tenant-a", "user-a", Set.of(),
                definition(), Map.of(),
                JasperReportRenderer.Format.XLSX, "export");
        String xlsxText = unzipText(xlsx.bytes());
        for (Object key : feedKeys) {
            assertTrue(pdfText.contains(String.valueOf(key)),
                    "PDF thieu " + key + ": " + pdfText);
            assertTrue(xlsxText.contains(String.valueOf(key)),
                    "XLSX thieu " + key);
        }
        // Tong footer Pageless = tong tren ban xuat (15.000).
        assertEquals(new BigDecimal("15000"),
                page.totals().get("amount"));
        assertTrue(pdfText.replace(".", "").replace(",", "")
                .contains("15000"), pdfText);
        assertTrue(xlsxText.contains("15000")
                || xlsxText.contains("15.000"), xlsxText);
        // Salary bi che o ca ba duong.
        assertTrue(!pdfText.contains("777"));
        assertTrue(!xlsxText.contains("777000"));
    }

    @Test
    void exportBeyondOneStorePageIsNotSilentlyCut() throws Exception {
        List<RecordView> many = new ArrayList<>();
        for (int i = 1; i <= 250; i++) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("customer", "Khách " + i);
            data.put("amount", "1000");
            data.put("salary", "777000");
            many.add(new RecordView(UUID.randomUUID(), "tenant-a",
                    "invoice", 1, null, null, "HD-" + i, null,
                    "APPROVED", data, 1, Instant.now(), "user-a",
                    Instant.now(), "user-a", null));
        }
        var service = new ReportRenderService(
                store(many, new ArrayList<>(), -1),
                ReportTestSupport.audit(new ArrayList<>()),
                ReportTestSupport.gate(
                        Set.of("customer", "amount", "salary"),
                        Set.of(), new AtomicReference<>()),
                ReportTestSupport.policyStore());
        var xlsx = service.render("tenant-a", "user-a", Set.of(),
                definition(), Map.of(),
                JasperReportRenderer.Format.XLSX, "export");
        assertEquals(250, xlsx.rowCount());
        assertTrue(unzipText(xlsx.bytes()).contains("HD-250"));
    }

    private static String unzipText(byte[] bytes) throws Exception {
        StringBuilder out = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(bytes))) {
            var entry = zip.getNextEntry();
            while (entry != null) {
                if (entry.getName().endsWith(".xml")) {
                    out.append(new String(zip.readAllBytes(),
                            StandardCharsets.UTF_8)).append('\n');
                }
                entry = zip.getNextEntry();
            }
        }
        return out.toString();
    }
}
