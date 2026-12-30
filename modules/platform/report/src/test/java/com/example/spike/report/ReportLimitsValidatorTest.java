package com.example.spike.report;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportLimits;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Schema-only caps the semantic validator used to miss
 * (Robert-1d, ledger A3/A18): chart axis titles and the gauge
 * label are now refused by the validator itself at the same
 * ReportLimits boundary the schema declares, so save/render/
 * export agree even where shape validation is not the gate.
 */
class ReportLimitsValidatorTest {

    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> definition(
            Map<String, Object> element) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "caps");
        def.put("name", "Caps");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE",
                "sourceKey", "sales_invoice_line",
                "maxRows", 1000,
                "fields", List.of(
                        Map.of("key", "itemName", "label", "Hàng",
                                "type", "STRING"),
                        Map.of("key", "quantity", "label", "SL",
                                "type", "NUMBER"))));
        def.put("bands", List.of(Map.of(
                "key", "detail", "type", "DETAIL",
                "height", mm(60), "elements", List.of(element))));
        return def;
    }

    private static Map<String, Object> element(
            String key, String type, Map<String, Object> extra) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", type);
        element.put("x", mm(0));
        element.put("y", mm(0));
        element.put("width", mm(100));
        element.put("height", mm(40));
        element.putAll(extra);
        return element;
    }

    private List<String> codes(Map<String, Object> def) {
        return validator.validate(def).stream()
                .map(ReportValidationError::code).toList();
    }

    private Map<String, Object> chart(String axisTitle) {
        return definition(element("chart", "CHART", Map.of(
                "chart", Map.of(
                        "chartType", "COLUMN",
                        "categoryExpression", Map.of(
                                "kind", "FIELD", "ref", "itemName"),
                        "valueExpression", Map.of(
                                "kind", "FIELD", "ref", "quantity"),
                        "categoryAxisTitle", axisTitle,
                        "valueAxisTitle", axisTitle))));
    }

    @Test
    void chartAxisTitleCapEnforcedByValidator() {
        String atCap = "x".repeat(
                ReportLimits.MAX_CHART_AXIS_TITLE_CHARS);
        assertFalse(codes(chart(atCap))
                        .contains("REPORT_CHART_PROPS"),
                "axis title at cap must pass: "
                        + validator.validate(chart(atCap)));
        String overCap = "x".repeat(
                ReportLimits.MAX_CHART_AXIS_TITLE_CHARS + 1);
        assertTrue(codes(chart(overCap))
                .contains("REPORT_CHART_PROPS"));
    }

    @Test
    void gaugeLabelCapEnforcedByValidator() {
        String atCap = "x".repeat(
                ReportLimits.MAX_GAUGE_LABEL_CHARS);
        Map<String, Object> ok = definition(element("gauge",
                "GAUGE", Map.of(
                        "expression", Map.of("kind", "FIELD",
                                "ref", "quantity"),
                        "gauge", Map.of("min", 0, "max", 100,
                                "label", atCap))));
        assertFalse(codes(ok).contains("REPORT_GAUGE_PROPS"),
                "gauge label at cap must pass: "
                        + validator.validate(ok));
        Map<String, Object> over = definition(element("gauge",
                "GAUGE", Map.of(
                        "expression", Map.of("kind", "FIELD",
                                "ref", "quantity"),
                        "gauge", Map.of("min", 0, "max", 100,
                                "label", atCap + "x"))));
        assertTrue(codes(over).contains("REPORT_GAUGE_PROPS"));
    }
}
