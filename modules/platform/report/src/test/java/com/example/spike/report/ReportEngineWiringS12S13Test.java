package com.example.spike.report;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportFlowLayout;
import com.example.spike.report.domain.ReportSchemaShapeValidator;
import com.example.spike.report.domain.ReportTableEngine;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S12/S13 wiring: the resolved one-lowering decision reaches
 * the compiler/renderer/JRXML through
 * {@link ReportTableEngine#loweredDefinition}, migration stamps
 * absent engines by that resolution, and shape validation runs
 * inside {@code validate()} before semantic checks on the same
 * path save/render/export/import share.
 */
class ReportEngineWiringS12S13Test {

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
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", "TABLE");
        element.put("x", mm(0));
        element.put("y", mm(0));
        element.put("width", mm(100));
        element.put("height", mm(40));
        element.put("table", table);
        return element;
    }

    private static Map<String, Object> definition(
            List<Map<String, Object>> elements,
            boolean mergeRows) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "wiring_engine");
        def.put("name", "Wiring engine");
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

    @SuppressWarnings("unchecked")
    private static List<Object> engines(
            Map<String, Object> definition) {
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> band : (List<Map<String, Object>>)
                definition.get("bands")) {
            for (Map<String, Object> element
                    : (List<Map<String, Object>>)
                    band.get("elements")) {
                if ("TABLE".equals(element.get("type"))) {
                    out.add(((Map<String, Object>)
                            element.get("table")).get("engine"));
                }
            }
        }
        return out;
    }

    @Test
    void loweredDefinitionStampsOneEnginePairwise() {
        List<String> engines = List.of(
                "FLATTEN", "NATIVE", "DYNAMICJASPER");
        int combinations = 0;
        for (String first : engines) {
            for (String second : engines) {
                for (boolean merge : List.of(false, true)) {
                    Map<String, Object> def = definition(
                            List.of(table("t1", first),
                                    table("t2", second)), merge);
                    String winner = ReportTableEngine
                            .resolveReportEngine(def).engine()
                            .name();
                    Map<String, Object> lowered =
                            ReportTableEngine
                                    .loweredDefinition(def);
                    assertEquals(List.of(winner, winner),
                            engines(lowered),
                            first + "+" + second
                                    + " merge=" + merge);
                    assertEquals(List.of(first, second),
                            engines(def),
                            "authored definition untouched");
                    combinations++;
                }
            }
        }
        assertEquals(18, combinations);
    }

    @Test
    void loweredDefinitionIdentityWhenAlreadyUniform() {
        Map<String, Object> def = definition(
                List.of(table("t1", "NATIVE"),
                        table("t2", null)), false);
        assertSame(def,
                ReportTableEngine.loweredDefinition(def),
                "absent counts as NATIVE, no copy needed");
        Map<String, Object> flattenAbsent = definition(
                List.of(table("t1", "FLATTEN"),
                        table("t2", null)), false);
        assertEquals(List.of("FLATTEN", "FLATTEN"),
                engines(ReportTableEngine
                        .loweredDefinition(flattenAbsent)),
                "absent table must not lower native beside "
                        + "an explicit FLATTEN table");
    }

    @Test
    void mergeRowsDynamicJasperLowersFlattenWithFinding() {
        Map<String, Object> def = definition(
                List.of(table("t1", "DYNAMICJASPER")), true);
        assertEquals(List.of("FLATTEN"),
                engines(ReportTableEngine
                        .loweredDefinition(def)),
                "MERGE+DJ never takes the DynamicJasper "
                        + "lowering");
        List<String> warnings = new ReportDefinitionValidator()
                .warnings(def).stream()
                .map(ReportValidationError::code).toList();
        assertEquals(List.of("REPORT_ENGINE_MERGE_FLATTEN"),
                warnings);
    }

    @Test
    void migrationStampsAbsentByResolution() {
        // Explicit FLATTEN + absent: absent stamps FLATTEN,
        // not the capability-default NATIVE that manufactured
        // a mixed report.
        assertEquals(List.of("FLATTEN", "FLATTEN"), engines(
                ReportFlowLayout.migrate(definition(
                        List.of(table("t1", "FLATTEN"),
                                table("t2", null)), false))));
        // Mixed NATIVE/FLATTEN inside the gate + absent:
        // absent stamps the NATIVE winner.
        assertEquals(
                List.of("FLATTEN", "NATIVE", "NATIVE"), engines(
                        ReportFlowLayout.migrate(definition(
                                List.of(table("t1", "FLATTEN"),
                                        table("t2", "NATIVE"),
                                        table("t3", null)),
                                false))));
        // Legacy DYNAMICJASPER + absent: absent stays absent
        // (never conscripted into the deprecated engine),
        // authored DJ kept.
        List<Object> dj = engines(ReportFlowLayout.migrate(
                definition(List.of(
                        table("t1", "DYNAMICJASPER"),
                        table("t2", null)), false)));
        assertEquals("DYNAMICJASPER", dj.get(0));
        assertEquals(null, dj.get(1));
        // MERGE_ROWS + DJ + absent: DJ kept with its finding,
        // absent stamps FLATTEN.
        List<Object> mergeDj = engines(
                ReportFlowLayout.migrate(definition(
                        List.of(table("t1", "DYNAMICJASPER"),
                                table("t2", null)), true)));
        assertEquals("DYNAMICJASPER", mergeDj.get(0));
        assertEquals("FLATTEN", mergeDj.get(1));
    }

    @Test
    void migrationIsIdempotentForEngineStamps() {
        for (boolean merge : List.of(false, true)) {
            Map<String, Object> once = ReportFlowLayout.migrate(
                    definition(List.of(
                            table("t1", "DYNAMICJASPER"),
                            table("t2", null),
                            table("t3", "FLATTEN")), merge));
            Map<String, Object> twice =
                    ReportFlowLayout.migrate(once);
            assertEquals(engines(once), engines(twice),
                    "merge=" + merge);
        }
    }

    @Test
    void shapeValidationRunsInsideValidateFirst() {
        ReportDefinitionValidator validator =
                new ReportDefinitionValidator();
        Map<String, Object> def = definition(
                List.of(table("t1", "NATIVE")), false);
        def.put("groupz", List.of());
        List<ReportValidationError> errors =
                validator.validate(def);
        assertEquals("REPORT_SCHEMA_SHAPE",
                errors.get(0).code(),
                "shape diagnostics lead, before semantic: "
                        + errors);
        assertTrue(errors.stream().anyMatch(error -> error
                        .path().equals("$.groupz")),
                "shape error carries the JSON path: " + errors);

        Map<String, Object> wrongType = definition(
                List.of(table("t1", "NATIVE")), false);
        wrongType.put("bands", "detail");
        assertTrue(validator.validate(wrongType).stream()
                        .anyMatch(error -> error.code().equals(
                                        "REPORT_SCHEMA_SHAPE")
                                && error.path().equals("$.bands")),
                "wrong-typed bands is a shape error, not a "
                        + "semantic crash");

        Map<String, Object> missing = definition(
                List.of(table("t1", "NATIVE")), false);
        missing.remove("name");
        assertTrue(validator.validate(missing).stream()
                        .anyMatch(error -> error.code().equals(
                                        "REPORT_SCHEMA_SHAPE")
                                && error.path().equals("$.name")),
                "missing required name is a shape error");
    }

    @Test
    void validDefinitionHasNoShapeError() {
        ReportDefinitionValidator validator =
                new ReportDefinitionValidator();
        Map<String, Object> def = ReportFlowLayout.migrate(
                definition(List.of(table("t1", null)), false));
        assertTrue(validator.validate(def).stream().noneMatch(
                        error -> error.code().equals(
                                "REPORT_SCHEMA_SHAPE")),
                "migrated valid definition stays valid: "
                        + validator.validate(def));
        // Server-stamped members are part of the schema.
        def.put("version", 3);
        def.put("status", "published");
        def.put("contentHash", "sha256:" + "0".repeat(64));
        assertTrue(validator.validate(def).stream().noneMatch(
                        error -> error.code().equals(
                                "REPORT_SCHEMA_SHAPE")),
                "stamped stored definition stays valid");
    }

    @Test
    void canonicalExamplesStayShapeCleanThroughValidate()
            throws Exception {
        Path examples = repoFile("contracts/report/examples");
        ReportDefinitionValidator validator =
                new ReportDefinitionValidator();
        int count = 0;
        try (Stream<Path> files = Files.list(examples)) {
            for (Path file : files
                    .filter(path -> path.toString()
                            .endsWith(".report.json"))
                    .sorted().toList()) {
                @SuppressWarnings("unchecked")
                Map<String, Object> def =
                        new tools.jackson.databind.ObjectMapper()
                                .readValue(file.toFile(), Map.class);
                Map<String, Object> migrated =
                        ReportFlowLayout.migrate(def);
                List<ReportValidationError> shape = validator
                        .validate(migrated).stream()
                        .filter(error -> error.code().equals(
                                "REPORT_SCHEMA_SHAPE"))
                        .toList();
                assertEquals(List.of(), shape,
                        file.getFileName()
                                + " must not break on shape");
                count++;
            }
        }
        assertEquals(6, count);
    }

    @Test
    void classpathSchemaEqualsContractsSchema()
            throws Exception {
        @SuppressWarnings("unchecked")
        Map<String, Object> contracts =
                new tools.jackson.databind.ObjectMapper()
                        .readValue(repoFile(
                                "contracts/report/"
                                        + "report-definition"
                                        + ".schema.json").toFile(),
                                Map.class);
        assertEquals(contracts,
                ReportSchemaShapeValidator.canonicalSchema(),
                "resource copy must not drift from contracts/");
    }

    private static Path repoFile(String relative) {
        Path dir = Path.of("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++) {
            Path candidate = dir.resolve(relative);
            if (Files.exists(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        throw new AssertionError("not reachable: " + relative);
    }
}
