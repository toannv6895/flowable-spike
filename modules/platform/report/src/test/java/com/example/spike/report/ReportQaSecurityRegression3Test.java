package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.domain.ReportDefinitionValidator;

/**
 * QA security regression 2026-12-25 (lat 3): validator geometry/
 * style/element-count parity voi schema, hyperlink port.
 */
class ReportQaSecurityRegression3Test {

    @SuppressWarnings("unchecked")
    private Map<String, Object> mutableDefinition() {
        Map<String, Object> definition = new LinkedHashMap<>(
                ReportTestSupport.definition());
        List<Map<String, Object>> bands = new ArrayList<>();
        for (Map<String, Object> band : (List<Map<String, Object>>)
                (List<?>) definition.get("bands")) {
            Map<String, Object> copy = new LinkedHashMap<>(band);
            List<Map<String, Object>> elements = new ArrayList<>();
            for (Map<String, Object> element :
                    (List<Map<String, Object>>) (List<?>)
                            band.get("elements")) {
                elements.add(new LinkedHashMap<>(element));
            }
            copy.put("elements", elements);
            bands.add(copy);
        }
        definition.put("bands", bands);
        return definition;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> bands(
            Map<String, Object> definition) {
        return (List<Map<String, Object>>) (List<?>)
                definition.get("bands");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> elements(
            Map<String, Object> band) {
        return (List<Map<String, Object>>) (List<?>)
                band.get("elements");
    }

    private boolean hasCode(Map<String, Object> definition,
                            String code) {
        return new ReportDefinitionValidator().validate(definition)
                .stream().anyMatch(error -> code.equals(error.code()));
    }

    @Test
    void hugeGeometryStyleAndColourRejected() {
        var definition = mutableDefinition();
        var element = elements(bands(definition).get(1)).get(0);
        element.put("y", Map.of("value", 1_000_000_000, "unit", "mm"));
        element.put("height",
                Map.of("value", 1_000_000_000, "unit", "mm"));
        definition.put("styles", List.of(Map.of("key", "big",
                "fontSizePt", 1_000_000, "color", "not-a-color")));
        element.put("styleKey", "big");
        assertTrue(hasCode(definition, "REPORT_ELEMENT_SIZE"));
        assertTrue(hasCode(definition, "REPORT_STYLE_FONT"));
        assertTrue(hasCode(definition, "REPORT_STYLE_COLOR"));
    }

    @Test
    void elementCountCapped() {
        var definition = mutableDefinition();
        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 0; i < 1_100; i++) {
            many.add(Map.of("key", "e" + i, "type", "TEXT",
                    "text", "x",
                    "x", Map.of("value", 0, "unit", "mm"),
                    "y", Map.of("value", 0, "unit", "mm"),
                    "width", Map.of("value", 10, "unit", "mm"),
                    "height", Map.of("value", 5, "unit", "mm")));
        }
        bands(definition).get(0).put("elements", many);
        assertTrue(hasCode(definition, "REPORT_ELEMENT_LIMIT"));
    }

    @Test
    void hyperlinkPortBounded() {
        var definition = mutableDefinition();
        var element = elements(bands(definition).get(0)).get(0);
        element.put("type", "HYPERLINK");
        element.put("text", "link");
        element.put("hyperlink",
                Map.of("url", "https://good.example:99999/"));
        assertTrue(hasCode(definition, "REPORT_HYPERLINK_URL"));
    }
}
