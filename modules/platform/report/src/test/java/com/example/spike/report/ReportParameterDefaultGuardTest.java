package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.ReportParameterPolicy;
import org.junit.jupiter.api.Test;

/**
 * Vòng 9 regression: the declared-default gate every report
 * save path runs (design-model registry content, app-package
 * import/deploy snapshots). A NUMBER parameter defaulting to
 * "abc-sai" persisted through POST /api/design/models in vòng 8
 * even though validate/draft/render refused it.
 */
class ReportParameterDefaultGuardTest {

    private static Map<String, Object> definition(Object parameters) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("key", "guardReport");
        if (parameters != null) {
            def.put("parameters", parameters);
        }
        return def;
    }

    private static Map<String, Object> param(String type,
                                             Object defaultValue) {
        Map<String, Object> param = new LinkedHashMap<>();
        param.put("key", "tham_so_1");
        param.put("label", "Tham số");
        param.put("type", type);
        param.put("required", false);
        if (defaultValue != null) {
            param.put("defaultValue", defaultValue);
        }
        return param;
    }

    private static List<ReportValidationError> errors(
            Object parameters) {
        return ReportParameterPolicy
                .declaredDefaultErrors(definition(parameters));
    }

    private static void assertRefused(Object parameters) {
        List<ReportValidationError> errors = errors(parameters);
        assertFalse(errors.isEmpty(), "expected refusal");
        assertTrue(errors.stream().allMatch(e ->
                "REPORT_PARAMETER_DEFAULT".equals(e.code())));
        assertTrue(errors.stream().noneMatch(e ->
                e.message().contains("abc-sai")));
    }

    private static void assertAllowed(Object parameters) {
        assertEquals(List.of(), errors(parameters));
    }

    @Test
    void mistypedDefaultsRefusePerDeclaredType() {
        assertRefused(List.of(param("NUMBER", "abc-sai")));
        assertRefused(List.of(param("NUMBER", true)));
        assertRefused(List.of(param("NUMBER", "")));
        assertRefused(List.of(param("DATE", "2026-02-31")));
        assertRefused(List.of(param("DATETIME", "2026-12-01T25:00")));
        assertRefused(List.of(param("BOOLEAN", "yes")));
        assertRefused(List.of(param("RECORD_REF", "abc-sai")));
        assertRefused(List.of(param("IMAGE_REF",
                "https://example.invalid/logo.png")));
        assertRefused(List.of(param("STRING",
                Map.of("nested", "abc-sai"))));
        assertRefused(List.of(param("NUMBER", List.of(1, 2))));
    }

    @Test
    void enumDefaultMustComeFromDeclaredOptions() {
        Map<String, Object> param = param("ENUM", "abc-sai");
        param.put("options", List.of(
                Map.of("value", "open", "label", "Mở"),
                Map.of("value", "closed", "label", "Đóng")));
        assertRefused(List.of(param));
        param.put("defaultValue", "open");
        assertAllowed(List.of(param));
        param.put("defaultValue", "");
        assertAllowed(List.of(param));
        // No options declared: a non-empty default cannot be
        // proven to be an allowed value.
        assertRefused(List.of(param("ENUM", "open")));
    }

    @Test
    void wellTypedAndAbsentDefaultsPass() {
        assertAllowed(null);
        assertAllowed(List.of());
        assertAllowed(List.of(param("NUMBER", null)));
        assertAllowed(List.of(param("NUMBER", "12.5")));
        assertAllowed(List.of(param("NUMBER", 12.5)));
        assertAllowed(List.of(param("DATE", "2026-12-01")));
        assertAllowed(List.of(param("DATETIME",
                "2026-12-01T08:30")));
        assertAllowed(List.of(param("BOOLEAN", true)));
        assertAllowed(List.of(param("BOOLEAN", "false")));
        assertAllowed(List.of(param("STRING", "abc-sai")));
        assertAllowed(List.of(param("RECORD_REF",
                "123e4567-e89b-12d3-a456-426614174000")));
    }

    @Test
    void malformedParameterShapeFailsClosed() {
        assertRefused("abc-sai");
        assertRefused(Map.of("key", "tham_so_1"));
        assertRefused(List.of("abc-sai"));
        assertRefused(List.of(param("NOPE", "abc-sai")));
        assertTrue(ReportParameterPolicy
                .declaredDefaultErrors(null).stream()
                .allMatch(e -> "REPORT_PARAMETER_DEFAULT"
                        .equals(e.code())));
    }

    @Test
    void errorPathNamesOnlyWellFormedParameterKey() {
        List<ReportValidationError> errors =
                errors(List.of(param("NUMBER", "abc-sai")));
        assertEquals("$.parameters.tham_so_1",
                errors.get(0).path());
        Map<String, Object> ugly = param("NUMBER", "abc-sai");
        ugly.put("key", "x\"><script>abc-sai");
        errors = errors(List.of(ugly));
        assertEquals("$.parameters", errors.get(0).path());
        assertFalse(errors.get(0).message().contains("abc-sai"));
    }
}
