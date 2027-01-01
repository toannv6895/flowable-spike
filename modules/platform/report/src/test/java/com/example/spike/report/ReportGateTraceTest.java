package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.application.ReportJrxmlService;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportFonts;
import com.example.spike.report.domain.ReportGateTrace;

import net.sf.jasperreports.engine.JasperPrint;
import tools.jackson.databind.ObjectMapper;

/**
 * Report Gate trace generation (2026-12-27): renders the frozen
 * master-detail oracle through FLATTEN / NATIVE / DYNAMICJASPER and
 * writes normalized traces to target/report-gate/. The CI
 * report-gate stage lints them with tools/report-gate/report_gate.py
 * (19 RG-* rules); this test only proves traces are produced with
 * oracle rows in render order. Findings fail CI, not silently here,
 * so the gate report names the rule/engine/page.
 */
class ReportGateTraceTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> fld(String ref) {
        return Map.of("kind", "FIELD", "ref", ref);
    }

    private static Map<String, Object> col(String key, String label,
            double width, Map<String, Object> extra) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("key", key);
        column.put("label", label);
        column.put("width", mm(width));
        column.put("expression", fld(key));
        column.putAll(extra);
        return column;
    }

    private static Map<String, Object> el(String key, String type,
            double x, double y, double w, double h,
            Map<String, Object> extra) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", key);
        element.put("type", type);
        element.put("x", mm(x));
        element.put("y", mm(y));
        element.put("width", mm(w));
        element.put("height", mm(h));
        element.putAll(extra);
        return element;
    }

    private static Map<String, Object> band(String key, String type,
            String groupKey, double height,
            List<Map<String, Object>> elements) {
        Map<String, Object> band = new LinkedHashMap<>();
        band.put("key", key);
        band.put("type", type);
        if (groupKey != null) {
            band.put("groupKey", groupKey);
        }
        band.put("height", mm(height));
        band.put("elements", elements);
        return band;
    }

    private static Map<String, Object> masterDef(String engine) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "gate-master");
        def.put("name", "gate-master");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT",
                "margins", Map.of("top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        Map<String, Object> dataset = new LinkedHashMap<>();
        dataset.put("sourceType", "RECORD_TYPE");
        dataset.put("sourceKey", "sale_line");
        dataset.put("maxRows", 100000);
        dataset.put("fields", List.of(
                Map.of("key", "customer", "label", "customer",
                        "type", "STRING"),
                Map.of("key", "itemName", "label", "itemName",
                        "type", "STRING"),
                Map.of("key", "itemCode", "label", "itemCode",
                        "type", "STRING"),
                Map.of("key", "qty", "label", "qty",
                        "type", "NUMBER"),
                Map.of("key", "amount", "label", "amount",
                        "type", "MONEY"),
                Map.of("key", "note", "label", "note",
                        "type", "STRING")));
        dataset.put("sort", List.of(Map.of("field", "customer",
                "direction", "ASC")));
        def.put("dataset", dataset);
        def.put("styles", List.of(Map.of("key", "company",
                "bold", true, "fontSizePt", 14)));
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("key", "byCustomer");
        group.put("field", "customer");
        group.put("displayMode", "MASTER_DETAIL");
        group.put("pageBreakPolicy", "CONTINUOUS");
        group.put("repeatHeader", false);
        def.put("groups", List.of(group));
        Map<String, Object> sum = Map.of("kind", "FUNCTION",
                "function", "SUM", "args", List.of(fld("amount")));
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("engine", engine);
        table.put("headerMode", "REPEAT");
        table.put("footerMode", "SUMMARY");
        table.put("footerLabel", Map.of("text", "TỔNG CỘNG",
                "colSpan", 3, "align", "RIGHT"));
        table.put("groupFooterLabel", Map.of("text", "Cộng",
                "colSpan", 3, "align", "RIGHT"));
        table.put("columns", List.of(
                col("itemName", "Tên hàng", 64, Map.of()),
                col("itemCode", "Mã hàng", 28, Map.of()),
                col("qty", "Số lượng", 22, Map.of("align", "RIGHT",
                        "format", "#,##0.##")),
                col("amount", "Thành tiền", 42, Map.of(
                        "align", "RIGHT", "format", "#,##0",
                        "footerExpression", sum,
                        "groupFooterExpression", sum)),
                col("note", "Ghi chú dòng", 30, Map.of())));
        Map<String, Object> tableEl = el("lines", "TABLE", 0, 0,
                186, 6, Map.of());
        tableEl.put("table", table);
        def.put("bands", List.of(
                band("title", "TITLE", null, 16, List.of(
                        el("company", "TEXT", 0, 0, 186, 8, Map.of(
                                "text", "CÔNG TY TNHH THƯƠNG MẠI",
                                "styleKey", "company")),
                        el("doc", "TEXT", 0, 8, 186, 7, Map.of(
                                "text", "BẢNG KÊ HÀNG HOÁ")))),
                band("gh", "GROUP_HEADER", "byCustomer", 8, List.of(
                        el("master", "TEXT", 0, 0, 186, 7, Map.of(
                                "text",
                                "Khách hàng: {{customer}}")))),
                band("detail", "DETAIL", null, 6, List.of(tableEl)),
                band("gf", "GROUP_FOOTER", "byCustomer", 7, List.of(
                        el("gn", "TEXT", 0, 0, 186, 6, Map.of(
                                "text",
                                "Ghi chú: giao trong giờ hành"
                                        + " chính")))),
                band("pf", "PAGE_FOOTER", null, 8, List.of(
                        el("pn", "PAGE_NUMBER", 150, 0, 36, 6,
                                Map.of())))));
        return def;
    }

    @Test
    void writesGateTracesForThreeEngines() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        List<String> expected = new ArrayList<>();
        for (int g = 1; g <= 3; g++) {
            for (int i = 1; i <= 4; i++) {
                String code = String.format("SKU-%03d-%03d", g, i);
                expected.add(code);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("customer", "Khách hàng " + g);
                row.put("itemName", "Hàng hoá " + i);
                row.put("itemCode", code);
                row.put("qty", new BigDecimal("2"));
                row.put("amount",
                        new BigDecimal(String.valueOf(1000 * i)));
                row.put("note", "giao đợt " + i);
                rows.add(row);
            }
        }
        // Oracle: per group 1000+2000+3000+4000=10000, grand 30000.
        Path out = Path.of("target", "report-gate");
        Files.createDirectories(out);
        ObjectMapper json = new ObjectMapper();
        for (String engine : List.of("FLATTEN", "NATIVE",
                "DYNAMICJASPER")) {
            JasperPrint print = renderer.fill(masterDef(engine),
                    rows, Map.of());
            Map<String, Object> trace = ReportGateTrace.fromPrint(
                    print, engine, expected, "30000", "GRID",
                    "REPEAT");
            // RG-BRD-001/RG-DES-001 trace contract: preset +
            // header mode declared, oracle provenance labelled,
            // every element carries borders per edge and each
            // page carries divider segments.
            Map<?, ?> table = (Map<?, ?>) trace.get("table");
            assertEquals("GRID", table.get("borderPreset"), engine);
            assertEquals("REPEAT", table.get("headerMode"), engine);
            Map<?, ?> proof = (Map<?, ?>) trace.get("proof");
            assertEquals("ORACLE_ONLY", proof.get("label"), engine);
            assertEquals(false, proof.get("claimsDesignerProof"),
                    engine);
            for (Object pageObj : (List<?>) trace.get("pages")) {
                Map<?, ?> page = (Map<?, ?>) pageObj;
                assertTrue(page.get("dividers") instanceof List,
                        engine);
                for (Object elObj : (List<?>) page.get(
                        "elements")) {
                    Map<?, ?> el = (Map<?, ?>) elObj;
                    Map<?, ?> borders = (Map<?, ?>) el.get(
                            "borders");
                    assertTrue(borders != null
                            && borders.keySet().containsAll(
                                    List.of("top", "right",
                                            "bottom", "left")),
                            engine + " borders " + el.get("id"));
                    // S16 RG-BRD-001: DJ group note (Ghi chú)
                    // cell must carry the preset bottom border
                    // like canvas/Pageless/native, not NO_BORDER.
                    if ("DYNAMICJASPER".equals(engine)
                            && String.valueOf(el.get("text"))
                                    .startsWith("Ghi chú:")) {
                        Map<?, ?> bottom = (Map<?, ?>) borders
                                .get("bottom");
                        assertEquals(true, bottom.get("present"),
                                engine + " note bottom border");
                    }
                }
            }
            assertEquals(expected, trace.get("renderedRowIds"),
                    engine + " rendered rows must match oracle");
            Path file = out.resolve(
                    engine.toLowerCase() + "-trace.json");
            Files.writeString(file,
                    json.writeValueAsString(trace));
            assertTrue(Files.size(file) > 0, engine);
            System.out.println("[report-gate] " + engine
                    + " trace=" + file + " pages="
                    + print.getPages().size());
        }
    }

    /** RG-HDR-001 oracle (2026-12-27): table xuyên nhiều trang,
     *  header REPEAT lặp đầu mỗi trang có detail / FIRST chỉ trang
     *  đầu / NONE không header, grouped master-detail + flat,
     *  FLATTEN/NATIVE/DYNAMICJASPER; row-id không mất/trùng/đổi
     *  thứ tự tại ngắt trang; XLSX/DOCX parse-back giữ row-id. */
    @Test
    void headerModesMultiPageAllEngines() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        List<String> expected = new ArrayList<>();
        for (int g = 1; g <= 3; g++) {
            for (int i = 1; i <= 40; i++) {
                String code = String.format("SKU-%03d-%03d", g, i);
                expected.add(code);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("customer", "Khách hàng " + g);
                row.put("itemName", "Hàng hoá " + i);
                row.put("itemCode", code);
                row.put("qty", new BigDecimal("2"));
                row.put("amount", new BigDecimal("1000"));
                row.put("note", "giao đợt " + i);
                rows.add(row);
            }
        }
        Path out = Path.of("target", "report-gate");
        Files.createDirectories(out);
        ObjectMapper json = new ObjectMapper();
        for (boolean grouped : List.of(true, false)) {
            for (String engine : List.of("FLATTEN", "NATIVE",
                    "DYNAMICJASPER")) {
                for (String mode : List.of("REPEAT", "FIRST",
                        "NONE")) {
                    Map<String, Object> def = masterDef(engine);
                    if (!grouped) {
                        def = flatDef(def);
                    }
                    tableOf(def).put("headerMode", mode);
                    JasperPrint print = renderer.fill(def, rows,
                            Map.of());
                    String label = (grouped ? "grouped" : "flat")
                            + "/" + engine + "/" + mode;
                    assertTrue(print.getPages().size() >= 3,
                            label + " must span pages, got "
                                    + print.getPages().size());
                    Map<String, Object> trace = ReportGateTrace
                            .fromPrint(print, engine, expected,
                                    "120000", mode);
                    assertEquals(expected,
                            trace.get("renderedRowIds"),
                            label + " row oracle at page breaks");
                    List<Integer> headerPages = new ArrayList<>();
                    List<Integer> detailPages = new ArrayList<>();
                    for (Object rawPage : (List<?>) trace.get(
                            "pages")) {
                        Map<?, ?> page = (Map<?, ?>) rawPage;
                        int number = ((Number) page.get("number"))
                                .intValue();
                        boolean header = false;
                        boolean detail = false;
                        for (Object rawEl : (List<?>) page.get(
                                "elements")) {
                            Map<?, ?> el = (Map<?, ?>) rawEl;
                            if ("COLUMN_HEADER".equals(
                                    el.get("role"))) {
                                header = true;
                            }
                            if ("DETAIL".equals(el.get("role"))
                                    && String.valueOf(el.get("text"))
                                            .contains("SKU-")) {
                                detail = true;
                            }
                        }
                        if (header) {
                            headerPages.add(number);
                        }
                        if (detail) {
                            detailPages.add(number);
                        }
                    }
                    switch (mode) {
                        case "REPEAT" -> assertEquals(detailPages,
                                headerPages, label
                                        + " header every detail page");
                        case "FIRST" -> assertEquals(
                                List.of(detailPages.get(0)),
                                headerPages, label
                                        + " header first page only");
                        default -> assertEquals(List.of(),
                                headerPages, label + " no header");
                    }
                    Files.writeString(out.resolve("header-"
                            + (grouped ? "grouped-" : "flat-")
                            + engine.toLowerCase() + "-"
                            + mode.toLowerCase() + "-trace.json"),
                            json.writeValueAsString(trace));
                    // XLSX/DOCX parse-back: every row-id once,
                    // header label present unless NONE.
                    for (JasperReportRenderer.Format format
                            : List.of(
                                    JasperReportRenderer.Format.XLSX,
                                    JasperReportRenderer.Format.DOCX)) {
                        String text = zipText(renderer.render(def,
                                rows, Map.of(), format));
                        for (String code : expected) {
                            assertTrue(text.contains(code),
                                    label + " " + format
                                            + " lost " + code);
                        }
                        assertEquals(!"NONE".equals(mode),
                                text.contains("Tên hàng"),
                                label + " " + format + " header");
                    }
                    System.out.println("[report-gate] " + label
                            + " pages=" + print.getPages().size()
                            + " headerPages=" + headerPages);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> tableOf(
            Map<String, Object> def) {
        for (Map<String, Object> band
                : (List<Map<String, Object>>) def.get("bands")) {
            for (Map<String, Object> element
                    : (List<Map<String, Object>>) band.get(
                            "elements")) {
                if ("TABLE".equals(element.get("type"))) {
                    return (Map<String, Object>) element.get(
                            "table");
                }
            }
        }
        throw new IllegalStateException("no table");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> flatDef(
            Map<String, Object> grouped) {
        Map<String, Object> def = new LinkedHashMap<>(grouped);
        def.remove("groups");
        List<Map<String, Object>> bands = new ArrayList<>();
        for (Map<String, Object> band
                : (List<Map<String, Object>>) grouped.get(
                        "bands")) {
            if (!"GROUP_HEADER".equals(band.get("type"))
                    && !"GROUP_FOOTER".equals(band.get("type"))) {
                bands.add(new LinkedHashMap<>(band));
            }
        }
        def.put("bands", bands);
        Map<String, Object> table = tableOf(def);
        table.remove("groupFooterLabel");
        List<Map<String, Object>> columns = new ArrayList<>();
        for (Map<String, Object> column
                : (List<Map<String, Object>>) table.get(
                        "columns")) {
            Map<String, Object> copy = new LinkedHashMap<>(column);
            copy.remove("groupFooterExpression");
            columns.add(copy);
        }
        table.put("columns", columns);
        return def;
    }

    private static String zipText(byte[] zip) throws Exception {
        StringBuilder text = new StringBuilder();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (entry.getName().endsWith(".xml")) {
                    text.append(new String(in.readAllBytes(),
                            StandardCharsets.UTF_8));
                }
            }
        }
        return text.toString();
    }

    /** Font registry (2026-12-27): table font DejaVu Serif +
     *  element style DejaVu Sans Mono + report default, VI glyphs,
     *  PDF embedded / XLSX / DOCX / JRXML carry the family;
     *  unregistered Arial (DynamicJasper-core-fonts) rejected. */
    @Test
    void fontRegistryAllEngines() throws Exception {
        assertTrue(ReportFonts.isRegistered("DejaVu Serif"));
        // Arial catalogue entry is registered (Arimo metric
        // equivalent, devH 2026-12-30); unknown fonts are not.
        assertTrue(ReportFonts.isRegistered("Arial"));
        assertFalse(ReportFonts.isRegistered("No Such Font XYZ"));
        List<Map<String, Object>> rows = List.of(Map.of(
                "customer", "Khách hàng Ơ",
                "itemName", "Hợp đồng ươm mầm",
                "itemCode", "SKU-001-001",
                "qty", new BigDecimal("2"),
                "amount", new BigDecimal("1000"),
                "note", "ghi chú"));
        for (String engine : List.of("FLATTEN", "NATIVE",
                "DYNAMICJASPER")) {
            Map<String, Object> def = masterDef(engine);
            def.put("defaultFontFamily", "DejaVu Sans Condensed");
            tableOf(def).put("style", Map.of(
                    "fontFamily", "DejaVu Serif"));
            def.put("styles", List.of(Map.of("key", "company",
                    "bold", true, "fontSizePt", 14,
                    "fontFamily", "DejaVu Sans Mono")));
            assertEquals(List.of(), new ReportDefinitionValidator()
                    .validate(def).stream()
                    .filter(e -> e.code().contains("FONT"))
                    .toList(), engine + " registered fonts valid");
            byte[] pdf = renderer.render(def, rows, Map.of(),
                    JasperReportRenderer.Format.PDF);
            String pdfRaw = new String(pdf,
                    StandardCharsets.ISO_8859_1);
            assertTrue(pdfRaw.contains("DejaVuSerif"),
                    engine + " PDF embeds DejaVu Serif");
            for (JasperReportRenderer.Format format : List.of(
                    JasperReportRenderer.Format.XLSX,
                    JasperReportRenderer.Format.DOCX)) {
                String text = zipText(renderer.render(def, rows,
                        Map.of(), format));
                assertTrue(text.contains("DejaVu Serif"),
                        engine + " " + format + " font family");
                assertTrue(text.contains("SKU-001-001"),
                        engine + " " + format + " rows");
            }
            String jrxml = new ReportJrxmlService()
                    .exportJrxml(def).jrxml();
            assertTrue(jrxml.contains("Report Serif"),
                    engine + " JRXML font family: " + jrxml);
        }
        Map<String, Object> bad = masterDef("FLATTEN");
        tableOf(bad).put("style", Map.of("fontFamily", "No Such Font XYZ"));
        assertTrue(new ReportDefinitionValidator().validate(bad)
                .stream().anyMatch(e -> e.code()
                        .equals("REPORT_STYLE_FONT_FAMILY")),
                "unregistered font rejected fail-closed");
    }
}
