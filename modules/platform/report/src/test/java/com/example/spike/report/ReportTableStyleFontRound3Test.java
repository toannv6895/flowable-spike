package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportFlowLayout;

/** Round3 bench blocker seeded: fit-to-page writes
 *  table.style.fontSizePt; schema/validator must accept it as the
 *  table default cell font (6-24pt), migrate stamps it into
 *  columns without a cell font, column defs still override. */
class ReportTableStyleFontRound3Test {

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> definition(double fontPt) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", "itemName");
        column.put("label", "Tên hàng");
        column.put("width", mm(100));
        column.put("expression",
                Map.of("kind", "FIELD", "ref", "itemName"));
        Map<String, Object> column2 = new LinkedHashMap<>(column);
        column2.put("key", "qty");
        column2.put("label", "Số lượng");
        column2.put("width", mm(86));
        column2.put("expression", Map.of("kind", "FIELD", "ref", "qty"));
        column2.put("cell", Map.of("fontSizePt", 8));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("key", "lines");
        table.put("type", "TABLE");
        table.put("x", mm(0));
        table.put("y", mm(0));
        table.put("width", mm(186));
        table.put("height", mm(6));
        table.put("table", Map.of("engine", "FLATTEN",
                "repeatHeader", true,
                "style", Map.of("borderPreset", "GRID",
                        "fontSizePt", fontPt),
                "columns", List.of(column, column2)));
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "table-font");
        def.put("name", "Table font");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4", "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "invoice", "maxRows", 10000,
                "fields", List.of(
                        Map.of("key", "itemName", "label", "Tên hàng",
                                "type", "STRING"),
                        Map.of("key", "qty", "label", "Số lượng",
                                "type", "NUMBER"))));
        def.put("bands", List.of(Map.of("key", "detail",
                "type", "DETAIL", "height", mm(6),
                "elements", List.of(table))));
        return def;
    }

    @Test
    void fitToPageTableFontValidatesAndStampsCells() {
        Map<String, Object> def = definition(13.5);
        var errors = new ReportDefinitionValidator().validate(def);
        assertTrue(errors.isEmpty(), errors.toString());
        Map<String, Object> migrated = ReportFlowLayout.migrate(def);
        Map<String, Object> band = (Map<String, Object>) ((List<?>)
                migrated.get("bands")).get(0);
        Map<String, Object> element = (Map<String, Object>) ((List<?>)
                band.get("elements")).get(0);
        Map<String, Object> table = (Map<String, Object>)
                element.get("table");
        List<?> columns = (List<?>) table.get("columns");
        Map<String, Object> first = (Map<String, Object>) columns.get(0);
        Map<String, Object> cell = (Map<String, Object>) first.get("cell");
        assertEquals(13.5,
                ((Number) cell.get("fontSizePt")).doubleValue(), 0.001);
        Map<String, Object> second = (Map<String, Object>) columns.get(1);
        Map<String, Object> cell2 = (Map<String, Object>)
                second.get("cell");
        assertEquals(8, ((Number) cell2.get("fontSizePt")).intValue(),
                "column cell font overrides table default");
    }

    @Test
    void outOfRangeTableFontFailsClosed() {
        for (double bad : new double[] {5, 25}) {
            var errors = new ReportDefinitionValidator()
                    .validate(definition(bad));
            assertTrue(errors.stream().anyMatch(e -> e.path()
                    .endsWith(".table.style.fontSizePt")),
                    bad + " -> " + errors);
        }
    }
}
