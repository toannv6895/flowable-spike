package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import com.example.spike.audit.api.AuditTrail;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportRenderService;

/**
 * XLSX numeric/date cells + formula-injection guard and the
 * consistent governor policy (10.000 rows; PDF/DOCX 500 pages;
 * XLSX no page cap; friendly early refusal + audit reason).
 */
class ReportXlsxGovernorTest {

    private static Map<String, Object> mm(int value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> field(String key, String type) {
        return Map.of("key", key, "label", key, "type", type);
    }

    private static Map<String, Object> element(String key, String ref,
                                               String format, int x,
                                               int width) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", "FIELD");
        element.put("expression", Map.of("kind", "FIELD", "ref", ref));
        if (format != null) {
            element.put("format", format);
        }
        element.put("x", mm(x));
        element.put("y", mm(0));
        element.put("width", mm(width));
        element.put("height", mm(6));
        return element;
    }

    private static Map<String, Object> definition() {
        Map<String, Object> titleText = new LinkedHashMap<>();
        titleText.put("key", "t");
        titleText.put("type", "TEXT");
        titleText.put("text", "=SUM(A1:A2)");
        titleText.put("x", mm(0));
        titleText.put("y", mm(0));
        titleText.put("width", mm(60));
        titleText.put("height", mm(6));
        return Map.of(
                "schemaVersion", 1, "key", "xlsx-gov", "name", "XLSX",
                "locale", "vi-VN",
                "page", Map.of("size", "A4", "orientation", "PORTRAIT",
                        "margins", Map.of("top", mm(12), "right", mm(12),
                                "bottom", mm(12), "left", mm(12))),
                "dataset", Map.of("sourceType", "RECORD_TYPE",
                        "sourceKey", "invoice", "maxRows", 10_000,
                        "fields", List.of(
                                field("code", "STRING"),
                                field("amount", "MONEY"),
                                field("qty", "NUMBER"),
                                field("price", "MONEY"),
                                field("pct", "NUMBER"),
                                field("day", "DATE"),
                                field("note", "STRING"),
                                field("rawnum", "NUMBER"))),
                "bands", List.of(
                        Map.of("key", "title", "type", "TITLE",
                                "height", mm(8),
                                "elements", List.of(titleText)),
                        Map.of("key", "detail", "type", "DETAIL",
                                "height", mm(6),
                                "elements", List.of(
                                        element("e1", "code", null, 0, 20),
                                        element("e2", "amount", "#,##0", 21, 25),
                                        element("e3", "qty", "#,##0.##", 47, 18),
                                        element("e4", "price", "#,##0.00", 66, 25),
                                        element("e5", "pct", "0.00%", 92, 15),
                                        element("e6", "day", "dd/MM/yyyy", 108, 23),
                                        element("e7", "note", null, 132, 30),
                                        element("e8", "rawnum", null, 163, 20)))));
    }

    private static Map<String, Object> row(String code, String amount,
                                           String note) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("code", code);
        row.put("amount", new BigDecimal(amount));
        row.put("qty", new BigDecimal("2.5"));
        row.put("price", new BigDecimal("1234567.89"));
        row.put("pct", new BigDecimal("0.125"));
        row.put("day", LocalDate.of(2026, 12, 25));
        row.put("note", note);
        row.put("rawnum", new BigDecimal("-9876.54"));
        return row;
    }

    /** Parsed XLSX: shared strings + cells with resolved numFmt. */
    private record Sheet(List<String> sharedStrings,
                         Map<String, List<Double>> numericByFormat,
                         String allXml) {
    }

    private static Sheet parse(byte[] xlsx) throws Exception {
        Map<String, byte[]> parts = new HashMap<>();
        StringBuilder all = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(xlsx))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                byte[] bytes = zip.readAllBytes();
                parts.put(entry.getName(), bytes);
                if (entry.getName().endsWith(".xml")) {
                    all.append(new String(bytes, StandardCharsets.UTF_8));
                }
            }
        }
        List<String> shared = new ArrayList<>();
        if (parts.containsKey("xl/sharedStrings.xml")) {
            Document doc = xml(parts.get("xl/sharedStrings.xml"));
            NodeList items = doc.getElementsByTagName("si");
            for (int i = 0; i < items.getLength(); i++) {
                shared.add(items.item(i).getTextContent());
            }
        }
        Map<String, String> formatById = new HashMap<>();
        List<String> styleFormats = new ArrayList<>();
        Document styles = xml(parts.get("xl/styles.xml"));
        NodeList numFmts = styles.getElementsByTagName("numFmt");
        for (int i = 0; i < numFmts.getLength(); i++) {
            Element fmt = (Element) numFmts.item(i);
            formatById.put(fmt.getAttribute("numFmtId"),
                    fmt.getAttribute("formatCode"));
        }
        Element cellXfs = (Element) styles
                .getElementsByTagName("cellXfs").item(0);
        NodeList xfs = cellXfs.getElementsByTagName("xf");
        for (int i = 0; i < xfs.getLength(); i++) {
            String id = ((Element) xfs.item(i)).getAttribute("numFmtId");
            styleFormats.add(formatById.getOrDefault(id, "General"));
        }
        Map<String, List<Double>> numeric = new HashMap<>();
        Document sheet = xml(parts.get("xl/worksheets/sheet1.xml"));
        NodeList cells = sheet.getElementsByTagName("c");
        for (int i = 0; i < cells.getLength(); i++) {
            Element cell = (Element) cells.item(i);
            NodeList values = cell.getElementsByTagName("v");
            if (values.getLength() == 0
                    || "s".equals(cell.getAttribute("t"))) {
                continue;
            }
            int style = Integer.parseInt(cell.getAttribute("s"));
            String format = style < styleFormats.size()
                    ? styleFormats.get(style) : "General";
            numeric.computeIfAbsent(format, k -> new ArrayList<>())
                    .add(Double.parseDouble(
                            values.item(0).getTextContent()));
        }
        return new Sheet(shared, numeric, all.toString());
    }

    private static Document xml(byte[] bytes) throws Exception {
        DocumentBuilderFactory factory =
                DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(false);
        return factory.newDocumentBuilder()
                .parse(new ByteArrayInputStream(bytes));
    }

    private static double sum(List<Double> values) {
        return values == null ? 0
                : values.stream().mapToDouble(Double::doubleValue).sum();
    }

    @Test
    void xlsxNumericAndDateCellsSumWithFormats() throws Exception {
        byte[] xlsx = new JasperReportRenderer().render(definition(),
                List.of(row("00123", "1000000", "ok"),
                        row("00456", "-2500000", "ok"),
                        row("00789", "3500000", "ok")),
                Map.of(), JasperReportRenderer.Format.XLSX);
        Sheet sheet = parse(xlsx);
        assertFalse(sheet.allXml().contains("<f>"),
                "khong cong thuc Excel song");
        // Money #,##0: numeric cells, Excel SUM = 2.000.000.
        assertEquals(3, sheet.numericByFormat().get("#,##0").size());
        assertEquals(2_000_000.0,
                sum(sheet.numericByFormat().get("#,##0")), 0.001);
        // Quantity / price / percent keep their numFmt + value.
        assertEquals(7.5, sum(sheet.numericByFormat().get("#,##0.##")),
                0.001);
        assertEquals(3 * 1234567.89,
                sum(sheet.numericByFormat().get("#,##0.00")), 0.01);
        assertEquals(0.375,
                sum(sheet.numericByFormat().get("#0.00%")), 0.0001);
        // Date: real date cell (serial) with dd/MM/yyyy numFmt.
        List<Double> dates = sheet.numericByFormat().get("dd/MM/yyyy");
        assertEquals(3, dates.size());
        assertEquals(46381.0, dates.get(0), 0.001);
        // Unformatted typed number is numeric too.
        assertTrue(sheet.numericByFormat().values().stream()
                .flatMap(List::stream)
                .anyMatch(value -> value == -9876.54));
        // Text code keeps leading zeros as text.
        assertTrue(sheet.sharedStrings().contains("00123"));
    }

    @Test
    void xlsxAdversarialTextNeverLiveFormula() throws Exception {
        String[] payloads = {
                "=1+1", "+2+2", "-2+2", "@SUM(A1:A9)", "|calc", "%1+1",
                " =1+1", "\t=1+1", "\r\n=1+1", "\u0000=1+1",
                "\uFEFF=1+1", "\u00A0=1+1", "\u2003@SUM(1)",
                "＝1+1", "＋2+2", "－2+2", "＠SUM(1)", "｜calc",
                "=HYPERLINK(\"http://evil.example\",\"x\")",
                "=2+5+cmd|' /C calc'!A0", "- 50", "+84 901 234"};
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String payload : payloads) {
            rows.add(row(payload, "7", payload));
        }
        // Text that merely looks numeric stays exact text.
        rows.add(row("123456789012345678", "7", "50%"));
        byte[] xlsx = new JasperReportRenderer().render(definition(),
                rows, Map.of(), JasperReportRenderer.Format.XLSX);
        Sheet sheet = parse(xlsx);
        assertFalse(sheet.allXml().contains("<f>"),
                "khong cong thuc Excel song");
        for (String payload : payloads) {
            // XML parse-back normalises CRLF to LF and the
            // exporter replaces NUL; compare with control and
            // replacement characters stripped as a fallback.
            String expected = ("'" + payload).replace("\r\n", "\n");
            String stripped = expected
                    .replaceAll("[\\p{Cc}\\uFFFD]", "");
            assertTrue(sheet.sharedStrings().contains(expected)
                    || sheet.sharedStrings().stream().anyMatch(text ->
                            text.replaceAll("[\\p{Cc}\\uFFFD?]", "")
                                    .equals(stripped)),
                    "payload phai bi vo hieu: "
                            + payload.replaceAll("\\p{Cc}", "?"));
            assertFalse(sheet.sharedStrings().contains(payload),
                    "payload song: " + payload);
        }
        // Static template text "=SUM(A1:A2)" is guarded at print
        // level even though it never passed row sanitisation.
        assertTrue(sheet.sharedStrings().contains("'=SUM(A1:A2)"));
        // Long text may wrap in print; digits stay exact text.
        assertTrue(sheet.sharedStrings().stream().anyMatch(text ->
                text.replaceAll("\\s", "")
                        .equals("123456789012345678")));
        // Exporter may drop the guard apostrophe before a
        // percent text; it stays a text cell, never numeric.
        assertTrue(sheet.sharedStrings().contains("50%")
                || sheet.sharedStrings().contains("'50%"));
    }

    @Test
    void pdfDocxXlsx10kRowsWithinDefaultGovernor() throws Exception {
        var renderer = new JasperReportRenderer();
        var rows = ReportTestSupport.rows(10_000);
        for (JasperReportRenderer.Format format
                : JasperReportRenderer.Format.values()) {
            byte[] bytes = renderer.render(
                    ReportTestSupport.definition(), rows, Map.of(),
                    format);
            assertTrue(bytes.length > 1000, format.name());
        }
        int pages = renderer.fill(ReportTestSupport.definition(),
                rows, Map.of()).getPages().size();
        assertTrue(pages > 200 && pages <= 500,
                "10k dong = " + pages + " trang, trong tran 500");
        int estimated = JasperReportRenderer.estimatePages(
                ReportTestSupport.definition(), 10_000);
        assertTrue(estimated > 200 && estimated <= pages,
                "uoc tinh can duoi " + estimated + " <= " + pages);
    }

    @Test
    void pageLimitRefusedEarlyFriendlyAndAudited() {
        List<AuditTrail.AuditEvent> events = new ArrayList<>();
        List<com.example.spike.recordstore.api.RecordView> views =
                new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            views.add(ReportTestSupport.view(Map.of(
                    "customer", "Khách " + i, "amount", "1000",
                    "salary", "999")));
        }
        var service = new ReportRenderService(
                ReportTestSupport.store(
                        new RecordPage(views, null, 600), null),
                ReportTestSupport.audit(events),
                ReportTestSupport.gate(
                        Set.of("customer", "amount", "salary"),
                        Set.of(), null),
                ReportTestSupport.policyStore(),
                new JasperReportRenderer(
                        new JasperReportRenderer.Limits(10, 30_000L,
                                20 * 1024 * 1024, 1_000)),
                4);
        var refused = assertThrows(
                ReportRenderService.RenderRefused.class,
                () -> service.render("tenant-a", "user-a",
                        Set.of("access-design"),
                        ReportTestSupport.definition(), Map.of(),
                        JasperReportRenderer.Format.PDF, "export"));
        assertEquals(413, refused.status());
        assertTrue(refused.getMessage().contains("vượt giới hạn 10 trang"),
                refused.getMessage());
        assertTrue(refused.getMessage().contains("chia theo kỳ")
                && refused.getMessage().contains("xuất Excel"),
                refused.getMessage());
        assertFalse(refused.getMessage().contains("Không tạo được"));
        assertEquals(1, events.size());
        assertEquals("INVALID", events.get(0).outcome());
        assertTrue(events.get(0).detail()
                        .contains("reason=page-limit"),
                events.get(0).detail());
        assertTrue(events.get(0).detail().contains("maxPages=10"),
                events.get(0).detail());
        assertTrue(events.get(0).detail().contains("rows=600"),
                events.get(0).detail());
    }

    @Test
    void pageGovernorBackstopWhenEstimateUndercounts() {
        // Long wrapping text stretches detail rows far beyond
        // the geometric estimate; the in-fill governor must
        // still refuse with the same friendly typed error.
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 2_000; i++) {
            rows.add(Map.of("customer", "Mô tả dài ".repeat(60) + i,
                    "amount", "1000", "salary", "999"));
        }
        var renderer = new JasperReportRenderer(
                new JasperReportRenderer.Limits(100, 30_000L,
                        20 * 1024 * 1024, 1_000));
        var refused = assertThrows(
                JasperReportRenderer.PageLimitExceeded.class,
                () -> renderer.render(ReportTestSupport.definition(),
                        rows, Map.of(),
                        JasperReportRenderer.Format.DOCX));
        assertEquals(-1, refused.estimatedPages());
        assertTrue(refused.getMessage().contains("Word")
                && refused.getMessage().contains("xuất Excel"),
                refused.getMessage());
    }

    @Test
    void renderTimeoutRefusedFriendly() {
        var renderer = new JasperReportRenderer(
                new JasperReportRenderer.Limits(500, 1L,
                        20 * 1024 * 1024, 1_000));
        var refused = assertThrows(
                JasperReportRenderer.RenderTimeout.class,
                () -> renderer.render(ReportTestSupport.definition(),
                        ReportTestSupport.rows(10_000), Map.of(),
                        JasperReportRenderer.Format.PDF));
        assertTrue(refused.getMessage().contains("chia theo kỳ"),
                refused.getMessage());
    }
}
