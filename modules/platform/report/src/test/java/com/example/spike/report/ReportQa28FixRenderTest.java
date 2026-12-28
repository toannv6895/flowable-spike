package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintImage;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * QA28 render/export regression (2026-12-28): definitions are the
 * exact designer-saved shapes from lane R (R3/R4/R6/R7), renamed
 * to the QA28FIX-ren namespace. Rows are the lane oracle rows.
 * B-1 REPEAT header labels, B-2 orphan grand total, C-3 chart in
 * PDF, C-4 printWhen conditional export.
 */
class ReportQa28FixRenderTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();

    private static Map<String, Object> definition(String name)
            throws Exception {
        try (InputStream in = ReportQa28FixRenderTest.class
                .getResourceAsStream(
                        "/report/qa28fix/" + name + ".json")) {
            return new ObjectMapper().readValue(in,
                    new TypeReference<>() {
                    });
        }
    }

    private static List<String> pageTexts(JasperPrint print) {
        List<String> pages = new ArrayList<>();
        for (JRPrintPage page : print.getPages()) {
            StringBuilder text = new StringBuilder();
            collect(page.getElements(), text);
            pages.add(text.toString());
        }
        return pages;
    }

    private static void collect(List<JRPrintElement> elements,
                                StringBuilder out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintText text) {
                out.append(text.getFullText()).append('\n');
            } else if (element instanceof JRPrintFrame frame) {
                collect(frame.getElements(), out);
            }
        }
    }

    private static int imageCount(JasperPrint print) {
        int count = 0;
        for (JRPrintPage page : print.getPages()) {
            count += countImages(page.getElements());
        }
        return count;
    }

    private static int countImages(List<JRPrintElement> elements) {
        int count = 0;
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintImage) {
                count++;
            } else if (element instanceof JRPrintFrame frame) {
                count += countImages(frame.getElements());
            }
        }
        return count;
    }

    private static String pad(int n) {
        return String.format("%03d", n);
    }

    private static List<Map<String, Object>> bRows(int count,
                                                   boolean longText) {
        String longName = "Công ty Cổ phần Đầu tư và Phát triển"
                + " Công nghệ Số Việt Nam";
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("marker", "KH-" + pad(i));
            row.put("customer", longText
                    ? (i % 10 == 1 ? longName
                            : "Khách hàng KH-" + pad(i)
                                    + " Công ty TNHH Thương mại"
                                    + " Dịch vụ")
                    : "Khách hàng KH-" + pad(i));
            row.put("item", longText
                    ? "Dịch vụ tư vấn hợp đồng và triển khai"
                            + " hệ thống"
                    : "Dịch vụ tư vấn hợp đồng");
            row.put("code", "HD-2026-" + pad(i));
            row.put("grp", i <= 70 ? "Nhóm A" : "Nhóm B");
            row.put("amount", BigDecimal.valueOf(
                    longText ? 1_000_000L + i * 137_000L
                            : 1_000_000L + (i - 1) * 1_000L));
            rows.add(row);
        }
        return rows;
    }

    private static List<Map<String, Object>> smallRows() {
        return List.of(
                Map.of("region", "Bac", "product", "A",
                        "amount", new BigDecimal("100"),
                        "vat", new BigDecimal("10")),
                Map.of("region", "Bac", "product", "B",
                        "amount", new BigDecimal("200"),
                        "vat", new BigDecimal("20")),
                Map.of("region", "Nam", "product", "A",
                        "amount", new BigDecimal("300"),
                        "vat", new BigDecimal("30")),
                Map.of("region", "Nam", "product", "B",
                        "amount", new BigDecimal("400"),
                        "vat", new BigDecimal("40")),
                Map.of("region", "Bac", "product", "A",
                        "amount", new BigDecimal("50"),
                        "vat", new BigDecimal("5")));
    }

    /** QA28-B-1 / RG-HDR-001: REPEAT labels on every detail page. */
    @Test
    void b1RepeatHeaderLabelsEveryPage() throws Exception {
        JasperPrint print = renderer.fill(
                definition("b1-repeat"), bRows(120, true), Map.of());
        List<String> pages = pageTexts(print);
        assertTrue(pages.size() > 1, "multi-page: " + pages.size());
        List<String> labels = List.of("Mã KH", "Khách hàng",
                "Tên hàng", "Mã hợp đồng", "Nhóm", "Thành tiền");
        int markers = 0;
        for (int i = 0; i < pages.size(); i++) {
            String page = pages.get(i);
            int pageMarkers = page.split("KH-\\d{3}", -1).length - 1;
            // marker also appears inside customer text; count the
            // standalone code column instead for row presence.
            int codes = page.split("HD-2026-\\d{3}", -1).length - 1;
            markers += codes;
            if (codes == 0) {
                continue;
            }
            for (String label : labels) {
                assertTrue(page.contains(label),
                        "page " + (i + 1) + " missing header label "
                                + label + " markers=" + pageMarkers
                                + " text=" + page.substring(0,
                                        Math.min(400,
                                                page.length())));
            }
            assertFalse(page.contains("\uE001"),
                    "page " + (i + 1) + " has sort glyph U+E001");
        }
        assertEquals(120, markers, "detail rows lost/duplicated");
    }

    /** QA28-B-2: grand total never alone on a page. */
    @Test
    void b2GrandTotalNotOrphaned() throws Exception {
        JasperPrint print = renderer.fill(
                definition("b2-orphan"), bRows(36, false), Map.of());
        List<String> pages = pageTexts(print);
        int codes = 0;
        boolean totalWithDetail = false;
        for (int i = 0; i < pages.size(); i++) {
            String page = pages.get(i);
            int pageCodes =
                    page.split("HD-2026-\\d{3}", -1).length - 1;
            codes += pageCodes;
            if (page.contains("Tổng cộng")) {
                assertTrue(pageCodes > 0,
                        "Tổng cộng orphaned alone on page "
                                + (i + 1) + " of " + pages.size());
                totalWithDetail = true;
            }
        }
        assertEquals(36, codes, "detail rows lost/duplicated");
        assertTrue(totalWithDetail, "Tổng cộng label missing");
        String all = String.join("\n", pages);
        assertTrue(all.contains("36.630.000"),
                "grand total value missing");
    }

    /** QA28-C-3: chart beside native table reaches the PDF. */
    @Test
    void c3ChartInPdf() throws Exception {
        Map<String, Object> def = definition("c3-chart");
        JasperPrint print = renderer.fill(def, smallRows(),
                Map.of());
        assertTrue(imageCount(print) > 0,
                "chart image missing from print");
        byte[] pdf = renderer.render(def, smallRows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        assertTrue(pdf.length > 1_000, "pdf too small");
        String pdfRaw = new String(pdf,
                java.nio.charset.StandardCharsets.ISO_8859_1);
        com.lowagie.text.pdf.PdfReader reader =
                new com.lowagie.text.pdf.PdfReader(pdf);
        String pdfText = new com.lowagie.text.pdf.parser
                .PdfTextExtractor(reader).getTextFromPage(1);
        // Chart title/labels live inside the raster image;
        // the PDF must carry that image XObject (pdfjs
        // images=1), not just the table text.
        assertTrue(pdfRaw.contains("/Subtype/Image")
                        || pdfRaw.contains("/Subtype /Image"),
                "chart image missing from PDF: " + pdfText);
        String all = String.join("\n", pageTexts(print));
        assertTrue(all.contains("Bac") && all.contains("1.050"),
                "table beside chart missing: " + all);
    }

    /** QA28-C-4: designer printWhen conditional exports. */
    @Test
    void c4PrintWhenConditionalExports() throws Exception {
        Map<String, Object> def = definition("c4-printwhen");
        byte[] pdf = renderer.render(def, smallRows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        assertTrue(pdf.length > 1_000, "pdf too small");
        JasperPrint print = renderer.fill(def, smallRows(),
                Map.of());
        String all = String.join("\n", pageTexts(print));
        assertTrue(all.contains("Bac") && all.contains("1.050"),
                "printWhen true must print the table: " + all);
    }

    /** QA28-C-4 false case + typed true/false branches. */
    @Test
    void c4PrintWhenFalseHidesTable() throws Exception {
        Map<String, Object> def = definition("c4-printwhen");
        setPrintWhenThreshold(def, 100_000);
        JasperPrint print = renderer.fill(def, smallRows(),
                Map.of());
        String all = String.join("\n", pageTexts(print));
        assertFalse(all.contains("Bac"),
                "printWhen false must hide the table: " + all);
        byte[] pdf = renderer.render(def, smallRows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        assertTrue(pdf.length > 500, "pdf too small");

        Map<String, Object> typed = definition("c4-printwhen");
        setPrintWhenBranches(typed, "true", "false");
        String typedAll = String.join("\n", pageTexts(
                renderer.fill(typed, smallRows(), Map.of())));
        assertTrue(typedAll.contains("Bac"),
                "true/false branches print: " + typedAll);
        setPrintWhenThreshold(typed, 100_000);
        String typedHidden = String.join("\n", pageTexts(
                renderer.fill(typed, smallRows(), Map.of())));
        assertFalse(typedHidden.contains("Bac"),
                "true/false branches hide: " + typedHidden);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> tablePrintWhen(
            Map<String, Object> def) {
        for (Map<String, Object> band
                : (List<Map<String, Object>>) def.get("bands")) {
            for (Map<String, Object> element
                    : (List<Map<String, Object>>) band
                            .get("elements")) {
                if (element.get("printWhen") instanceof Map) {
                    return (Map<String, Object>) element
                            .get("printWhen");
                }
            }
        }
        throw new IllegalStateException("no printWhen");
    }

    @SuppressWarnings("unchecked")
    private static void setPrintWhenThreshold(
            Map<String, Object> def, int threshold) {
        List<Map<String, Object>> args =
                (List<Map<String, Object>>) tablePrintWhen(def)
                        .get("args");
        List<Map<String, Object>> condArgs =
                (List<Map<String, Object>>) args.get(0)
                        .get("args");
        condArgs.get(1).put("value", threshold);
    }

    @SuppressWarnings("unchecked")
    private static void setPrintWhenBranches(
            Map<String, Object> def, String then, String otherwise) {
        List<Map<String, Object>> args =
                (List<Map<String, Object>>) tablePrintWhen(def)
                        .get("args");
        args.get(1).put("value", then);
        args.get(2).put("value", otherwise);
    }
}
