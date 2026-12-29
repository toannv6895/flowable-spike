package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;

/** C7 seeded: zebra even colour must print in PDF fill (F2),
 *  NUMBER column with no authored format keeps grouping (F3). */
class ReportC7Round3Test {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> definition() {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("schemaVersion", 1);
        d.put("key", "c7-round3");
        d.put("name", "C7-ROUND3");
        d.put("locale", "vi-VN");
        d.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "code", "label", "Mã",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Số tiền",
                                "type", "NUMBER"))));
        Map<String, Object> col1 = new LinkedHashMap<>();
        col1.put("key", "code"); col1.put("label", "Mã");
        col1.put("width", mm(60));
        col1.put("expression",
                Map.of("kind", "FIELD", "ref", "code"));
        Map<String, Object> col2 = new LinkedHashMap<>(col1);
        col2.put("key", "amount"); col2.put("label", "Số tiền");
        col2.put("width", mm(126));
        col2.put("expression",
                Map.of("kind", "FIELD", "ref", "amount"));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "tbl"); table.put("type", "TABLE");
        table.put("x", mm(0)); table.put("y", mm(0));
        table.put("width", mm(186)); table.put("height", mm(60));
        table.put("table", Map.of(
                "columns", List.of(col1, col2),
                "style", Map.of("zebra", true,
                        "oddRowColor", "#fff2cc",
                        "evenRowColor", "#ddebf7")));
        d.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(10), "elements", List.of()),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(70), "elements", List.of(table)),
                Map.of("key", "summary", "type", "SUMMARY",
                        "height", mm(10), "elements", List.of())));
        return d;
    }

    private static void collect(JRPrintElement e,
            List<JRPrintElement> out) {
        out.add(e);
        if (e instanceof JRPrintFrame f) {
            for (JRPrintElement child : f.getElements()) {
                collect(child, out);
            }
        }
    }

    @Test
    void zebraEvenColourPrintsAndNumberKeepsGrouping()
            throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            rows.add(Map.of("code", "R" + i, "amount",
                    new BigDecimal("250700000")));
        }
        var print = new JasperReportRenderer().fill(definition(),
                rows, Map.of());
        List<JRPrintElement> all = new ArrayList<>();
        print.getPages().forEach(p -> p.getElements()
                .forEach(e -> collect(e, all)));
        Color even = Color.decode("#ddebf7");
        Color odd = Color.decode("#fff2cc");
        long evenCount = all.stream()
                .filter(e -> even.equals(e.getBackcolor())).count();
        long oddCount = all.stream()
                .filter(e -> odd.equals(e.getBackcolor())).count();
        String text = all.stream()
                .filter(e -> e instanceof JRPrintText)
                .map(e -> ((JRPrintText) e).getFullText())
                .reduce("", (a, b) -> a + "\n" + b);
        assertTrue(evenCount > 0,
                "even zebra colour missing, odd=" + oddCount);
        assertTrue(oddCount > 0, "odd zebra colour missing");
        assertTrue(text.contains("250.700.000"),
                "NUMBER default lost grouping: " + text);
    }
}
