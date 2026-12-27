package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportJrxmlService;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportTableEngine;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.design.JasperDesign;

/** Mục A IR→native differential (2026-12-27): printWhen,
 *  static rowSpan, detail colSpan wrapper, group-band elements,
 *  multiple tables, crosstab/subreport beside table. */
class ReportNativeATest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> el(String key, String type,
            double x, double y, double w, double h,
            Map<String, Object> extra) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key); e.put("type", type);
        e.put("x", mm(x)); e.put("y", mm(y));
        e.put("width", mm(w)); e.put("height", mm(h));
        e.putAll(extra);
        return e;
    }

    private static Map<String, Object> band(String key, String type,
            String groupKey, double h,
            List<Map<String, Object>> elements) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("key", key); b.put("type", type);
        if (groupKey != null) b.put("groupKey", groupKey);
        b.put("height", mm(h)); b.put("elements", elements);
        return b;
    }

    private static Map<String, Object> col(String key, double w,
            Map<String, Object> extra) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("key", key); c.put("label", key);
        c.put("width", mm(w)); c.put("expression", fld(key));
        c.putAll(extra);
        return c;
    }

    private static Map<String, Object> tableEl(String key,
            List<Map<String, Object>> columns,
            Map<String, Object> extra) {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("engine", "NATIVE");
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("columns", columns);
        Map<String, Object> e = el(key, "TABLE", 0, 0, 186, 6,
                Map.of());
        e.put("table", table);
        e.putAll(extra);
        return e;
    }

    private static Map<String, Object> def(
            List<Map<String, Object>> bands) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "native-a");
        def.put("name", "native-a");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "sale_line");
        dataset.put("maxRows", 100000);
        dataset.put("sort", List.of(Map.of("field", "customer",
                "direction", "ASC")));
        dataset.put("fields", List.of(
                Map.of("key", "customer", "label", "customer",
                        "type", "STRING"),
                Map.of("key", "itemName", "label", "itemName",
                        "type", "STRING"),
                Map.of("key", "amount", "label", "amount",
                        "type", "MONEY")));
        def.put("dataset", dataset);
        def.put("bands", bands);
        return def;
    }

    private static Map<String, Object> withY(
            Map<String, Object> e, double y) {
        e.put("y", mm(y));
        return e;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(
                Map.of("customer", "KH-A", "itemName", "SKU-1",
                        "amount", new BigDecimal("100000")),
                Map.of("customer", "KH-A", "itemName", "SKU-2",
                        "amount", new BigDecimal("60000")),
                Map.of("customer", "KH-B", "itemName", "SKU-3",
                        "amount", new BigDecimal("50000")));
    }

    private static String allText(JasperPrint print) {
        StringBuilder out = new StringBuilder();
        for (var page : print.getPages()) {
            collect(page.getElements(), out);
        }
        return out.toString();
    }

    private static void collect(List<JRPrintElement> elements,
            StringBuilder out) {
        for (JRPrintElement e : elements) {
            if (e instanceof JRPrintText text) {
                out.append(text.getFullText()).append('\n');
            }
            if (e instanceof JRPrintFrame frame) {
                collect(frame.getElements(), out);
            }
        }
    }

    @Test
    void gateOnlyMergeRowsRemains() {
        Map<String, Object> def = def(List.of(band("detail",
                "DETAIL", null, 6, List.of(tableEl("t1",
                        List.of(col("itemName", 90,
                                Map.of("colSpan", 2,
                                        "rowSpan", 2)),
                                col("amount", 90, Map.of())),
                        Map.of("printWhen", Map.of("kind",
                                "LITERAL", "value", true)))))));
        // S4: detail span stamps FLATTEN / fail-closes.
        assertEquals(List.of("DETAIL_COL_SPAN",
                        "DETAIL_ROW_SPAN"),
                ReportTableEngine.nativeUnsupportedReasons(def));
    }

    @Test
    void printWhenTableAndGroupBand() throws Exception {
        Map<String, Object> def = def(new ArrayList<>(List.of(
                band("gh", "GROUP_HEADER", "byCustomer", 8,
                        List.of(el("master", "TEXT", 0, 0, 186, 7,
                                Map.of("text",
                                        "Khách: {{customer}}")))),
                band("detail", "DETAIL", null, 6, List.of(
                        tableEl("t1", List.of(
                                col("itemName", 90, Map.of()),
                                col("amount", 90, Map.of(
                                        "align", "RIGHT",
                                        "format", "#,##0"))),
                                Map.of()))))));
        def.put("groups", List.of(Map.of("key", "byCustomer",
                "field", "customer", "displayMode",
                "MASTER_DETAIL", "pageBreakPolicy", "CONTINUOUS",
                "repeatHeader", false)));
        String shown = allText(renderer.fill(def, rows(),
                Map.of()));
        assertTrue(shown.contains("SKU-1"), shown);
        assertTrue(shown.contains("KH-A"), shown);

        // Table printWhen false hides the whole component.
        @SuppressWarnings("unchecked")
        Map<String, Object> table = (Map<String, Object>)
                ((List<Map<String, Object>>) ((Map<String, Object>)
                        ((List<?>) def.get("bands")).get(1))
                        .get("elements")).get(0);
        table.put("printWhen",
                Map.of("kind", "LITERAL", "value", false));
        String hidden = allText(renderer.fill(def, rows(),
                Map.of()));
        assertFalse(hidden.contains("SKU-1"), hidden);
    }

    @Test
    void multipleTablesAndBesideCrosstab() throws Exception {
        Map<String, Object> crosstab = el("xt", "CROSSTAB", 0, 14,
                186, 30, Map.of("crosstab", Map.of(
                        "rowField", "customer",
                        "columnField", "itemName",
                        "measureField", "amount",
                        "aggregation", "SUM",
                        "format", "#,##0")));
        // Placement matrix (S7): crosstab beside native tables
        // lowers in SUMMARY (designer placement), not DETAIL.
        Map<String, Object> def = def(List.of(
                band("detail", "DETAIL", null, 6, List.of(
                        tableEl("t1", List.of(
                                col("itemName", 90, Map.of()),
                                col("amount", 90, Map.of(
                                        "format", "#,##0"))),
                                Map.of()),
                        withY(tableEl("t2", List.of(
                                col("customer", 90, Map.of()),
                                col("amount", 90, Map.of(
                                        "format", "#,##0"))),
                                Map.of()), 7))),
                band("summary", "SUMMARY", null, 30,
                        List.of(crosstab))));
        JasperDesign design =
                new JasperDesignCompiler().compile(def);
        assertEquals(2, design.getDatasetsList().size());
        String all = allText(renderer.fill(def, rows(),
                Map.of()));
        assertTrue(all.contains("SKU-1"), all);
        assertTrue(all.contains("KH-B"), all);
        // Crosstab grand total over authorised rows.
        assertTrue(all.contains("210.000")
                || all.contains("210,000"), all);
    }

    @Test
    void jrxmlRoundTripMultipleNativeTables() {
        Map<String, Object> def = def(List.of(
                band("detail", "DETAIL", null, 6, List.of(
                        tableEl("t1", List.of(
                                col("itemName", 90, Map.of()),
                                col("amount", 90, Map.of(
                                        "format", "#,##0"))),
                                Map.of()),
                        withY(tableEl("t2", List.of(
                                col("customer", 90, Map.of()),
                                col("amount", 90, Map.of(
                                        "format", "#,##0"))),
                                Map.of()), 7)))));
        ReportJrxmlService service = new ReportJrxmlService();
        var exported = service.exportJrxml(def);
        assertEquals("NATIVE", exported.engine());
        assertEquals(2, exported.jrxml().split(
                "<component kind=\"table\"", -1).length - 1);
        assertTrue(exported.jrxml().contains(
                "__native_table_t1"));
        assertTrue(exported.jrxml().contains(
                "__native_table_t2"));
        var imported = service.importJrxml(exported.jrxml());
        assertEquals("NATIVE",
                imported.inventory().get("engine"));
        var reexported = service.exportJrxml(
                imported.definition());
        assertEquals(2, reexported.jrxml().split(
                "<component kind=\"table\"", -1).length - 1);
    }

    @Test
    void detailColSpanAndRowSpanFailClosed() throws Exception {
        Map<String, Object> def = def(List.of(band("detail",
                "DETAIL", null, 6, List.of(tableEl("t1",
                        List.of(col("itemName", 60,
                                        Map.of("colSpan", 2,
                                                "rowSpan", 2)),
                                col("customer", 60, Map.of()),
                                col("amount", 60, Map.of(
                                        "format", "#,##0"))),
                        Map.of())))));
        // S4: span must not silently drop the covered column.
        org.junit.jupiter.api.Assertions.assertThrows(
                Exception.class,
                () -> renderer.fill(def, rows(), Map.of()));
    }

    @Test
    void groupBandBarcodeElement() throws Exception {
        Map<String, Object> def = def(new ArrayList<>(List.of(
                band("gh", "GROUP_HEADER", "byCustomer", 16,
                        List.of(el("master", "TEXT", 0, 0, 120, 7,
                                        Map.of("text",
                                                "Khách: {{customer}}")),
                                el("qr", "QR_CODE", 130, 0, 30, 14,
                                        Map.of("expression",
                                                fld("customer"),
                                                "barcode",
                                                Map.of("symbology",
                                                        "QR"))))),
                band("detail", "DETAIL", null, 6, List.of(
                        tableEl("t1", List.of(
                                col("itemName", 90, Map.of()),
                                col("amount", 90, Map.of(
                                        "format", "#,##0"))),
                                Map.of()))))));
        def.put("groups", List.of(Map.of("key", "byCustomer",
                "field", "customer", "displayMode",
                "MASTER_DETAIL", "pageBreakPolicy", "CONTINUOUS",
                "repeatHeader", false)));
        String all = allText(renderer.fill(def, rows(),
                Map.of()));
        assertTrue(all.contains("SKU-3"), all);
    }
}
