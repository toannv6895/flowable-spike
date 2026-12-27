package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
    void absentEngineDefaultsToNativeTableJrxml() {
        var exported = service.exportJrxml(definition(null));
        assertEquals("NATIVE", exported.engine());
        // JasperReports 7 JRXML spelling: <dataset> subdataset,
        // <element kind="component"> + <component kind="table">
        // + <datasetRun subDataset=...>.
        for (String tag : List.of("<dataset name=",
                "<datasetRun", "subDataset=",
                "<element kind=\"component\"",
                "<component kind=\"table\"")) {
            assertTrue(exported.jrxml().contains(tag),
                    tag + " missing from native JRXML");
        }
        var fallback = service.exportJrxml(definition("FLATTEN"));
        assertEquals("FLATTEN", fallback.engine());
        assertFalse(fallback.jrxml().contains(
                        "<component kind=\"table\""),
                "explicit FLATTEN fallback stays cell-lowered");
        // Migrate-first: the embedded canonical definition says
        // the stamped engine, not the authored absent one.
        var imported = service.importJrxml(exported.jrxml());
        assertEquals("NATIVE", embeddedEngine(imported.definition()));
    }

    /** Group-band printWhen is outside the native gate. */
    private static Map<String, Object> groupPrintWhenDefinition(
            String engine) {
        Map<String, Object> def = definition(engine);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands = new ArrayList<>(
                (List<Map<String, Object>>) def.get("bands"));
        for (int i = 0; i < bands.size(); i++) {
            if ("GROUP_FOOTER".equals(bands.get(i).get("type"))) {
                Map<String, Object> footer =
                        new LinkedHashMap<>(bands.get(i));
                footer.put("printWhen", Map.of("kind", "LITERAL",
                        "value", true));
                bands.set(i, footer);
            }
        }
        def.put("bands", bands);
        return def;
    }

    @SuppressWarnings("unchecked")
    private static String embeddedEngine(
            Map<String, Object> definition) {
        for (Map<String, Object> band : (List<Map<String, Object>>)
                definition.get("bands")) {
            for (Map<String, Object> element
                    : (List<Map<String, Object>>)
                            band.get("elements")) {
                if ("TABLE".equals(element.get("type"))) {
                    return (String) ((Map<String, Object>) element
                            .get("table")).get("engine");
                }
            }
        }
        return null;
    }

    @Test
    void absentEngineGroupPrintWhenExportsNativeJrxml() {
        var exported = service.exportJrxml(
                groupPrintWhenDefinition(null));
        assertEquals("NATIVE", exported.engine());
        assertTrue(exported.jrxml().contains(
                        "<component kind=\"table\""),
                "group printWhen lowers native (mục A)");
        var imported = service.importJrxml(exported.jrxml());
        assertEquals("NATIVE", imported.inventory().get("engine"));
        assertEquals("NATIVE", embeddedEngine(imported.definition()));
    }

    @Test
    void explicitNativeGroupPrintWhenExportsJrxml() {
        var exported = service.exportJrxml(
                groupPrintWhenDefinition("NATIVE"));
        assertEquals("NATIVE", exported.engine());
        assertTrue(exported.jrxml().contains(
                "<component kind=\"table\""));
    }

    @Test
    void nativeFreeBandFirstRowParametersInJrxml() {
        // Invoice shape: TITLE FIELD customer/invoiceCode +
        // placeholder, SUMMARY FIELD grandTotal + placeholder.
        Map<String, Object> def = definition("NATIVE");
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset = new LinkedHashMap<>(
                (Map<String, Object>) def.get("dataset"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fields = new ArrayList<>(
                (List<Map<String, Object>>) dataset.get("fields"));
        fields.add(Map.of("key", "invoiceCode",
                "label", "Số hoá đơn", "type", "STRING"));
        fields.add(Map.of("key", "grandTotal",
                "label", "Tổng thanh toán", "type", "MONEY"));
        dataset.put("fields", fields);
        def.put("dataset", dataset);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands = new ArrayList<>(
                (List<Map<String, Object>>) def.get("bands"));
        Map<String, Object> title = new LinkedHashMap<>(
                bands.get(0));
        title.put("height", mm(24));
        title.put("elements", List.of(
                el("customerField", "FIELD", 0, 0, 90, 7,
                        Map.of("expression", fld("customer"))),
                el("invoiceField", "FIELD", 96, 0, 90, 7,
                        Map.of("expression", fld("invoiceCode"))),
                el("titlePlaceholder", "TEXT", 0, 8, 186, 7,
                        Map.of("text", "Khách: {{customer}}"
                                + " · Số: {{invoiceCode}}"))));
        bands.set(0, title);
        bands.add(bands.size() - 1, band("summary", "SUMMARY",
                null, 16, List.of(
                        el("grandTotalField", "FIELD", 96, 0, 90, 7,
                                Map.of("expression",
                                        fld("grandTotal"),
                                        "format", "#,##0",
                                        "align", "RIGHT")),
                        el("summaryPlaceholder", "TEXT", 0, 8, 186,
                                7, Map.of("text",
                                        "Tổng: {{grandTotal}}")))));
        def.put("bands", bands);

        var exported = service.exportJrxml(def);
        assertEquals("NATIVE", exported.engine());
        for (String parameter : List.of("__first_customer",
                "__first_invoiceCode", "__first_grandTotal")) {
            assertTrue(exported.jrxml().contains(parameter),
                    parameter + " parameter missing from JRXML");
            assertTrue(exported.jrxml().contains(
                    "$P{" + parameter + "}"),
                    parameter + " expression missing from JRXML");
        }
        assertTrue(exported.losses().stream().anyMatch(
                loss -> loss.contains("__first_*")),
                exported.losses().toString());
        var imported = service.importJrxml(exported.jrxml());
        @SuppressWarnings("unchecked")
        List<String> parameters = (List<String>) imported
                .inventory().get("parameters");
        assertTrue(parameters.containsAll(List.of(
                "__first_customer", "__first_invoiceCode",
                "__first_grandTotal")), parameters.toString());

        // Dynamic columns expand in native JRXML too.
        Map<String, Object> dynamic = definition("NATIVE");
        @SuppressWarnings("unchecked")
        Map<String, Object> dynTable = (Map<String, Object>)
                ((List<Map<String, Object>>)
                        ((List<Map<String, Object>>) dynamic
                                .get("bands")).get(2)
                                .get("elements")).get(0).get("table");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> dynColumns = new ArrayList<>(
                (List<Map<String, Object>>) dynTable
                        .get("columns"));
        Map<String, Object> dyn = new LinkedHashMap<>(
                dynColumns.get(0));
        dyn.put("dynamic", true);
        dyn.put("expression", fld("*"));
        dyn.put("width", mm(35));
        dyn.put("minWidth", mm(18));
        dynColumns.set(0, dyn);
        dynTable.put("columns", dynColumns);
        dynTable.put("overflowPolicy", "SHRINK_PROPORTIONAL");
        var dynExported = service.exportJrxml(dynamic);
        assertTrue(dynExported.jrxml().contains(
                "<component kind=\"table\""),
                "dynamic native table in JRXML");

        // MERGE_ROWS explicit NATIVE is outside the gate: a
        // refused design file, not a raw error.
        Map<String, Object> unsupported = definition("NATIVE");
        @SuppressWarnings("unchecked")
        Map<String, Object> mergeGroup = (Map<String, Object>)
                ((List<?>) unsupported.get("groups")).get(0);
        mergeGroup.put("displayMode", "MERGE_ROWS");
        @SuppressWarnings("unchecked")
        Map<String, Object> tableEl = (Map<String, Object>)
                ((List<Map<String, Object>>)
                        ((List<Map<String, Object>>) unsupported
                                .get("bands")).get(2)
                                .get("elements")).get(0);
        assertThrows(ReportJrxmlService.JrxmlRefused.class,
                () -> service.exportJrxml(unsupported));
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

    private static String replaceProperty(String jrxml, String name,
                                          String value) {
        return jrxml.replaceAll(
                "(<property name=\"" + Pattern.quote(name)
                        + "\" value=\")[^\"]*(\"/>)",
                "$1" + Matcher.quoteReplacement(value) + "$2");
    }

    @Test
    void tamperedHashEngineDuplicateAndScriptletBlockDefinition() {
        var exported = service.exportJrxml(definition("FLATTEN"));
        // Legit file: authored permissions were stripped before
        // hashing, so the declared hash verifies on import.
        var legit = service.importJrxml(exported.jrxml());
        assertNotNull(legit.definition());
        assertEquals(exported.contentHash(),
                legit.inventory().get("contentHash"));

        var badHash = service.importJrxml(replaceProperty(
                exported.jrxml(),
                "orchestrate.report.contentHash", "sha256:deadbeef"));
        assertNull(badHash.definition(), "hash mismatch blocks");
        assertTrue(badHash.findings().stream()
                .anyMatch(f -> f.contains("contentHash")),
                badHash.findings().toString());

        var noHash = service.importJrxml(exported.jrxml().replaceAll(
                "<property name=\"orchestrate\\.report\\.contentHash\"[^>]*/>",
                ""));
        assertNull(noHash.definition(), "missing hash blocks");

        var badEngine = service.importJrxml(replaceProperty(
                exported.jrxml(),
                "orchestrate.report.tableEngine", "NATIVE"));
        assertNull(badEngine.definition(), "engine mismatch blocks");
        assertTrue(badEngine.findings().stream()
                .anyMatch(f -> f.contains("tableEngine")),
                badEngine.findings().toString());

        String definitionProperty = exported.jrxml().lines()
                .filter(line -> line.contains(
                        "orchestrate.report.definition"))
                .findFirst().orElseThrow();
        var duplicate = service.importJrxml(exported.jrxml()
                .replace(definitionProperty,
                        definitionProperty + "\n" + definitionProperty));
        assertNull(duplicate.definition(),
                "duplicate definition property blocks");
        assertTrue(duplicate.findings().stream()
                .anyMatch(f -> f.contains("trùng")),
                duplicate.findings().toString());

        var scriptlet = service.importJrxml(exported.jrxml()
                .replace("<jasperReport",
                        "<jasperReport scriptletClass=\"com.example.Evil\""));
        assertNull(scriptlet.definition(), "scriptlet blocks");
        assertTrue(scriptlet.findings().stream()
                .anyMatch(f -> f.contains("scriptlet")),
                scriptlet.findings().toString());

        var query = service.importJrxml(exported.jrxml().replace(
                "<style",
                "<query language=\"sql\">select 1</query><style"));
        assertNull(query.definition(), "query blocks");
    }

    @Test
    void embeddedPermissionsAreStrippedNotSynced() {
        var exported = service.exportJrxml(definition("FLATTEN"));
        Matcher matcher = Pattern.compile(
                "orchestrate\\.report\\.definition\" value=\"([^\"]+)\"")
                .matcher(exported.jrxml());
        assertTrue(matcher.find());
        String json = new String(Base64.getUrlDecoder()
                .decode(matcher.group(1)), StandardCharsets.UTF_8);
        String crafted = "{\"permissions\":{\"exportGroups\":"
                + "[\"evil-group\"]}," + json.substring(1);
        String encoded = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(
                        crafted.getBytes(StandardCharsets.UTF_8));
        var imported = service.importJrxml(replaceProperty(
                exported.jrxml(),
                "orchestrate.report.definition", encoded));
        assertNotNull(imported.definition(),
                imported.findings().toString());
        assertFalse(imported.definition().containsKey("permissions"),
                "permissions never return from import");
        assertTrue(imported.losses().stream()
                .anyMatch(loss -> loss.contains("permissions")),
                imported.losses().toString());
    }

    @Test
    void labelMentioningForbiddenWordsExportsAndImports() {
        Map<String, Object> def = definition("FLATTEN");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands = new ArrayList<>(
                (List<Map<String, Object>>) def.get("bands"));
        Map<String, Object> title = new LinkedHashMap<>(bands.get(0));
        title.put("elements", List.of(el("doc", "TEXT", 0, 0, 186, 7,
                Map.of("text", "System.getenv java.net.URL "
                        + "new java.io.File <import x>"))));
        bands.set(0, title);
        def.put("bands", bands);
        var exported = service.exportJrxml(def);
        var imported = service.importJrxml(exported.jrxml());
        assertNotNull(imported.definition(),
                imported.findings().toString());
        assertTrue(imported.findings().isEmpty(),
                imported.findings().toString());
    }
}
