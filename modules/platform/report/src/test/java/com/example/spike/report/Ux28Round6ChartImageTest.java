package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportDefinitionValidator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R6 seeded gate: chart legend/axis/data-labels/series colours
 * and image fit/alt must validate and render to a real PDF —
 * a designer control that prints nothing is a defect (UX28-05).
 */
class Ux28Round6ChartImageTest {

    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> el(String key, String type,
            double x, double y, double w, double h,
            Map<String, Object> extra) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("key", key); e.put("type", type);
        e.put("x", mm(x)); e.put("y", mm(y));
        e.put("width", mm(w)); e.put("height", mm(h));
        e.putAll(extra);
        return e;
    }

    private static Map<String, Object> defWith(
            List<Map<String, Object>> title) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "ux28r6");
        def.put("name", "UX28 R6");
        def.put("locale", "vi-VN");
        def.put("page", Map.of("size", "A4",
                "orientation", "PORTRAIT", "margins", Map.of(
                        "top", mm(12), "right", mm(12),
                        "bottom", mm(12), "left", mm(12))));
        def.put("parameters", List.of(Map.of("key", "logoImage",
                "label", "Logo", "type", "STRING",
                "required", false)));
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sales", "maxRows", 10000, "fields",
                List.of(
                        Map.of("key", "region", "label", "Vùng",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Tiền",
                                "type", "MONEY"))));
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(120), "elements", title),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(10), "elements", List.of(
                                el("dRegion", "FIELD", 0, 0, 60, 7,
                                        Map.of("expression",
                                                Map.of("kind",
                                                        "FIELD",
                                                        "ref",
                                                        "region")))))));
        return def;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(
                Map.of("region", "Bắc",
                        "amount", new BigDecimal(100000)),
                Map.of("region", "Nam",
                        "amount", new BigDecimal(300000)));
    }

    @Test
    void chartLegendAxisLabelsColorsValidateAndRender() throws Exception {
        Map<String, Object> chart = new LinkedHashMap<>();
        chart.put("chartType", "COLUMN");
        chart.put("title", "Doanh thu");
        chart.put("categoryExpression",
                Map.of("kind", "FIELD", "ref", "region"));
        chart.put("valueExpression",
                Map.of("kind", "FIELD", "ref", "amount"));
        chart.put("showLegend", true);
        chart.put("legendPosition", "RIGHT");
        chart.put("categoryAxisTitle", "Vùng");
        chart.put("valueAxisTitle", "VNĐ");
        chart.put("showDataLabels", true);
        chart.put("seriesColors", List.of("#2563eb", "#16a34a"));
        Map<String, Object> def = defWith(List.of(
                el("chart1", "CHART", 0, 0, 160, 90,
                        Map.of("chart", chart))));
        assertEquals(List.of(), validator.validate(def),
                () -> validator.validate(def).toString());
        byte[] pdf = renderer.render(def, rows(), Map.of(),
                JasperReportRenderer.Format.PDF);
        assertTrue(pdf.length > 1000, "chart PDF too small");
    }

    /** FG5-F C4 seeded: authored value-axis min/max/step
     *  must stick even when data exceeds the max; JFreeChart
     *  auto-range recomputed 0-500 over an authored 0-250. */
    @Test
    void authoredValueAxisBoundsStick() {
        var dataset =
                new org.jfree.data.category.DefaultCategoryDataset();
        dataset.addValue(450, "Doanh thu", "T4");
        org.jfree.chart.JFreeChart chart =
                org.jfree.chart.ChartFactory.createBarChart(
                        "Doanh thu", "Tháng", "Triệu đồng",
                        dataset);
        var jr = new net.sf.jasperreports.charts.design
                .JRDesignChart(null,
                        net.sf.jasperreports.charts.type
                                .ChartTypeEnum.BAR);
        jr.getPropertiesMap().setProperty(
                "ux28.valueAxisMin", "0");
        jr.getPropertiesMap().setProperty(
                "ux28.valueAxisMax", "250");
        jr.getPropertiesMap().setProperty(
                "ux28.valueAxisStep", "50");
        new com.example.spike.report.domain
                .ReportChartCustomizers.LabelsColors()
                .customize(chart, jr);
        var axis = (org.jfree.chart.axis.NumberAxis) chart
                .getCategoryPlot().getRangeAxis();
        assertEquals(0.0, axis.getLowerBound());
        assertEquals(250.0, axis.getUpperBound());
        assertEquals(50.0, axis.getTickUnit().getSize());
        assertTrue(!axis.isAutoRange(),
                "authored bounds disable auto-range");
    }

    @Test
    void imageFitAltValidateAndRenderEachMode() throws Exception {
        for (String fit : List.of("CONTAIN", "FILL", "CLIP")) {
            Map<String, Object> def = defWith(List.of(
                    el("logo", "IMAGE", 0, 0, 40, 25, Map.of(
                            "expression", Map.of("kind",
                                    "PARAMETER", "ref", "logoImage"),
                            "image", Map.of("fit", fit,
                                    "altText", "Logo công ty")))));
            assertEquals(List.of(), validator.validate(def),
                    fit + ": " + validator.validate(def));
            byte[] pdf = renderer.render(def, rows(),
                    Map.of("logoImage",
                            "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAABQAAAAUCAIAAAAC64paAAAAGklEQVR4nGPgK5lANmIY1TyqeVTzqOaB1QwAmZmsMI4/Ta0AAAAASUVORK5CYII="),
                    JasperReportRenderer.Format.PDF);
            assertTrue(pdf.length > 500, fit + " PDF too small");
        }
    }

    /** F31 devB C4 seeded: data label 245 under an authored
     *  max 250 (step 50) clipped at the plot top because a
     *  fixed range ignores upperMargin. Labels on must add
     *  headroom below the next tick (300), tick stays 50. */
    @Test
    void dataLabelsGetHeadroomAboveAuthoredMax() {
        var dataset =
                new org.jfree.data.category.DefaultCategoryDataset();
        dataset.addValue(245, "2026", "T6");
        org.jfree.chart.JFreeChart chart =
                org.jfree.chart.ChartFactory.createBarChart(
                        "Doanh thu", "Tháng", "Triệu đồng",
                        dataset);
        var jr = new net.sf.jasperreports.charts.design
                .JRDesignChart(null,
                        net.sf.jasperreports.charts.type
                                .ChartTypeEnum.BAR);
        jr.getPropertiesMap().setProperty(
                "ux28.showDataLabels", "true");
        jr.getPropertiesMap().setProperty(
                "ux28.valueAxisMin", "0");
        jr.getPropertiesMap().setProperty(
                "ux28.valueAxisMax", "250");
        jr.getPropertiesMap().setProperty(
                "ux28.valueAxisStep", "50");
        new com.example.spike.report.domain
                .ReportChartCustomizers.LabelsColors()
                .customize(chart, jr);
        var axis = (org.jfree.chart.axis.NumberAxis) chart
                .getCategoryPlot().getRangeAxis();
        assertEquals(0.0, axis.getLowerBound());
        assertTrue(axis.getUpperBound() > 250.0
                        && axis.getUpperBound() < 300.0,
                "label headroom below next tick, upper="
                        + axis.getUpperBound());
        assertEquals(50.0, axis.getTickUnit().getSize());
    }
}
