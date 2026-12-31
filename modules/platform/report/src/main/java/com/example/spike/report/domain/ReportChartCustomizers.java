package com.example.spike.report.domain;

import net.sf.jasperreports.charts.JRChart;
import net.sf.jasperreports.charts.JRChartCustomizer;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.axis.CategoryLabelPositions;
import org.jfree.chart.axis.NumberAxis;
import org.jfree.chart.axis.NumberTickUnit;
import org.jfree.chart.plot.CategoryPlot;
import org.jfree.chart.plot.PiePlot;
import org.jfree.chart.plot.RingPlot;
import org.jfree.chart.plot.XYPlot;
import org.jfree.chart.labels.StandardCategoryItemLabelGenerator;
import org.jfree.chart.labels.StandardPieSectionLabelGenerator;
import org.jfree.chart.labels.StandardXYItemLabelGenerator;
import org.jfree.chart.renderer.category.LineAndShapeRenderer;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.text.DecimalFormat;
import java.text.FieldPosition;
import java.text.NumberFormat;
import java.text.ParsePosition;

/**
 * JFreeChart customisers (via jasperreports-charts, LGPL, already the
 * chart engine JasperReports ships) for chart shapes JasperReports
 * has no native type for. Referenced by class name from the design;
 * each nested class is public with a no-arg constructor so the
 * engine can instantiate it reflectively.
 */
public final class ReportChartCustomizers {

    private ReportChartCustomizers() {
    }

    /** DOUGHNUT: JasperReports only has PIE; swap in a ring plot. */
    public static final class Doughnut implements JRChartCustomizer {
        @Override
        public void customize(JFreeChart chart, JRChart jrChart) {
            if (chart.getPlot() instanceof PiePlot pie
                    && !(pie instanceof RingPlot)) {
                RingPlot ring = new RingPlot(pie.getDataset());
                ring.setSectionDepth(0.38);
                ring.setCircular(pie.isCircular());
                ring.setLabelGenerator(pie.getLabelGenerator());
                ring.setLabelFont(new Font("DejaVu Sans", Font.PLAIN, 10));
                ring.setBackgroundPaint(Color.WHITE);
                ring.setOutlineVisible(false);
                // Flat modern ring: JFree defaults print a grey
                // drop shadow + yellow label box the designer
                // never showed (case08 donut chrome).
                ring.setShadowPaint(null);
                ring.setLabelBackgroundPaint(null);
                ring.setLabelOutlinePaint(null);
                ring.setLabelShadowPaint(null);
                ring.setSimpleLabels(false);
                ring.setSectionDepth(0.30);
                ring.setInteriorGap(0.02);
                ring.setLabelGap(0.01);
                ring.setLabelFont(new Font("SansSerif", Font.PLAIN, 9));
                chart.setBorderVisible(false);
                chart.setBackgroundPaint(Color.WHITE);
                applyTitle(chart, jrChart);
                String center = jrChart.getPropertiesMap()
                        .getProperty("ux28.centerLabel");
                if (center != null && !center.isBlank()) {
                    ring.setCenterTextMode(org.jfree.chart.plot
                            .CenterTextMode.FIXED);
                    // Single-line designer input: literal \n
                    // in the authored label means a line break.
                    ring.setCenterText(
                            center.replace("\\n", "\n"));
                    ring.setCenterTextFont(new Font(
                            "DejaVu Sans", Font.BOLD, 11));
                    ring.setCenterTextColor(
                            Color.decode("#1f2937"));
                }
                ring.setSectionOutlinesVisible(true);
                ring.setDefaultSectionOutlinePaint(Color.WHITE);
                ring.setDefaultSectionOutlineStroke(new BasicStroke(1.5f));
                if (pie.getDataset() != null) {
                    // B4: authored series colours win; the pie
                    // paints are only the fallback (the compiler
                    // stamps ux28.seriesColors for every chart,
                    // but Doughnut replaces LabelsColors).
                    java.util.List<Color> paints =
                            seriesPaints(jrChart);
                    int i = 0;
                    for (Object key : pie.getDataset().getKeys()) {
                        java.awt.Paint paint = i < paints.size()
                                ? paints.get(i)
                                : pie.getSectionPaint(
                                        (Comparable<?>) key);
                        if (paint != null) {
                            ring.setSectionPaint((Comparable<?>) key, paint);
                        }
                        i++;
                    }
                }
                if ("true".equals(jrChart.getPropertiesMap()
                        .getProperty("ux28.showDataLabels"))) {
                    ring.setLabelGenerator(
                            pieLabelGenerator(jrChart));
                } else {
                    ring.setLabelGenerator(null);
                }
                applyStartAngle(ring, jrChart);
                swapPlot(chart, pie, ring);
                // Legend items were built from the pie plot with
                // the default palette (red dot beside a blue
                // ring); rebuild from the ring so the marker
                // paint is the authored section colour.
                if (chart.getLegend() != null) {
                    var old = chart.getLegend();
                    var legend = new org.jfree.chart.title
                            .LegendTitle(ring);
                    legend.setPosition(old.getPosition());
                    legend.setItemFont(new Font(
                            "DejaVu Sans", Font.PLAIN, 10));
                    legend.setBackgroundPaint(Color.WHITE);
                    legend.setFrame(org.jfree.chart.block
                            .BlockBorder.NONE);
                    chart.removeLegend();
                    chart.addLegend(legend);
                }
            }
        }
    }

    /** Authored pie/doughnut start angle (degrees). */
    static void applyStartAngle(PiePlot pie, JRChart jrChart) {
        String angle = jrChart.getPropertiesMap()
                .getProperty("ux28.startAngle");
        if (angle == null) {
            return;
        }
        try {
            pie.setStartAngle(Double.parseDouble(angle));
        } catch (NumberFormatException ignored) {
            // validator fences numbers
        }
    }

    /** Authored title alignment (LEFT/CENTER/RIGHT). */
    static void applyTitle(JFreeChart chart, JRChart jrChart) {
        String align = jrChart.getPropertiesMap()
                .getProperty("ux28.titleAlign");
        if (align == null || chart.getTitle() == null) {
            return;
        }
        var horizontal = switch (align) {
            case "LEFT" -> org.jfree.chart.ui
                    .HorizontalAlignment.LEFT;
            case "RIGHT" -> org.jfree.chart.ui
                    .HorizontalAlignment.RIGHT;
            default -> org.jfree.chart.ui
                    .HorizontalAlignment.CENTER;
        };
        chart.getTitle().setHorizontalAlignment(horizontal);
        chart.getTitle().setTextAlignment(horizontal);
    }

    /** Pie/doughnut label shape: VALUE (default legacy
     *  category: value), PERCENT, CATEGORY_VALUE,
     *  CATEGORY_PERCENT. */
    static StandardPieSectionLabelGenerator pieLabelGenerator(
            JRChart jrChart) {
        String format = jrChart.getPropertiesMap()
                .getProperty("ux28.dataLabelFormat");
        DecimalFormat value = new DecimalFormat("#,##0.##");
        DecimalFormat percent = new DecimalFormat("0%");
        return switch (format == null ? "" : format) {
            case "PERCENT" -> new StandardPieSectionLabelGenerator(
                    "{2}", value, percent);
            case "CATEGORY_PERCENT" ->
                    new StandardPieSectionLabelGenerator(
                            "{0}: {2}", value, percent);
            case "VALUE" -> new StandardPieSectionLabelGenerator(
                    "{1}", value, percent);
            default -> new StandardPieSectionLabelGenerator(
                    "{0}: {1}", value, percent);
        };
    }

    /** DecimalFormat pattern over value/divisor, so an axis
     *  authored "#,##0\"k\"" + divisor 1000 prints 700k
     *  instead of 700.000 (mobile sales chart axis). */
    static NumberFormat axisFormat(JRChart jrChart) {
        String pattern = jrChart.getPropertiesMap()
                .getProperty("ux28.valueAxisFormat");
        String divisor = jrChart.getPropertiesMap()
                .getProperty("ux28.valueAxisDivisor");
        if (pattern == null && divisor == null) {
            return null;
        }
        DecimalFormat base;
        try {
            base = new DecimalFormat(
                    pattern == null ? "#,##0" : pattern);
        } catch (IllegalArgumentException e) {
            return null;
        }
        double scale = 1;
        try {
            if (divisor != null) {
                scale = Double.parseDouble(divisor);
            }
        } catch (NumberFormatException ignored) {
            // validator fences numbers
        }
        if (!(scale > 0) || scale == 1) {
            return base;
        }
        double divisorValue = scale;
        return new NumberFormat() {
            @Override
            public StringBuffer format(double number,
                    StringBuffer toAppendTo,
                    FieldPosition pos) {
                return base.format(number / divisorValue,
                        toAppendTo, pos);
            }
            @Override
            public StringBuffer format(long number,
                    StringBuffer toAppendTo,
                    FieldPosition pos) {
                return format((double) number, toAppendTo, pos);
            }
            @Override
            public Number parse(String source,
                    ParsePosition parsePosition) {
                Number parsed = base.parse(source, parsePosition);
                return parsed == null ? null
                        : parsed.doubleValue() * divisorValue;
            }
        };
    }

    /** Authored series colours stamped by the compiler. */
    static java.util.List<Color> seriesPaints(JRChart jrChart) {
        String colors = jrChart.getPropertiesMap()
                .getProperty("ux28.seriesColors");
        java.util.List<Color> paints = new java.util.ArrayList<>();
        if (colors != null) {
            for (String hex : colors.split(",")) {
                try {
                    paints.add(Color.decode(hex.trim()));
                } catch (NumberFormatException ignored) {
                    // schema fences hex; skip a bad entry
                }
            }
        }
        return paints;
    }

    /**
     * JFreeChart has no plot setter; the customiser API hands over a
     * fully built chart, so swapping PIE for its RingPlot subclass
     * goes through the private field. Failure is explicit: a
     * DOUGHNUT element must never silently print as a pie.
     */
    private static void swapPlot(JFreeChart chart, PiePlot pie, RingPlot ring) {
        try {
            java.lang.reflect.Field field =
                    JFreeChart.class.getDeclaredField("plot");
            field.setAccessible(true);
            pie.removeChangeListener(chart);
            field.set(chart, ring);
            ring.addChangeListener(chart);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(
                    "REPORT_CHART_DOUGHNUT: không dựng được biểu đồ vành", e);
        }
    }

    /** Authored value-axis step/range (paired C4). Shared by
     *  both category customisers: series colours are always
     *  stamped, so LabelsColors is the one that actually runs
     *  and CategoryLabels alone never applied the bounds. */
    static void applyValueAxis(CategoryPlot plot,
            JRChart jrChart) {
        if (plot.getRangeAxis() instanceof NumberAxis na) {
            NumberFormat format = axisFormat(jrChart);
            if (format != null) {
                na.setNumberFormatOverride(format);
            }
            String step = jrChart.getPropertiesMap()
                    .getProperty("ux28.valueAxisStep");
            String min = jrChart.getPropertiesMap()
                    .getProperty("ux28.valueAxisMin");
            String max = jrChart.getPropertiesMap()
                    .getProperty("ux28.valueAxisMax");
            try {
                if (step != null && Double.parseDouble(step) > 0) {
                    na.setTickUnit(new NumberTickUnit(
                            Double.parseDouble(step)));
                }
                // Authored bounds must stick: without
                // autoRange off JFreeChart recomputes the
                // range from data and the authored max
                // prints as 500 (FG5-F C4).
                if (min != null || max != null) {
                    na.setAutoRange(false);
                }
                if (min != null) na.setLowerBound(
                        Double.parseDouble(min));
                if (max != null) {
                    double upper = Double.parseDouble(max);
                    // F31 C4: a fixed range ignores
                    // upperMargin, so the top data label
                    // (245 under max 250) clipped at the
                    // plot top. With labels on, add headroom
                    // that stays below the next tick so the
                    // authored tick labels do not change.
                    if ("true".equals(jrChart.getPropertiesMap()
                            .getProperty("ux28.showDataLabels"))) {
                        double lower = min != null
                                ? Double.parseDouble(min) : 0;
                        double headroom = step != null
                                && Double.parseDouble(step) > 0
                                ? Double.parseDouble(step) * 0.6
                                : Math.abs(upper - lower) * 0.08;
                        upper += headroom;
                    }
                    na.setUpperBound(upper);
                }
            } catch (NumberFormatException ignored) {
                // schema fences numbers
            }
        }
    }

    /**
     * Category tick labels (F-minor C4): an authored
     * categoryLabelAngle wins (0 horizontal / 45 / 90);
     * absent is auto — horizontal when the longest label
     * fits its category slot (T1..T6 must not print
     * diagonal), UP_45 only when labels would collide.
     */
    static void applyCategoryLabels(CategoryPlot plot,
            JRChart jrChart) {
        plot.getDomainAxis().setTickLabelFont(
                new Font("DejaVu Sans", Font.PLAIN, 7));
        plot.getDomainAxis().setMaximumCategoryLabelLines(3);
        String authored = jrChart.getPropertiesMap()
                .getProperty("ux28.categoryLabelAngle");
        CategoryLabelPositions positions;
        if (authored != null) {
            double angle;
            try {
                angle = Double.parseDouble(authored);
            } catch (NumberFormatException e) {
                angle = 0;
            }
            positions = angle <= -67.5
                    ? CategoryLabelPositions.DOWN_90
                    : angle < -22.5
                    ? CategoryLabelPositions.DOWN_45
                    : angle <= 22.5
                    ? CategoryLabelPositions.STANDARD
                    : angle <= 67.5
                    ? CategoryLabelPositions.UP_45
                    : CategoryLabelPositions.UP_90;
        } else {
            int categories = 0;
            int longest = 0;
            if (plot.getDataset() != null) {
                for (Object key
                        : plot.getDataset().getColumnKeys()) {
                    categories++;
                    longest = Math.max(longest,
                            String.valueOf(key).length());
                }
            }
            // 7pt DejaVu averages ~4.2pt per character; the
            // slot is the chart width split per category
            // (legend/axis chrome already inside that width,
            // so keep a margin). Unknown width: short labels
            // stay horizontal, long ones rotate.
            double slot = categories > 0 && jrChart.getWidth() > 0
                    ? (double) jrChart.getWidth() / categories
                    : 0;
            boolean fits = slot > 0
                    ? longest * 4.2 <= slot * 0.92
                    : longest <= 4;
            positions = fits
                    ? CategoryLabelPositions.STANDARD
                    : CategoryLabelPositions.UP_45;
        }
        plot.getDomainAxis().setCategoryLabelPositions(positions);
        plot.getRangeAxis().setTickLabelFont(
                new Font("DejaVu Sans", Font.PLAIN, 8));
    }

    /** Category labels: auto/authored angle, never forced 45°. */
    public static final class CategoryLabels
            implements JRChartCustomizer {
        @Override
        public void customize(JFreeChart chart, JRChart jrChart) {
            if (chart.getPlot() instanceof CategoryPlot plot) {
                applyTitle(chart, jrChart);
                applyValueAxis(plot, jrChart);
                applyCategoryLabels(plot, jrChart);
            }
        }
    }

    /** SPARKLINE: line chart stripped of axes/grid/legend chrome. */
    public static final class Sparkline implements JRChartCustomizer {
        @Override
        public void customize(JFreeChart chart, JRChart jrChart) {
            chart.removeLegend();
            chart.setTitle((String) null);
            chart.setBackgroundPaint(Color.WHITE);
            if (chart.getPlot() instanceof CategoryPlot plot) {
                plot.getDomainAxis().setVisible(false);
                plot.getRangeAxis().setVisible(false);
                plot.setDomainGridlinesVisible(false);
                plot.setRangeGridlinesVisible(false);
                plot.setOutlineVisible(false);
                plot.setBackgroundPaint(Color.WHITE);
                if (plot.getRenderer() instanceof LineAndShapeRenderer renderer) {
                    renderer.setDefaultShapesVisible(true);
                    renderer.setDefaultShapesFilled(true);
                    renderer.setSeriesStroke(0, new BasicStroke(2.0f));
                    renderer.setSeriesPaint(0, Color.decode("#0e7490"));
                }
            }
        }
    }

    /**
     * R6 data labels + series colours: the compiler stamps
     * ux28.showDataLabels / ux28.seriesColors properties on the
     * chart; this customiser applies them to the JFreeChart
     * renderer (category, XY and pie plots). Category tick
     * labels keep the CategoryLabels rotation.
     */
    public static final class LabelsColors
            implements JRChartCustomizer {
        @Override
        public void customize(JFreeChart chart, JRChart jrChart) {
            boolean labels = "true".equals(
                    jrChart.getPropertiesMap()
                            .getProperty("ux28.showDataLabels"));
            java.util.List<Color> paints = seriesPaints(jrChart);
            applyTitle(chart, jrChart);
            chart.setBorderVisible(false);
            chart.setBackgroundPaint(Color.WHITE);
            if (chart.getPlot() instanceof CategoryPlot plot) {
                applyValueAxis(plot, jrChart);
                applyCategoryLabels(plot, jrChart);
                boolean gridlines = "true".equals(
                        jrChart.getPropertiesMap()
                                .getProperty("ux28.showGridlines"));
                // showGridlines is documented as value-axis
                // gridlines; domain gridlines + plot outline
                // were engine chrome the designer never showed.
                plot.setRangeGridlinesVisible(gridlines);
                plot.setDomainGridlinesVisible(false);
                plot.setOutlineVisible(false);
                plot.setBackgroundPaint(Color.WHITE);
                if (gridlines) {
                    plot.setRangeGridlinePaint(
                            Color.decode("#e5e7eb"));
                }
                plot.getDomainAxis().setAxisLinePaint(
                        Color.decode("#d1d5db"));
                plot.getRangeAxis().setAxisLinePaint(
                        Color.decode("#d1d5db"));
                plot.getDomainAxis().setTickMarkPaint(
                        Color.decode("#d1d5db"));
                plot.getRangeAxis().setTickMarkPaint(
                        Color.decode("#d1d5db"));
                String barRatio = jrChart.getPropertiesMap()
                        .getProperty("ux28.barWidthRatio");
                if (barRatio != null && plot.getRenderer()
                        instanceof org.jfree.chart.renderer
                                .category.BarRenderer bar) {
                    try {
                        double ratio = Double.parseDouble(barRatio);
                        if (ratio >= 0.1 && ratio <= 1) {
                            bar.setItemMargin(1 - ratio);
                        }
                    } catch (NumberFormatException ignored) {
                        // validator fences numbers
                    }
                }
                var renderer = plot.getRenderer();
                for (int i = 0; i < paints.size(); i++) {
                    renderer.setSeriesPaint(i, paints.get(i));
                }
                if (labels) {
                    // R9: headroom so the max bar's data label
                    // is not clipped at the plot top (preview+PDF).
                    plot.getRangeAxis().setUpperMargin(0.18);
                    NumberFormat labelFormat = axisFormat(jrChart);
                    renderer.setDefaultItemLabelGenerator(
                            labelFormat == null
                                    ? new StandardCategoryItemLabelGenerator()
                                    : new StandardCategoryItemLabelGenerator(
                                            "{2}", labelFormat));
                    renderer.setDefaultItemLabelsVisible(true);
                    renderer.setDefaultItemLabelFont(
                            new Font("DejaVu Sans", Font.PLAIN, 8));
                }
            } else if (chart.getPlot() instanceof XYPlot plot) {
                var renderer = plot.getRenderer();
                for (int i = 0; i < paints.size(); i++) {
                    renderer.setSeriesPaint(i, paints.get(i));
                }
                if (labels) {
                    plot.getRangeAxis().setUpperMargin(0.18);
                    renderer.setDefaultItemLabelGenerator(
                            new StandardXYItemLabelGenerator());
                    renderer.setDefaultItemLabelsVisible(true);
                }
            } else if (chart.getPlot() instanceof PiePlot pie) {
                pie.setShadowPaint(null);
                pie.setLabelBackgroundPaint(null);
                pie.setLabelOutlinePaint(null);
                pie.setLabelShadowPaint(null);
                pie.setSimpleLabels(false);
                pie.setInteriorGap(0.02);
                pie.setLabelGap(0.01);
                pie.setOutlineVisible(false);
                pie.setBackgroundPaint(Color.WHITE);
                applyStartAngle(pie, jrChart);
                if (pie.getDataset() != null) {
                    int i = 0;
                    for (Object key : pie.getDataset().getKeys()) {
                        if (i < paints.size()) {
                            pie.setSectionPaint((Comparable<?>) key,
                                    paints.get(i));
                        }
                        i++;
                    }
                }
                pie.setLabelGenerator(labels
                        ? pieLabelGenerator(jrChart) : null);
            }
        }
    }

    /** MAP (coordinate scatter): readable axis/legend fonts. */
    public static final class CoordinateMap implements JRChartCustomizer {
        @Override
        public void customize(JFreeChart chart, JRChart jrChart) {
            Font tick = new Font("DejaVu Sans", Font.PLAIN, 9);
            Font label = new Font("DejaVu Sans", Font.PLAIN, 10);
            if (chart.getLegend() != null) {
                chart.getLegend().setItemFont(label);
            }
            if (chart.getPlot() instanceof XYPlot plot) {
                plot.getDomainAxis().setTickLabelFont(tick);
                plot.getDomainAxis().setLabelFont(label);
                plot.getRangeAxis().setTickLabelFont(tick);
                plot.getRangeAxis().setLabelFont(label);
                plot.setBackgroundPaint(Color.WHITE);
            }
        }
    }
}
