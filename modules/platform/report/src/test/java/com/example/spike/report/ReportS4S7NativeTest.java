package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportFlowLayout;
import com.example.spike.report.domain.ReportGroupMerge;
import com.example.spike.report.domain.ReportTableEngine;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/** S4-S7 regression (2026-12-27): span fail-closed/stamp,
 *  multi-table parity, subreport binding, MERGE/crosstab
 *  re-stamp + placement matrix, null/empty merge coalesce. */
class ReportS4S7NativeTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> el(String key, String type,
            double y, double h, Map<String, Object> extra) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key);
        e.put("type", type);
        e.put("x", mm(0));
        e.put("y", mm(y));
        e.put("width", mm(186));
        e.put("height", mm(h));
        e.putAll(extra);
        return e;
    }

    private static Map<String, Object> band(String key, String type,
            List<Map<String, Object>> elements) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("key", key);
        b.put("type", type);
        b.put("height", mm(50));
        b.put("elements", new ArrayList<>(elements));
        return b;
    }

    private static Map<String, Object> col(String key,
            Map<String, Object> extra) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("key", key);
        c.put("label", key);
        c.put("width", mm(60));
        c.put("expression", fld(key));
        c.putAll(extra);
        return c;
    }

    private static List<Map<String, Object>> cols() {
        return List.of(
                col("itemName", Map.of()),
                col("customer", Map.of()),
                col("amount", Map.of(
                        "format", "#,##0",
                        "footerExpression", Map.of(
                                "kind", "FUNCTION",
                                "function", "SUM",
                                "args", List.of(fld("amount"))))));
    }

    private static Map<String, Object> table(String key,
            String engine, List<Map<String, Object>> columns) {
        return table(key, engine, columns, 0);
    }

    private static Map<String, Object> table(String key,
            String engine, List<Map<String, Object>> columns,
            double y) {
        Map<String, Object> table = new LinkedHashMap<>();
        if (engine != null) {
            table.put("engine", engine);
        }
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel",
                Map.of("text", "Tong", "colSpan", 2));
        table.put("columns", columns);
        Map<String, Object> e = el(key, "TABLE", y, 6, Map.of());
        e.put("table", table);
        return e;
    }

    private static Map<String, Object> def(
            List<Map<String, Object>> bands) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "s4s7");
        def.put("name", "s4s7");
        def.put("locale", "vi-VN");
        def.put("page", Map.of(
                "size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of(
                        "top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "sale_line");
        dataset.put("maxRows", 100000);
        dataset.put("sort", List.of(Map.of(
                "field", "customer", "direction", "ASC")));
        dataset.put("fields", List.of(
                Map.of("key", "customer", "label", "customer",
                        "type", "STRING"),
                Map.of("key", "itemName", "label", "itemName",
                        "type", "STRING"),
                Map.of("key", "amount", "label", "amount",
                        "type", "MONEY")));
        def.put("dataset", dataset);
        def.put("bands", new ArrayList<>(bands));
        return def;
    }

    private static List<Map<String, Object>> rows(int n) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("customer", "KH-" + (i % 3));
            row.put("itemName", "SKU-" + i);
            row.put("amount", new BigDecimal(1000L * (i + 1)));
            out.add(row);
        }
        return out;
    }

    private static String text(JasperPrint print) {
        StringBuilder out = new StringBuilder();
        for (var page : print.getPages()) {
            collect(page.getElements(), out);
        }
        return out.toString();
    }

    private static void collect(List<JRPrintElement> elements,
            StringBuilder out) {
        for (JRPrintElement e : elements) {
            if (e instanceof JRPrintText t) {
                out.append(t.getFullText()).append('\n');
            }
            if (e instanceof JRPrintFrame f) {
                collect(f.getElements(), out);
            }
        }
    }

    private static int count(String text, String sub) {
        return text.split(java.util.regex.Pattern.quote(sub), -1)
                .length - 1;
    }

    private static String zipText(byte[] bytes) throws Exception {
        StringBuilder out = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(bytes))) {
            var entry = zip.getNextEntry();
            while (entry != null) {
                out.append(new String(zip.readAllBytes(),
                        StandardCharsets.UTF_8)).append('\n');
                entry = zip.getNextEntry();
            }
        }
        return out.toString();
    }

    @SuppressWarnings("unchecked")
    private static String engineOf(Map<String, Object> def) {
        for (Map<String, Object> band
                : (List<Map<String, Object>>) def.get("bands")) {
            for (Map<String, Object> e
                    : (List<Map<String, Object>>) band
                            .get("elements")) {
                if ("TABLE".equals(e.get("type"))) {
                    return (String) ((Map<String, Object>) e
                            .get("table")).get("engine");
                }
            }
        }
        return null;
    }

    @Test
    void spanFailClosedAndRestampsFlatten() {
        Map<String, Object> def = def(List.of(band(
                "detail", "DETAIL", List.of(table("t1", "NATIVE",
                        List.of(
                                col("itemName",
                                        Map.of("colSpan", 2)),
                                col("customer", Map.of()),
                                col("amount", Map.of(
                                        "format", "#,##0",
                                        "rowSpan", 2))))))));
        assertEquals(
                List.of("DETAIL_COL_SPAN", "DETAIL_ROW_SPAN"),
                ReportTableEngine.nativeUnsupportedReasons(def));
        // Save path: migrate re-stamps, validator then refuses
        // the span itself instead of dropping a column.
        Map<String, Object> migrated =
                ReportFlowLayout.migrate(def);
        assertEquals("FLATTEN", engineOf(migrated));
        var errors = new ReportDefinitionValidator()
                .validate(migrated);
        assertTrue(errors.stream().anyMatch(e ->
                "REPORT_TABLE_SPAN_UNSUPPORTED".equals(e.code())),
                errors.toString());
        assertThrows(Exception.class,
                () -> renderer.fill(def, rows(6), Map.of()));
    }

    @Test
    void multiTableParityAllFormats() throws Exception {
        Map<String, Object> def = def(List.of(band(
                "detail", "DETAIL", List.of(
                        table("t1", "NATIVE", cols()),
                        table("t2", "NATIVE", cols(), 7)))));
        // 30 rows, sum 465.000 per table.
        String pdfText = text(renderer.fill(def, rows(30),
                Map.of()));
        assertEquals(2, count(pdfText, "SKU-0\n"), pdfText);
        assertEquals(2, count(pdfText, "SKU-29"), pdfText);
        assertEquals(2, count(pdfText, "465.000"), pdfText);
        // XLSX shared strings de-duplicate, so count cells
        // through POI instead of raw zip text.
        StringBuilder xlsxCells = new StringBuilder();
        try (var workbook = org.apache.poi.ss.usermodel
                .WorkbookFactory.create(new ByteArrayInputStream(
                        renderer.render(def, rows(30), Map.of(),
                                JasperReportRenderer.Format
                                        .XLSX)))) {
            for (var sheet : workbook) {
                for (var row : sheet) {
                    for (var cell : row) {
                        xlsxCells.append(cell.toString())
                                .append('\n');
                    }
                }
            }
        }
        assertEquals(2, count(xlsxCells.toString(), "SKU-0\n"),
                xlsxCells.toString());
        assertEquals(2, count(xlsxCells.toString(), "SKU-29\n"),
                xlsxCells.toString());
        String docx = zipText(renderer.render(def, rows(30),
                Map.of(), JasperReportRenderer.Format.DOCX));
        assertTrue(count(docx, "SKU-0") >= 2,
                "DOCX SKU-0 count " + count(docx, "SKU-0"));
        assertTrue(count(docx, "SKU-29") >= 2,
                "DOCX SKU-29 count " + count(docx, "SKU-29"));
        assertTrue(docx.contains("465.000"),
                "DOCX total missing");
    }

    @Test
    void subreportBesideTableBindsChildRows() throws Exception {
        Map<String, Object> child = def(List.of(
                band("detail", "DETAIL",
                        List.of(table("ct", "NATIVE", cols()))),
                band("pf", "PAGE_FOOTER", List.of(
                        el("pn", "PAGE_NUMBER", 0, 6, Map.of())))));
        child.put("key", "child-report");
        Map<String, Object> sub = el("sub1", "SUBREPORT", 0, 44,
                Map.of("subreport", Map.of(
                        "reportKey", "child-report",
                        "parameters", List.of())));
        Map<String, Object> parent = def(List.of(
                band("detail", "DETAIL",
                        List.of(table("t1", "NATIVE", cols()))),
                band("summary", "SUMMARY", List.of(sub)),
                band("pf", "PAGE_FOOTER", List.of(
                        el("pn", "PAGE_NUMBER", 0, 6, Map.of())))));
        String all = text(renderer.fill(parent, rows(6), Map.of(),
                Map.of("child-report",
                        new JasperReportRenderer.SubreportInput(
                                child, rows(6)))));
        // Parent + child each print every row and the total.
        assertEquals(2, count(all, "SKU-0\n"), all);
        assertEquals(2, count(all, "21.000"), all);
        assertFalse(all.contains("(Không có giá trị)"), all);
        // One page-number sequence (parent only).
        assertEquals(1, count(all, "Trang "), all);
    }

    @Test
    void mergeAndCrosstabPlacementRestamp() {
        // MERGE_ROWS on a default-NATIVE table re-stamps at save.
        Map<String, Object> merge = def(List.of(band(
                "detail", "DETAIL",
                List.of(table("t1", "NATIVE", cols())))));
        merge.put("groups", List.of(new LinkedHashMap<>(Map.of(
                "key", "byItem", "field", "itemName",
                "displayMode", "MERGE_ROWS",
                "mergeColumnKeys", List.of("itemName")))));
        assertEquals(List.of("MERGE_ROWS_GROUP"),
                ReportTableEngine.nativeUnsupportedReasons(merge));
        assertEquals("FLATTEN",
                engineOf(ReportFlowLayout.migrate(merge)));

        // Crosstab placement matrix: SUMMARY native, DETAIL
        // and PAGE_FOOTER stamp FLATTEN.
        Map<String, Object> xt = el("xt", "CROSSTAB", 0, 30,
                Map.of("crosstab", Map.of(
                        "rowField", "customer",
                        "columnField", "itemName",
                        "measureField", "amount",
                        "aggregation", "SUM",
                        "format", "#,##0")));
        Map<String, Object> summary = def(List.of(
                band("detail", "DETAIL",
                        List.of(table("t1", "NATIVE", cols()))),
                band("summary", "SUMMARY", List.of(xt))));
        assertEquals(List.of(),
                ReportTableEngine.nativeUnsupportedReasons(summary));
        assertEquals("NATIVE",
                engineOf(ReportFlowLayout.migrate(summary)));
        Map<String, Object> detail = def(List.of(band(
                "detail", "DETAIL", List.of(
                        table("t1", "NATIVE", cols()), xt))));
        assertEquals(List.of("CROSSTAB_PLACEMENT"),
                ReportTableEngine.nativeUnsupportedReasons(detail));
        assertEquals("FLATTEN",
                engineOf(ReportFlowLayout.migrate(detail)));
    }

    @Test
    void crosstabSummaryBesideTableTotals() throws Exception {
        Map<String, Object> xt = el("xt", "CROSSTAB", 0, 30,
                Map.of("crosstab", Map.of(
                        "rowField", "customer",
                        "columnField", "itemName",
                        "measureField", "amount",
                        "aggregation", "SUM",
                        "format", "#,##0")));
        Map<String, Object> def = def(List.of(
                band("detail", "DETAIL",
                        List.of(table("t1", "NATIVE", cols()))),
                band("summary", "SUMMARY", List.of(xt))));
        String all = text(renderer.fill(def, rows(6), Map.of()));
        assertTrue(all.contains("SKU-5"), all);
        // Table grand total + crosstab grand total.
        assertTrue(count(all, "21.000") >= 2, all);
    }

    @Test
    void mergeNullEmptyWhitespaceOneAnchor() throws Exception {
        Map<String, Object> def = def(List.of(band(
                "detail", "DETAIL",
                List.of(table("t1", "FLATTEN", cols())))));
        def.put("groups", List.of(new LinkedHashMap<>(Map.of(
                "key", "byItem", "field", "itemName",
                "displayMode", "MERGE_ROWS",
                "mergeColumnKeys", List.of("itemName")))));
        List<Map<String, Object>> data = new ArrayList<>();
        String[] items = {null, "", "   ", null, "SKU-A", "SKU-A"};
        for (int i = 0; i < items.length; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("customer", "KH-1");
            row.put("itemName", items[i]);
            row.put("amount", new BigDecimal(1000L * (i + 1)));
            data.add(row);
        }
        // Pageless annotation: one placeholder segment of 4.
        List<Map<String, Object>> sorted =
                ReportGroupMerge.sortedRows(def,
                        new ArrayList<>(data));
        List<Map<String, Object>> annotated =
                new ArrayList<>();
        for (Map<String, Object> row : sorted) {
            annotated.add(new LinkedHashMap<>(row));
        }
        ReportGroupMerge.annotateRows(def, annotated, false);
        @SuppressWarnings("unchecked")
        Map<String, Object> firstSpan = (Map<String, Object>)
                ((Map<String, Object>) annotated.get(0)
                        .get("__merge")).get("itemName");
        assertEquals(4, firstSpan.get("rowSpan"));
        // Print: exactly one placeholder anchor.
        String all = text(renderer.fill(def, data, Map.of()));
        assertEquals(1, count(all, "(Không có giá trị)"), all);
        assertEquals(1, count(all, "SKU-A"), all);
    }
}
