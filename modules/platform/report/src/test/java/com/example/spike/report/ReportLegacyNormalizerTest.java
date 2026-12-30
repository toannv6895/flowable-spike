package com.example.spike.report;

import com.example.spike.report.domain.ReportFlowLayout;
import com.example.spike.report.domain.ReportLegacyNormalizer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Seeded legacy-duplicate round-trip (Robert-1d, ledger B1 /
 * B4-residual / B7 / B8 / B9): every duplicate pair collapses to
 * its canonical spelling with the consumer-visible value kept,
 * normalising twice is a no-op, and the authored input map is
 * never mutated.
 */
class ReportLegacyNormalizerTest {

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> element(
            String key, String type, Map<String, Object> extra) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", type);
        element.put("x", mm(0));
        element.put("y", mm(0));
        element.put("width", mm(50));
        element.put("height", mm(8));
        element.putAll(extra);
        return element;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> bag(
            Map<String, Object> element, String key) {
        return (Map<String, Object>) element.get(key);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> elements(
            Map<String, Object> definition) {
        Map<String, Object> band = ((List<Map<String, Object>>)
                definition.get("bands")).get(0);
        return (List<Map<String, Object>>) band.get("elements");
    }

    private static Map<String, Object> definition(
            List<Map<String, Object>> elements,
            List<Map<String, Object>> styles) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "legacy");
        def.put("name", "Legacy");
        if (styles != null) {
            def.put("styles", new ArrayList<>(styles));
        }
        Map<String, Object> band = new LinkedHashMap<>();
        band.put("key", "detail");
        band.put("type", "DETAIL");
        band.put("height", mm(40));
        band.put("elements", new ArrayList<>(elements));
        def.put("bands", List.of(band));
        return def;
    }

    @Test
    void containerBagsMergeIntoChildrenWithoutLoss() {
        Map<String, Object> childA = element("a", "TEXT",
                Map.of("text", "A"));
        Map<String, Object> childB = element("b", "TEXT",
                Map.of("text", "B"));
        Map<String, Object> childBDup = element("b", "TEXT",
                Map.of("text", "B legacy copy"));
        Map<String, Object> container = element("box", "CONTAINER",
                Map.of("container", new LinkedHashMap<>(Map.of(
                        "children", List.of(childA, childB),
                        "elements", List.of(childBDup,
                                element("c", "TEXT",
                                        Map.of("text", "C")))))));
        Map<String, Object> out = ReportLegacyNormalizer.normalize(
                definition(List.of(container), null));
        Map<String, Object> bag = bag(elements(out).get(0),
                "container");
        assertFalse(bag.containsKey("elements"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> children =
                (List<Map<String, Object>>) bag.get("children");
        assertEquals(List.of("a", "b", "c"), children.stream()
                .map(child -> child.get("key")).toList());
        assertEquals("B", children.get(1).get("text"),
                "children bag wins the duplicate key");
    }

    @Test
    void containerEmptyChildrenTakesElements() {
        Map<String, Object> container = element("box", "CONTAINER",
                Map.of("container", new LinkedHashMap<>(Map.of(
                        "children", List.of(),
                        "elements", List.of(element("only", "TEXT",
                                Map.of("text", "Only")))))));
        Map<String, Object> out = ReportLegacyNormalizer.normalize(
                definition(List.of(container), null));
        Map<String, Object> bag = bag(elements(out).get(0),
                "container");
        assertFalse(bag.containsKey("elements"));
        assertEquals(1, ((List<?>) bag.get("children")).size());
    }

    @Test
    void tableHeaderModeIsCanonical() {
        Map<String, Object> legacyFalse = element("t1", "TABLE",
                Map.of("table", new LinkedHashMap<>(Map.of(
                        "repeatHeader", false,
                        "columns", List.of()))));
        Map<String, Object> both = element("t2", "TABLE",
                Map.of("table", new LinkedHashMap<>(Map.of(
                        "repeatHeader", true,
                        "headerMode", "NONE",
                        "columns", List.of()))));
        Map<String, Object> absent = element("t3", "TABLE",
                Map.of("table", new LinkedHashMap<>(Map.of(
                        "columns", List.of()))));
        Map<String, Object> out = ReportLegacyNormalizer.normalize(
                definition(List.of(legacyFalse, both, absent), null));
        List<Map<String, Object>> tables = elements(out);
        assertEquals("FIRST",
                bag(tables.get(0), "table").get("headerMode"));
        assertEquals("NONE",
                bag(tables.get(1), "table").get("headerMode"),
                "headerMode wins over repeatHeader");
        assertEquals("REPEAT",
                bag(tables.get(2), "table").get("headerMode"));
        for (Map<String, Object> table : tables) {
            assertFalse(bag(table, "table")
                    .containsKey("repeatHeader"));
        }
    }

    @Test
    void checkboxLegacyTextBecomesLabel() {
        Map<String, Object> legacyOnly = element("c1", "CHECKBOX",
                Map.of("text", "Đã thanh toán"));
        Map<String, Object> both = element("c2", "CHECKBOX",
                Map.of("text", "legacy",
                        "checkbox", new LinkedHashMap<>(
                                Map.of("label", "Canonical"))));
        Map<String, Object> out = ReportLegacyNormalizer.normalize(
                definition(List.of(legacyOnly, both), null));
        List<Map<String, Object>> boxes = elements(out);
        assertEquals("Đã thanh toán",
                bag(boxes.get(0), "checkbox").get("label"));
        assertFalse(boxes.get(0).containsKey("text"));
        assertEquals("Canonical",
                bag(boxes.get(1), "checkbox").get("label"));
        assertFalse(boxes.get(1).containsKey("text"));
    }

    @Test
    void imageFitConvertsToSizing() {
        Map<String, Object> fitOnly = element("i1", "IMAGE",
                Map.of("image", new LinkedHashMap<>(
                        Map.of("fit", "FILL"))));
        Map<String, Object> both = element("i2", "IMAGE",
                Map.of("image", new LinkedHashMap<>(Map.of(
                        "fit", "CONTAIN", "sizing", "CLIP"))));
        Map<String, Object> out = ReportLegacyNormalizer.normalize(
                definition(List.of(fitOnly, both), null));
        List<Map<String, Object>> images = elements(out);
        assertEquals("STRETCH",
                bag(images.get(0), "image").get("sizing"));
        assertFalse(bag(images.get(0), "image").containsKey("fit"));
        assertEquals("CLIP",
                bag(images.get(1), "image").get("sizing"),
                "sizing wins over fit");
        assertFalse(bag(images.get(1), "image").containsKey("fit"));
    }

    @Test
    void elementAlignMaterialisesClonedStyle() {
        Map<String, Object> shared = new LinkedHashMap<>(Map.of(
                "key", "body", "align", "LEFT", "fontSizePt", 11));
        Map<String, Object> legacy = element("title", "TEXT",
                Map.of("text", "Tiêu đề", "align", "CENTER",
                        "styleKey", "body"));
        Map<String, Object> sibling = element("note", "TEXT",
                Map.of("text", "Ghi chú", "styleKey", "body"));
        Map<String, Object> sameAlign = element("foot", "TEXT",
                Map.of("text", "Chân", "align", "LEFT",
                        "styleKey", "body"));
        Map<String, Object> out = ReportLegacyNormalizer.normalize(
                definition(List.of(legacy, sibling, sameAlign),
                        List.of(shared)));
        List<Map<String, Object>> els = elements(out);
        assertFalse(els.get(0).containsKey("align"));
        assertEquals("body_title", els.get(0).get("styleKey"));
        assertEquals("body", els.get(1).get("styleKey"),
                "sibling keeps the shared style");
        assertFalse(els.get(2).containsKey("align"));
        assertEquals("body", els.get(2).get("styleKey"),
                "align already in style needs no clone");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> styles =
                (List<Map<String, Object>>) out.get("styles");
        assertEquals(2, styles.size());
        assertEquals("LEFT", styles.get(0).get("align"),
                "shared style never mutated");
        assertEquals("CENTER", styles.get(1).get("align"));
        assertEquals(11, styles.get(1).get("fontSizePt"),
                "clone keeps the rest of the style");
    }

    @Test
    void roundTripIsIdempotentAndInputUntouched() {
        Map<String, Object> container = element("box", "CONTAINER",
                Map.of("container", new LinkedHashMap<>(Map.of(
                        "elements", List.of(element("inner",
                                "CHECKBOX",
                                Map.of("text", "Trong khung")))))));
        Map<String, Object> def = definition(List.of(container,
                element("t", "TABLE", Map.of("table",
                        new LinkedHashMap<>(Map.of(
                                "repeatHeader", false,
                                "columns", List.of())))),
                element("img", "IMAGE", Map.of("image",
                        new LinkedHashMap<>(
                                Map.of("fit", "CONTAIN"))))),
                null);
        Map<String, Object> once =
                ReportLegacyNormalizer.normalize(def);
        Map<String, Object> twice =
                ReportLegacyNormalizer.normalize(once);
        assertEquals(once, twice, "normalise is idempotent");
        // Authored input still carries every legacy spelling.
        assertTrue(bag(elements(def).get(0), "container")
                .containsKey("elements"));
        assertTrue(bag(elements(def).get(1), "table")
                .containsKey("repeatHeader"));
        assertTrue(bag(elements(def).get(2), "image")
                .containsKey("fit"));
        // Migration (the save boundary) normalises too.
        Map<String, Object> migrated = ReportFlowLayout.migrate(def);
        assertFalse(bag(elements(migrated).get(0), "container")
                .containsKey("elements"));
        assertEquals("FIRST", bag(elements(migrated).get(1),
                "table").get("headerMode"));
        assertEquals("FIT_PROPORTIONAL",
                bag(elements(migrated).get(2), "image")
                        .get("sizing"));
    }
}
