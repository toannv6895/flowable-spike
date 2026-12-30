package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportDatasetResolver;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportLiteralOnly;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T1 seeded regression: a one-drag blank table (no source,
 * literal placeholder columns) saves/publishes/exports as
 * static content, binding a FIELD brings the dataset gate
 * back, and the F3 row min-height limit is one shared
 * 3-40mm bound (schema + panel + validator).
 */
class ReportBlankTableT1Test {

    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> column(
            String key, String label, Map<String, Object> expr) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(62));
        column.put("align", "LEFT");
        column.put("expression", expr);
        column.put("cell", Map.of("fontSizePt", 9));
        column.put("headerCell", Map.of("fontSizePt", 9));
        column.put("footerCell", Map.of("fontSizePt", 9));
        return column;
    }

    /** Designer buildBlankTableElement shape, A4 12mm margins. */
    private static Map<String, Object> blankDefinition() {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("engine", "NATIVE");
        table.put("widthMode", "CONTENT");
        table.put("headerMode", "REPEAT");
        table.put("style", Map.of("borderPreset", "GRID",
                "zebra", false, "footerSpacingMm", 0));
        table.put("rowNumber", Map.of("enabled", false,
                "scope", "REPORT", "label", "STT", "widthMm", 12));
        table.put("columns", List.of(
                column("col1", "Cột 1",
                        Map.of("kind", "LITERAL", "value", "")),
                column("col2", "Cột 2",
                        Map.of("kind", "LITERAL", "value", "")),
                column("col3", "Cột 3",
                        Map.of("kind", "LITERAL", "value", ""))));
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", "table1");
        element.put("type", "TABLE");
        element.put("x", mm(0));
        element.put("y", mm(0));
        element.put("width", mm(186));
        element.put("height", mm(30));
        element.put("table", table);

        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "t1blank");
        def.put("name", "Bảng trống");
        def.put("locale", "vi-VN");
        def.put("layout", Map.of("version", 2, "mode", "FLOW"));
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "", "maxRows", 10000,
                "fields", List.of()));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(18), "elements", List.of()),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(30),
                        "elements", List.of(element)),
                Map.of("key", "summary", "type", "SUMMARY",
                        "height", mm(12), "elements", List.of())));
        return def;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> tableOf(
            Map<String, Object> def) {
        var bands = (List<Map<String, Object>>) def.get("bands");
        var elements = (List<Map<String, Object>>)
                bands.get(1).get("elements");
        return (Map<String, Object>) elements.get(0).get("table");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> elementOf(
            Map<String, Object> def) {
        var bands = (List<Map<String, Object>>) def.get("bands");
        var elements = (List<Map<String, Object>>)
                bands.get(1).get("elements");
        return elements.get(0);
    }

    @Test
    void blankTableIsLiteralOnlyAndValidatesWithoutSource() {
        Map<String, Object> def = blankDefinition();
        assertTrue(ReportLiteralOnly.isBlankTable(elementOf(def)));
        assertTrue(ReportLiteralOnly.isLiteralOnly(def));
        var errors = validator.validate(def);
        assertTrue(errors.isEmpty(),
                () -> "blank table must save/publish: " + errors);
    }

    @Test
    void blankTableExportsPdfWithoutSource() throws Exception {
        Map<String, Object> def = blankDefinition();
        var resolver = new ReportDatasetResolver(null, null);
        var resolved = resolver.resolve(null, def, Map.of(),
                com.example.spike.recordstore.api.Operation.EXPORT,
                100, false);
        // Detail content prints once (synthetic row), no store
        // or EXPORT grant is consulted for static content.
        assertEquals(1, resolved.rows().size());
        resolver.authorizeExport(null, def);
        byte[] pdf = new JasperReportRenderer().render(
                def, resolved.rows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        assertTrue(pdf.length > 1000,
                "blank table PDF bytes=" + pdf.length);
        assertEquals("%PDF", new String(pdf, 0, 4,
                StandardCharsets.US_ASCII));
    }

    @Test
    @SuppressWarnings("unchecked")
    void bindingFieldColumnBringsDatasetGateBack() {
        Map<String, Object> def = blankDefinition();
        var columns = new ArrayList<>(
                (List<Map<String, Object>>)
                        tableOf(def).get("columns"));
        Map<String, Object> bound =
                new LinkedHashMap<>(columns.get(0));
        bound.put("expression",
                Map.of("kind", "FIELD", "ref", "luong"));
        columns.set(0, bound);
        tableOf(def).put("columns", columns);
        assertFalse(ReportLiteralOnly.isBlankTable(elementOf(def)));
        assertFalse(ReportLiteralOnly.isLiteralOnly(def));
        var codes = validator.validate(def).stream()
                .map(e -> e.code()).toList();
        assertTrue(codes.contains("REPORT_DATASET_SOURCE_KEY"),
                () -> "source gate must return: " + codes);
        assertTrue(codes.contains("REPORT_DATASET_FIELDS"),
                () -> "fields gate must return: " + codes);
    }

    @Test
    void ownDatasetSourceBreaksBlank() {
        Map<String, Object> def = blankDefinition();
        tableOf(def).put("dataset", Map.of(
                "sourceType", "RECORD_TYPE",
                "sourceKey", "t1_luong", "maxRows", 10000,
                "fields", List.of(Map.of("key", "luong",
                        "label", "Lương", "type", "MONEY"))));
        assertFalse(ReportLiteralOnly.isBlankTable(elementOf(def)));
        assertFalse(ReportLiteralOnly.isLiteralOnly(def));
    }

    @Test
    void rowMinHeightSharedBoundAllRoles() {
        assertEquals(3,
                ReportDefinitionValidator
                        .TABLE_ROW_MIN_HEIGHT_MIN_MM);
        assertEquals(40,
                ReportDefinitionValidator
                        .TABLE_ROW_MIN_HEIGHT_MAX_MM);
        for (String role : List.of("detail", "header",
                "groupHeader", "groupFooter", "footer")) {
            for (double value : List.of(3.0, 40.0)) {
                Map<String, Object> def = blankDefinition();
                tableOf(def).put("rows", Map.of(role,
                        Map.of("minHeightMm", value)));
                var minHeightErrors = validator.validate(def)
                        .stream()
                        .filter(e -> e.path().contains("minHeightMm"))
                        .toList();
                assertTrue(minHeightErrors.isEmpty(),
                        () -> role + "=" + value
                                + " must pass: " + minHeightErrors);
            }
            // F3: 41-60 was authorable in the panel, then
            // save-rejected; the shared cap refuses it at the
            // same bound the panel now shows.
            for (double value : List.of(2.0, 41.0, 60.0)) {
                Map<String, Object> def = blankDefinition();
                tableOf(def).put("rows", Map.of(role,
                        Map.of("minHeightMm", value)));
                var minHeightErrors = validator.validate(def)
                        .stream()
                        .filter(e -> e.path().contains("minHeightMm"))
                        .toList();
                assertFalse(minHeightErrors.isEmpty(),
                        () -> role + "=" + value
                                + " must be refused");
            }
        }
    }
}
