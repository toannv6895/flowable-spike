package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportJrxmlService;
import com.example.spike.report.domain.ReportDefinitionValidator;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;

/**
 * G2 product B seeded: section heading interleaved above its
 * table (multi-table sections) + summary-row style on the
 * first detail row. Native, flatten (incl. foreign second
 * table) and JRXML export share the contract; absent config
 * keeps legacy geometry. ORACLE_ONLY fixture; designer proof
 * is the case12 rebuild.
 */
class ReportSectionHeadingTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> col(String key,
            String label, double width) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(width));
        column.put("expression",
                Map.of("kind", "FIELD", "ref", key));
        return column;
    }

    private static Map<String, Object> tableEl(String key,
            String engine, String heading, boolean summary) {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("engine", engine);
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "NONE");
        if (heading != null) {
            table.put("sectionHeading", Map.of(
                    "text", heading, "bold", true,
                    "fontSizePt", 11, "heightMm", 6,
                    "spacingBeforeMm", 4, "spacingAfterMm", 2));
        }
        if (summary) {
            table.put("summaryRow", Map.of(
                    "backgroundColor", "#f5f0dc", "bold", true));
        }
        table.put("columns", List.of(
                col("label", "Nhom", 86),
                col("amount", "Tong", 100)));
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", "TABLE");
        element.put("x", mm(0));
        element.put("y", mm(0));
        element.put("width", mm(186));
        element.put("height", mm(6));
        element.put("table", table);
        return element;
    }

    private static Map<String, Object> def(String engine,
            int tables) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "g2prod-b-section");
        def.put("name", "g2prod-b-section");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(10), "right", mm(10),
                        "bottom", mm(10), "left", mm(10))));
        def.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE",
                "sourceKey", "day_summary",
                "maxRows", 1000,
                "fields", List.of(
                        Map.of("key", "label", "label", "Nhom",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Tong",
                                "type", "MONEY"))));
        List<Map<String, Object>> elements = new ArrayList<>();
        elements.add(tableEl("t1", engine, "Section One", true));
        if (tables > 1) {
            Map<String, Object> second = tableEl("t2", engine,
                    "Section Two", true);
            second.put("y", mm(40));
            elements.add(second);
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("key", "detail");
        detail.put("type", "DETAIL");
        detail.put("height", mm(6));
        detail.put("elements", elements);
        def.put("bands", List.of(detail));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(
                Map.of("label", "", "amount", BigDecimal.valueOf(-8085110)),
                Map.of("label", "Tong thu", "amount", BigDecimal.valueOf(1914890)),
                Map.of("label", "Tong chi", "amount", BigDecimal.valueOf(-10000000)));
    }

    private record Placed(String text, int page, int y,
            Color back, boolean bold, Color fore) {
    }

    private static List<Placed> placed(JasperPrint print) {
        List<Placed> out = new ArrayList<>();
        for (int p = 0; p < print.getPages().size(); p++) {
            collect(print.getPages().get(p).getElements(), p,
                    out);
        }
        return out;
    }

    private static void collect(List<JRPrintElement> elements,
            int page, List<Placed> out) {
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintFrame frame) {
                collect(frame.getElements(), page, out);
            } else if (element instanceof JRPrintText text
                    && text.getFullText() != null
                    && !text.getFullText().isBlank()) {
                out.add(new Placed(text.getFullText().strip(),
                        page, text.getY(), text.getBackcolor(),
                        text.isBold(), text.getForecolor()));
            }
        }
    }

    private static Placed find(List<Placed> placed, String text) {
        return placed.stream().filter(p -> p.text().equals(text))
                .findFirst().orElseThrow(() -> new AssertionError(
                        "missing " + text + " in " + placed));
    }

    @Test
    void ownDatasetSummaryRowStylesFirstRowOnly()
            throws Exception {
        // Regression: own-dataset table rows bypassed the
        // root __zebraIndex indexing, so the summary clone
        // never fired in the subdataset (case12 beige row
        // missing in PDF while the single-table test passed).
        Map<String, Object> def = def("NATIVE", 2);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> elements = (List<Map<String, Object>>)
                ((Map<String, Object>) ((List<?>) def.get("bands"))
                        .get(0)).get("elements");
        @SuppressWarnings("unchecked")
        Map<String, Object> spec2 = (Map<String, Object>)
                elements.get(1).get("table");
        spec2.put("dataset", Map.of(
                "sourceType", "RECORD_TYPE",
                "sourceKey", "day_summary_2", "maxRows", 1000,
                "fields", List.of(
                        Map.of("key", "label", "label", "Nhom",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Tong",
                                "type", "MONEY"))));
        Map<String, JasperReportRenderer.TableInput> tables =
                Map.of("t2", new JasperReportRenderer.TableInput(
                        List.of(
                                Map.of("label", "",
                                        "amount", BigDecimal.valueOf(1714890)),
                                Map.of("label", "Hoa don",
                                        "amount", BigDecimal.valueOf(1714890))),
                        Set.of()));
        List<Placed> placed = placed(renderer.fill(
                def, rows(), Map.of(), Set.of(), tables));
        Color beige = new Color(0xf5, 0xf0, 0xdc);
        List<Placed> ownAmounts = placed.stream()
                .filter(p -> p.text().equals("1.714.890"))
                .toList();
        assertEquals(2, ownAmounts.size(),
                "own-dataset rows: " + placed);
        assertEquals(beige, ownAmounts.get(0).back(),
                "first own row beige");
        assertTrue(ownAmounts.get(0).bold(),
                "first own row bold");
        assertFalse(beige.equals(ownAmounts.get(1).back()),
                "second own row not beige");
    }

    @Test
    void nativeHeadingsInterleaveMultiTable() throws Exception {
        List<Placed> placed = placed(renderer.fill(
                def("NATIVE", 2), rows(), Map.of()));
        Placed h1 = find(placed, "Section One");
        Placed h2 = find(placed, "Section Two");
        assertTrue(h1.bold(), "heading bold");
        // Order on the page: h1 < table1 header/rows < h2.
        List<Placed> headers = placed.stream()
                .filter(p -> p.text().equals("Nhom")).toList();
        assertEquals(2, headers.size(), "two table headers");
        // Native table cells carry frame-relative y; the
        // print element order is the flow order (heading
        // fields themselves carry absolute y).
        List<String> texts = placed.stream()
                .map(Placed::text).toList();
        assertTrue(texts.indexOf("Section One")
                < texts.indexOf("Nhom"),
                "h1 above table1: " + texts);
        assertTrue(texts.indexOf("Tong chi")
                < texts.indexOf("Section Two"),
                "table1 rows above h2: " + texts);
        assertTrue(texts.indexOf("Section Two")
                < texts.lastIndexOf("Nhom"),
                "h2 above table2: " + texts);
        assertTrue(h1.y() < h2.y(), "heading ys: " + placed);
    }

    @Test
    void summaryRowStylesFirstRowOnlyNative() throws Exception {
        List<Placed> placed = placed(renderer.fill(
                def("NATIVE", 1), rows(), Map.of()));
        Color beige = Color.decode("#f5f0dc");
        Placed first = placed.stream()
                .filter(p -> p.text().contains("8.085.110")
                        || p.text().contains("8,085,110"))
                .findFirst().orElseThrow(
                        () -> new AssertionError(placed.toString()));
        assertEquals(beige, first.back(), "summary beige");
        assertTrue(first.bold(), "summary bold");
        Placed second = find(placed, "Tong thu");
        assertFalse(beige.equals(second.back()),
                "second row not beige: " + second);
        assertFalse(second.bold(), "second row not bold");
    }

    @Test
    void flattenHeadingAboveHeaderAndSummaryFirstRow()
            throws Exception {
        List<Placed> placed = placed(renderer.fill(
                def("FLATTEN", 1), rows(), Map.of()));
        Placed heading = find(placed, "Section One");
        Placed header = find(placed, "Nhom");
        assertTrue(heading.y() < header.y(),
                "heading above column header: " + placed);
        Color beige = Color.decode("#f5f0dc");
        Placed first = placed.stream()
                .filter(p -> p.text().contains("8.085.110")
                        || p.text().contains("8,085,110"))
                .findFirst().orElseThrow(
                        () -> new AssertionError(placed.toString()));
        assertEquals(beige, first.back(), "flatten summary beige");
        assertTrue(first.bold(), "flatten summary bold");
        assertFalse(find(placed, "Tong thu").bold(),
                "flatten second row not bold");
    }

    @Test
    void flattenSecondTableHeadingInterleaves()
            throws Exception {
        List<Placed> placed = placed(renderer.fill(
                def("FLATTEN", 2), rows(), Map.of()));
        List<String> texts = placed.stream()
                .map(Placed::text).toList();
        assertTrue(texts.indexOf("Section One")
                < texts.indexOf("Section Two"),
                "section order: " + texts);
        // Heading two prints after table one's rows, not in a
        // summary band after everything (it precedes its own
        // header, which is the second Nhom).
        List<Placed> headers = placed.stream()
                .filter(p -> p.text().equals("Nhom")).toList();
        assertEquals(2, headers.size(), "two headers " + placed);
        Placed h2 = find(placed, "Section Two");
        assertTrue(h2.page() > headers.get(0).page()
                || h2.y() > headers.get(0).y(),
                "h2 after table1 header: " + placed);
    }

    @Test
    void flattenHeadingOnceHeaderRepeats() throws Exception {
        List<Map<String, Object>> many = new ArrayList<>();
        many.add(Map.of("label", "", "amount", BigDecimal.valueOf(1)));
        for (int i = 0; i < 80; i++) {
            many.add(Map.of("label", "Row " + i, "amount", BigDecimal.valueOf(i)));
        }
        List<Placed> placed = placed(renderer.fill(
                def("FLATTEN", 1), many, Map.of()));
        assertEquals(1, placed.stream()
                .filter(p -> p.text().equals("Section One"))
                .count(), "heading once");
        assertTrue(placed.stream()
                .filter(p -> p.text().equals("Nhom")).count() >= 2,
                "column header repeats: " + placed.size());
    }

    @Test
    void jrxmlCarriesHeadingAndSummaryStyle() throws Exception {
        ReportJrxmlService service = new ReportJrxmlService();
        for (String engine : List.of("NATIVE", "FLATTEN")) {
            String jrxml = service.exportJrxml(
                    def(engine, 1)).jrxml();
            assertTrue(jrxml.contains("Section One"),
                    engine + " jrxml heading");
            assertTrue(jrxml.toLowerCase().contains("f5f0dc"),
                    engine + " jrxml summary colour");
        }
    }

    @Test
    void validatorAcceptsValidRejectsInvalid() {
        assertEquals(List.of(),
                validator.validate(def("NATIVE", 2)).stream()
                        .map(e -> e.code() + "@" + e.path())
                        .toList());
        Map<String, Object> bad = def("NATIVE", 1);
        @SuppressWarnings("unchecked")
        Map<String, Object> table = (Map<String, Object>)
                ((Map<String, Object>) ((List<?>) ((Map<?, ?>)
                        ((List<?>) bad.get("bands")).get(0))
                        .get("elements")).get(0)).get("table");
        table.put("sectionHeading", Map.of(
                "text", " ", "color", "beige", "bogus", 1));
        table.put("summaryRow", Map.of(
                "backgroundColor", "#12345", "fontSizePt", 99));
        assertFalse(validator.validate(bad).isEmpty(),
                "invalid heading/summary rejected");
        Map<String, Object> dynamic = def("DYNAMICJASPER", 1);
        assertTrue(validator.validate(dynamic).stream()
                .anyMatch(e -> e.message().contains(
                        "Tiêu đề phần")),
                "dynamicjasper fail-closed: "
                        + validator.validate(dynamic));
    }
}
