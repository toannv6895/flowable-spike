package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Dev-E paired C6: TOC tile added before TITLE/DETAIL/SUMMARY
 * had content, so every entry lacked anchorKey and the PDF
 * printed labels without page numbers or outline. Default
 * entries must resolve to the first element of each band.
 */
class ReportFg2DevETocTest {
    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> el(String key, String type,
            double y, double h) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key);
        e.put("type", type);
        e.put("x", mm(0));
        e.put("y", mm(y));
        e.put("width", mm(170));
        e.put("height", mm(h));
        return e;
    }

    private static Map<String, Object> def() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "fg2deve_toc");
        def.put("name", "fg2deve_toc");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(15), "right", mm(15),
                        "bottom", mm(15), "left", mm(15))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "cong_no", "maxRows", 1000,
                "fields", List.of(Map.of("key", "amount",
                        "label", "Số tiền", "type", "MONEY"))));
        Map<String, Object> toc = el("toc1", "TOC", 0, 30);
        // No anchorKey anywhere: exactly the QA-B definition.
        toc.put("toc", Map.of("maxLevel", 3, "entries", List.of(
                Map.of("label", "Tổng quan", "level", 1),
                Map.of("label", "Chi tiết", "level", 1),
                Map.of("label", "Tổng kết", "level", 1))));
        Map<String, Object> overview = el("overview", "TEXT", 34, 8);
        overview.put("text", "1. Tổng quan");
        Map<String, Object> detail = el("detail_amount", "FIELD", 0, 6);
        detail.put("expression",
                Map.of("kind", "FIELD", "ref", "amount"));
        detail.put("format", "#,##0");
        Map<String, Object> summary = el("summary_note", "TEXT", 0, 8);
        summary.put("text", "3. Ghi chú tổng kết");
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(46),
                        "elements", List.of(toc, overview)),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(6),
                        "elements", List.of(detail)),
                Map.of("key", "summary", "type", "SUMMARY",
                        "height", mm(12),
                        "elements", List.of(summary))));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            rows.add(Map.of("amount",
                    new BigDecimal(1000000L * (i + 1))));
        }
        return rows;
    }

    private static String allText(JasperPrint print) {
        StringBuilder out = new StringBuilder();
        for (JRPrintPage page : print.getPages()) {
            collect(page.getElements(), out);
        }
        return out.toString();
    }

    private static void collect(List<? extends JRPrintElement> els,
            StringBuilder out) {
        for (JRPrintElement e : els) {
            if (e instanceof JRPrintText t) {
                out.append(t.getFullText()).append('\n');
            } else if (e instanceof JRPrintFrame f) {
                collect(f.getElements(), out);
            }
        }
    }

    @Test
    void tocWithoutAuthoredAnchorsPrintsRealPagesAndOutline()
            throws Exception {
        Map<String, Object> def = def();
        var errors = validator.validate(def, false);
        assertTrue(errors.isEmpty(), "validator: " + errors);
        JasperPrint print = renderer.fill(def, rows(), Map.of());
        String text = allText(print);
        int pages = print.getPages().size();
        assertTrue(pages >= 2, "pages=" + pages + "\n" + text);
        assertTrue(text.contains("Tổng quan .... 1"), text);
        assertTrue(text.contains("Chi tiết .... 1")
                || text.contains("Chi tiết .... 2"), text);
        assertTrue(text.contains("Tổng kết .... " + pages), text);

        byte[] pdf = renderer.render(def, rows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        String raw = new String(pdf,
                java.nio.charset.StandardCharsets.ISO_8859_1);
        assertTrue(raw.contains("/Outlines"),
                "PDF outline missing");
    }
}
