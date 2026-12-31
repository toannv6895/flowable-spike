package com.example.spike.report;

import com.example.spike.report.application.JasperReportRenderer;
import com.example.spike.report.domain.ReportChartCustomizers;
import com.example.spike.report.domain.ReportDefinitionValidator;
import com.example.spike.report.domain.ReportPageLayout;
import net.sf.jasperreports.charts.design.JRDesignChart;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.axis.CategoryAxis;
import org.jfree.chart.axis.NumberAxis;
import org.jfree.chart.plot.CategoryPlot;
import org.jfree.chart.plot.PiePlot;
import org.jfree.chart.plot.RingPlot;
import org.jfree.chart.renderer.category.BarRenderer;
import org.jfree.chart.ui.HorizontalAlignment;
import org.jfree.chart.ui.RectangleEdge;
import org.jfree.data.category.DefaultCategoryDataset;
import org.jfree.data.general.DefaultPieDataset;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * G2-B: CUSTOM paper size (receipt/mobile pages no preset
 * matches) + chart geometry props (axis format/divisor, title
 * alignment, bar width, doughnut centre/percent/legend paint).
 */
class ReportCustomPageChartGeometryTest {
    private final JasperReportRenderer renderer =
            new JasperReportRenderer();
    private final ReportDefinitionValidator validator =
            new ReportDefinitionValidator();

    private static Map<String, Object> mm(double v) {
        return Map.of("value", v, "unit", "mm");
    }

    private static Map<String, Object> ref(String r) {
        return Map.of("kind", "FIELD", "ref", r);
    }

    private Map<String, Object> def(Map<String, Object> page,
                                    Map<String, Object> chart) {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("schemaVersion", 1);
        def.put("key", "g2next_b");
        def.put("name", "g2next_b");
        def.put("locale", "vi-VN");
        def.put("page", page);
        def.put("dataset", Map.of("sourceType", "RECORD_TYPE",
                "sourceKey", "sale", "maxRows", 1000,
                "fields", List.of(
                        Map.of("key", "hour", "label", "Giờ",
                                "type", "STRING"),
                        Map.of("key", "amount", "label", "Doanh thu",
                                "type", "MONEY"))));
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("key", "chart1");
        element.put("type", "CHART");
        element.put("x", mm(0));
        element.put("y", mm(0));
        element.put("width", mm(80));
        element.put("height", mm(60));
        element.put("chart", chart);
        def.put("bands", List.of(
                Map.of("key", "title", "type", "TITLE",
                        "height", mm(70),
                        "elements", List.of(element)),
                Map.of("key", "detail", "type", "DETAIL",
                        "height", mm(6), "elements", List.of())));
        return def;
    }

    private static Map<String, Object> page(Object... kv) {
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("size", "CUSTOM");
        page.put("widthMm", 90);
        page.put("heightMm", 270);
        page.put("orientation", "PORTRAIT");
        page.put("margins", Map.of("top", mm(4), "right", mm(4),
                "bottom", mm(4), "left", mm(4)));
        for (int i = 0; i < kv.length; i += 2) {
            if (kv[i + 1] == null) {
                page.remove(kv[i]);
            } else {
                page.put((String) kv[i], kv[i + 1]);
            }
        }
        return page;
    }

    private static Map<String, Object> columnChart() {
        Map<String, Object> chart = new LinkedHashMap<>();
        chart.put("chartType", "COLUMN");
        chart.put("title", "Doanh thu");
        chart.put("titleAlign", "LEFT");
        chart.put("categoryExpression", ref("hour"));
        chart.put("valueExpression", ref("amount"));
        chart.put("showLegend", false);
        chart.put("showGridlines", true);
        chart.put("showDataLabels", false);
        chart.put("categoryLabelAngle", 0);
        chart.put("valueAxisStep", 100000);
        chart.put("valueAxisMin", 0);
        chart.put("valueAxisMax", 700000);
        chart.put("valueAxisFormat", "#,##0'k'");
        chart.put("valueAxisDivisor", 1000);
        chart.put("barWidthRatio", 0.5);
        chart.put("seriesColors", List.of("#237fcd"));
        return chart;
    }

    private static List<Map<String, Object>> rows() {
        return List.of(
                Map.of("hour", "13:00",
                        "amount", new BigDecimal(120000)),
                Map.of("hour", "18:00",
                        "amount", new BigDecimal(675000)));
    }

    @Test
    void customPageValidatesAndPrintsExactGeometry() throws Exception {
        Map<String, Object> def = def(page(), columnChart());
        assertTrue(validator.validate(def, false).isEmpty(),
                String.valueOf(validator.validate(def, false)));
        var print = renderer.fill(def, rows(), Map.of());
        assertEquals(Math.round(90 * 72.0 / 25.4),
                print.getPageWidth());
        assertEquals(Math.round(270 * 72.0 / 25.4),
                print.getPageHeight());
        // Landscape swaps the authored base dims, like presets.
        Map<String, Object> land = def(page(
                "widthMm", 170, "heightMm", 210,
                "orientation", "LANDSCAPE"), columnChart());
        var landPrint = renderer.fill(land, rows(), Map.of());
        assertEquals(Math.round(210 * 72.0 / 25.4),
                landPrint.getPageWidth());
        assertEquals(Math.round(170 * 72.0 / 25.4),
                landPrint.getPageHeight());
        assertEquals(90, ReportPageLayout.sizeMm(page())[0]);
    }

    @Test
    void customPageAndChartGeometryFailClosed() {
        assertFalse(validator.validate(
                def(page("heightMm", null), columnChart()),
                false).isEmpty(), "missing heightMm");
        assertFalse(validator.validate(
                def(page("widthMm", 20), columnChart()),
                false).isEmpty(), "width below floor");
        assertFalse(validator.validate(
                def(page("size", "A4"), columnChart()),
                false).isEmpty(), "preset carrying widthMm");
        Map<String, Object> percent = columnChart();
        percent.put("dataLabelFormat", "PERCENT");
        assertFalse(validator.validate(def(page(), percent),
                false).isEmpty(), "percent labels on column");
        Map<String, Object> centre = columnChart();
        centre.put("centerLabel", "Tổng");
        assertFalse(validator.validate(def(page(), centre),
                false).isEmpty(), "centre label on column");
        Map<String, Object> badFormat = columnChart();
        badFormat.put("valueAxisFormat", "abc;DROP");
        assertFalse(validator.validate(def(page(), badFormat),
                false).isEmpty(), "axis format fence");
        Map<String, Object> badDivisor = columnChart();
        badDivisor.put("valueAxisDivisor", 0);
        assertFalse(validator.validate(def(page(), badDivisor),
                false).isEmpty(), "divisor fence");
        Map<String, Object> badRatio = columnChart();
        badRatio.put("barWidthRatio", 2);
        assertFalse(validator.validate(def(page(), badRatio),
                false).isEmpty(), "bar ratio fence");
    }

    @Test
    void axisFormatTitleAlignAndBarWidthApply() {
        DefaultCategoryDataset dataset =
                new DefaultCategoryDataset();
        dataset.addValue(675000, "Doanh thu", "18:00");
        BarRenderer renderer0 = new BarRenderer();
        CategoryPlot plot = new CategoryPlot(dataset,
                new CategoryAxis(), new NumberAxis(), renderer0);
        JFreeChart chart = new JFreeChart("Doanh thu",
                JFreeChart.DEFAULT_TITLE_FONT, plot, false);
        JRDesignChart jr = new JRDesignChart(null,
                net.sf.jasperreports.charts.type.ChartTypeEnum.BAR);
        jr.getPropertiesMap().setProperty(
                "ux28.titleAlign", "LEFT");
        jr.getPropertiesMap().setProperty(
                "ux28.valueAxisFormat", "#,##0'k'");
        jr.getPropertiesMap().setProperty(
                "ux28.valueAxisDivisor", "1000");
        jr.getPropertiesMap().setProperty(
                "ux28.barWidthRatio", "0.5");
        jr.getPropertiesMap().setProperty(
                "ux28.showGridlines", "true");
        jr.getPropertiesMap().setProperty(
                "ux28.showDataLabels", "false");
        jr.getPropertiesMap().setProperty(
                "ux28.seriesColors", "#237fcd");
        new ReportChartCustomizers.LabelsColors()
                .customize(chart, jr);
        NumberAxis axis = (NumberAxis) plot.getRangeAxis();
        assertEquals("700k", axis.getNumberFormatOverride()
                .format(700000));
        assertEquals("0k", axis.getNumberFormatOverride()
                .format(0));
        assertEquals(HorizontalAlignment.LEFT,
                chart.getTitle().getHorizontalAlignment());
        assertEquals(0.5, renderer0.getItemMargin(), 0.001);
        assertTrue(plot.isRangeGridlinesVisible());
        assertFalse(plot.isDomainGridlinesVisible());
        assertFalse(plot.isOutlineVisible());
    }

    @Test
    void doughnutCentrePercentAndLegendPaintApply() {
        DefaultPieDataset<String> dataset =
                new DefaultPieDataset<>();
        dataset.setValue("Chi nhánh trung tâm", 1605000);
        PiePlot<String> pie = new PiePlot<>(dataset);
        JFreeChart chart = new JFreeChart(
                "Doanh thu theo chi nhánh",
                JFreeChart.DEFAULT_TITLE_FONT, pie, true);
        chart.getLegend().setPosition(RectangleEdge.BOTTOM);
        JRDesignChart jr = new JRDesignChart(null,
                net.sf.jasperreports.charts.type.ChartTypeEnum.PIE);
        jr.getPropertiesMap().setProperty(
                "ux28.titleAlign", "LEFT");
        jr.getPropertiesMap().setProperty(
                "ux28.centerLabel", "Tổng\n1,605,000");
        jr.getPropertiesMap().setProperty(
                "ux28.dataLabelFormat", "PERCENT");
        jr.getPropertiesMap().setProperty(
                "ux28.showDataLabels", "true");
        jr.getPropertiesMap().setProperty(
                "ux28.seriesColors", "#237fcd");
        new ReportChartCustomizers.Doughnut()
                .customize(chart, jr);
        assertTrue(chart.getPlot() instanceof RingPlot);
        RingPlot ring = (RingPlot) chart.getPlot();
        assertEquals("Tổng\n1,605,000", ring.getCenterText());
        assertEquals(org.jfree.chart.plot.CenterTextMode.FIXED,
                ring.getCenterTextMode());
        assertEquals("100%", ring.getLabelGenerator()
                .generateSectionLabel(dataset,
                        "Chi nhánh trung tâm"));
        assertEquals(null, ring.getShadowPaint());
        assertEquals(null, ring.getLabelBackgroundPaint());
        assertTrue(chart.getLegend() != null);
        var items = ring.getLegendItems();
        assertEquals(1, items.getItemCount());
        assertEquals(Color.decode("#237fcd"),
                items.get(0).getFillPaint());
    }

    @Test
    void watermarkPrintsDiagonalRasterLikeCanvas()
            throws Exception {
        Map<String, Object> def = def(page(
                "widthMm", 210, "heightMm", 170,
                "watermark", "BẢN NHÁP"), columnChart());
        assertTrue(validator.validate(def, false).isEmpty(),
                String.valueOf(validator.validate(def, false)));
        var print = renderer.fill(def, rows(), Map.of());
        boolean hasImage = print.getPages().stream()
                .flatMap(pg -> pg.getElements().stream())
                .anyMatch(e -> e instanceof
                        net.sf.jasperreports.engine.JRPrintImage);
        assertTrue(hasImage, "watermark/chart image missing");
        assertEquals(Math.round(210 * 72.0 / 25.4),
                print.getPageWidth());
        assertEquals(Math.round(170 * 72.0 / 25.4),
                print.getPageHeight());
    }
}
