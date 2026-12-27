package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression phan trang/du lieu lon (QA 2026-12-25): renderer dung
 * chung cho nhieu definition co footer aggregate, repeatHeader
 * true/false, merge page-header/summary khong de chu, group khong
 * orphan/widow, text dai/khong khoang trang khong mat duoi, XLSX
 * khong formula song. Ban do 1k/10k/100k o evidence QA, khong dua
 * vao suite mac dinh.
 */
class ReportPaginationRegressionTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer(
                    new JasperReportRenderer.Limits(
                            100_000, 60_000, 50 * 1024 * 1024, 1_000));

    static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    static Map<String, Object> field(String k, String t) {
        return Map.of("key", k, "label", k, "type", t);
    }

    static Map<String, Object> base(String key) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("schemaVersion", 1);
        d.put("key", key);
        d.put("name", "QA phan trang");
        d.put("locale", "vi-VN");
        d.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        return d;
    }

    static Map<String, Object> el(String key, String type, String text,
                                  double x, double y, double w, double h) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key);
        e.put("type", type);
        if (text != null) {
            e.put("text", text);
        }
        e.put("x", mm(x));
        e.put("y", mm(y));
        e.put("width", mm(w));
        e.put("height", mm(h));
        return e;
    }

    static Map<String, Object> fieldEl(String key, String ref, double x,
                                       double w, String fmt) {
        Map<String, Object> e = el(key, "FIELD", null, x, 0, w, 6);
        if (fmt != null) {
            e.put("format", fmt);
        }
        e.put("expression", ref.startsWith("V:")
                ? Map.of("kind", "VARIABLE", "ref", ref.substring(2))
                : Map.of("kind", "FIELD", "ref", ref));
        return e;
    }

    static Map<String, Object> band(String key, String type, double h,
                                    List<?> els) {
        return Map.of("key", key, "type", type, "height", mm(h),
                "elements", els);
    }

    static Map<String, Object> tableDef(String key, boolean repeat,
                                        boolean pageHeader,
                                        boolean summary) {
        Map<String, Object> d = base(key);
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 100000,
                "fields", List.of(field("code", "STRING"),
                        field("desc", "STRING"),
                        field("amount", "MONEY"))));
        Map<String, Object> table = el("tbl", "TABLE", null, 0, 0, 186, 6);
        // Pagination/estimate oracle is flatten lowering;
        // absent defaults to the native component now.
        table.put("table", Map.of("engine", "FLATTEN",
                "repeatHeader", repeat, "columns",
                List.of(
                        Map.of("key", "code", "label", "HDRCODE",
                                "width", mm(40), "expression",
                                Map.of("kind", "FIELD", "ref", "code")),
                        Map.of("key", "desc", "label", "HDRDESC",
                                "width", mm(100), "expression",
                                Map.of("kind", "FIELD", "ref", "desc")),
                        Map.of("key", "amount", "label", "HDRAMT",
                                "width", mm(46), "align", "RIGHT",
                                "format", "#,##0", "expression",
                                Map.of("kind", "FIELD", "ref", "amount"),
                                "footerExpression",
                                Map.of("kind", "FUNCTION",
                                        "function", "SUM", "args",
                                        List.of(Map.of("kind", "FIELD",
                                                "ref", "amount")))))));
        List<Object> bands = new ArrayList<>();
        bands.add(band("title", "TITLE", 10,
                List.of(el("t", "TEXT", "TITLEX", 0, 0, 186, 8))));
        if (pageHeader) {
            bands.add(band("ph", "PAGE_HEADER", 10,
                    List.of(el("phx", "TEXT", "PAGEHDRX", 0, 0, 186, 8))));
        }
        bands.add(band("detail", "DETAIL", 6, List.of(table)));
        if (summary) {
            bands.add(band("summary", "SUMMARY", 10,
                    List.of(el("sx", "TEXT", "SUMMARYX", 0, 0, 186, 8))));
        }
        bands.add(band("pf", "PAGE_FOOTER", 10, List.of(
                el("pfx", "TEXT", "PAGEFTRX", 0, 0, 100, 8),
                el("pn", "PAGE_NUMBER", null, 130, 0, 56, 8))));
        d.put("bands", bands);
        return d;
    }

    static List<Map<String, Object>> rows(int n) {
        List<Map<String, Object>> r = new ArrayList<>(n);
        for (int i = 1; i <= n; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", String.format("ROW-%06d", i));
            m.put("desc", "Hàng hoá tiếng Việt số " + i);
            m.put("amount", new BigDecimal(i));
            r.add(m);
        }
        return r;
    }

    /** Native table cells live inside JRPrintFrame: recurse
     *  so content assertions see them under the absent=NATIVE
     *  default as well as flatten. Frame-child coordinates
     *  stay frame-relative; geometry oracles stamp FLATTEN
     *  or accumulate offsets instead. */
    static void collectTexts(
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

    static List<JRPrintText> texts(JasperPrint p, int i) {
        List<JRPrintText> out = new ArrayList<>();
        collectTexts(p.getPages().get(i).getElements(), out);
        return out;
    }

    static List<String> pageTexts(JasperPrint p, int i) {
        return texts(p, i).stream().map(JRPrintText::getFullText).toList();
    }

    static String allText(JasperPrint p) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < p.getPages().size(); i++) {
            pageTexts(p, i).forEach(t -> s.append(t).append('\n'));
        }
        return s.toString();
    }

    static int count(String hay, String needle) {
        int c = 0;
        int i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) {
            c++;
            i += needle.length();
        }
        return c;
    }

    @Test
    void rendererReuseAndRepeatHeader() throws Exception {
        // Cung mot renderer, hai definition khac nhau cung co footer
        // SUM: truoc day lan hai loi "Variable not found footer_sum".
        JasperPrint repeated = renderer.fill(
                tableDef("qa-rep-true", true, false, false),
                rows(300), Map.of());
        JasperPrint once = renderer.fill(
                tableDef("qa-rep-false", false, false, false),
                rows(300), Map.of());
        for (JasperPrint p : List.of(repeated, once)) {
            List<String> codes = new ArrayList<>();
            for (int i = 0; i < p.getPages().size(); i++) {
                pageTexts(p, i).stream()
                        .filter(s -> s.startsWith("ROW-"))
                        .forEach(codes::add);
            }
            List<String> expected = new ArrayList<>();
            for (int i = 1; i <= 300; i++) {
                expected.add(String.format("ROW-%06d", i));
            }
            assertEquals(expected, codes,
                    "khong mat/trung/dao thu tu dong");
            assertTrue(allText(p).contains("45.150"), "tong chan bang");
        }
        long hdrRepeated = 0;
        for (int i = 0; i < repeated.getPages().size(); i++) {
            if (pageTexts(repeated, i).contains("HDRCODE")) {
                hdrRepeated++;
            }
            assertTrue(pageTexts(repeated, i).contains("PAGEFTRX"),
                    "page footer moi trang");
        }
        assertEquals(repeated.getPages().size(), hdrRepeated,
                "repeatHeader=true: tieu de cot moi trang");
        assertEquals(1, count(allText(once), "HDRCODE"),
                "repeatHeader=false: tieu de cot chi trang dau");
    }

    @Test
    void concurrentCompileDistinctDefinitions() throws Exception {
        // Bulkhead cho phep render song song: compile nhieu definition
        // co footer aggregate cung luc khong duoc lan state.
        var pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            List<java.util.concurrent.Future<String>> futures =
                    new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                int n = i;
                futures.add(pool.submit(() -> allText(renderer.fill(
                        tableDef("qa-concurrent-" + n, n % 2 == 0,
                                false, false),
                        rows(50), Map.of()))));
            }
            for (var f : futures) {
                assertTrue(f.get(60,
                        java.util.concurrent.TimeUnit.SECONDS)
                        .contains("1.275"), "tong footer song song");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void mergedHeaderSummaryDoNotOverlap() throws Exception {
        JasperPrint p = renderer.fill(
                tableDef("qa-merge", true, true, true),
                rows(200), Map.of());
        assertEquals(p.getPages().size(),
                count(allText(p), "PAGEHDRX"), "page header moi trang");
        assertTrue(allText(p).contains("SUMMARYX"));
        assertTrue(allText(p).contains("20.100"), "tong sau summary");
        for (int i = 0; i < p.getPages().size(); i++) {
            List<JRPrintText> ts = texts(p, i);
            for (int a = 0; a < ts.size(); a++) {
                for (int b = a + 1; b < ts.size(); b++) {
                    JRPrintText x = ts.get(a);
                    JRPrintText y = ts.get(b);
                    int ox = Math.min(x.getX() + x.getWidth(),
                            y.getX() + y.getWidth())
                            - Math.max(x.getX(), y.getX());
                    int oy = Math.min(x.getY() + x.getHeight(),
                            y.getY() + y.getHeight())
                            - Math.max(x.getY(), y.getY());
                    assertFalse(ox > 2 && oy > 2,
                            "de chu trang " + i + ": " + x.getFullText()
                                    + " x " + y.getFullText());
                }
            }
        }
    }

    @Test
    void groupHeaderFooterNotOrphaned() throws Exception {
        Map<String, Object> d = base("qa-group-orphan");
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 100000,
                "sort", List.of(Map.of("field", "grp",
                        "direction", "ASC")),
                "fields", List.of(field("grp", "STRING"),
                        field("code", "STRING"),
                        field("amount", "MONEY"))));
        d.put("groups", List.of(Map.of("key", "byGrp", "field", "grp",
                "repeatHeader", false)));
        d.put("variables", List.of(
                Map.of("key", "grpSum", "calculation", "SUM",
                        "resetScope", "GROUP", "resetGroup", "byGrp",
                        "expression",
                        Map.of("kind", "FIELD", "ref", "amount")),
                Map.of("key", "grand", "calculation", "SUM",
                        "resetScope", "REPORT", "expression",
                        Map.of("kind", "FIELD", "ref", "amount"))));
        Map<String, Object> gh = new LinkedHashMap<>(band("gh",
                "GROUP_HEADER", 8,
                List.of(fieldEl("g", "grp", 0, 186, null))));
        gh.put("groupKey", "byGrp");
        Map<String, Object> gf = new LinkedHashMap<>(band("gf",
                "GROUP_FOOTER", 8, List.of(
                        el("l", "TEXT", "SUBTOTALX", 0, 0, 60, 6),
                        fieldEl("s", "V:grpSum", 60, 60, "#,##0"))));
        gf.put("groupKey", "byGrp");
        d.put("bands", List.of(gh,
                band("detail", "DETAIL", 6, List.of(
                        fieldEl("cd", "code", 0, 60, null),
                        fieldEl("am", "amount", 60, 40, "#,##0"))),
                gf,
                band("summary", "SUMMARY", 8, List.of(
                        el("gl", "TEXT", "GRANDX", 0, 0, 60, 6),
                        fieldEl("gt", "V:grand", 60, 60, "#,##0")))));
        for (int first = 30; first <= 55; first++) {
            List<Map<String, Object>> r = new ArrayList<>();
            for (int i = 1; i <= first; i++) {
                r.add(Map.of("grp", "GRP-A", "code", "A-" + i,
                        "amount", new BigDecimal(10)));
            }
            for (int i = 1; i <= 5; i++) {
                r.add(Map.of("grp", "GRP-B", "code", "B-" + i,
                        "amount", new BigDecimal(100)));
            }
            JasperPrint p = renderer.fill(d, r, Map.of());
            for (int i = 0; i < p.getPages().size(); i++) {
                List<String> tx = pageTexts(p, i);
                assertFalse(!tx.isEmpty()
                                && (tx.get(tx.size() - 1).equals("GRP-A")
                                || tx.get(tx.size() - 1).equals("GRP-B")),
                        "group header mo coi cuoi trang, first=" + first);
                assertFalse(!tx.isEmpty()
                                && tx.get(0).equals("SUBTOTALX"),
                        "group footer mo coi dau trang, first=" + first);
            }
            int grand = first * 10 + 500;
            assertTrue(allText(p).contains(grand >= 1000
                            ? (grand / 1000) + "."
                                    + String.format("%03d", grand % 1000)
                            : String.valueOf(grand)),
                    "grand total first=" + first);
        }
    }

    @Test
    void longTextAndNumbersNotClipped() throws Exception {
        String longVn = ("Mô tả hàng hoá tiếng Việt có dấu đầy đủ, "
                + "kiểm tra xuống dòng và không cắt cụt nội dung. ")
                .repeat(5) + "ĐUÔI-DÀI-XYZ";
        String noSpace = "x".repeat(580) + "ĐUÔIKHÔNGCÁCHXYZ";
        List<Map<String, Object>> r = new ArrayList<>();
        for (int i = 1; i <= 60; i++) {
            Map<String, Object> m = new HashMap<>();
            m.put("code", String.format("ROW-%06d", i));
            m.put("desc", i <= 30 ? longVn + " " + i : noSpace);
            m.put("amount", i == 1
                    ? new BigDecimal("123456789012345")
                    : i == 2 ? new BigDecimal("-98765432109876")
                    : i == 3 ? null : new BigDecimal(i));
            r.add(m);
        }
        JasperPrint p = renderer.fill(
                tableDef("qa-long", true, false, false), r, Map.of());
        String txt = allText(p);
        assertEquals(30, count(txt, "ĐUÔI-DÀI-XYZ"));
        assertEquals(30, count(txt, "ĐUÔIKHÔNGCÁCHXYZ"));
        assertTrue(txt.contains("123.456.789.012.345"), "so lon");
        assertTrue(txt.contains("-98.765.432.109.876"), "so am");

        // Text tinh dai trong hop hep cung khong bi cat im lang.
        Map<String, Object> d = base("qa-static-long");
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 100,
                "fields", List.of(field("code", "STRING"))));
        d.put("bands", List.of(
                band("title", "TITLE", 10, List.of(el("t", "TEXT",
                        "TIÊU ĐỀ TĨNH RẤT DÀI ".repeat(10)
                                + "ĐUÔI-TĨNH-XYZ",
                        0, 0, 30, 8))),
                band("detail", "DETAIL", 6,
                        List.of(fieldEl("c", "code", 0, 60, null)))));
        JasperPrint sp = renderer.fill(d,
                List.of(Map.of("code", "S1")), Map.of());
        assertTrue(allText(sp).contains("ĐUÔI-TĨNH-XYZ"),
                "duoi text tinh con nguyen");
    }

    @Test
    void xlsxParseBackNoLiveFormula() throws Exception {
        List<Map<String, Object>> r = rows(200);
        r.get(0).put("desc", "=HYPERLINK(\"http://evil.example\",\"x\")");
        r.get(1).put("desc", "+2+2");
        r.get(2).put("desc", "@SUM(1+1)");
        byte[] xlsx = renderer.render(
                tableDef("qa-xlsx", true, false, false), r, Map.of(),
                JasperReportRenderer.Format.XLSX);
        StringBuilder xml = new StringBuilder();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(xlsx))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                if (e.getName().endsWith(".xml")) {
                    xml.append(new String(in.readAllBytes(),
                            StandardCharsets.UTF_8));
                }
            }
        }
        assertFalse(xml.toString().contains("<f>"),
                "khong cong thuc Excel song");
        assertTrue(xml.toString().contains("&apos;=HYPERLINK"),
                "formula injection bi vo hieu bang dau nhay");
        var matcher = java.util.regex.Pattern
                .compile("ROW-\\d{6}").matcher(xml);
        TreeSet<String> ids = new TreeSet<>();
        while (matcher.find()) {
            ids.add(matcher.group());
        }
        assertEquals(200, ids.size(), "XLSX khong mat dong");
    }
}
