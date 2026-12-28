package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportRenderService;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static com.example.spike.report.ReportPaginationRegressionTest.allText;
import static com.example.spike.report.ReportPaginationRegressionTest.band;
import static com.example.spike.report.ReportPaginationRegressionTest.base;
import static com.example.spike.report.ReportPaginationRegressionTest.count;
import static com.example.spike.report.ReportPaginationRegressionTest.el;
import static com.example.spike.report.ReportPaginationRegressionTest.field;
import static com.example.spike.report.ReportPaginationRegressionTest.fieldEl;
import static com.example.spike.report.ReportPaginationRegressionTest.mm;
import static com.example.spike.report.ReportPaginationRegressionTest.pageTexts;
import static com.example.spike.report.ReportPaginationRegressionTest.rows;
import static com.example.spike.report.ReportPaginationRegressionTest.tableDef;
import static com.example.spike.report.ReportPaginationRegressionTest.texts;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * QA phan trang / du lieu lon / text layout (2026-12-25, cum rieng).
 * Bo sung tren ReportPaginationRegressionTest: ma tran headerMode,
 * orphan khi dong stretch cao, summary/group-footer tach trang,
 * denominator bien, torture text/cot, parse-back PDF/XLSX/DOCX,
 * governor. Test nang (1k/10k/100k, anh) chi chay khi
 * -Dqa.pagination.heavy=true de suite mac dinh khong cham.
 */
class ReportPaginationQa20261225Test {

    private final JasperReportRenderer big = new JasperReportRenderer(
            new JasperReportRenderer.Limits(
                    100_000, 120_000, 100 * 1024 * 1024, 1_000));
    private final JasperReportRenderer standard =
            new JasperReportRenderer();

    // ---------- helpers ----------

    static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    static Map<String, Object> vref(String ref) {
        return Map.of("kind", "VARIABLE", "ref", ref);
    }

    static Map<String, Object> fn(String f, Map<String, Object> arg) {
        return Map.of("kind", "FUNCTION", "function", f,
                "args", List.of(arg));
    }

    static Map<String, Object> bin(String op, Map<String, Object> a,
                                   Map<String, Object> b) {
        return Map.of("kind", "BINARY", "operator", op,
                "args", List.of(a, b));
    }

    static Map<String, Object> col(String key, String label, double w,
                                   Map<String, Object> expr,
                                   String format) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("key", key);
        c.put("label", label);
        c.put("width", mm(w));
        if (format != null) {
            c.put("format", format);
            c.put("align", "RIGHT");
        }
        c.put("expression", expr);
        return c;
    }

    static Map<String, Object> tableEl(String headerMode,
                                       List<Map<String, Object>> cols) {
        Map<String, Object> t = el("tbl", "TABLE", null, 0, 0, 186, 6);
        Map<String, Object> table = new LinkedHashMap<>();
        // Pagination QA oracle (visual order/overlap/
        // estimate) is flatten lowering; absent defaults
        // to the native component now.
        table.put("engine", "FLATTEN");
        if (headerMode != null) {
            table.put("headerMode", headerMode);
            table.put("repeatHeader", "REPEAT".equals(headerMode));
        }
        table.put("columns", cols);
        t.put("table", table);
        return t;
    }

    static List<Map<String, Object>> stdCols() {
        Map<String, Object> amount = col("amount", "HDRAMT", 46,
                fld("amount"), "#,##0");
        amount.put("footerExpression", fn("SUM", fld("amount")));
        return List.of(
                col("code", "HDRCODE", 40, fld("code"), null),
                col("desc", "HDRDESC", 100, fld("desc"), null),
                amount);
    }

    static Map<String, Object> stdDataset() {
        return Map.of("sourceType", "RECORD_TYPE", "sourceKey", "x",
                "maxRows", 100000,
                "fields", List.of(field("code", "STRING"),
                        field("desc", "STRING"),
                        field("amount", "MONEY")));
    }

    /** Texts of a page sorted visually (y, then x). */
    static List<JRPrintText> visual(JasperPrint p, int i) {
        List<JRPrintText> ts = new ArrayList<>(texts(p, i));
        ts.sort(Comparator.comparingInt(JRPrintText::getY)
                .thenComparingInt(JRPrintText::getX));
        return ts;
    }

    static List<String> visualTexts(JasperPrint p, int i) {
        return visual(p, i).stream().map(JRPrintText::getFullText)
                .toList();
    }

    static List<String> codesOf(JasperPrint p) {
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < p.getPages().size(); i++) {
            pageTexts(p, i).stream()
                    .filter(s -> s.matches("ROW-\\d{6}"))
                    .forEach(codes::add);
        }
        return codes;
    }

    static List<String> expectedCodes(int n) {
        List<String> e = new ArrayList<>(n);
        for (int i = 1; i <= n; i++) {
            e.add(String.format("ROW-%06d", i));
        }
        return e;
    }

    static void assertNoOverlap(JasperPrint p, String label) {
        for (int i = 0; i < p.getPages().size(); i++) {
            List<JRPrintText> ts = texts(p, i);
            for (int a = 0; a < ts.size(); a++) {
                for (int b = a + 1; b < ts.size(); b++) {
                    JRPrintText x = ts.get(a);
                    JRPrintText y = ts.get(b);
                    if (x.getFullText() == null
                            || x.getFullText().isBlank()
                            || y.getFullText() == null
                            || y.getFullText().isBlank()) {
                        continue;
                    }
                    int ox = Math.min(x.getX() + x.getWidth(),
                            y.getX() + y.getWidth())
                            - Math.max(x.getX(), y.getX());
                    int oy = Math.min(x.getY() + x.getHeight(),
                            y.getY() + y.getHeight())
                            - Math.max(x.getY(), y.getY());
                    assertFalse(ox > 2 && oy > 2,
                            label + " de chu trang " + (i + 1) + ": '"
                                    + abbrev(x.getFullText()) + "' x '"
                                    + abbrev(y.getFullText()) + "'");
                }
            }
        }
    }

    static String abbrev(String s) {
        return s == null ? "null"
                : s.length() > 40 ? s.substring(0, 40) + "…" : s;
    }

    static Map<String, String> unzip(byte[] zip) throws Exception {
        Map<String, String> out = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                out.put(e.getName(), new String(in.readAllBytes(),
                        StandardCharsets.UTF_8));
            }
        }
        return out;
    }

    static TreeSet<String> idsIn(String text) {
        TreeSet<String> ids = new TreeSet<>();
        Matcher m = Pattern.compile("ROW-\\d{6}").matcher(text);
        while (m.find()) {
            ids.add(m.group());
        }
        return ids;
    }

    // ---------- headerMode matrix ----------

    @Test
    void headerModeMatrix() throws Exception {
        for (String mode : List.of("REPEAT", "FIRST", "NONE")) {
            for (boolean title : new boolean[]{true, false}) {
                for (boolean pageHeader : new boolean[]{true, false}) {
                    Map<String, Object> d = base(
                            "qa-hdr-" + mode + title + pageHeader);
                    d.put("dataset", stdDataset());
                    List<Object> bands = new ArrayList<>();
                    if (title) {
                        bands.add(band("title", "TITLE", 10, List.of(
                                el("t", "TEXT", "TITLEX", 0, 0, 186, 8))));
                    }
                    if (pageHeader) {
                        bands.add(band("ph", "PAGE_HEADER", 10,
                                List.of(el("phx", "TEXT", "PAGEHDRX",
                                        0, 0, 186, 8))));
                    }
                    bands.add(band("detail", "DETAIL", 6,
                            List.of(tableEl(mode, stdCols()))));
                    bands.add(band("pf", "PAGE_FOOTER", 10, List.of(
                            el("pfx", "TEXT", "PAGEFTRX", 0, 0, 100, 8),
                            el("pn", "PAGE_NUMBER", null, 130, 0, 56, 8))));
                    d.put("bands", bands);
                    JasperPrint p = big.fill(d, rows(200), Map.of());
                    int pages = p.getPages().size();
                    assertTrue(pages > 2, "can nhieu trang: " + pages);
                    assertEquals(expectedCodes(200), codesOf(p),
                            mode + " title=" + title + " ph=" + pageHeader);
                    int hdrPages = 0;
                    for (int i = 0; i < pages; i++) {
                        List<String> tx = pageTexts(p, i);
                        if (tx.contains("HDRCODE")) {
                            hdrPages++;
                        }
                        assertEquals(pageHeader, tx.contains("PAGEHDRX"),
                                "page header trang " + i);
                        assertEquals(title && i == 0,
                                tx.contains("TITLEX"),
                                "title chi trang 1, trang " + i);
                        assertTrue(tx.contains("PAGEFTRX"),
                                "page footer trang " + i);
                    }
                    int expected = switch (mode) {
                        case "REPEAT" -> pages;
                        case "FIRST" -> 1;
                        default -> 0;
                    };
                    assertEquals(expected, hdrPages,
                            mode + " title=" + title + " ph=" + pageHeader
                                    + " pages=" + pages);
                    if ("FIRST".equals(mode)) {
                        assertTrue(pageTexts(p, 0).contains("HDRCODE"),
                                "FIRST o trang 1");
                    }
                    assertNoOverlap(p, "header " + mode);
                    System.out.printf(
                            "HDR mode=%s title=%s pageHeader=%s pages=%d hdrPages=%d%n",
                            mode, title, pageHeader, pages, hdrPages);
                }
            }
        }
    }

    // ---------- group orphan with stretched rows ----------

    static Map<String, Object> groupTableDef(String key,
                                             boolean userGroupFooter,
                                             boolean tableGroupFooter) {
        Map<String, Object> d = base(key);
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 100000,
                "sort", List.of(Map.of("field", "grp",
                        "direction", "ASC")),
                "fields", List.of(field("grp", "STRING"),
                        field("code", "STRING"),
                        field("desc", "STRING"),
                        field("amount", "MONEY"))));
        d.put("groups", List.of(Map.of("key", "byGrp", "field", "grp",
                "repeatHeader", false)));
        Map<String, Object> amount = col("amount", "HDRAMT", 46,
                fld("amount"), "#,##0");
        amount.put("footerExpression", fn("SUM", fld("amount")));
        if (tableGroupFooter) {
            amount.put("groupFooterExpression",
                    fn("SUM", fld("amount")));
        }
        Map<String, Object> gh = new LinkedHashMap<>(band("gh",
                "GROUP_HEADER", 8,
                List.of(fieldEl("g", "grp", 0, 186, null))));
        gh.put("groupKey", "byGrp");
        List<Object> bands = new ArrayList<>();
        bands.add(band("title", "TITLE", 10,
                List.of(el("t", "TEXT", "TITLEX", 0, 0, 186, 8))));
        bands.add(gh);
        bands.add(band("detail", "DETAIL", 6, List.of(tableEl("REPEAT",
                List.of(col("code", "HDRCODE", 40, fld("code"), null),
                        col("desc", "HDRDESC", 100, fld("desc"), null),
                        amount)))));
        if (userGroupFooter) {
            Map<String, Object> gf = new LinkedHashMap<>(band("gf",
                    "GROUP_FOOTER", 8, List.of(
                            el("l", "TEXT", "SUBTOTALX", 0, 0, 60, 6))));
            gf.put("groupKey", "byGrp");
            bands.add(gf);
        }
        bands.add(band("summary", "SUMMARY", 10,
                List.of(el("sx", "TEXT", "SUMMARYX", 0, 0, 186, 8))));
        bands.add(band("pf", "PAGE_FOOTER", 10, List.of(
                el("pfx", "TEXT", "PAGEFTRX", 0, 0, 100, 8),
                el("pn", "PAGE_NUMBER", null, 130, 0, 56, 8))));
        d.put("bands", bands);
        return d;
    }

    static List<Map<String, Object>> groupRows(int first, int second,
                                               int descRepeat) {
        List<Map<String, Object>> r = new ArrayList<>();
        String desc = "Mô tả dài tiếng Việt để dòng cao lên khi xuống "
                + "dòng trong cột hẹp, kiểm tra ngắt trang. ";
        for (int i = 1; i <= first; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("grp", "GRP-A");
            m.put("code", String.format("ROW-%06d", i));
            m.put("desc", desc.repeat(descRepeat) + "A" + i);
            m.put("amount", new BigDecimal(10));
            r.add(m);
        }
        for (int i = 1; i <= second; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("grp", "GRP-B");
            m.put("code", String.format("ROW-%06d", first + i));
            m.put("desc", desc.repeat(descRepeat) + "B" + i);
            m.put("amount", new BigDecimal(100));
            r.add(m);
        }
        return r;
    }

    @Test
    void groupOrphanWithStretchedRowsAndMergedFooter()
            throws Exception {
        // Sweep so dong nhom A + do cao dong: group header khong duoc
        // mo coi cuoi trang (khong co dong chi tiet nao cung trang
        // sau no), group footer (nhan nguoi dung + subtotal bang)
        // khong duoc tach nhau / mo coi dau trang.
        for (int descRepeat : new int[]{1, 3, 6}) {
            for (int first = 5; first <= 60; first++) {
                Map<String, Object> d = groupTableDef(
                        "qa-orphan-" + descRepeat, true, true);
                JasperPrint p = big.fill(d,
                        groupRows(first, 5, descRepeat), Map.of());
                assertEquals(expectedCodes(first + 5), codesOf(p),
                        "mat/trung dong first=" + first);
                for (int i = 0; i < p.getPages().size(); i++) {
                    List<String> tx = visualTexts(p, i);
                    // Bo page header/footer lap de xet than trang.
                    List<String> body = tx.stream()
                            .filter(s -> !s.equals("PAGEFTRX")
                                    && !s.matches("\\d+ / \\d+")
                                    && !s.equals("HDRCODE")
                                    && !s.equals("HDRDESC")
                                    && !s.equals("HDRAMT"))
                            .toList();
                    if (body.isEmpty()) {
                        continue;
                    }
                    String last = body.get(body.size() - 1);
                    assertFalse(last.equals("GRP-A")
                                    || last.equals("GRP-B"),
                            "group header mo coi cuoi trang "
                                    + (i + 1) + " first=" + first
                                    + " descRepeat=" + descRepeat
                                    + " bodyTail=" + body.subList(
                                            Math.max(0, body.size() - 4),
                                            body.size()));
                    // Nhan subtotal va so subtotal cung trang: so
                    // subtotal A = first*10, B = 500.
                    boolean hasLabel = tx.contains("SUBTOTALX");
                    if (hasLabel) {
                        // Moi trang co nhan phai co it nhat mot so
                        // tien footer (subtotal) cung trang.
                        long subA = first * 10L;
                        boolean hasSubtotalValue = tx.stream().anyMatch(
                                s -> s.equals(fmt(subA))
                                        || s.equals("500"));
                        assertTrue(hasSubtotalValue,
                                "SUBTOTALX tach khoi so subtotal trang "
                                        + (i + 1) + " first=" + first
                                        + " descRepeat=" + descRepeat
                                        + " tx=" + tx);
                    }
                    // Footer mo coi dau trang: phan tu than dau tien
                    // la SUBTOTALX ma trang truoc khong co dong nao
                    // cua nhom do thi van la widow can ghi nhan;
                    // o day chi cam khi dong cuoi cung cua nhom o
                    // trang truoc va footer don doc dau trang nay
                    // ma khong kem dong chi tiet nao.
                    if (body.get(0).equals("SUBTOTALX") && i > 0) {
                        fail("group footer widow dau trang " + (i + 1)
                                + " first=" + first + " descRepeat="
                                + descRepeat + " bodyHead="
                                + body.subList(0,
                                        Math.min(4, body.size())));
                    }
                }
            }
        }
        System.out.println("ORPHAN sweep PASS descRepeat=1,3,6 first=5..60");
    }

    static String fmt(long v) {
        return String.format(java.util.Locale.forLanguageTag("vi-VN"),
                "%,d", v).replace(',', '.');
    }

    @Test
    void summaryAndGrandTotalSamePageSweep() throws Exception {
        for (int descRepeat : new int[]{0, 2, 5}) {
            for (int n = 30; n <= 90; n++) {
                Map<String, Object> d = base("qa-summary-" + descRepeat);
                d.put("dataset", stdDataset());
                d.put("bands", List.of(
                        band("title", "TITLE", 10, List.of(
                                el("t", "TEXT", "TITLEX", 0, 0, 186, 8))),
                        band("detail", "DETAIL", 6,
                                List.of(tableEl("REPEAT", stdCols()))),
                        band("summary", "SUMMARY", 10, List.of(
                                el("sx", "TEXT", "SUMMARYX", 0, 0, 186,
                                        8))),
                        band("pf", "PAGE_FOOTER", 10, List.of(
                                el("pfx", "TEXT", "PAGEFTRX", 0, 0, 100,
                                        8),
                                el("pn", "PAGE_NUMBER", null, 130, 0, 56,
                                        8)))));
                List<Map<String, Object>> r = new ArrayList<>();
                String desc = "Dòng mô tả tiếng Việt dài để tăng chiều "
                        + "cao dòng khi ngắt trang. ";
                for (int i = 1; i <= n; i++) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("code", String.format("ROW-%06d", i));
                    m.put("desc", descRepeat == 0 ? "Ngắn " + i
                            : desc.repeat(descRepeat) + i);
                    m.put("amount", new BigDecimal(i));
                    r.add(m);
                }
                JasperPrint p = big.fill(d, r, Map.of());
                long total = (long) n * (n + 1) / 2;
                int summaryPage = -1;
                int totalPage = -1;
                for (int i = 0; i < p.getPages().size(); i++) {
                    List<String> tx = pageTexts(p, i);
                    if (tx.contains("SUMMARYX")) {
                        summaryPage = i;
                    }
                    if (tx.contains(fmt(total))) {
                        totalPage = i;
                    }
                }
                assertTrue(summaryPage >= 0, "thieu SUMMARYX n=" + n);
                assertEquals(summaryPage, totalPage,
                        "SUMMARYX tach khoi tong cuoi bang n=" + n
                                + " descRepeat=" + descRepeat
                                + " pages=" + p.getPages().size());
                assertNoOverlap(p, "summary n=" + n);
            }
        }
        System.out.println("SUMMARY sweep PASS n=30..90 descRepeat=0,2,5");
    }

    // ---------- percentage / totals denominators ----------

    static Map<String, Object> pctDef(String key, String calc,
                                      Map<String, Object> varExpr,
                                      Map<String, Object> pctExpr) {
        Map<String, Object> d = base(key);
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 100000,
                "sort", List.of(Map.of("field", "grp",
                        "direction", "ASC")),
                "fields", List.of(field("grp", "STRING"),
                        field("code", "STRING"),
                        field("amount", "MONEY"))));
        d.put("groups", List.of(Map.of("key", "byGrp", "field", "grp",
                "repeatHeader", false)));
        Map<String, Object> grpSum = new LinkedHashMap<>(Map.of(
                "key", "grpSum", "calculation", "SUM",
                "resetScope", "GROUP", "resetGroup", "byGrp",
                "evaluationTime", "GROUP",
                "expression", fld("amount")));
        Map<String, Object> grand = new LinkedHashMap<>();
        grand.put("key", "grand");
        grand.put("calculation", calc);
        grand.put("resetScope", "REPORT");
        grand.put("evaluationTime", "REPORT");
        grand.put("expression", varExpr);
        d.put("variables", List.of(grpSum, grand));
        Map<String, Object> gh = new LinkedHashMap<>(band("gh",
                "GROUP_HEADER", 8,
                List.of(fieldEl("g", "grp", 0, 186, null))));
        gh.put("groupKey", "byGrp");
        Map<String, Object> gf = new LinkedHashMap<>(band("gf",
                "GROUP_FOOTER", 8, List.of(
                        el("l", "TEXT", "SUBTOTALX", 0, 0, 40, 6),
                        fieldEl("s", "V:grpSum", 40, 40, "#,##0"),
                        el("p", "FIELD", null, 90, 0, 40, 6))));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> gfEls =
                (List<Map<String, Object>>) gf.get("elements");
        Map<String, Object> pctEl = new LinkedHashMap<>(gfEls.get(2));
        pctEl.put("format", "0.00%");
        pctEl.put("expression", pctExpr);
        gf.put("elements", List.of(gfEls.get(0), gfEls.get(1), pctEl));
        gf.put("groupKey", "byGrp");
        d.put("bands", List.of(gh,
                band("detail", "DETAIL", 6, List.of(
                        fieldEl("cd", "code", 0, 60, null),
                        fieldEl("am", "amount", 60, 40, "#,##0"))),
                gf,
                band("summary", "SUMMARY", 8, List.of(
                        el("gl", "TEXT", "GRANDX", 0, 0, 60, 6),
                        fieldEl("gt", "V:grand", 60, 60, "#,##0.00")))));
        return d;
    }

    static List<Map<String, Object>> pctRows(Object[][] data) {
        List<Map<String, Object>> r = new ArrayList<>();
        for (Object[] x : data) {
            Map<String, Object> m = new HashMap<>();
            m.put("grp", x[0]);
            m.put("code", x[1]);
            m.put("amount", x[2] == null ? null
                    : new BigDecimal(String.valueOf(x[2])));
            r.add(m);
        }
        return r;
    }

    @Test
    void percentageDenominatorEdges() throws Exception {
        Map<String, Object> divide = bin("DIVIDE", vref("grpSum"),
                vref("grand"));
        // Am + duong: A=-30, B=130, grand=100 -> -30% / 130%.
        JasperPrint neg = big.fill(
                pctDef("qa-pct-neg", "SUM", fld("amount"), divide),
                pctRows(new Object[][]{{"GRP-A", "A1", -30},
                        {"GRP-B", "B1", 130}}), Map.of());
        assertTrue(allText(neg).contains("-30,00%"),
                "pct am: " + allText(neg));
        assertTrue(allText(neg).contains("130,00%"),
                "pct >100: " + allText(neg));
        // Grand = 0 (A=50, B=-50): khong duoc crash / Infinity / NaN.
        JasperPrint zero = big.fill(
                pctDef("qa-pct-zero", "SUM", fld("amount"), divide),
                pctRows(new Object[][]{{"GRP-A", "A1", 50},
                        {"GRP-B", "B1", -50}}), Map.of());
        String zt = allText(zero);
        assertFalse(zt.contains("Infinity") || zt.contains("NaN")
                        || zt.contains("∞"),
                "chia 0 khong duoc in Infinity/NaN: " + zt);
        System.out.println("PCT zero-grand texts="
                + pageTexts(zero, 0));
        // Tat ca null: grand SUM=0, subtotal 0, pct trang/0 hop le.
        JasperPrint nulls = big.fill(
                pctDef("qa-pct-null", "SUM", fld("amount"), divide),
                pctRows(new Object[][]{{"GRP-A", "A1", null},
                        {"GRP-B", "B1", null}}), Map.of());
        assertFalse(allText(nulls).contains("NaN"),
                "null pct: " + allText(nulls));
        System.out.println("PCT all-null texts=" + pageTexts(nulls, 0));
        // COUNT tren truong text lam mau so: A co 1/4 dong -> 25%.
        // grpSum van SUM(amount)=10; grand=COUNT(code)=4; pct in
        // theo bieu thuc grpSum/grand se la 250% neu COUNT dung,
        // 0/blank neu COUNT text bi tinh 0.
        JasperPrint cnt = big.fill(
                pctDef("qa-pct-count", "COUNT", fld("code"), divide),
                pctRows(new Object[][]{{"GRP-A", "A1", 10},
                        {"GRP-B", "B1", 10}, {"GRP-B", "B2", 10},
                        {"GRP-B", "B3", 10}}), Map.of());
        System.out.println("PCT count-text texts=" + pageTexts(cnt, 0));
        assertTrue(allText(cnt).contains("250,00%"),
                "COUNT(code text)=4, grpSum A=10 -> 250%: "
                        + allText(cnt));
        // AVERAGE mau so co null: amount 10,null,20,70 -> avg 33.33;
        // grpSum A=30 -> 90,00%.
        JasperPrint avg = big.fill(
                pctDef("qa-pct-avg", "AVERAGE", fld("amount"), divide),
                pctRows(new Object[][]{{"GRP-A", "A1", 10},
                        {"GRP-A", "A2", null}, {"GRP-A", "A3", 20},
                        {"GRP-B", "B1", 70}}), Map.of());
        System.out.println("PCT avg texts=" + pageTexts(avg, 0));
        assertTrue(allText(avg).contains("90,00%"),
                "AVERAGE bo null: " + allText(avg));
    }

    @Test
    void twoLevelGroupTableFooterSubtotals() throws Exception {
        // Bang co groupFooterExpression + 2 cap nhom, khong co band
        // GROUP_FOOTER rieng: subtotal phai theo cap nhom trong
        // (byBucket), khong cong don theo cap ngoai.
        Map<String, Object> d = base("qa-2level-footer");
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 100000,
                "sort", List.of(
                        Map.of("field", "customer", "direction", "ASC"),
                        Map.of("field", "bucket", "direction", "ASC")),
                "fields", List.of(field("customer", "STRING"),
                        field("bucket", "STRING"),
                        field("code", "STRING"),
                        field("amount", "MONEY"))));
        d.put("groups", List.of(
                Map.of("key", "byCustomer", "field", "customer",
                        "repeatHeader", false),
                Map.of("key", "byBucket", "field", "bucket",
                        "repeatHeader", false)));
        Map<String, Object> amount = col("amount", "HDRAMT", 46,
                fld("amount"), "#,##0");
        amount.put("footerExpression", fn("SUM", fld("amount")));
        amount.put("groupFooterExpression", fn("SUM", fld("amount")));
        Map<String, Object> ghC = new LinkedHashMap<>(band("ghC",
                "GROUP_HEADER", 8,
                List.of(fieldEl("c", "customer", 0, 186, null))));
        ghC.put("groupKey", "byCustomer");
        Map<String, Object> ghB = new LinkedHashMap<>(band("ghB",
                "GROUP_HEADER", 8,
                List.of(fieldEl("b", "bucket", 0, 186, null))));
        ghB.put("groupKey", "byBucket");
        d.put("bands", List.of(ghC, ghB,
                band("detail", "DETAIL", 6, List.of(tableEl("REPEAT",
                        List.of(col("code", "HDRCODE", 80, fld("code"),
                                        null),
                                col("bucket", "HDRBUCKET", 60,
                                        fld("bucket"), null),
                                amount))))));
        List<Map<String, Object>> r = new ArrayList<>();
        Object[][] data = {{"CustA", "B1", "ROW-000001", 10},
                {"CustA", "B1", "ROW-000002", 20},
                {"CustA", "B2", "ROW-000003", 40},
                {"CustB", "B1", "ROW-000004", 80}};
        for (Object[] x : data) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("customer", x[0]);
            m.put("bucket", x[1]);
            m.put("code", x[2]);
            m.put("amount", new BigDecimal((Integer) x[3]));
            r.add(m);
        }
        JasperPrint p = big.fill(d, r, Map.of());
        List<String> tx = visualTexts(p, 0);
        System.out.println("2LEVEL texts=" + tx);
        // Subtotal tung cap: bucket 30/40/80, customer 70/80,
        // grand 150. Ban cu chi in cap ngoai (70/80), mat 30/40.
        assertTrue(tx.contains("30"), "subtotal B1 CustA=30: " + tx);
        assertTrue(tx.contains("40"), "subtotal B2 CustA=40: " + tx);
        assertTrue(tx.contains("70"), "subtotal CustA=70: " + tx);
        assertEquals(3, tx.stream().filter("80"::equals).count(),
                "dong 80 + subtotal B1 CustB + CustB: " + tx);
        assertTrue(tx.contains("150"), "grand=150: " + tx);
    }

    // ---------- torture text / columns ----------

    @Test
    void tortureTextAndColumns() throws Exception {
        String longVn = ("Tiếng Việt có dấu đầy đủ: ă â đ ê ô ơ ư á à "
                + "ả ã ạ ấ ầ ẩ ẫ ậ ắ ằ ẳ ẵ ặ é è ẻ ẽ ẹ ế ề ể ễ ệ í ì "
                + "ỉ ĩ ị ó ò ỏ õ ọ ố ồ ổ ỗ ộ ớ ờ ở ỡ ợ ú ù ủ ũ ụ ứ ừ "
                + "ử ữ ự ý ỳ ỷ ỹ ỵ. ").repeat(4) + "ĐUÔI-VN-XYZ";
        String noSpace = "x".repeat(900) + "ĐUÔIKHÔNGCÁCHXYZ";
        String combining = "e\u0302\u0301".repeat(80) + "ĐUÔI-TỔHỢP-XYZ";
        Map<String, Object> d = base("qa-torture");
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 100000,
                "fields", List.of(field("code", "STRING"),
                        field("desc", "STRING"),
                        field("amount", "MONEY"),
                        field("pct", "NUMBER"))));
        Map<String, Object> amount = col("amount", "HDRAMT", 24,
                fld("amount"), "#,##0");
        amount.put("footerExpression", fn("SUM", fld("amount")));
        d.put("bands", List.of(
                band("title", "TITLE", 10, List.of(el("t", "TEXT",
                        "BÁO CÁO TORTURE — cột hẹp, chữ dài, số lớn",
                        0, 0, 186, 8))),
                band("detail", "DETAIL", 6, List.of(tableEl("REPEAT",
                        List.of(
                                col("code", "HDRCODE", 24, fld("code"),
                                        null),
                                col("desc",
                                        "Mô tả chi tiết hàng hoá dịch vụ "
                                                + "rất dài trong cột hẹp "
                                                + "ĐUÔIHDRXYZ",
                                        92, fld("desc"), null),
                                amount,
                                col("pct", "HDRPCT", 46, fld("pct"),
                                        "0.00%"))))),
                band("pf", "PAGE_FOOTER", 10, List.of(
                        el("pfx", "TEXT", "PAGEFTRX", 0, 0, 100, 8),
                        el("pn", "PAGE_NUMBER", null, 130, 0, 56, 8)))));
        List<Map<String, Object>> r = new ArrayList<>();
        Object[][] special = {
                {longVn, new BigDecimal("123456789012345678901234567890"),
                        new BigDecimal("12.3456")},
                {noSpace, new BigDecimal("-987654321098765432109876543210"),
                        new BigDecimal("-0.9876")},
                {combining, null, null},
                {"", BigDecimal.ZERO, BigDecimal.ZERO},
                {null, null, null},
                {"   ", new BigDecimal("-0.01"),
                        new BigDecimal("0.0001")},
                {"Dòng1\nDòng2\nDòng3\tTab\r\nDòng4 ĐUÔI-XUỐNGDÒNG",
                        new BigDecimal("999999999999999999"),
                        new BigDecimal("999.99")},
                {"=HYPERLINK(\"http://evil.example\",\"x\")",
                        new BigDecimal("1000"), new BigDecimal("0.5")},
        };
        for (int i = 0; i < special.length; i++) {
            Map<String, Object> m = new HashMap<>();
            m.put("code", String.format("ROW-%06d", i + 1));
            m.put("desc", special[i][0]);
            m.put("amount", special[i][1]);
            m.put("pct", special[i][2]);
            r.add(m);
        }
        for (int i = special.length + 1; i <= 80; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", String.format("ROW-%06d", i));
            m.put("desc", longVn + " " + i);
            m.put("amount", new BigDecimal(i * 1000L));
            m.put("pct", new BigDecimal("0.1234"));
            r.add(m);
        }
        JasperPrint p = big.fill(d, r, Map.of());
        String txt = allText(p);
        assertEquals(expectedCodes(80), codesOf(p));
        assertTrue(txt.contains("ĐUÔI-VN-XYZ"), "duoi VN dai");
        assertTrue(txt.contains("ĐUÔIKHÔNGCÁCHXYZ"), "duoi token dai");
        assertTrue(txt.contains("ĐUÔI-TỔHỢP-XYZ"), "duoi combining");
        assertTrue(txt.contains("ĐUÔIHDRXYZ"), "duoi header dai");
        assertTrue(txt.contains("ĐUÔI-XUỐNGDÒNG"), "duoi newline");
        assertFalse(txt.contains("NaN") || txt.contains("Infinity"));
        assertNoOverlap(p, "torture");
        // So co format phai vua cot o font cuoi cung (khong bi cat
        // duoi khi in PDF): do be rong chu that so voi be rong o.
        java.awt.font.FontRenderContext frc =
                new java.awt.font.FontRenderContext(null, true, true);
        int overflow = 0;
        String worst = "";
        for (int i = 0; i < p.getPages().size(); i++) {
            for (JRPrintText t : texts(p, i)) {
                if (t.getPattern() == null || t.getFullText() == null
                        || t.getFullText().isBlank()
                        || t.getFullText().contains("\n")) {
                    continue;
                }
                java.awt.Font font = new java.awt.Font(
                        t.getFontName() == null ? "DejaVu Sans"
                                : t.getFontName(),
                        (t.isBold() ? java.awt.Font.BOLD : 0)
                                | (t.isItalic()
                                        ? java.awt.Font.ITALIC : 0),
                        Math.round(t.getFontSize()))
                        .deriveFont(t.getFontSize());
                double w = font.getStringBounds(t.getFullText(), frc)
                        .getWidth();
                if (w > t.getWidth() - 1) {
                    overflow++;
                    worst = t.getFullText() + " w=" + Math.round(w)
                            + " cell=" + t.getWidth() + " font="
                            + t.getFontSize();
                }
            }
        }
        System.out.println("TORTURE pages=" + p.getPages().size()
                + " formattedOverflow=" + overflow + " worst=" + worst);
        assertEquals(0, overflow,
                "so co format tran cot (bi cat khi in): " + worst);
        writeArtifacts("torture", d, r, p);
    }

    @Test
    void wideAndManyColumns() throws Exception {
        // 30 cot, tong be rong khai bao >> trang: solver phai co/
        // tu choi ro rang, khong de chu tran ra ngoai trang.
        Map<String, Object> d = base("qa-wide");
        List<Object> fields = new ArrayList<>();
        List<Map<String, Object>> cols = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            fields.add(field("f" + i, "STRING"));
            cols.add(col("f" + i, "C" + i, 30, fld("f" + i), null));
        }
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 1000, "fields", fields));
        d.put("bands", List.of(band("detail", "DETAIL", 6,
                List.of(tableEl("REPEAT", cols)))));
        List<Map<String, Object>> r = new ArrayList<>();
        for (int row = 1; row <= 5; row++) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (int i = 1; i <= 30; i++) {
                m.put("f" + i, "V" + row + "-" + i);
            }
            r.add(m);
        }
        try {
            JasperPrint p = big.fill(d, r, Map.of());
            int pageWidth = p.getPageWidth();
            int maxRight = 0;
            for (int i = 0; i < p.getPages().size(); i++) {
                for (JRPrintElement e
                        : p.getPages().get(i).getElements()) {
                    maxRight = Math.max(maxRight,
                            e.getX() + e.getWidth());
                }
            }
            System.out.println("WIDE pages=" + p.getPages().size()
                    + " pageWidth=" + pageWidth + " maxRight="
                    + maxRight + " texts0=" + pageTexts(p, 0).size());
            assertTrue(maxRight <= pageWidth + 2,
                    "phan tu tran ra ngoai trang: maxRight=" + maxRight
                            + " pageWidth=" + pageWidth);
            assertNoOverlap(p, "wide");
        } catch (JasperReportRenderer.InvalidDefinition e) {
            System.out.println("WIDE refused clearly: " + e.getMessage());
        }
    }

    // ---------- parse-back PDF/XLSX/DOCX ----------

    @Test
    void parseBackThreeFormats() throws Exception {
        int n = 1000;
        Map<String, Object> d = tableDef("qa-parseback", true, true,
                true);
        List<Map<String, Object>> r = rows(n);
        long total = (long) n * (n + 1) / 2; // 500500 -> 500.500
        JasperPrint p = big.fill(d, r, Map.of());
        assertEquals(expectedCodes(n), codesOf(p));
        System.out.println("PARSEBACK fill pages=" + p.getPages().size()
                + " total=" + fmt(total));

        byte[] pdf = big.render(d, r, Map.of(),
                JasperReportRenderer.Format.PDF);
        assertTrue(new String(pdf, 0, 4, StandardCharsets.US_ASCII)
                .equals("%PDF"));
        // PDF text extraction khong co pdfbox trong module: dem
        // trang qua /Type /Page va kiem tra kich thuoc; text that
        // duoc kiem qua JasperPrint + XLSX/DOCX parse-back ben duoi
        // va anh trang render tu JasperPrint.
        int pdfPages;
        StringBuilder pdfText = new StringBuilder();
        try (com.lowagie.text.pdf.PdfReader reader =
                new com.lowagie.text.pdf.PdfReader(pdf)) {
            pdfPages = reader.getNumberOfPages();
            var extractor = new com.lowagie.text.pdf.parser
                    .PdfTextExtractor(reader);
            for (int i = 1; i <= pdfPages; i++) {
                pdfText.append(extractor.getTextFromPage(i))
                        .append('\n');
            }
        }
        System.out.println("PARSEBACK pdf bytes=" + pdf.length
                + " pdfPages=" + pdfPages);
        assertEquals(p.getPages().size(), pdfPages,
                "so trang PDF khac fill");
        assertEquals(new TreeSet<>(expectedCodes(n)),
                idsIn(pdfText.toString()), "PDF mat/trung dong");
        assertTrue(pdfText.toString().contains("500.500"),
                "PDF thieu tong 500.500");

        byte[] xlsx = big.render(d, r, Map.of(),
                JasperReportRenderer.Format.XLSX);
        Map<String, String> xparts = unzip(xlsx);
        String xall = String.join("\n", xparts.values());
        assertEquals(new TreeSet<>(expectedCodes(n)), idsIn(xall),
                "XLSX mat/trung dong");
        assertFalse(xall.contains("<f>"), "XLSX co formula song");
        assertTrue(xall.contains("HDRCODE"), "XLSX thieu header");
        // Numeric: o so tien phai la <v>so</v> khong phai shared
        // string "1.000". Tim cac <c ...><v>500500</v> (tong) va
        // <v>1000</v> (dong 1000).
        assertTrue(Pattern.compile("<v>500500(\\.0+)?</v>")
                        .matcher(xall).find(),
                "XLSX tong khong phai numeric cell 500500");
        assertTrue(Pattern.compile("<v>1000(\\.0+)?</v>")
                        .matcher(xall).find(),
                "XLSX amount khong phai numeric cell");
        long numericCells = Pattern.compile("<c [^>]*><v>[0-9]")
                .matcher(xall).results().count();
        System.out.println("PARSEBACK xlsx bytes=" + xlsx.length
                + " numericCells~=" + numericCells
                + " hdrCount=" + count(xall, "HDRCODE"));
        assertTrue(numericCells >= n,
                "XLSX numeric cells < so dong: " + numericCells);

        byte[] docx = big.render(d, r, Map.of(),
                JasperReportRenderer.Format.DOCX);
        Map<String, String> dparts = unzip(docx);
        String dall = String.join("\n", dparts.values());
        assertEquals(new TreeSet<>(expectedCodes(n)), idsIn(dall),
                "DOCX mat/trung dong");
        assertTrue(dall.contains("500.500"),
                "DOCX thieu tong 500.500");
        System.out.println("PARSEBACK docx bytes=" + docx.length
                + " hdrCount=" + count(dall, "HDRCODE")
                + " pageBreaks=" + count(dall, "lastRenderedPageBreak")
                + "/" + count(dall, "w:br w:type=\"page\""));
    }

    // ---------- governor ----------

    @Test
    void governorDefaultLimits() throws Exception {
        Map<String, Object> d = tableDef("qa-gov", true, false, false);
        // 10k dong layout chuan: PDF duoi tran 500 trang.
        long t0 = System.nanoTime();
        byte[] pdf10k = standard.render(d, rows(10_000), Map.of(),
                JasperReportRenderer.Format.PDF);
        System.out.printf("GOV pdf10k bytes=%d ms=%d estPages=%d%n",
                pdf10k.length, (System.nanoTime() - t0) / 1_000_000,
                JasperReportRenderer.estimatePages(d, 10_000));
        // 100k: PDF/DOCX tu choi som theo uoc tinh, khong fill.
        for (JasperReportRenderer.Format f : List.of(
                JasperReportRenderer.Format.PDF,
                JasperReportRenderer.Format.DOCX)) {
            t0 = System.nanoTime();
            try {
                standard.render(d, rows(100_000), Map.of(), f);
                fail("100k " + f + " phai bi governor chan");
            } catch (JasperReportRenderer.PageLimitExceeded e) {
                long ms = (System.nanoTime() - t0) / 1_000_000;
                System.out.printf(
                        "GOV 100k %s refused est=%d max=%d rows=%d ms=%d msg=%s%n",
                        f, e.estimatedPages(), e.maxPages(),
                        e.rowCount(), ms, e.getMessage());
                assertTrue(e.estimatedPages() > 500);
                assertTrue(ms < 5_000,
                        "tu choi som, khong fill 100k: " + ms + "ms");
            }
        }
        // Dong wrap cao: uoc tinh thap nhung trang that vuot tran ->
        // governor trong fill phai dung, bao than thien.
        List<Map<String, Object>> tall = new ArrayList<>();
        String desc = "Mô tả rất dài ".repeat(30);
        for (int i = 1; i <= 3_000; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", String.format("ROW-%06d", i));
            m.put("desc", desc + i);
            m.put("amount", new BigDecimal(i));
            tall.add(m);
        }
        JasperReportRenderer small = new JasperReportRenderer(
                new JasperReportRenderer.Limits(100, 30_000,
                        20 * 1024 * 1024, 1_000));
        t0 = System.nanoTime();
        try {
            small.render(d, tall, Map.of(),
                    JasperReportRenderer.Format.PDF);
            fail("dong cao vuot 100 trang phai bi chan");
        } catch (JasperReportRenderer.PageLimitExceeded e) {
            System.out.printf(
                    "GOV tall-rows refused est=%d ms=%d%n",
                    e.estimatedPages(),
                    (System.nanoTime() - t0) / 1_000_000);
            assertEquals(-1, e.estimatedPages(),
                    "uoc tinh duoi tran, governor trong fill chan");
        }
        // Timeout governor: tran 1ms.
        JasperReportRenderer impatient = new JasperReportRenderer(
                new JasperReportRenderer.Limits(100_000, 1,
                        20 * 1024 * 1024, 1_000));
        try {
            impatient.render(tableDef("qa-gov-timeout", true, false,
                    false), rows(5_000), Map.of(),
                    JasperReportRenderer.Format.PDF);
            fail("timeout 1ms phai dung render");
        } catch (JasperReportRenderer.RenderTimeout e) {
            System.out.println("GOV timeout friendly: "
                    + e.getMessage());
        }
        // Output cap nho.
        JasperReportRenderer tinyOut = new JasperReportRenderer(
                new JasperReportRenderer.Limits(100_000, 30_000, 2_048,
                        1_000));
        try {
            tinyOut.render(d, rows(1_000), Map.of(),
                    JasperReportRenderer.Format.PDF);
            fail("output cap phai chan");
        } catch (JasperReportRenderer.OutputTooLarge e) {
            System.out.println("GOV output friendly: "
                    + e.getMessage());
        }
    }

    @Test
    void detailTableRowNotSplitAcrossPages() throws Exception {
        // Moi dong bang (ma + duoi mo ta duy nhat) phai cung trang:
        // dong bi cat qua trang lam ma dong tach khoi phan mo ta
        // tiep theo o trang sau.
        for (int descRepeat : new int[]{2, 4}) {
            for (int n : new int[]{20, 40, 80}) {
                Map<String, Object> d = base(
                        "qa-rowsplit-" + descRepeat + "-" + n);
                d.put("dataset", stdDataset());
                d.put("bands", List.of(
                        band("title", "TITLE", 10, List.of(
                                el("t", "TEXT", "TITLEX", 0, 0, 186, 8))),
                        band("detail", "DETAIL", 6,
                                List.of(tableEl("REPEAT", stdCols()))),
                        band("pf", "PAGE_FOOTER", 10, List.of(
                                el("pfx", "TEXT", "PAGEFTRX", 0, 0, 100,
                                        8),
                                el("pn", "PAGE_NUMBER", null, 130, 0, 56,
                                        8)))));
                List<Map<String, Object>> r = new ArrayList<>();
                String desc = "Mô tả dài tiếng Việt để dòng bảng cao "
                        + "lên và có nguy cơ bị cắt qua trang. ";
                for (int i = 1; i <= n; i++) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("code", String.format("ROW-%06d", i));
                    m.put("desc", desc.repeat(descRepeat)
                            + "TAILROW" + i + "XYZ");
                    m.put("amount", new BigDecimal(i));
                    r.add(m);
                }
                JasperPrint p = big.fill(d, r, Map.of());
                assertEquals(expectedCodes(n), codesOf(p));
                for (int i = 1; i <= n; i++) {
                    String code = String.format("ROW-%06d", i);
                    String tail = "TAILROW" + i + "XYZ";
                    int codePage = -1;
                    int tailPage = -1;
                    for (int pg = 0; pg < p.getPages().size(); pg++) {
                        String tx = String.join("\n",
                                pageTexts(p, pg));
                        if (tx.contains(code)) {
                            codePage = pg;
                        }
                        if (tx.contains(tail)) {
                            tailPage = pg;
                        }
                    }
                    assertEquals(codePage, tailPage,
                            "dong bi cat qua trang: " + code
                                    + " descRepeat=" + descRepeat
                                    + " n=" + n + " pages="
                                    + p.getPages().size());
                }
            }
        }
        // Dong cao hon mot trang: van phai in du, khong treo/mat.
        Map<String, Object> d = base("qa-row-taller-than-page");
        d.put("dataset", stdDataset());
        d.put("bands", List.of(band("detail", "DETAIL", 6,
                List.of(tableEl("REPEAT", stdCols())))));
        List<Map<String, Object>> r = List.of(
                Map.of("code", "ROW-000001", "desc",
                        "Nội dung rất dài ".repeat(400) + "TAILHUGE1",
                        "amount", new BigDecimal(1)),
                Map.of("code", "ROW-000002", "desc", "Ngắn TAILHUGE2",
                        "amount", new BigDecimal(2)));
        JasperPrint p = big.fill(d, r, Map.of());
        assertEquals(expectedCodes(2), codesOf(p));
        assertTrue(allText(p).contains("TAILHUGE1")
                && allText(p).contains("TAILHUGE2"),
                "dong cao hon trang mat duoi");
        System.out.println("ROWSPLIT huge-row pages="
                + p.getPages().size());
    }

    @Test
    void emptyAndSingleRow() throws Exception {
        Map<String, Object> d = base("qa-empty");
        d.put("dataset", stdDataset());
        d.put("bands", List.of(
                band("title", "TITLE", 10, List.of(
                        el("t", "TEXT", "TITLEX", 0, 0, 186, 8))),
                band("detail", "DETAIL", 6,
                        List.of(tableEl("REPEAT", stdCols()))),
                band("summary", "SUMMARY", 10, List.of(
                        el("sx", "TEXT", "SUMMARYX", 0, 0, 186, 8))),
                band("nodata", "NO_DATA", 10, List.of(
                        el("nd", "TEXT", "NODATAX", 0, 0, 186, 8))),
                band("pf", "PAGE_FOOTER", 10, List.of(
                        el("pfx", "TEXT", "PAGEFTRX", 0, 0, 100, 8)))));
        JasperPrint empty = big.fill(d, List.of(), Map.of());
        System.out.println("EMPTY pages=" + empty.getPages().size()
                + " texts=" + pageTexts(empty, 0));
        assertEquals(1, empty.getPages().size());
        assertTrue(allText(empty).contains("NODATAX"),
                "0 dong phai in NO_DATA: " + allText(empty));
        JasperPrint one = big.fill(d, rows(1), Map.of());
        assertEquals(expectedCodes(1), codesOf(one));
        assertTrue(allText(one).contains("SUMMARYX"));
        assertFalse(allText(one).contains("NODATAX"));
        // XLSX/DOCX/PDF rong khong crash.
        for (JasperReportRenderer.Format f
                : JasperReportRenderer.Format.values()) {
            byte[] out = big.render(d, List.of(), Map.of(), f);
            assertTrue(out.length > (f
                    == JasperReportRenderer.Format.CSV ? 3 : 100),
                    "empty " + f);
        }
    }

    @Test
    void pageTotalAndDetailPercent() throws Exception {
        Map<String, Object> d = base("qa-page-total");
        d.put("dataset", stdDataset());
        Map<String, Object> pageSum = new LinkedHashMap<>();
        pageSum.put("key", "pageSum");
        pageSum.put("calculation", "SUM");
        pageSum.put("resetScope", "PAGE");
        pageSum.put("evaluationTime", "PAGE");
        pageSum.put("expression", fld("amount"));
        Map<String, Object> grand = new LinkedHashMap<>();
        grand.put("key", "grand");
        grand.put("calculation", "SUM");
        grand.put("resetScope", "REPORT");
        grand.put("evaluationTime", "REPORT");
        grand.put("expression", fld("amount"));
        d.put("variables", List.of(pageSum, grand));
        Map<String, Object> amount = col("amount", "HDRAMT", 46,
                fld("amount"), "#,##0");
        amount.put("footerExpression", fn("SUM", fld("amount")));
        Map<String, Object> pct = col("pct", "HDRPCT", 40,
                bin("DIVIDE", fld("amount"), vref("grand")), "0.00%");
        Map<String, Object> pfTotal = el("pgt", "FIELD", null, 100, 0,
                46, 6);
        pfTotal.put("format", "#,##0");
        pfTotal.put("expression", vref("pageSum"));
        d.put("bands", List.of(
                band("detail", "DETAIL", 6, List.of(tableEl("REPEAT",
                        List.of(col("code", "HDRCODE", 40, fld("code"),
                                        null),
                                col("desc", "HDRDESC", 60, fld("desc"),
                                        null),
                                amount, pct)))),
                band("pf", "PAGE_FOOTER", 10, List.of(
                        el("pgl", "TEXT", "PGTOTALX", 0, 0, 60, 6),
                        pfTotal,
                        el("pn", "PAGE_NUMBER", null, 150, 0, 36, 6)))));
        int n = 200;
        JasperPrint p = big.fill(d, rows(n), Map.of());
        long grandTotal = (long) n * (n + 1) / 2;
        // Tong tung trang: doc gia tri sau PGTOTALX theo thu tu y/x.
        long sumPages = 0;
        int pageTotals = 0;
        for (int i = 0; i < p.getPages().size(); i++) {
            List<String> tx = visualTexts(p, i);
            int at = tx.indexOf("PGTOTALX");
            assertTrue(at >= 0, "thieu page total trang " + i);
            String v = tx.get(at + 1).replace(".", "");
            sumPages += Long.parseLong(v);
            pageTotals++;
        }
        System.out.println("PAGETOTAL pages=" + p.getPages().size()
                + " sumPages=" + sumPages + " grand=" + grandTotal
                + " firstPct=" + visualTexts(p, 0).stream()
                        .filter(s -> s.endsWith("%")).limit(3).toList());
        assertEquals(p.getPages().size(), pageTotals);
        assertEquals(grandTotal, sumPages,
                "tong cac trang phai bang grand total");
        // % tung dong: dong 200 -> 200/20100 = 1,00% (lam tron).
        assertTrue(allText(p).contains("1,00%"),
                "pct dong cuoi: " + allText(p).substring(0, 400));
        assertTrue(allText(p).contains(fmt(grandTotal)),
                "footer grand");
    }

    @Test
    void footerAggregatesWeightedAverage() throws Exception {
        Map<String, Object> d = base("qa-footer-agg");
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 1000,
                "fields", List.of(field("code", "STRING"),
                        field("qty", "NUMBER"),
                        field("amount", "MONEY"))));
        Map<String, Object> qty = col("qty", "HDRQTY", 40, fld("qty"),
                "#,##0");
        qty.put("footerExpression", fn("COUNT", fld("qty")));
        Map<String, Object> amount = col("amount", "HDRAMT", 46,
                fld("amount"), "#,##0");
        amount.put("footerExpression", bin("DIVIDE",
                fn("SUM", fld("amount")), fn("SUM", fld("qty"))));
        Map<String, Object> code = col("code", "HDRCODE", 60,
                fld("code"), null);
        code.put("footerExpression", fn("COUNT", fld("code")));
        d.put("bands", List.of(band("detail", "DETAIL", 6,
                List.of(tableEl("REPEAT", List.of(code, qty, amount))))));
        List<Map<String, Object>> r = new ArrayList<>();
        // qty 2+3+5=10, amount 100+300+600=1000, weighted avg=100.
        Object[][] data = {{"ROW-000001", 2, 100},
                {"ROW-000002", 3, 300}, {"ROW-000003", 5, 600}};
        for (Object[] x : data) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", x[0]);
            m.put("qty", new BigDecimal((Integer) x[1]));
            m.put("amount", new BigDecimal((Integer) x[2]));
            r.add(m);
        }
        JasperPrint p = big.fill(d, r, Map.of());
        List<String> tx = visualTexts(p, 0);
        System.out.println("FOOTERAGG texts=" + tx);
        // Footer: COUNT(code)=3, COUNT(qty)=3, avg=100.
        assertEquals(3, tx.stream().filter("3"::equals).count(),
                "qty dong 3 + COUNT footer code+qty: " + tx);
        assertTrue(tx.contains("100"), "weighted average 100: " + tx);
    }

    @Test
    void groupRepeatHeaderAndStartNewPage() throws Exception {
        for (boolean repeat : new boolean[]{true, false}) {
            Map<String, Object> d = groupTableDef(
                    "qa-grp-repeat-" + repeat, false, false);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> groups =
                    (List<Map<String, Object>>) d.get("groups");
            Map<String, Object> g = new LinkedHashMap<>(groups.get(0));
            g.put("repeatHeader", repeat);
            d.put("groups", List.of(g));
            JasperPrint p = big.fill(d, groupRows(120, 5, 0),
                    Map.of());
            long grpA = 0;
            for (int i = 0; i < p.getPages().size(); i++) {
                if (pageTexts(p, i).contains("GRP-A")) {
                    grpA++;
                }
            }
            System.out.println("GRPREPEAT repeat=" + repeat + " pages="
                    + p.getPages().size() + " grpAPages=" + grpA);
            if (repeat) {
                assertTrue(grpA > 1,
                        "group header lap khi nhom keo dai nhieu trang");
            } else {
                assertEquals(1, grpA,
                        "group header khong lap chi 1 trang");
            }
        }
        Map<String, Object> d = groupTableDef("qa-grp-newpage", false,
                false);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> groups =
                (List<Map<String, Object>>) d.get("groups");
        Map<String, Object> g = new LinkedHashMap<>(groups.get(0));
        g.put("startNewPage", true);
        d.put("groups", List.of(g));
        JasperPrint p = big.fill(d, groupRows(10, 10, 0), Map.of());
        int grpBPage = -1;
        for (int i = 0; i < p.getPages().size(); i++) {
            if (pageTexts(p, i).contains("GRP-B")) {
                grpBPage = i;
            }
        }
        System.out.println("GRPNEWPAGE pages=" + p.getPages().size()
                + " grpBPage=" + grpBPage);
        assertTrue(grpBPage > 0, "GRP-B phai bat dau trang moi");
        assertFalse(pageTexts(p, grpBPage).contains("ROW-000010"),
                "dong nhom A khong o trang cua GRP-B");
    }

    @Test
    void pageSizesAndLandscape() throws Exception {
        for (String[] cfg : new String[][]{{"A4", "PORTRAIT"},
                {"A4", "LANDSCAPE"}, {"A5", "PORTRAIT"},
                {"LETTER", "PORTRAIT"}, {"LETTER", "LANDSCAPE"}}) {
            Map<String, Object> d = tableDef(
                    "qa-page-" + cfg[0] + cfg[1], true, false, false);
            Map<String, Object> page = new LinkedHashMap<>();
            page.put("size", cfg[0]);
            page.put("orientation", cfg[1]);
            page.put("margins", Map.of("top", mm(12), "right", mm(12),
                    "bottom", mm(12), "left", mm(12)));
            d.put("page", page);
            if ("A5".equals(cfg[0])) {
                // Bang khai 186mm khong vua A5 (in duoc 124mm):
                // validator tu choi ro, khong cat cot im lang.
                try {
                    big.fill(d, rows(200), Map.of());
                    fail("A5 voi bang 186mm phai bi tu choi ro");
                } catch (JasperReportRenderer.InvalidDefinition e) {
                    System.out.println("PAGESIZE A5 refused: "
                            + e.getMessage());
                    continue;
                }
            }
            JasperPrint p = big.fill(d, rows(200), Map.of());
            assertEquals(expectedCodes(200), codesOf(p),
                    cfg[0] + " " + cfg[1]);
            int maxRight = 0;
            int maxBottom = 0;
            for (int i = 0; i < p.getPages().size(); i++) {
                for (JRPrintElement e
                        : p.getPages().get(i).getElements()) {
                    maxRight = Math.max(maxRight,
                            e.getX() + e.getWidth());
                    maxBottom = Math.max(maxBottom,
                            e.getY() + e.getHeight());
                }
            }
            System.out.printf(
                    "PAGESIZE %s %s pages=%d w=%d h=%d maxRight=%d maxBottom=%d est=%d%n",
                    cfg[0], cfg[1], p.getPages().size(),
                    p.getPageWidth(), p.getPageHeight(), maxRight,
                    maxBottom,
                    JasperReportRenderer.estimatePages(d, 200));
            assertTrue(maxRight <= p.getPageWidth() + 2,
                    "tran ngang " + cfg[0] + cfg[1]);
            assertTrue(maxBottom <= p.getPageHeight() + 2,
                    "tran doc " + cfg[0] + cfg[1]);
            assertNoOverlap(p, cfg[0] + cfg[1]);
        }
    }

    @Test
    void overflowPoliciesWideColumns() throws Exception {
        for (String policy : List.of("SHRINK_PROPORTIONAL",
                "LANDSCAPE", "SPLIT_HORIZONTAL", "HEADER_WRAP")) {
            Map<String, Object> d = base("qa-overflow-" + policy);
            List<Object> fields = new ArrayList<>();
            List<Map<String, Object>> cols = new ArrayList<>();
            for (int i = 1; i <= 10; i++) {
                fields.add(field("f" + i, "STRING"));
                cols.add(col("f" + i, "COL" + i, 40, fld("f" + i),
                        null));
            }
            d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                    "sourceKey", "x", "maxRows", 1000,
                    "fields", fields));
            Map<String, Object> table = tableEl("REPEAT", cols);
            @SuppressWarnings("unchecked")
            Map<String, Object> tableMap =
                    (Map<String, Object>) table.get("table");
            tableMap.put("overflowPolicy", policy);
            d.put("bands", List.of(band("detail", "DETAIL", 6,
                    List.of(table))));
            List<Map<String, Object>> r = new ArrayList<>();
            for (int row = 1; row <= 60; row++) {
                Map<String, Object> m = new LinkedHashMap<>();
                for (int i = 1; i <= 10; i++) {
                    m.put("f" + i, "R" + row + "C" + i);
                }
                r.add(m);
            }
            try {
                JasperPrint p = big.fill(d, r, Map.of());
                int maxRight = 0;
                for (int i = 0; i < p.getPages().size(); i++) {
                    for (JRPrintElement e
                            : p.getPages().get(i).getElements()) {
                        maxRight = Math.max(maxRight,
                                e.getX() + e.getWidth());
                    }
                }
                String txt = allText(p);
                System.out.printf(
                        "OVERFLOW %s pages=%d w=%d h=%d maxRight=%d col10=%s%n",
                        policy, p.getPages().size(), p.getPageWidth(),
                        p.getPageHeight(), maxRight,
                        txt.contains("R60C10"));
                assertTrue(maxRight <= p.getPageWidth() + 2,
                        policy + " tran ra ngoai trang maxRight="
                                + maxRight + " w=" + p.getPageWidth());
                assertTrue(txt.contains("R60C10"),
                        policy + " mat cot cuoi");
                assertNoOverlap(p, "overflow " + policy);
            } catch (JasperReportRenderer.InvalidDefinition e) {
                System.out.println("OVERFLOW " + policy
                        + " refused: " + e.getMessage());
                // SPLIT_HORIZONTAL chua ho tro in: tu choi ro kem
                // goi y la dung, khong cat cot im lang.
                assertEquals("SPLIT_HORIZONTAL", policy,
                        policy + " khong duoc tu choi: "
                                + e.getMessage());
                assertTrue(e.getMessage().contains(
                        "REPORT_TABLE_SPLIT_UNSUPPORTED"));
            }
        }
    }

    @Test
    void rowNumberGroupScopeTwoLevels() throws Exception {
        Map<String, Object> d = base("qa-rownum-group");
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 1000,
                "sort", List.of(
                        Map.of("field", "customer", "direction", "ASC"),
                        Map.of("field", "bucket", "direction", "ASC")),
                "fields", List.of(field("customer", "STRING"),
                        field("bucket", "STRING"),
                        field("code", "STRING"),
                        field("amount", "MONEY"))));
        d.put("groups", List.of(
                Map.of("key", "byCustomer", "field", "customer",
                        "repeatHeader", false),
                Map.of("key", "byBucket", "field", "bucket",
                        "repeatHeader", false)));
        Map<String, Object> table = tableEl("REPEAT", List.of(
                col("code", "HDRCODE", 80, fld("code"), null),
                col("bucket", "HDRBUCKET", 60, fld("bucket"), null),
                col("amount", "HDRAMT", 46, fld("amount"), "#,##0")));
        @SuppressWarnings("unchecked")
        Map<String, Object> tableMap =
                (Map<String, Object>) table.get("table");
        tableMap.put("rowNumber", Map.of("enabled", true,
                "scope", "GROUP", "widthMm", 12));
        Map<String, Object> ghC = new LinkedHashMap<>(band("ghC",
                "GROUP_HEADER", 8,
                List.of(fieldEl("c", "customer", 0, 186, null))));
        ghC.put("groupKey", "byCustomer");
        Map<String, Object> ghB = new LinkedHashMap<>(band("ghB",
                "GROUP_HEADER", 8,
                List.of(fieldEl("b", "bucket", 0, 186, null))));
        ghB.put("groupKey", "byBucket");
        d.put("bands", List.of(ghC, ghB,
                band("detail", "DETAIL", 6, List.of(table))));
        List<Map<String, Object>> r = new ArrayList<>();
        Object[][] data = {{"CustA", "B1", "ROW-000001", 10},
                {"CustA", "B1", "ROW-000002", 20},
                {"CustA", "B2", "ROW-000003", 40},
                {"CustB", "B1", "ROW-000004", 80}};
        for (Object[] x : data) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("customer", x[0]);
            m.put("bucket", x[1]);
            m.put("code", x[2]);
            m.put("amount", new BigDecimal((Integer) x[3]));
            r.add(m);
        }
        JasperPrint p = big.fill(d, r, Map.of());
        List<String> tx = visualTexts(p, 0);
        System.out.println("ROWNUM texts=" + tx);
        // STT theo nhom trong (bucket): 1,2,1,1. Theo nhom ngoai
        // (customer): 1,2,3,1.
        int at3 = tx.indexOf("ROW-000003");
        assertTrue(at3 > 0);
        assertEquals("1", tx.get(at3 - 1),
                "STT phai reset theo nhom trong B2: " + tx);
    }

    @Test
    void xlsxPercentDateNumericCells() throws Exception {
        Map<String, Object> d = base("qa-xlsx-types");
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 1000,
                "fields", List.of(field("code", "STRING"),
                        field("day", "DATE"),
                        field("amount", "MONEY"),
                        field("pct", "NUMBER"))));
        d.put("bands", List.of(band("detail", "DETAIL", 6,
                List.of(tableEl("REPEAT", List.of(
                        col("code", "HDRCODE", 40, fld("code"), null),
                        col("day", "HDRDAY", 40, fld("day"),
                                "dd/MM/yyyy"),
                        col("amount", "HDRAMT", 53, fld("amount"),
                                "#,##0"),
                        col("pct", "HDRPCT", 53, fld("pct"),
                                "0.00%")))))));
        List<Map<String, Object>> r = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", String.format("ROW-%06d", i));
            m.put("day", java.time.LocalDate.of(2026, 12, i));
            m.put("amount", new BigDecimal(i * 1000L));
            m.put("pct", new BigDecimal("0.1234"));
            r.add(m);
        }
        JasperPrint p = big.fill(d, r, Map.of());
        assertTrue(allText(p).contains("01/12/2026"),
                "PDF/fill ngay dd/MM/yyyy: " + pageTexts(p, 0));
        assertTrue(allText(p).contains("12,34%"), "pct fill");
        byte[] xlsx = big.render(d, r, Map.of(),
                JasperReportRenderer.Format.XLSX);
        String xall = String.join("\n", unzip(xlsx).values());
        System.out.println("XLSXTYPES numericPct="
                + Pattern.compile("<v>0\\.1234</v>").matcher(xall)
                        .results().count()
                + " dateSerialCells="
                + Pattern.compile("<v>46[0-9]{3}(\\.0+)?</v>")
                        .matcher(xall).results().count()
                + " pctText=" + count(xall, "12,34%")
                + " dateText=" + count(xall, "01/12/2026"));
        assertTrue(Pattern.compile("<v>0\\.1234</v>").matcher(xall)
                        .find(),
                "XLSX pct phai la numeric 0.1234, khong phai text");
        assertFalse(xall.contains("<f>"), "XLSX formula song");
        // Ngay phai la date cell (serial) de Excel sap xep duoc,
        // khong phai chuoi dd/MM/yyyy.
        assertTrue(Pattern.compile("<v>46[0-9]{3}(\\.0+)?</v>")
                        .matcher(xall).find(),
                "XLSX ngay phai la date serial cell");
        byte[] docx = big.render(d, r, Map.of(),
                JasperReportRenderer.Format.DOCX);
        String dall = String.join("\n", unzip(docx).values());
        assertTrue(dall.contains("01/12/2026")
                && dall.contains("12,34%"), "DOCX ngay/pct");
    }

    @Test
    void summaryFooterSpacing() throws Exception {
        for (double spacing : new double[]{0, 3, 10}) {
            Map<String, Object> d = base("qa-spacing-" + (int) spacing);
            d.put("dataset", stdDataset());
            Map<String, Object> table = tableEl("REPEAT", stdCols());
            @SuppressWarnings("unchecked")
            Map<String, Object> tableMap =
                    (Map<String, Object>) table.get("table");
            tableMap.put("style", Map.of("footerSpacingMm", spacing));
            d.put("bands", List.of(
                    band("detail", "DETAIL", 6, List.of(table)),
                    band("summary", "SUMMARY", 10, List.of(
                            el("sx", "TEXT", "SUMMARYX", 0, 0, 186, 8))),
                    band("pf", "PAGE_FOOTER", 10, List.of(
                            el("pfx", "TEXT", "PAGEFTRX", 0, 0, 100,
                                    8)))));
            JasperPrint p = big.fill(d, rows(50), Map.of());
            int last = p.getPages().size() - 1;
            JRPrintText summary = null;
            JRPrintText total = null;
            for (JRPrintText t : texts(p, last)) {
                if ("SUMMARYX".equals(t.getFullText())) {
                    summary = t;
                }
                if (fmt(1275).equals(t.getFullText())) {
                    total = t;
                }
            }
            assertTrue(summary != null && total != null,
                    "thieu summary/total spacing=" + spacing);
            // Closing order (RG-ORD-001): footer total above
            // the authored SUMMARY closing; footerSpacingMm
            // must not make them overlap.
            int gap = summary.getY()
                    - (total.getY() + total.getHeight());
            System.out.printf(
                    "SPACING footerSpacingMm=%.0f gapPt=%d summaryY=%d totalY=%d%n",
                    spacing, gap, summary.getY(), total.getY());
            assertTrue(gap >= 0,
                    "summary de len footer spacing=" + spacing);
            assertNoOverlap(p, "spacing " + spacing);
        }
    }

    @Test
    void estimateIsLowerBound() throws Exception {
        for (int n : new int[]{200, 1000, 10000}) {
            Map<String, Object> d = tableDef("qa-est-" + n, true,
                    true, true);
            JasperPrint p = big.fill(d, rows(n), Map.of());
            int est = JasperReportRenderer.estimatePages(d, n);
            System.out.printf("ESTIMATE n=%d est=%d actual=%d%n", n,
                    est, p.getPages().size());
            assertTrue(est > 0 && est <= p.getPages().size(),
                    "estimate phai la can duoi: est=" + est
                            + " actual=" + p.getPages().size());
        }
        Map<String, Object> land = tableDef("qa-est-land", true,
                false, false);
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("size", "A4");
        page.put("orientation", "LANDSCAPE");
        page.put("margins", Map.of("top", mm(12), "right", mm(12),
                "bottom", mm(12), "left", mm(12)));
        land.put("page", page);
        JasperPrint lp = big.fill(land, rows(200), Map.of());
        int lest = JasperReportRenderer.estimatePages(land, 200);
        System.out.printf("ESTIMATE landscape est=%d actual=%d%n",
                lest, lp.getPages().size());
        assertTrue(lest <= lp.getPages().size()
                        && lest >= lp.getPages().size() - 1,
                "estimate landscape sat trang that: est=" + lest
                        + " actual=" + lp.getPages().size());
    }

    @Test
    void allowWrapFalseColumn() throws Exception {
        Map<String, Object> d = base("qa-nowrap");
        d.put("dataset", stdDataset());
        Map<String, Object> desc = col("desc", "HDRDESC", 60,
                fld("desc"), null);
        desc.put("allowWrap", false);
        d.put("bands", List.of(band("detail", "DETAIL", 6,
                List.of(tableEl("REPEAT", List.of(
                        col("code", "HDRCODE", 40, fld("code"), null),
                        desc,
                        col("amount", "HDRAMT", 46, fld("amount"),
                                "#,##0")))))));
        List<Map<String, Object>> r = List.of(Map.of(
                "code", "ROW-000001",
                "desc", "Mô tả dài không xuống dòng ".repeat(6)
                        + "TAILNOWRAP",
                "amount", new BigDecimal(1)));
        JasperPrint p = big.fill(d, r, Map.of());
        System.out.println("NOWRAP pages=" + p.getPages().size()
                + " texts=" + pageTexts(p, 0));
        assertNoOverlap(p, "nowrap");
        // allowWrap=false la lua chon tac gia: mot dong, khong de
        // chu; duoi co the bi cat theo dung nghia CUT_TEXT.
        assertEquals(1, p.getPages().size());
    }

    @Test
    void summaryAlonePageKeepsPageHeaderFooter() throws Exception {
        // Khi summary bi day sang trang rieng (10k dong vua het
        // trang), trang do van phai co page header/footer + so
        // trang, khong phai trang tong don doc khong ngu canh.
        Map<String, Object> d = tableDef("qa-summary-alone", true,
                true, true);
        JasperPrint p = big.fill(d, rows(10_000), Map.of());
        int last = p.getPages().size() - 1;
        List<String> tx = pageTexts(p, last);
        System.out.println("SUMMARYALONE pages=" + p.getPages().size()
                + " lastTexts=" + tx);
        assertTrue(tx.contains("SUMMARYX"), "summary trang cuoi");
        assertTrue(tx.contains("PAGEHDRX"),
                "trang summary thieu page header: " + tx);
        assertTrue(tx.contains("PAGEFTRX"),
                "trang summary thieu page footer: " + tx);
        // Summary cung trang voi detail: khong lap header/footer.
        JasperPrint small = big.fill(
                tableDef("qa-summary-same", true, true, true),
                rows(50), Map.of());
        for (int i = 0; i < small.getPages().size(); i++) {
            assertEquals(1, count(String.join("\n",
                    pageTexts(small, i)), "PAGEFTRX"),
                    "page footer lap trang " + i);
            assertEquals(1, count(String.join("\n",
                    pageTexts(small, i)), "PAGEHDRX"),
                    "page header lap trang " + i);
        }
    }

    @Test
    void unknownFieldTypeRefusedByValidator() {
        Map<String, Object> d = base("qa-field-type");
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 100,
                "fields", List.of(field("code", "STRING"),
                        field("pct", "DECIMAL"))));
        d.put("bands", List.of(band("detail", "DETAIL", 6,
                List.of(fieldEl("c", "code", 0, 60, null)))));
        try {
            big.fill(d, List.of(Map.of("code", "A")), Map.of());
            fail("field type DECIMAL la phai bi validator tu choi");
        } catch (JasperReportRenderer.InvalidDefinition e) {
            assertTrue(e.getMessage().contains("REPORT_FIELD_TYPE")
                            || e.errors().stream().anyMatch(
                                    x -> "REPORT_FIELD_TYPE"
                                            .equals(x.code())),
                    "loi phai chi ro field type: " + e.getMessage());
        } catch (Exception e) {
            fail("khong duoc crash tho: " + e);
        }
    }

    // ---------- heavy perf / API / artifacts ----------

    static boolean heavy() {
        return Boolean.getBoolean("qa.pagination.heavy");
    }

    @Test
    void heavyPerfRendererDirect() throws Exception {
        if (!heavy()) {
            System.out.println("HEAVY skipped (qa.pagination.heavy)");
            return;
        }
        Map<String, Object> d = tableDef("qa-perf", true, true, true);
        for (int n : new int[]{1_000, 10_000, 100_000}) {
            List<Map<String, Object>> r = rows(n);
            for (JasperReportRenderer.Format f
                    : JasperReportRenderer.Format.values()) {
                System.gc();
                long heap0 = usedHeap();
                long t0 = System.nanoTime();
                try {
                    byte[] out = big.render(d, r, Map.of(), f);
                    long ms = (System.nanoTime() - t0) / 1_000_000;
                    System.gc();
                    long heap1 = usedHeap();
                    System.out.printf(
                            "PERF renderer-direct n=%d format=%s ms=%d bytes=%d heapDeltaMB=%d estPages=%d%n",
                            n, f, ms, out.length,
                            (heap1 - heap0) / (1024 * 1024),
                            JasperReportRenderer.estimatePages(d, n));
                } catch (RuntimeException e) {
                    System.out.printf(
                            "PERF renderer-direct n=%d format=%s FAILED ms=%d %s: %s%n",
                            n, f, (System.nanoTime() - t0) / 1_000_000,
                            e.getClass().getSimpleName(),
                            e.getMessage());
                    throw e;
                }
            }
            // Fill + kiem tra thu tu day du o moi co.
            long t0 = System.nanoTime();
            JasperPrint p = big.fill(d, r, Map.of());
            assertEquals(expectedCodes(n), codesOf(p),
                    "thu tu dong n=" + n);
            System.out.printf(
                    "PERF fill n=%d pages=%d ms=%d total=%s%n", n,
                    p.getPages().size(),
                    (System.nanoTime() - t0) / 1_000_000,
                    fmt((long) n * (n + 1) / 2));
            if (n == 10_000) {
                writeArtifacts("large10k", d, r, p);
            }
        }
        // Default governor XLSX 100k (khong tran trang): do that.
        long t0 = System.nanoTime();
        try {
            byte[] x = standard.render(d, rows(100_000), Map.of(),
                    JasperReportRenderer.Format.XLSX);
            System.out.printf(
                    "PERF default-governor xlsx100k ms=%d bytes=%d%n",
                    (System.nanoTime() - t0) / 1_000_000, x.length);
            assertEquals(100_000,
                    idsIn(String.join("\n", unzip(x).values())).size(),
                    "XLSX 100k mat dong");
        } catch (RuntimeException e) {
            System.out.printf(
                    "PERF default-governor xlsx100k REFUSED ms=%d %s: %s%n",
                    (System.nanoTime() - t0) / 1_000_000,
                    e.getClass().getSimpleName(), e.getMessage());
        }
    }

    static long usedHeap() {
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory();
    }

    @Test
    void heavyApiServiceCaps() throws Exception {
        if (!heavy()) {
            System.out.println("HEAVY-API skipped");
            return;
        }
        // API that qua ReportRenderService + fake RecordStore:
        // preview tran 500 (truncated), export tran 10.000,
        // tong 100k bi tu choi thay vi cat im lang.
        Map<String, Object> def = ReportTestSupport.definition();
        // Bang tren customer/amount de co header/footer that.
        Map<String, Object> amount = col("amount", "HDRAMT", 46,
                fld("amount"), "#,##0");
        amount.put("footerExpression", fn("SUM", fld("amount")));
        Map<String, Object> d = new LinkedHashMap<>(def);
        d.put("bands", List.of(
                band("title", "TITLE", 10, List.of(
                        el("t", "TEXT", "TITLEX", 0, 0, 186, 8))),
                band("detail", "DETAIL", 6, List.of(tableEl("REPEAT",
                        List.of(col("customer", "HDRCUST", 140,
                                        fld("customer"), null),
                                amount))))));
        for (long total : new long[]{1_000, 10_000, 100_000}) {
            for (String action : List.of("preview", "export")) {
                ReportRenderService svc = new ReportRenderService(
                        pagingStore(total),
                        ReportTestSupport.audit(new ArrayList<>()),
                        ReportTestSupport.gate(
                                java.util.Set.of("customer", "amount"),
                                java.util.Set.of(), null));
                long t0 = System.nanoTime();
                try {
                    var res = svc.render("tenant-a", "user-a",
                            java.util.Set.of(), d, Map.of(),
                            JasperReportRenderer.Format.PDF, action);
                    if ("preview".equals(action)) {
                        assertTrue(res.rowCount() <= 500,
                                "preview vuot tran 500: "
                                        + res.rowCount());
                    }
                    if ("export".equals(action)) {
                        assertEquals(Math.min(total, 10_000),
                                res.rowCount(), "export rows");
                    }
                    System.out.printf(
                            "API total=%d action=%s rows=%d totalCount=%d truncated=%b bytes=%d ms=%d%n",
                            total, action, res.rowCount(),
                            res.totalCount(), res.truncated(),
                            res.bytes().length,
                            (System.nanoTime() - t0) / 1_000_000);
                } catch (RuntimeException e) {
                    System.out.printf(
                            "API total=%d action=%s REFUSED ms=%d %s: %s%n",
                            total, action,
                            (System.nanoTime() - t0) / 1_000_000,
                            e.getClass().getSimpleName(),
                            e.getMessage());
                }
            }
        }
    }

    /** Fake store honouring limit/cursor like the real one. */
    static com.example.spike.recordstore.api.RecordStore pagingStore(
            long total) {
        List<com.example.spike.recordstore.api.RecordView> all =
                views((int) Math.min(total, 10_000));
        return (com.example.spike.recordstore.api.RecordStore)
                java.lang.reflect.Proxy.newProxyInstance(
                        ReportPaginationQa20261225Test.class
                                .getClassLoader(),
                        new Class<?>[]{com.example.spike.recordstore
                                .api.RecordStore.class},
                        (proxy, method, args) -> switch (
                                method.getName()) {
                            case "definition" -> java.util.Optional.of(
                                    ReportTestSupport.invoiceType());
                            case "query" -> {
                                var q = (com.example.spike.recordstore
                                        .api.RecordQuery) args[2];
                                int from = q.cursor() == null ? 0
                                        : Integer.parseInt(q.cursor());
                                int to = Math.min(all.size(),
                                        from + q.limit());
                                yield new com.example.spike.recordstore
                                        .api.RecordPage(
                                                all.subList(from, to),
                                                to < total
                                                        ? String.valueOf(
                                                                to)
                                                        : null,
                                                total);
                            }
                            case "toString" -> "paging-store";
                            default -> throw new
                                    UnsupportedOperationException(
                                            method.getName());
                        });
    }

    static List<com.example.spike.recordstore.api.RecordView> views(
            int n) {
        List<com.example.spike.recordstore.api.RecordView> out =
                new ArrayList<>(n);
        for (int i = 1; i <= n; i++) {
            out.add(ReportTestSupport.view(Map.of(
                    "customer", String.format("ROW-%06d", i),
                    "amount", new BigDecimal(i))));
        }
        return out;
    }

    /** Ghi PDF + anh trang dau/giua/cuoi khi -Dqa.out=<dir>. */
    static void writeArtifacts(String name, Map<String, Object> d,
                               List<Map<String, Object>> r,
                               JasperPrint p) throws Exception {
        String out = System.getProperty("qa.out");
        if (out == null) {
            return;
        }
        Path dir = Path.of(out);
        Files.createDirectories(dir);
        JasperReportRenderer renderer = new JasperReportRenderer(
                new JasperReportRenderer.Limits(100_000, 120_000,
                        100 * 1024 * 1024, 1_000));
        Files.write(dir.resolve(name + ".pdf"), renderer.render(d, r,
                Map.of(), JasperReportRenderer.Format.PDF));
        int pages = p.getPages().size();
        int[] idx = {0, pages / 2, pages - 1};
        String[] labels = {"first", "middle", "last"};
        for (int k = 0; k < idx.length; k++) {
            float zoom = 1.6f;
            java.awt.image.BufferedImage img =
                    new java.awt.image.BufferedImage(
                            Math.round(p.getPageWidth() * zoom),
                            Math.round(p.getPageHeight() * zoom),
                            java.awt.image.BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D g = img.createGraphics();
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, img.getWidth(), img.getHeight());
            var exporter = new net.sf.jasperreports.engine.export
                    .JRGraphics2DExporter();
            exporter.setExporterInput(
                    new net.sf.jasperreports.export.SimpleExporterInput(
                            p));
            var output = new net.sf.jasperreports.export
                    .SimpleGraphics2DExporterOutput();
            output.setGraphics2D(g);
            exporter.setExporterOutput(output);
            var conf = new net.sf.jasperreports.export
                    .SimpleGraphics2DReportConfiguration();
            conf.setPageIndex(idx[k]);
            conf.setZoomRatio(zoom);
            exporter.setConfiguration(conf);
            exporter.exportReport();
            g.dispose();
            javax.imageio.ImageIO.write(img, "png", dir.resolve(
                    name + "-" + labels[k] + "-p" + (idx[k] + 1)
                            + ".png").toFile());
        }
        System.out.println("ARTIFACTS " + name + " pages=" + pages
                + " dir=" + dir);
    }
}
