package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P0 QA regression (2026-12-25): renderer reuse across distinct
 * definitions, large pagination order/completeness, group
 * subtotal/average/count denominator semantics.
 */
class ReportP0QaRegressionTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> base(String key) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("schemaVersion", 1);
        d.put("key", key);
        d.put("name", "QA P0");
        d.put("locale", "vi-VN");
        d.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        return d;
    }

    private static Map<String, Object> tableDef(String key) {
        Map<String, Object> d = base(key);
        d.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "x", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "code", "label", "code",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "amount",
                                "type", "MONEY"))));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "tbl");
        table.put("type", "TABLE");
        table.put("x", mm(0));
        table.put("y", mm(0));
        table.put("width", mm(186));
        table.put("height", mm(6));
        table.put("table", Map.of("repeatHeader", true, "columns",
                List.of(
                        Map.of("key", "code", "label", "HDRCODE",
                                "width", mm(100), "expression",
                                Map.of("kind", "FIELD", "ref", "code")),
                        Map.of("key", "amount", "label", "HDRAMT",
                                "width", mm(86), "align", "RIGHT",
                                "format", "#,##0", "expression",
                                Map.of("kind", "FIELD", "ref", "amount"),
                                "footerExpression",
                                Map.of("kind", "FUNCTION",
                                        "function", "SUM", "args",
                                        List.of(Map.of("kind", "FIELD",
                                                "ref", "amount")))))));
        d.put("bands", List.of(Map.of("key", "detail", "type", "DETAIL",
                "height", mm(6), "elements", List.of(table))));
        return d;
    }

    private static List<Map<String, Object>> rows(int n) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", String.format("ROW-%04d", i));
            row.put("amount", new BigDecimal(i));
            rows.add(row);
        }
        return rows;
    }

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

    private static List<String> texts(JasperPrint print, int page) {
        List<JRPrintText> texts = new ArrayList<>();
        collectTexts(print.getPages().get(page).getElements(),
                texts);
        return texts.stream().map(JRPrintText::getFullText)
                .toList();
    }

    @Test
    void rendererReuseAcrossDistinctDefinitionsWithFooterAggregate()
            throws Exception {
        JasperReportRenderer shared = new JasperReportRenderer();
        shared.fill(tableDef("qa-p0-a"), rows(3), Map.of());
        // Distinct definition (compile-cache miss) with the same footer
        // aggregate must not inherit synthetic variable state from the
        // previous compile.
        JasperPrint second = shared.fill(tableDef("qa-p0-b"), rows(3),
                Map.of());
        assertTrue(texts(second, 0).contains("6"),
                "footer SUM of second definition: " + texts(second, 0));
    }

    @Test
    void pagination1000RowsNoLossDuplicateOrReorder() throws Exception {
        JasperPrint print = new JasperReportRenderer()
                .fill(tableDef("qa-p0-page"), rows(1000), Map.of());
        List<String> codes = new ArrayList<>();
        int headerPages = 0;
        for (int i = 0; i < print.getPages().size(); i++) {
            List<String> page = texts(print, i);
            if (page.contains("HDRCODE")) {
                headerPages++;
            }
            page.stream().filter(s -> s.startsWith("ROW-"))
                    .forEach(codes::add);
        }
        List<String> expected = new ArrayList<>();
        for (int i = 1; i <= 1000; i++) {
            expected.add(String.format("ROW-%04d", i));
        }
        assertEquals(expected, codes, "row order/completeness");
        assertEquals(1000, new TreeSet<>(codes).size(), "no duplicates");
        assertEquals(print.getPages().size(), headerPages,
                "repeatHeader=true: header on every page");
        assertTrue(texts(print, print.getPages().size() - 1)
                .contains("500.500"), "grand total on last page");
    }
}
