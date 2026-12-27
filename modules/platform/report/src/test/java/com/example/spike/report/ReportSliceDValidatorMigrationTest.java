package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportFlowLayout;

import tools.jackson.databind.ObjectMapper;

/**
 * Slice D (2026-12-26): validator/migration/schema contract for
 * the flow-layout IR — overlap/placement/band-overflow, group
 * 3 levels, dynamic column, nested span, subtotal/crosstab
 * semantics, legacy migration idempotence at the render/save/
 * publish boundary, layout v2 + widthMode/shrinkPriority, and
 * fail-closed security/masking diagnostics.
 */
class ReportSliceDValidatorMigrationTest {

    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(double value) {
        Map<String, Object> length = new LinkedHashMap<>();
        length.put("value", value);
        length.put("unit", "mm");
        return length;
    }

    private static Map<String, Object> field(String key, String type) {
        Map<String, Object> field = new LinkedHashMap<>();
        field.put("key", key);
        field.put("label", key);
        field.put("type", type);
        return field;
    }

    private static Map<String, Object> element(String key, String type,
            double x, double y, double w, double h) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", type);
        element.put("x", mm(x));
        element.put("y", mm(y));
        element.put("width", mm(w));
        element.put("height", mm(h));
        return element;
    }

    private static Map<String, Object> text(String key, double x,
            double y, double w) {
        Map<String, Object> element = element(key, "TEXT", x, y, w, 6);
        element.put("text", key);
        return element;
    }

    private static Map<String, Object> column(String key, String ref,
            double width) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", key);
        column.put("width", mm(width));
        column.put("expression",
                new LinkedHashMap<>(Map.of("kind", "FIELD", "ref", ref)));
        return column;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> tableOf(
            Map<String, Object> def) {
        for (Map<String, Object> band
                : (List<Map<String, Object>>) def.get("bands")) {
            for (Map<String, Object> element : (List<Map<String, Object>>)
                    band.get("elements")) {
                if ("TABLE".equals(element.get("type"))) {
                    return (Map<String, Object>) element.get("table");
                }
            }
        }
        throw new IllegalStateException("no table");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> columnsOf(
            Map<String, Object> def) {
        return (List<Map<String, Object>>) tableOf(def).get("columns");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> bandsOf(
            Map<String, Object> def) {
        return (List<Map<String, Object>>) def.get("bands");
    }

    private static Map<String, Object> band(String key, String type,
            double height, List<Map<String, Object>> elements) {
        Map<String, Object> band = new LinkedHashMap<>();
        band.put("key", key);
        band.put("type", type);
        band.put("height", mm(height));
        band.put("elements", new ArrayList<>(elements));
        return band;
    }

    private static Map<String, Object> base() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "slice-d");
        def.put("name", "Slice D");
        def.put("locale", "vi-VN");
        Map<String, Object> margins = new LinkedHashMap<>();
        margins.put("top", mm(12));
        margins.put("right", mm(12));
        margins.put("bottom", mm(12));
        margins.put("left", mm(12));
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("size", "A4");
        page.put("orientation", "PORTRAIT");
        page.put("margins", margins);
        def.put("page", page);
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "sales_line");
        dataset.put("fields", new ArrayList<>(List.of(
                field("customer", "STRING"), field("region", "STRING"),
                field("channel", "STRING"), field("itemName", "STRING"),
                field("amount", "MONEY"))));
        def.put("dataset", dataset);
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("repeatHeader", true);
        table.put("columns", new ArrayList<>(List.of(
                column("itemName", "itemName", 110),
                column("amount", "amount", 76))));
        Map<String, Object> tableElement =
                element("lines", "TABLE", 0, 0, 186, 30);
        tableElement.put("table", table);
        def.put("bands", new ArrayList<>(List.of(
                band("title", "TITLE", 12,
                        List.of(text("titleText", 0, 0, 186))),
                band("detail", "DETAIL", 30, List.of(tableElement)))));
        return def;
    }

    private List<String> codes(Map<String, Object> def) {
        return validator.validate(def).stream()
                .map(ReportValidationError::code).toList();
    }

    @Test
    void baseIsValid() {
        assertEquals(List.of(), validator.validate(base()));
    }

    // ---------- layout v2 / migration fail-closed ----------

    @Test
    void unknownLayoutIsRejectedAndNeverDowngradedByMigration() {
        for (Object layout : List.of(
                Map.of("version", 99, "mode", "FLOW"),
                Map.of("version", 2.5, "mode", "FLOW"),
                Map.of("version", 2, "mode", "ABSOLUTE"),
                Map.of("version", 2, "mode", "FLOW", "extra", true),
                "FLOW")) {
            Map<String, Object> def = base();
            def.put("layout", layout);
            assertTrue(codes(def).contains("REPORT_LAYOUT_VERSION"),
                    String.valueOf(layout));
            Map<String, Object> migrated = ReportFlowLayout.migrate(def);
            assertEquals(layout, migrated.get("layout"),
                    "migration must not rewrite an unknown layout");
            assertTrue(codes(migrated)
                    .contains("REPORT_LAYOUT_VERSION"));
        }
    }

    @Test
    void unknownTopLevelAndBandKeysFailClosed() {
        Map<String, Object> def = base();
        def.put("groupz", List.of());
        assertTrue(codes(def).contains("REPORT_DEFINITION_PROPS"));
        Map<String, Object> def2 = base();
        bandsOf(def2).get(0).put("splitTypo", "PREVENT");
        assertTrue(codes(def2).contains("REPORT_BAND_PROPS"));
        Map<String, Object> def3 = base();
        bandsOf(def3).get(0).put("splitType", "WHENEVER");
        assertTrue(codes(def3).contains("REPORT_BAND_PROPS"));
        Map<String, Object> def4 = base();
        bandsOf(def4).get(0).put("breakBefore", "yes");
        assertTrue(codes(def4).contains("REPORT_BAND_PROPS"));
    }

    @Test
    void migrationIdempotentThricePreservesAndDoesNotMutate()
            throws Exception {
        Map<String, Object> def = base();
        columnsOf(def).get(1).put("groupFooterExpression",
                Map.of("kind", "FUNCTION", "function", "SUM", "args",
                        List.of(Map.of("kind", "FIELD",
                                "ref", "amount"))));
        def.put("groups", new ArrayList<>(List.of(
                new LinkedHashMap<>(Map.of("key", "byCustomer",
                        "field", "customer", "startNewPage", true)))));
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset =
                (Map<String, Object>) def.get("dataset");
        dataset.put("sort", List.of(Map.of("field", "customer",
                "direction", "ASC")));
        String before = new ObjectMapper().writeValueAsString(def);
        Map<String, Object> once = ReportFlowLayout.migrate(def);
        Map<String, Object> twice = ReportFlowLayout.migrate(once);
        Map<String, Object> thrice = ReportFlowLayout.migrate(twice);
        assertEquals(before,
                new ObjectMapper().writeValueAsString(def),
                "input definition must not be mutated");
        assertEquals(new ObjectMapper().writeValueAsString(once),
                new ObjectMapper().writeValueAsString(twice));
        assertEquals(new ObjectMapper().writeValueAsString(twice),
                new ObjectMapper().writeValueAsString(thrice));
        assertEquals("CONTENT", tableOf(once).get("widthMode"));
        // Absent engine inside the native capability gate
        // (sole detail table) stamps NATIVE, never FLATTEN.
        assertEquals("NATIVE", tableOf(once).get("engine"));
        assertEquals(List.of(), validator.validate(once));
        // Authored AUTHORED survives migration untouched.
        tableOf(def).put("widthMode", "AUTHORED");
        assertEquals("AUTHORED",
                tableOf(ReportFlowLayout.migrate(def))
                        .get("widthMode"));
    }

    // ---------- overlap / placement / band overflow ----------

    @Test
    void overlapCoversOpaqueContainerAndSinglePrintWhen() {
        // Text authored over the table in DETAIL.
        Map<String, Object> def = base();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> detailElements =
                (List<Map<String, Object>>) bandsOf(def).get(1)
                        .get("elements");
        detailElements.add(text("overTable", 10, 2, 50));
        assertTrue(codes(def).contains("REPORT_ELEMENT_OVERLAP"));

        // Container children overlapping each other.
        Map<String, Object> def2 = base();
        Map<String, Object> container =
                element("box", "CONTAINER", 0, 0, 100, 12);
        container.put("container", Map.of("children", List.of(
                text("a", 0, 0, 60), text("b", 30, 0, 60))));
        bandsOf(def2).set(0, band("title", "TITLE", 12,
                List.of(container)));
        assertTrue(codes(def2).contains("REPORT_ELEMENT_OVERLAP"));

        // One conditional over an unconditional element still
        // overlaps when the condition holds.
        Map<String, Object> def3 = base();
        Map<String, Object> conditional = text("cond", 0, 0, 100);
        conditional.put("printWhen", Map.of("kind", "LITERAL",
                "value", true));
        bandsOf(def3).set(0, band("title", "TITLE", 12,
                List.of(text("plain", 0, 0, 100), conditional)));
        assertTrue(codes(def3).contains("REPORT_ELEMENT_OVERLAP"));

        // Both conditional may be mutually exclusive; text over a
        // background shape is decoration, not overlap.
        Map<String, Object> def4 = base();
        Map<String, Object> c1 = text("c1", 0, 0, 100);
        c1.put("printWhen", Map.of("kind", "LITERAL", "value", true));
        Map<String, Object> c2 = text("c2", 0, 0, 100);
        c2.put("printWhen", Map.of("kind", "LITERAL", "value", false));
        bandsOf(def4).set(0, band("title", "TITLE", 12, List.of(
                element("bg", "SHAPE", 0, 0, 186, 12), c1, c2)));
        assertFalse(codes(def4).contains("REPORT_ELEMENT_OVERLAP"),
                codes(def4).toString());
    }

    @Test
    void bandOverflowHardInFlowLegacyMigrates() {
        Map<String, Object> def = base();
        bandsOf(def).set(0, band("title", "TITLE", 8,
                List.of(text("low", 0, 20, 100))));
        assertFalse(codes(def)
                        .contains("REPORT_ELEMENT_BAND_OVERFLOW"),
                "legacy migrates at the boundary");
        Map<String, Object> migrated = ReportFlowLayout.migrate(def);
        assertEquals(List.of(), validator.validate(migrated));
        Map<String, Object> flow = base();
        flow.put("layout", Map.of("version", 2, "mode", "FLOW"));
        bandsOf(flow).set(0, band("title", "TITLE", 8,
                List.of(text("low", 0, 20, 100))));
        assertTrue(codes(flow)
                .contains("REPORT_ELEMENT_BAND_OVERFLOW"));
    }

    @Test
    void tallSideElementDoesNotSwallowNextRowOnMigration() {
        // Catalog geometry: sparkline 97..122 beside map
        // 97..152, date authored at 124 under the sparkline.
        // Migration must not re-author the date over the
        // sparkline (which the overlap gate then rejects).
        Map<String, Object> def = base();
        Map<String, Object> spark =
                element("spark", "SPARKLINE", 0, 97, 90, 25);
        spark.put("sparkline", Map.of("categoryExpression",
                Map.of("kind", "FIELD", "ref", "region"),
                "valueExpression",
                Map.of("kind", "FIELD", "ref", "amount")));
        // Opaque tall stand-in with the map geometry: chart.
        Map<String, Object> chart =
                element("chart", "CHART", 96, 97, 90, 55);
        chart.put("chart", Map.of("chartType", "BAR",
                "categoryExpression",
                Map.of("kind", "FIELD", "ref", "region"),
                "valueExpression",
                Map.of("kind", "FIELD", "ref", "amount")));
        Map<String, Object> today =
                element("today", "DATE_TIME", 0, 124, 80, 7);
        today.put("format", "dd/MM/yyyy");
        bandsOf(def).add(band("summary", "SUMMARY", 155,
                List.of(spark, chart, today)));
        assertEquals(List.of(), validator.validate(def),
                validator.validate(def).toString());
        Map<String, Object> migrated = ReportFlowLayout.migrate(def);
        assertEquals(List.of(), validator.validate(migrated),
                validator.validate(migrated).toString());
    }

    // ---------- groups: 3 levels ----------

    private Map<String, Object> grouped(int levels) {
        Map<String, Object> def = base();
        List<String> fields = List.of("customer", "region", "channel",
                "itemName");
        List<Map<String, Object>> groups = new ArrayList<>();
        List<Map<String, Object>> sort = new ArrayList<>();
        for (int i = 0; i < levels; i++) {
            groups.add(new LinkedHashMap<>(Map.of(
                    "key", "g" + i, "field", fields.get(i))));
            sort.add(Map.of("field", fields.get(i),
                    "direction", "ASC"));
        }
        def.put("groups", groups);
        @SuppressWarnings("unchecked")
        Map<String, Object> dataset =
                (Map<String, Object>) def.get("dataset");
        dataset.put("sort", sort);
        return def;
    }

    @Test
    void threeGroupsValidFourRejectedDuplicateFieldAndBand() {
        assertEquals(List.of(), validator.validate(grouped(3)));
        assertTrue(codes(grouped(4)).contains("REPORT_GROUP_LIMIT"));

        Map<String, Object> dupField = grouped(2);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> groups =
                (List<Map<String, Object>>) dupField.get("groups");
        groups.get(1).put("field", "customer");
        assertTrue(codes(dupField).contains("REPORT_GROUP_FIELD"));

        Map<String, Object> dupBand = grouped(1);
        Map<String, Object> header1 =
                band("gh1", "GROUP_HEADER", 8, List.of());
        header1.put("groupKey", "g0");
        Map<String, Object> header2 =
                band("gh2", "GROUP_HEADER", 8, List.of());
        header2.put("groupKey", "g0");
        bandsOf(dupBand).add(header1);
        bandsOf(dupBand).add(header2);
        assertTrue(codes(dupBand).contains("REPORT_BAND_DUPLICATE"));
    }

    // ---------- widthMode / shrinkPriority / dynamic / span ----------

    @Test
    void shrinkPriorityAndAlignContracts() {
        for (Object bad : List.of(3, -1, 1.5, "2")) {
            Map<String, Object> def = base();
            columnsOf(def).get(0).put("shrinkPriority", bad);
            assertTrue(codes(def).contains("REPORT_TABLE_PROPS"),
                    String.valueOf(bad));
        }
        for (Object good : List.of(0, 1, 2)) {
            Map<String, Object> def = base();
            columnsOf(def).get(0).put("shrinkPriority", good);
            assertEquals(List.of(), validator.validate(def));
        }
        Map<String, Object> def = base();
        columnsOf(def).get(0).put("align", 42);
        assertTrue(codes(def).contains("REPORT_TABLE_PROPS"));
        Map<String, Object> def2 = base();
        tableOf(def2).put("widthMode", "MAGIC");
        assertTrue(codes(def2).contains("REPORT_TABLE_PROPS"));
    }

    @Test
    void dynamicColumnExactShapeAndVisible() {
        Map<String, Object> def = base();
        Map<String, Object> dynamic = column("dyn", "*", 30);
        dynamic.put("dynamic", true);
        tableOf(def).put("overflowPolicy", "SHRINK_PROPORTIONAL");
        columnsOf(def).add(dynamic);
        assertEquals(List.of(), validator.validate(def));

        Map<String, Object> extra = base();
        Map<String, Object> dynamic2 = column("dyn", "*", 30);
        dynamic2.put("dynamic", true);
        @SuppressWarnings("unchecked")
        Map<String, Object> expr = (Map<String, Object>)
                dynamic2.get("expression");
        expr.put("args", List.of());
        columnsOf(extra).add(dynamic2);
        assertTrue(codes(extra).contains("REPORT_TABLE_PROPS"));

        Map<String, Object> hidden = base();
        Map<String, Object> dynamic3 = column("dyn", "*", 30);
        dynamic3.put("dynamic", true);
        dynamic3.put("visible", false);
        columnsOf(hidden).add(dynamic3);
        assertTrue(codes(hidden).contains("REPORT_TABLE_PROPS"));
    }

    @Test
    void nestedSpanDepthAndDuplicateLeafAndDetailSpan() {
        Map<String, Object> def = base();
        Map<String, Object> inner = new LinkedHashMap<>(Map.of(
                "key", "inner", "label", "Inner",
                "children", List.of("itemName", "amount")));
        Map<String, Object> middle = new LinkedHashMap<>(Map.of(
                "key", "middle", "label", "Middle",
                "children", List.of(inner)));
        Map<String, Object> outer = new LinkedHashMap<>(Map.of(
                "key", "outer", "label", "Outer",
                "children", List.of(middle)));
        tableOf(def).put("columnGroups", List.of(outer));
        assertEquals(List.of(), validator.validate(def));

        Map<String, Object> tooDeep = base();
        Map<String, Object> level4 = new LinkedHashMap<>(Map.of(
                "key", "l4", "label", "L4",
                "children", List.of("itemName")));
        Map<String, Object> level3 = new LinkedHashMap<>(Map.of(
                "key", "l3", "label", "L3",
                "children", List.of(level4)));
        Map<String, Object> level2 = new LinkedHashMap<>(Map.of(
                "key", "l2", "label", "L2",
                "children", List.of(level3)));
        Map<String, Object> level1 = new LinkedHashMap<>(Map.of(
                "key", "l1", "label", "L1",
                "children", List.of(level2)));
        tableOf(tooDeep).put("columnGroups", List.of(level1));
        assertTrue(codes(tooDeep).contains("REPORT_TABLE_PROPS")
                || codes(tooDeep).contains("REPORT_TABLE_LAYOUT"),
                codes(tooDeep).toString());

        Map<String, Object> dupLeaf = base();
        tableOf(dupLeaf).put("columnGroups", List.of(
                Map.of("key", "ga", "label", "A",
                        "children", List.of("itemName")),
                Map.of("key", "gb", "label", "B",
                        "children", List.of("itemName", "amount"))));
        assertTrue(codes(dupLeaf).contains("REPORT_TABLE_LAYOUT"),
                codes(dupLeaf).toString());

        Map<String, Object> span = base();
        columnsOf(span).get(0).put("colSpan", 2);
        // S4 fail-closed: detail span > 1 is refused at save
        // for every engine (native wrapper dropped covered
        // columns); header spans use columnGroups instead.
        assertTrue(codes(span)
                .contains("REPORT_TABLE_SPAN_UNSUPPORTED"));
        tableOf(span).put("engine", "FLATTEN");
        assertTrue(codes(span)
                .contains("REPORT_TABLE_SPAN_UNSUPPORTED"));
        tableOf(span).put("engine", "NATIVE");
        assertTrue(codes(span)
                .contains("REPORT_TABLE_SPAN_UNSUPPORTED"));
    }

    // ---------- subtotal / crosstab semantics ----------

    @Test
    void groupSubtotalDormantWithoutGroupPrintsWithGroup() {
        Map<String, Object> def = base();
        columnsOf(def).get(1).put("groupFooterExpression",
                Map.of("kind", "FUNCTION", "function", "SUM", "args",
                        List.of(Map.of("kind", "FIELD",
                                "ref", "amount"))));
        // Dormant template config: columns reused without
        // grouping validate clean; the subtotal emits only
        // when a group exists (established contract).
        assertEquals(List.of(), validator.validate(def));
        Map<String, Object> grouped = grouped(1);
        columnsOf(grouped).get(1).put("groupFooterExpression",
                Map.of("kind", "FUNCTION", "function", "SUM", "args",
                        List.of(Map.of("kind", "FIELD",
                                "ref", "amount"))));
        assertEquals(List.of(), validator.validate(grouped));
    }

    private Map<String, Object> crosstab(Map<String, Object> spec) {
        Map<String, Object> def = base();
        Map<String, Object> element =
                element("cross", "CROSSTAB", 0, 0, 186, 40);
        element.put("crosstab", spec);
        bandsOf(def).add(band("summary", "SUMMARY", 40,
                List.of(element)));
        return def;
    }

    private static Map<String, Object> crosstabSpec() {
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("rowField", "region");
        spec.put("columnField", "channel");
        spec.put("measureField", "amount");
        spec.put("aggregation", "SUM");
        return spec;
    }

    @Test
    void crosstabSemanticsFailClosed() {
        assertEquals(List.of(),
                validator.validate(crosstab(crosstabSpec())));
        Map<String, Object> noAgg = crosstabSpec();
        noAgg.remove("aggregation");
        assertTrue(codes(crosstab(noAgg))
                .contains("REPORT_CROSSTAB_AGGREGATION"));
        Map<String, Object> badAgg = crosstabSpec();
        badAgg.put("aggregation", 42);
        assertTrue(codes(crosstab(badAgg))
                .contains("REPORT_CROSSTAB_AGGREGATION"));
        Map<String, Object> selfMeasure = crosstabSpec();
        selfMeasure.put("measureField", "region");
        assertTrue(codes(crosstab(selfMeasure))
                .contains("REPORT_CROSSTAB_FIELDS"));
        Map<String, Object> countSelf = crosstabSpec();
        countSelf.put("measureField", "region");
        countSelf.put("aggregation", "COUNT");
        assertFalse(codes(crosstab(countSelf))
                .contains("REPORT_CROSSTAB_FIELDS"),
                codes(crosstab(countSelf)).toString());
        Map<String, Object> badTotals = crosstabSpec();
        badTotals.put("showTotals", "yes");
        assertTrue(codes(crosstab(badTotals))
                .contains("REPORT_CROSSTAB_PROPS"));
        Map<String, Object> badFormat = crosstabSpec();
        badFormat.put("format", 42);
        assertTrue(codes(crosstab(badFormat))
                .contains("REPORT_FORMAT"));
    }

    @Test
    void sensitiveMeasureCannotFeedCrosstabOrSubtotal() {
        Map<String, Object> def = crosstab(crosstabSpec());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fields = (List<Map<String, Object>>)
                ((Map<String, Object>) def.get("dataset"))
                        .get("fields");
        fields.get(4).put("sensitive", true);
        assertTrue(codes(def).contains("REPORT_TAINT_AGGREGATE"),
                codes(def).toString());

        Map<String, Object> subtotal = grouped(1);
        columnsOf(subtotal).get(1).put("groupFooterExpression",
                Map.of("kind", "FUNCTION", "function", "SUM", "args",
                        List.of(Map.of("kind", "FIELD",
                                "ref", "amount"))));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fields2 =
                (List<Map<String, Object>>)
                        ((Map<String, Object>) subtotal.get("dataset"))
                                .get("fields");
        fields2.get(4).put("sensitive", true);
        assertTrue(codes(subtotal).contains("REPORT_TAINT_AGGREGATE"),
                codes(subtotal).toString());
    }

    // ---------- sensitive diagnostics ----------

    @Test
    void diagnosticsDoNotEchoAuthoredValues() {
        String authoredValue = "AUTHORED-VALUE-" + "x".repeat(200);
        Map<String, Object> def = base();
        bandsOf(def).set(0, band("title", "TITLE", 12,
                List.of(text(authoredValue, 0, 0, 100))));
        for (ReportValidationError error : validator.validate(def)) {
            assertFalse(error.message().contains(authoredValue),
                    error.toString());
        }
        Map<String, Object> def2 = base();
        def2.put(authoredValue, true);
        for (ReportValidationError error : validator.validate(def2)) {
            assertFalse(error.message().contains(authoredValue),
                    error.toString());
        }
        Map<String, Object> def3 = base();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> detailElements =
                (List<Map<String, Object>>) bandsOf(def3).get(1)
                        .get("elements");
        detailElements.add(text("overTable", 10, 2, 50));
        for (ReportValidationError error : validator.validate(def3)) {
            assertFalse(error.message().contains("lines"),
                    "overlap message must not name the other element: "
                            + error);
        }
    }
}
