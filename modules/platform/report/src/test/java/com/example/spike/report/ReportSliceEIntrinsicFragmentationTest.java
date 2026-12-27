package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportFragmentationPlanner;
import com.example.spike.report.domain.ReportFragmentationPlanner.GroupBlock;
import com.example.spike.report.domain.ReportFragmentationPlanner.Plan;
import com.example.spike.report.domain.ReportFragmentationPlanner.Policy;
import com.example.spike.report.domain.ReportIntrinsicSizing;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * Slice E oracle (2026-12-26): intrinsic min/max-content sizing
 * and fragmentation planning adopted as concepts from CSS
 * paged-media / flowable layout, verified against real Jasper
 * renders on ugly sales data. No WeasyPrint/ReportLab code.
 */
class ReportSliceEIntrinsicFragmentationTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();

    // ---- intrinsic sizing ----

    @Test
    void skuSegmentsLowerTheFloorButNumbersNeverSegment() {
        assertEquals(List.of("HD-", "2026/001-", "A"),
                ReportIntrinsicSizing.segments("HD-2026/001-A"));
        // Digit-flanked separators are not break opportunities.
        assertEquals(List.of("987.654.321.000"),
                ReportIntrinsicSizing.segments("987.654.321.000"));
        assertEquals(List.of("31/12/2026"),
                ReportIntrinsicSizing.segments("31/12/2026"));
        var sku = ReportIntrinsicSizing.measure(
                "HD-2026/001-A", false, 9, 2.8, false);
        assertTrue(sku.minContentMm() < sku.maxContentMm(),
                "min-content nho hon max-content: " + sku);
        var money = ReportIntrinsicSizing.measure(
                "987.654.321.000", false, 9, 2.8, true);
        assertEquals(money.maxContentMm(), money.minContentMm(),
                "tien mot dong: min = max, khong cat duoi");
    }

    @Test
    void columnProfileUsesP95DesiredAndHeaderMinContent() {
        List<String> values = new ArrayList<>();
        for (int i = 0; i < 19; i++) {
            values.add("Bàn phím cơ");
        }
        values.add("Màn hình cong siêu rộng "
                + "không gian làm việc chuyên nghiệp ".repeat(4));
        var profile = ReportIntrinsicSizing.profileColumn(values,
                "Tên hàng", true, 9, 2.8, false);
        assertTrue(profile.desiredMm() < profile.maxContentMm(),
                "p95 khong de mot ghi chu dai chiem cot: "
                        + profile);
        assertTrue(profile.floorMm() <= profile.desiredMm());
        var headerOnly = ReportIntrinsicSizing.profileColumn(
                List.of("x"), "Sốlượngtồnkho", true, 9, 2.8, false);
        assertTrue(headerOnly.floorMm() > 15,
                "header mot tu dai giu floor: " + headerOnly);
        double total = ReportIntrinsicSizing.totalFloorMm(
                List.of(profile, headerOnly));
        assertTrue(total > profile.floorMm());
    }

    // ---- fragmentation planner ----

    private static List<Double> rows(int count, double heightMm) {
        List<Double> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(heightMm);
        }
        return out;
    }

    @Test
    void plannerKeepsHeaderWithOrphanRowsAndRepeatsColumnHeader() {
        // Page 1 nearly full: group header + 2 orphan rows do not
        // fit, so the whole group starts on page 2.
        Plan plan = ReportFragmentationPlanner.plan(List.of(
                new GroupBlock("A", 10, rows(18, 10), 10),
                new GroupBlock("B", 10, rows(30, 10), 10)),
                200, 8, 2, 2, Policy.CONTINUOUS);
        var firstB = plan.pages().stream()
                .flatMap(p -> p.placements().stream())
                .filter(p -> p.groupKey().equals("B")
                        && p.groupHeader())
                .findFirst().orElseThrow();
        assertTrue(firstB.toRow() - firstB.fromRow() >= 2,
                "header nhom di cung orphan rows: " + plan.pages());
        assertEquals(plan.pageCount(), plan.repeatHeaderPages(),
                "moi trang co detail deu lap header cot");
        int placed = plan.pages().stream()
                .flatMap(p -> p.placements().stream())
                .mapToInt(p -> p.toRow() - p.fromRow()).sum();
        assertEquals(48, placed, "khong mat dong nao");
    }

    @Test
    void plannerPullsWidowRowsWithFooter() {
        // 19 rows of 10mm + header 10 + repeat 8 + footer 10:
        // footer alone would strand; widow=2 pulls 2 rows over.
        Plan plan = ReportFragmentationPlanner.plan(List.of(
                new GroupBlock("A", 10, rows(19, 10), 10)),
                200, 8, 1, 2, Policy.CONTINUOUS);
        var last = plan.pages().get(plan.pageCount() - 1)
                .placements().get(0);
        assertTrue(last.groupFooter());
        assertTrue(last.toRow() - last.fromRow() >= 2,
                "footer di cung widow rows: " + plan.pages());
        assertTrue(plan.diagnostics().isEmpty(),
                "khong diagnostic: " + plan.diagnostics());
    }

    @Test
    void plannerPoliciesAndOversizeRow() {
        List<GroupBlock> groups = List.of(
                new GroupBlock("A", 10, rows(5, 10), 10),
                new GroupBlock("B", 10, rows(5, 10), 10));
        assertEquals(1, ReportFragmentationPlanner.plan(groups,
                200, 8, 1, 1, Policy.CONTINUOUS).pageCount());
        assertEquals(2, ReportFragmentationPlanner.plan(groups,
                200, 8, 1, 1, Policy.NEW_PAGE_PER_GROUP)
                .pageCount());
        Plan oversize = ReportFragmentationPlanner.plan(List.of(
                new GroupBlock("A", 10, List.of(300.0, 10.0), 10)),
                200, 8, 1, 1, Policy.CONTINUOUS);
        assertTrue(oversize.diagnostics().stream().anyMatch(
                d -> d.code().equals("OVERSIZE_ROW")),
                "dong cao hon trang phai co diagnostic");
        int placed = oversize.pages().stream()
                .flatMap(p -> p.placements().stream())
                .mapToInt(p -> p.toRow() - p.fromRow()).sum();
        assertEquals(2, placed, "oversize van tien, khong ket");
    }

    // ---- real render oracle ----

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> field(String key, String type) {
        return Map.of("key", key, "label", key, "type", type);
    }

    private static Map<String, Object> el(String key, String type,
            String text, double x, double y, double w,
            Map<String, Object> expr, String format) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key);
        e.put("type", type);
        if (text != null) e.put("text", text);
        e.put("x", mm(x)); e.put("y", mm(y));
        e.put("width", mm(w)); e.put("height", mm(6));
        if (expr != null) e.put("expression", expr);
        if (format != null) e.put("format", format);
        return e;
    }

    private static Map<String, Object> band(String key, String type,
            String groupKey, double h,
            List<Map<String, Object>> elements) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("key", key); b.put("type", type);
        if (groupKey != null) b.put("groupKey", groupKey);
        b.put("height", mm(h)); b.put("elements", elements);
        return b;
    }

    private Map<String, Object> def(String policy) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "slice-e-sales");
        def.put("name", "Slice E sales");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "docs");
        dataset.put("maxRows", 100000);
        dataset.put("fields", List.of(field("code", "STRING"),
                field("customerName", "STRING"),
                field("note", "STRING")));
        dataset.put("detail", Map.of("childField", "lines",
                "fields", List.of(field("itemName", "STRING"),
                        field("amount", "MONEY"))));
        dataset.put("sort", List.of(Map.of("field", "code",
                "direction", "ASC")));
        def.put("dataset", dataset);
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("key", "byDoc"); group.put("field", "code");
        group.put("repeatHeader", true);
        group.put("pageBreakPolicy", policy);
        def.put("groups", List.of(group));
        def.put("variables", List.of(
                Map.of("key", "groupAmount", "calculation", "SUM",
                        "resetScope", "GROUP", "resetGroup", "byDoc",
                        "evaluationTime", "GROUP",
                        "expression", Map.of("kind", "FIELD",
                                "ref", "amount")),
                Map.of("key", "grand", "calculation", "SUM",
                        "resetScope", "REPORT",
                        "evaluationTime", "REPORT",
                        "expression", Map.of("kind", "FIELD",
                                "ref", "amount"))));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 1, "align", "RIGHT"));
        table.put("emptyDetailRow", "HIDE");
        table.put("widthMode", "CONTENT");
        table.put("rows", Map.of("detail", Map.of(
                "minRowsAtPageStart", 2, "minRowsAtPageEnd", 2)));
        table.put("columns", List.of(
                Map.of("key", "itemName", "label", "Tên hàng",
                        "width", mm(126), "expression",
                        Map.of("kind", "FIELD", "ref", "itemName")),
                Map.of("key", "amount", "label", "Thành tiền",
                        "width", mm(60), "align", "RIGHT",
                        "format", "#,##0", "expression",
                        Map.of("kind", "FIELD", "ref", "amount"),
                        "footerExpression", Map.of("kind",
                                "VARIABLE", "ref", "grand"),
                        "groupFooterExpression", Map.of("kind",
                                "VARIABLE", "ref", "groupAmount"))));
        Map<String, Object> tableEl = new LinkedHashMap<>();
        tableEl.put("key", "lines"); tableEl.put("type", "TABLE");
        tableEl.put("x", mm(0)); tableEl.put("y", mm(0));
        tableEl.put("width", mm(186)); tableEl.put("height", mm(6));
        // Fragmentation/pagination oracle is flatten
        // lowering; absent defaults to NATIVE now.
        table.putIfAbsent("engine", "FLATTEN");
        tableEl.put("table", table);
        def.put("bands", List.of(
                band("title", "TITLE", null, 12, List.of(
                        el("t", "TEXT", "HOÁ ĐƠN BÁN HÀNG", 0, 0, 186,
                                null, null))),
                band("gh", "GROUP_HEADER", "byDoc", 14, List.of(
                        el("cust", "TEXT",
                                "Khách hàng: {{customerName}}",
                                0, 0, 130, null, null),
                        el("code", "TEXT", "Số: {{code}}",
                                130, 0, 56, null, null))),
                band("detail", "DETAIL", null, 6,
                        List.of(tableEl)),
                band("gf", "GROUP_FOOTER", "byDoc", 14, List.of(
                        el("gl", "TEXT", "Cộng chứng từ {{code}}",
                                0, 0, 126, null, null),
                        el("ga", "FIELD", null, 126, 0, 60,
                                Map.of("kind", "VARIABLE",
                                        "ref", "groupAmount"),
                                "#,##0"),
                        el("gn", "TEXT", "Ghi chú: {{note}}",
                                0, 7, 186, null, null))),
                band("pf", "PAGE_FOOTER", null, 8, List.of(
                        el("pn", "PAGE_NUMBER", null, 150, 0, 36,
                                null, null)))));
        return def;
    }

    private static List<Map<String, Object>> uglyRows(
            String code, int count) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("code", code);
            r.put("customerName",
                    "Công ty TNHH Thương mại Dịch vụ " + code);
            r.put("note", "Thanh toán chuyển khoản trong 30 ngày, "
                    + "giao hàng tại kho chính, kiểm đếm khi nhận");
            String name = "ROW-" + code + "-" + i
                    + " HD-2026/001-A";
            if (i % 6 == 0) {
                name += " màn hình cong siêu rộng cho không gian"
                        + " làm việc chuyên nghiệp, bảo hành 36 tháng"
                        + " tại trung tâm dịch vụ uỷ quyền toàn quốc";
            }
            r.put("itemName", name);
            r.put("amount", BigDecimal.valueOf(
                    i == count ? 987654321000L : 1000000L * i));
            out.add(r);
        }
        return out;
    }

    /** Native table cells live inside JRPrintFrame: recurse
     *  so content assertions see them under the absent=NATIVE
     *  default as well as flatten. Frame-child coordinates
     *  stay frame-relative; geometry oracles stamp FLATTEN
     *  or accumulate offsets instead. */
    private static void collectTexts(
            List<JRPrintElement> elements,
            List<JRPrintText> out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintText text) {
                out.add(text);
            } else if (element instanceof JRPrintFrame frame) {
                collectTexts(frame.getElements(), out);
            }
        }
    }

    private static List<String> markers(JasperPrint print) {
        List<String> out = new ArrayList<>();
        for (var page : print.getPages()) {
            List<JRPrintText> texts = new ArrayList<>();
            collectTexts(page.getElements(), texts);
            for (JRPrintText t : texts) {
                if (t.getFullText().startsWith("ROW-")) {
                    out.add(t.getFullText().split(" ")[0]);
                }
            }
        }
        return out;
    }

    private static int overlapPairs(JasperPrint print) {
        int pairs = 0;
        for (var page : print.getPages()) {
            List<JRPrintText> texts = new ArrayList<>();
            collectTexts(page.getElements(), texts);
            texts.removeIf(t -> t.getFullText().isBlank());
            for (int i = 0; i < texts.size(); i++) {
                for (int j = i + 1; j < texts.size(); j++) {
                    JRPrintText a = texts.get(i);
                    JRPrintText b = texts.get(j);
                    int ix = Math.min(a.getX() + a.getWidth(),
                            b.getX() + b.getWidth())
                            - Math.max(a.getX(), b.getX());
                    int iy = Math.min(a.getY() + a.getHeight(),
                            b.getY() + b.getHeight())
                            - Math.max(a.getY(), b.getY());
                    if (ix > 2 && iy > 2) {
                        pairs++;
                    }
                }
            }
        }
        return pairs;
    }

    @Test
    void uglySales120AllPolicies() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.addAll(uglyRows("HD-001", 60));
        rows.addAll(uglyRows("HD-002", 60));
        for (String policy : List.of("CONTINUOUS",
                "NEW_PAGE_PER_GROUP", "KEEP_TOGETHER")) {
            JasperPrint print = renderer.fill(def(policy), rows,
                    Map.of());
            List<String> found = markers(print);
            assertEquals(120, found.size(),
                    policy + " du 120 dong: " + found.size());
            assertEquals("ROW-HD-001-1", found.get(0));
            assertEquals("ROW-HD-002-60", found.get(119));
            assertEquals(0, overlapPairs(print),
                    policy + " overlap phai 0");
            long footers = print.getPages().stream()
                    .flatMap(p -> {
                        List<JRPrintText> texts =
                                new ArrayList<>();
                        collectTexts(p.getElements(), texts);
                        return texts.stream();
                    })
                    .filter(t -> t.getFullText()
                            .startsWith("Cộng chứng từ"))
                    .count();
            assertEquals(2, footers, policy + " du 2 footer master");
            for (var page : print.getPages()) {
                List<JRPrintText> pageTexts = new ArrayList<>();
                collectTexts(page.getElements(), pageTexts);
                boolean hasRow = pageTexts.stream()
                        .anyMatch(t -> t.getFullText()
                                .startsWith("ROW-"));
                boolean hasHeader = pageTexts.stream()
                        .anyMatch(t -> t.getFullText()
                                .contains("Tên hàng"));
                assertTrue(!hasRow || hasHeader,
                        policy + " trang detail phai lap header cot");
            }
            System.out.println("SLICE-E policy=" + policy
                    + " pages=" + print.getPages().size());
        }
    }

    @Test
    void scale10kAndExportsAgree() throws Exception {
        List<Map<String, Object>> rows = uglyRows("HD-BIG", 10_000);
        long start = System.nanoTime();
        JasperPrint print = renderer.fill(def("CONTINUOUS"), rows,
                Map.of());
        long fillMs = (System.nanoTime() - start) / 1_000_000;
        assertEquals(10_000, markers(print).size(),
                "10k du dong");
        assertEquals(0, overlapPairs(print), "10k overlap 0");
        System.out.println("SLICE-E 10k pages="
                + print.getPages().size() + " fillMs=" + fillMs);

        List<Map<String, Object>> small = new ArrayList<>();
        small.addAll(uglyRows("HD-001", 30));
        small.addAll(uglyRows("HD-002", 30));
        // Grand total: (sum 1..29 x1e6 + 987.654.321.000) x2.
        String grand = "1.976.178.642.000";
        for (JasperReportRenderer.Format format : List.of(
                JasperReportRenderer.Format.PDF,
                JasperReportRenderer.Format.XLSX,
                JasperReportRenderer.Format.DOCX)) {
            byte[] bytes = renderer.render(def("CONTINUOUS"), small,
                    Map.of(), format);
            assertTrue(bytes.length > 1_000, format + " co noi dung");
            String text = unzipText(bytes);
            if (format != JasperReportRenderer.Format.PDF) {
                assertTrue(text.contains("ROW-HD-002-30"),
                        format + " du dong cuoi");
                var matcher = java.util.regex.Pattern
                        .compile("[0-9][0-9.,E+]{8,}")
                        .matcher(text);
                java.util.Set<String> numbers =
                        new java.util.TreeSet<>();
                while (matcher.find()) {
                    numbers.add(matcher.group());
                }
                System.out.println("SLICE-E " + format
                        + " numbers=" + numbers);
                assertTrue(text.replace(",", ".").contains(grand)
                        || text.contains("1976178642000")
                        || text.contains("1.976178642E12"),
                        format + " tong khop: " + grand);
            }
            System.out.println("SLICE-E export " + format
                    + " bytes=" + bytes.length);
        }
    }

    private static String unzipText(byte[] bytes) throws Exception {
        if (bytes.length < 2 || bytes[0] != 'P' || bytes[1] != 'K') {
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }
        StringBuilder out = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(
                new java.io.ByteArrayInputStream(bytes))) {
            var entry = zip.getNextEntry();
            while (entry != null) {
                out.append(new String(zip.readAllBytes(),
                        StandardCharsets.UTF_8));
                entry = zip.getNextEntry();
            }
        }
        return out.toString();
    }
}
