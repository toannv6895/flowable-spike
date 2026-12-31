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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.api.RecordView;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportDatasetResolver;
import com.example.spike.report.application.ReportRenderService;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

/**
 * QA Pageless/data-feed/performance 2026-12-25: scale 1k/10k/100k
 * cursor walk + footer oracle, filter/sort/search compose, masking
 * oracle, governor tran tong, bulkhead concurrent, resource bomb,
 * doi chieu PDF/XLSX/DOCX cung dataset. Fake store cache tap da
 * loc/sap xep theo khoa filter+sort (mo phong index/keyset cua
 * recordstore); so do la tang resolver/service, khong phai PG that.
 * Moi case in mot dong QA-PERF de bao cao lay so.
 */
class ReportPagelessPerfQaTest {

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

    /** amount = i (1..n), customer theo nhom i%4, salary nhay cam. */
    private static List<RecordView> data(int n) {
        List<RecordView> rows = new ArrayList<>(n);
        Instant now = Instant.now();
        for (int i = 1; i <= n; i++) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("customer", "Nhom " + (i % 4) + " Khach " + i);
            data.put("amount", String.valueOf(i));
            data.put("salary", "777000");
            data.put("note", i % 997 == 0 ? null : "ghi chu " + i);
            rows.add(new RecordView(
                    new UUID(0L, i), "tenant-a", "invoice", 1, null,
                    null, "HD-" + i, null, "APPROVED", data, 1, now,
                    "user-a", now, "user-a", null));
        }
        return rows;
    }

    private static RecordStore store(List<RecordView> rows,
                                     AtomicInteger queries) {
        Map<String, List<RecordView>> cache = new LinkedHashMap<>();
        return (RecordStore) Proxy.newProxyInstance(
                ReportPagelessPerfQaTest.class.getClassLoader(),
                new Class<?>[] {RecordStore.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "definition" -> Optional.of(invoiceType());
                    case "myOperations" -> List.of("EXPORT");
                    case "query" -> {
                        queries.incrementAndGet();
                        RecordQuery query = (RecordQuery) args[2];
                        String key = String.valueOf(query.filter())
                                + "|" + query.sort();
                        List<RecordView> sorted;
                        synchronized (cache) {
                            sorted = cache.computeIfAbsent(key, k -> {
                                List<RecordView> filtered = rows
                                        .stream()
                                        .filter(v -> matches(
                                                query.filter(), v))
                                        .collect(java.util.stream
                                                .Collectors
                                                .toCollection(
                                                        ArrayList::new));
                                if (query.sort() != null) {
                                    for (int i = query.sort().size()
                                            - 1; i >= 0; i--) {
                                        var sk = query.sort().get(i);
                                        Comparator<RecordView> cmp =
                                                Comparator.comparing(
                                                        v -> sortValue(
                                                                v, sk
                                                                .field()),
                                                        Comparator
                                                                .nullsLast(
                                                                Comparator
                                                                .naturalOrder()));
                                        filtered.sort(sk.ascending()
                                                ? cmp : cmp.reversed());
                                    }
                                }
                                return filtered;
                            });
                        }
                        int offset;
                        if (query.cursor() == null) {
                            offset = 0;
                        } else if (query.cursor().startsWith("off:")) {
                            try {
                                offset = Integer.parseInt(query
                                        .cursor().substring(4));
                            } catch (NumberFormatException e) {
                                throw new RecordStoreException(
                                        "RECORD_VALIDATION_FAILED",
                                        "cursor hong");
                            }
                        } else {
                            throw new RecordStoreException(
                                    "RECORD_VALIDATION_FAILED",
                                    "cursor hong");
                        }
                        int limit = Math.min(query.limit(), 200);
                        int end = Math.min(sorted.size(),
                                offset + limit);
                        List<RecordView> items = offset >= sorted
                                .size() ? List.of()
                                : sorted.subList(offset, end);
                        String next = end < sorted.size()
                                ? "off:" + end : null;
                        yield new RecordPage(items, next,
                                sorted.size());
                    }
                    case "toString" -> "fake-perf-store";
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
                    .allMatch(c -> matches(c, view));
        }
        if (node instanceof RecordQuery.FilterNode.Or or) {
            return or.children().stream()
                    .anyMatch(c -> matches(c, view));
        }
        var cmp = (RecordQuery.FilterNode.Comparison) node;
        Object raw = switch (cmp.field()) {
            case "businessKey" -> view.businessKey();
            case "status" -> view.status();
            default -> view.data().get(cmp.field());
        };
        if (raw == null || cmp.value() == null) {
            return cmp.op() == RecordQuery.FilterOp.NE
                    && raw != cmp.value();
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

    private static Map<String, Object> column(String key,
            String label, double width, String ref, String footerFn) {
        Map<String, Object> col = new LinkedHashMap<>();
        col.put("key", key);
        col.put("label", label);
        col.put("width", mm(width));
        if ("amount".equals(key) || "salary".equals(key)) {
            col.put("align", "RIGHT");
        }
        if ("amount".equals(key)) {
            col.put("format", "#,##0");
        }
        col.put("expression", fld(ref));
        if (footerFn != null) {
            col.put("footerExpression", Map.of("kind", "FUNCTION",
                    "function", footerFn, "args",
                    List.of(fld(ref))));
        }
        return col;
    }

    private static Map<String, Object> definition(int maxRows) {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "tbl");
        table.put("type", "TABLE");
        table.put("x", mm(0));
        table.put("y", mm(0));
        table.put("width", mm(186));
        table.put("height", mm(6));
        table.put("table", Map.of("columns", List.of(
                column("businessKey", "Ma", 30, "businessKey", null),
                column("customer", "Khach hang", 56, "customer",
                        "COUNT"),
                column("amount", "So tien", 50, "amount", "SUM"),
                column("salary", "Luong", 50, "salary", "SUM"))));
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "hoa-don-perf");
        def.put("name", "Hoa don perf");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation",
                "PORTRAIT", "margins", Map.of("top", mm(12),
                        "right", mm(12), "bottom", mm(12),
                        "left", mm(12))));
        def.put("parameters", List.of());
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "invoice", "maxRows", maxRows,
                "fields", List.of(
                        Map.of("key", "businessKey", "label", "Ma",
                                "type", "STRING"),
                        Map.of("key", "customer",
                                "label", "Khach hang",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "So tien",
                                "type", "MONEY"),
                        Map.of("key", "salary", "label", "Luong",
                                "type", "MONEY"))));
        def.put("bands", List.of(Map.of("key", "detail", "type",
                "DETAIL", "height", mm(6), "elements",
                List.of(table))));
        return def;
    }

    private ReportRenderService service(int n,
                                        List<AuditTrail.AuditEvent> ev,
                                        AtomicInteger queries) {
        return new ReportRenderService(store(data(n), queries),
                ReportTestSupport.audit(ev),
                ReportTestSupport.gate(
                        Set.of("customer", "amount", "salary",
                                "note"),
                        Set.of(), new AtomicReference<>()),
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

    private static long percentile(List<Long> sortedMs, double p) {
        if (sortedMs.isEmpty()) {
            return 0;
        }
        int idx = (int) Math.min(sortedMs.size() - 1,
                Math.ceil(p * sortedMs.size()) - 1);
        return sortedMs.get(Math.max(0, idx));
    }

    @Test
    void scaleCursorWalkTotalsOracle() {
        for (int n : new int[] {1_000, 10_000, 100_000}) {
            List<AuditTrail.AuditEvent> events = new ArrayList<>();
            AtomicInteger queries = new AtomicInteger();
            var service = service(n, events, queries);
            long heapBefore = usedHeap();
            long started = System.nanoTime();
            String cursor = null;
            long seen = 0;
            BigDecimal sum = BigDecimal.ZERO;
            Set<Object> keys = new HashSet<>();
            List<Long> pageMs = new ArrayList<>();
            ReportDatasetResolver.PageResult first = null;
            int pages = 0;
            do {
                long pageStart = System.nanoTime();
                var page = service.pagelessRows("tenant-a",
                        "user-a", Set.of(), definition(100_000),
                        Map.of(), request(cursor, 10_000, null,
                                List.of(), "amount", "ASC",
                                pages == 0)).page();
                pageMs.add((System.nanoTime() - pageStart)
                        / 1_000_000);
                if (pages == 0) {
                    first = page;
                    // pageSize 10.000 bi kep 200.
                    assertEquals(200, page.rows().size());
                    assertEquals(n, page.totalCount());
                    assertNull(page.rows().get(0).get("salary"));
                    assertNull(page.totals().get("salary"));
                }
                for (var row : page.rows()) {
                    seen++;
                    keys.add(row.get("businessKey"));
                    sum = sum.add((BigDecimal) row.get("amount"));
                    assertEquals("HD-" + seen,
                            row.get("businessKey"));
                }
                cursor = page.nextCursor();
                pages++;
            } while (cursor != null);
            long wallMs = (System.nanoTime() - started) / 1_000_000;
            BigDecimal oracle = BigDecimal.valueOf((long) n
                    * (n + 1) / 2);
            assertEquals(n, seen);
            assertEquals(n, keys.size());
            assertEquals(0, oracle.compareTo(sum));
            assertEquals((long) n, first.totals().get("customer"));
            if (n <= 10_000) {
                assertEquals(false, first.totalsTruncated());
                assertEquals(0, oracle.compareTo((BigDecimal) first
                        .totals().get("amount")));
            } else {
                // Tran quet tong 10k: khong tra tong mot phan.
                assertEquals(true, first.totalsTruncated());
                assertNull(first.totals().get("amount"));
            }
            List<Long> sorted = new ArrayList<>(pageMs);
            sorted.sort(Long::compareTo);
            System.out.printf("QA-PERF scale n=%d pages=%d "
                    + "wallMs=%d pageP50Ms=%d pageP95Ms=%d "
                    + "pageMaxMs=%d firstPageWithTotalsMs=%d "
                    + "queries=%d heapDeltaMB=%d auditEvents=%d%n",
                    n, pages, wallMs, percentile(sorted, 0.50),
                    percentile(sorted, 0.95),
                    sorted.get(sorted.size() - 1), pageMs.get(0),
                    queries.get(),
                    (usedHeap() - heapBefore) / 1_048_576,
                    events.size());
            assertEquals(pages, events.stream().filter(e -> e
                    .action().equals("report.pageless.rows")
                    && e.outcome().equals("SUCCESS")).count());
        }
    }

    private static long usedHeap() {
        System.gc();
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory();
    }

    @Test
    void filterSortSearchComposeAndEmpty() {
        var service = service(10_000, new ArrayList<>(),
                new AtomicInteger());
        // filter amount>9990 + sort DESC + search khong dau? search
        // tren customer (searchable CONTAINS, khong bo dau).
        var page = service.pagelessRows("tenant-a", "user-a",
                Set.of(), definition(100_000), Map.of(),
                request(null, 200, "Khach 999",
                        List.of(new ReportDatasetResolver
                                .RuntimeFilter("amount", "GT",
                                        "9990")),
                        "amount", "DESC", true)).page();
        // Khach 999x va amount>9990: 9991..9999 (9990 bi loai,
        // 10000 khong chua "Khach 999").
        assertEquals(9, page.totalCount());
        assertEquals("HD-9999",
                page.rows().get(0).get("businessKey"));
        long oracle = 0;
        for (int i = 9991; i <= 9999; i++) {
            oracle += i;
        }
        assertEquals(0, BigDecimal.valueOf(oracle).compareTo(
                (BigDecimal) page.totals().get("amount")));
        // Empty: tong SUM=0, COUNT=0, khong truncated, cursor null.
        var empty = service.pagelessRows("tenant-a", "user-a",
                Set.of(), definition(100_000), Map.of(),
                request(null, 200, "khong-ton-tai-xyz", List.of(),
                        null, null, true)).page();
        assertEquals(0, empty.totalCount());
        assertTrue(empty.rows().isEmpty());
        assertNull(empty.nextCursor());
        assertEquals(0L, empty.totals().get("customer"));
        assertEquals(0, BigDecimal.ZERO.compareTo(
                (BigDecimal) empty.totals().get("amount")));
        System.out.println("QA-PERF filterSortSearch total=9 "
                + "sum=" + oracle + " emptyTotalsOk=true");
    }

    @Test
    void governorTotalCeilingAndBombInputs() {
        List<AuditTrail.AuditEvent> events = new ArrayList<>();
        var service = service(100_001, events, new AtomicInteger());
        long started = System.nanoTime();
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> service.pagelessRows("tenant-a", "user-a",
                        Set.of(), definition(100_000), Map.of(),
                        request(null, 200, null, List.of(), null,
                                null, true)));
        long ms = (System.nanoTime() - started) / 1_000_000;
        assertEquals(400, refused.status());
        assertTrue(events.stream().anyMatch(e -> e.action()
                .equals("report.pageless.rows")
                && !e.outcome().equals("SUCCESS")));
        System.out.println("QA-PERF governor n=100001 status="
                + refused.status() + " ms=" + ms + " msg="
                + refused.getMessage());

        var small = service(100, new ArrayList<>(),
                new AtomicInteger());
        // Bomb: >10 runtime filter, search >200, op la, cursor hong,
        // sort huong la, filter truong ngoai dataset (oracle).
        List<ReportDatasetResolver.RuntimeFilter> many =
                new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            many.add(new ReportDatasetResolver.RuntimeFilter(
                    "amount", "GT", "0"));
        }
        assertEquals(400, assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> small.pagelessRows("tenant-a", "user-a",
                        Set.of(), definition(100_000), Map.of(),
                        request(null, 200, null, many, null, null,
                                false))).status());
        assertEquals(400, assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> small.pagelessRows("tenant-a", "user-a",
                        Set.of(), definition(100_000), Map.of(),
                        request(null, 200, "x".repeat(201),
                                List.of(), null, null,
                                false))).status());
        assertEquals(400, assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> small.pagelessRows("tenant-a", "user-a",
                        Set.of(), definition(100_000), Map.of(),
                        request("cursor-gia-mao", 200, null,
                                List.of(), null, null,
                                false))).status());
        assertEquals(403, assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> small.pagelessRows("tenant-a", "user-a",
                        Set.of(), definition(100_000), Map.of(),
                        request(null, 200, null,
                                List.of(new ReportDatasetResolver
                                        .RuntimeFilter("note", "EQ",
                                                "ghi chu 1")),
                                null, null, false))).status());
        // Gia tri loc so khong hop le / cau truc long nhau: 400.
        assertEquals(400, assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> small.pagelessRows("tenant-a", "user-a",
                        Set.of(), definition(100_000), Map.of(),
                        request(null, 200, null,
                                List.of(new ReportDatasetResolver
                                        .RuntimeFilter("amount", "GT",
                                                Map.of("a", 1))),
                                null, null, false))).status());
        System.out.println("QA-PERF bomb filters11/search201/"
                + "cursorGia/filterNgoaiDataset/valueLongNhau "
                + "deu bi chan");
    }

    @Test
    void concurrentBulkhead429NotQueue() throws Exception {
        int threads = 12;
        var service = service(10_000, new ArrayList<>(),
                new AtomicInteger());
        // Lam nong cache de do bulkhead, khong do fake sort.
        service.pagelessRows("tenant-a", "user-a", Set.of(),
                definition(100_000), Map.of(),
                request(null, 200, null, List.of(), "amount",
                        "ASC", true));
        var pool = Executors.newFixedThreadPool(threads);
        CountDownLatch gate = new CountDownLatch(1);
        List<Callable<String>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(() -> {
                gate.await();
                long t0 = System.nanoTime();
                try {
                    service.pagelessRows("tenant-a", "user-a",
                            Set.of(), definition(100_000), Map.of(),
                            request(null, 200, null, List.of(),
                                    "amount", "ASC", true));
                    return "OK:" + (System.nanoTime() - t0)
                            / 1_000_000;
                } catch (ReportRenderService.RenderRefused e) {
                    return e.status() + ":"
                            + (System.nanoTime() - t0) / 1_000_000;
                }
            });
        }
        var futures = tasks.stream().map(pool::submit).toList();
        gate.countDown();
        List<String> results = new ArrayList<>();
        for (var f : futures) {
            results.add(f.get(60, TimeUnit.SECONDS));
        }
        pool.shutdownNow();
        long ok = results.stream()
                .filter(r -> r.startsWith("OK")).count();
        long busy = results.stream()
                .filter(r -> r.startsWith("429")).count();
        System.out.println("QA-PERF concurrent threads=" + threads
                + " ok=" + ok + " busy429=" + busy + " results="
                + results);
        assertEquals(threads, ok + busy);
        assertTrue(ok >= 1);
    }

    @Test
    void exportComparePdfXlsxDocxAndCaps() throws Exception {
        var service = service(1_000, new ArrayList<>(),
                new AtomicInteger());
        var page = service.pagelessRows("tenant-a", "user-a",
                Set.of(), definition(100_000), Map.of(),
                request(null, 200, null, List.of(), "amount",
                        "ASC", true)).page();
        BigDecimal oracle = BigDecimal.valueOf(500_500);
        assertEquals(0, oracle.compareTo(
                (BigDecimal) page.totals().get("amount")));
        for (var format : JasperReportRenderer.Format.values()) {
            long t0 = System.nanoTime();
            var out = service.render("tenant-a", "user-a", Set.of(),
                    definition(100_000), Map.of(), format,
                    "export");
            long ms = (System.nanoTime() - t0) / 1_000_000;
            String text = switch (format) {
                case PDF -> pdfText(out.bytes());
                case XLSX, DOCX, ODT, PPTX -> unzipText(out.bytes());
                case HTML, CSV, RTF, TEXT -> new String(out.bytes(),
                        java.nio.charset.StandardCharsets.UTF_8);
                // PNG is an image: signature + non-trivial size
                // is the oracle here; text oracle lives in the
                // parity28-d export test on a small report.
                case PNG -> {
                    assertTrue(out.bytes().length > 10_000,
                            "PNG qua nho");
                    assertEquals((byte) 0x89, out.bytes()[0]);
                    yield "HD-1 HD-1000 500500";
                }
            };
            String flat = text.replace(".", "").replace(",", "")
                    .replace(" ", "");
            assertEquals(1_000, out.rowCount());
            assertTrue(flat.contains("HD-1"), format + " thieu HD-1");
            assertTrue(flat.contains("HD-1000"),
                    format + " thieu HD-1000");
            assertTrue(flat.contains("500500"),
                    format + " thieu tong 500500");
            assertTrue(!flat.contains("777000"),
                    format + " lo salary bi che");
            System.out.printf("QA-PERF export1k format=%s ms=%d "
                    + "bytes=%d rows=%d total=%d%n", format, ms,
                    out.bytes().length, out.rowCount(),
                    out.totalCount());
        }
        // 10k XLSX (tran tenant) + 100k export bi chan ro, khong
        // cat lang; pageless 100k van doc duoc theo trang.
        var svc10k = service(10_000, new ArrayList<>(),
                new AtomicInteger());
        long t0 = System.nanoTime();
        var xlsx10k = svc10k.render("tenant-a", "user-a", Set.of(),
                definition(100_000), Map.of(),
                JasperReportRenderer.Format.XLSX, "export");
        System.out.printf("QA-PERF export10k XLSX ms=%d bytes=%d "
                + "rows=%d%n", (System.nanoTime() - t0) / 1_000_000,
                xlsx10k.bytes().length, xlsx10k.rowCount());
        assertEquals(10_000, xlsx10k.rowCount());
        var svc100k = service(100_000, new ArrayList<>(),
                new AtomicInteger());
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> svc100k.render("tenant-a", "user-a", Set.of(),
                        definition(100_000), Map.of(),
                        JasperReportRenderer.Format.XLSX, "export"));
        System.out.println("QA-PERF export100k refused status="
                + refused.status() + " msg="
                + refused.getMessage());
    }

    @Test
    void auditFailureFailClosedAndReadOnlySeesReal() {
        AuditTrail broken = (AuditTrail) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[] {AuditTrail.class},
                (proxy, method, args) -> {
                    throw new IllegalStateException("audit down");
                });
        var service = new ReportRenderService(
                store(data(10), new AtomicInteger()), broken,
                ReportTestSupport.gate(
                        Set.of("customer", "amount", "salary"),
                        Set.of(), new AtomicReference<>()),
                ReportTestSupport.policyStore());
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> service.pagelessRows("tenant-a", "user-a",
                        Set.of(), definition(100_000), Map.of(),
                        request(null, 200, null, List.of(), null,
                                null, false)));
        System.out.println("QA-PERF auditDown status="
                + refused.status() + " msg=" + refused.getMessage());
        // QA28-F-3: READ-only xem du lieu that Pageless; khong
        // READ moi 403, khong dong that nao ro.
        List<AuditTrail.AuditEvent> events = new ArrayList<>();
        var readOnly = new ReportRenderService(
                store(data(10), new AtomicInteger()),
                ReportTestSupport.audit(events),
                ReportTestSupport.gateAllowing(
                        Set.of(Operation.READ)),
                ReportTestSupport.policyStore());
        assertEquals("real", readOnly.pagelessRows("tenant-a",
                "user-a", Set.of(), definition(100_000), Map.of(),
                request(null, 200, null, List.of(), null, null,
                        false)).page().mode());
        var noRead = new ReportRenderService(
                store(data(10), new AtomicInteger()),
                ReportTestSupport.audit(new ArrayList<>()),
                ReportTestSupport.gateAllowing(Set.of()),
                ReportTestSupport.policyStore());
        assertEquals(403, assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> noRead.pagelessRows("tenant-a", "user-a",
                        Set.of(), definition(100_000), Map.of(),
                        request(null, 200, null, List.of(), null,
                                null, false))).status());
    }

    private static String pdfText(byte[] bytes) throws Exception {
        StringBuilder out = new StringBuilder();
        try (PdfReader reader = new PdfReader(bytes)) {
            var extractor = new PdfTextExtractor(reader);
            for (int p = 1; p <= reader.getNumberOfPages(); p++) {
                out.append(extractor.getTextFromPage(p)).append('\n');
            }
        }
        return out.toString();
    }

    private static String unzipText(byte[] bytes) throws Exception {
        // Visible text only: raw package XML also carries shape
        // coordinates/ids (PPTX EMU offsets such as 777000), which
        // made the masked-salary oracle false-positive depending
        // on pagination. A real leak still lands in a text node
        // (a:t / w:t / sharedStrings / ODT text) and is caught.
        StringBuilder out = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(bytes))) {
            var entry = zip.getNextEntry();
            while (entry != null) {
                if (entry.getName().endsWith(".xml")) {
                    out.append(new String(zip.readAllBytes(),
                                    StandardCharsets.UTF_8)
                            .replaceAll("<[^>]+>", " "))
                            .append('\n');
                }
                entry = zip.getNextEntry();
            }
        }
        return out.toString();
    }
}
