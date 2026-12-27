package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportContentProfile;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportTextMetrics;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.type.RunDirectionEnum;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Slice A backend Jasper IR regression (2026-12-26): repeat column
 * header split from the customer block, column grid /
 * dynamic-nested / group-subtotal / crosstab semantics learned
 * clean-room from DynamicReports behaviour (no copied code/API,
 * no dual compiler), font fallback for emoji/RTL, and extreme
 * numbers that scale instead of wrapping or losing their tail.
 * Oracle: ugly sales HD-001..004 (120-line master), 10k rows,
 * PDF/XLSX/DOCX parse-back, row-id order, overlap, totals, header
 * counts.
 */
class ReportSliceAJasperIrTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();

    // ---------- helpers ----------

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> salesDef() throws Exception {
        Path path = Path.of("..", "..", "..", "contracts", "report",
                "examples", "sales-invoice-master-detail.report.json");
        return new ObjectMapper().readValue(Files.readString(path),
                new TypeReference<Map<String, Object>>() { });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> groupOf(
            Map<String, Object> def) {
        return ((List<Map<String, Object>>) def.get("groups")).get(0);
    }

    /** Print texts with absolute coordinates (frames flattened). */
    private record Placed(JRPrintText text, int x, int y) {
    }

    private static List<Placed> placed(JasperPrint print) {
        List<Placed> out = new ArrayList<>();
        for (var page : print.getPages()) {
            collect(page.getElements(), 0, 0, out);
        }
        return out;
    }

    private static void collect(List<? extends JRPrintElement> els,
            int offsetX, int offsetY, List<Placed> out) {
        for (JRPrintElement el : els) {
            if (el instanceof JRPrintText t
                    && t.getFullText() != null
                    && !t.getFullText().isBlank()) {
                out.add(new Placed(t, offsetX + t.getX(),
                        offsetY + t.getY()));
            } else if (el instanceof JRPrintFrame frame) {
                collect(frame.getElements(), offsetX + frame.getX(),
                        offsetY + frame.getY(), out);
            }
        }
    }

    private static List<String> texts(JasperPrint print) {
        return placed(print).stream()
                .map(p -> p.text().getFullText()).toList();
    }

    private static long countContaining(List<String> texts,
            String needle) {
        return texts.stream().filter(t -> t.contains(needle)).count();
    }

    private static List<String> rowIds(List<String> texts) {
        List<String> found = new ArrayList<>();
        Pattern pattern = Pattern.compile("(ROW|R120)-(\\d+)");
        for (String text : texts) {
            Matcher m = pattern.matcher(text);
            while (m.find()) {
                found.add(m.group());
            }
        }
        return found;
    }

    private static void assertNoOverlap(JasperPrint print) {
        for (var page : print.getPages()) {
            List<Placed> pageTexts = new ArrayList<>();
            collect(page.getElements(), 0, 0, pageTexts);
            for (int i = 0; i < pageTexts.size(); i++) {
                for (int j = i + 1; j < pageTexts.size(); j++) {
                    Placed a = pageTexts.get(i);
                    Placed b = pageTexts.get(j);
                    int ox = Math.min(a.x() + a.text().getWidth(),
                            b.x() + b.text().getWidth())
                            - Math.max(a.x(), b.x());
                    int oy = Math.min(a.y() + a.text().getHeight(),
                            b.y() + b.text().getHeight())
                            - Math.max(a.y(), b.y());
                    assertFalse(ox > 2 && oy > 2,
                            "overlap: " + a.text().getFullText()
                                    + " x "
                                    + b.text().getFullText());
                }
            }
        }
    }

    /** Every formatted number/date fits its cell inner width on
     *  one line at its printed font size: no wrap, no lost tail. */
    private static void assertFormattedCellsFit(JasperPrint print) {
        java.awt.image.BufferedImage image =
                new java.awt.image.BufferedImage(1, 1,
                        java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D graphics = image.createGraphics();
        try {
            for (Placed placed : placed(print)) {
                JRPrintText text = placed.text();
                if (text.getPattern() == null) {
                    continue;
                }
                String value = text.getFullText().replace("\n", "");
                assertFalse(text.getFullText().contains("\n"),
                        "formatted value wrapped: "
                                + text.getFullText());
                java.awt.Font font = new java.awt.Font("DejaVu Sans",
                        (text.isBold() ? java.awt.Font.BOLD : 0)
                                | (text.isItalic()
                                        ? java.awt.Font.ITALIC : 0),
                        Math.round(text.getFontSize()))
                        .deriveFont(text.getFontSize());
                double width = font.getStringBounds(value,
                        new java.awt.font.FontRenderContext(null,
                                true, true)).getWidth();
                int padLeft = text.getLineBox() == null
                        || text.getLineBox().getLeftPadding() == null
                        ? 0 : text.getLineBox().getLeftPadding();
                int padRight = text.getLineBox() == null
                        || text.getLineBox().getRightPadding() == null
                        ? 0 : text.getLineBox().getRightPadding();
                double inner = text.getWidth() - padLeft - padRight;
                assertTrue(width <= inner + 0.5,
                        "formatted value overflows inner width: "
                                + value + " width=" + width
                                + " inner=" + inner + " font="
                                + text.getFontSize());
            }
        } finally {
            graphics.dispose();
        }
    }

    private static String zipEntry(byte[] zip, String name)
            throws Exception {
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (entry.getName().equals(name)) {
                    return new String(in.readAllBytes(),
                            StandardCharsets.UTF_8);
                }
            }
        }
        return "";
    }

    /**
     * DOCX parse-back text: the exporter writes emoji outside
     * the print font set as numeric character references
     * (&#127483;&#127475; for the flag) under the native
     * table default, which Word renders identically to the
     * literal codepoints. Decode decimal/hex references so
     * content assertions judge the text, not the encoding.
     */
    private static String decodeXmlRefs(String xml) {
        Matcher matcher = Pattern
                .compile("&#(x[0-9a-fA-F]+|\\d+);")
                .matcher(xml);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String ref = matcher.group(1);
            int codePoint = ref.startsWith("x")
                    ? Integer.parseInt(ref.substring(1), 16)
                    : Integer.parseInt(ref);
            matcher.appendReplacement(out, Matcher.quoteReplacement(
                    new String(Character.toChars(codePoint))));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    private static Map<String, Object> field(String key, String type) {
        return Map.of("key", key, "label", key, "type", type);
    }

    private static Map<String, Object> baseDef(String key,
            List<Map<String, Object>> fields) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", key);
        def.put("name", key);
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation",
                "PORTRAIT", "margins", Map.of("top", mm(12),
                        "right", mm(12), "bottom", mm(12),
                        "left", mm(12))));
        Map<String, Object> ds = new LinkedHashMap<>();
        ds.put("sourceType", "RECORD_TYPE");
        ds.put("sourceKey", "x");
        ds.put("maxRows", 100000);
        ds.put("fields", fields);
        def.put("dataset", ds);
        return def;
    }

    private static Map<String, Object> band(String key, String type,
            String groupKey, double height,
            List<Map<String, Object>> elements) {
        Map<String, Object> band = new LinkedHashMap<>();
        band.put("key", key);
        band.put("type", type);
        if (groupKey != null) {
            band.put("groupKey", groupKey);
        }
        band.put("height", mm(height));
        band.put("elements", elements);
        return band;
    }

    private static Map<String, Object> textEl(String key, String text,
            double width) {
        Map<String, Object> el = new LinkedHashMap<>();
        el.put("key", key);
        el.put("type", "TEXT");
        el.put("text", text);
        el.put("x", mm(0));
        el.put("y", mm(0));
        el.put("width", mm(width));
        el.put("height", mm(8));
        return el;
    }

    // ---------- repeat header split ----------

    @Test
    void salesRepeatHeaderSplitsCustomerBlock() throws Exception {
        Map<String, Object> def = salesDef();
        assertTrue(new ReportDefinitionValidator().validate(def)
                .isEmpty());
        List<Map<String, Object>> rows =
                ReportFlowLayoutTest.uglySalesRows();
        // Emoji the base DejaVu face cannot print, in ROW-8.
        rows.get(8).put("itemName",
                "ROW-8 Emoji 😀 🇻🇳 👨‍👩‍👧 👍🏽 🫠 RTL مرحبا שלום dấu ệ ộ ữ");
        JasperPrint print = renderer.fill(def, rows, Map.of());
        List<String> texts = texts(print);
        // Customer block once per master, column header once per
        // page (continuation pages repeat only the column header).
        assertEquals(4, countContaining(texts, "Khách hàng:"),
                texts.toString());
        assertEquals(print.getPages().size(),
                countContaining(texts, "Tên hàng"));
        assertEquals(157, rowIds(texts).size());
        assertEquals("ROW-1", rowIds(texts).get(0));
        assertEquals("R120-120",
                rowIds(texts).get(rowIds(texts).size() - 1));
        assertNoOverlap(print);
        assertFormattedCellsFit(print);
        String all = String.join("\n", texts);
        assertTrue(all.contains("987.653.333.345.679"),
                "extreme detail tail");
        assertTrue(all.contains("118.518.400.001.481.480"),
                "HD-004 subtotal tail");
        assertTrue(all.contains("130.370.240.001.629.628"),
                "grand total tail");
        assertTrue(all.contains("🇻🇳") && all.contains("🫠")
                && all.contains("مرحبا") && all.contains("שלום"),
                "emoji/RTL codepoints preserved");
    }

    @Test
    void salesPoliciesKeepCustomerBlockOncePerMaster()
            throws Exception {
        for (String policy : List.of("CONTINUOUS", "KEEP_TOGETHER",
                "NEW_PAGE_PER_GROUP")) {
            Map<String, Object> def = salesDef();
            groupOf(def).put("pageBreakPolicy", policy);
            JasperPrint print = renderer.fill(def,
                    ReportFlowLayoutTest.uglySalesRows(), Map.of());
            List<String> texts = texts(print);
            assertEquals(4, countContaining(texts, "Khách hàng:"),
                    policy);
            assertTrue(countContaining(texts, "Tên hàng") >= 4,
                    policy + " column header repeats");
            assertEquals(157, rowIds(texts).size(), policy);
            assertNoOverlap(print);
        }
        // Group repeatHeader=false does not stop the column
        // header: the two repeat layers are independent, and
        // the master block never reprints either way.
        Map<String, Object> def = salesDef();
        groupOf(def).put("repeatHeader", false);
        JasperPrint print = renderer.fill(def,
                ReportFlowLayoutTest.uglySalesRows(), Map.of());
        List<String> texts = texts(print);
        assertEquals(4, countContaining(texts, "Khách hàng:"));
        assertEquals(print.getPages().size(),
                countContaining(texts, "Tên hàng"));
        assertEquals(157, rowIds(texts).size());
    }

    @Test
    void tenThousandRowsKeepOrderHeaderAndTotals() throws Exception {
        Map<String, Object> def = salesDef();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 10_000; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", "HD-10K");
            row.put("customerName", "Khách mười nghìn dòng");
            row.put("issueDate", java.time.LocalDate.of(2026, 12, 26));
            row.put("note", "Ngắn");
            row.put("itemName", "ROW-" + i + " Hàng hoá");
            row.put("qty", BigDecimal.ONE);
            row.put("unitPrice", BigDecimal.valueOf(1000));
            row.put("amount", BigDecimal.valueOf(1000));
            row.put("vatAmount", BigDecimal.valueOf(100));
            row.put("totalWithVat", BigDecimal.valueOf(1100));
            row.put("__detailEmpty", false);
            rows.add(row);
        }
        long started = System.nanoTime();
        JasperPrint print = renderer.fill(def, rows, Map.of());
        long millis = (System.nanoTime() - started) / 1_000_000;
        List<String> texts = texts(print);
        List<String> ids = rowIds(texts);
        assertEquals(10_000, ids.size());
        assertEquals("ROW-1", ids.get(0));
        assertEquals("ROW-10000", ids.get(ids.size() - 1));
        assertEquals(1, countContaining(texts, "Khách hàng:"));
        assertEquals(print.getPages().size(),
                countContaining(texts, "Tên hàng"));
        assertTrue(String.join("\n", texts)
                .contains("10.000.000"), "10k subtotal");
        assertTrue(millis < 30_000, "10k fill ms=" + millis);
    }

    @Test
    void salesExportsParseBackPdfXlsxDocx() throws Exception {
        Map<String, Object> def = salesDef();
        List<Map<String, Object>> rows =
                ReportFlowLayoutTest.uglySalesRows();
        rows.get(8).put("itemName",
                "ROW-8 Emoji 😀 🇻🇳 👨‍👩‍👧 👍🏽 🫠 RTL مرحبا");
        byte[] pdf = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.PDF);
        byte[] xlsx = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.XLSX);
        byte[] docx = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.DOCX);
        assertTrue(new String(pdf, 0, 4, StandardCharsets.US_ASCII)
                .equals("%PDF"));
        // XLSX: numeric cells stay numeric, text survives, the
        // font set exports as a real family name.
        String sheet = zipEntry(xlsx, "xl/worksheets/sheet1.xml");
        String shared = zipEntry(xlsx, "xl/sharedStrings.xml");
        String styles = zipEntry(xlsx, "xl/styles.xml");
        assertTrue(sheet.contains("9.87653333345679E14"),
                "xlsx numeric extreme amount");
        assertFalse(sheet.contains("<f>"),
                "xlsx must not carry formulas");
        assertTrue(shared.contains("ROW-37"), "xlsx row id");
        assertTrue(shared.contains("🇻🇳"), "xlsx emoji text");
        assertFalse(styles.contains("Report Sans"),
                "xlsx must not name the font set");
        // DOCX: text + emoji + real font family.
        String document = decodeXmlRefs(
                zipEntry(docx, "word/document.xml"));
        assertTrue(document.contains("Khách hàng:"), "docx customer");
        assertTrue(document.contains(
                "😀 🇻🇳 👨‍👩‍👧 👍🏽 🫠"), "docx emoji");
        assertTrue(document.contains("987.653.333.345.679"),
                "docx extreme tail");
        assertFalse(document.contains("Report Sans"),
                "docx must not name the font set");
        // Evidence hook for the slice report: only when asked.
        String evidenceDir = System.getProperty(
                "report.sliceA.evidenceDir");
        if (evidenceDir != null && !evidenceDir.isBlank()) {
            Path dir = Path.of(evidenceDir);
            Files.createDirectories(dir);
            Files.write(dir.resolve("sales-ugly.pdf"), pdf);
            Files.write(dir.resolve("sales-ugly.xlsx"), xlsx);
            Files.write(dir.resolve("sales-ugly.docx"), docx);
        }
    }

    // ---------- group subtotal / crosstab ----------

    @Test
    void threeLevelSubtotalsCarryGroupValue() throws Exception {
        Map<String, Object> def = baseDef("group3", List.of(
                field("region", "STRING"), field("customer", "STRING"),
                field("period", "STRING"), field("item", "STRING"),
                field("amount", "MONEY")));
        def.put("groups", List.of(
                Map.of("key", "byRegion", "field", "region",
                        "repeatHeader", true,
                        "pageBreakPolicy", "CONTINUOUS"),
                Map.of("key", "byCustomer", "field", "customer",
                        "repeatHeader", true,
                        "pageBreakPolicy", "CONTINUOUS"),
                Map.of("key", "byPeriod", "field", "period",
                        "repeatHeader", true,
                        "pageBreakPolicy", "CONTINUOUS")));
        @SuppressWarnings("unchecked")
        Map<String, Object> ds =
                (Map<String, Object>) def.get("dataset");
        ds.put("sort", List.of(
                Map.of("field", "region", "direction", "ASC"),
                Map.of("field", "customer", "direction", "ASC"),
                Map.of("field", "period", "direction", "ASC")));
        var sum = Map.of("kind", "FUNCTION", "function", "SUM",
                "args", List.of(Map.of("kind", "FIELD",
                        "ref", "amount")));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 1, "align", "RIGHT"));
        table.put("groupFooterLabel", Map.of("text", "Cộng",
                "colSpan", 1, "align", "RIGHT"));
        table.put("columns", List.of(
                Map.of("key", "item", "label", "Mặt hàng",
                        "width", mm(126), "expression",
                        Map.of("kind", "FIELD", "ref", "item")),
                Map.of("key", "amount", "label", "Thành tiền",
                        "width", mm(60), "align", "RIGHT",
                        "format", "#,##0", "expression",
                        Map.of("kind", "FIELD", "ref", "amount"),
                        "footerExpression", sum,
                        "groupFooterExpression", sum)));
        Map<String, Object> tel = new LinkedHashMap<>();
        tel.put("key", "lines");
        tel.put("type", "TABLE");
        tel.put("x", mm(0));
        tel.put("y", mm(0));
        tel.put("width", mm(186));
        tel.put("height", mm(6));
        tel.put("table", table);
        def.put("bands", List.of(
                band("gh1", "GROUP_HEADER", "byRegion", 8,
                        List.of(textEl("r", "Khu vực: {{region}}",
                                186))),
                band("gh2", "GROUP_HEADER", "byCustomer", 8,
                        List.of(textEl("c",
                                "Khách hàng: {{customer}}", 186))),
                band("gh3", "GROUP_HEADER", "byPeriod", 8,
                        List.of(textEl("p", "Kỳ: {{period}}", 186))),
                band("detail", "DETAIL", null, 6, List.of(tel))));
        List<Map<String, Object>> rows = new ArrayList<>();
        String[][] combos = {{"Bắc", "KH-A", "2026-01"},
                {"Bắc", "KH-A", "2026-02"},
                {"Bắc", "KH-B", "2026-01"},
                {"Nam", "KH-C", "2026-01"}};
        int id = 0;
        for (String[] combo : combos) {
            for (int i = 0; i < 3; i++) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("region", combo[0]);
                row.put("customer", combo[1]);
                row.put("period", combo[2]);
                row.put("item", "ITEM-" + (++id));
                row.put("amount", BigDecimal.valueOf(1_000_000L * id));
                rows.add(row);
            }
        }
        assertTrue(new ReportDefinitionValidator().validate(def)
                .isEmpty());
        JasperPrint print = renderer.fill(def, rows, Map.of());
        List<String> texts = texts(print);
        String all = String.join("\n", texts);
        // Each level names its group value; totals stay exact.
        for (String label : List.of("Cộng 2026-01", "Cộng 2026-02",
                "Cộng KH-A", "Cộng KH-B", "Cộng KH-C", "Cộng Bắc",
                "Cộng Nam", "TỔNG CỘNG")) {
            assertTrue(all.contains(label), label + " in " + all);
        }
        for (String total : List.of("6.000.000", "15.000.000",
                "21.000.000", "24.000.000", "45.000.000",
                "33.000.000", "78.000.000")) {
            assertTrue(all.contains(total), total);
        }
        assertNoOverlap(print);
        assertFormattedCellsFit(print);
    }

    @Test
    void crosstabLongLabelsAndHugeMeasureFit() throws Exception {
        Map<String, Object> def = baseDef("crosstab-x", List.of(
                field("region", "STRING"), field("month", "STRING"),
                field("amount", "MONEY")));
        Map<String, Object> ct = new LinkedHashMap<>();
        ct.put("key", "ct");
        ct.put("type", "CROSSTAB");
        ct.put("x", mm(0));
        ct.put("y", mm(0));
        ct.put("width", mm(186));
        ct.put("height", mm(40));
        ct.put("crosstab", Map.of("rowField", "region",
                "columnField", "month", "measureField", "amount",
                "aggregation", "SUM", "format", "#,##0",
                "showTotals", true, "rowLabel",
                "Khu vực bán hàng rất dài cần wrap"));
        Map<String, Object> detailEl = new LinkedHashMap<>();
        detailEl.put("key", "d");
        detailEl.put("type", "FIELD");
        detailEl.put("x", mm(0));
        detailEl.put("y", mm(0));
        detailEl.put("width", mm(60));
        detailEl.put("height", mm(8));
        detailEl.put("expression",
                Map.of("kind", "FIELD", "ref", "region"));
        def.put("bands", List.of(
                band("title", "TITLE", null, 10,
                        List.of(textEl("t", "Bảng chéo", 186))),
                band("detail", "DETAIL", null, 6, List.of(detailEl)),
                band("summary", "SUMMARY", null, 50, List.of(ct))));
        List<Map<String, Object>> rows = new ArrayList<>();
        String[] regions = {"Khu vực miền Bắc mở rộng đặc biệt dài",
                "Nam", "Trung"};
        String[] months = {"Tháng 01/2026", "Tháng 02/2026",
                "Tháng 03/2026", "Tháng 04/2026", "Tháng 05/2026",
                "Tháng 06/2026"};
        for (String region : regions) {
            for (String month : months) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("region", region);
                row.put("month", month);
                row.put("amount",
                        new BigDecimal("987653333345679"));
                rows.add(row);
            }
        }
        assertTrue(new ReportDefinitionValidator().validate(def)
                .isEmpty());
        JasperPrint print = renderer.fill(def, rows, Map.of());
        List<String> texts = texts(print);
        String all = String.join("\n", texts);
        assertTrue(all.contains("987.653.333.345.679"),
                "crosstab measure tail");
        assertTrue(all.contains("17.777.760.000.222.222"),
                "crosstab grand total tail");
        assertTrue(all.contains("5.925.920.000.074.074"),
                "crosstab row total tail");
        // Row header repeats on every crosstab page and the long
        // row label fits one line in its widened header.
        assertTrue(countContaining(texts,
                "Khu vực bán hàng rất dài cần wrap") >= 2,
                "row header repeats across column pages");
        Placed longLabel = placed(print).stream()
                .filter(p -> p.text().getFullText().equals(
                        "Khu vực miền Bắc mở rộng đặc biệt dài")
                        && p.text().getWidth() > 190)
                .findFirst().orElseThrow();
        assertTrue(longLabel.text().getHeight() <= 18,
                "long row label one line, height="
                        + longLabel.text().getHeight());
        assertFormattedCellsFit(print);
        byte[] xlsx = renderer.render(def, rows, Map.of(),
                JasperReportRenderer.Format.XLSX);
        assertTrue(zipEntry(xlsx, "xl/sharedStrings.xml")
                .contains("Khu vực miền Bắc")
                || zipEntry(xlsx, "xl/worksheets/sheet1.xml")
                        .contains("9.87653333345679E14"),
                "crosstab xlsx content");
    }

    // ---------- content profile ----------

    @Test
    void profileComputedGroupSubtotalDynamicAndMasked() {
        // Computed column profiles by evaluated value, not header.
        Map<String, Object> def = baseDef("profile-x", List.of(
                field("item", "STRING"), field("qty", "NUMBER"),
                field("price", "MONEY"), field("code", "STRING")));
        def.put("groups", List.of(Map.of("key", "byCode",
                "field", "code", "repeatHeader", true)));
        var computed = Map.of("kind", "BINARY",
                "operator", "MULTIPLY", "args", List.of(
                        Map.of("kind", "FIELD", "ref", "qty"),
                        Map.of("kind", "FIELD", "ref", "price")));
        var sumComputed = Map.of("kind", "FUNCTION",
                "function", "SUM", "args", List.of(computed));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("columns", List.of(
                Map.of("key", "item", "label", "Hàng",
                        "width", mm(90), "expression",
                        Map.of("kind", "FIELD", "ref", "item")),
                Map.of("key", "computed", "label", "Tính",
                        "width", mm(30), "align", "RIGHT",
                        "format", "#,##0", "expression", computed,
                        "footerExpression", sumComputed,
                        "groupFooterExpression", sumComputed)));
        Map<String, Object> tel = new LinkedHashMap<>();
        tel.put("key", "lines");
        tel.put("type", "TABLE");
        tel.put("x", mm(0));
        tel.put("y", mm(0));
        tel.put("width", mm(186));
        tel.put("height", mm(6));
        tel.put("table", table);
        def.put("bands", List.of(band("detail", "DETAIL", null, 6,
                List.of(tel))));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("item", "ITEM-" + i);
            row.put("qty", BigDecimal.valueOf(999999));
            row.put("price", BigDecimal.valueOf(987654321));
            row.put("code", i < 5 ? "HD-001" : "HD-002");
            rows.add(row);
        }
        var profile = ReportContentProfile.profile(def, rows,
                Set.of());
        var computedContent = profile.get("lines").get("computed");
        assertTrue(computedContent.desiredMm() > 35,
                "computed desired " + computedContent);
        assertTrue(computedContent.numeric());
        // Masked dependency collapses to *** width.
        var maskedProfile = ReportContentProfile.profile(def, rows,
                Set.of("price"));
        assertTrue(maskedProfile.get("lines").get("computed")
                .desiredMm() < 15, "masked computed must not leak");

        // Group subtotal larger than grand total (cancelling
        // groups) still sizes the column.
        Map<String, Object> def2 = baseDef("profile-y", List.of(
                field("code", "STRING"), field("amount", "MONEY")));
        def2.put("groups", List.of(Map.of("key", "byCode",
                "field", "code", "repeatHeader", true)));
        var sum = Map.of("kind", "FUNCTION", "function", "SUM",
                "args", List.of(Map.of("kind", "FIELD",
                        "ref", "amount")));
        Map<String, Object> table2 = new LinkedHashMap<>();
        table2.put("columns", List.of(Map.of("key", "amount",
                "label", "Tiền", "width", mm(40), "format", "#,##0",
                "expression", Map.of("kind", "FIELD",
                        "ref", "amount"),
                "footerExpression", sum,
                "groupFooterExpression", sum)));
        Map<String, Object> tel2 = new LinkedHashMap<>(tel);
        tel2.put("table", table2);
        def2.put("bands", List.of(band("detail", "DETAIL", null, 6,
                List.of(tel2))));
        List<Map<String, Object>> rows2 = List.of(
                Map.of("code", "A", "amount",
                        new BigDecimal("900000000000")),
                Map.of("code", "B", "amount",
                        new BigDecimal("-899000000000")));
        double desired = ReportContentProfile.profile(def2, rows2,
                Set.of()).get("lines").get("amount").desiredMm();
        double subtotalMm = ReportTextMetrics.widthMm(
                "900.000.000.000", true, 9);
        assertTrue(desired >= subtotalMm,
                "subtotal sizes column: desired=" + desired
                        + " subtotalMm=" + subtotalMm);

        // Dynamic leaves profile with their own format/type.
        Map<String, Object> def3 = baseDef("profile-z", List.of(
                field("name", "STRING"), field("amount", "MONEY"),
                Map.of("key", "salary", "label", "salary",
                        "type", "MONEY", "sensitive", true)));
        Map<String, Object> table3 = new LinkedHashMap<>();
        table3.put("columns", List.of(Map.of("key", "dyn",
                "label", "Động", "width", mm(40), "dynamic", true,
                "format", "#,##0.00", "expression",
                Map.of("kind", "FIELD", "ref", "*"))));
        Map<String, Object> tel3 = new LinkedHashMap<>(tel);
        tel3.put("table", table3);
        def3.put("bands", List.of(band("detail", "DETAIL", null, 6,
                List.of(tel3))));
        List<Map<String, Object>> rows3 = List.of(Map.of(
                "name", "Tên khách hàng rất dài để kiểm tra wrap",
                "amount", new BigDecimal("987654321"),
                "salary", new BigDecimal("123")));
        var dynamicProfile = ReportContentProfile.profile(def3,
                rows3, Set.of()).get("lines");
        assertFalse(dynamicProfile.containsKey("salary"),
                "sensitive field profiled");
        assertFalse(dynamicProfile.get("name").numeric(),
                "string leaf profiled as numeric");
        assertTrue(dynamicProfile.get("amount").numeric());
        assertTrue(dynamicProfile.get("amount").desiredMm() > 25,
                "money leaf with decimals: "
                        + dynamicProfile.get("amount"));
    }

    // ---------- font fallback / RTL ----------

    @Test
    void emojiClustersMeasureOneEmAndRtlParagraph() throws Exception {
        double emMm = 9 * 25.4 / 72.0;
        assertEquals(emMm, ReportTextMetrics.widthMm("🇻🇳", false, 9),
                0.01);
        assertEquals(emMm,
                ReportTextMetrics.widthMm("👨‍👩‍👧", false, 9), 0.01);
        assertEquals(emMm, ReportTextMetrics.widthMm("👍🏽", false, 9),
                0.01);
        assertEquals(emMm, ReportTextMetrics.widthMm("🫠", false, 9),
                0.01);
        double plain = ReportTextMetrics.widthMm("ab", false, 9);
        assertEquals(plain + emMm,
                ReportTextMetrics.widthMm("a🇻🇳b", false, 9), 0.01);

        // Pure RTL value prints as an RTL paragraph.
        Map<String, Object> def = salesDef();
        List<Map<String, Object>> rows =
                ReportFlowLayoutTest.uglySalesRows().subList(0, 1);
        rows = new ArrayList<>(rows);
        Map<String, Object> row = new LinkedHashMap<>(rows.get(0));
        row.put("itemName", "شركة التجارة والخدمات");
        rows.set(0, row);
        JasperPrint print = renderer.fill(def, rows, Map.of());
        Placed arabic = placed(print).stream()
                .filter(p -> p.text().getFullText()
                        .equals("شركة التجارة والخدمات"))
                .findFirst().orElseThrow();
        assertEquals(RunDirectionEnum.RTL,
                arabic.text().getRunDirection());
    }
}
