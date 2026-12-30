package com.example.spike.report;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportLimits;
import com.example.spike.report.domain.ReportParameterPolicy;
import com.example.spike.report.domain.ReportSchemaShapeValidator;
import com.example.spike.report.domain.ReportTableEngine;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S13 schema-drift contract: canonical JSON Schema
 * (contracts/report) ↔ FE reportTypes.ts ↔ Java validator enums.
 * Any one-sided enum/required/default change must turn this red;
 * seeded-drift tests prove the detector itself fires. Also pins
 * the S13c shape checker: examples validate clean, malformed
 * shapes are rejected with REPORT_SCHEMA_SHAPE + path, and every
 * keyword the schema uses is inside the checker's supported set.
 */
class ReportSchemaContractS13Test {

    // ---------- file access ----------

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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> schema() throws Exception {
        return new tools.jackson.databind.ObjectMapper().readValue(
                repoFile("contracts/report/"
                        + "report-definition.schema.json").toFile(),
                Map.class);
    }

    private static String feTypes() throws Exception {
        return Files.readString(repoFile(
                "frontend/src/reportdesigner/reportTypes.ts"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map
                ? (Map<String, Object>) value : Map.of();
    }

    private static Map<String, Object> defNode(
            Map<String, Object> schema, String def, String... path) {
        Map<String, Object> node = map(map(schema.get("$defs"))
                .get(def));
        for (String key : path) {
            node = map(node.get(key));
        }
        return node;
    }

    private static Set<String> schemaEnum(
            Map<String, Object> schema, String def, String property) {
        Object values = defNode(schema, def, "properties", property)
                .get("enum");
        Set<String> out = new LinkedHashSet<>();
        if (values instanceof List<?> list) {
            list.forEach(value -> out.add(String.valueOf(value)));
        }
        return out;
    }

    /** String-literal union of a named FE type alias. */
    private static Set<String> feUnion(String fe, String typeName) {
        Matcher matcher = Pattern.compile(
                "export type " + typeName + " =([^;]+);",
                Pattern.DOTALL).matcher(fe);
        assertTrue(matcher.find(), "FE type missing: " + typeName);
        return quoted(matcher.group(1));
    }

    /** String literals of the first `field:` declaration inside a
     *  named FE object type (inline unions). */
    private static Set<String> feInlineUnion(
            String fe, String typeName, String field) {
        Matcher type = Pattern.compile(
                "export type " + typeName + " = \\{(.*?)\\n\\};",
                Pattern.DOTALL).matcher(fe);
        assertTrue(type.find(), "FE type missing: " + typeName);
        Matcher fieldMatcher = Pattern.compile(
                "(?m)^\\s*" + field + "\\??: ([^;]+);")
                .matcher(type.group(1));
        assertTrue(fieldMatcher.find(),
                "FE field missing: " + typeName + "." + field);
        return quoted(fieldMatcher.group(1));
    }

    private static Set<String> quoted(String text) {
        Set<String> out = new LinkedHashSet<>();
        Matcher matcher = Pattern.compile("\"([^\"]+)\"")
                .matcher(text);
        while (matcher.find()) {
            out.add(matcher.group(1));
        }
        return out;
    }

    /** Required (non-optional) fields of a named FE object type,
     *  top level only. */
    private static Set<String> feRequired(String fe, String typeName) {
        Matcher type = Pattern.compile(
                "export type " + typeName + " = \\{(.*?)\\n\\};",
                Pattern.DOTALL).matcher(fe);
        assertTrue(type.find(), "FE type missing: " + typeName);
        Set<String> out = new LinkedHashSet<>();
        Matcher field = Pattern.compile(
                "(?m)^  ([A-Za-z][A-Za-z0-9]*):").matcher(
                type.group(1));
        while (field.find()) {
            out.add(field.group(1));
        }
        return out;
    }

    private static Set<String> schemaRequired(
            Map<String, Object> node) {
        Set<String> out = new LinkedHashSet<>();
        if (node.get("required") instanceof List<?> list) {
            list.forEach(value -> out.add(String.valueOf(value)));
        }
        return out;
    }

    // ---------- enum contract ----------

    /** One contract row: label, schema enum, other-side set. */
    private record Row(String label, Set<String> schema,
                       Set<String> other) {
    }

    private static List<Row> enumRows(
            Map<String, Object> schema, String fe) {
        List<Row> rows = new ArrayList<>();
        rows.add(new Row("band.type",
                schemaEnum(schema, "band", "type"),
                ReportDefinitionValidator.BAND_TYPES));
        rows.add(new Row("band.type FE",
                schemaEnum(schema, "band", "type"),
                feUnion(fe, "BandType")));
        rows.add(new Row("element.type",
                schemaEnum(schema, "element", "type"),
                ReportDefinitionValidator.ELEMENT_TYPES));
        rows.add(new Row("element.type FE",
                schemaEnum(schema, "element", "type"),
                feUnion(fe, "ElementType")));
        rows.add(new Row("field.type",
                schemaEnum(schema, "field", "type"),
                ReportDefinitionValidator.FIELD_TYPES));
        rows.add(new Row("field.type FE",
                schemaEnum(schema, "field", "type"),
                feInlineUnion(fe, "DatasetField", "type")));
        rows.add(new Row("dataset.sourceType",
                schemaEnum(schema, "dataset", "sourceType"),
                ReportDefinitionValidator.SOURCE_TYPES));
        rows.add(new Row("expression.function",
                schemaEnum(schema, "expression", "function"),
                ReportDefinitionValidator.FUNCTIONS));
        rows.add(new Row("expression.operator",
                schemaEnum(schema, "expression", "operator"),
                ReportDefinitionValidator.OPERATORS));
        rows.add(new Row("expression.kind FE",
                schemaEnum(schema, "expression", "kind"),
                feInlineUnion(fe, "Expression", "kind")));
        rows.add(new Row("chart.chartType",
                schemaEnum(schema, "chart", "chartType"),
                ReportDefinitionValidator.CHART_TYPES));
        rows.add(new Row("chart.chartType FE",
                schemaEnum(schema, "chart", "chartType"),
                feUnion(fe, "ChartType")));
        rows.add(new Row("barcode.symbology",
                schemaEnum(schema, "barcode", "symbology"),
                ReportDefinitionValidator.BARCODE_SYMBOLOGIES));
        // FE narrows barcode symbology to CODE128/EAN13 and adds
        // QR only through BarcodeProps (QR_CODE element); the
        // union of both FE spellings must equal the schema enum.
        Set<String> feBarcode = new LinkedHashSet<>(
                feUnion(fe, "BarcodeSymbology"));
        feBarcode.addAll(feInlineUnion(fe, "BarcodeProps",
                "symbology"));
        rows.add(new Row("barcode.symbology FE",
                schemaEnum(schema, "barcode", "symbology"),
                feBarcode));
        rows.add(new Row("parameter.type",
                schemaEnum(schema, "parameter", "type"),
                ReportParameterPolicy.TYPES));
        rows.add(new Row("parameter.type FE",
                schemaEnum(schema, "parameter", "type"),
                feUnion(fe, "ReportParameterType")));
        rows.add(new Row("table.engine",
                schemaEnum(schema, "table", "engine"),
                Stream.of(ReportTableEngine.values())
                        .map(Enum::name)
                        .collect(Collectors.toSet())));
        rows.add(new Row("table.engine FE",
                schemaEnum(schema, "table", "engine"),
                feInlineUnion(fe, "TableProps", "engine")));
        rows.add(new Row("group.displayMode FE",
                schemaEnum(schema, "group", "displayMode"),
                feUnion(fe, "GroupDisplayMode")));
        rows.add(new Row("group.pageBreakPolicy FE",
                schemaEnum(schema, "group", "pageBreakPolicy"),
                feUnion(fe, "GroupPageBreakPolicy")));
        rows.add(new Row("variable.calculation FE",
                schemaEnum(schema, "variable", "calculation"),
                feUnion(fe, "VariableCalculation")));
        rows.add(new Row("variable.resetScope FE",
                schemaEnum(schema, "variable", "resetScope"),
                feUnion(fe, "VariableScope")));
        rows.add(new Row("variable.evaluationTime FE",
                schemaEnum(schema, "variable", "evaluationTime"),
                feUnion(fe, "VariableEvaluationTime")));
        rows.add(new Row("table.headerMode FE",
                schemaEnum(schema, "table", "headerMode"),
                feUnion(fe, "TableHeaderMode")));
        rows.add(new Row("table.footerMode FE",
                schemaEnum(schema, "table", "footerMode"),
                feInlineUnion(fe, "TableProps", "footerMode")));
        rows.add(new Row("table.widthMode FE",
                schemaEnum(schema, "table", "widthMode"),
                feInlineUnion(fe, "TableProps", "widthMode")));
        rows.add(new Row("table.emptyDetailRow FE",
                schemaEnum(schema, "table", "emptyDetailRow"),
                feInlineUnion(fe, "TableProps", "emptyDetailRow")));
        rows.add(new Row("table.overflowPolicy FE",
                schemaEnum(schema, "table", "overflowPolicy"),
                feUnion(fe, "OverflowPolicy")));
        rows.add(new Row("matrix.aggregation FE",
                schemaEnum(schema, "matrix", "aggregation"),
                feUnion(fe, "MatrixAggregation")));
        rows.add(new Row("crosstab.aggregation FE",
                schemaEnum(schema, "crosstab", "aggregation"),
                feUnion(fe, "CrosstabAggregation")));
        rows.add(new Row("element.pageNumber.mode FE",
                schemaEnum(schema, "element", "pageNumber")
                        .isEmpty()
                        ? enumOf(defNode(schema, "element",
                                "properties", "pageNumber",
                                "properties", "mode"))
                        : Set.of(),
                feUnion(fe, "PageNumberMode")));
        return rows;
    }

    private static Set<String> enumOf(Map<String, Object> node) {
        Set<String> out = new LinkedHashSet<>();
        if (node.get("enum") instanceof List<?> list) {
            list.forEach(value -> out.add(String.valueOf(value)));
        }
        return out;
    }

    private static List<String> drift(List<Row> rows) {
        List<String> problems = new ArrayList<>();
        for (Row row : rows) {
            if (!row.schema().equals(row.other())) {
                problems.add(row.label() + ": schema=" + row.schema()
                        + " other=" + row.other());
            }
        }
        return problems;
    }

    @Test
    void enumsAgreeAcrossSchemaFeAndValidator() throws Exception {
        assertEquals(List.of(), drift(enumRows(schema(), feTypes())),
                "enum drift schema/FE/validator");
    }

    @Test
    void seededEnumDriftIsDetected() throws Exception {
        List<Row> rows = new ArrayList<>(
                enumRows(schema(), feTypes()));
        Row first = rows.get(0);
        Set<String> mutated = new LinkedHashSet<>(first.schema());
        mutated.add("SEEDED_DRIFT");
        rows.set(0, new Row(first.label(), mutated, first.other()));
        assertFalse(drift(rows).isEmpty(),
                "seeded drift must be detected");
        // And the historical drift: schema default FLATTEN is gone.
        Map<String, Object> engine = defNode(schema(), "table",
                "properties", "engine");
        assertFalse(engine.containsKey("default"),
                "schema must not promise an engine default (S13b)");
        assertTrue(String.valueOf(engine.get("description"))
                        .contains("Absent"),
                "absent-engine semantics must be documented");
    }

    // ---------- required/default contract ----------

    @Test
    void requiredFieldsAgreeSchemaAndFe() throws Exception {
        Map<String, Object> schema = schema();
        String fe = feTypes();
        // Schema required must be required in FE too. FE may be
        // stricter only where documented: locale and
        // dataset.maxRows are always written by the designer but
        // absent-able in stored definitions (schema default).
        assertRequired(schemaRequired(schema),
                feRequired(fe, "ReportDefinition"),
                Set.of("locale"), "root");
        // FE-stricter: designer writes repeatHeader beside
        // headerMode; stored canonical definitions carry
        // headerMode only (Robert-1d normalisation), so the
        // schema keeps repeatHeader optional legacy input.
        assertRequired(schemaRequired(defNode(schema, "table")),
                feRequired(fe, "TableProps"),
                Set.of("repeatHeader"), "table");
        assertRequired(schemaRequired(defNode(schema, "element")),
                feRequired(fe, "ReportElement"), Set.of(),
                "element");
        assertRequired(schemaRequired(defNode(schema, "band")),
                feRequired(fe, "ReportBand"), Set.of(), "band");
        assertRequired(schemaRequired(defNode(schema, "field")),
                feRequired(fe, "DatasetField"), Set.of(), "field");
        // FE-stricter: designer always writes label/required;
        // stored legacy definitions may omit both (runtime
        // defaults), so the schema keeps them optional.
        assertRequired(schemaRequired(defNode(schema, "parameter")),
                feRequired(fe, "ReportParameter"),
                Set.of("label", "required"), "parameter");
        assertRequired(schemaRequired(defNode(schema, "group")),
                feRequired(fe, "ReportGroup"), Set.of(), "group");
        // FE-stricter: designer always writes evaluationTime;
        // stored legacy variables may omit it (schema default
        // NOW, semantic validator optional).
        assertRequired(schemaRequired(defNode(schema, "variable")),
                feRequired(fe, "ReportVariable"),
                Set.of("evaluationTime"), "variable");
    }

    private static void assertRequired(Set<String> schemaRequired,
                                       Set<String> feRequired,
                                       Set<String> feStricterAllowed,
                                       String label) {
        assertTrue(feRequired.containsAll(schemaRequired),
                label + ": schema required " + schemaRequired
                        + " not all FE-required " + feRequired);
        Set<String> extra = new LinkedHashSet<>(feRequired);
        extra.removeAll(schemaRequired);
        assertEquals(feStricterAllowed, extra,
                label + ": undocumented FE-stricter required fields");
    }

    @Test
    void layoutVersionIsHistoricalConstant() throws Exception {
        Map<String, Object> layout = map(map(schema()
                .get("properties")).get("layout"));
        Map<String, Object> version = map(map(layout
                .get("properties")).get("version"));
        assertEquals(2, ((Number) version.get("const")).intValue());
        assertTrue(String.valueOf(version.get("description"))
                        .contains("Historical constant"),
                "layout.version must be documented as historical");
    }

    // ---------- S13c shape checker ----------

    @Test
    void schemaKeywordsInsideSupportedSubset() throws Exception {
        Set<String> keywords = new LinkedHashSet<>();
        collectKeywords(schema(), keywords);
        Set<String> unsupported = new LinkedHashSet<>(keywords);
        unsupported.removeAll(
                ReportSchemaShapeValidator.SUPPORTED_KEYWORDS);
        assertEquals(Set.of(), unsupported,
                "schema uses keywords the shape checker would "
                        + "fail closed on; extend checker or adopt "
                        + "networknt before extending schema");
    }

    private static void collectKeywords(Object node,
                                        Set<String> out) {
        // Only schema-node keys count; property names under
        // "properties"/"$defs" are definition fields, not
        // keywords, so walk structure-aware.
        if (!(node instanceof Map<?, ?> map)) {
            return;
        }
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String key = String.valueOf(entry.getKey());
            out.add(key);
            if (key.equals("properties") || key.equals("$defs")) {
                if (entry.getValue() instanceof Map<?, ?> children) {
                    children.values().forEach(
                            child -> collectKeywords(child, out));
                }
            } else if (key.equals("items")
                    || key.equals("additionalProperties")) {
                collectKeywords(entry.getValue(), out);
            } else if (key.equals("anyOf")
                    && entry.getValue() instanceof List<?> options) {
                options.forEach(
                        option -> collectKeywords(option, out));
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void contractExamplesPassShapeValidation() throws Exception {
        Map<String, Object> schema = schema();
        Path examples = repoFile("contracts/report/examples");
        try (Stream<Path> files = Files.list(examples)) {
            List<Path> json = files
                    .filter(path -> path.toString()
                            .endsWith(".json"))
                    .sorted().toList();
            assertFalse(json.isEmpty(), "no contract examples");
            for (Path file : json) {
                Map<String, Object> definition =
                        new tools.jackson.databind.ObjectMapper()
                                .readValue(file.toFile(), Map.class);
                assertEquals(List.of(),
                        ReportSchemaShapeValidator.validate(
                                definition, schema),
                        file.getFileName() + " must pass shape");
            }
        }
    }

    @Test
    void malformedShapesRejectedWithPath() throws Exception {
        Map<String, Object> schema = schema();
        Map<String, Object> definition = new LinkedHashMap<>();
        definition.put("schemaVersion", 1);
        definition.put("key", "Bad Key!");
        definition.put("name", "x");
        definition.put("page", Map.of("size", "TABLOID_X"  /* PARITY28-E: A3 now valid */,
                "orientation", "PORTRAIT", "margins", Map.of()));
        definition.put("dataset", Map.of("sourceType", "NOPE",
                "fields", List.of()));
        definition.put("bands", List.of(Map.of(
                "key", "detail", "type", "DETAIL",
                "height", Map.of("value", 8, "unit", "mm"),
                "elements", List.of(Map.of(
                        "key", "t1", "type", "TABLE",
                        "x", Map.of("value", 0, "unit", "mm"),
                        "y", Map.of("value", 0, "unit", "mm"),
                        "width", Map.of("value", 100, "unit", "mm"),
                        "height", Map.of("value", 8, "unit", "mm"),
                        "table", Map.of("engine", "TURBO",
                                "columns", List.of(),
                                "repeatHeader", true,
                                "bogusKey", 1))))));
        definition.put("unknownTopLevel", true);
        List<ReportValidationError> errors =
                ReportSchemaShapeValidator.validate(
                        definition, schema);
        assertFalse(errors.isEmpty());
        assertTrue(errors.stream().allMatch(error ->
                error.code().equals(
                        ReportSchemaShapeValidator.CODE)));
        Set<String> paths = errors.stream()
                .map(ReportValidationError::path)
                .collect(Collectors.toSet());
        assertTrue(paths.contains("$.key"), paths.toString());
        assertTrue(paths.contains("$.page.size"), paths.toString());
        assertTrue(paths.contains("$.dataset.sourceType"),
                paths.toString());
        assertTrue(paths.contains("$.dataset.sourceKey"),
                "missing required must name the field: " + paths);
        assertTrue(paths.contains(
                "$.bands[0].elements[0].table.engine"),
                paths.toString());
        assertTrue(paths.contains(
                "$.bands[0].elements[0].table.bogusKey"),
                paths.toString());
        assertTrue(paths.contains("$.unknownTopLevel"),
                paths.toString());
    }

    @Test
    void seededSchemaKeywordFailsClosed() throws Exception {
        Map<String, Object> schema = new LinkedHashMap<>(schema());
        schema.put("patternProperties", Map.of("^x", Map.of()));
        List<ReportValidationError> errors =
                ReportSchemaShapeValidator.validate(
                        Map.of("schemaVersion", 1), schema);
        assertTrue(errors.stream().anyMatch(error -> error
                        .message().contains("patternProperties")),
                "unsupported keyword must fail closed: " + errors);
    }
    @Test
    void datasetFieldSortableIsInSchema() throws Exception {
        // R2 F34-1/2 integrator: catalog sortable persisted into
        // dataset.fields must validate (additionalProperties=false
        // rejected every save once the controller carried it).
        var field = map(map(schema().get("$defs")).get("field"));
        var props = map(field.get("properties"));
        assertEquals("boolean",
                map(props.get("sortable")).get("type"));
        assertTrue(feTypes().contains("sortable?: boolean"));
    }

    @Test
    void schemaCopiesByteEqualAndCapsMatchReportLimits()
            throws Exception {
        // One schema source (Robert-1d, ledger B20): the
        // contracts file and the classpath resource the runtime
        // validates against must be the same bytes, and the
        // caps the validator enforces from ReportLimits must be
        // the caps the schema declares.
        byte[] contracts = Files.readAllBytes(repoFile(
                "contracts/report/report-definition.schema.json"));
        byte[] resource = Files.readAllBytes(repoFile(
                "modules/platform/report/src/main/resources/report/"
                        + "report-definition.schema.json"));
        assertTrue(java.util.Arrays.equals(contracts, resource),
                "contracts schema and module resource diverged");
        Map<String, Object> schema = schema();
        Map<String, Object> chart = defNode(schema, "chart",
                "properties");
        assertEquals(ReportLimits.MAX_CHART_AXIS_TITLE_CHARS,
                ((Number) map(chart.get("categoryAxisTitle"))
                        .get("maxLength")).intValue());
        assertEquals(ReportLimits.MAX_CHART_AXIS_TITLE_CHARS,
                ((Number) map(chart.get("valueAxisTitle"))
                        .get("maxLength")).intValue());
        assertEquals(ReportLimits.MAX_CHART_TITLE_CHARS,
                ((Number) map(chart.get("title"))
                        .get("maxLength")).intValue());
        Map<String, Object> gauge = defNode(schema, "gauge",
                "properties");
        assertEquals(ReportLimits.MAX_GAUGE_LABEL_CHARS,
                ((Number) map(gauge.get("label"))
                        .get("maxLength")).intValue());
        Map<String, Object> container = defNode(schema,
                "container", "properties");
        assertEquals(ReportLimits.MAX_CONTAINER_CHILDREN,
                ((Number) map(container.get("children"))
                        .get("maxItems")).intValue());
        assertEquals(ReportLimits.MAX_CONTAINER_CHILDREN,
                ((Number) map(container.get("elements"))
                        .get("maxItems")).intValue(),
                "legacy elements bag capped like children");
    }
}
