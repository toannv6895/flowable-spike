package com.example.spike.report.domain;

import net.sf.jasperreports.charts.design.JRDesignCategoryDataset;
import net.sf.jasperreports.charts.design.JRDesignCategorySeries;
import net.sf.jasperreports.charts.design.JRDesignChart;
import net.sf.jasperreports.charts.design.JRDesignDataRange;
import net.sf.jasperreports.charts.design.JRDesignMeterPlot;
import net.sf.jasperreports.charts.design.JRDesignPieDataset;
import net.sf.jasperreports.charts.design.JRDesignScatterPlot;
import net.sf.jasperreports.charts.design.JRDesignValueDataset;
import net.sf.jasperreports.charts.design.JRDesignValueDisplay;
import net.sf.jasperreports.charts.design.JRDesignXyDataset;
import net.sf.jasperreports.charts.design.JRDesignXySeries;
import net.sf.jasperreports.charts.type.ChartTypeEnum;
import net.sf.jasperreports.charts.type.PlotOrientationEnum;
import net.sf.jasperreports.charts.util.JRMeterInterval;
import net.sf.jasperreports.crosstabs.design.JRDesignCellContents;
import net.sf.jasperreports.crosstabs.design.JRDesignCrosstab;
import net.sf.jasperreports.crosstabs.design.JRDesignCrosstabBucket;
import net.sf.jasperreports.crosstabs.design.JRDesignCrosstabCell;
import net.sf.jasperreports.crosstabs.design.JRDesignCrosstabColumnGroup;
import net.sf.jasperreports.crosstabs.design.JRDesignCrosstabDataset;
import net.sf.jasperreports.crosstabs.design.JRDesignCrosstabMeasure;
import net.sf.jasperreports.crosstabs.design.JRDesignCrosstabRowGroup;
import net.sf.jasperreports.crosstabs.type.CrosstabTotalPositionEnum;
import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.design.JRDesignBand;
import net.sf.jasperreports.engine.design.JRDesignBreak;
import net.sf.jasperreports.engine.design.JRDesignConditionalStyle;
import net.sf.jasperreports.engine.design.JRDesignElement;
import net.sf.jasperreports.engine.design.JRDesignElementDataset;
import net.sf.jasperreports.engine.design.JRDesignExpression;
import net.sf.jasperreports.engine.design.JRDesignField;
import net.sf.jasperreports.engine.design.JRDesignFont;
import net.sf.jasperreports.engine.design.JRDesignFrame;
import net.sf.jasperreports.engine.design.JRDesignGroup;
import net.sf.jasperreports.engine.design.JRDesignImage;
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
import net.sf.jasperreports.engine.type.BreakTypeEnum;
import net.sf.jasperreports.engine.type.CalculationEnum;
import net.sf.jasperreports.engine.type.DatasetResetTypeEnum;
import net.sf.jasperreports.engine.type.EvaluationTimeEnum;
import net.sf.jasperreports.engine.type.HorizontalImageAlignEnum;
import net.sf.jasperreports.engine.type.HorizontalTextAlignEnum;
import net.sf.jasperreports.engine.type.HyperlinkTargetEnum;
import net.sf.jasperreports.engine.type.HyperlinkTypeEnum;
import net.sf.jasperreports.engine.type.IncrementTypeEnum;
import net.sf.jasperreports.engine.type.LineStyleEnum;
import net.sf.jasperreports.engine.type.ModeEnum;
import net.sf.jasperreports.engine.type.OnErrorTypeEnum;
import net.sf.jasperreports.engine.type.ResetTypeEnum;
import net.sf.jasperreports.engine.type.ScaleImageEnum;
import net.sf.jasperreports.engine.type.SortFieldTypeEnum;
import net.sf.jasperreports.engine.type.SortOrderEnum;
import net.sf.jasperreports.engine.type.SplitTypeEnum;
import net.sf.jasperreports.engine.type.VerticalImageAlignEnum;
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
 * <p>Element catalog (24 types): text/field/line/shape/page-number/table
 * flattened as before; image (embedded data only, see
 * {@link ReportImageSource}), chart bar/line/area/pie/doughnut, barcode
 * CODE128/EAN13 and QR (ZXing, see {@link ReportBarcodeRenderer}), matrix
 * as a real Jasper crosstab, rich text (sanitised styled markup),
 * container frame with offset children, page break, checkbox, gauge
 * meter, sparkline, date-time, hyperlink, signature, and map as a
 * coordinate scatter (no basemap tiles: fetching tiles would be an
 * external call from the renderer). Lat render 2026-12-25 bo sung
 * CROSSTAB (bang cheo that, canh MATRIX), TOC entries (khong bia so
 * trang), SUBREPORT that qua hidden parameter do server phan giai,
 * sparkline/map dang anh tong hop tu dong da phan quyen, watermark
 * trang. Hidden parameter (__spark_/__map_/__sub_/__subdata_) chi
 * renderer dien; tac gia template khong gui duoc (allowlist).
 */
public final class JasperDesignCompiler {

    public static final String FONT_FAMILY = "DejaVu Sans";
    private static final double MM_TO_PT = 72.0 / 25.4;
    private static final Map<String, double[]> PAGE_MM = Map.of(
            "A4", new double[]{210, 297},
            "A5", new double[]{148, 210},
            "LETTER", new double[]{216, 279});
    private static final String DOMAIN = "com.example.spike.report.domain.";

    private final JasperExpressionCompiler expressions = new JasperExpressionCompiler();

    /**
     * Table element height is the canvas block height in the designer
     * (wizard default 30mm); the printed row/header/footer height is one
     * text line. Capping keeps FE-created definitions from printing
     * 30mm-tall rows while leaving row-height definitions (6mm) intact.
     */
    private static final int TABLE_ROW_MAX_PT = 18;

    /** REPORT aggregates bound to a precomputed final-total parameter.
     *  Renderer creates one compiler per compile; footer aggregate
     *  variables live in Ctx so a reused compiler cannot leak them
     *  across definitions (QA du lieu lon regression). */
    private java.util.Set<String> finalVariables = java.util.Set.of();

    private record Ctx(JasperDesign design, Map<String, String> fieldTypes,
                       Map<String, Object> definition,
                       Map<String, ReportTableLayout.Parsed> layouts,
                       ReportDependencyGraph graph,
                       java.util.Set<String> tainted,
                       Map<String, Map<String, Object>> variablesByKey,
                       java.util.Set<String> finalVariables,
                       Map<String, String> footerVariables) {
    }

    /** Masked data feeding a group/chart/crosstab/printWhen: refuse. */
    public static final class MaskedDependency extends IllegalStateException {
        private final java.util.List<String> nodeIds;

        public MaskedDependency(java.util.List<String> nodeIds) {
            super("REPORT_MASKED_AGGREGATE: dữ liệu bị che quyền đang "
                    + "nuôi tổng hợp/nhóm/biểu đồ " + nodeIds);
            this.nodeIds = java.util.List.copyOf(nodeIds);
        }

        public java.util.List<String> nodeIds() {
            return nodeIds;
        }
    }

    public JasperDesign compile(Map<String, Object> definition) throws JRException {
        return compile(definition, java.util.Set.of());
    }

    /**
     * Compiles with runtime masking applied through the dependency DAG:
     * tainted value outputs print {@code ***} (never a blank, never a
     * partial total a reader could subtract from), while tainted
     * groups/charts/crosstabs/printWhen refuse the render. Only fields,
     * parameters and variables reachable from bands are emitted
     * (minimal projection), variables in topological order.
     */
    public JasperDesign compile(Map<String, Object> definition,
                                java.util.Set<String> maskedFieldKeys)
            throws JRException {
        return compile(definition, maskedFieldKeys, false);
    }

    /** Subreport compile: the page watermark background band is
     *  full-page height and Jasper rejects it inside a subreport
     *  band, so a watermarked published report could never be a
     *  child. The parent page watermark still prints. */
    public JasperDesign compile(Map<String, Object> definition,
                                java.util.Set<String> maskedFieldKeys,
                                boolean asSubreport)
            throws JRException {
        ReportDependencyGraph graph = ReportDependencyGraph.build(definition);
        if (!graph.cycle().isEmpty()) {
            throw new IllegalStateException("REPORT_DEPENDENCY_CYCLE: "
                    + String.join(" -> ", graph.cycle()));
        }
        java.util.List<String> refused = new java.util.ArrayList<>(
                graph.structuralTaint(maskedFieldKeys));
        for (String id : graph.aggregateVisualTaint(maskedFieldKeys)) {
            if (!refused.contains(id)) {
                refused.add(id);
            }
        }
        if (!refused.isEmpty()) {
            throw new MaskedDependency(refused);
        }
        java.util.Set<String> tainted =
                graph.taintedByMaskedFields(maskedFieldKeys);
        finalVariables = ReportFinalTotals.finalVariableKeys(definition);
        JasperDesign design = new JasperDesign();
        design.setName(str(definition.get("key")));
        // 0 rows: an explicit NO_DATA band wins; otherwise print
        // title/header/footer/summary with no detail rows instead
        // of fabricating a blank row (totals read 0, table empty).
        boolean hasNoData = list(definition.get("bands")).stream()
                .anyMatch(b -> "NO_DATA".equals(str(b.get("type"))));
        design.setWhenNoDataType(hasNoData
                ? WhenNoDataTypeEnum.NO_DATA_SECTION
                : WhenNoDataTypeEnum.ALL_SECTIONS_NO_DETAIL);
        applyPage(design, map(definition.get("page")),
                landscapeFlip(definition));
        addStyles(design, list(definition.get("styles")));
        Map<String, Object> dataset = map(definition.get("dataset"));
        addFields(design, dataset, graph);
        addSortFields(design, dataset);
        addParameters(design, list(definition.get("parameters")), graph);
        addHiddenParameters(design, definition);
        if (!asSubreport) {
            applyWatermark(design, definition);
        }
        Map<String, JRDesignGroup> groups = addGroups(design,
                list(definition.get("groups")), definition);
        addVariables(design, list(definition.get("variables")), graph);
        Map<String, String> fieldTypes = new LinkedHashMap<>();
        for (Map<String, Object> field : allDatasetFields(dataset)) {
            fieldTypes.put(str(field.get("key")), str(field.get("type")));
        }
        Map<String, Map<String, Object>> variablesByKey =
                new LinkedHashMap<>();
        for (Map<String, Object> variable : list(definition.get("variables"))) {
            variablesByKey.put(str(variable.get("key")), variable);
        }
        applyBands(new Ctx(design, fieldTypes, definition,
                new LinkedHashMap<>(), graph, tainted, variablesByKey,
                finalVariables, new LinkedHashMap<>()),
                definition, groups);
        return design;
    }

    /** LANDSCAPE overflow policy: flip the page only when the shared
     *  solver proves the columns fit landscape but not portrait. */
    private boolean landscapeFlip(Map<String, Object> definition) {
        Map<String, Object> page = map(definition.get("page"));
        if ("LANDSCAPE".equals(str(page.get("orientation")))) {
            return false;
        }
        double[] size = PAGE_MM.getOrDefault(str(page.get("size")),
                PAGE_MM.get("A4"));
        Map<String, Object> margins = map(page.get("margins"));
        double landscapePrintable = Math.max(size[0], size[1])
                - lengthMm(map(margins.get("left")))
                - lengthMm(map(margins.get("right")));
        double portraitPrintable = Math.min(size[0], size[1])
                - lengthMm(map(margins.get("left")))
                - lengthMm(map(margins.get("right")));
        List<Map<String, Object>> fields =
                list(map(definition.get("dataset")).get("fields"));
        for (Map<String, Object> element : allElements(definition)) {
            if (!"TABLE".equals(str(element.get("type")))) {
                continue;
            }
            double xMm = lengthMm(map(element.get("x")));
            ReportTableLayout.Parsed parsed = ReportTableLayout.parse(
                    element, fields, landscapePrintable - xMm, 25.4 / 72.0,
                    Math.max(0, portraitPrintable - xMm));
            if (parsed.policy()
                    == ReportColumnLayout.OverflowPolicy.LANDSCAPE
                    && parsed.result().landscapeSuggested()) {
                return true;
            }
        }
        return false;
    }

    private void applyPage(JasperDesign design, Map<String, Object> page,
                           boolean flipToLandscape) {
        double[] size = PAGE_MM.getOrDefault(str(page.get("size")), PAGE_MM.get("A4"));
        boolean landscape = flipToLandscape
                || "LANDSCAPE".equals(str(page.get("orientation")));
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
                jr.setMode(ModeEnum.OPAQUE);
            }
            design.addStyle(jr);
        }
    }

    /** Truong dau chung tu + truong dong con (master-detail). */
    private static List<Map<String, Object>> allDatasetFields(
            Map<String, Object> dataset) {
        List<Map<String, Object>> fields = new ArrayList<>(
                list(dataset.get("fields")));
        Map<String, Object> detail = map(dataset.get("detail"));
        if (detail != null) {
            fields.addAll(list(detail.get("fields")));
        }
        return fields;
    }

    private void addFields(JasperDesign design, Map<String, Object> dataset,
                           ReportDependencyGraph graph)
            throws JRException {
        java.util.Set<String> required = graph.requiredFields();
        for (Map<String, Object> field : allDatasetFields(dataset)) {
            if (!required.contains(str(field.get("key")))) {
                continue;
            }
            JRDesignField jr = new JRDesignField();
            jr.setName(str(field.get("key")));
            jr.setValueClass(valueClass(str(field.get("type"))));
            design.addField(jr);
        }
    }

    private static Class<?> valueClass(String type) {
        return switch (type == null ? "STRING" : type) {
            case "NUMBER", "MONEY" -> BigDecimal.class;
            case "BOOLEAN" -> Boolean.class;
            case "DATE" -> java.time.LocalDate.class;
            case "DATETIME" -> java.time.LocalDateTime.class;
            default -> String.class;
        };
    }

    private void addSortFields(JasperDesign design, Map<String, Object> dataset)
            throws JRException {
        for (Map<String, Object> sort : list(dataset.get("sort"))) {
            JRDesignSortField jr = new JRDesignSortField();
            jr.setName(str(sort.get("field")));
            jr.setType(SortFieldTypeEnum.FIELD);
            jr.setOrder("DESC".equals(str(sort.get("direction")))
                    ? SortOrderEnum.DESCENDING : SortOrderEnum.ASCENDING);
            design.addSortField(jr);
        }
    }

    private void addParameters(JasperDesign design, List<Map<String, Object>> parameters,
                               ReportDependencyGraph graph)
            throws JRException {
        java.util.Set<String> required = graph.requiredParameters();
        for (Map<String, Object> parameter : parameters) {
            if (!required.contains(str(parameter.get("key")))) {
                continue;
            }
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
                                                 List<Map<String, Object>> groups,
                                                 Map<String, Object> definition)
            throws JRException {
        Map<String, JRDesignGroup> byKey = new LinkedHashMap<>();
        List<Map<String, Object>> bands = list(definition.get("bands"));
        Map<String, Object> detail = bands.stream()
                .filter(b -> "DETAIL".equals(str(b.get("type"))))
                .findFirst().orElse(Map.of());
        for (Map<String, Object> group : groups) {
            JRDesignGroup jr = new JRDesignGroup();
            jr.setName(str(group.get("key")));
            jr.setExpression(expression("$F{" + str(group.get("field")) + "}"));
            jr.setReprintHeaderOnEachPage(
                    !Boolean.FALSE.equals(group.get("repeatHeader")));
            jr.setStartNewPage(Boolean.TRUE.equals(group.get("startNewPage")));
            // Orphan control: a group header must not strand at a page
            // bottom without a detail row, and a group footer must not
            // open a page detached from its last detail row. Band
            // keepWithNext/keepWithPrevious=false opts out explicitly;
            // keepTogether on the header band keeps the whole group.
            Map<String, Object> headerBand = groupBand(bands,
                    "GROUP_HEADER", str(group.get("key")));
            Map<String, Object> footerBand = groupBand(bands,
                    "GROUP_FOOTER", str(group.get("key")));
            boolean keepWithNext = headerBand == null
                    || !Boolean.FALSE.equals(headerBand.get("keepWithNext"));
            boolean keepWithPrevious = footerBand == null
                    || !Boolean.FALSE.equals(
                            footerBand.get("keepWithPrevious"));
            if (keepWithPrevious) {
                jr.setPreventOrphanFooter(true);
            }
            if (headerBand != null
                    && Boolean.TRUE.equals(headerBand.get("keepTogether"))) {
                jr.setKeepTogether(true);
            }
            if (keepWithNext) {
                int minHeight = bandHeightPt(headerBand, 8)
                        + bandHeightPt(detail, 6)
                        + (keepWithPrevious
                                ? bandHeightPt(footerBand, 0) : 0);
                jr.setMinHeightToStartNewPage(minHeight);
            }
            design.addGroup(jr);
            byKey.put(str(group.get("key")), jr);
        }
        return byKey;
    }

    private Map<String, Object> groupBand(List<Map<String, Object>> bands,
                                          String type, String groupKey) {
        return bands.stream()
                .filter(b -> type.equals(str(b.get("type")))
                        && groupKey != null
                        && groupKey.equals(str(b.get("groupKey"))))
                .findFirst().orElse(null);
    }

    private int bandHeightPt(Map<String, Object> band, double defaultMm) {
        if (band == null || band.isEmpty()) {
            return pt(defaultMm);
        }
        return Math.max(1, pt(lengthMm(map(band.get("height")))));
    }

    private void addVariables(JasperDesign design, List<Map<String, Object>> variables,
                              ReportDependencyGraph graph)
            throws JRException {
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        for (Map<String, Object> variable : variables) {
            byKey.putIfAbsent(str(variable.get("key")), variable);
        }
        java.util.Set<String> required = graph.requiredVariables();
        List<Map<String, Object>> ordered = new java.util.ArrayList<>();
        for (String key : graph.variableEvaluationOrder()) {
            if (byKey.containsKey(key) && required.contains(key)) {
                ordered.add(byKey.remove(key));
            }
        }
        for (Map<String, Object> variable : byKey.values()) {
            if (required.contains(str(variable.get("key")))) {
                ordered.add(variable);
            }
        }
        for (Map<String, Object> variable : ordered) {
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
            jr.setExpression(expression(compileExpr(map(variable.get("expression")))));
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
            String increment = str(variable.get("incrementScope"));
            if (increment != null) {
                switch (increment) {
                    case "REPORT" -> jr.setIncrementType(IncrementTypeEnum.REPORT);
                    case "PAGE" -> jr.setIncrementType(IncrementTypeEnum.PAGE);
                    case "GROUP" -> {
                        jr.setIncrementType(IncrementTypeEnum.GROUP);
                        jr.setIncrementGroup(str(variable.get("incrementGroup")));
                    }
                    default -> jr.setIncrementType(IncrementTypeEnum.NONE);
                }
            }
            design.addVariable(jr);
        }
    }

    private void applyBands(Ctx ctx, Map<String, Object> definition,
                            Map<String, JRDesignGroup> groups) {
        JasperDesign design = ctx.design();
        List<Map<String, Object>> bands = list(definition.get("bands"));
        Map<String, Object> table = findTable(bands);
        boolean hasPageHeader = bands.stream()
                .anyMatch(b -> "PAGE_HEADER".equals(str(b.get("type"))));
        boolean hasSummary = bands.stream()
                .anyMatch(b -> "SUMMARY".equals(str(b.get("type"))));
        boolean hasGroupFooterBand = bands.stream()
                .anyMatch(b -> "GROUP_FOOTER".equals(str(b.get("type"))));
        boolean hasTitle = bands.stream()
                .anyMatch(b -> "TITLE".equals(str(b.get("type"))));
        String headerMode = table == null ? "NONE" : headerMode(table);
        if (table != null && "REPEAT".equals(headerMode) && !hasPageHeader) {
            design.setPageHeader(tableHeaderBand(ctx, table));
        }
        if (table != null && "FIRST".equals(headerMode) && !hasTitle) {
            // First page only: the title band prints once, unlike the
            // page header which repeats on every page.
            design.setTitle(tableHeaderBand(ctx, table));
        }
        for (Map<String, Object> band : bands) {
            JRDesignBand jr = band(ctx, band);
            switch (str(band.get("type"))) {
                case "TITLE" -> design.setTitle(table != null
                        && "FIRST".equals(headerMode)
                        ? mergeBelow(jr, tableHeaderBand(ctx, table)) : jr);
                case "PAGE_HEADER" -> design.setPageHeader(table != null
                        && "REPEAT".equals(headerMode)
                        ? mergeHeader(ctx, jr, table) : jr);
                case "PAGE_FOOTER" -> design.setPageFooter(jr);
                case "SUMMARY" -> design.setSummary(mergeSummary(ctx, jr, table));
                case "NO_DATA" -> design.setNoData(jr);
                case "DETAIL" -> ((JRDesignSection) design.getDetailSection()).addBand(jr);
                case "GROUP_HEADER" -> ((JRDesignSection) groups
                        .get(str(band.get("groupKey"))).getGroupHeaderSection()).addBand(jr);
                case "GROUP_FOOTER" -> ((JRDesignSection) groups
                        .get(str(band.get("groupKey"))).getGroupFooterSection()).addBand(mergeGroupFooter(ctx, jr, table));
                default -> throw new IllegalArgumentException(
                        "Loại dải không hỗ trợ: " + band.get("type"));
            }
        }
        if (table != null && !hasSummary && hasFooter(table, "footerExpression")) {
            design.setSummary(tableFooterBand(ctx, table, false));
        }
        if (table != null && !hasGroupFooterBand && !groups.isEmpty()
                && hasFooter(table, "groupFooterExpression")) {
            JRDesignGroup first = groups.values().iterator().next();
            ((JRDesignSection) first.getGroupFooterSection())
                    .addBand(tableFooterBand(ctx, table, true));
        }
        // Khong de tieu de nhom mo coi o cuoi trang: nhom chi bat dau
        // khi con du cho cho tieu de + it nhat mot dong chi tiet.
        int detailHeight = bands.stream()
                .filter(b -> "DETAIL".equals(str(b.get("type"))))
                .mapToInt(b -> pt(lengthMm(map(b.get("height")))))
                .findFirst().orElse(17);
        for (Map<String, Object> band : bands) {
            if ("GROUP_HEADER".equals(str(band.get("type")))
                    && groups.get(str(band.get("groupKey"))) != null) {
                groups.get(str(band.get("groupKey")))
                        .setMinHeightToStartNewPage(
                                pt(lengthMm(map(band.get("height"))))
                                        + detailHeight);
            }
        }
    }

    private JRDesignBand band(Ctx ctx, Map<String, Object> band) {
        JRDesignBand jr = new JRDesignBand();
        jr.setHeight(Math.max(1, pt(lengthMm(map(band.get("height"))))));
        String splitDefault = "GROUP_HEADER".equals(str(band.get("type")))
                || "GROUP_FOOTER".equals(str(band.get("type")))
                ? "PREVENT" : "STRETCH";
        jr.setSplitType(switch (str(band.get("splitType")) == null
                ? splitDefault : str(band.get("splitType"))) {
            case "PREVENT" -> SplitTypeEnum.PREVENT;
            case "IMMEDIATE" -> SplitTypeEnum.IMMEDIATE;
            default -> SplitTypeEnum.STRETCH;
        });
        if (band.get("printWhen") != null) {
            jr.setPrintWhenExpression(expression(
                    compileExpr(map(band.get("printWhen")))));
        }
        for (Map<String, Object> element : list(band.get("elements"))) {
            addElement(ctx, jr::addElement, element);
        }
        int contentBottom = 0;
        for (net.sf.jasperreports.engine.JRElement element : jr.getElements()) {
            int bottom = element.getY() + element.getHeight();
            contentBottom = Math.max(contentBottom, bottom);
            if (bottom > jr.getHeight()) {
                jr.setHeight(bottom);
            }
        }
        // A detail band holding a table repeats once per row: its height
        // is the row height, so shrink the canvas band height to content.
        boolean detailWithTable = "DETAIL".equals(str(band.get("type")))
                && list(band.get("elements")).stream()
                        .anyMatch(e -> "TABLE".equals(str(e.get("type"))));
        if (detailWithTable && contentBottom > 0) {
            jr.setHeight(contentBottom);
        }
        return jr;
    }

    private void addElement(Ctx ctx,
                            java.util.function.Consumer<JRDesignElement> group,
                            Map<String, Object> element) {
        String type = str(element.get("type"));
        int x = pt(lengthMm(map(element.get("x"))));
        int y = pt(lengthMm(map(element.get("y"))));
        int width = Math.max(1, pt(lengthMm(map(element.get("width")))));
        int height = Math.max(1, pt(lengthMm(map(element.get("height")))));
        String style = str(element.get("styleKey")) == null
                ? "base" : str(element.get("styleKey"));
        if (ctx.tainted().contains("element:" + str(element.get("key")))
                && !"TABLE".equals(type) && !"CONTAINER".equals(type)) {
            group.accept(textField("\"***\"", x, y, width, height, style,
                    null, null, element));
            return;
        }
        switch (type == null ? "" : type) {
            case "TEXT" -> {
                String text = str(element.get("text")) == null ? ""
                        : str(element.get("text"));
                if (ReportPlaceholder.hasPlaceholder(text)) {
                    JRDesignTextField field = textField(
                            ReportPlaceholder.jasperExpression(text),
                            x, y, width, height, style, null,
                            str(element.get("align")), element);
                    group.accept(field);
                } else {
                    group.accept(stretchText(text, x, y, width,
                            height, style,
                            str(element.get("align")), element,
                            false));
                }
            }
            case "SIGNATURE" -> {
                if (height < 36) {
                    // Khung thap: mot dong nhan/ten, khong cat chu.
                    if (element.get("expression") != null
                            && str(element.get("text")) == null) {
                        group.accept(textField(
                                compileExpr(map(
                                        element.get("expression"))),
                                x, y, width, height, style, null, null,
                                element));
                    } else {
                        group.accept(stretchText(
                                str(element.get("text")) == null
                                        ? "Ký tên" : str(element.get("text")),
                                x, y, width, height, style, null, element,
                                false));
                    }
                    break;
                }
                // Nhan ky, duong ky, ten nguoi ky ben duoi.
                group.accept(stretchText(
                        str(element.get("text")) == null
                                ? "Ký tên" : str(element.get("text")),
                        x, y, width, Math.max(10, height / 3), style, null,
                        element, false));
                JRDesignLine line = new JRDesignLine();
                place(line, x, y + height * 2 / 3, width, 1, style,
                        element);
                group.accept(line);
                if (element.get("expression") != null) {
                    group.accept(textField(
                            compileExpr(
                                    map(element.get("expression"))),
                            x, y + height * 2 / 3 + 2, width,
                            Math.max(10, height / 3), style, null,
                            "CENTER", element));
                }
            }
            case "FIELD" -> {
                JRDesignTextField field = textField(
                        compileExpr(map(element.get("expression"))),
                        x, y, width, height, style,
                        str(element.get("format")), null, element);
                applyEvaluationTime(ctx, field,
                        map(element.get("expression")));
                group.accept(field);
            }
            case "PAGE_NUMBER" -> {
                String mode = str(map(element.get("pageNumber")).get("mode"));
                if ("CURRENT_TOTAL".equals(mode)) {
                    int currentWidth = Math.max(1, width * 3 / 5);
                    group.accept(textField(
                            "\"Trang \" + $V{PAGE_NUMBER} + \" / \"",
                            x, y, currentWidth, height, style,
                            null, "RIGHT", element));
                    JRDesignTextField total = textField(
                            "$V{PAGE_NUMBER}", x + currentWidth, y,
                            Math.max(1, width - currentWidth), height, style,
                            null, "LEFT", element);
                    // Same variable, deferred phase: total page count.
                    total.setEvaluationTime(EvaluationTimeEnum.REPORT);
                    group.accept(total);
                } else if (mode == null || "CURRENT".equals(mode)) {
                    group.accept(textField(
                            "\"Trang \" + $V{PAGE_NUMBER}", x, y, width,
                            height, style, null, null, element));
                } else {
                    throw new IllegalArgumentException(
                            "REPORT_PAGE_NUMBER_MODE: " + mode);
                }
            }
            case "LINE" -> {
                JRDesignLine line = new JRDesignLine();
                boolean vertical =
                        "VERTICAL".equals(str(element.get("direction")));
                place(line, x, y, vertical ? 1 : width,
                        vertical ? height : Math.max(1, height),
                        style, element);
                group.accept(line);
            }
            case "SHAPE" -> {
                String kind = str(element.get("shapeKind"));
                if ("ELLIPSE".equals(kind)) {
                    var ellipse = new net.sf.jasperreports.engine
                            .design.JRDesignEllipse(null);
                    place(ellipse, x, y, width, height, style,
                            element);
                    group.accept(ellipse);
                } else {
                    JRDesignRectangle rect = new JRDesignRectangle();
                    if ("ROUNDED_RECTANGLE".equals(kind)) {
                        rect.setRadius(12);
                    }
                    place(rect, x, y, width, height, style, element);
                    group.accept(rect);
                }
            }
            case "TABLE" -> addTableColumns(ctx, group, element);
            case "IMAGE" -> group.accept(imageElement(ctx, element, x, y, width, height,
                    style, DOMAIN + "ReportImageSource.toRenderable("
                            + compileExpr(map(element.get("expression"))) + ")",
                    ScaleImageEnum.RETAIN_SHAPE));
            case "BARCODE", "QR_CODE" -> {
                Map<String, Object> barcode = map(element.get("barcode"));
                String symbology = str(barcode.get("symbology")) == null
                        ? ("QR_CODE".equals(type) ? "QR" : "CODE128")
                        : str(barcode.get("symbology"));
                boolean showText = !Boolean.FALSE.equals(barcode.get("showText"));
                group.accept(imageElement(ctx, element, x, y, width, height, style,
                        DOMAIN + "ReportBarcodeRenderer.render("
                                + compileExpr(map(element.get("expression")))
                                + ", \"" + symbology + "\", " + showText + ")",
                        "QR".equals(symbology)
                                ? ScaleImageEnum.RETAIN_SHAPE
                                : ScaleImageEnum.FILL_FRAME));
            }
            case "CHART" -> group.accept(chartElement(ctx, element, x, y, width, height, style));
            case "SPARKLINE" -> group.accept(
                    map(element.get("sparkline")).get("valueField") != null
                            ? hiddenImage(ctx, element, "__spark_", x, y,
                                    width, height, style)
                            : sparklineElement(ctx, element, x, y, width,
                                    height, style));
            case "GAUGE" -> group.accept(gaugeElement(ctx, element, x, y, width, height, style));
            case "MAP" -> group.accept(
                    map(element.get("map")).get("regionField") != null
                            ? hiddenImage(ctx, element, "__map_", x, y,
                                    width, height, style)
                            : mapElement(ctx, element, x, y, width, height,
                                    style));
            case "MATRIX" -> group.accept(matrixElement(ctx, element, x, y, width, height, style));
            case "CROSSTAB" -> group.accept(
                    crosstabElement(ctx, element, x, y, width, height,
                            style));
            case "RICH_TEXT" -> {
                JRDesignTextField field = textField(
                        literal(ReportRichTextSanitizer.sanitize(str(element.get("text")))),
                        x, y, width, height, style, null, null, element);
                field.setMarkup("styled");
                group.accept(field);
            }
            case "CONTAINER" -> group.accept(containerElement(ctx, element, x, y, width, height, style));
            case "PAGE_BREAK" -> {
                JRDesignBreak pageBreak = new JRDesignBreak(ctx.design());
                pageBreak.setType(BreakTypeEnum.PAGE);
                place(pageBreak, x, y, width, Math.max(1, height), style, element);
                group.accept(pageBreak);
            }
            case "CHECKBOX" -> {
                String label = str(map(element.get("checkbox")).get("label"));
                if (label == null) {
                    label = str(element.get("text"));
                }
                group.accept(textField(
                        DOMAIN + "ReportMath.checkboxText("
                                + compileExpr(map(element.get("expression")))
                                + ", " + literal(label == null ? "" : label) + ")",
                        x, y, width, height, style, null, null, element));
            }
            case "DATE_TIME" -> {
                String format = str(element.get("format")) == null
                        ? "dd/MM/yyyy HH:mm" : str(element.get("format"));
                String value = element.get("expression") != null
                        ? compileExpr(map(element.get("expression")))
                        : "new java.util.Date()";
                group.accept(textField(
                        DOMAIN + "ReportMath.formatDateTime(" + value + ", "
                                + literal(format) + ")",
                        x, y, width, height, style, null, null, element));
            }
            case "HYPERLINK" -> {
                JRDesignTextField field = textField(
                        literal(str(element.get("text")) == null ? "" : str(element.get("text"))),
                        x, y, width, height, style, null, null, element);
                field.setHyperlinkType(HyperlinkTypeEnum.REFERENCE);
                field.setHyperlinkTarget(HyperlinkTargetEnum.BLANK);
                field.setHyperlinkReferenceExpression(expression(
                        literal(str(map(element.get("hyperlink")).get("url")))));
                field.setForecolor(Color.decode("#0e7490"));
                field.setUnderline(Boolean.TRUE);
                group.accept(field);
            }
            case "TOC" -> {
                // Entries only: page numbers are not known at design
                // time, so none are fabricated.
                List<Map<String, Object>> entries =
                        list(map(element.get("toc")).get("entries"));
                int lineHeight = Math.max(12, height
                        / Math.max(1, entries.size()));
                int lineY = y;
                for (Map<String, Object> entry : entries) {
                    int level = entry.get("level") instanceof Number n
                            ? Math.max(1, Math.min(3, n.intValue())) : 1;
                    group.accept(stretchText(
                            str(entry.get("label")) == null
                                    ? "" : str(entry.get("label")),
                            x + (level - 1) * 18, lineY,
                            Math.max(1, width - (level - 1) * 18),
                            lineHeight, style, null, element, level == 1));
                    lineY += lineHeight;
                }
            }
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
                    var parameter = new net.sf.jasperreports.engine
                            .design.JRDesignSubreportParameter();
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
                group.accept(sub);
            }
            default -> throw new IllegalArgumentException(
                    "REPORT_ELEMENT_TYPE: loại phần tử không hỗ trợ: " + type);
        }
    }

    private JRDesignImage imageElement(Ctx ctx, Map<String, Object> element,
                                       int x, int y, int width, int height,
                                       String style, String expressionText,
                                       ScaleImageEnum scale) {
        JRDesignImage image = new JRDesignImage(ctx.design());
        image.setExpression(expression(expressionText));
        image.setScaleImage(scale);
        image.setHorizontalImageAlign(HorizontalImageAlignEnum.CENTER);
        image.setVerticalImageAlign(VerticalImageAlignEnum.MIDDLE);
        image.setOnErrorType(OnErrorTypeEnum.ERROR);
        place(image, x, y, width, height, style, element);
        return image;
    }

    private JRDesignChart chartElement(Ctx ctx, Map<String, Object> element,
                                       int x, int y, int width, int height,
                                       String style) {
        Map<String, Object> chart = map(element.get("chart"));
        String chartType = str(chart.get("chartType")) == null
                ? "BAR" : str(chart.get("chartType"));
        String title = str(chart.get("title"));
        ChartTypeEnum jrType = switch (chartType) {
            case "LINE" -> ChartTypeEnum.LINE;
            case "AREA" -> ChartTypeEnum.AREA;
            case "PIE", "DOUGHNUT" -> ChartTypeEnum.PIE;
            case "COLUMN", "BAR" -> ChartTypeEnum.BAR;
            default -> throw new IllegalArgumentException(
                    "REPORT_CHART_TYPE: " + chartType);
        };
        JRDesignChart jr = newChart(ctx, element, jrType, x, y, width, height, style);
        if (jrType == ChartTypeEnum.BAR && jr.getPlot() != null) {
            jr.getPlot().setOrientation("BAR".equals(chartType)
                    ? PlotOrientationEnum.HORIZONTAL
                    : PlotOrientationEnum.VERTICAL);
        }
        jr.setShowLegend("PIE".equals(chartType) || "DOUGHNUT".equals(chartType));
        if (title != null && !title.isBlank()) {
            jr.setTitleExpression(expression(literal(title)));
        }
        String category = compileExpr(map(chart.get("categoryExpression")));
        String value = compileExpr(map(chart.get("valueExpression")));
        if (jrType == ChartTypeEnum.PIE) {
            JRDesignPieDataset dataset = new JRDesignPieDataset(null);
            aggregateDataset(dataset);
            dataset.setKeyExpression(expression(category));
            dataset.setValueExpression(expression(value));
            dataset.setLabelExpression(expression(category));
            jr.setDataset(dataset);
            if ("DOUGHNUT".equals(chartType)) {
                jr.setCustomizerClass(DOMAIN + "ReportChartCustomizers$Doughnut");
            }
        } else {
            jr.setDataset(categoryDataset(category, value,
                    title == null || title.isBlank() ? "Giá trị" : title));
        }
        return jr;
    }

    private JRDesignChart sparklineElement(Ctx ctx, Map<String, Object> element,
                                           int x, int y, int width, int height,
                                           String style) {
        Map<String, Object> sparkline = map(element.get("sparkline"));
        JRDesignChart jr = newChart(ctx, element, ChartTypeEnum.LINE,
                x, y, width, height, style);
        jr.setShowLegend(Boolean.FALSE);
        jr.setCustomizerClass(DOMAIN + "ReportChartCustomizers$Sparkline");
        jr.setDataset(categoryDataset(
                compileExpr(map(sparkline.get("categoryExpression"))),
                compileExpr(map(sparkline.get("valueExpression"))),
                "Giá trị"));
        return jr;
    }

    private JRDesignCategoryDataset categoryDataset(String category, String value,
                                                    String seriesName) {
        JRDesignCategoryDataset dataset = new JRDesignCategoryDataset(null);
        aggregateDataset(dataset);
        JRDesignCategorySeries series = new JRDesignCategorySeries();
        series.setSeriesExpression(expression(literal(seriesName)));
        series.setCategoryExpression(expression(category));
        series.setValueExpression(expression(value));
        series.setLabelExpression(expression(category));
        dataset.addCategorySeries(series);
        return dataset;
    }

    private JRDesignChart gaugeElement(Ctx ctx, Map<String, Object> element,
                                       int x, int y, int width, int height,
                                       String style) {
        Map<String, Object> gauge = map(element.get("gauge"));
        double min = gauge.get("min") instanceof Number n ? n.doubleValue() : 0;
        double max = gauge.get("max") instanceof Number n ? n.doubleValue() : 100;
        JRDesignChart jr = newChart(ctx, element, ChartTypeEnum.METER,
                x, y, width, height, style);
        jr.setShowLegend(Boolean.FALSE);
        jr.setEvaluationTime(EvaluationTimeEnum.NOW);
        JRDesignValueDataset dataset = new JRDesignValueDataset(null);
        dataset.setValueExpression(expression(
                compileExpr(map(element.get("expression")))));
        jr.setDataset(dataset);
        if (jr.getPlot() instanceof JRDesignMeterPlot plot) {
            try {
                JRDesignDataRange range = new JRDesignDataRange(null);
                range.setLowExpression(expression(numberLiteral(min)));
                range.setHighExpression(expression(numberLiteral(max)));
                plot.setDataRange(range);
                double third = (max - min) / 3.0;
                plot.addInterval(meterInterval(min, min + third, "#fca5a5"));
                plot.addInterval(meterInterval(min + third, min + 2 * third, "#fde68a"));
                plot.addInterval(meterInterval(min + 2 * third, max, "#86efac"));
            } catch (JRException e) {
                throw new IllegalStateException(
                        "REPORT_GAUGE_COMPILE: không dựng được đồng hồ đo", e);
            }
            plot.setUnits("");
            plot.setTickCount(6);
            plot.setTickInterval((max - min) / 5.0);
            JRDesignValueDisplay display = new JRDesignValueDisplay(null, jr);
            display.setMask(str(element.get("format")) == null
                    ? "#,##0.##" : str(element.get("format")));
            display.setFont(font(12f, true));
            plot.setValueDisplay(display);
        }
        return jr;
    }

    private JRMeterInterval meterInterval(double low, double high, String color) {
        JRMeterInterval interval = new JRMeterInterval();
        JRDesignDataRange range = new JRDesignDataRange(null);
        range.setLowExpression(expression(numberLiteral(low)));
        range.setHighExpression(expression(numberLiteral(high)));
        interval.setDataRange(range);
        interval.setBackgroundColor(Color.decode(color));
        interval.setAlpha(0.55);
        return interval;
    }

    /**
     * MAP renders the true coordinates as a scatter plot (x=longitude,
     * y=latitude, series=label). There is deliberately no basemap:
     * tile fetching from the renderer would be an external network
     * call driven by report data.
     */
    private JRDesignChart mapElement(Ctx ctx, Map<String, Object> element,
                                     int x, int y, int width, int height,
                                     String style) {
        Map<String, Object> mapProps = map(element.get("map"));
        JRDesignChart jr = newChart(ctx, element, ChartTypeEnum.SCATTER,
                x, y, width, height, style);
        jr.setShowLegend(Boolean.TRUE);
        jr.setCustomizerClass(DOMAIN + "ReportChartCustomizers$CoordinateMap");
        JRDesignXyDataset dataset = new JRDesignXyDataset(null);
        aggregateDataset(dataset);
        String labelField = str(mapProps.get("labelField"));
        JRDesignXySeries series = new JRDesignXySeries();
        series.setSeriesExpression(expression(labelField == null ? literal("Điểm") : "$F{" + labelField + "}"));
        series.setXValueExpression(expression(
                "$F{" + str(mapProps.get("longitudeField")) + "}"));
        series.setYValueExpression(expression(
                "$F{" + str(mapProps.get("latitudeField")) + "}"));
        series.setLabelExpression(expression(labelField == null ? literal("") : "$F{" + labelField + "}"));
        dataset.addXySeries(series);
        jr.setDataset(dataset);
        if (jr.getPlot() instanceof JRDesignScatterPlot plot) {
            plot.setXAxisLabelExpression(expression(literal("Kinh độ")));
            plot.setYAxisLabelExpression(expression(literal("Vĩ độ")));
        }
        return jr;
    }

    private JRDesignChart newChart(Ctx ctx, Map<String, Object> element,
                                   ChartTypeEnum type, int x, int y,
                                   int width, int height, String style) {
        JRDesignChart chart = new JRDesignChart(ctx.design(), type);
        chart.setEvaluationTime(EvaluationTimeEnum.REPORT);
        chart.setTitleFont(font(12f, true));
        chart.setLegendFont(font(10f, false));
        place(chart, x, y, width, height, style, element);
        return chart;
    }

    private static void aggregateDataset(JRDesignElementDataset dataset) {
        dataset.setIncrementType(IncrementTypeEnum.REPORT);
        dataset.setResetType(DatasetResetTypeEnum.REPORT);
    }

    private static JRDesignFont font(float size, boolean bold) {
        JRDesignFont font = new JRDesignFont(null);
        font.setFontName(FONT_FAMILY);
        font.setFontSize(size);
        font.setBold(bold);
        return font;
    }

    /**
     * MATRIX as a real Jasper crosstab over the main dataset: row and
     * column buckets from the named fields, one measure with the
     * declared aggregation, row/column/grand totals. Column count is
     * data-driven; the crosstab paginates columns when they overflow.
     */
    private JRDesignCrosstab matrixElement(Ctx ctx, Map<String, Object> element,
                                           int x, int y, int width, int height,
                                           String style) {
        Map<String, Object> matrix = map(element.get("matrix"));
        String rowField = str(matrix.get("rowField"));
        String colField = str(matrix.get("colField"));
        int headerHeight = 18;
        int rowHeaderWidth = Math.max(70, Math.min(150, width / 4));
        int cellWidth = Math.max(60, (width - rowHeaderWidth) / 4);
        try {
            JRDesignCrosstab crosstab = new JRDesignCrosstab(ctx.design());
            JRDesignCrosstabDataset dataset = new JRDesignCrosstabDataset();
            // Crosstab collects every main-dataset record as it flows
            // (increment NONE) and resets per report; increment REPORT
            // would starve it until the end and print nothing.
            dataset.setIncrementType(IncrementTypeEnum.NONE);
            dataset.setResetType(DatasetResetTypeEnum.REPORT);
            crosstab.setDataset(dataset);
            crosstab.setRepeatColumnHeaders(true);
            crosstab.setRepeatRowHeaders(true);

            JRDesignCrosstabRowGroup rowGroup = new JRDesignCrosstabRowGroup();
            rowGroup.setName("row");
            rowGroup.setWidth(rowHeaderWidth);
            rowGroup.setBucket(bucket(ctx, rowField));
            rowGroup.setHeader(cellContents(
                    textField("$V{row}", 0, 0, rowHeaderWidth, headerHeight,
                            "base", null, null, null), true));
            rowGroup.setTotalPosition(CrosstabTotalPositionEnum.END);
            rowGroup.setTotalHeader(cellContents(
                    staticText("Tổng", rowHeaderWidth, headerHeight, true), true));
            crosstab.addRowGroup(rowGroup);

            JRDesignCrosstabColumnGroup colGroup = new JRDesignCrosstabColumnGroup();
            colGroup.setName("col");
            colGroup.setHeight(headerHeight);
            colGroup.setBucket(bucket(ctx, colField));
            colGroup.setHeader(cellContents(
                    textField("$V{col}", 0, 0, cellWidth, headerHeight,
                            "base", null, "CENTER", null), true));
            colGroup.setTotalPosition(CrosstabTotalPositionEnum.END);
            colGroup.setTotalHeader(cellContents(
                    staticText("Tổng", cellWidth, headerHeight, true), true));
            colGroup.setCrosstabHeader(cellContents(
                    staticText(rowField == null ? "" : rowField,
                            rowHeaderWidth, headerHeight, true), true));
            crosstab.addColumnGroup(colGroup);

            JRDesignCrosstabMeasure measure = new JRDesignCrosstabMeasure();
            measure.setName("value");
            measure.setValueClassName(BigDecimal.class.getName());
            measure.setCalculation(switch (str(matrix.get("aggregation")) == null
                    ? "SUM" : str(matrix.get("aggregation"))) {
                case "COUNT" -> CalculationEnum.COUNT;
                case "AVERAGE" -> CalculationEnum.AVERAGE;
                case "MIN" -> CalculationEnum.LOWEST;
                case "MAX" -> CalculationEnum.HIGHEST;
                default -> CalculationEnum.SUM;
            });
            measure.setValueExpression(expression(
                    compileExpr(map(matrix.get("valueExpression")))));
            crosstab.addMeasure(measure);

            crosstab.addCell(matrixCell(cellWidth, headerHeight, null, null, false));
            crosstab.addCell(matrixCell(cellWidth, headerHeight, "row", null, true));
            crosstab.addCell(matrixCell(cellWidth, headerHeight, null, "col", true));
            crosstab.addCell(matrixCell(cellWidth, headerHeight, "row", "col", true));

            place(crosstab, x, y, width, Math.max(height, headerHeight * 2),
                    style, element);
            return crosstab;
        } catch (JRException e) {
            throw new IllegalStateException(
                    "REPORT_MATRIX_COMPILE: không dựng được ma trận", e);
        }
    }

    private JRDesignCrosstabBucket bucket(Ctx ctx, String field) {
        JRDesignCrosstabBucket bucket = new JRDesignCrosstabBucket();
        bucket.setExpression(expression("$F{" + field + "}"));
        bucket.setValueClassName(
                valueClass(ctx.fieldTypes().get(field)).getName());
        return bucket;
    }

    private JRDesignCrosstabCell matrixCell(int width, int height,
                                            String rowTotalGroup,
                                            String colTotalGroup, boolean bold) {
        JRDesignCrosstabCell cell = new JRDesignCrosstabCell();
        cell.setWidth(width);
        cell.setHeight(height);
        cell.setRowTotalGroup(rowTotalGroup);
        cell.setColumnTotalGroup(colTotalGroup);
        JRDesignTextField field = textField("$V{value}", 0, 0, width, height,
                "base", "#,##0.##", "RIGHT", null);
        field.setBold(bold);
        cell.setContents(cellContents(field, false));
        return cell;
    }

    private JRDesignCellContents cellContents(JRDesignElement content, boolean header) {
        JRDesignCellContents contents = new JRDesignCellContents();
        contents.setStyleNameReference("base");
        if (header) {
            contents.setMode(ModeEnum.OPAQUE);
            contents.setBackcolor(Color.decode("#e2e8f0"));
        }
        contents.getLineBox().getPen().setLineWidth(0.5f);
        contents.getLineBox().getPen().setLineColor(Color.decode("#94a3b8"));
        contents.addElement(content);
        return contents;
    }

    private JRDesignTextField staticText(String text, int width, int height,
                                         boolean bold) {
        return stretchText(text, 0, 0, width, height, "base", null, null,
                bold);
    }

    /**
     * Literal text as a stretch-height text field. JRDesignStaticText has
     * no text-adjust in JasperReports: a long title/column label in a
     * short box is silently cut to the first line fragment (fullText
     * loses the tail, no truncate marker). A literal text field wraps
     * and grows like a FIELD element instead.
     */
    private JRDesignTextField stretchText(String text, int x, int y,
                                          int width, int height,
                                          String style, String align,
                                          Map<String, Object> source,
                                          boolean bold) {
        JRDesignTextField field = textField(literal(text == null ? "" : text),
                x, y, width, height, style, null, align, source);
        field.setBold(bold);
        return field;
    }

    private JRDesignFrame containerElement(Ctx ctx, Map<String, Object> element,
                                           int x, int y, int width, int height,
                                           String style) {
        JRDesignFrame frame = new JRDesignFrame(ctx.design());
        place(frame, x, y, width, height, style, element);
        JRDesignRectangle border = new JRDesignRectangle();
        border.setX(0);
        border.setY(0);
        border.setWidth(width);
        border.setHeight(height);
        border.setStyleNameReference("base");
        frame.addElement(border);
        List<Map<String, Object>> children =
                list(map(element.get("container")).get("children"));
        if (children.isEmpty()) {
            children = list(map(element.get("container"))
                    .get("elements"));
        }
        for (Map<String, Object> child : children) {
            addElement(ctx, frame::addElement, child);
        }
        return frame;
    }

    /** The one solved layout for a table element, cached per compile
     *  so header/detail/group-footer/summary share x/width exactly. */
    private ReportTableLayout.Parsed tableLayout(Ctx ctx,
                                                 Map<String, Object> element) {
        String key = str(element.get("key"));
        ReportTableLayout.Parsed cached = ctx.layouts().get(key);
        if (cached != null) {
            return cached;
        }
        double xMm = lengthMm(map(element.get("x")));
        double landscapeUsableMm = ctx.design().getColumnWidth()
                * 25.4 / 72.0 - xMm;
        ReportTableLayout.Parsed parsed = ReportTableLayout.parse(element,
                allDatasetFields(map(ctx.definition().get("dataset"))),
                landscapeUsableMm, 25.4 / 72.0);
        if (parsed.policy()
                == ReportColumnLayout.OverflowPolicy.SPLIT_HORIZONTAL
                && parsed.result().pages().size() > 1) {
            throw new IllegalArgumentException(
                    "REPORT_TABLE_SPLIT_UNSUPPORTED: tách bảng theo chiều "
                            + "ngang chưa hỗ trợ in, không cắt cột");
        }
        if (!parsed.result().ok()) {
            StringBuilder message = new StringBuilder("REPORT_TABLE_LAYOUT:");
            for (ReportColumnLayout.Diagnostic diagnostic
                    : parsed.result().diagnostics()) {
                if (diagnostic.error()) {
                    message.append(' ').append(diagnostic.message())
                            .append(';');
                }
            }
            throw new IllegalArgumentException(message.toString());
        }
        ctx.layouts().put(key, parsed);
        return parsed;
    }

    private Map<String, Map<String, Object>> columnsByKey(
            ReportTableLayout.Parsed parsed) {
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        for (Map<String, Object> column : parsed.columns()) {
            byKey.put(str(column.get("key")), column);
        }
        return byKey;
    }


    /** Resolved table appearance; absent style = grid + light header so
     *  canvas, preview and export agree instead of printing borderless. */
    private record TableStyle(String borderPreset, LineStyleEnum borderStyle,
                              Color borderColor, float borderWidthPt,
                              Color headerBackground, Color headerColor,
                              boolean headerBold, boolean zebra,
                              Color oddRow, Color evenRow,
                              Color footerBackground, boolean footerBold,
                              double footerSpacingMm) {
    }

    private TableStyle tableStyle(Map<String, Object> tableElement) {
        Map<String, Object> style = map(map(tableElement.get("table"))
                .get("style"));
        String preset = str(style.get("borderPreset"));
        if (preset == null) {
            preset = "GRID";
        }
        if (!java.util.Set.of("GRID", "HORIZONTAL", "OUTER", "NONE")
                .contains(preset)) {
            throw new IllegalArgumentException(
                    "REPORT_TABLE_BORDER_PRESET: " + preset);
        }
        String borderStyle = str(style.get("borderStyle"));
        LineStyleEnum lineStyle = switch (borderStyle == null
                ? "SOLID" : borderStyle) {
            case "SOLID" -> LineStyleEnum.SOLID;
            case "DASHED" -> LineStyleEnum.DASHED;
            case "DOTTED" -> LineStyleEnum.DOTTED;
            case "DOUBLE" -> LineStyleEnum.DOUBLE;
            default -> throw new IllegalArgumentException(
                    "REPORT_TABLE_BORDER_STYLE: " + borderStyle);
        };
        return new TableStyle(preset, lineStyle,
                color(style.get("borderColor"), "#cbd5e1"),
                number(style.get("borderWidthPt"), 0.5),
                color(style.get("headerBackgroundColor"), "#eef4f7"),
                color(style.get("headerColor"), "#1f2937"),
                !Boolean.FALSE.equals(style.get("headerBold")),
                Boolean.TRUE.equals(style.get("zebra")),
                color(style.get("oddRowColor"), "#ffffff"),
                color(style.get("evenRowColor"), "#f6f9fb"),
                color(style.get("footerBackgroundColor"), "#e6f4f7"),
                !Boolean.FALSE.equals(style.get("footerBold")),
                number(style.get("footerSpacingMm"), 3));
    }

    private static Color color(Object raw, String fallback) {
        String hex = raw instanceof String value
                && value.matches("#[0-9A-Fa-f]{6}") ? value : fallback;
        return Color.decode(hex);
    }

    private static float number(Object raw, double fallback) {
        return raw instanceof Number value
                && Double.isFinite(value.doubleValue())
                ? value.floatValue() : (float) fallback;
    }

    private enum CellRole { HEADER, DETAIL, FOOTER }

    private void applyTableCell(
            net.sf.jasperreports.engine.design.JRDesignTextElement cell,
            TableStyle style, CellRole role, boolean first, boolean last) {
        cell.getLineBox().setLeftPadding(4);
        cell.getLineBox().setRightPadding(4);
        cell.getLineBox().setTopPadding(2);
        cell.getLineBox().setBottomPadding(2);
        boolean top = switch (style.borderPreset()) {
            case "GRID" -> true;
            case "HORIZONTAL", "OUTER" -> role == CellRole.HEADER
                    || role == CellRole.FOOTER;
            default -> false;
        };
        boolean bottom = switch (style.borderPreset()) {
            case "GRID", "HORIZONTAL" -> true;
            case "OUTER" -> role != CellRole.DETAIL;
            default -> false;
        };
        boolean left = "GRID".equals(style.borderPreset())
                || ("OUTER".equals(style.borderPreset()) && first);
        boolean right = "GRID".equals(style.borderPreset())
                || ("OUTER".equals(style.borderPreset()) && last);
        pen(cell.getLineBox().getTopPen(), style, top);
        pen(cell.getLineBox().getBottomPen(), style, bottom);
        pen(cell.getLineBox().getLeftPen(), style, left);
        pen(cell.getLineBox().getRightPen(), style, right);
        if (role == CellRole.HEADER) {
            cell.setMode(ModeEnum.OPAQUE);
            cell.setBackcolor(style.headerBackground());
            cell.setForecolor(style.headerColor());
            cell.setBold(style.headerBold());
        } else if (role == CellRole.FOOTER) {
            cell.setMode(ModeEnum.OPAQUE);
            cell.setBackcolor(style.footerBackground());
            cell.setBold(style.footerBold());
        }
    }

    private void pen(net.sf.jasperreports.engine.base.JRBoxPen pen,
                     TableStyle style, boolean visible) {
        pen.setLineWidth(visible ? style.borderWidthPt() : 0f);
        pen.setLineStyle(style.borderStyle());
        pen.setLineColor(style.borderColor());
    }

    /** Detail style carrying zebra as a conditional style keyed on the
     *  record count, so shading follows rows across page breaks. */
    private String detailStyleName(Ctx ctx, Map<String, Object> tableElement,
                                   TableStyle style) {
        if (!style.zebra()) {
            return "base";
        }
        String name = "__table_zebra_" + str(tableElement.get("key"))
                .replaceAll("[^A-Za-z0-9_]", "_");
        if (ctx.design().getStylesMap().containsKey(name)) {
            return name;
        }
        try {
            JRDesignStyle jr = new JRDesignStyle();
            jr.setName(name);
            jr.setParentStyleNameReference("base");
            jr.setMode(ModeEnum.OPAQUE);
            jr.setBackcolor(style.oddRow());
            JRDesignConditionalStyle even = new JRDesignConditionalStyle();
            even.setMode(ModeEnum.OPAQUE);
            even.setBackcolor(style.evenRow());
            even.setConditionExpression(expression(
                    "$V{REPORT_COUNT} % 2 == 0"));
            jr.addConditionalStyle(even);
            ctx.design().addStyle(jr);
        } catch (JRException e) {
            throw new IllegalStateException(
                    "Không tạo được kiểu dòng chẵn lẻ", e);
        }
        return name;
    }

    private boolean rowNumberEnabled(Map<String, Object> tableElement) {
        return Boolean.TRUE.equals(map(map(tableElement.get("table"))
                .get("rowNumber")).get("enabled"));
    }

    private double rowNumberWidthMm(Map<String, Object> tableElement) {
        return rowNumberEnabled(tableElement)
                ? number(map(map(tableElement.get("table"))
                        .get("rowNumber")).get("widthMm"), 12)
                : 0;
    }

    /** Leaf columns shrink proportionally to make room for the STT
     *  column inside the authored table width. */
    private double leafScale(ReportTableLayout.Parsed parsed,
                             Map<String, Object> tableElement) {
        double stt = rowNumberWidthMm(tableElement);
        double total = parsed.result().totalMm();
        return stt > 0 && total > 0 ? total / (total + stt) : 1;
    }

    private String rowNumberExpression(Ctx ctx,
                                       Map<String, Object> tableElement) {
        Map<String, Object> rowNumber = map(map(tableElement.get("table"))
                .get("rowNumber"));
        String group = firstGroupKey(ctx);
        if (!"GROUP".equals(str(rowNumber.get("scope"))) || group == null) {
            return "$V{REPORT_COUNT}";
        }
        String name = "__rownum_" + str(tableElement.get("key"))
                .replaceAll("[^A-Za-z0-9_]", "_");
        if (!ctx.design().getVariablesMap().containsKey(name)) {
            JRDesignVariable variable = new JRDesignVariable();
            variable.setName(name);
            variable.setValueClass(BigDecimal.class);
            variable.setCalculation(CalculationEnum.COUNT);
            variable.setExpression(expression("java.math.BigDecimal.ONE"));
            variable.setInitialValueExpression(
                    expression("java.math.BigDecimal.ZERO"));
            variable.setResetType(ResetTypeEnum.GROUP);
            variable.setResetGroup(group);
            try {
                ctx.design().addVariable(variable);
            } catch (JRException e) {
                throw new IllegalStateException(
                        "Không tạo được biến số thứ tự nhóm", e);
            }
        }
        return "$V{" + name + "}";
    }

    private void addTableColumns(Ctx ctx,
                                 java.util.function.Consumer<JRDesignElement> group,
                                 Map<String, Object> element) {
        ReportTableLayout.Parsed parsed = tableLayout(ctx, element);
        Map<String, Map<String, Object>> byKey = columnsByKey(parsed);
        TableStyle style = tableStyle(element);
        String detailStyle = detailStyleName(ctx, element, style);
        int originX = pt(lengthMm(map(element.get("x"))));
        int y = pt(lengthMm(map(element.get("y"))));
        int height = Math.min(TABLE_ROW_MAX_PT,
                Math.max(1, pt(lengthMm(map(element.get("height"))))));
        double scale = leafScale(parsed, element);
        int sttWidth = pt(rowNumberWidthMm(element));
        var leaves = parsed.result().leaves();
        if (sttWidth > 0) {
            JRDesignTextField stt = textField(
                    rowNumberExpression(ctx, element), originX, y,
                    sttWidth, height, detailStyle, "#,##0", "CENTER",
                    element);
            applyTableCell(stt, style, CellRole.DETAIL, true,
                    leaves.isEmpty());
            group.accept(stt);
        }
        for (int i = 0; i < leaves.size(); i++) {
            ReportColumnLayout.Leaf leaf = leaves.get(i);
            Map<String, Object> column = byKey.get(leaf.key());
            boolean masked = ctx.tainted().contains("column:"
                    + str(element.get("key")) + "." + leaf.key());
            JRDesignTextField field = textField(
                    masked ? "\"***\""
                            : compileExpr(map(column.get("expression"))),
                    originX + sttWidth + pt(leaf.xMm() * scale), y,
                    Math.max(1, pt(leaf.widthMm() * scale)),
                    height, detailStyle, masked ? null : str(column.get("format")),
                    str(column.get("align")), element);
            if (Boolean.FALSE.equals(column.get("allowWrap"))) {
                field.setTextAdjust(
                        net.sf.jasperreports.engine.type.TextAdjustEnum.CUT_TEXT);
            }
            if (!masked) {
                applyEvaluationTime(ctx, field,
                        map(column.get("expression")));
            }
            applyTableCell(field, style, CellRole.DETAIL,
                    i == 0 && sttWidth == 0, i == leaves.size() - 1);
            group.accept(field);
        }
    }

    private JRDesignBand tableHeaderBand(Ctx ctx,
                                         Map<String, Object> tableElement) {
        ReportTableLayout.Parsed parsed = tableLayout(ctx, tableElement);
        Map<String, Map<String, Object>> byKey = columnsByKey(parsed);
        TableStyle style = tableStyle(tableElement);
        int rowHeight = Math.min(TABLE_ROW_MAX_PT,
                Math.max(14, pt(lengthMm(map(tableElement.get("height"))))));
        int groupRows = parsed.result().spans().stream()
                .mapToInt(span -> span.depth() + 1).max().orElse(0);
        int headerLines = parsed.result().leaves().stream()
                .mapToInt(ReportColumnLayout.Leaf::headerLines).max()
                .orElse(1);
        JRDesignBand band = new JRDesignBand();
        band.setHeight((groupRows + headerLines) * rowHeight);
        int originX = pt(lengthMm(map(tableElement.get("x"))));
        double scale = leafScale(parsed, tableElement);
        int sttWidth = pt(rowNumberWidthMm(tableElement));
        var leaves = parsed.result().leaves();
        if (sttWidth > 0) {
            String text = str(map(map(tableElement.get("table"))
                    .get("rowNumber")).get("label"));
            JRDesignTextField label = stretchText(
                    text == null || text.isBlank() ? "STT" : text,
                    originX, groupRows * rowHeight, sttWidth,
                    headerLines * rowHeight, "base", "CENTER", null,
                    style.headerBold());
            applyTableCell(label, style, CellRole.HEADER, true,
                    leaves.isEmpty());
            band.addElement(label);
        }
        for (ReportColumnLayout.Span span : parsed.result().spans()) {
            JRDesignTextField label = stretchText(
                    span.label() == null ? "" : span.label(),
                    originX + sttWidth + pt(span.xMm() * scale),
                    span.depth() * rowHeight,
                    Math.max(1, pt(span.widthMm() * scale)), rowHeight,
                    "base", "CENTER", null, style.headerBold());
            applyTableCell(label, style, CellRole.HEADER, false, false);
            band.addElement(label);
        }
        for (int i = 0; i < leaves.size(); i++) {
            ReportColumnLayout.Leaf leaf = leaves.get(i);
            Map<String, Object> column = byKey.get(leaf.key());
            JRDesignTextField label = stretchText(
                    str(column.get("label")) == null
                            ? "" : str(column.get("label")),
                    originX + sttWidth + pt(leaf.xMm() * scale),
                    groupRows * rowHeight,
                    Math.max(1, pt(leaf.widthMm() * scale)),
                    headerLines * rowHeight, "base",
                    str(column.get("align")), null, style.headerBold());
            applyTableCell(label, style, CellRole.HEADER,
                    i == 0 && sttWidth == 0, i == leaves.size() - 1);
            band.addElement(label);
        }
        return band;
    }

    private JRDesignBand tableFooterBand(Ctx ctx,
                                         Map<String, Object> tableElement,
                                         boolean groupFooter) {
        ReportTableLayout.Parsed parsed = tableLayout(ctx, tableElement);
        Map<String, Map<String, Object>> byKey = columnsByKey(parsed);
        TableStyle style = tableStyle(tableElement);
        String prop = groupFooter
                ? "groupFooterExpression" : "footerExpression";
        int height = Math.min(TABLE_ROW_MAX_PT,
                Math.max(14, pt(lengthMm(map(tableElement.get("height"))))));
        int spacing = pt(style.footerSpacingMm());
        JRDesignBand band = new JRDesignBand();
        band.setHeight(spacing + height);
        int originX = pt(lengthMm(map(tableElement.get("x"))));
        double scale = leafScale(parsed, tableElement);
        int sttWidth = pt(rowNumberWidthMm(tableElement));
        String resetGroup = groupFooter ? firstGroupKey(ctx) : null;
        var leaves = parsed.result().leaves();
        if (sttWidth > 0) {
            JRDesignStaticText blank = new JRDesignStaticText();
            blank.setText("");
            blank.setX(originX);
            blank.setY(spacing);
            blank.setWidth(sttWidth);
            blank.setHeight(height);
            blank.setStyleNameReference("base");
            applyTableCell(blank, style, CellRole.FOOTER, true,
                    leaves.isEmpty());
            band.addElement(blank);
        }
        for (int i = 0; i < leaves.size(); i++) {
            ReportColumnLayout.Leaf leaf = leaves.get(i);
            Map<String, Object> column = byKey.get(leaf.key());
            int x = originX + sttWidth + pt(leaf.xMm() * scale);
            int width = Math.max(1, pt(leaf.widthMm() * scale));
            if (column.get(prop) != null) {
                boolean masked = ctx.tainted().contains(
                        (groupFooter ? "groupsubtotal:" : "subtotal:")
                                + str(tableElement.get("key")) + "."
                                + leaf.key());
                JRDesignTextField field = textField(
                        masked ? "\"***\""
                                : compileExpr(map(column.get(prop)),
                                        aggregate -> footerVariable(ctx,
                                                aggregate, resetGroup)),
                        x, spacing, width, height, "base",
                        masked ? null : str(column.get("format")),
                        str(column.get("align")), null);
                applyTableCell(field, style, CellRole.FOOTER,
                        i == 0 && sttWidth == 0, i == leaves.size() - 1);
                band.addElement(field);
            } else {
                // Blank footer cell keeps the border/background continuous
                // instead of leaving a hole under non-total columns.
                JRDesignStaticText blank = new JRDesignStaticText();
                blank.setText("");
                blank.setX(x);
                blank.setY(spacing);
                blank.setWidth(width);
                blank.setHeight(height);
                blank.setStyleNameReference("base");
                applyTableCell(blank, style, CellRole.FOOTER,
                        i == 0 && sttWidth == 0, i == leaves.size() - 1);
                band.addElement(blank);
            }
        }
        return band;
    }

    private String firstGroupKey(Ctx ctx) {
        List<Map<String, Object>> groups = list(ctx.definition().get("groups"));
        return groups.isEmpty() ? null : str(groups.get(0).get("key"));
    }

    /**
     * Binds a footer aggregate (SUM(field) from the table wizard) to a
     * synthetic report variable. The validator allows aggregates only in
     * variables and table footers; without this the wizard's grand total
     * validated but refused at render time.
     */
    private String footerVariable(Ctx ctx, Map<String, Object> aggregate,
                                  String resetGroupKey) {
        String function = str(aggregate.get("function"));
        List<Map<String, Object>> args = list(aggregate.get("args"));
        String argument = args.isEmpty() ? "null" : compileExpr(args.get(0));
        String cacheKey = function + "(" + argument + ")@"
                + (resetGroupKey == null ? "REPORT" : resetGroupKey);
        String existing = ctx.footerVariables().get(cacheKey);
        if (existing != null) {
            return "$V{" + existing + "}";
        }
        String base = "footer_" + function.toLowerCase(java.util.Locale.ROOT)
                + "_" + argument.replaceAll("[^A-Za-z0-9_]", "_");
        if (base.length() > 56) {
            base = base.substring(0, 56);
        }
        String name = base;
        int suffix = 2;
        while (ctx.design().getVariablesMap().containsKey(name)) {
            name = base + "_" + suffix;
            suffix += 1;
        }
        JRDesignVariable variable = new JRDesignVariable();
        variable.setName(name);
        variable.setValueClass(BigDecimal.class);
        variable.setCalculation(switch (function == null ? "SUM" : function) {
            case "COUNT" -> CalculationEnum.COUNT;
            case "AVERAGE" -> CalculationEnum.AVERAGE;
            case "MIN" -> CalculationEnum.LOWEST;
            case "MAX" -> CalculationEnum.HIGHEST;
            default -> CalculationEnum.SUM;
        });
        variable.setExpression(expression(argument));
        variable.setInitialValueExpression(expression("java.math.BigDecimal.ZERO"));
        if (resetGroupKey != null
                && ctx.design().getGroupsMap().containsKey(resetGroupKey)) {
            variable.setResetType(ResetTypeEnum.GROUP);
            variable.setResetGroup(resetGroupKey);
        } else {
            variable.setResetType(ResetTypeEnum.REPORT);
        }
        try {
            ctx.design().addVariable(variable);
        } catch (JRException e) {
            throw new IllegalStateException(
                    "Không tạo được biến tổng hợp chân bảng", e);
        }
        ctx.footerVariables().put(cacheKey, name);
        return "$V{" + name + "}";
    }

    /** Page header content above the repeating column header. */
    private JRDesignBand mergeHeader(Ctx ctx, JRDesignBand existing,
                                     Map<String, Object> table) {
        if (table == null) {
            return existing;
        }
        return mergeBelow(existing, tableHeaderBand(ctx, table));
    }

    /** Stacks {@code below} under {@code existing} without overlap. */
    private JRDesignBand mergeBelow(JRDesignBand existing,
                                    JRDesignBand below) {
        int offset = existing.getHeight();
        below.setHeight(offset + below.getHeight());
        for (Object element : below.getElements()) {
            JRDesignElement jr = (JRDesignElement) element;
            jr.setY(jr.getY() + offset);
        }
        for (Object element : existing.getElements()) {
            below.addElement((JRDesignElement) element);
        }
        return below;
    }

    /**
     * REPEAT (every page), FIRST (first page only) or NONE. The legacy
     * boolean maps repeatHeader=false to FIRST; headerMode wins when
     * declared. Unknown modes fail closed.
     */
    private String headerMode(Map<String, Object> tableElement) {
        Map<String, Object> table = map(tableElement.get("table"));
        String mode = str(table.get("headerMode"));
        if (mode != null) {
            if (!java.util.Set.of("REPEAT", "FIRST", "NONE")
                    .contains(mode)) {
                throw new IllegalArgumentException(
                        "REPORT_TABLE_HEADER_MODE: " + mode);
            }
            return mode;
        }
        return Boolean.FALSE.equals(table.get("repeatHeader"))
                ? "FIRST" : "REPEAT";
    }

    private JRDesignBand mergeSummary(Ctx ctx, JRDesignBand existing,
                                      Map<String, Object> table) {
        if (table == null || !hasFooter(table, "footerExpression")) {
            return existing;
        }
        return mergeFooter(ctx, existing, table, false);
    }

    private JRDesignBand mergeGroupFooter(Ctx ctx, JRDesignBand existing,
                                          Map<String, Object> table) {
        if (table == null || !hasFooter(table, "groupFooterExpression")) {
            return existing;
        }
        return mergeFooter(ctx, existing, table, true);
    }

    private JRDesignBand mergeFooter(Ctx ctx, JRDesignBand existing,
                                     Map<String, Object> table,
                                     boolean groupFooter) {
        return mergeBelow(existing,
                tableFooterBand(ctx, table, groupFooter));
    }

    /**
     * Deferred read phase: an element/column whose expression reads an
     * aggregate variable declared evaluationTime PAGE/GROUP/REPORT is
     * evaluated at that phase (final total / percentage of total per
     * detail row), instead of the running value at the current record.
     */
    private void applyEvaluationTime(Ctx ctx, JRDesignTextField field,
                                     Map<String, Object> expr) {
        java.util.Set<String> refs = new java.util.LinkedHashSet<>();
        collectVariableRefs(expr, refs);
        int rank = 0;
        String group = null;
        for (String ref : refs) {
            Map<String, Object> variable = ctx.variablesByKey().get(ref);
            if (variable == null || ctx.finalVariables().contains(ref)
                    || referencesFinalVariable(ctx, variable)) {
                // Final-total denominator: the value is already final
                // via the hidden parameter, so the field must evaluate
                // at its band to capture the numerator (group subtotal)
                // instead of delaying to REPORT and losing it.
                continue;
            }
            String declared = str(variable.get("evaluationTime"));
            int candidate = switch (declared == null ? "" : declared) {
                case "PAGE" -> 1;
                case "GROUP" -> 2;
                case "REPORT" -> 3;
                default -> 0;
            };
            if (candidate > rank) {
                rank = candidate;
                group = str(variable.get("resetGroup"));
            }
        }
        switch (rank) {
            case 1 -> field.setEvaluationTime(EvaluationTimeEnum.PAGE);
            case 2 -> {
                field.setEvaluationTime(EvaluationTimeEnum.GROUP);
                field.setEvaluationGroup(group);
            }
            case 3 -> field.setEvaluationTime(EvaluationTimeEnum.REPORT);
            default -> {
                // NOW/AUTO: running value at the current record.
            }
        }
    }

    private void collectVariableRefs(Map<String, Object> expr,
                                     java.util.Set<String> refs) {
        if (expr == null) {
            return;
        }
        if ("VARIABLE".equals(str(expr.get("kind")))) {
            refs.add(str(expr.get("ref")));
        }
        for (Map<String, Object> arg : list(expr.get("args"))) {
            collectVariableRefs(arg, refs);
        }
    }

    private static final java.util.Set<String> DATE_FORMATS =
            java.util.Set.of("dd/MM/yyyy", "dd/MM/yyyy HH:mm",
                    "dd/MM/yyyy HH:mm:ss", "yyyy-MM-dd", "HH:mm");

    private JRDesignTextField textField(String expressionText, int x, int y, int width,
                                        int height, String style, String format,
                                        String align, Map<String, Object> source) {
        JRDesignTextField field = new JRDesignTextField();
        // Date pattern + java.time value: Jasper ignores the
        // pattern (prints ISO) and XLSX stays text. Convert to
        // java.util.Date so PDF prints the pattern and XLSX
        // writes a real date cell with that numFmt.
        String effectiveExpression = format != null
                && DATE_FORMATS.contains(format)
                ? DOMAIN + "ReportMath.toUtilDate(" + expressionText + ")"
                : expressionText;
        field.setExpression(expression(effectiveExpression));
        field.setX(x);
        field.setY(y);
        field.setWidth(width);
        field.setHeight(height);
        field.setStyleNameReference(style);
        // Formatted values (numbers/dates) shrink to fit their column
        // instead of wrapping mid-number: Jasper line breaking splits
        // after the minus sign and underestimates the wrapped height,
        // silently clipping the tail of very large negative amounts in
        // narrow columns. Plain text still wraps and stretches.
        field.setTextAdjust(format != null
                ? net.sf.jasperreports.engine.type.TextAdjustEnum.SCALE_FONT
                : net.sf.jasperreports.engine.type.TextAdjustEnum.STRETCH_HEIGHT);
        field.setBlankWhenNull(true);
        if (format != null) {
            field.setPattern(format);
            // Default scale floor is 50% of the font size, still too wide
            // for a very large amount in a narrow column (tail clipped).
            field.getPropertiesMap().setProperty(
                    "net.sf.jasperreports.scale.font.step.limit", "0.3");
        }
        field.setHorizontalTextAlign(align(align));
        if (source != null && source.get("printWhen") != null) {
            field.setPrintWhenExpression(expression(
                    compileExpr(map(source.get("printWhen")))));
        }
        return field;
    }

    private void place(JRDesignElement element, int x, int y, int width, int height,
                       String style, Map<String, Object> source) {
        element.setX(x);
        element.setY(y);
        element.setWidth(width);
        element.setHeight(height);
        element.setStyleNameReference(style);
        if (source != null && source.get("printWhen") != null) {
            element.setPrintWhenExpression(expression(
                    compileExpr(map(source.get("printWhen")))));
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

    private JRDesignImage hiddenImage(Ctx ctx,
                                      Map<String, Object> element,
                                      String prefix, int x, int y,
                                      int width, int height,
                                      String style) {
        return imageElement(ctx, element, x, y, width, height, style,
                "$P{" + prefix + str(element.get("key")) + "}",
                ScaleImageEnum.RETAIN_SHAPE);
    }

    /** Real Jasper crosstab over the main dataset (summary band). */
    private JRDesignCrosstab crosstabElement(
            Ctx ctx, Map<String, Object> element, int x, int y,
            int width, int height, String style) {
        Map<String, Object> spec = map(element.get("crosstab"));
        String aggregation = str(spec.get("aggregation")) == null
                ? "SUM" : str(spec.get("aggregation"));
        String format = str(spec.get("format")) == null
                ? "#,##0" : str(spec.get("format"));
        boolean totals = !Boolean.FALSE.equals(spec.get("showTotals"));
        int headerHeight = 18;
        int rowHeaderWidth = Math.max(70, Math.min(150, width / 4));
        int cellWidth = Math.max(60, (width - rowHeaderWidth) / 4);
        try {
            JRDesignCrosstab crosstab = new JRDesignCrosstab(ctx.design());
            JRDesignCrosstabDataset dataset =
                    new JRDesignCrosstabDataset();
            dataset.setIncrementType(IncrementTypeEnum.NONE);
            dataset.setResetType(DatasetResetTypeEnum.REPORT);
            dataset.setDataPreSorted(false);
            crosstab.setDataset(dataset);
            crosstab.setRepeatColumnHeaders(true);
            crosstab.setRepeatRowHeaders(true);

            JRDesignCrosstabRowGroup rowGroup =
                    new JRDesignCrosstabRowGroup();
            rowGroup.setName("rowGroup");
            rowGroup.setWidth(rowHeaderWidth);
            rowGroup.setBucket(bucket(ctx, str(spec.get("rowField"))));
            rowGroup.setHeader(cellContents(
                    textField("$V{rowGroup}", 0, 0, rowHeaderWidth,
                            headerHeight, "base", null, null, null),
                    true));
            rowGroup.setTotalPosition(totals
                    ? CrosstabTotalPositionEnum.END
                    : CrosstabTotalPositionEnum.NONE);
            rowGroup.setTotalHeader(cellContents(
                    staticText("Tổng", rowHeaderWidth, headerHeight,
                            true), true));
            crosstab.addRowGroup(rowGroup);

            JRDesignCrosstabColumnGroup colGroup =
                    new JRDesignCrosstabColumnGroup();
            colGroup.setName("columnGroup");
            colGroup.setHeight(headerHeight);
            colGroup.setBucket(bucket(ctx,
                    str(spec.get("columnField"))));
            colGroup.setHeader(cellContents(
                    textField("$V{columnGroup}", 0, 0, cellWidth,
                            headerHeight, "base", null, "CENTER",
                            null), true));
            colGroup.setTotalPosition(totals
                    ? CrosstabTotalPositionEnum.END
                    : CrosstabTotalPositionEnum.NONE);
            colGroup.setTotalHeader(cellContents(
                    staticText("Tổng", cellWidth, headerHeight, true),
                    true));
            colGroup.setCrosstabHeader(cellContents(
                    staticText(str(spec.get("rowLabel")) == null
                            ? "" : str(spec.get("rowLabel")),
                            rowHeaderWidth, headerHeight, true), true));
            crosstab.addColumnGroup(colGroup);

            JRDesignCrosstabMeasure measure =
                    new JRDesignCrosstabMeasure();
            measure.setName("measure");
            measure.setValueClassName(BigDecimal.class.getName());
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
                            : "$F{" + str(spec.get("measureField"))
                                    + "}"));
            crosstab.addMeasure(measure);

            crosstab.addCell(crosstabCell(cellWidth, headerHeight,
                    null, null, format, false));
            if (totals) {
                crosstab.addCell(crosstabCell(cellWidth, headerHeight,
                        "rowGroup", null, format, true));
                crosstab.addCell(crosstabCell(cellWidth, headerHeight,
                        null, "columnGroup", format, true));
                crosstab.addCell(crosstabCell(cellWidth, headerHeight,
                        "rowGroup", "columnGroup", format, true));
            }
            place(crosstab, x, y, width,
                    Math.max(height, headerHeight * 2), style, element);
            return crosstab;
        } catch (JRException e) {
            throw new IllegalStateException(
                    "REPORT_CROSSTAB_COMPILE: không dựng được bảng chéo",
                    e);
        }
    }

    private JRDesignCrosstabCell crosstabCell(
            int width, int height, String rowTotalGroup,
            String colTotalGroup, String format, boolean bold) {
        JRDesignCrosstabCell cell = new JRDesignCrosstabCell();
        cell.setWidth(width);
        cell.setHeight(height);
        cell.setRowTotalGroup(rowTotalGroup);
        cell.setColumnTotalGroup(colTotalGroup);
        JRDesignTextField field = textField("$V{measure}", 0, 0,
                width, height, "base", format, "RIGHT", null);
        field.setBold(bold);
        cell.setContents(cellContents(field, false));
        return cell;
    }

    /** Declares renderer-filled hidden parameters for catalog elements. */
    private void addHiddenParameters(JasperDesign design,
                                     Map<String, Object> definition)
            throws JRException {
        for (String key : finalVariables) {
            addHidden(design, ReportFinalTotals.parameterName(key),
                    java.math.BigDecimal.class);
        }
        for (Map<String, Object> element : allElements(definition)) {
            String type = str(element.get("type"));
            String key = str(element.get("key"));
            if (key == null) {
                continue;
            }
            if ("SPARKLINE".equals(type)
                    && map(element.get("sparkline"))
                            .get("valueField") != null) {
                addHidden(design, "__spark_" + key,
                        java.awt.image.BufferedImage.class);
            } else if ("MAP".equals(type)
                    && map(element.get("map")).get("regionField")
                            != null) {
                addHidden(design, "__map_" + key,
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

    private static void collectElements(
            List<Map<String, Object>> elements,
            List<Map<String, Object>> out) {
        for (Map<String, Object> element : elements) {
            out.add(element);
            if ("CONTAINER".equals(str(element.get("type")))) {
                List<Map<String, Object>> children =
                        list(map(element.get("container"))
                                .get("children"));
                if (children.isEmpty()) {
                    children = list(map(element.get("container"))
                            .get("elements"));
                }
                collectElements(children, out);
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

    private boolean hasFooter(Map<String, Object> tableElement, String prop) {
        return list(map(tableElement.get("table")).get("columns")).stream()
                .anyMatch(c -> c.get(prop) != null
                        && !Boolean.FALSE.equals(c.get("visible"))
                        && !Boolean.TRUE.equals(c.get("dynamic")));
    }

    /**
     * Compiles an expression, rewriting references to final-total
     * variables to their precomputed hidden parameter so a percentage
     * denominator is the true report total at any band.
     */
    private String compileExpr(Map<String, Object> expr) {
        return bindFinalTotals(expressions.compile(expr));
    }

    private String compileExpr(Map<String, Object> expr,
                               java.util.function.Function<
                                       Map<String, Object>, String>
                                       aggregateResolver) {
        return bindFinalTotals(
                expressions.compile(expr, aggregateResolver));
    }

    /**
     * Rewrites compiled variable references to final-total variables
     * into their hidden parameter. Done on the compiled string, after
     * the expression compiler has validated every reference, so tenant
     * expressions can never name a hidden parameter directly.
     */
    private String bindFinalTotals(String compiled) {
        String out = compiled;
        for (String key : finalVariables) {
            out = out.replace("$V{" + key + "}",
                    "$P{" + ReportFinalTotals.parameterName(key) + "}");
        }
        return out;
    }

    private boolean containsFinalRef(Map<String, Object> expr) {
        if (expr == null) {
            return false;
        }
        if ("VARIABLE".equals(str(expr.get("kind")))
                && finalVariables.contains(str(expr.get("ref")))) {
            return true;
        }
        for (Map<String, Object> arg : list(expr.get("args"))) {
            if (containsFinalRef(arg)) {
                return true;
            }
        }
        return false;
    }

    private boolean referencesFinalVariable(Ctx ctx,
                                            Map<String, Object> variable) {
        return "NONE".equals(str(variable.get("calculation")))
                && containsFinalRef(map(variable.get("expression")));
    }

    private String literal(String value) {
        Map<String, Object> expr = new LinkedHashMap<>();
        expr.put("kind", "LITERAL");
        expr.put("value", value);
        return compileExpr(expr);
    }

    private String numberLiteral(double value) {
        Map<String, Object> expr = new LinkedHashMap<>();
        expr.put("kind", "LITERAL");
        expr.put("value", BigDecimal.valueOf(value));
        return compileExpr(expr);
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
