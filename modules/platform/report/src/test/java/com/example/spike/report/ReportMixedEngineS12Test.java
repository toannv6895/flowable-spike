package com.example.spike.report;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportTableEngine;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S12 mixed engine: one deterministic lowering per report,
 * hardest table wins, every override/deprecation a finding.
 * Inventory of pre-S12 behaviour is in
 * docs/report-designer/ADR-mixed-engine-s12.md §1.
 */
class ReportMixedEngineS12Test {

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> table(String key,
                                             String engine) {
        Map<String, Object> table = new LinkedHashMap<>();
        if (engine != null) {
            table.put("engine", engine);
        }
        table.put("repeatHeader", true);
        table.put("columns", List.of(Map.of(
                "key", "amount", "label", "Số tiền",
                "width", mm(40),
                "expression", Map.of("kind", "FIELD",
                        "ref", "amount"))));
        return Map.of("key", key, "type", "TABLE",
                "x", mm(0), "y", mm(0), "width", mm(100),
                "height", mm(40), "table", table);
    }

    private static Map<String, Object> definition(
            List<Map<String, Object>> elements,
            boolean mergeRows) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "mixed_engine");
        def.put("name", "Trộn engine");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE",
                "sourceKey", "sales_invoice",
                "fields", List.of(
                        Map.of("key", "customer", "label", "Khách",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Số tiền",
                                "type", "MONEY"))));
        if (mergeRows) {
            def.put("groups", List.of(Map.of(
                    "key", "byCustomer", "field", "customer",
                    "displayMode", "MERGE_ROWS")));
        }
        def.put("bands", List.of(Map.of(
                "key", "detail", "type", "DETAIL",
                "height", mm(60), "elements", elements)));
        return def;
    }

    private static List<String> codes(
            ReportTableEngine.Resolution resolution) {
        return resolution.findings().stream()
                .map(ReportValidationError::code).toList();
    }

    @Test
    void absentEngineStampsNativeByDefault() {
        var resolution = ReportTableEngine.resolveReportEngine(
                definition(List.of(table("t1", null)), false));
        assertEquals(ReportTableEngine.NATIVE, resolution.engine());
        assertEquals(List.of(), codes(resolution));
    }

    @Test
    void mergeRowsForcesFlattenOverEveryExplicitEngine() {
        for (String engine : List.of("NATIVE", "DYNAMICJASPER")) {
            var resolution = ReportTableEngine.resolveReportEngine(
                    definition(List.of(table("t1", engine)), true));
            assertEquals(ReportTableEngine.FLATTEN,
                    resolution.engine(), engine);
            assertEquals(List.of("REPORT_ENGINE_MERGE_FLATTEN"),
                    codes(resolution), engine);
            assertEquals("$.bands[0].elements[0].table.engine",
                    resolution.findings().get(0).path());
        }
        var flatten = ReportTableEngine.resolveReportEngine(
                definition(List.of(table("t1", "FLATTEN")), true));
        assertEquals(ReportTableEngine.FLATTEN, flatten.engine());
        assertEquals(List.of(), codes(flatten),
                "already-flatten merge needs no finding");
        var absent = ReportTableEngine.resolveReportEngine(
                definition(List.of(table("t1", null)), true));
        assertEquals(ReportTableEngine.FLATTEN, absent.engine());
        assertEquals(List.of(), codes(absent));
    }

    @Test
    void dynamicJasperIsDeprecatedRenderOnly() {
        var resolution = ReportTableEngine.resolveReportEngine(
                definition(List.of(table("t1", "DYNAMICJASPER")),
                        false));
        assertEquals(ReportTableEngine.DYNAMICJASPER,
                resolution.engine(),
                "legacy DJ definition keeps its lowering");
        assertEquals(List.of("REPORT_ENGINE_DEPRECATED"),
                codes(resolution));
    }

    @Test
    void mixedWithDynamicJasperResolvesToDynamicJasper() {
        var resolution = ReportTableEngine.resolveReportEngine(
                definition(List.of(table("t1", "NATIVE"),
                        table("t2", "DYNAMICJASPER")), false));
        assertEquals(ReportTableEngine.DYNAMICJASPER,
                resolution.engine());
        assertEquals(List.of("REPORT_ENGINE_DEPRECATED",
                "REPORT_ENGINE_MIXED"), codes(resolution));
    }

    @Test
    void mixedNativeFlattenResolvesNativeInsideGate() {
        var resolution = ReportTableEngine.resolveReportEngine(
                definition(List.of(table("t1", "FLATTEN"),
                        table("t2", "NATIVE")), false));
        assertEquals(ReportTableEngine.NATIVE, resolution.engine());
        assertEquals(List.of("REPORT_ENGINE_MIXED"),
                codes(resolution));
    }

    @Test
    void uniformExplicitEngineStandsWithoutFinding() {
        for (String engine : List.of("NATIVE", "FLATTEN")) {
            var resolution = ReportTableEngine.resolveReportEngine(
                    definition(List.of(table("t1", engine),
                            table("t2", null)), false));
            assertEquals(ReportTableEngine.valueOf(engine),
                    resolution.engine(), engine);
            assertEquals(List.of(), codes(resolution),
                    "absent table follows explicit engine: "
                            + engine);
        }
    }

    @Test
    void noTableAndUnknownEngineDoNotThrow() {
        var empty = ReportTableEngine.resolveReportEngine(
                definition(List.of(), false));
        assertEquals(ReportTableEngine.NATIVE, empty.engine());
        assertEquals(List.of(), codes(empty));
        var unknown = ReportTableEngine.resolveReportEngine(
                definition(List.of(table("t1", "TURBO")), false));
        assertEquals(ReportTableEngine.NATIVE, unknown.engine(),
                "unknown engine is the validator's error, "
                        + "resolution treats it as absent");
    }

    @Test
    void validatorWarningsSurfaceFindingsWithoutBlocking() {
        ReportDefinitionValidator validator =
                new ReportDefinitionValidator();
        Map<String, Object> def = definition(
                List.of(table("t1", "DYNAMICJASPER")), false);
        List<ReportValidationError> warnings =
                validator.warnings(def);
        assertEquals(List.of("REPORT_ENGINE_DEPRECATED"),
                warnings.stream()
                        .map(ReportValidationError::code).toList());
        assertTrue(validator.validate(def).stream().noneMatch(
                        error -> error.code().equals(
                                "REPORT_ENGINE_DEPRECATED")),
                "deprecated finding must not block validation");
        assertEquals(List.of(), validator.warnings(null));
    }

    @Test
    void pairwiseEngineCombinationsAreDeterministic() {
        // Pairwise over explicit engines x merge on/off: the
        // resolved engine is a pure function of the inputs.
        List<String> engines = List.of(
                "FLATTEN", "NATIVE", "DYNAMICJASPER");
        int combinations = 0;
        for (String first : engines) {
            for (String second : engines) {
                for (boolean merge : List.of(false, true)) {
                    Map<String, Object> def = definition(
                            List.of(table("t1", first),
                                    table("t2", second)), merge);
                    var a = ReportTableEngine
                            .resolveReportEngine(def);
                    var b = ReportTableEngine
                            .resolveReportEngine(
                                    new LinkedHashMap<>(def));
                    assertEquals(a.engine(), b.engine());
                    assertEquals(codes(a), codes(b));
                    if (merge) {
                        assertEquals(ReportTableEngine.FLATTEN,
                                a.engine());
                    } else if (first.equals("DYNAMICJASPER")
                            || second.equals("DYNAMICJASPER")) {
                        assertEquals(
                                ReportTableEngine.DYNAMICJASPER,
                                a.engine());
                    }
                    combinations++;
                }
            }
        }
        assertEquals(18, combinations);
    }
}
