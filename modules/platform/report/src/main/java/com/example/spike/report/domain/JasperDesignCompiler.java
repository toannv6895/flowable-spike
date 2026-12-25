package com.example.spike.report.domain;

import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.design.JRDesignBand;
import net.sf.jasperreports.engine.design.JRDesignExpression;
import net.sf.jasperreports.engine.design.JRDesignField;
import net.sf.jasperreports.engine.design.JRDesignGroup;
import net.sf.jasperreports.engine.design.JRDesignLine;
import net.sf.jasperreports.engine.design.JRDesignParameter;
import net.sf.jasperreports.engine.design.JRDesignRectangle;
import net.sf.jasperreports.engine.design.JRDesignSection;
import net.sf.jasperreports.engine.design.JRDesignSortField;
import net.sf.jasperreports.engine.design.JRDesignStaticText;
import net.sf.jasperreports.engine.design.JRDesignStyle;
import net.sf.jasperreports.engine.design.JRDesignTextField;
import net.sf.jasperreports.engine.design.JRDesignVariable;
import net.sf.jasperreports.engine.design.JasperDesign;
import net.sf.jasperreports.engine.type.CalculationEnum;
import net.sf.jasperreports.engine.type.HorizontalTextAlignEnum;
import net.sf.jasperreports.engine.type.ResetTypeEnum;
import net.sf.jasperreports.engine.type.SortFieldTypeEnum;
import net.sf.jasperreports.engine.type.SortOrderEnum;
import net.sf.jasperreports.engine.type.SplitTypeEnum;
import net.sf.jasperreports.engine.type.WhenNoDataTypeEnum;

import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compiles a validated {@code ReportDefinition} into a {@link JasperDesign}
 * through the JasperReports API. Building the design object directly (not
 * JRXML text) keeps the adapter independent of JRXML format changes between
 * JasperReports versions; the canonical schema stays the source of truth.
 *
 * <p>MVP mapping: bands, groups (max 2), variables with page/group/report
 * reset, table elements flattened into the detail band with a repeating
 * column header in the page header and footer expressions in the summary,
 * text/field/line/shape/page-number elements, DejaVu Sans for Vietnamese.
 * Chart (jasperreports-charts), barcode/QR (ZXing) and image elements map to Jasper image/chart elements.
 */
public final class JasperDesignCompiler {

    public static final String FONT_FAMILY = "DejaVu Sans";
    private static final double MM_TO_PT = 72.0 / 25.4;
    private static final Map<String, double[]> PAGE_MM = Map.of(
            "A4", new double[]{210, 297},
            "A5", new double[]{148, 210},
            "LETTER", new double[]{216, 279});

    private final JasperExpressionCompiler expressions = new JasperExpressionCompiler();

    public JasperDesign compile(Map<String, Object> definition) throws JRException {
        JasperDesign design = new JasperDesign();
        design.setName(str(definition.get("key")));
        design.setWhenNoDataType(WhenNoDataTypeEnum.NO_DATA_SECTION);
        applyPage(design, map(definition.get("page")));
        addStyles(design, list(definition.get("styles")));
        Map<String, Object> dataset = map(definition.get("dataset"));
        addFields(design, dataset);
        addSortFields(design, dataset);
        addParameters(design, list(definition.get("parameters")));
        addHiddenParameters(design, definition);
        applyWatermark(design, definition);
        Map<String, JRDesignGroup> groups = addGroups(design, list(definition.get("groups")));
        addVariables(design, list(definition.get("variables")));
        applyBands(design, definition, groups);
        return design;
    }

    private void applyPage(JasperDesign design, Map<String, Object> page) {
        double[] size = PAGE_MM.getOrDefault(str(page.get("size")), PAGE_MM.get("A4"));
        boolean landscape = "LANDSCAPE".equals(str(page.get("orientation")));
        int width = pt(landscape ? size[1] : size[0]);
        int height = pt(landscape ? size[0] : size[1]);
        Map<String, Object> margins = map(page.get("margins"));
        int left = pt(lengthMm(map(margins.get("left"))));
        int right = pt(lengthMm(map(margins.get("right"))));
        design.setPageWidth(width);
        design.setPageHeight(height);
        design.setLeftMargin(left);
        design.setRightMargin(right);
        design.setTopMargin(pt(lengthMm(map(margins.get("top")))));
        design.setBottomMargin(pt(lengthMm(map(margins.get("bottom")))));
        design.setColumnWidth(width - left - right);
    }

    private void addStyles(JasperDesign design, List<Map<String, Object>> styles)
            throws JRException {
        JRDesignStyle base = new JRDesignStyle();
        base.setName("base");
        base.setFontName(FONT_FAMILY);
        base.setFontSize(10f);
        base.setPdfFontName(FONT_FAMILY);
        base.setPdfEncoding("UTF-8");
        design.addStyle(base);
        for (Map<String, Object> style : styles) {
            JRDesignStyle jr = new JRDesignStyle();
            jr.setName(str(style.get("key")));
            jr.setFontName(FONT_FAMILY);
            jr.setPdfFontName(FONT_FAMILY);
            jr.setPdfEncoding("UTF-8");
            if (style.get("fontSizePt") instanceof Number n) {
                jr.setFontSize(n.floatValue());
            }
            jr.setBold(Boolean.TRUE.equals(style.get("bold")));
            jr.setItalic(Boolean.TRUE.equals(style.get("italic")));
            if (str(style.get("color")) != null) {
                jr.setForecolor(Color.decode(str(style.get("color"))));
            }
            if (str(style.get("backgroundColor")) != null) {
                jr.setBackcolor(Color.decode(str(style.get("backgroundColor"))));
                jr.setMode(net.sf.jasperreports.engine.type.ModeEnum.OPAQUE);
            }
            design.addStyle(jr);
        }
    }

    private void addFields(JasperDesign design, Map<String, Object> dataset)
            throws JRException {
        for (Map<String, Object> field : list(dataset.get("fields"))) {
            JRDesignField jr = new JRDesignField();
            jr.setName(str(field.get("key")));
            jr.setValueClass(switch (str(field.get("type")) == null
                    ? "STRING" : str(field.get("type"))) {
                case "NUMBER", "MONEY" -> BigDecimal.class;
                case "BOOLEAN" -> Boolean.class;
                case "DATE" -> java.time.LocalDate.class;
                case "DATETIME" -> java.time.LocalDateTime.class;
                default -> String.class;
            });
            design.addField(jr);
        }
    }

    private void addSortFields(JasperDesign design, Map<String, Object> dataset) throws JRException {
        for (Map<String, Object> sort : list(dataset.get("sort"))) {
            JRDesignSortField jr = new JRDesignSortField();
            jr.setName(str(sort.get("field")));
            jr.setType(SortFieldTypeEnum.FIELD);
            jr.setOrder("DESC".equals(str(sort.get("direction")))
                    ? SortOrderEnum.DESCENDING : SortOrderEnum.ASCENDING);
            design.addSortField(jr);
        }
    }

    private void addParameters(JasperDesign design, List<Map<String, Object>> parameters)
            throws JRException {
        for (Map<String, Object> parameter : parameters) {
            JRDesignParameter jr = new JRDesignParameter();
            jr.setName(str(parameter.get("key")));
            jr.setValueClass(switch (str(parameter.get("type")) == null
                    ? "STRING" : str(parameter.get("type"))) {
                case "NUMBER" -> BigDecimal.class;
                case "BOOLEAN" -> Boolean.class;
                case "DATE" -> java.time.LocalDate.class;
                case "DATETIME" -> java.time.LocalDateTime.class;
                default -> String.class;
            });
            design.addParameter(jr);
        }
    }

    private Map<String, JRDesignGroup> addGroups(JasperDesign design,
                                                 List<Map<String, Object>> groups)
            throws JRException {
        Map<String, JRDesignGroup> byKey = new LinkedHashMap<>();
        for (Map<String, Object> group : groups) {
            JRDesignGroup jr = new JRDesignGroup();
            jr.setName(str(group.get("key")));
            jr.setExpression(expression("$F{" + str(group.get("field")) + "}"));
            jr.setReprintHeaderOnEachPage(
                    !Boolean.FALSE.equals(group.get("repeatHeader")));
            jr.setStartNewPage(Boolean.TRUE.equals(group.get("startNewPage")));
            design.addGroup(jr);
            byKey.put(str(group.get("key")), jr);
        }
        return byKey;
    }

    private void addVariables(JasperDesign design, List<Map<String, Object>> variables)
            throws JRException {
        for (Map<String, Object> variable : variables) {
            JRDesignVariable jr = new JRDesignVariable();
            jr.setName(str(variable.get("key")));
            jr.setValueClass(BigDecimal.class);
            jr.setCalculation(switch (str(variable.get("calculation")) == null
                    ? "NONE" : str(variable.get("calculation"))) {
                case "SUM" -> CalculationEnum.SUM;
                case "COUNT" -> CalculationEnum.COUNT;
                case "AVERAGE" -> CalculationEnum.AVERAGE;
                case "MIN" -> CalculationEnum.LOWEST;
                case "MAX" -> CalculationEnum.HIGHEST;
                default -> CalculationEnum.NOTHING;
            });
            jr.setExpression(expression(expressions.compile(map(variable.get("expression")))));
            jr.setInitialValueExpression(expression("java.math.BigDecimal.ZERO"));
            switch (str(variable.get("resetScope")) == null
                    ? "REPORT" : str(variable.get("resetScope"))) {
                case "PAGE" -> jr.setResetType(ResetTypeEnum.PAGE);
                case "GROUP" -> {
                    jr.setResetType(ResetTypeEnum.GROUP);
                    jr.setResetGroup(str(variable.get("resetGroup")));
                }
                default -> jr.setResetType(ResetTypeEnum.REPORT);
            }
            design.addVariable(jr);
        }
    }

    private void applyBands(JasperDesign design, Map<String, Object> definition,
                            Map<String, JRDesignGroup> groups) {
        List<Map<String, Object>> bands = list(definition.get("bands"));
        // Table flattening needs the page header (column labels, repeated)
        // and summary (footer expressions); synthesise them when absent.
        Map<String, Object> table = findTable(bands);
        boolean hasPageHeader = bands.stream()
                .anyMatch(b -> "PAGE_HEADER".equals(str(b.get("type"))));
        boolean hasSummary = bands.stream()
                .anyMatch(b -> "SUMMARY".equals(str(b.get("type"))));
        if (table != null && !hasPageHeader) {
            design.setPageHeader(tableHeaderBand(table));
        }
        for (Map<String, Object> band : bands) {
            JRDesignBand jr = band(band, table);
            switch (str(band.get("type"))) {
                case "TITLE" -> design.setTitle(jr);
                case "PAGE_HEADER" -> design.setPageHeader(mergeHeader(jr, table));
                case "PAGE_FOOTER" -> design.setPageFooter(jr);
                case "SUMMARY" -> design.setSummary(mergeSummary(jr, table));
                case "NO_DATA" -> design.setNoData(jr);
                case "DETAIL" -> ((JRDesignSection) design.getDetailSection()).addBand(jr);
                case "GROUP_HEADER" -> ((JRDesignSection) groups
                        .get(str(band.get("groupKey"))).getGroupHeaderSection()).addBand(jr);
                case "GROUP_FOOTER" -> ((JRDesignSection) groups
                        .get(str(band.get("groupKey"))).getGroupFooterSection()).addBand(jr);
                default -> throw new IllegalArgumentException(
                        "Loại dải không hỗ trợ: " + band.get("type"));
            }
        }
        if (table != null && !hasSummary && hasFooter(table)) {
            design.setSummary(tableFooterBand(table));
        }
    }

    private JRDesignBand band(Map<String, Object> band, Map<String, Object> table) {
        JRDesignBand jr = new JRDesignBand();
        jr.setHeight(Math.max(1, pt(lengthMm(map(band.get("height"))))));
        jr.setSplitType(switch (str(band.get("splitType")) == null
                ? "STRETCH" : str(band.get("splitType"))) {
            case "PREVENT" -> SplitTypeEnum.PREVENT;
            case "IMMEDIATE" -> SplitTypeEnum.IMMEDIATE;
            default -> SplitTypeEnum.STRETCH;
        });
        if (band.get("printWhen") != null) {
            jr.setPrintWhenExpression(expression(
                    expressions.compile(map(band.get("printWhen")))));
        }
        for (Map<String, Object> element : list(band.get("elements"))) {
            createElements(element).forEach(jr::addElement);
        }
        // Grow the band to fit its elements instead of failing Jasper
        // validation when a designer element is taller than the band.
        for (net.sf.jasperreports.engine.JRElement element : jr.getElements()) {
            int bottom = element.getY() + element.getHeight();
            if (bottom > jr.getHeight()) {
                jr.setHeight(bottom);
            }
        }
        return jr;
    }

    /**
     * Catalog element mapping. Hidden parameters ({@code __spark_},
     * {@code __map_}, {@code __sub_}, {@code __subdata_}) are filled by
     * the renderer from already-authorised rows / server-resolved
     * subreport definitions; template authors cannot supply them
     * (parameter allowlist in the renderer/service).
     */
    private List<net.sf.jasperreports.engine.JRElement> createElements(
            Map<String, Object> element) {
        String type = str(element.get("type"));
        int x = pt(lengthMm(map(element.get("x"))));
        int y = pt(lengthMm(map(element.get("y"))));
        int width = Math.max(1, pt(lengthMm(map(element.get("width")))));
        int height = Math.max(1, pt(lengthMm(map(element.get("height")))));
        String style = str(element.get("styleKey")) == null
                ? "base" : str(element.get("styleKey"));
        List<net.sf.jasperreports.engine.JRElement> out = new ArrayList<>();
        switch (type == null ? "" : type) {
            case "TEXT" -> {
                JRDesignStaticText text = new JRDesignStaticText();
                text.setText(str(element.get("text")) == null ? "" : str(element.get("text")));
                place(text, x, y, width, height, style, element);
                out.add(text);
            }
            case "SIGNATURE" -> {
                // Label, signing line, signer name expression below.
                JRDesignStaticText label = new JRDesignStaticText();
                label.setText(str(element.get("text")) == null
                        ? "Ký tên" : str(element.get("text")));
                place(label, x, y, width, Math.max(10, height / 3),
                        style, element);
                out.add(label);
                JRDesignLine line = new JRDesignLine();
                place(line, x, y + height * 2 / 3, width, 1, style, element);
                out.add(line);
                if (element.get("expression") != null) {
                    out.add(textField(
                            expressions.compile(map(element.get("expression"))),
                            x, y + height * 2 / 3 + 2, width,
                            Math.max(10, height / 3), style, null, "CENTER"));
                }
            }
            case "FIELD" -> out.add(textField(
                    expressions.compile(map(element.get("expression"))),
                    x, y, width, height, style, str(element.get("format")), null));
            case "CHECKBOX" -> out.add(textField(
                    "(Boolean.TRUE.equals("
                            + expressions.compile(map(element.get("expression")))
                            + ") ? \"\\u2611 \" : \"\\u2610 \") + "
                            + quote(str(element.get("text"))),
                    x, y, width, height, style, null, null));
            case "PAGE_NUMBER" -> out.add(textField(
                    "\"Trang \" + $V{PAGE_NUMBER}", x, y, width, height, style, null, null));
            case "LINE" -> {
                JRDesignLine line = new JRDesignLine();
                boolean vertical = "VERTICAL".equals(str(element.get("direction")));
                place(line, x, y, vertical ? 1 : width,
                        vertical ? height : 1, style, element);
                out.add(line);
            }
            case "SHAPE" -> {
                String kind = str(element.get("shapeKind"));
                if ("ELLIPSE".equals(kind)) {
                    var ellipse = new net.sf.jasperreports.engine.design
                            .JRDesignEllipse(null);
                    place(ellipse, x, y, width, height, style, element);
                    out.add(ellipse);
                } else {
                    JRDesignRectangle rect = new JRDesignRectangle();
                    if ("ROUNDED_RECTANGLE".equals(kind)) {
                        rect.setRadius(12);
                    }
                    place(rect, x, y, width, height, style, element);
                    out.add(rect);
                }
            }
            case "TABLE" -> addTableColumns(out, element);
            case "BARCODE", "QR_CODE" -> {
                var image = new net.sf.jasperreports.engine.design.JRDesignImage(null);
                String kind = "QR_CODE".equals(type) ? "QR" : "CODE128";
                image.setExpression(new JRDesignExpression(
                        "com.example.spike.report.domain.BarcodeImages.render("
                                + expressions.compile(map(element.get("expression")))
                                + ", \"" + kind + "\")"));
                image.setScaleImage(net.sf.jasperreports.engine.type.ScaleImageEnum.RETAIN_SHAPE);
                place(image, x, y, width, height, style, element);
                out.add(image);
            }
            case "IMAGE" -> {
                var image = new net.sf.jasperreports.engine.design.JRDesignImage(null);
                image.setExpression(new JRDesignExpression(
                        expressions.compile(map(element.get("expression")))));
                image.setScaleImage(net.sf.jasperreports.engine.type.ScaleImageEnum.RETAIN_SHAPE);
                place(image, x, y, width, height, style, element);
                out.add(image);
            }
            case "CHART" -> out.add(chart(element, x, y, width, height));
            case "GAUGE" -> {
                Map<String, Object> spec = map(element.get("gauge"));
                var image = new net.sf.jasperreports.engine.design.JRDesignImage(null);
                image.setExpression(new JRDesignExpression(
                        "com.example.spike.report.domain.ElementImages.gauge("
                                + expressions.compile(map(element.get("expression")))
                                + ", " + number(spec.get("min"), 0)
                                + ", " + number(spec.get("max"), 100)
                                + ", " + quote(str(spec.get("label"))) + ")"));
                image.setScaleImage(net.sf.jasperreports.engine.type.ScaleImageEnum.RETAIN_SHAPE);
                place(image, x, y, width, height, style, element);
                out.add(image);
            }
            case "SPARKLINE", "MAP" -> {
                var image = new net.sf.jasperreports.engine.design.JRDesignImage(null);
                String prefix = "MAP".equals(type) ? "__map_" : "__spark_";
                image.setExpression(new JRDesignExpression(
                        "$P{" + prefix + str(element.get("key")) + "}"));
                image.setScaleImage(net.sf.jasperreports.engine.type.ScaleImageEnum.RETAIN_SHAPE);
                place(image, x, y, width, height, style, element);
                out.add(image);
            }
            case "PAGE_BREAK" -> {
                var breakElement = new net.sf.jasperreports.engine.design
                        .JRDesignBreak();
                breakElement.setType(net.sf.jasperreports.engine.type
                        .BreakTypeEnum.PAGE);
                breakElement.setX(x);
                breakElement.setY(y);
                out.add(breakElement);
            }
            case "CONTAINER" -> {
                var frame = new net.sf.jasperreports.engine.design
                        .JRDesignFrame();
                place(frame, x, y, width, height, style, element);
                for (Map<String, Object> child
                        : list(map(element.get("container")).get("elements"))) {
                    createElements(child).forEach(frame::addElement);
                }
                out.add(frame);
            }
            case "TOC" -> {
                // Entries only: page numbers are not known at design
                // time, so none are fabricated.
                int lineY = y;
                int lineHeight = Math.max(12, height
                        / Math.max(1, list(map(element.get("toc"))
                                .get("entries")).size()));
                for (Map<String, Object> entry
                        : list(map(element.get("toc")).get("entries"))) {
                    int level = entry.get("level") instanceof Number n
                            ? Math.max(1, Math.min(3, n.intValue())) : 1;
                    JRDesignStaticText text = new JRDesignStaticText();
                    text.setText(str(entry.get("label")));
                    text.setBold(level == 1);
                    place(text, x + (level - 1) * 18, lineY,
                            Math.max(1, width - (level - 1) * 18),
                            lineHeight, style, element);
                    out.add(text);
                    lineY += lineHeight;
                }
            }
            case "CROSSTAB" -> out.add(crosstab(element, x, y, width));
            case "SUBREPORT" -> {
                var sub = new net.sf.jasperreports.engine.design
                        .JRDesignSubreport(null);
                String key = str(element.get("key"));
                sub.setExpression(expression("$P{__sub_" + key + "}"));
                sub.setDataSourceExpression(
                        expression("$P{__subdata_" + key + "}"));
                for (Map<String, Object> mapping
                        : list(map(element.get("subreport"))
                                .get("parameters"))) {
                    var parameter = new net.sf.jasperreports.engine.design
                            .JRDesignSubreportParameter();
                    parameter.setName(str(mapping.get("key")));
                    parameter.setExpression(expression(expressions
                            .compile(map(mapping.get("expression")))));
                    try {
                        sub.addParameter(parameter);
                    } catch (JRException e) {
                        throw new IllegalArgumentException(
                                "Tham số báo cáo con bị trùng", e);
                    }
                }
                place(sub, x, y, width, height, style, element);
                out.add(sub);
            }
            default -> throw new IllegalArgumentException(
                    "Phần tử chưa hỗ trợ ở lát này: " + type);
        }
        return out;
    }

    /** Real Jasper crosstab over the main dataset (summary band). */
    private net.sf.jasperreports.crosstabs.design.JRDesignCrosstab crosstab(
            Map<String, Object> element, int x, int y, int width) {
        Map<String, Object> spec = map(element.get("crosstab"));
        String rowField = str(spec.get("rowField"));
        String columnField = str(spec.get("columnField"));
        String measureField = str(spec.get("measureField"));
        String aggregation = str(spec.get("aggregation")) == null
                ? "SUM" : str(spec.get("aggregation"));
        String format = str(spec.get("format")) == null
                ? "#,##0" : str(spec.get("format"));
        boolean totals = !Boolean.FALSE.equals(spec.get("showTotals"));
        int rowHeaderWidth = Math.max(70, width / 4);
        int cellWidth = Math.max(56, (width - rowHeaderWidth) / 4);
        int cellHeight = 18;
        try {
            var crosstab = new net.sf.jasperreports.crosstabs.design
                    .JRDesignCrosstab(null);
            crosstab.setX(x);
            crosstab.setY(y);
            crosstab.setWidth(width);
            crosstab.setRepeatColumnHeaders(true);
            var dataset = new net.sf.jasperreports.crosstabs.design
                    .JRDesignCrosstabDataset();
            dataset.setDataPreSorted(false);
            crosstab.setDataset(dataset);

            var rowGroup = new net.sf.jasperreports.crosstabs.design
                    .JRDesignCrosstabRowGroup();
            rowGroup.setName("rowGroup");
            rowGroup.setWidth(rowHeaderWidth);
            rowGroup.setBucket(bucket(rowField));
            rowGroup.setTotalPosition(totals
                    ? net.sf.jasperreports.crosstabs.type
                            .CrosstabTotalPositionEnum.END
                    : net.sf.jasperreports.crosstabs.type
                            .CrosstabTotalPositionEnum.NONE);
            rowGroup.setHeader(cell("$V{rowGroup}", rowHeaderWidth,
                    cellHeight, null, true));
            rowGroup.setTotalHeader(cellText("Tổng", rowHeaderWidth,
                    cellHeight, true));
            crosstab.addRowGroup(rowGroup);

            var columnGroup = new net.sf.jasperreports.crosstabs.design
                    .JRDesignCrosstabColumnGroup();
            columnGroup.setName("columnGroup");
            columnGroup.setHeight(cellHeight);
            columnGroup.setBucket(bucket(columnField));
            columnGroup.setTotalPosition(totals
                    ? net.sf.jasperreports.crosstabs.type
                            .CrosstabTotalPositionEnum.END
                    : net.sf.jasperreports.crosstabs.type
                            .CrosstabTotalPositionEnum.NONE);
            columnGroup.setHeader(cell("$V{columnGroup}", cellWidth,
                    cellHeight, null, true));
            columnGroup.setTotalHeader(cellText("Tổng", cellWidth,
                    cellHeight, true));
            columnGroup.setCrosstabHeader(cellText(
                    str(spec.get("rowLabel")) == null
                            ? "" : str(spec.get("rowLabel")),
                    rowHeaderWidth, cellHeight, true));
            crosstab.addColumnGroup(columnGroup);

            var measure = new net.sf.jasperreports.crosstabs.design
                    .JRDesignCrosstabMeasure();
            measure.setName("measure");
            measure.setValueClassName("java.math.BigDecimal");
            measure.setCalculation(switch (aggregation) {
                case "COUNT" -> CalculationEnum.COUNT;
                case "AVERAGE" -> CalculationEnum.AVERAGE;
                case "MIN" -> CalculationEnum.LOWEST;
                case "MAX" -> CalculationEnum.HIGHEST;
                default -> CalculationEnum.SUM;
            });
            measure.setValueExpression(expression(
                    "COUNT".equals(aggregation)
                            ? "java.math.BigDecimal.ONE"
                            : "$F{" + measureField + "}"));
            crosstab.addMeasure(measure);

            // Detail cell + total cells (row/column/grand).
            crosstab.addCell(crosstabCell(null, null, cellWidth,
                    cellHeight, format));
            if (totals) {
                crosstab.addCell(crosstabCell("rowGroup", null, cellWidth,
                        cellHeight, format));
                crosstab.addCell(crosstabCell(null, "columnGroup",
                        cellWidth, cellHeight, format));
                crosstab.addCell(crosstabCell("rowGroup", "columnGroup",
                        cellWidth, cellHeight, format));
            }
            return crosstab;
        } catch (JRException e) {
            throw new IllegalArgumentException(
                    "Không dựng được bảng chéo: " + e.getMessage(), e);
        }
    }

    private net.sf.jasperreports.crosstabs.design.JRDesignCrosstabBucket
            bucket(String field) {
        var bucket = new net.sf.jasperreports.crosstabs.design
                .JRDesignCrosstabBucket();
        bucket.setExpression(expression(
                "$F{" + field + "} == null ? \"\" : "
                        + "String.valueOf($F{" + field + "})"));
        bucket.setValueClassName("java.lang.String");
        return bucket;
    }

    private net.sf.jasperreports.crosstabs.design.JRDesignCrosstabCell
            crosstabCell(String rowTotal, String columnTotal, int width,
                         int height, String format) {
        var cell = new net.sf.jasperreports.crosstabs.design
                .JRDesignCrosstabCell();
        cell.setRowTotalGroup(rowTotal);
        cell.setColumnTotalGroup(columnTotal);
        cell.setWidth(width);
        cell.setHeight(height);
        cell.setContents(cell("$V{measure}", width, height, format,
                rowTotal != null || columnTotal != null));
        return cell;
    }

    private net.sf.jasperreports.crosstabs.design.JRDesignCellContents cell(
            String expressionText, int width, int height, String format,
            boolean bold) {
        var contents = new net.sf.jasperreports.crosstabs.design
                .JRDesignCellContents();
        contents.setStyleNameReference("base");
        JRDesignTextField field = textField(expressionText, 0, 0, width,
                height, "base", format, format == null ? "LEFT" : "RIGHT");
        field.setBold(bold);
        contents.addElement(field);
        return contents;
    }

    private net.sf.jasperreports.crosstabs.design.JRDesignCellContents
            cellText(String text, int width, int height, boolean bold) {
        var contents = new net.sf.jasperreports.crosstabs.design
                .JRDesignCellContents();
        contents.setStyleNameReference("base");
        JRDesignStaticText label = new JRDesignStaticText();
        label.setText(text);
        label.setX(0);
        label.setY(0);
        label.setWidth(width);
        label.setHeight(height);
        label.setStyleNameReference("base");
        label.setBold(bold);
        contents.addElement(label);
        return contents;
    }

    /** Declares renderer-filled hidden parameters for catalog elements. */
    private void addHiddenParameters(JasperDesign design,
                                     Map<String, Object> definition)
            throws JRException {
        for (Map<String, Object> element : allElements(definition)) {
            String type = str(element.get("type"));
            String key = str(element.get("key"));
            if (key == null) {
                continue;
            }
            if ("SPARKLINE".equals(type) || "MAP".equals(type)) {
                addHidden(design, ("MAP".equals(type)
                        ? "__map_" : "__spark_") + key,
                        java.awt.image.BufferedImage.class);
            } else if ("SUBREPORT".equals(type)) {
                addHidden(design, "__sub_" + key,
                        net.sf.jasperreports.engine.JasperReport.class);
                addHidden(design, "__subdata_" + key,
                        net.sf.jasperreports.engine.JRDataSource.class);
            }
        }
    }

    private void addHidden(JasperDesign design, String name,
                           Class<?> valueClass) throws JRException {
        JRDesignParameter parameter = new JRDesignParameter();
        parameter.setName(name);
        parameter.setValueClass(valueClass);
        parameter.setForPrompting(false);
        design.addParameter(parameter);
    }

    /** All elements including container children, in band order. */
    public static List<Map<String, Object>> allElements(
            Map<String, Object> definition) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> band : list(definition.get("bands"))) {
            collectElements(list(band.get("elements")), out);
        }
        return out;
    }

    private static void collectElements(List<Map<String, Object>> elements,
                                        List<Map<String, Object>> out) {
        for (Map<String, Object> element : elements) {
            out.add(element);
            if ("CONTAINER".equals(str(element.get("type")))) {
                collectElements(list(map(element.get("container"))
                        .get("elements")), out);
            }
        }
    }

    /** Background watermark band (page.watermark / forced sample mark). */
    private void applyWatermark(JasperDesign design,
                                Map<String, Object> definition) {
        String watermark = str(map(definition.get("page"))
                .get("watermark"));
        if (watermark == null || watermark.isBlank()) {
            return;
        }
        JRDesignBand background = new JRDesignBand();
        background.setHeight(design.getPageHeight()
                - design.getTopMargin() - design.getBottomMargin());
        JRDesignStaticText text = new JRDesignStaticText();
        text.setText(watermark);
        text.setX(0);
        text.setY(background.getHeight() / 2 - 30);
        text.setWidth(design.getColumnWidth());
        text.setHeight(60);
        text.setStyleNameReference("base");
        text.setFontSize(42f);
        text.setBold(true);
        text.setForecolor(new Color(0xE2, 0xE8, 0xF0));
        text.setHorizontalTextAlign(HorizontalTextAlignEnum.CENTER);
        background.addElement(text);
        design.setBackground(background);
    }

    private static String quote(String text) {
        if (text == null) {
            return "\"\"";
        }
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r") + "\"";
    }

    private static String number(Object value, double fallback) {
        return value instanceof Number n
                ? Double.toString(n.doubleValue())
                : Double.toString(fallback);
    }

    private net.sf.jasperreports.charts.design.JRDesignChart chart(
            Map<String, Object> element, int x, int y, int width, int height) {
        Map<String, Object> spec = map(element.get("chart"));
        String chartType = str(spec.get("chartType"));
        var type = switch (chartType == null ? "BAR" : chartType) {
            case "LINE" -> net.sf.jasperreports.charts.type.ChartTypeEnum.LINE;
            case "PIE" -> net.sf.jasperreports.charts.type.ChartTypeEnum.PIE;
            default -> net.sf.jasperreports.charts.type.ChartTypeEnum.BAR;
        };
        var chart = new net.sf.jasperreports.charts.design.JRDesignChart(null, type);
        chart.setX(x); chart.setY(y); chart.setWidth(width); chart.setHeight(height);
        chart.setShowLegend(Boolean.TRUE);
        chart.setEvaluationTime(
                net.sf.jasperreports.engine.type.EvaluationTimeEnum.REPORT);
        if (str(spec.get("title")) != null) {
            chart.setTitleExpression(new JRDesignExpression(
                    "\"" + str(spec.get("title")).replace("\\", "").replace("\"", "") + "\""));
        }
        if (type == net.sf.jasperreports.charts.type.ChartTypeEnum.PIE) {
            var dataset = new net.sf.jasperreports.charts.design.JRDesignPieDataset(null);
            var series = new net.sf.jasperreports.charts.design.JRDesignPieSeries();
            series.setKeyExpression(new JRDesignExpression(
                    expressions.compile(map(spec.get("categoryExpression")))));
            series.setValueExpression(new JRDesignExpression(
                    expressions.compile(map(spec.get("valueExpression")))));
            dataset.addPieSeries(series);
            chart.setDataset(dataset);
        } else {
            var dataset = new net.sf.jasperreports.charts.design.JRDesignCategoryDataset(null);
            var series = new net.sf.jasperreports.charts.design.JRDesignCategorySeries();
            series.setSeriesExpression(new JRDesignExpression("\"\""));
            series.setCategoryExpression(new JRDesignExpression(
                    expressions.compile(map(spec.get("categoryExpression")))));
            series.setValueExpression(new JRDesignExpression(
                    expressions.compile(map(spec.get("valueExpression")))));
            dataset.addCategorySeries(series);
            chart.setDataset(dataset);
        }
        return chart;
    }

    private void addTableColumns(
            List<net.sf.jasperreports.engine.JRElement> band,
            Map<String, Object> element) {
        int x = pt(lengthMm(map(element.get("x"))));
        int y = pt(lengthMm(map(element.get("y"))));
        int height = Math.max(1, pt(lengthMm(map(element.get("height")))));
        for (Map<String, Object> column : list(map(element.get("table")).get("columns"))) {
            int width = Math.max(1, pt(lengthMm(map(column.get("width")))));
            band.add(textField(
                    expressions.compile(map(column.get("expression"))),
                    x, y, width, height, "base", str(column.get("format")),
                    str(column.get("align"))));
            x += width;
        }
    }

    private JRDesignBand tableHeaderBand(Map<String, Object> tableElement) {
        JRDesignBand band = new JRDesignBand();
        int height = Math.max(14, pt(lengthMm(map(tableElement.get("height")))));
        band.setHeight(height);
        int x = pt(lengthMm(map(tableElement.get("x"))));
        for (Map<String, Object> column : list(map(tableElement.get("table")).get("columns"))) {
            int width = Math.max(1, pt(lengthMm(map(column.get("width")))));
            JRDesignStaticText label = new JRDesignStaticText();
            label.setText(str(column.get("label")));
            label.setX(x);
            label.setY(0);
            label.setWidth(width);
            label.setHeight(height);
            label.setStyleNameReference("base");
            label.setBold(true);
            label.setHorizontalTextAlign(align(str(column.get("align"))));
            band.addElement(label);
            x += width;
        }
        return band;
    }

    private JRDesignBand tableFooterBand(Map<String, Object> tableElement) {
        JRDesignBand band = new JRDesignBand();
        int height = Math.max(14, pt(lengthMm(map(tableElement.get("height")))));
        band.setHeight(height);
        int x = pt(lengthMm(map(tableElement.get("x"))));
        for (Map<String, Object> column : list(map(tableElement.get("table")).get("columns"))) {
            int width = Math.max(1, pt(lengthMm(map(column.get("width")))));
            if (column.get("footerExpression") != null) {
                band.addElement(textField(
                        expressions.compile(map(column.get("footerExpression"))),
                        x, 0, width, height, "base", str(column.get("format")),
                        str(column.get("align"))));
            }
            x += width;
        }
        return band;
    }

    private JRDesignBand mergeHeader(JRDesignBand existing, Map<String, Object> table) {
        if (table == null) {
            return existing;
        }
        JRDesignBand header = tableHeaderBand(table);
        header.setHeight(existing.getHeight() + header.getHeight());
        for (Object element : existing.getElements()) {
            header.addElement((net.sf.jasperreports.engine.JRElement) element);
        }
        return header;
    }

    private JRDesignBand mergeSummary(JRDesignBand existing, Map<String, Object> table) {
        if (table == null || !hasFooter(table)) {
            return existing;
        }
        JRDesignBand footer = tableFooterBand(table);
        int offset = existing.getHeight();
        footer.setHeight(offset + footer.getHeight());
        for (Object element : existing.getElements()) {
            footer.addElement((net.sf.jasperreports.engine.JRElement) element);
        }
        return footer;
    }

    private JRDesignTextField textField(String expressionText, int x, int y, int width,
                                        int height, String style, String format,
                                        String align) {
        JRDesignTextField field = new JRDesignTextField();
        field.setExpression(expression(expressionText));
        field.setX(x);
        field.setY(y);
        field.setWidth(width);
        field.setHeight(height);
        field.setStyleNameReference(style);
        field.setTextAdjust(net.sf.jasperreports.engine.type.TextAdjustEnum.STRETCH_HEIGHT);
        field.setBlankWhenNull(true);
        if (format != null) {
            field.setPattern(format);
        }
        field.setHorizontalTextAlign(align(align));
        return field;
    }

    private void place(net.sf.jasperreports.engine.design.JRDesignElement element,
                       int x, int y, int width, int height, String style,
                       Map<String, Object> source) {
        element.setX(x);
        element.setY(y);
        element.setWidth(width);
        element.setHeight(height);
        element.setStyleNameReference(style);
        if (source.get("printWhen") != null) {
            element.setPrintWhenExpression(expression(
                    expressions.compile(map(source.get("printWhen")))));
        }
    }

    private HorizontalTextAlignEnum align(String align) {
        return switch (align == null ? "LEFT" : align) {
            case "CENTER" -> HorizontalTextAlignEnum.CENTER;
            case "RIGHT" -> HorizontalTextAlignEnum.RIGHT;
            case "JUSTIFY" -> HorizontalTextAlignEnum.JUSTIFIED;
            default -> HorizontalTextAlignEnum.LEFT;
        };
    }

    private Map<String, Object> findTable(List<Map<String, Object>> bands) {
        for (Map<String, Object> band : bands) {
            for (Map<String, Object> element : list(band.get("elements"))) {
                if ("TABLE".equals(str(element.get("type")))) {
                    return element;
                }
            }
        }
        return null;
    }

    private boolean hasFooter(Map<String, Object> tableElement) {
        return list(map(tableElement.get("table")).get("columns")).stream()
                .anyMatch(c -> c.get("footerExpression") != null);
    }

    private JRDesignExpression expression(String text) {
        JRDesignExpression expression = new JRDesignExpression();
        expression.setText(text);
        return expression;
    }

    private static int pt(double mm) {
        return (int) Math.round(mm * MM_TO_PT);
    }

    private static double lengthMm(Map<String, Object> length) {
        if (length == null || !(length.get("value") instanceof Number n)) {
            return 0;
        }
        return "pt".equals(str(length.get("unit")))
                ? n.doubleValue() * 25.4 / 72.0 : n.doubleValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        if (!(value instanceof List<?> raw)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : raw) {
            if (item instanceof Map) {
                out.add((Map<String, Object>) item);
            }
        }
        return out;
    }

    private static String str(Object value) {
        return value instanceof String s ? s : null;
    }
}
