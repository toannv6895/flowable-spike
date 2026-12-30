package com.example.spike.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportContentProfile;
import com.example.spike.report.domain.ReportTableLayout;

import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Content-aware redistribution regression (2026-12-26): extreme
 * money expands, low-content quantity releases, wrapping text
 * takes surplus, totals stay inside usable width, numbers never
 * lose their tail. This is the compiler solver, not the Jasper
 * native table component (the compiler flattens TABLE into
 * header/detail/footer cells).
 */
class ReportContentWidthSolverTest {

    private final JasperReportRenderer renderer = new JasperReportRenderer();

    private static Map<String, Object> salesDef() throws Exception {
        Path path = Path.of("..", "..", "..", "contracts", "report",
                "examples", "sales-invoice-master-detail.report.json");
        Map<String, Object> def = new ObjectMapper().readValue(
                Files.readString(path),
                new TypeReference<Map<String, Object>>() { });
        // Solver/header-geometry oracle is the flatten
        // compiler (see class doc); the absent-engine
        // fixture would now migrate to NATIVE.
        tableOf(def).put("engine", "FLATTEN");
        return def;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> tableOf(
            Map<String, Object> def) {
        for (Map<String, Object> band
                : (List<Map<String, Object>>) def.get("bands")) {
            for (Map<String, Object> el : (List<Map<String, Object>>)
                    band.getOrDefault("elements", List.of())) {
                if ("TABLE".equals(el.get("type"))) {
                    return (Map<String, Object>) el.get("table");
                }
            }
        }
        throw new IllegalStateException("no table");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> tableElementOf(
            Map<String, Object> def) {
        for (Map<String, Object> band
                : (List<Map<String, Object>>) def.get("bands")) {
            for (Map<String, Object> el : (List<Map<String, Object>>)
                    band.getOrDefault("elements", List.of())) {
                if ("TABLE".equals(el.get("type"))) {
                    return el;
                }
            }
        }
        throw new IllegalStateException("no table");
    }

    private Map<String, Double> solvedWidths(Map<String, Object> def,
            List<Map<String, Object>> rows) {
        Map<String, Object> element = tableElementOf(def);
        String key = String.valueOf(element.get("key"));
        Map<String, ReportContentProfile.ColumnContent> profile =
                ReportContentProfile.profile(def, rows,
                        java.util.Set.of()).getOrDefault(key, Map.of());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fields = (List<Map<String, Object>>)
                ((Map<String, Object>) def.get("dataset"))
                        .get("fields");
        ReportTableLayout.Parsed parsed = ReportTableLayout.parse(
                element, fields, 273, 0, 0, profile);
        Map<String, Double> widths = new LinkedHashMap<>();
        for (var leaf : parsed.result().leaves()) {
            widths.put(leaf.key(), leaf.widthMm());
        }
        return widths;
    }

    @Test
    void extremeMoneyExpandsQuantityReleasesTotalFits()
            throws Exception {
        Map<String, Object> def = salesDef();
        Map<String, Double> widths = solvedWidths(def,
                ReportFlowLayoutTest.uglySalesRows());
        double total = widths.values().stream()
                .mapToDouble(Double::doubleValue).sum();
        assertTrue(total <= 186.01, "total " + total + " " + widths);
        assertTrue(widths.get("qty") < 22,
                "quantity releases: " + widths);
        assertTrue(widths.get("amount") > 30,
                "money expands: " + widths);
        assertTrue(widths.get("itemName") >= 50,
                "text not crushed by extreme master: " + widths);
    }

    @Test
    void authoredModeKeepsAuthoredGeometry() throws Exception {
        Map<String, Object> def = salesDef();
        tableOf(def).put("widthMode", "AUTHORED");
        Map<String, Double> widths = solvedWidths(def,
                ReportFlowLayoutTest.uglySalesRows());
        assertEquals(22, widths.get("qty"), 1.5);
        assertEquals(58, widths.get("itemName"), 1.5);
    }

    @Test
    void sampleProfileDiffersFromFullProfile() throws Exception {
        Map<String, Object> def = salesDef();
        List<Map<String, Object>> all =
                ReportFlowLayoutTest.uglySalesRows();
        List<Map<String, Object>> sample = all.subList(1, 38);
        Map<String, Double> sampleWidths = solvedWidths(def, sample);
        Map<String, Double> fullWidths = solvedWidths(def, all);
        // HD-002-only sample: money narrower than full dataset.
        // The text column funds the money tail by reclaim
        // (2026-12-26 money-width fix) but stays wide in both;
        // the extreme full dataset scales instead of crushing it.
        assertTrue(sampleWidths.get("amount")
                < fullWidths.get("amount"), sampleWidths + " vs "
                + fullWidths);
        assertTrue(sampleWidths.get("itemName") >= 50,
                "sample text not crushed: " + sampleWidths);
        assertTrue(fullWidths.get("itemName") >= 50,
                "full text not crushed: " + fullWidths);
        assertTrue(sampleWidths.get("qty") < 22);
    }

    @Test
    void dynamicColumnsProfileByField() throws Exception {
        Map<String, Object> def = salesDef();
        Map<String, Object> table = tableOf(def);
        List<Map<String, Object>> columns = new ArrayList<>();
        Map<String, Object> dynamic = new LinkedHashMap<>();
        dynamic.put("key", "dyn");
        dynamic.put("label", "Động");
        dynamic.put("width", Map.of("value", 25, "unit", "mm"));
        dynamic.put("dynamic", true);
        dynamic.put("expression",
                Map.of("kind", "FIELD", "ref", "*"));
        columns.add(dynamic);
        table.put("columns", columns);
        Map<String, Double> widths = solvedWidths(def,
                ReportFlowLayoutTest.uglySalesRows());
        double total = widths.values().stream()
                .mapToDouble(Double::doubleValue).sum();
        assertTrue(total <= 186.01, "dynamic total " + total);
        assertTrue(widths.size() >= 3, widths.toString());
    }

    @Test
    void renderedMoneyTailAndHeaderGeometry() throws Exception {
        Map<String, Object> def = salesDef();
        JasperPrint print = renderer.fill(def,
                ReportFlowLayoutTest.uglySalesRows(), Map.of());
        List<JRPrintText> texts = ReportFlowLayoutTest.texts(print);
        String all = String.join("\n", texts.stream()
                .map(JRPrintText::getFullText).toList());
        assertTrue(all.contains("987.653.333.345.679"));
        // Header and group-footer cells share column x geometry.
        JRPrintText header = texts.stream()
                .filter(t -> t.getFullText().trim()
                        .equals("Thành tiền"))
                .findFirst().orElseThrow();
        JRPrintText footerAmount = texts.stream()
                .filter(t -> t.getFullText().contains("Cộng chứng từ"))
                .findFirst().orElseThrow();
        assertTrue(footerAmount.getX() < header.getX(),
                "footer label starts at table left");
        assertTrue(header.getWidth() > 30 * 72 / 25.4 - 4,
                "money header expanded: " + header.getWidth());
    }

    @Test
    void profileScanCapsAtTwentyThousandRows() throws Exception {
        Map<String, Object> def = salesDef();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 50_000; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", "HD-X");
            row.put("customerName", "Khách");
            row.put("note", "");
            row.put("itemName", "Hàng " + i);
            row.put("qty", BigDecimal.ONE);
            row.put("unitPrice", BigDecimal.valueOf(1000));
            row.put("amount", BigDecimal.valueOf(1000));
            row.put("vatAmount", BigDecimal.valueOf(100));
            row.put("totalWithVat", BigDecimal.valueOf(1100));
            rows.add(row);
        }
        long t0 = System.nanoTime();
        Map<String, Double> widths = solvedWidths(def, rows);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(ms < 5000, "profile ms " + ms);
        // RETEST2-F: tiny content fits authored widths, so
        // authored geometry stands instead of silent
        // redistribution (qty stays 22).
        assertEquals(22, widths.get("qty"), 0.05);
    }
}
