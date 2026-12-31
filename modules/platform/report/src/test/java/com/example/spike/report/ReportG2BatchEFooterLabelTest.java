package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * G2 batch E seeded (case03 Bang kiem ke quy): an authored footer
 * label "Cong" with NO total column must still print its footer
 * row (blank-form line); a blank label stays the opt-out and no
 * label + no total prints no footer. ORACLE_ONLY fixture; the
 * designer proof is the g2batchE rebuild of case03.
 */
class ReportG2BatchEFooterLabelTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> col(String key, String label,
            double width) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(width));
        column.put("expression",
                Map.of("kind", "FIELD", "ref", key));
        return column;
    }

    private static Map<String, Object> def(String engine,
            String footerLabel) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "g2batch-e-footer-label");
        def.put("name", "g2batch-e-footer-label");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE",
                "sourceKey", "kiem_ke",
                "maxRows", 1000,
                "fields", List.of(
                        Map.of("key", "stt", "label", "STT",
                                "type", "STRING"),
                        Map.of("key", "diengiai",
                                "label", "Dien giai",
                                "type", "STRING"),
                        Map.of("key", "sotien",
                                "label", "So tien",
                                "type", "STRING"))));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("engine", engine);
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        if (footerLabel != null) {
            table.put("footerLabel",
                    Map.of("text", footerLabel));
        }
        table.put("columns", List.of(
                col("stt", "STT", 20),
                col("diengiai", "Dien giai", 96),
                col("sotien", "So tien", 70)));
        Map<String, Object> tableEl = new LinkedHashMap<>();
        tableEl.put("key", "lines");
        tableEl.put("type", "TABLE");
        tableEl.put("x", mm(0));
        tableEl.put("y", mm(0));
        tableEl.put("width", mm(186));
        tableEl.put("height", mm(6));
        tableEl.put("table", table);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("key", "detail");
        detail.put("type", "DETAIL");
        detail.put("height", mm(6));
        detail.put("elements", List.of(tableEl));
        Map<String, Object> note = new LinkedHashMap<>();
        note.put("key", "note");
        note.put("type", "TEXT");
        note.put("x", mm(0));
        note.put("y", mm(0));
        note.put("width", mm(186));
        note.put("height", mm(7));
        note.put("text", "Ke toan truong");
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("key", "summary");
        summary.put("type", "SUMMARY");
        summary.put("height", mm(12));
        summary.put("elements", List.of(note));
        def.put("bands", List.of(detail, summary));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(
                Map.of("stt", "I", "diengiai", "So du theo so quy:",
                        "sotien", "................"),
                Map.of("stt", "II",
                        "diengiai", "So kiem ke thuc te:",
                        "sotien", "................"));
    }

    private static List<String> texts(JasperPrint print) {
        List<String> out = new ArrayList<>();
        for (var page : print.getPages()) {
            collect(page.getElements(), out);
        }
        return out;
    }

    private static void collect(List<JRPrintElement> elements,
            List<String> out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintFrame frame) {
                collect(frame.getElements(), out);
            } else if (element instanceof JRPrintText text
                    && text.getFullText() != null
                    && !text.getFullText().isBlank()) {
                out.add(text.getFullText().strip());
            }
        }
    }

    @Test
    void authoredLabelWithoutTotalPrintsFooterRowFlatten()
            throws Exception {
        List<String> texts = texts(renderer.fill(
                def("FLATTEN", "Cong"), rows(), Map.of()));
        assertTrue(texts.contains("Cong"),
                "footer label row missing: " + texts);
        assertTrue(texts.indexOf("Cong")
                < texts.indexOf("Ke toan truong"),
                "footer before authored summary: " + texts);
    }

    @Test
    void authoredLabelWithoutTotalPrintsFooterRowNative()
            throws Exception {
        List<String> texts = texts(renderer.fill(
                def("NATIVE", "Cong"), rows(), Map.of()));
        assertTrue(texts.contains("Cong"),
                "footer label row missing: " + texts);
    }

    @Test
    void absentLabelNoFooter()
            throws Exception {
        // Blank label text is refused by the validator, so the
        // opt-out is removing the label entirely (below).
        assertFalse(texts(renderer.fill(
                def("FLATTEN", null), rows(), Map.of()))
                .stream().anyMatch(t -> t.contains("TONG")
                        || t.contains("Tong")
                        || t.equals("Cong")));
    }
}
