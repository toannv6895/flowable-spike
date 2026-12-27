package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportFlowLayout;
import com.example.spike.report.domain.ReportTableEngine;

/**
 * Native capability gate (2026-12-27): one reason list decides
 * migration of an absent table engine (NATIVE when supported,
 * explicit FLATTEN otherwise, explicit engines never rewritten)
 * and the validator error for an explicit NATIVE outside the
 * gate. The designer model mirrors the same reasons.
 */
class ReportTableEngineCapabilityTest {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> element(String key,
            String type, Map<String, Object> extra) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", type);
        element.put("x", mm(0));
        element.put("y", mm(0));
        element.put("width", mm(100));
        element.put("height", mm(6));
        element.putAll(extra);
        return element;
    }

    private static Map<String, Object> tableElement(String key,
            String engine, Map<String, Object> columnExtra,
            Map<String, Object> elementExtra) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", "amount");
        column.put("label", "Thành tiền");
        column.put("width", mm(50));
        column.put("expression",
                Map.of("kind", "FIELD", "ref", "amount"));
        column.putAll(columnExtra);
        Map<String, Object> table = new LinkedHashMap<>();
        if (engine != null) {
            table.put("engine", engine);
        }
        // Footer label span is supported natively; only detail
        // cell spans are outside the gate.
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 2, "align", "RIGHT"));
        table.put("columns", List.of(column));
        Map<String, Object> element =
                element(key, "TABLE", elementExtra);
        element.put("table", table);
        return element;
    }

    private static Map<String, Object> tableElement(String engine) {
        return tableElement("lines", engine, Map.of(), Map.of());
    }

    private static Map<String, Object> band(String key, String type,
            List<Map<String, Object>> elements) {
        Map<String, Object> band = new LinkedHashMap<>();
        band.put("key", key);
        band.put("type", type);
        if (type.startsWith("GROUP_")) {
            band.put("groupKey", "byCustomer");
        }
        band.put("height", mm(8));
        band.put("elements", new ArrayList<>(elements));
        return band;
    }

    /** Supported shape: sole DETAIL table, TEXT/FIELD/PAGE_NUMBER
     *  group bands, master-detail group. */
    private static Map<String, Object> definition(String engine) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("groups", List.of(new LinkedHashMap<>(Map.of(
                "key", "byCustomer", "field", "customer",
                "displayMode", "MASTER_DETAIL"))));
        def.put("bands", new ArrayList<>(List.of(
                band("gh", "GROUP_HEADER", List.of(
                        element("g1", "TEXT", Map.of()),
                        element("g2", "FIELD", Map.of()))),
                band("detail", "DETAIL",
                        List.of(tableElement(engine))),
                band("gf", "GROUP_FOOTER", List.of(
                        element("g3", "PAGE_NUMBER", Map.of()))))));
        return def;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> bands(
            Map<String, Object> def) {
        return (List<Map<String, Object>>) def.get("bands");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> elements(
            Map<String, Object> band) {
        return (List<Map<String, Object>>) band.get("elements");
    }

    @SuppressWarnings("unchecked")
    private static String engineOf(Map<String, Object> def) {
        for (Map<String, Object> band : bands(def)) {
            for (Map<String, Object> element : elements(band)) {
                if ("TABLE".equals(element.get("type"))) {
                    return (String) ((Map<String, Object>) element
                            .get("table")).get("engine");
                }
            }
        }
        return null;
    }

    private static List<String> reasons(Map<String, Object> def) {
        return ReportTableEngine.nativeUnsupportedReasons(def);
    }

    @Test
    void supportedShapeHasNoReasons() {
        assertEquals(List.of(), reasons(definition(null)));
        assertEquals(List.of(), reasons(definition("NATIVE")));
        // No table: no native question, even beside a matrix.
        Map<String, Object> noTable = definition(null);
        bands(noTable).remove(1);
        bands(noTable).add(band("summary", "SUMMARY",
                List.of(element("m", "MATRIX", Map.of()))));
        assertEquals(List.of(), reasons(noTable));
    }

    @Test
    void eachUnsupportedShapeNamesItsReason() {
        Map<String, Object> multiple = definition(null);
        bands(multiple).add(band("summary", "SUMMARY", List.of(
                tableElement("lines2", null, Map.of(), Map.of()))));
        assertEquals(List.of("MULTIPLE_TABLES"), reasons(multiple));

        Map<String, Object> notSole = definition(null);
        elements(bands(notSole).get(1))
                .add(element("note", "TEXT", Map.of()));
        assertEquals(List.of("TABLE_NOT_SOLE_DETAIL_ELEMENT"),
                reasons(notSole));

        Map<String, Object> secondDetail = definition(null);
        bands(secondDetail).add(band("detail2", "DETAIL",
                List.of(element("note", "TEXT", Map.of()))));
        assertEquals(List.of("TABLE_NOT_SOLE_DETAIL_ELEMENT"),
                reasons(secondDetail));

        for (String type : List.of("MATRIX", "CROSSTAB",
                "SUBREPORT")) {
            Map<String, Object> beside = definition(null);
            bands(beside).add(band("summary", "SUMMARY",
                    List.of(element("x", type, Map.of()))));
            assertEquals(List.of(type + "_BESIDE_TABLE"),
                    reasons(beside), type);
        }

        Map<String, Object> merge = definition(null);
        @SuppressWarnings("unchecked")
        Map<String, Object> group = (Map<String, Object>)
                ((List<?>) merge.get("groups")).get(0);
        group.put("displayMode", "MERGE_ROWS");
        assertEquals(List.of("MERGE_ROWS_GROUP"), reasons(merge));

        Map<String, Object> colSpan = definition(null);
        elements(bands(colSpan).get(1)).set(0, tableElement(
                "lines", null, Map.of("colSpan", 2), Map.of()));
        assertEquals(List.of("DETAIL_COL_SPAN"), reasons(colSpan));

        Map<String, Object> rowSpan = definition(null);
        elements(bands(rowSpan).get(1)).set(0, tableElement(
                "lines", null, Map.of("rowSpan", 2), Map.of()));
        assertEquals(List.of("DETAIL_ROW_SPAN"), reasons(rowSpan));

        Map<String, Object> groupElement = definition(null);
        elements(bands(groupElement).get(0))
                .add(element("img", "IMAGE", Map.of()));
        assertEquals(List.of("GROUP_BAND_ELEMENT"),
                reasons(groupElement));

        Map<String, Object> tablePrintWhen = definition(null);
        elements(bands(tablePrintWhen).get(1)).set(0, tableElement(
                "lines", null, Map.of(), Map.of("printWhen",
                        Map.of("kind", "LITERAL", "value", true))));
        assertEquals(List.of("TABLE_PRINT_WHEN"),
                reasons(tablePrintWhen));

        Map<String, Object> groupPrintWhen = definition(null);
        bands(groupPrintWhen).get(2).put("printWhen",
                Map.of("kind", "LITERAL", "value", true));
        assertEquals(List.of("GROUP_BAND_PRINT_WHEN"),
                reasons(groupPrintWhen));
    }

    @Test
    void reasonsAreOrderedAndDeduplicated() {
        Map<String, Object> def = definition(null);
        bands(def).add(band("summary", "SUMMARY", List.of(
                element("s", "SUBREPORT", Map.of()),
                element("m", "MATRIX", Map.of()),
                element("m2", "MATRIX", Map.of()))));
        @SuppressWarnings("unchecked")
        Map<String, Object> group = (Map<String, Object>)
                ((List<?>) def.get("groups")).get(0);
        group.put("displayMode", "MERGE_ROWS");
        elements(bands(def).get(1)).set(0, tableElement("lines",
                null, Map.of("colSpan", 2, "rowSpan", 3),
                Map.of("printWhen",
                        Map.of("kind", "LITERAL", "value", true))));
        elements(bands(def).get(0))
                .add(element("img", "IMAGE", Map.of()));
        bands(def).get(0).put("printWhen",
                Map.of("kind", "LITERAL", "value", true));
        assertEquals(List.of("MATRIX_BESIDE_TABLE",
                "SUBREPORT_BESIDE_TABLE", "MERGE_ROWS_GROUP",
                "DETAIL_COL_SPAN", "DETAIL_ROW_SPAN",
                "GROUP_BAND_ELEMENT", "TABLE_PRINT_WHEN",
                "GROUP_BAND_PRINT_WHEN"), reasons(def));
    }

    @Test
    void migrationStampsAbsentByGateAndKeepsExplicit() {
        assertEquals("NATIVE",
                engineOf(ReportFlowLayout.migrate(
                        definition(null))));

        Map<String, Object> unsupported = definition(null);
        bands(unsupported).add(band("summary", "SUMMARY",
                List.of(element("m", "MATRIX", Map.of()))));
        Map<String, Object> migrated =
                ReportFlowLayout.migrate(unsupported);
        assertEquals("FLATTEN", engineOf(migrated));
        // Idempotent: the stamped fallback is explicit now.
        assertEquals("FLATTEN", engineOf(
                ReportFlowLayout.migrate(migrated)));

        // Explicit engines are never rewritten, supported or not.
        assertEquals("FLATTEN", engineOf(ReportFlowLayout.migrate(
                definition("FLATTEN"))));
        Map<String, Object> explicitNative = definition("NATIVE");
        bands(explicitNative).add(band("summary", "SUMMARY",
                List.of(element("m", "MATRIX", Map.of()))));
        assertEquals("NATIVE", engineOf(
                ReportFlowLayout.migrate(explicitNative)));
        Map<String, Object> explicitDynamic =
                definition("DYNAMICJASPER");
        bands(explicitDynamic).add(band("summary", "SUMMARY",
                List.of(element("m", "MATRIX", Map.of()))));
        assertEquals("DYNAMICJASPER", engineOf(
                ReportFlowLayout.migrate(explicitDynamic)));
    }

    @Test
    void validatorRefusesExplicitNativeOutsideGate() {
        ReportDefinitionValidator validator =
                new ReportDefinitionValidator();

        Map<String, Object> explicitNative = definition("NATIVE");
        bands(explicitNative).add(band("summary", "SUMMARY",
                List.of(element("m", "MATRIX", Map.of()))));
        var errors = validator.validate(explicitNative);
        assertTrue(errors.stream().anyMatch(e ->
                "REPORT_TABLE_ENGINE".equals(e.code())
                        && e.message().contains("MATRIX_BESIDE_TABLE")
                        && e.path().endsWith(".table.engine")),
                errors.toString());

        // Absent (migration's call), explicit FLATTEN and a
        // supported explicit NATIVE are not gate errors.
        for (String engine : new String[] {null, "FLATTEN"}) {
            Map<String, Object> def = definition(engine);
            bands(def).add(band("summary", "SUMMARY",
                    List.of(element("m", "MATRIX", Map.of()))));
            assertTrue(validator.validate(def).stream().noneMatch(
                    e -> "REPORT_TABLE_ENGINE".equals(e.code())),
                    String.valueOf(engine));
        }
        assertTrue(validator.validate(definition("NATIVE")).stream()
                .noneMatch(e -> "REPORT_TABLE_ENGINE"
                        .equals(e.code())));
    }
}
