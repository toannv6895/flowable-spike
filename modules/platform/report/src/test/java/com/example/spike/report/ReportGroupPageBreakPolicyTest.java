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
import com.example.spike.report.domain.ReportDefinitionValidator;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/** Oracle page-break policy master-detail (2026-12-26). */
class ReportGroupPageBreakPolicyTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();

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
        def.put("key", "policy-master");
        def.put("name", "Policy master");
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
        if (policy != null) group.put("pageBreakPolicy", policy);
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
        table.put("columns", List.of(
                Map.of("key", "itemName", "label", "HDRITEM",
                        "width", mm(126), "expression",
                        Map.of("kind", "FIELD", "ref", "itemName")),
                Map.of("key", "amount", "label", "Thành tiền",
                        "width", mm(60), "align", "RIGHT",
                        "format", "#,##0", "expression",
                        Map.of("kind", "FIELD", "ref", "amount"),
                        "footerExpression", Map.of("kind",
                                "VARIABLE", "ref", "grand"))));
        Map<String, Object> tableEl = new LinkedHashMap<>();
        tableEl.put("key", "lines"); tableEl.put("type", "TABLE");
        tableEl.put("x", mm(0)); tableEl.put("y", mm(0));
        tableEl.put("width", mm(186)); tableEl.put("height", mm(6));
        tableEl.put("table", table);
        def.put("bands", List.of(
                band("title", "TITLE", null, 12, List.of(
                        el("t", "TEXT", "HOÁ ĐƠN", 0, 0, 186,
                                null, null))),
                band("ph", "PAGE_HEADER", null, 7, List.of(
                        el("p", "TEXT", "PAGEHDR", 0, 0, 186,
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

    private static List<Map<String, Object>> rows(String code,
            int count, long amount) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("code", code);
            r.put("customerName", "Khách " + code);
            r.put("note", "Ghi chú " + code);
            r.put("itemName", "ITEM-" + code + "-" + i);
            r.put("amount", BigDecimal.valueOf(amount));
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

    /** Text with page-absolute origin: native table cells
     *  are frame-relative, so overlap/order oracles must
     *  accumulate frame offsets (absent defaults to NATIVE). */
    private record PlacedText(JRPrintText text, int x, int y) {
    }

    private static void collectPlaced(
            List<JRPrintElement> elements, int offsetX,
            int offsetY, List<PlacedText> out) {
        for (JRPrintElement element : elements) {
            int x = offsetX + element.getX();
            int y = offsetY + element.getY();
            if (element instanceof JRPrintText text
                    && text.getFullText() != null
                    && !text.getFullText().isBlank()) {
                out.add(new PlacedText(text, x, y));
            } else if (element instanceof JRPrintFrame frame) {
                collectPlaced(frame.getElements(), x, y, out);
            }
        }
    }

    private static List<List<String>> pages(JasperPrint print) {
        List<List<String>> out = new ArrayList<>();
        for (var page : print.getPages()) {
            List<JRPrintText> texts = new ArrayList<>();
            collectTexts(page.getElements(), texts);
            out.add(texts.stream().map(JRPrintText::getFullText)
                    .toList());
        }
        return out;
    }

    private static int pageOf(List<List<String>> pages, String needle) {
        for (int i = 0; i < pages.size(); i++) {
            if (pages.get(i).stream().anyMatch(t -> t.contains(needle))) {
                return i;
            }
        }
        return -1;
    }

    @Test
    void newPagePerGroupSeparatesMasters() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.addAll(rows("HD-001", 3, 1000000));
        rows.addAll(rows("HD-002", 3, 500000));
        JasperPrint print = renderer.fill(
                def("NEW_PAGE_PER_GROUP"), rows, Map.of());
        List<List<String>> pages = pages(print);
        assertTrue(pageOf(pages, "Cộng chứng từ HD-001")
                < pageOf(pages, "Khách hàng: Khách HD-002"),
                "master sau phai sang trang moi: " + pages);
        for (List<String> page : pages) {
            assertTrue(page.contains("PAGEHDR"),
                    "page header moi trang");
            assertTrue(!(page.stream().anyMatch(
                    t -> t.contains("Cộng chứng từ HD-001"))
                    && page.stream().anyMatch(
                    t -> t.contains("Khách HD-002"))),
                    "khong break giua trang");
        }
        assertEquals(6, pages.stream().flatMap(List::stream)
                .filter(t -> t.startsWith("ITEM-")).count());
    }

    @Test
    void defaultMasterDetailIsNewPageAndContinuousJoins()
            throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.addAll(rows("HD-001", 3, 1000000));
        rows.addAll(rows("HD-002", 3, 500000));
        List<List<String>> defPages = pages(
                renderer.fill(def(null), rows, Map.of()));
        assertTrue(pageOf(defPages, "Cộng chứng từ HD-001")
                < pageOf(defPages, "Khách HD-002"),
                "mac dinh master-detail khong break giua trang");
        List<List<String>> cont = pages(renderer.fill(
                def("CONTINUOUS"), rows, Map.of()));
        assertEquals(pageOf(cont, "Cộng chứng từ HD-001"),
                pageOf(cont, "Khách HD-002"),
                "CONTINUOUS noi tiep cung trang");
    }

    @Test
    void keepTogetherMovesWholeSmallMaster() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.addAll(rows("HD-001", 28, 100000));
        rows.addAll(rows("HD-002", 2, 500000));
        List<List<String>> pages = pages(renderer.fill(
                def("KEEP_TOGETHER"), rows, Map.of()));
        assertEquals(pageOf(pages, "Khách HD-002"),
                pageOf(pages, "Cộng chứng từ HD-002"),
                "master nho khong bi cat doi");
        assertEquals(30, pages.stream().flatMap(List::stream)
                .filter(t -> t.startsWith("ITEM-")).count());
    }

    @Test
    void longMasterSplitsWithRepeatedHeader() throws Exception {
        List<Map<String, Object>> rows = rows("HD-LONG", 80, 100000);
        List<List<String>> pages = pages(renderer.fill(
                def("NEW_PAGE_PER_GROUP"), rows, Map.of()));
        assertTrue(pages.size() >= 2);
        for (List<String> page : pages) {
            if (page.stream().anyMatch(t -> t.startsWith("ITEM-"))) {
                assertTrue(page.contains("HDRITEM"),
                        "trang tiep theo lap header cot");
            }
        }
        assertEquals(80, pages.stream().flatMap(List::stream)
                .filter(t -> t.startsWith("ITEM-")).count());
        assertTrue(pages.stream().flatMap(List::stream)
                .anyMatch(t -> t.contains("Cộng chứng từ HD-LONG")));
    }

    @Test
    void writePolicyArtifactsWhenRequested() throws Exception {
        String dir = System.getProperty("report.shots");
        if (dir == null) return;
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.addAll(rows("HD-001", 3, 1000000));
        rows.addAll(rows("HD-002", 15, 500000));
        java.nio.file.Path out = java.nio.file.Path.of(dir);
        java.nio.file.Files.createDirectories(out);
        for (String policy : List.of("CONTINUOUS",
                "NEW_PAGE_PER_GROUP", "KEEP_TOGETHER")) {
            java.nio.file.Files.write(out.resolve(
                    policy.toLowerCase() + ".pdf"),
                    renderer.render(def(policy), rows, Map.of(),
                            JasperReportRenderer.Format.PDF));
        }
    }

    @Test
    void repeatHeaderFalseKeepsColumnHeaderUnderCustomer()
            throws Exception {
        Map<String, Object> def = def("NEW_PAGE_PER_GROUP");
        @SuppressWarnings("unchecked")
        Map<String, Object> group = new LinkedHashMap<>(
                ((List<Map<String, Object>>) def.get("groups"))
                        .get(0));
        group.put("repeatHeader", false);
        def.put("groups", List.of(group));
        JasperPrint print = renderer.fill(def,
                rows("HD-LONG", 80, 100000), Map.of());
        for (var page : print.getPages()) {
            Integer customerY = null;
            Integer headerY = null;
            List<PlacedText> placed = new ArrayList<>();
            collectPlaced(page.getElements(), 0, 0, placed);
            for (PlacedText pl : placed) {
                if (pl.text().getFullText()
                        .contains("Khách hàng:")) {
                    customerY = pl.y();
                }
                if ("HDRITEM".equals(pl.text().getFullText())) {
                    headerY = pl.y();
                }
            }
            if (customerY != null && headerY != null) {
                assertTrue(headerY > customerY,
                        "header cot duoi Khach hang");
            }
        }
    }

    @Test
    void validatorRejectsUnknownPolicy() {
        var errors = new ReportDefinitionValidator()
                .validate(def("SIDEWAYS"));
        assertTrue(errors.stream().anyMatch(
                e -> "REPORT_GROUP_PAGE_BREAK".equals(e.code())),
                "policy la phai fail-closed: " + errors);
        Map<String, Object> contra = def("CONTINUOUS");
        @SuppressWarnings("unchecked")
        Map<String, Object> g = new LinkedHashMap<>(
                ((List<Map<String, Object>>) contra.get("groups"))
                        .get(0));
        g.put("startNewPage", true);
        g.put("pageBreakPolciy", "CONTINUOUS");
        contra.put("groups", List.of(g));
        var contraErrors = new ReportDefinitionValidator()
                .validate(contra);
        assertTrue(contraErrors.stream().filter(
                e -> "REPORT_GROUP_PAGE_BREAK".equals(e.code()))
                .count() >= 2,
                "mau thuan + typo phai fail-closed: "
                        + contraErrors);
    }

    @Test
    void exportsKeepMastersAndTotals() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.addAll(rows("HD-001", 3, 1000000));
        rows.addAll(rows("HD-002", 3, 500000));
        for (JasperReportRenderer.Format format
                : JasperReportRenderer.Format.values()) {
            byte[] bytes = renderer.render(
                    def("NEW_PAGE_PER_GROUP"), rows, Map.of(),
                    format);
            assertTrue(bytes.length > (format
                    == JasperReportRenderer.Format.CSV
                    || format == JasperReportRenderer.Format.TEXT
                    ? 10 : 1000),
                    format + " rong");
            if (format == JasperReportRenderer.Format.HTML
                    || format == JasperReportRenderer.Format.CSV
                    || format == JasperReportRenderer.Format.TEXT
                    || format == JasperReportRenderer.Format.RTF) {
                String text = new String(bytes,
                        StandardCharsets.UTF_8);
                assertTrue(text.contains("HD-001")
                        && text.contains("HD-002"),
                        format + " thieu master");
            } else if (format == JasperReportRenderer.Format.PNG) {
                assertEquals((byte) 0x89, bytes[0]);
            } else if (format != JasperReportRenderer.Format.PDF) {
                StringBuilder xml = new StringBuilder();
                try (ZipInputStream zip = new ZipInputStream(
                        new java.io.ByteArrayInputStream(bytes))) {
                    var entry = zip.getNextEntry();
                    while (entry != null) {
                        xml.append(new String(zip.readAllBytes(),
                                StandardCharsets.UTF_8));
                        entry = zip.getNextEntry();
                    }
                }
                assertTrue(xml.toString().contains("HD-001")
                        && xml.toString().contains("HD-002"),
                        format + " thieu master");
            }
        }
    }
}
