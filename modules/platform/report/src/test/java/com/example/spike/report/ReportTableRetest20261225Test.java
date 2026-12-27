package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * Retest table/band-flow 2026-12-25 (cum 2).
 *
 * Oracle sach: khong element tu do chen giua header cot va dong dau,
 * khong text nao chong text khac (bbox giao > 3pt ca hai chieu),
 * khong mat/trung/sai thu tu dong, subtotal/grand dung tren
 * JasperPrint (nguon PDF/XLSX/DOCX) va ca ba format xuat.
 * Fixture doi khang: band flow dai, group header/footer,
 * multiline/token dai/Unicode/CJK/null/so lon am, cot dong
 * field muon/sensitive, master rong + 130 dong nhieu trang,
 * wrap/clip/ellipsis/scale-font, min/max/flex/fixed, STT,
 * footerLabel colSpan, cong chuyen trang (footerMode PAGE).
 */
class ReportTableRetest20261225Test {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();

    // ---------- builders ----------

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> vref(String ref) {
        return Map.of("kind", "VARIABLE", "ref", ref);
    }

    private static Map<String, Object> field(String key, String type) {
        return Map.of("key", key, "label", key, "type", type);
    }

    private static Map<String, Object> el(String key, String type,
            String text, double x, double y, double w, double h,
            Map<String, Object> expr, String format) {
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
        if (expr != null) {
            e.put("expression", expr);
        }
        if (format != null) {
            e.put("format", format);
        }
        return e;
    }

    private static Map<String, Object> text(String key, String text,
            double x, double y, double w, double h) {
        return el(key, "TEXT", text, x, y, w, h, null, null);
    }

    private static Map<String, Object> band(String key, String type,
            double height, List<Map<String, Object>> elements) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("key", key);
        b.put("type", type);
        b.put("height", mm(height));
        b.put("elements", elements);
        return b;
    }

    private static Map<String, Object> groupBand(String key,
            String type, String groupKey, double height,
            List<Map<String, Object>> elements) {
        Map<String, Object> b = band(key, type, height, elements);
        b.put("groupKey", groupKey);
        return b;
    }

    private static Map<String, Object> col(String key, String label,
            double width, String ref, String format,
            Map<String, Object> extra) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("key", key);
        c.put("label", label);
        c.put("width", mm(width));
        c.put("expression", fld(ref));
        if (format != null) {
            c.put("format", format);
            c.put("align", "RIGHT");
        }
        c.putAll(extra);
        return c;
    }

    private static Map<String, Object> tableEl(
            Map<String, Object> table) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", "lines");
        e.put("type", "TABLE");
        e.put("x", mm(0));
        e.put("y", mm(0));
        e.put("width", mm(186));
        e.put("height", mm(6));
        // Clean-oracle geometry/overlap corpus is flatten
        // lowering; absent defaults to NATIVE now. Copy so
        // a caller map is never mutated.
        Map<String, Object> props = new LinkedHashMap<>(table);
        props.putIfAbsent("engine", "FLATTEN");
        e.put("table", props);
        return e;
    }

    private static Map<String, Object> base(String key,
            List<Map<String, Object>> fields) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", key);
        def.put("name", "Retest " + key);
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "retest_rows", "maxRows", 100000,
                "fields", fields));
        return def;
    }

    private static Map<String, Object> sumVar(String key, String scope,
            String group, String ref) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("key", key);
        v.put("calculation", "SUM");
        v.put("resetScope", scope);
        v.put("evaluationTime", scope);
        v.put("expression", fld(ref));
        if (group != null) {
            v.put("resetGroup", group);
        }
        return v;
    }

    // ---------- print inspection ----------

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

    private record Placed(int page, JRPrintText text) {
    }

    private static List<Placed> placed(JasperPrint print) {
        List<Placed> out = new ArrayList<>();
        for (int p = 0; p < print.getPages().size(); p++) {
            List<JRPrintText> texts = new ArrayList<>();
            collectTexts(print.getPages().get(p).getElements(),
                    texts);
            for (JRPrintText t : texts) {
                if (t.getFullText() != null
                        && !t.getFullText().isBlank()) {
                    out.add(new Placed(p, t));
                }
            }
        }
        out.sort(Comparator.comparingInt(Placed::page)
                .thenComparingInt(a -> a.text().getY())
                .thenComparingInt(a -> a.text().getX()));
        return out;
    }

    private static List<String> texts(JasperPrint print) {
        return placed(print).stream()
                .map(p -> p.text().getFullText()).toList();
    }

    /** Overlap oracle: giao bbox > 3pt ca hai chieu = chong chu. */
    private static int overlapPairs(JasperPrint print,
            StringBuilder detail) {
        int pairs = 0;
        for (JRPrintPage page : print.getPages()) {
            List<JRPrintText> collected = new ArrayList<>();
            collectTexts(page.getElements(), collected);
            List<JRPrintText> ts = collected.stream()
                    .filter(t -> t.getFullText() != null
                            && !t.getFullText().isBlank())
                    .toList();
            for (int a = 0; a < ts.size(); a++) {
                for (int b = a + 1; b < ts.size(); b++) {
                    JRPrintText u = ts.get(a);
                    JRPrintText v = ts.get(b);
                    int ix = Math.min(u.getX() + u.getWidth(),
                            v.getX() + v.getWidth())
                            - Math.max(u.getX(), v.getX());
                    int iy = Math.min(u.getY() + u.getHeight(),
                            v.getY() + v.getHeight())
                            - Math.max(u.getY(), v.getY());
                    if (ix > 3 && iy > 3) {
                        pairs++;
                        if (detail.length() < 600) {
                            detail.append('[')
                                    .append(u.getFullText())
                                    .append(" @").append(u.getX())
                                    .append(',').append(u.getY())
                                    .append(' ').append(u.getWidth())
                                    .append('x').append(u.getHeight())
                                    .append("] vs [")
                                    .append(v.getFullText())
                                    .append(" @").append(v.getX())
                                    .append(',').append(v.getY())
                                    .append(' ').append(v.getWidth())
                                    .append('x').append(v.getHeight())
                                    .append("] ix=").append(ix)
                                    .append(" iy=").append(iy)
                                    .append("; ");
                        }
                    }
                }
            }
        }
        return pairs;
    }

    private static void assertNoOverlap(JasperPrint print,
            String where) {
        StringBuilder detail = new StringBuilder();
        int pairs = overlapPairs(print, detail);
        System.out.println("OVERLAP " + where + " pairs=" + pairs
                + " pages=" + print.getPages().size());
        assertEquals(0, pairs, where + " overlap: " + detail);
    }

    private static int indexOf(List<String> texts, String needle) {
        for (int i = 0; i < texts.size(); i++) {
            if (texts.get(i).contains(needle)) {
                return i;
            }
        }
        return -1;
    }

    private static String unzipText(byte[] zip) throws Exception {
        StringBuilder out = new StringBuilder();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                byte[] bytes = in.readAllBytes();
                if (entry.getName().endsWith(".xml")) {
                    out.append(new String(bytes,
                            StandardCharsets.UTF_8));
                }
            }
        }
        return out.toString();
    }

    // ---------- 1. clean oracle, 120 rows ----------

    private Map<String, Object> cleanDef(String footerMode) {
        Map<String, Object> def = base("retest-clean", List.of(
                field("code", "STRING"), field("name", "STRING"),
                field("qty", "NUMBER"), field("amount", "MONEY")));
        def.put("variables", List.of(
                sumVar("grand", "REPORT", null, "amount")));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("headerMode", "REPEAT");
        table.put("footerMode", footerMode);
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 3, "align", "RIGHT"));
        table.put("rowNumber", Map.of("enabled", true,
                "label", "STT", "widthMm", 12));
        table.put("style", Map.of("borderPreset", "GRID",
                "cellPaddingPt", 4, "zebra", true));
        table.put("columns", List.of(
                col("code", "HDRCODE", 36, "code", null, Map.of()),
                col("name", "Tên hàng", 72, "name", null, Map.of()),
                col("qty", "Số lượng", 24, "qty", "#,##0.##",
                        Map.of()),
                col("amount", "Thành tiền", 42, "amount", "#,##0",
                        Map.of("footerExpression", vref("grand")))));
        def.put("bands", List.of(
                band("title", "TITLE", 12, List.of(
                        text("t", "BÁO CÁO SẠCH ORACLE", 0, 0, 186, 8))),
                band("ph", "PAGE_HEADER", 7, List.of(
                        text("p", "PAGEHDR-SẠCH", 0, 0, 186, 6))),
                band("detail", "DETAIL", 6,
                        List.of(tableEl(table))),
                band("summary", "SUMMARY", 8, List.of(
                        text("s", "SUMMARY-SẠCH", 0, 0, 186, 6))),
                band("pf", "PAGE_FOOTER", 8, List.of(
                        el("pn", "PAGE_NUMBER", null, 150, 0, 36, 6,
                                null, null)))));
        return def;
    }

    private static List<Map<String, Object>> cleanRows(int n) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("code", String.format("ROW-%04d", i));
            r.put("name", "Hàng hoá số " + i);
            r.put("qty", new BigDecimal("2.5"));
            r.put("amount", new BigDecimal(1000L * i));
            rows.add(r);
        }
        return rows;
    }

    @Test
    void cleanOracle120RowsNoOverlapOrderTotalsFormats()
            throws Exception {
        Map<String, Object> def = cleanDef("SUMMARY");
        List<Map<String, Object>> rows = cleanRows(120);
        JasperPrint print = renderer.fill(def, rows, Map.of());
        assertNoOverlap(print, "clean120");
        assertTrue(print.getPages().size() >= 3,
                "120 dong nhieu trang: " + print.getPages().size());

        List<String> tx = texts(print);
        // Thu tu dong dung, khong mat/trung.
        List<String> codes = tx.stream()
                .filter(t -> t.startsWith("ROW-")).toList();
        assertEquals(120, codes.size(), "du 120 dong");
        for (int i = 0; i < 120; i++) {
            assertEquals(String.format("ROW-%04d", i + 1),
                    codes.get(i), "thu tu dong " + i);
        }
        // STT 1..120 dung mot lan (text rieng cua o STT).
        for (int i = 1; i <= 120; i++) {
            String stt = String.valueOf(i);
            long count = placed(print).stream()
                    .filter(p -> stt.equals(p.text().getFullText())
                            && p.text().getX() < 80)
                    .count();
            assertEquals(1, count, "STT " + i);
        }
        // Header cot + page header lap moi trang.
        for (int p = 0; p < print.getPages().size(); p++) {
            int page = p;
            List<String> pageTexts = placed(print).stream()
                    .filter(a -> a.page() == page)
                    .map(a -> a.text().getFullText()).toList();
            assertTrue(pageTexts.contains("HDRCODE"),
                    "header trang " + (p + 1));
            assertTrue(pageTexts.contains("PAGEHDR-SẠCH"),
                    "page header trang " + (p + 1));
        }
        // Grand = 1000*(1+..+120) = 7.260.000, footerLabel colSpan.
        assertTrue(tx.contains("TỔNG CỘNG"), "footer label");
        assertTrue(tx.contains("7.260.000"), "grand: " + tx);
        assertEquals(1, tx.stream()
                .filter("7.260.000"::equals).count(),
                "grand dung mot lan");

        // Drift header/detail/footer cua cot amount = 0 (x va width).
        List<JRPrintText> header = placed(print).stream()
                .map(Placed::text)
                .filter(t -> "Thành tiền".equals(t.getFullText()))
                .toList();
        List<JRPrintText> detailAmt = placed(print).stream()
                .map(Placed::text)
                .filter(t -> "120.000".equals(t.getFullText()))
                .toList();
        List<JRPrintText> footerAmt = placed(print).stream()
                .map(Placed::text)
                .filter(t -> "7.260.000".equals(t.getFullText()))
                .toList();
        assertFalse(header.isEmpty());
        assertEquals(1, detailAmt.size());
        assertEquals(1, footerAmt.size());
        for (JRPrintText h : header) {
            assertEquals(h.getX(), detailAmt.get(0).getX(),
                    "drift x header/detail");
            assertEquals(h.getWidth(), detailAmt.get(0).getWidth(),
                    "drift w header/detail");
            assertEquals(h.getX(), footerAmt.get(0).getX(),
                    "drift x header/footer");
            assertEquals(h.getWidth(), footerAmt.get(0).getWidth(),
                    "drift w header/footer");
        }
        System.out.println("DRIFT clean amount x="
                + header.get(0).getX() + " w="
                + header.get(0).getWidth() + " driftPt=0");

        // PDF/XLSX/DOCX cung dong + tong.
        byte[] pdf = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.PDF);
        PdfReader reader = new PdfReader(pdf);
        StringBuilder pdfText = new StringBuilder();
        for (int i = 1; i <= reader.getNumberOfPages(); i++) {
            pdfText.append(new PdfTextExtractor(reader)
                    .getTextFromPage(i));
        }
        assertTrue(pdfText.toString().contains("ROW-0001"));
        assertTrue(pdfText.toString().contains("ROW-0120"));
        assertTrue(pdfText.toString().contains("7.260.000"));
        String xlsx = unzipText(renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.XLSX));
        assertTrue(xlsx.contains("ROW-0120"), "xlsx dong cuoi");
        assertTrue(xlsx.contains("7260000"), "xlsx grand numeric");
        String docx = unzipText(renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.DOCX));
        assertTrue(docx.contains("ROW-0001"), "docx dong dau");
        assertTrue(docx.contains("7.260.000"), "docx grand");
    }

    @Test
    void pageFooterCarryTotalRepeatsEveryPage() throws Exception {
        Map<String, Object> def = cleanDef("PAGE");
        JasperPrint print = renderer.fill(def, cleanRows(120),
                Map.of());
        assertNoOverlap(print, "footerModePAGE");
        long labels = texts(print).stream()
                .filter("TỔNG CỘNG"::equals).count();
        System.out.println("CARRY pages=" + print.getPages().size()
                + " footerLabels=" + labels);
        assertEquals(print.getPages().size(), labels,
                "cong chuyen trang moi trang");
        // Semantics: cumulative up to each page end (cong chuyen
        // trang), strictly increasing, last page = grand total.
        // The amount cell shares the footer label row (same y).
        List<Long> carry = new ArrayList<>();
        for (int p = 0; p < print.getPages().size(); p++) {
            int page = p;
            List<Placed> pageTexts = placed(print).stream()
                    .filter(a -> a.page() == page).toList();
            Placed label = pageTexts.stream()
                    .filter(a -> "TỔNG CỘNG".equals(
                            a.text().getFullText()))
                    .findFirst().orElseThrow();
            String amount = pageTexts.stream()
                    .filter(a -> Math.abs(a.text().getY()
                            - label.text().getY()) <= 2)
                    .map(a -> a.text().getFullText())
                    .filter(v -> v.matches("[0-9.]+"))
                    .findFirst().orElseThrow();
            carry.add(Long.parseLong(amount.replace(".", "")));
        }
        System.out.println("CARRY cumulative=" + carry);
        for (int i = 1; i < carry.size(); i++) {
            // Non-decreasing: a trailing summary-only page still
            // carries the page footer (page number band), repeating
            // the grand total once more.
            assertTrue(carry.get(i) >= carry.get(i - 1),
                    "cong don khong giam: " + carry);
        }
        assertTrue(carry.get(1) > carry.get(0),
                "cong don tang that giua cac trang detail: " + carry);
        assertEquals(7_260_000L, carry.get(carry.size() - 1),
                "trang cuoi = tong cuoi");
        assertTrue(carry.get(0) < 7_260_000L,
                "trang dau khong phai tong cuoi lap lai: " + carry);
        // PDF/XLSX/DOCX carry the same per-page cumulative rows:
        // first-page carry and grand total both present.
        String firstCarry = String.format("%,d", carry.get(0))
                .replace(',', '.');
        byte[] pdf = renderer.render(def, cleanRows(120), Map.of(),
                JasperReportRenderer.Format.PDF);
        PdfReader reader = new PdfReader(pdf);
        StringBuilder pdfText = new StringBuilder();
        for (int i = 1; i <= reader.getNumberOfPages(); i++) {
            pdfText.append(new PdfTextExtractor(reader)
                    .getTextFromPage(i));
        }
        assertTrue(pdfText.toString().contains(firstCarry),
                "pdf cong trang dau " + firstCarry);
        assertTrue(pdfText.toString().contains("7.260.000"),
                "pdf tong cuoi");
        String xlsx = unzipText(renderer.render(def, cleanRows(120),
                Map.of(), JasperReportRenderer.Format.XLSX));
        // XLSX has no pages: the sheet carries the footer once
        // with the grand total (intermediate carry rows would
        // pollute the data and any Excel SUM over the column).
        assertEquals(1, xlsx.split("TỔNG CỘNG").length - 1,
                "xlsx footer dung mot lan");
        assertTrue(xlsx.contains("7260000"), "xlsx tong cuoi");
        assertFalse(xlsx.contains("780000"),
                "xlsx khong chen cong chuyen trang giua du lieu");
        String docx = unzipText(renderer.render(def, cleanRows(120),
                Map.of(), JasperReportRenderer.Format.DOCX));
        assertTrue(docx.contains(firstCarry),
                "docx cong trang dau " + firstCarry);
        assertTrue(docx.contains("7.260.000"), "docx tong cuoi");
    }

    // ---------- 2. master-detail group band flow ----------

    private Map<String, Object> masterDef() {
        List<Map<String, Object>> fields = List.of(
                field("code", "STRING"),
                field("customerName", "STRING"),
                field("issueDate", "STRING"),
                field("note", "STRING"));
        Map<String, Object> def = base("retest-master", fields);
        Map<String, Object> dataset = new LinkedHashMap<>(
                (Map<String, Object>) def.get("dataset"));
        dataset.put("detail", Map.of("childField", "lines",
                "fields", List.of(
                        field("itemName", "STRING"),
                        field("qty", "NUMBER"),
                        field("amount", "MONEY"))));
        dataset.put("sort", List.of(Map.of("field", "code",
                "direction", "ASC")));
        def.put("dataset", dataset);
        def.put("groups", List.of(Map.of("key", "byDoc",
                "field", "code", "repeatHeader", true)));
        def.put("variables", List.of(
                sumVar("groupAmount", "GROUP", "byDoc", "amount"),
                sumVar("grand", "REPORT", null, "amount")));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 2, "align", "RIGHT"));
        table.put("emptyDetailRow", "HIDE");
        table.put("columns", List.of(
                col("itemName", "HDRITEM", 90, "itemName", null,
                        Map.of()),
                col("qty", "Số lượng", 36, "qty", "#,##0.##",
                        Map.of()),
                col("amount", "Thành tiền", 60, "amount", "#,##0",
                        Map.of("footerExpression", vref("grand")))));
        def.put("bands", List.of(
                band("title", "TITLE", 12, List.of(text("t",
                        "HOÁ ĐƠN BÁN HÀNG", 0, 0, 186, 8))),
                band("ph", "PAGE_HEADER", 7, List.of(text("p",
                        "PAGEHDR-MASTER", 0, 0, 186, 6))),
                groupBand("gh", "GROUP_HEADER", "byDoc", 14, List.of(
                        text("cust", "Khách hàng: {{customerName}}",
                                0, 0, 130, 6),
                        text("code", "Số: {{code}}", 130, 0, 56, 6),
                        text("date", "Ngày: {{issueDate}}",
                                0, 7, 90, 6))),
                band("detail", "DETAIL", 6,
                        List.of(tableEl(table))),
                groupBand("gf", "GROUP_FOOTER", "byDoc", 14, List.of(
                        text("gl", "Cộng chứng từ {{code}}",
                                0, 0, 126, 6),
                        el("ga", "FIELD", null, 126, 0, 60, 6,
                                vref("groupAmount"), "#,##0"),
                        text("gn", "Ghi chú: {{note}}",
                                0, 7, 186, 6))),
                band("pf", "PAGE_FOOTER", 8, List.of(
                        el("pn", "PAGE_NUMBER", null, 150, 0, 36, 6,
                                null, null)))));
        return def;
    }

    private static Map<String, Object> masterRow(String code,
            String customer, String note, String item, Object qty,
            Object amount, boolean empty) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("code", code);
        r.put("customerName", customer);
        r.put("issueDate", "25/12/2026");
        r.put("note", note);
        r.put("itemName", item);
        r.put("qty", qty);
        r.put("amount", amount);
        if (empty) {
            r.put("__detailEmpty", Boolean.TRUE);
        }
        return r;
    }

    @Test
    void masterDetailGroupHeaderAboveColumnHeader()
            throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        // Master rong (khong dong con).
        rows.add(masterRow("HD-RONG", "Khách Rỗng", "Master rỗng",
                null, null, null, true));
        // Master 2 dong.
        rows.add(masterRow("HD-001", "Công ty Minh Anh", "Ghi chú một",
                "ITEM-A1", new BigDecimal("2"),
                new BigDecimal("2000000"), false));
        rows.add(masterRow("HD-001", "Công ty Minh Anh", "Ghi chú một",
                "ITEM-A2", new BigDecimal("1"),
                new BigDecimal("1000000"), false));
        // Master 130 dong nhieu trang.
        for (int i = 1; i <= 130; i++) {
            rows.add(masterRow("HD-LONG", "Khách Dài", "Ghi chú dài",
                    String.format("ITEM-L%03d", i),
                    new BigDecimal("1"),
                    new BigDecimal("100000"), false));
        }
        JasperPrint print = renderer.fill(masterDef(), rows,
                Map.of());
        assertNoOverlap(print, "masterDetail");
        List<String> tx = texts(print);
        System.out.println("MASTER pages=" + print.getPages().size()
                + " texts=" + tx.size());

        // Thu tu band flow: Khach hang -> header cot -> dong dau ->
        // Cong -> Ghi chu -> Khach tiep theo -> header cot...
        int khachRong = indexOf(tx, "Khách hàng:");
        int firstHeader = indexOf(tx, "HDRITEM");
        assertTrue(khachRong >= 0 && firstHeader > khachRong,
                "header cot phai duoi Khach hang, khach=" + khachRong
                        + " header=" + firstHeader + " tx=" + tx);
        int itemA1 = indexOf(tx, "ITEM-A1");
        int cong001 = indexOf(tx, "Cộng chứng từ HD-001");
        int note001 = indexOf(tx, "Ghi chú: Ghi chú một");
        int khachLong = indexOf(tx, "Khách hàng: Khách Dài");
        assertTrue(itemA1 > firstHeader, "dong dau duoi header");
        assertTrue(cong001 > itemA1, "Cong duoi dong");
        assertTrue(note001 > cong001, "Ghi chu duoi Cong");
        assertTrue(khachLong > note001, "master tiep theo sau ghi chu");
        // Header cot xuat hien lai truoc dong dau cua HD-LONG.
        int itemL1 = indexOf(tx, "ITEM-L001");
        boolean headerBetween = false;
        for (int i = khachLong; i < itemL1; i++) {
            if (tx.get(i).contains("HDRITEM")) {
                headerBetween = true;
            }
        }
        assertTrue(headerBetween,
                "header cot lap cho master HD-LONG");
        // Moi trang co dong chi tiet deu co header cot.
        for (int p = 0; p < print.getPages().size(); p++) {
            int page = p;
            List<String> pageTexts = placed(print).stream()
                    .filter(a -> a.page() == page)
                    .map(a -> a.text().getFullText()).toList();
            if (pageTexts.stream()
                    .anyMatch(t -> t.startsWith("ITEM-"))) {
                assertTrue(pageTexts.contains("HDRITEM"),
                        "trang " + (p + 1) + " co dong ma thieu header");
            }
        }
        // Khong mat/trung dong, subtotal + grand dung.
        assertEquals(132, tx.stream()
                .filter(t -> t.startsWith("ITEM-")).count(),
                "2 + 130 dong");
        assertTrue(tx.contains("3.000.000"), "subtotal HD-001");
        assertTrue(tx.contains("13.000.000"), "subtotal HD-LONG");
        assertTrue(tx.contains("16.000.000"), "grand");
        // Hang header thang hang: moi o cung hang header cung y
        // (mot trang co the co nhieu master, nhieu hang header).
        List<Placed> allPlaced = placed(print);
        for (Placed h : allPlaced) {
            if (!"HDRITEM".equals(h.text().getFullText())) {
                continue;
            }
            for (String label : List.of("Số lượng", "Thành tiền")) {
                assertTrue(allPlaced.stream().anyMatch(a ->
                        a.page() == h.page()
                                && label.equals(
                                        a.text().getFullText())
                                && a.text().getY()
                                        == h.text().getY()),
                        "header lech bac: " + label + " trang "
                                + (h.page() + 1) + " y="
                                + h.text().getY());
            }
        }
        // Master rong: khong dong trong co border, subtotal 0.
        assertTrue(tx.contains("Cộng chứng từ HD-RONG"));
    }

    // ---------- 3. long free text band flow ----------

    @Test
    void longFreeTextFlowsBelowWithoutOverlap() throws Exception {
        String longCustomer = "Khách hàng: Công ty cổ phần thương mại "
                + "và dịch vụ tổng hợp miền Trung chi nhánh thành phố "
                + "Hồ Chí Minh — phòng mua hàng dự án khu công nghiệp "
                + "TAILCUST";
        String longNote = "Ghi chú: giao hàng theo đợt, kiểm đếm tại "
                + "kho, chứng từ kèm theo gồm phiếu xuất kho, biên bản "
                + "bàn giao, hoá đơn điện tử và xác nhận công nợ "
                + "TAILNOTE";
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(masterRow("HD-DÀI", longCustomer, longNote,
                "ITEM-X1", new BigDecimal("1"),
                new BigDecimal("500000"), false));
        JasperPrint print = renderer.fill(masterDef(), rows,
                Map.of());
        assertNoOverlap(print, "longFreeText");
        List<String> tx = texts(print);
        assertTrue(tx.stream().anyMatch(t -> t.contains("TAILCUST")),
                "duoi ten khach dai con: " + tx);
        assertTrue(tx.stream().anyMatch(t -> t.contains("TAILNOTE")),
                "duoi ghi chu dai con: " + tx);
        // Ngay (element duoi Khach hang trong cung band) khong bi
        // text dai de len: overlap oracle da bat; kiem them thu tu.
        int cust = indexOf(tx, "TAILCUST");
        int date = indexOf(tx, "Ngày:");
        assertTrue(date > cust, "ngay nam duoi khoi khach hang dai");
    }

    // ---------- 4. adversarial rows / wrap modes ----------

    @Test
    void adversarialRowsWrapClipEllipsisScale() throws Exception {
        Map<String, Object> def = base("retest-adv", List.of(
                field("code", "STRING"), field("wrap", "STRING"),
                field("clip", "STRING"), field("ell", "STRING"),
                field("amount", "MONEY")));
        def.put("variables", List.of(
                sumVar("grand", "REPORT", null, "amount")));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG",
                "colSpan", 4, "align", "RIGHT"));
        table.put("columns", List.of(
                col("code", "HDRCODE", 30, "code", null, Map.of()),
                col("wrap", "Cột wrap", 62, "wrap", null,
                        Map.of("wrapMode", "WRAP")),
                col("clip", "Cột clip", 34, "clip", null,
                        Map.of("wrapMode", "CLIP")),
                col("ell", "Cột ellipsis", 34, "ell", null,
                        Map.of("wrapMode", "ELLIPSIS")),
                col("amount", "Số tiền", 26, "amount", "#,##0",
                        Map.of("wrapMode", "SCALE_FONT",
                                "footerExpression", vref("grand")))));
        def.put("bands", List.of(
                band("detail", "DETAIL", 6,
                        List.of(tableEl(table))),
                band("pf", "PAGE_FOOTER", 8, List.of(
                        el("pn", "PAGE_NUMBER", null, 150, 0, 36, 6,
                                null, null)))));
        List<Map<String, Object>> rows = new ArrayList<>();
        String[][] data = {
                {"ADV-01", "Dòng một\nDòng hai\nDòng ba TAILML",
                        "clip-" + "x".repeat(120),
                        "ellipsis-" + "y".repeat(120), "-123456789012345"},
                {"ADV-02", "TokenDai" + "z".repeat(200) + "TAILTOKEN",
                        "ngắn", "ngắn", "987654321098765"},
                {"ADV-03", "中文中文中文中文中文中文中文中文中文中文 TAILCJK",
                        "中文", "中文", "0"},
                {"ADV-04", null, null, null, null},
                {"ADV-05", "Tiếng Việt đầy đủ dấu ăâđêôơư TAILVN",
                        "ăâđêôơư", "ăâđêôơư", "-1"}};
        for (String[] d : data) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("code", d[0]);
            r.put("wrap", d[1]);
            r.put("clip", d[2]);
            r.put("ell", d[3]);
            r.put("amount", d[4] == null ? null
                    : new BigDecimal(d[4]));
            rows.add(r);
        }
        JasperPrint print = renderer.fill(def, rows, Map.of());
        assertNoOverlap(print, "adversarial");
        List<String> tx = texts(print);
        for (String tail : List.of("TAILML", "TAILTOKEN", "TAILCJK",
                "TAILVN", "ADV-04")) {
            assertTrue(tx.stream().anyMatch(t -> t.contains(tail)),
                    "con " + tail + ": " + tx);
        }
        assertTrue(tx.contains("-123.456.789.012.345"),
                "so am lon nguyen ven");
        // Clip/ellipsis khong tran bbox cot (34mm ~ 96pt).
        for (Placed p : placed(print)) {
            String t = p.text().getFullText();
            if (t.startsWith("clip-") || t.startsWith("ellipsis-")) {
                assertTrue(p.text().getWidth() <= 100,
                        "bbox clip/ellipsis trong cot: " + t.length()
                                + " w=" + p.text().getWidth());
                // Cell cao theo hang (border lien tuc) la dung;
                // noi dung phai bi cat/ellipsis, khong tran cot.
                assertTrue(t.length() < 60,
                        "clip/ellipsis da cat noi dung len="
                                + t.length() + " text=" + t);
            }
        }
        // Multiline giu du ca ba dong tren PDF (fullText cua
        // JasperPrint co the rut gon dong giua khi hien thi).
        byte[] pdf = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.PDF);
        PdfReader reader = new PdfReader(pdf);
        StringBuilder pdfText = new StringBuilder();
        for (int i = 1; i <= reader.getNumberOfPages(); i++) {
            pdfText.append(new PdfTextExtractor(reader)
                    .getTextFromPage(i));
        }
        for (String line : List.of("Dòng một", "Dòng hai",
                "Dòng ba")) {
            assertTrue(pdfText.toString().contains(line),
                    "PDF con " + line + ": " + pdfText);
        }
        System.out.println("ADV texts=" + tx);
    }

    // ---------- 5. dynamic column ----------

    @Test
    void dynamicColumnLateFieldAndSensitiveExcluded()
            throws Exception {
        Map<String, Object> secret = new LinkedHashMap<>(
                field("secretSalary", "MONEY"));
        secret.put("label", "Lương bí mật");
        secret.put("sensitive", true);
        Map<String, Object> late = new LinkedHashMap<>(
                field("lateField", "STRING"));
        late.put("label", "Trường muộn");
        Map<String, Object> def = base("retest-dyn", List.of(
                field("code", "STRING"), field("amount", "MONEY"),
                late, secret));
        Map<String, Object> dyn = col("dyn", "Cột động", 50, "*",
                null, Map.of("dynamic", true, "minWidth", mm(24)));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("footerMode", "NONE");
        table.put("overflowPolicy", "SHRINK_PROPORTIONAL");
        table.put("columns", List.of(
                col("code", "HDRCODE", 50, "code", null, Map.of()),
                dyn,
                col("amount", "Số tiền", 40, "amount", "#,##0",
                        Map.of())));
        def.put("bands", List.of(band("detail", "DETAIL", 6,
                List.of(tableEl(table)))));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("code", "DYN-0" + i);
            r.put("amount", new BigDecimal(1000 * i));
            // Field muon: chi xuat hien tu dong 3.
            r.put("lateField", i < 3 ? null : "LATE-VAL-" + i);
            r.put("secretSalary", new BigDecimal("777000000"));
            rows.add(r);
        }
        JasperPrint print = renderer.fill(def, rows, Map.of());
        assertNoOverlap(print, "dynamic");
        List<String> tx = texts(print);
        assertTrue(tx.contains("Trường muộn"),
                "cot dong field muon: " + tx);
        assertTrue(tx.contains("LATE-VAL-5"), "gia tri muon");
        assertFalse(tx.stream().anyMatch(t -> t.contains("bí mật")),
                "sensitive khong lo label");
        assertFalse(tx.stream()
                .anyMatch(t -> t.contains("777.000.000")),
                "sensitive khong lo gia tri");
    }

    // ---------- 6. column width contract ----------

    @Test
    void columnWidthMinMaxFlexFixedGeometry() throws Exception {
        Map<String, Object> def = base("retest-width", List.of(
                field("a", "STRING"), field("b", "STRING"),
                field("c", "STRING"), field("d", "MONEY")));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("footerMode", "NONE");
        table.put("columns", List.of(
                col("a", "HDRA", 30, "a", null,
                        Map.of("fixed", true)),
                col("b", "HDRB", 40, "b", null,
                        Map.of("minWidth", mm(30),
                                "maxWidth", mm(50),
                                "flexWeight", 1)),
                col("c", "HDRC", 40, "c", null,
                        Map.of("minWidth", mm(30),
                                "flexWeight", 3)),
                col("d", "HDRD", 36, "d", "#,##0",
                        Map.of("fixed", true))));
        def.put("bands", List.of(band("detail", "DETAIL", 6,
                List.of(tableEl(table)))));
        List<Map<String, Object>> rows = List.of(Map.of(
                "a", "A1", "b", "B1", "c", "C1",
                "d", new BigDecimal("1000")));
        JasperPrint print = renderer.fill(def, rows, Map.of());
        assertNoOverlap(print, "width");
        Map<String, JRPrintText> hdr = new LinkedHashMap<>();
        for (Placed p : placed(print)) {
            if (p.text().getFullText().startsWith("HDR")) {
                hdr.put(p.text().getFullText(), p.text());
            }
        }
        assertEquals(4, hdr.size(), hdr.keySet().toString());
        double ptPerMm = 72.0 / 25.4;
        System.out.println("WIDTH a=" + hdr.get("HDRA").getWidth()
                + " b=" + hdr.get("HDRB").getWidth()
                + " c=" + hdr.get("HDRC").getWidth()
                + " d=" + hdr.get("HDRD").getWidth());
        assertEquals(30 * ptPerMm, hdr.get("HDRA").getWidth(), 2,
                "fixed a");
        assertEquals(36 * ptPerMm, hdr.get("HDRD").getWidth(), 2,
                "fixed d");
        assertTrue(hdr.get("HDRB").getWidth() <= 50 * ptPerMm + 2,
                "b khong vuot max");
        assertTrue(hdr.get("HDRC").getWidth()
                        > hdr.get("HDRB").getWidth(),
                "flex 3 rong hon flex 1");
        int total = hdr.values().stream()
                .mapToInt(JRPrintText::getWidth).sum();
        assertTrue(total <= 186 * ptPerMm + 2,
                "tong trong vung in: " + total);
        // Canh lien nhau, khong khe/chong.
        List<JRPrintText> sorted = hdr.values().stream()
                .sorted(Comparator.comparingInt(JRPrintText::getX))
                .toList();
        for (int i = 1; i < sorted.size(); i++) {
            int gap = sorted.get(i).getX()
                    - (sorted.get(i - 1).getX()
                            + sorted.get(i - 1).getWidth());
            assertTrue(Math.abs(gap) <= 1,
                    "khe cot " + i + " gapPt=" + gap);
        }
    }

    // ---------- 7. pagination guards ----------

    @Test
    void groupHeaderFooterNotStrandedAndSummaryOnce()
            throws Exception {
        // Nhieu nhom nho: header khong mo coi cuoi trang, footer
        // cung trang voi dong cuoi cua nhom, summary mot lan.
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int g = 1; g <= 30; g++) {
            for (int i = 1; i <= 3; i++) {
                rows.add(masterRow(String.format("HD-%03d", g),
                        "Khách " + g, "n",
                        String.format("ITEM-G%02d-%d", g, i),
                        new BigDecimal("1"),
                        new BigDecimal("10000"), false));
            }
        }
        JasperPrint print = renderer.fill(masterDef(), rows,
                Map.of());
        assertNoOverlap(print, "groupStrand");
        for (int p = 0; p < print.getPages().size(); p++) {
            int page = p;
            List<String> pageTexts = placed(print).stream()
                    .filter(a -> a.page() == page)
                    .map(a -> a.text().getFullText()).toList();
            for (String t : pageTexts) {
                if (t.startsWith("Khách hàng:")) {
                    assertTrue(pageTexts.stream()
                            .anyMatch(x -> x.startsWith("ITEM-")),
                            "group header mo coi trang " + (p + 1));
                }
            }
        }
        List<String> tx = texts(print);
        assertEquals(90, tx.stream()
                .filter(t -> t.startsWith("ITEM-")).count());
        assertEquals(1, tx.stream()
                .filter("TỔNG CỘNG"::equals).count());
        assertTrue(tx.contains("900.000"), "grand 90x10.000");
    }

    @Test
    void summaryOnlyLastPageExistsAndNotDuplicated()
            throws Exception {
        // Tim N sao cho summary roi sang trang rieng (khong dong
        // chi tiet): tong khong mat, khong trung, overlap 0.
        boolean found = false;
        for (int n = 20; n <= 90 && !found; n++) {
            JasperPrint print = renderer.fill(cleanDef("SUMMARY"),
                    cleanRows(n), Map.of());
            int last = print.getPages().size() - 1;
            List<String> lastTexts = placed(print).stream()
                    .filter(a -> a.page() == last)
                    .map(a -> a.text().getFullText()).toList();
            if (lastTexts.contains("TỔNG CỘNG")
                    && lastTexts.stream()
                            .noneMatch(t -> t.startsWith("ROW-"))) {
                found = true;
                assertNoOverlap(print, "summaryOnlyLast n=" + n);
                long grand = texts(print).stream()
                        .filter("TỔNG CỘNG"::equals).count();
                assertEquals(1, grand);
                System.out.println("SUMMARY-ONLY n=" + n
                        + " pages=" + print.getPages().size());
            }
        }
        assertTrue(found, "co N de summary trang rieng");
    }

    @Test
    void emptyRowsAndEmptyMasterDoNotCrash() throws Exception {
        JasperPrint empty = renderer.fill(cleanDef("SUMMARY"),
                List.of(), Map.of());
        assertNoOverlap(empty, "emptyRows");
        System.out.println("EMPTY pages="
                + empty.getPages().size() + " texts=" + texts(empty));
        JasperPrint oneEmptyMaster = renderer.fill(masterDef(),
                List.of(masterRow("HD-RONG", "Khách Rỗng", "rỗng",
                        null, null, null, true)), Map.of());
        assertNoOverlap(oneEmptyMaster, "emptyMaster");
        List<String> tx = texts(oneEmptyMaster);
        assertTrue(tx.stream()
                .anyMatch(t -> t.contains("Khách Rỗng")), tx.toString());
        assertTrue(tx.contains("0"), "subtotal master rong = 0: " + tx);
    }

    @Test
    void keepTogetherWidowOrphanMinRows() throws Exception {
        Map<String, Object> def = masterDef();
        // rows.detail: orphan/widow guard 3 dong + keepTogether.
        for (Map<String, Object> b
                : (List<Map<String, Object>>) def.get("bands")) {
            if ("DETAIL".equals(b.get("type"))) {
                Map<String, Object> tableEl =
                        ((List<Map<String, Object>>) b
                                .get("elements")).get(0);
                Map<String, Object> table = new LinkedHashMap<>(
                        (Map<String, Object>) tableEl.get("table"));
                table.put("rows", Map.of("detail", Map.of(
                        "keepTogether", true,
                        "minRowsAtPageStart", 3,
                        "minRowsAtPageEnd", 3,
                        "splitPolicy", "PREVENT")));
                tableEl.put("table", table);
            }
            if ("GROUP_HEADER".equals(b.get("type"))) {
                b.put("keepTogether", true);
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int g = 1; g <= 25; g++) {
            for (int i = 1; i <= 4; i++) {
                rows.add(masterRow(String.format("HD-%03d", g),
                        "Khách " + g, "n",
                        String.format("ITEM-K%02d-%d", g, i),
                        new BigDecimal("1"),
                        new BigDecimal("10000"), false));
            }
        }
        JasperPrint print = renderer.fill(def, rows, Map.of());
        assertNoOverlap(print, "keepTogether");
        // Moi nhom nho nam tron mot trang: header, 4 dong, footer
        // cung trang (khong widow/orphan tach nhom).
        List<Placed> all = placed(print);
        for (int g = 1; g <= 25; g++) {
            String code = String.format("HD-%03d", g);
            java.util.Set<Integer> pages = new java.util.HashSet<>();
            for (Placed a : all) {
                String t = a.text().getFullText();
                if (t.contains("Số: " + code)
                        || t.contains("Cộng chứng từ " + code)
                        || t.startsWith(String.format(
                                "ITEM-K%02d-", g))) {
                    pages.add(a.page());
                }
            }
            assertEquals(1, pages.size(),
                    "nhom " + code + " tach trang: " + pages);
        }
        System.out.println("KEEP pages=" + print.getPages().size());
    }
}
