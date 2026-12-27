package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.ReportJrxmlService;

/**
 * Designer JRXML artifact differential (2026-12-27): the same
 * canonical definition lowers to a JRXML file through FLATTEN,
 * NATIVE and DYNAMICJASPER; the file parses/compiles back (service
 * gate), carries no query/scriptlet/credential surface, and imports
 * back to the canonical definition. Foreign JRXML is inventoried
 * with losses/findings, never compiled or approximated.
 */
class ReportJrxmlServiceTest {

    private final ReportJrxmlService service =
            new ReportJrxmlService();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> sum(String ref) {
        return Map.of("kind", "FUNCTION", "function", "SUM",
                "args", List.of(fld(ref)));
    }

    private static Map<String, Object> col(String key, String label,
            double width, Map<String, Object> extra) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(width));
        column.put("expression", fld(key));
        column.putAll(extra);
        return column;
    }

    private static Map<String, Object> el(String key, String type,
            double x, double y, double w, double h,
            Map<String, Object> extra) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", type);
        element.put("x", mm(x));
        element.put("y", mm(y));
        element.put("width", mm(w));
        element.put("height", mm(h));
        element.putAll(extra);
        return element;
    }

    private static Map<String, Object> band(String key, String type,
            String groupKey, double height,
            List<Map<String, Object>> elements) {
        Map<String, Object> band = new LinkedHashMap<>();
        band.put("key", key);
        band.put("type", type);
        if (groupKey != null) {
            band.put("groupKey", groupKey);
        }
        band.put("height", mm(height));
        band.put("elements", elements);
        return band;
    }

    private static Map<String, Object> definition(String engine) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "jrxml-master");
        def.put("name", "Bảng kê JRXML");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "sale_line");
        dataset.put("maxRows", 100000);
        dataset.put("fields", List.of(
                Map.of("key", "customer", "label", "Khách hàng",
                        "type", "STRING"),
                Map.of("key", "itemName", "label", "Tên hàng",
                        "type", "STRING"),
                Map.of("key", "qty", "label", "Số lượng",
                        "type", "NUMBER"),
                Map.of("key", "amount", "label", "Thành tiền",
                        "type", "MONEY")));
        dataset.put("sort", List.of(Map.of("field", "customer",
                "direction", "ASC")));
        def.put("dataset", dataset);
        def.put("permissions", Map.of("viewGroups",
                List.of("access-design")));
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("key", "byCustomer");
        group.put("field", "customer");
        group.put("displayMode", "MASTER_DETAIL");
        group.put("pageBreakPolicy", "CONTINUOUS");
        group.put("repeatHeader", false);
        def.put("groups", List.of(group));
        Map<String, Object> table = new LinkedHashMap<>();
        if (engine != null) {
            table.put("engine", engine);
        }
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 2, "align", "RIGHT"));
        table.put("groupFooterLabel", Map.of("text", "Cộng",
                "colSpan", 2, "align", "RIGHT"));
        table.put("columns", List.of(
                col("itemName", "Tên hàng", 100, Map.of()),
                col("qty", "Số lượng", 36, Map.of("align", "RIGHT",
                        "format", "#,##0.##")),
                col("amount", "Thành tiền", 50, Map.of(
                        "align", "RIGHT", "format", "#,##0",
                        "footerExpression", sum("amount"),
                        "groupFooterExpression", sum("amount")))));
        Map<String, Object> tableEl = el("lines", "TABLE", 0, 0,
                186, 6, Map.of());
        tableEl.put("table", table);
        def.put("bands", List.of(
                band("title", "TITLE", null, 10, List.of(
                        el("doc", "TEXT", 0, 0, 186, 7,
                                Map.of("text", "BẢNG KÊ")))),
                band("gh", "GROUP_HEADER", "byCustomer", 8, List.of(
                        el("master", "TEXT", 0, 0, 186, 7, Map.of(
                                "text",
                                "Khách hàng: {{customer}}")))),
                band("detail", "DETAIL", null, 6,
                        List.of(tableEl)),
                band("gf", "GROUP_FOOTER", "byCustomer", 7, List.of(
                        el("gn", "TEXT", 0, 0, 186, 6, Map.of(
                                "text", "Ghi chú: giao giờ hành"
                                        + " chính")))),
                band("pf", "PAGE_FOOTER", null, 8, List.of(
                        el("pn", "PAGE_NUMBER", 150, 0, 36, 6,
                                Map.of())))));
        return def;
    }

    @Test
    void exportsAndRoundTripsAllThreeEngines() throws Exception {
        for (String engine : List.of("FLATTEN", "NATIVE",
                "DYNAMICJASPER")) {
            var exported = service.exportJrxml(definition(engine));
            Path evidence = Path.of("target", "jrxml-evidence",
                    "jrxml-master-" + engine.toLowerCase() + ".jrxml");
            Files.createDirectories(evidence.getParent());
            Files.writeString(evidence, exported.jrxml());
            assertEquals(engine, exported.engine());
            assertTrue(exported.jrxml().contains("<jasperReport"),
                    engine);
            assertFalse(exported.jrxml().contains("<queryString"),
                    engine);
            assertFalse(exported.jrxml().contains("scriptletClass"),
                    engine);
            assertFalse(exported.losses().isEmpty(), engine);

            var imported = service.importJrxml(exported.jrxml());
            assertNotNull(imported.definition(), engine);
            assertEquals("jrxml-master",
                    imported.definition().get("key"), engine);
            assertFalse(imported.definition()
                    .containsKey("permissions"), engine);
            assertEquals(engine,
                    imported.inventory().get("engine"), engine);
            assertTrue(imported.findings().isEmpty(),
                    engine + imported.findings());
            @SuppressWarnings("unchecked")
            List<String> fields = (List<String>) imported
                    .inventory().get("fields");
            assertTrue(fields.contains("amount"), engine + fields);
            if ("NATIVE".equals(engine)) {
                @SuppressWarnings("unchecked")
                List<String> subdatasets = (List<String>) imported
                        .inventory().get("subdatasets");
                assertFalse(subdatasets.isEmpty(),
                        "native table subdataset inventoried");
            }
        }
    }

    @Test
    void foreignJrxmlIsInventoriedNotApproximated() {
        String foreign = """
                <?xml version="1.0" encoding="UTF-8"?>
                <jasperReport name="foreign" pageWidth="595"
                    pageHeight="842" columnWidth="555"
                    leftMargin="20" rightMargin="20"
                    topMargin="20" bottomMargin="20"
                    scriptletClass="com.example.Evil">
                  <query language="sql">select * from secret</query>
                  <field name="amount" class="java.math.BigDecimal"/>
                  <detail><band height="20"/></detail>
                </jasperReport>
                """;
        var imported = service.importJrxml(foreign);
        assertNull(imported.definition());
        assertFalse(imported.losses().isEmpty());
        assertTrue(imported.findings().stream()
                .anyMatch(f -> f.contains("<query")
                        || f.contains("query")));
        assertTrue(imported.findings().stream()
                .anyMatch(f -> f.contains("scriptlet")));
    }

    @Test
    void doctypeAndInvalidDefinitionAreRefused() {
        assertThrows(ReportJrxmlService.JrxmlRefused.class,
                () -> service.importJrxml(
                        "<!DOCTYPE jasperReport [<!ENTITY x \"y\">]>"
                                + "<jasperReport name=\"x\"/>"));
        Map<String, Object> broken = definition("FLATTEN");
        broken.put("schemaVersion", 99);
        assertThrows(ReportJrxmlService.JrxmlRefused.class,
                () -> service.exportJrxml(broken));
    }
}
