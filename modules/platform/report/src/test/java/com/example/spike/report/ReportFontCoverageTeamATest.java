package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;

/** Đội A seeded (2026-12-29): rare glyphs outside the bundled
 *  CJK subset must fail closed at PDF export with FONT_COVERAGE,
 *  in a top-level TEXT and in a table cell (nested frame);
 *  common CJK in the subset still renders a real PDF. */
class ReportFontCoverageTeamATest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> definition(String title) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("schemaVersion", 1);
        d.put("key", "teamA-font-coverage");
        d.put("name", "TEAMA-FONT");
        d.put("locale", "vi-VN");
        d.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 10000,
                "fields", List.of(Map.of("key", "code",
                        "label", "Mã", "type", "STRING"))));
        Map<String, Object> text = new LinkedHashMap<>();
        text.put("key", "titleText"); text.put("type", "TEXT");
        text.put("x", mm(0)); text.put("y", mm(0));
        text.put("width", mm(186)); text.put("height", mm(8));
        text.put("text", title);
        Map<String, Object> col = new LinkedHashMap<>();
        col.put("key", "code"); col.put("label", "Mã");
        col.put("width", mm(186));
        col.put("expression", Map.of("kind", "FIELD", "ref", "code"));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "tbl"); table.put("type", "TABLE");
        table.put("x", mm(0)); table.put("y", mm(0));
        table.put("width", mm(186)); table.put("height", mm(60));
        table.put("table", Map.of("columns", List.of(col)));
        d.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(10), "elements", List.of(text)),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(70), "elements", List.of(table)),
                Map.of("key", "summary", "type", "SUMMARY",
                        "height", mm(10), "elements", List.of())));
        return d;
    }

    private static byte[] renderPdf(String title, String cell)
            throws Exception {
        return new JasperReportRenderer().render(definition(title),
                List.of(Map.of("code", cell)), Map.of(),
                JasperReportRenderer.Format.PDF);
    }

    @Test
    void rareGlyphInTextFailsClosed() {
        var e = assertThrows(IllegalArgumentException.class,
                () -> renderPdf("Hàng \u9FFF", "R1"));
        assertTrue(e.getMessage().contains("FONT_COVERAGE U+9FFF"),
                e.getMessage());
    }

    @Test
    void rareGlyphInTableCellFailsClosed() {
        var e = assertThrows(IllegalArgumentException.class,
                () -> renderPdf("Hàng hóa", "R1 \uD840\uDC00"));
        assertTrue(e.getMessage().contains("FONT_COVERAGE U+20000"),
                e.getMessage());
    }

    @Test
    void commonCjkStillRendersPdf() throws Exception {
        byte[] pdf = renderPdf("Hàng hóa \u4E2D\u6587",
                "R1 \u65E5\u672C\u8A9E \uD55C\uAD6D\uC5B4");
        assertTrue(new String(pdf, 0, 4, StandardCharsets.US_ASCII)
                .equals("%PDF"));
        assertTrue(pdf.length > 1000);
    }
}
