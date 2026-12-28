package com.example.spike.report;

import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportDefinitionValidator;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Slice C (2026-12-26): schema fields the FE designer could not
 * author — permissions/style fontFamily/variable increment/
 * band keep-with/dataset detail+filters/parameter options.
 * Validator must fail closed on every malformed shape the new
 * editors can produce, and the compiler must honour fontFamily.
 */
class ReportSchemaFieldsFeTest {

    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> field(String key, String type) {
        return Map.of("key", key, "label", key, "type", type);
    }

    private static Map<String, Object> base() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "invoice");
        def.put("name", "Hoá đơn");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", new LinkedHashMap<>(Map.of(
                "sourceType", "RECORD_TYPE",
                "sourceKey", "sales_invoice",
                "maxRows", 10000,
                "fields", List.of(field("customer", "STRING"),
                        field("amount", "MONEY")))));
        def.put("bands", List.of(
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(8), "elements", List.of(
                                Map.of("key", "cust", "type", "FIELD",
                                        "x", mm(0), "y", mm(0),
                                        "width", mm(80), "height", mm(8),
                                        "expression", Map.of(
                                                "kind", "FIELD",
                                                "ref", "customer"))))));
        return def;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataset(
            Map<String, Object> def) {
        return (Map<String, Object>) def.get("dataset");
    }

    private List<String> codes(Map<String, Object> def) {
        return validator.validate(def).stream()
                .map(error -> error.code()).toList();
    }

    @Test
    void permissionsShapeFailsClosed() {
        Map<String, Object> def = base();
        def.put("permissions", Map.of(
                "viewGroups", List.of("ke-toan"),
                "exportGroups", List.of("quan-ly")));
        assertFalse(codes(def).contains("REPORT_PERMISSIONS"));

        def.put("permissions", Map.of(
                "adminGroups", List.of("ke-toan")));
        assertTrue(codes(def).contains("REPORT_PERMISSIONS"));

        def.put("permissions", Map.of(
                "viewGroups", List.of("ke-toan", "ke-toan")));
        assertTrue(codes(def).contains("REPORT_PERMISSIONS"));

        def.put("permissions", Map.of("viewGroups", List.of(" ")));
        assertTrue(codes(def).contains("REPORT_PERMISSIONS"));

        def.put("permissions", "ke-toan");
        assertTrue(codes(def).contains("REPORT_PERMISSIONS"));
    }

    @Test
    void styleFontFamilyAllowlistAndCompilerHonoursIt()
            throws Exception {
        Map<String, Object> def = base();
        def.put("styles", List.of(Map.of(
                "key", "s1", "fontFamily", "Comic Sans MS")));
        assertTrue(codes(def)
                .contains("REPORT_STYLE_FONT_FAMILY"));

        def.put("styles", List.of(Map.of(
                "key", "s1", "fontFamily", "DejaVu Sans",
                "align", "JUSTIFY")));
        assertFalse(codes(def)
                .contains("REPORT_STYLE_FONT_FAMILY"));
        assertFalse(codes(def).contains("REPORT_STYLE_ALIGN"));

        def.put("styles", List.of(Map.of(
                "key", "s1", "align", "DIAGONAL")));
        assertTrue(codes(def).contains("REPORT_STYLE_ALIGN"));

        // Compiler: authored family reaches the Jasper style;
        // S16: Noto Emoji (0/57 VI glyphs) lowers to the
        // VI-complete default set, never as a bare family.
        def.put("styles", List.of(Map.of(
                "key", "s1", "fontFamily", "Noto Emoji")));
        var design = new JasperDesignCompiler().compile(def);
        assertEquals("Report Sans",
                design.getStylesMap().get("s1").getFontName());
    }

    @Test
    void variableScopesFailClosed() {
        Map<String, Object> def = base();
        def.put("variables", List.of(Map.of(
                "key", "total", "calculation", "MEDIAN",
                "resetScope", "REPORT", "evaluationTime", "REPORT",
                "expression", Map.of("kind", "FIELD",
                        "ref", "amount"))));
        assertTrue(codes(def).contains("REPORT_VARIABLE_SCOPE"));

        def.put("variables", List.of(Map.of(
                "key", "total", "calculation", "SUM",
                "resetScope", "REPORT",
                "incrementScope", "GROUP",
                "evaluationTime", "REPORT",
                "expression", Map.of("kind", "FIELD",
                        "ref", "amount"))));
        // Increment by group without a group is refused.
        assertTrue(codes(def).contains("REPORT_VARIABLE_GROUP"));

        def.put("variables", List.of(Map.of(
                "key", "total", "calculation", "SUM",
                "resetScope", "PAGE",
                "incrementScope", "PAGE",
                "evaluationTime", "PAGE",
                "expression", Map.of("kind", "FIELD",
                        "ref", "amount"))));
        assertFalse(codes(def).contains("REPORT_VARIABLE_SCOPE"));
        assertFalse(codes(def).contains("REPORT_VARIABLE_GROUP"));
    }

    @Test
    void parameterOptionsFailClosed() {
        Map<String, Object> def = base();
        Map<String, Object> param = new LinkedHashMap<>(Map.of(
                "key", "status", "label", "Trạng thái",
                "type", "ENUM", "required", true));
        def.put("parameters", List.of(param));
        assertTrue(codes(def)
                .contains("REPORT_PARAMETER_OPTIONS"));

        param.put("options", List.of(
                Map.of("value", "open", "label", "Mở"),
                Map.of("value", "open", "label", "Mở 2")));
        assertTrue(codes(def)
                .contains("REPORT_PARAMETER_OPTIONS"));

        param.put("options", List.of(
                Map.of("value", "open", "label", "Mở")));
        param.put("defaultValue", "closed");
        assertTrue(codes(def)
                .contains("REPORT_PARAMETER_OPTIONS"));

        param.put("defaultValue", "open");
        param.put("sensitive", true);
        param.put("filter", Map.of(
                "field", "customer", "op", "CONTAINS"));
        assertFalse(codes(def)
                .contains("REPORT_PARAMETER_OPTIONS"));
        assertFalse(codes(def)
                .contains("REPORT_PARAMETER_FILTER"));
    }

    @Test
    void datasetDetailAndFiltersFailClosed() {
        Map<String, Object> def = base();
        dataset(def).put("detail", Map.of(
                "childField", "lines",
                "fields", List.of(field("item", "STRING"))));
        assertFalse(codes(def).contains("REPORT_DETAIL"));

        dataset(def).put("detail", Map.of(
                "childField", "9bad",
                "fields", List.of(field("item", "STRING"))));
        assertTrue(codes(def).contains("REPORT_DETAIL"));
        dataset(def).remove("detail");

        def.put("parameters", List.of(Map.of(
                "key", "cust", "label", "Khách",
                "type", "STRING", "required", false)));
        dataset(def).put("filters", List.of(Map.of(
                "field", "customer", "operator", "EQ",
                "parameter", "missing")));
        assertTrue(codes(def).contains("REPORT_DATASET_FILTER"));

        dataset(def).put("filters", List.of(Map.of(
                "field", "customer", "operator", "REGEX",
                "parameter", "cust")));
        assertTrue(codes(def).contains("REPORT_DATASET_FILTER"));

        dataset(def).put("filters", List.of(Map.of(
                "field", "customer", "operator", "CONTAINS",
                "parameter", "cust")));
        assertFalse(codes(def).contains("REPORT_DATASET_FILTER"));
    }

    @Test
    void bandKeepWithRoundTripsThroughValidator() {
        Map<String, Object> def = base();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bands =
                (List<Map<String, Object>>) def.get("bands");
        Map<String, Object> detail = new LinkedHashMap<>(bands.get(0));
        detail.put("keepWithNext", false);
        detail.put("keepWithPrevious", true);
        def.put("bands", List.of(detail));
        assertTrue(validator.validate(def).isEmpty(),
                () -> validator.validate(def).toString());
    }
}
