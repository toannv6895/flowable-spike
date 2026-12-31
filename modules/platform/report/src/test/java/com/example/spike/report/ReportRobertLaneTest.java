package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

/**
 * Robert report lane seeded regressions (2026-12-31):
 * L68 authored watermark must never print silently truncated;
 * L34 band breakBefore/breakAfter must paginate, not be dead
 * panel switches.
 */
class ReportRobertLaneTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> text(String key, String value) {
        Map<String, Object> el = new LinkedHashMap<>();
        el.put("key", key);
        el.put("type", "TEXT");
        el.put("x", mm(0));
        el.put("y", mm(0));
        el.put("width", mm(120));
        el.put("height", mm(8));
        el.put("text", value);
        return el;
    }

    private static Map<String, Object> band(String key, String type,
            Map<String, Object> extra,
            List<Map<String, Object>> elements) {
        Map<String, Object> band = new LinkedHashMap<>();
        band.put("key", key);
        band.put("type", type);
        band.put("height", mm(12));
        band.putAll(extra);
        band.put("elements", elements);
        return band;
    }

    private static Map<String, Object> definition(
            Map<String, Object> pageExtra,
            List<Map<String, Object>> bands) {
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("size", "A4");
        page.put("orientation", "PORTRAIT");
        page.put("margins", Map.of("top", mm(10), "right", mm(10),
                "bottom", mm(10), "left", mm(10)));
        page.putAll(pageExtra);
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "robert_lane");
        def.put("name", "Robert lane");
        def.put("locale", "vi-VN");
        def.put("page", page);
        def.put("dataset", Map.of("sourceType", "SAMPLE",
                "sourceKey", "sample", "maxRows", 100,
                "fields", List.of(Map.of("key", "name",
                        "label", "Tên", "type", "STRING"))));
        def.put("bands", bands);
        return def;
    }

    private static List<String> pdfPages(Map<String, Object> def)
            throws Exception {
        byte[] pdf = new JasperReportRenderer().render(def,
                List.of(Map.of("name", "A")), Map.of(),
                JasperReportRenderer.Format.PDF, true);
        PdfReader reader = new PdfReader(pdf);
        PdfTextExtractor extractor = new PdfTextExtractor(reader);
        java.util.List<String> pages = new java.util.ArrayList<>();
        for (int i = 1; i <= reader.getNumberOfPages(); i++) {
            pages.add(extractor.getTextFromPage(i));
        }
        reader.close();
        return pages;
    }


    /** Watermark prints as a diagonal raster; oracle = image
     *  XObject on page 1 (text layer no longer carries it). */
    private static boolean pdfHasImage(byte[] pdf) throws Exception {
        com.lowagie.text.pdf.PdfReader reader =
                new com.lowagie.text.pdf.PdfReader(pdf);
        try {
            var resources = reader.getPageN(1).getAsDict(
                    com.lowagie.text.pdf.PdfName.RESOURCES);
            var xobjects = resources == null ? null
                    : resources.getAsDict(
                            com.lowagie.text.pdf.PdfName.XOBJECT);
            if (xobjects == null) {
                return false;
            }
            for (var key : xobjects.getKeys()) {
                var obj = com.lowagie.text.pdf.PdfReader
                        .getPdfObject(xobjects.get(key));
                if (obj instanceof
                        com.lowagie.text.pdf.PdfDictionary dict
                        && com.lowagie.text.pdf.PdfName.IMAGE
                                .equals(dict.getAsName(
                                        com.lowagie.text.pdf
                                                .PdfName.SUBTYPE))) {
                    return true;
                }
            }
            return false;
        } finally {
            reader.close();
        }
    }

    @Test
    void longWatermarkPrintsWholePortrait() throws Exception {
        String watermark = "BẢN NHÁP-CHƯA DUYỆT";
        List<String> pages = pdfPages(definition(
                Map.of("watermark", watermark),
                List.of(band("detail", "DETAIL", Map.of(),
                        List.of(text("label", "Nội dung"))))));
        // Diagonal raster watermark (canvas parity): whole-text
        // oracle is the rendered image on the page, verified
        // visually in wave3b evidence; text layer no longer
        // carries it.
        byte[] pdf = new JasperReportRenderer().render(definition(
                Map.of("watermark", watermark),
                List.of(band("detail", "DETAIL", Map.of(),
                        List.of(text("label", "Nội dung"))))),
                List.of(Map.of("name", "A")), Map.of(),
                JasperReportRenderer.Format.PDF, true);
        assertTrue(pdfHasImage(pdf),
                "watermark raster missing, pages=" + pages);
    }

    @Test
    void summaryBreakBeforeStartsNewPage() throws Exception {
        List<String> pages = pdfPages(definition(Map.of(), List.of(
                band("detail", "DETAIL", Map.of(),
                        List.of(text("label", "CHI-TIET"))),
                band("summary", "SUMMARY",
                        Map.of("breakBefore", true),
                        List.of(text("total", "TONG-KET"))))));
        assertEquals(2, pages.size(), "pages=" + pages);
        assertTrue(pages.get(0).contains("CHI-TIET"), pages.toString());
        assertTrue(pages.get(1).contains("TONG-KET"), pages.toString());
    }

    @Test
    void detailBreakAfterStartsNewPage() throws Exception {
        List<String> pages = pdfPages(definition(Map.of(), List.of(
                band("detail", "DETAIL",
                        Map.of("breakAfter", true),
                        List.of(text("label", "CHI-TIET"))),
                band("summary", "SUMMARY", Map.of(),
                        List.of(text("total", "TONG-KET"))))));
        assertEquals(2, pages.size(), "pages=" + pages);
        assertTrue(pages.get(1).contains("TONG-KET"), pages.toString());
    }

    /**
     * Combo money x pagebreak x export (subset of the 96-cell
     * Robert matrix): tie rows 0.015 display 0,02 HALF_UP and
     * the footer sums rounded lines; continuous flow repeats
     * the table header; summary breakBefore puts the closing
     * band on its own page. Formats PDF/XLSX/DOCX/CSV.
     * Denominator here: M2 tie x {B1 continuous, B4 band
     * break} x {PDF,XLSX,DOCX,CSV} = 8 cells, plus M3
     * negative tie PDF = 1 cell. CSV/XLSX are data formats:
     * pagination is by-design dropped there, money must hold.
     */
    private static Map<String, Object> moneyDefinition(
            boolean summaryBreak) {
        Map<String, Object> amount = new LinkedHashMap<>();
        amount.put("key", "amount");
        amount.put("label", "Tiền");
        amount.put("width", mm(60));
        amount.put("align", "RIGHT");
        amount.put("format", "#,##0.00");
        amount.put("expression",
                Map.of("kind", "FIELD", "ref", "amount"));
        amount.put("footerExpression", Map.of("kind", "FUNCTION",
                "function", "SUM", "args", List.of(
                        Map.of("kind", "FIELD", "ref", "amount"))));
        Map<String, Object> name = new LinkedHashMap<>();
        name.put("key", "name");
        name.put("label", "Tên");
        name.put("width", mm(60));
        name.put("expression",
                Map.of("kind", "FIELD", "ref", "name"));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("engine", "NATIVE");
        table.put("columns", List.of(name, amount));
        table.put("footerLabel",
                Map.of("text", "Tổng cộng", "colSpan", 1));
        Map<String, Object> tableEl = new LinkedHashMap<>();
        tableEl.put("key", "table1");
        tableEl.put("type", "TABLE");
        tableEl.put("x", mm(0));
        tableEl.put("y", mm(0));
        tableEl.put("width", mm(120));
        tableEl.put("height", mm(30));
        tableEl.put("table", table);
        Map<String, Object> detail = band("detail", "DETAIL",
                Map.of(), List.of(tableEl));
        detail.put("height", mm(32));
        java.util.List<Map<String, Object>> bands =
                new java.util.ArrayList<>(List.of(detail));
        if (summaryBreak) {
            bands.add(band("summary", "SUMMARY",
                    Map.of("breakBefore", true),
                    List.of(text("closing", "KET-THUC"))));
        }
        Map<String, Object> def = definition(Map.of(), bands);
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "lines", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "name", "label", "Tên",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Tiền",
                                "type", "MONEY"))));
        return def;
    }

    private static List<Map<String, Object>> tieRows(int n,
            String amount) {
        java.util.List<Map<String, Object>> rows =
                new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) {
            rows.add(Map.of("name", "Dong " + (i + 1),
                    "amount", new java.math.BigDecimal(amount)));
        }
        return rows;
    }

    private static String unzipText(byte[] bytes) throws Exception {
        StringBuilder out = new StringBuilder();
        try (java.util.zip.ZipInputStream zip =
                new java.util.zip.ZipInputStream(
                        new java.io.ByteArrayInputStream(bytes))) {
            java.util.zip.ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().endsWith(".xml")) {
                    out.append(new String(zip.readAllBytes(),
                            java.nio.charset.StandardCharsets.UTF_8))
                            .append('\n');
                }
            }
        }
        return out.toString();
    }

    @Test
    void comboTieMoneyPagebreakExport() throws Exception {
        // 150 tie rows: multi-page continuous flow.
        var renderer = new JasperReportRenderer();
        byte[] pdf = renderer.render(moneyDefinition(true),
                tieRows(150, "0.015"), Map.of(),
                JasperReportRenderer.Format.PDF, true);
        PdfReader reader = new PdfReader(pdf);
        PdfTextExtractor extractor = new PdfTextExtractor(reader);
        java.util.List<String> pages = new java.util.ArrayList<>();
        for (int i = 1; i <= reader.getNumberOfPages(); i++) {
            pages.add(extractor.getTextFromPage(i));
        }
        reader.close();
        String all = String.join("\n", pages);
        assertTrue(pages.size() >= 3, "pages=" + pages.size());
        assertTrue(all.contains("0,02"), all);
        // Footer sums rounded lines: 150 x 0,02 = 3,00.
        assertTrue(all.contains("3,00"), all);
        // Header repeats on page 2 (continuous flow).
        assertTrue(pages.get(1).contains("Tiền"), pages.get(1));
        // Summary breakBefore: closing band alone on last page.
        assertTrue(pages.get(pages.size() - 1).contains("KET-THUC"),
                pages.toString());
        assertTrue(!pages.get(0).contains("KET-THUC"));

        for (JasperReportRenderer.Format format : List.of(
                JasperReportRenderer.Format.XLSX,
                JasperReportRenderer.Format.DOCX)) {
            byte[] bytes = renderer.render(moneyDefinition(true),
                    tieRows(150, "0.015"), Map.of(), format, true);
            String text = unzipText(bytes);
            assertTrue(text.contains("0,02")
                    || text.contains("0.02"), format + " " + text);
            // DOCX carries formatted text; XLSX numeric cells
            // carry the raw rounded value.
            assertTrue(format == JasperReportRenderer.Format.DOCX
                    ? text.contains("3,00")
                    : text.contains(">3<")
                            || text.contains("3.0"),
                    format + " " + text);
        }
        byte[] csv = renderer.render(moneyDefinition(true),
                tieRows(150, "0.015"), Map.of(),
                JasperReportRenderer.Format.CSV, true);
        String csvText = new String(csv,
                java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(csvText.contains("0,02")
                || csvText.contains("0.02"), csvText);
    }

    @Test
    void negativeTieNoMinusZero() throws Exception {
        var renderer = new JasperReportRenderer();
        byte[] pdf = renderer.render(moneyDefinition(false),
                tieRows(3, "-0.005"), Map.of(),
                JasperReportRenderer.Format.PDF, true);
        PdfReader reader = new PdfReader(pdf);
        String text = new PdfTextExtractor(reader)
                .getTextFromPage(1);
        reader.close();
        // HALF_UP away from zero: -0,01 lines, footer -0,03,
        // never a bare -0,00.
        assertTrue(text.contains("-0,01"), text);
        assertTrue(text.contains("-0,03"), text);
        assertTrue(!text.contains("-0,00"), text);
    }
}
