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
 * palette defaults and empty data. Originally CHARACTERISATION pins of
 * behaviour that FAILED the QA oracle; updated 2026-12-25 on the
 * integration branch after the element/master-detail/dynamic fixes
 * landed, so each test now asserts the oracle behaviour. Remaining
 * partials (e.g. RELATION lookup) stay pinned as such.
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

    /** Oracle: a field bound through a computed (non-FIELD) explicit
     * column is not duplicated as a raw dynamic column; exclusion
     * collects every FIELD ref inside explicit expressions. */
    @Test
    void dynamicDoesNotDuplicateComputedBoundField() {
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
        assertTrue(keys.contains("amountPlus"), keys.toString());
        assertFalse(keys.contains("amount"),
                "dynamic duplicated computed-bound field: " + keys);
        assertTrue(keys.contains("customer")
                && keys.contains("region"), keys.toString());
    }

    /** Oracle: the dynamic template format applies only within its
     * type family; a STRING field gets no numeric format while a
     * MONEY field keeps the authored numeric pattern. */
    @Test
    void dynamicFormatFollowsFieldType() {
        Map<String, Object> table = tableElement(List.of(
                column("dyn", "Cột động", fieldRef("*"), 40,
                        Map.of("dynamic", true, "minWidth", mm(20),
                                "format", "#,##0.00"))),
                Map.of());
        var parsed = ReportTableLayout.parse(table, baseFields(), 273,
                0.01);
        var customer = parsed.columns().stream()
                .filter(c -> "customer".equals(c.get("key")))
                .findFirst().orElseThrow();
        assertEquals(null, customer.get("format"),
                "numeric format leaked onto STRING field");
        var amount = parsed.columns().stream()
                .filter(c -> "amount".equals(c.get("key")))
                .findFirst().orElseThrow();
        assertEquals("#,##0.00", amount.get("format"));
    }

    /** Oracle (Slice A, 2026-12-26): grouping the dynamic
     * template expands to the leaves it actually produced
     * (dynamic-nested column group), with the span covering
     * exactly those leaves; sensitive and explicitly bound
     * fields stay excluded, never resurrected by the group. */
    @Test
    void columnGroupOverDynamicTemplateExpandsToLeaves() {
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
        assertTrue(errors.stream().noneMatch(e ->
                e.message().contains("Nhóm cột")), errors.toString());
        var parsed = ReportTableLayout.parse(table, baseFields(), 273,
                0.01);
        assertTrue(parsed.result().diagnostics().stream()
                .noneMatch(d -> d.error()
                        && "GROUP_LEAF".equals(d.code())),
                parsed.result().diagnostics().toString());
        var leaves = parsed.result().leaves();
        assertEquals(List.of("customer", "region", "amount"),
                leaves.stream().map(leaf -> leaf.key()).toList(),
                "sensitive salary / explicit customer resurrected");
        var span = parsed.result().spans().stream()
                .filter(s -> "Nhóm động".equals(s.label()))
                .findFirst().orElseThrow();
        double leafX = leaves.get(1).xMm();
        double leafWidth = leaves.get(1).widthMm()
                + leaves.get(2).widthMm();
        assertEquals(leafX, span.xMm(), 0.01);
        assertEquals(leafWidth, span.widthMm(), 0.01);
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

    /** Oracle: CHILD_COLLECTION is catalogued as a detail source and
     * REFERENCE as a STRING display field (never a raw UUID), so
     * invoice header + lines can be bound. RELATION lookup remains
     * not-built and stays dropped (partial pin). */
    @Test
    void catalogExposesDetailAndReferenceFields() {
        FieldDef lines = new FieldDef("lines", null,
                FieldKind.CHILD_COLLECTION, false, false, false, false,
                false, null, null, null, null, null, null, null,
                new FieldDef.ChildDef("invoice_line", "lineNo"),
                Map.of(), null, false, false, null, null);
        FieldDef customerRef = new FieldDef("customerRef", null,
                FieldKind.REFERENCE, false, false, false, false, false,
                null, null, null, null, null, null,
                new FieldDef.ReferenceDef("customer",
                        FieldDef.OnDeleteBehavior.BLOCK),
                null, Map.of(), null, false, false, null, null);
        FieldDef relationRef = new FieldDef("relationRef", "ref:customer",
                FieldKind.RELATION, false, false, false, false, false,
                null, null, null, null, null, null, null, null,
                Map.of(), null, false, false, null, null);
        RecordTypeDefinition type = new RecordTypeDefinition("tenant-a",
                "invoice", 1,
                RecordTypeDefinition.DefinitionStatus.PUBLISHED, null,
                List.of(ReportTestSupport.field("customer", "text",
                        false), lines, customerRef, relationRef),
                List.of("access-design"), "DRAFT", "hash", Map.of());
        var resolver = new ReportDatasetResolver(
                ReportTestSupport.store(Optional.of(type),
                        new RecordPage(List.of(), null, 0), null),
                ReportTestSupport.gate(Set.of("customer", "customerRef"), Set.of(),
                        null));
        ActorContext actor = new ActorContext("tenant-a", "user-a",
                Set.of("access-design"), ActorContext.Source.UI);
        var catalog = resolver.catalog(actor, "RECORD_TYPE", "invoice");
        List<String> keys = catalog.fields().stream()
                .map(ReportDatasetResolver.CatalogField::key).toList();
        assertTrue(keys.contains("customer"), keys.toString());
        assertFalse(keys.contains("lines"),
                "child collection must be a detail, not a flat field");
        assertEquals(1, catalog.details().size());
        assertEquals("lines", catalog.details().get(0).childField());
        assertTrue(catalog.fields().stream().anyMatch(f ->
                f.key().equals("customerRef")
                        && f.type().equals("STRING")),
                "reference display field missing: " + keys);
        assertFalse(keys.contains("relationRef"),
                "RELATION lookup is still not-built (partial pin)");
    }

    /** Oracle: zero real rows resolve to zero rows with totalCount 0,
     * so the NO_DATA band / ALL_SECTIONS_NO_DETAIL path can fire and
     * count/aggregate surfaces agree with the reported total. */
    @Test
    void emptyRealDataResolvesToZeroRows() {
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
        assertEquals(0, resolved.rows().size(),
                "empty data must not fabricate a blank row");
    }

    /** Palette-default contract: the values the designer now creates
     * for CHART (COLUMN), TOC (seeded entries) and CONTAINER (one
     * child) pass the server validator in their legal bands, so
     * create -> preview works out of the box. The old empty TOC /
     * container shapes stay rejected (fail-closed, not silently
     * repaired). */
    @Test
    void paletteDefaultsAcceptedByServer() {
        Map<String, Object> chart = element("chart", "CHART",
                Map.of("chart", Map.of("chartType", "COLUMN",
                        "categoryExpression", fieldRef("region"),
                        "valueExpression", fieldRef("amount"))));
        Map<String, Object> toc = element("toc", "TOC",
                Map.of("toc", Map.of("maxLevel", 3, "entries",
                        List.of(Map.of("label", "Mục 1", "level", 1),
                                Map.of("label", "Mục 2", "level", 1),
                                Map.of("label", "Mục con",
                                        "level", 2)))));
        Map<String, Object> container = element("box", "CONTAINER",
                Map.of("container", Map.of("children", List.of(
                        element("boxChild", "TEXT",
                                Map.of("text", "Nhãn"))))));
        Map<String, Object> def = definition(baseFields(), List.of(
                band("title", "TITLE", List.of(toc)),
                band("detail", "DETAIL", List.of(container)),
                band("summary", "SUMMARY", List.of(chart))));
        var errors = new ReportDefinitionValidator().validate(def);
        assertTrue(errors.isEmpty(),
                "palette defaults must validate: " + errors);

        Map<String, Object> emptyToc = element("toc", "TOC",
                Map.of("toc", Map.of("maxLevel", 3)));
        Map<String, Object> emptyBox = element("box", "CONTAINER",
                Map.of("container", Map.of("children", List.of())));
        Map<String, Object> bad = definition(baseFields(), List.of(
                band("title", "TITLE", List.of(emptyToc)),
                band("detail", "DETAIL", List.of(emptyBox))));
        assertTrue(new ReportDefinitionValidator().validate(bad)
                        .size() >= 2,
                "empty toc/container must stay rejected");
    }

    /** Oracle: aggregate elements in DETAIL and a table in SUMMARY
     * are placement design errors, so a chart cannot repeat per row
     * and a table cannot print once by accident. */
    @Test
    void aggregatePlacementIsGuarded() {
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
        assertEquals(2, errors.stream()
                .filter(e -> "REPORT_ELEMENT_PLACEMENT"
                        .equals(e.code())).count(), errors.toString());
    }
}
