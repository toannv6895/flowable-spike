package com.example.spike.report;

import com.example.spike.report.api.ReportValidationError;
import com.example.spike.report.domain.JasperDesignCompiler;
import com.example.spike.report.domain.ReportDefinitionValidator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.sf.jasperreports.engine.JRElement;
import net.sf.jasperreports.engine.design.JRDesignBand;
import net.sf.jasperreports.engine.design.JasperDesign;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** G2-D case15: guilloche page background (schema + Jasper band). */
class ReportPageBackgroundTest {

    private static Map<String, Object> mm(double value) {
        return Map.of("value", value, "unit", "mm");
    }

    private static Map<String, Object> definition(
            Map<String, Object> pageExtra) {
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("size", "A4");
        page.put("orientation", "PORTRAIT");
        page.put("margins", Map.of("top", mm(10), "right", mm(10),
                "bottom", mm(10), "left", mm(10)));
        page.putAll(pageExtra);
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "guillocheInvoice");
        def.put("name", "Hoá đơn nền hoa văn");
        def.put("locale", "vi-VN");
        def.put("page", page);
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "invoice_line", "maxRows", 100,
                "fields", List.of(Map.of("key", "itemName",
                        "label", "Tên hàng", "type", "STRING"))));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(18), "elements", List.of(
                                Map.of("key", "t", "type", "TEXT",
                                        "x", mm(0), "y", mm(0),
                                        "width", mm(100),
                                        "height", mm(8),
                                        "text", "HÓA ĐƠN"))),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(8), "elements", List.of())));
        return def;
    }

    private static List<String> codes(Map<String, Object> def) {
        return new ReportDefinitionValidator().validate(def).stream()
                .map(ReportValidationError::code).toList();
    }

    @Test
    void guillochePageValidatesAndCompilesBackgroundBand()
            throws Exception {
        Map<String, Object> def = definition(Map.of(
                "backgroundPattern", "GUILLOCHE",
                "backgroundPatternColor", "#2f7fc4"));
        assertEquals(List.of(), codes(def));
        JasperDesign design = new JasperDesignCompiler().compile(def);
        // Full Jasper compile: background-band validation (band +
        // margins fit, elements inside) only fires here.
        assertNotNull(net.sf.jasperreports.engine
                .JasperCompileManager.compileReport(design));
        JRDesignBand background = (JRDesignBand) design.getBackground();
        assertNotNull(background);
        JRElement[] elements = background.getElements();
        // Frame (2) + petals (24) + rings + corner arcs.
        assertTrue(elements.length > 40,
                "elements=" + elements.length);
        // Jasper validation: background + margins fit the page and
        // every element stays inside the band (frame just inside
        // the printable area).
        assertEquals(design.getPageHeight() - design.getTopMargin()
                - design.getBottomMargin(), background.getHeight());
        for (JRElement element : elements) {
            assertTrue(element.getX() >= 0
                    && element.getY() >= 0
                    && element.getX() + element.getWidth()
                            <= design.getColumnWidth()
                    && element.getY() + element.getHeight()
                            <= background.getHeight(),
                    "element outside background band");
        }
    }

    @Test
    void noPatternLeavesBackgroundEmpty() throws Exception {
        Map<String, Object> def = definition(Map.of());
        assertEquals(List.of(), codes(def));
        JasperDesign design = new JasperDesignCompiler().compile(def);
        assertNull(design.getBackground());
    }

    @Test
    void unknownPatternAndBadColourFailClosed() {
        assertTrue(codes(definition(Map.of(
                "backgroundPattern", "STRIPES")))
                .contains("REPORT_PAGE_BACKGROUND"));
        assertTrue(codes(definition(Map.of(
                "backgroundPattern", "GUILLOCHE",
                "backgroundPatternColor", "blue")))
                .contains("REPORT_PAGE_BACKGROUND_COLOR"));
    }
}
