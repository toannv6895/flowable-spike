package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordPage;
import com.example.spike.report.application.ReportDatasetResolver;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportTableLayout;

/**
 * QA D (2026-12-25) adversarial probes: dynamic columns, master-detail,
 * palette defaults and empty data. Several tests are CHARACTERISATION
 * pins of behaviour that FAILS the QA oracle (see
 * report-elements-qa-20261225/REPORT.md); they exist so a fix is a
 * deliberate, reviewed change to the pin, not a silent drift. They are
 * not evidence that the pinned behaviour is correct.
 */
class ReportElementsQaProbeTest {

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> field(String key, String label,
            String type) {
        return Map.of("key", key, "label", label, "type", type);
    }

    private static Map<String, Object> column(String key, String label,
            Map<String, Object> expression, double width,
            Map<String, Object> extra) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(width));
        column.put("expression", expression);
        column.putAll(extra);
        return column;
    }

    private static Map<String, Object> fieldRef(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> definition(
            List<Map<String, Object>> fields,
            List<Map<String, Object>> bands) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "qa-probe");
        def.put("name", "QA probe");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "invoice", "maxRows", 1000,
                "fields", fields));
        def.put("bands", bands);
        return def;
    }

    private static Map<String, Object> element(String key, String type,
            Map<String, Object> extra) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", type);
        element.put("x", mm(0));
        element.put("y", mm(0));
        element.put("width", mm(150));
        element.put("height", mm(30));
        element.putAll(extra);
        return element;
    }

    private static Map<String, Object> band(String key, String type,
            List<Map<String, Object>> elements) {
        return Map.of("key", key, "type", type, "height", mm(40),
                "elements", elements);
    }

    private static Map<String, Object> tableElement(
            List<Map<String, Object>> columns,
            Map<String, Object> tableExtra) {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("overflowPolicy", "SHRINK_PROPORTIONAL");
        table.put("columns", columns);
        table.putAll(tableExtra);
        return element("bang", "TABLE", Map.of("table", table));
    }

    private static List<Map<String, Object>> baseFields() {
        return List.of(field("customer", "Khách hàng", "STRING"),
                field("region", "Khu vực", "STRING"),
                field("amount", "Số tiền", "MONEY"),
                Map.of("key", "salary", "label", "Lương", "type",
                        "MONEY", "sensitive", true));
    }

    /** Oracle: a hidden explicit column must not be resurrected by the
     * dynamic template (visibility is an author decision). PASS pin. */
    @Test
    void dynamicDoesNotResurrectHiddenExplicitField() {
        Map<String, Object> table = tableElement(List.of(
                column("region", "Khu vực", fieldRef("region"), 40,
                        Map.of("visible", false)),
                column("dyn", "Cột động", fieldRef("*"), 40,
                        Map.of("dynamic", true, "minWidth", mm(20)))),
                Map.of());
        var parsed = ReportTableLayout.parse(table, baseFields(), 273,
                0.01);
        List<String> keys = parsed.columns().stream()
                .map(c -> String.valueOf(c.get("key"))).toList();
        assertFalse(keys.contains("salary"),
                "sensitive field leaked into dynamic expansion");
        // region is present only as the authored hidden column, once.
        assertEquals(1, keys.stream().filter("region"::equals).count(),
                keys.toString());
        assertTrue(parsed.result().leaves().stream()
                .noneMatch(leaf -> leaf.key().equals("region")),
                "hidden region became a visible leaf");
    }

    /** CHARACTERISATION (oracle FAIL): a field already bound through a
     * computed (non-FIELD) explicit column is duplicated as a raw
     * dynamic column, because exclusion only sees FIELD-kind columns.
     * Fix should collect every FIELD ref inside explicit expressions. */
    @Test
    void dynamicDuplicatesFieldBoundByComputedColumn() {
        Map<String, Object> computed = Map.of("kind", "BINARY",
                "operator", "ADD",
                "args", List.of(fieldRef("amount"),
                        Map.of("kind", "LITERAL", "value", 0)));
        Map<String, Object> table = tableElement(List.of(
                column("amountPlus", "Số tiền (tính)", computed, 40,
                        Map.of()),
                column("dyn", "Cột động", fieldRef("*"), 40,
                        Map.of("dynamic", true, "minWidth", mm(20)))),
                Map.of());
        var parsed = ReportTableLayout.parse(table, baseFields(), 273,
                0.01);
        List<String> keys = parsed.columns().stream()
                .map(c -> String.valueOf(c.get("key"))).toList();
        assertTrue(keys.contains("amountPlus") && keys.contains("amount"),
                "pin changed: dynamic no longer duplicates computed "
                        + "field, update QA report: " + keys);
    }

    /** CHARACTERISATION (oracle FAIL): the dynamic template's format is
     * copied verbatim onto every expanded field, including STRING
     * fields, so one authored format cannot be right for a mixed-type
     * schema. Fix should derive format from field type. */
    @Test
    void dynamicTemplateFormatCopiedToStringField() {
        Map<String, Object> table = tableElement(List.of(
                column("dyn", "Cột động", fieldRef("*"), 40,
                        Map.of("dynamic", true, "minWidth", mm(20),
                                "format", "MONEY_VND"))),
                Map.of());
        var parsed = ReportTableLayout.parse(table, baseFields(), 273,
                0.01);
        var customer = parsed.columns().stream()
                .filter(c -> "customer".equals(c.get("key")))
                .findFirst().orElseThrow();
        assertEquals("MONEY_VND", customer.get("format"),
                "pin changed: dynamic format is now type-aware, "
                        + "update QA report");
    }

    /** CHARACTERISATION (oracle FAIL): grouping the dynamic template
     * itself validates cleanly; GROUP_LEAF is only a warning the
     * validator does not promote, so the authored group header is
     * silently dropped from canvas and print while save/read-back
     * still shows the group. Same for a group over a hidden, sensitive
     * or renamed field. */
    @Test
    void columnGroupOverDynamicTemplateSilentlyDropped() {
        Map<String, Object> table = tableElement(List.of(
                column("customer", "Khách hàng", fieldRef("customer"),
                        60, Map.of()),
                column("dyn", "Cột động", fieldRef("*"), 40,
                        Map.of("dynamic", true, "minWidth", mm(20)))),
                Map.of("columnGroups", List.of(Map.of("key", "grp",
                        "label", "Nhóm động", "children",
                        List.of("dyn")))));
        Map<String, Object> def = definition(baseFields(),
                List.of(band("detail", "DETAIL", List.of(table))));
        var errors = new ReportDefinitionValidator().validate(def);
        assertTrue(errors.isEmpty(),
                "pin changed: group over dynamic template now "
                        + "rejected, update QA report: " + errors);
        var parsed = ReportTableLayout.parse(table, baseFields(), 273,
                0.01);
        assertTrue(parsed.result().spans().isEmpty(),
                "pin changed: group header now rendered: "
                        + parsed.result().spans());
    }

    /** Oracle: schema growth past the column cap is a loud design
     * error, not a silent truncation of the dynamic expansion. */
    @Test
    void dynamicExpansionPastColumnCapIsDesignError() {
        List<Map<String, Object>> fields = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            fields.add(field("f" + i, "Trường " + i, "STRING"));
        }
        Map<String, Object> table = tableElement(List.of(
                column("dyn", "Cột động", fieldRef("*"), 10,
                        Map.of("dynamic", true, "minWidth", mm(2)))),
                Map.of());
        Map<String, Object> def = definition(fields,
                List.of(band("detail", "DETAIL", List.of(table))));
        var errors = new ReportDefinitionValidator().validate(def);
        assertTrue(errors.stream().anyMatch(e ->
                e.message().contains("50")), errors.toString());
    }

    /** CHARACTERISATION (oracle FAIL / not built): master-detail has
     * no data path — CHILD_COLLECTION and RELATION fields are dropped
     * from the report catalog, so invoice lines under a header cannot
     * be bound at all; only flat grouping remains. */
    @Test
    void catalogDropsChildCollectionAndRelationFields() {
        FieldDef lines = new FieldDef("lines", "child:invoice_line",
                FieldKind.CHILD_COLLECTION, false, false, false, false,
                false, null, null, null, null, null, null, null, null,
                Map.of(), null, false, false, null, null);
        FieldDef customerRef = new FieldDef("customerRef", "ref:customer",
                FieldKind.RELATION, false, false, false, false, false,
                null, null, null, null, null, null, null, null,
                Map.of(), null, false, false, null, null);
        RecordTypeDefinition type = new RecordTypeDefinition("tenant-a",
                "invoice", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(ReportTestSupport.field("customer", "text",
                        false), lines, customerRef),
                List.of("access-design"), "DRAFT", "hash", Map.of());
        var resolver = new ReportDatasetResolver(
                ReportTestSupport.store(Optional.of(type),
                        new RecordPage(List.of(), null, 0), null),
                ReportTestSupport.gate(Set.of("customer"), Set.of(),
                        null));
        ActorContext actor = new ActorContext("tenant-a", "user-a",
                Set.of("access-design"), ActorContext.Source.UI);
        List<String> keys = resolver
                .catalog(actor, "RECORD_TYPE", "invoice").fields()
                .stream()
                .map(ReportDatasetResolver.CatalogField::key).toList();
        assertTrue(keys.contains("customer"), keys.toString());
        assertFalse(keys.contains("lines"),
                "pin changed: child collection now catalogued, "
                        + "update QA report: " + keys);
        assertFalse(keys.contains("customerRef"),
                "pin changed: relation now catalogued, "
                        + "update QA report: " + keys);
    }

    /** CHARACTERISATION (oracle FAIL): zero real rows resolve to one
     * synthetic blank row while totalCount stays 0, so detail/count/
     * aggregate surfaces disagree with the reported total and the
     * NO_DATA band can never fire through the service path. */
    @Test
    void emptyRealDataResolvesToOneBlankRow() {
        var resolver = new ReportDatasetResolver(
                ReportTestSupport.store(
                        new RecordPage(List.of(), null, 0), null),
                ReportTestSupport.gate(
                        Set.of("customer", "amount", "salary"),
                        Set.of("note"), null));
        ActorContext actor = new ActorContext("tenant-a", "user-a",
                Set.of("access-design"), ActorContext.Source.UI);
        var resolved = resolver.resolve(actor,
                ReportTestSupport.definition(), Map.of(),
                Operation.READ, 500, true);
        assertEquals(0, resolved.totalCount());
        assertEquals(1, resolved.rows().size(),
                "pin changed: empty data no longer blank-rowed, "
                        + "update QA report");
        assertTrue(resolved.rows().get(0).values().stream()
                .allMatch(v -> v == null));
    }

    /** Palette-default contract pins: the values the designer creates
     * for CHART (COLUMN/DONUT), TOC (no entries) and CONTAINER (no
     * children) are rejected by the server validator, so create ->
     * preview fails out of the box. Fix belongs to the FE defaults /
     * editors; this pin proves the server side of the mismatch. */
    @Test
    void paletteDefaultsForChartTocContainerRejectedByServer() {
        Map<String, Object> chart = element("chart", "CHART",
                Map.of("chart", Map.of("chartType", "COLUMN",
                        "categoryExpression", fieldRef("region"),
                        "valueExpression", fieldRef("amount"))));
        Map<String, Object> toc = element("toc", "TOC",
                Map.of("toc", Map.of("maxLevel", 3)));
        Map<String, Object> container = element("box", "CONTAINER",
                Map.of("container", Map.of("children", List.of())));
        Map<String, Object> def = definition(baseFields(), List.of(
                band("title", "TITLE", List.of(toc)),
                band("detail", "DETAIL", List.of(chart, container))));
        var errors = new ReportDefinitionValidator().validate(def);
        assertTrue(errors.size() >= 3,
                "expected chart+toc+container defaults rejected: "
                        + errors);
    }

    /** CHARACTERISATION (oracle FAIL): aggregate elements in DETAIL
     * and a table in SUMMARY validate cleanly, so a chart repeats per
     * row and a table prints once with no placement warning. */
    @Test
    void aggregatePlacementHasNoGuard() {
        Map<String, Object> chart = element("chart", "CHART",
                Map.of("chart", Map.of("chartType", "BAR",
                        "categoryExpression", fieldRef("region"),
                        "valueExpression", fieldRef("amount"))));
        Map<String, Object> table = tableElement(List.of(
                column("customer", "Khách hàng", fieldRef("customer"),
                        60, Map.of())), Map.of());
        Map<String, Object> def = definition(baseFields(), List.of(
                band("detail", "DETAIL", List.of(chart)),
                band("summary", "SUMMARY", List.of(table))));
        var errors = new ReportDefinitionValidator().validate(def);
        assertTrue(errors.isEmpty(),
                "pin changed: placement guard added, update QA "
                        + "report: " + errors);
    }
}
