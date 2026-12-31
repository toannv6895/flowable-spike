package com.example.spike.report.domain;

import net.sf.jasperreports.charts.design.JRDesignCategoryDataset;
import net.sf.jasperreports.charts.design.JRDesignCategorySeries;
import net.sf.jasperreports.charts.design.JRDesignChart;
import net.sf.jasperreports.charts.design.JRDesignDataRange;
import net.sf.jasperreports.charts.design.JRDesignGanttDataset;
import net.sf.jasperreports.charts.design.JRDesignGanttSeries;
import net.sf.jasperreports.charts.design.JRDesignMeterPlot;
import net.sf.jasperreports.charts.design.JRDesignPieDataset;
import net.sf.jasperreports.charts.design.JRDesignScatterPlot;
import net.sf.jasperreports.charts.design.JRDesignTimeSeries;
import net.sf.jasperreports.charts.design.JRDesignTimeSeriesDataset;
import net.sf.jasperreports.charts.type.TimePeriodEnum;
import net.sf.jasperreports.charts.design.JRDesignValueDataset;
import net.sf.jasperreports.charts.design.JRDesignValueDisplay;
import net.sf.jasperreports.charts.design.JRDesignXyDataset;
import net.sf.jasperreports.charts.design.JRDesignXySeries;
import net.sf.jasperreports.charts.design.JRDesignCategoryPlot;
import net.sf.jasperreports.charts.type.ChartTypeEnum;
import net.sf.jasperreports.charts.type.EdgeEnum;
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
import net.sf.jasperreports.components.table.DesignCell;
import net.sf.jasperreports.components.table.StandardBaseColumn;
import net.sf.jasperreports.components.table.StandardColumn;
import net.sf.jasperreports.components.table.StandardColumnGroup;
import net.sf.jasperreports.components.table.StandardGroupCell;
import net.sf.jasperreports.components.table.StandardGroupRow;
import net.sf.jasperreports.components.table.StandardRow;
import net.sf.jasperreports.components.table.StandardTable;
import net.sf.jasperreports.components.table.WhenNoDataTypeTableEnum;
import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.design.JRDesignBand;
import net.sf.jasperreports.engine.design.JRDesignDataset;
import net.sf.jasperreports.engine.design.JRDesignDatasetRun;
import net.sf.jasperreports.engine.design.JRDesignBreak;
import net.sf.jasperreports.engine.design.DesignReturnValue;
import net.sf.jasperreports.engine.design.JRDesignComponentElement;
import net.sf.jasperreports.engine.design.JRDesignConditionalStyle;
import net.sf.jasperreports.engine.design.JRDesignDataset;
import net.sf.jasperreports.engine.design.JRDesignDatasetParameter;
import net.sf.jasperreports.engine.design.JRDesignDatasetRun;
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
import net.sf.jasperreports.engine.design.JRDesignTextElement;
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
import net.sf.jasperreports.engine.type.PositionTypeEnum;
import net.sf.jasperreports.engine.type.PrintOrderEnum;
import net.sf.jasperreports.engine.type.RotationEnum;
import net.sf.jasperreports.engine.type.ScaleImageEnum;
import net.sf.jasperreports.engine.type.SortFieldTypeEnum;
import net.sf.jasperreports.engine.type.SortOrderEnum;
import net.sf.jasperreports.engine.type.SplitTypeEnum;
import net.sf.jasperreports.engine.type.StretchTypeEnum;
import net.sf.jasperreports.engine.type.VerticalTextAlignEnum;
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
 * {@link ReportImageSource}), chart bar/line/area/pie/doughnut plus
     * native JasperReports BAR3D/PIE3D/GANTT, barcode
 * CODE128/CODE39/EAN13/EAN8/UPC-A/UPC-E/ITF/DataMatrix and QR (ZXing,
 * see {@link ReportBarcodeRenderer}), matrix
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

    /**
     * Print font set (fonts/report/report-fonts.xml): DejaVu Sans
     * first (Vietnamese/Latin/Arabic/Hebrew), Noto Emoji fallback
     * for flag/ZWJ/skin-tone/newer emoji DejaVu lacks. Naming the
     * set "DejaVu Sans" would shadow the real family and silently
     * drop the fallback, so the set carries its own name and
     * XLSX/DOCX/HTML export back to DejaVu Sans.
     */
    public static final String FONT_FAMILY = "Report Sans";
    private static final double MM_TO_PT = 72.0 / 25.4;
    private static final String DOMAIN = "com.example.spike.report.domain.";

    private final JasperExpressionCompiler expressions = new JasperExpressionCompiler();
    private String reportTimezone;


    /** REPORT aggregates bound to a precomputed final-total parameter.
     *  Renderer creates one compiler per compile; footer aggregate
     *  variables live in Ctx so a reused compiler cannot leak them
     *  across definitions (QA du lieu lon regression). */
    private java.util.Set<String> finalVariables = java.util.Set.of();

    /** Definition being compiled, for COUNTIF printWhen rewrite
     *  to its precomputed hidden parameter (ReportCountIf). */
    private Map<String, Object> countIfDefinition;

    /** Synthetic innermost group carrying only the repeating
     *  column header (see addGroups); null when not used. One
     *  compiler instance per compile, like finalVariables. */
    private String columnHeaderGroupName;

    /** Synthetic outermost group carrying only the section
     *  heading of a FLATTEN table with a repeating header
     *  (see addGroups); null when not used. */
    private String sectionHeadingGroupName;

    /** Synthetic COUNT variable reset by the innermost group:
     * 1 on the first detail row of an innermost run, which is
     * exactly where every merge segment anchor must print
     * (multilevel segment geometry). Null when no merge group. */
    private String mergeSegmentVariable;

    /** Native table adapter state (spike): one native table per
     *  report, its subdataset and footer variables. One compiler
     *  instance per compile, like the fields above. */
    private Map<String, Object> nativeTableElement;
    private Map<String, Object> nativeDefinition;
    private JasperDesign nativeDesign;
    private JRDesignDataset nativeDataset;
    private String nativeColumnHeaderGroup;
    /** Per-table native state for multiple tables (mục A): each
     *  table owns its subdataset, synthetic column-header group
     *  and merge-segment variable; the scalar fields above are
     *  swapped to the table currently being lowered. */
    private final Map<String, JRDesignDataset> nativeDatasets =
            new LinkedHashMap<>();
    private final Map<String, String> nativeColumnHeaderGroups =
            new LinkedHashMap<>();
    private final Map<String, String> nativeMergeSegments =
            new LinkedHashMap<>();
    /** Dataset fields read by native free bands (title/page/
     *  summary/no-data FIELD, placeholder and printWhen): the main
     *  report fills one empty row, so those reads bind to
     *  renderer-supplied first-row hidden parameters instead of
     *  main-dataset fields. Empty unless a native table exists. */
    private java.util.Set<String> nativeFirstRowFields =
            java.util.Set.of();
    /** True only while lowering a native free band: compileExpr
     *  rewrites FIELD refs in {@link #nativeFirstRowFields} to
     *  their first-row parameter. Group/table cells keep $F. */
    private boolean nativeFreeBand;
    /** True when compiling a child report: the parent owns
     *  page numbering, so PAGE_NUMBER elements print nothing
     *  instead of a second "Trang x/y" sequence (S6). */
    private boolean asSubreport;
    private final Map<String, String> nativeFooterVariables =
            new LinkedHashMap<>();
    /** Solved native footer row heights keyed "grand" /
     *  "group:<groupKey>": label, value and blank cells of one
     *  footer row share exactly this height. */
    private final Map<String, Integer> nativeFooterRowHeights =
            new LinkedHashMap<>();

    private record Ctx(JasperDesign design, Map<String, String> fieldTypes,
                       Map<String, Object> definition,
                       Map<String, ReportTableLayout.Parsed> layouts,
                       ReportDependencyGraph graph,
                       java.util.Set<String> tainted,
                       Map<String, Map<String, Object>> variablesByKey,
                       java.util.Set<String> finalVariables,
                       Map<String, String> footerVariables,
                       Map<String, Map<String, ReportContentProfile
                               .ColumnContent>> contentProfile) {
    }

    /** PARITY28-B: ctx scoped to one table's own dataset/groups. */
    private Ctx scopedCtx(Ctx ctx, Map<String, Object> table) {
        Map<String, Object> scoped = ReportTableSemantics
                .scopedDefinition(ctx.definition(), table);
        if (scoped == ctx.definition()) {
            return ctx;
        }
        return new Ctx(ctx.design(), ctx.fieldTypes(), scoped,
                ctx.layouts(), ctx.graph(), ctx.tainted(),
                ctx.variablesByKey(), ctx.finalVariables(),
                ctx.footerVariables(), ctx.contentProfile());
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
        return compile(definition, maskedFieldKeys, asSubreport,
                Map.of());
    }

    /**
     * Compiles with a measured content profile (full rows at
     * export, sample rows at preview): table column widths are
     * redistributed by content inside the usable width, header,
     * detail, group footer and summary sharing one geometry.
     */
    public JasperDesign compile(Map<String, Object> definition,
                                java.util.Set<String> maskedFieldKeys,
                                boolean asSubreport,
                                Map<String, Map<String,
                                        ReportContentProfile
                                                .ColumnContent>>
                                        contentProfile)
            throws JRException {
        // S12: one lowering per report. Mixed explicit engines
        // (and MERGE_ROWS over a legacy DYNAMICJASPER table,
        // which never reaches this compiler as DynamicJasper)
        // lower every table as the resolved winner; the
        // authored definition and its findings stay untouched.
        // PAIRED28-C3 F2: column totals over computed columns
        // aggregate the detail expression, not the raw field
        // sharing the column key (legacy SUM(FIELD key) shape).
        definition = ReportTableEngine.loweredDefinition(
                ReportTableSemantics.normalizeColumnTotals(
                        definition));
        reportTimezone = definition.get("timezone") == null ? null
                : String.valueOf(definition.get("timezone"));
        expressions.setTimezone(reportTimezone);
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
        // A merged cell is structural: masking its column would
        // print one merged *** whose span leaks the group size.
        Map<String, Object> mergeTable =
                ReportGroupMerge.firstTable(definition);
        if (mergeTable != null) {
            java.util.List<String> maskedMerge =
                    new java.util.ArrayList<>();
            for (String columnKey : ReportGroupMerge
                    .mergeColumnsByKey(definition).keySet()) {
                if (tainted.contains("column:"
                        + str(mergeTable.get("key")) + "."
                        + columnKey)
                        || tainted.contains("field:" + columnKey)) {
                    maskedMerge.add("merge:" + columnKey);
                }
            }
            if (!maskedMerge.isEmpty()) {
                throw new MaskedDependency(maskedMerge);
            }
        }
        finalVariables = ReportFinalTotals.finalVariableKeys(definition);
        countIfDefinition = definition;
        nativeTableElement = nativeTableElement(definition);
        nativeFirstRowFields = nativeTableElement == null
                ? java.util.Set.of()
                : nativeFirstRowFields(definition);
        nativeFreeBand = false;
        this.asSubreport = asSubreport;
        nativeDefinition = null;
        nativeDesign = null;
        nativeDataset = null;
        nativeColumnHeaderGroup = null;
        nativeFooterVariables.clear();
        nativeFooterRowHeights.clear();
        nativeDatasets.clear();
        nativeColumnHeaderGroups.clear();
        nativeMergeSegments.clear();
        mergeSegmentVariable = null;
        columnHeaderGroupName = null;
        sectionHeadingGroupName = null;
        JasperDesign design = new JasperDesign();
        design.setName(str(definition.get("key")));
        boolean hasNoData = list(definition.get("bands")).stream()
                .anyMatch(b -> "NO_DATA".equals(str(b.get("type"))));
        design.setWhenNoDataType(hasNoData
                ? WhenNoDataTypeEnum.NO_DATA_SECTION
                : WhenNoDataTypeEnum.ALL_SECTIONS_NO_DETAIL);
        // Summary on its own page keeps page header/footer/number.
        design.setSummaryWithPageHeaderAndFooter(true);
        applyPage(design, map(definition.get("page")),
                landscapeFlip(definition));
        addStyles(design, list(definition.get("styles")),
                str(definition.get("defaultFontFamily")));
        Map<String, Object> dataset = map(definition.get("dataset"));
        addFields(design, dataset, graph);
        addSortFields(design, definition, dataset);
        addParameters(design, list(definition.get("parameters")), graph);
        addHiddenParameters(design, definition);
        if (!asSubreport) {
            applyWatermark(design, definition);
        }
        Map<String, JRDesignGroup> groups = addGroups(design,
                list(definition.get("groups")), definition);
        addVariables(design, list(definition.get("variables")), graph,
                definition);
        Map<String, String> fieldTypes = new LinkedHashMap<>();
        for (Map<String, Object> field : allDatasetFields(dataset)) {
            fieldTypes.put(str(field.get("key")), str(field.get("type")));
        }
        Map<String, Map<String, Object>> variablesByKey =
                new LinkedHashMap<>();
        for (Map<String, Object> variable : list(definition.get("variables"))) {
            variablesByKey.put(str(variable.get("key")), variable);
        }
        Ctx ctx = new Ctx(design, fieldTypes, definition,
                new LinkedHashMap<>(), graph, tainted, variablesByKey,
                finalVariables, new LinkedHashMap<>(),
                contentProfile == null ? Map.of() : contentProfile);
        if (nativeTableElement != null) {
            for (Map<String, Object> table
                    : nativeTableElements(definition)) {
                nativeTableElement = table;
                nativeColumnHeaderGroup = null;
                mergeSegmentVariable = null;
                addNativeDataset(ctx, ReportTableSemantics
                        .scopedDefinition(definition, table), graph);
                nativeDatasets.put(str(table.get("key")),
                        nativeDataset);
                nativeColumnHeaderGroups.put(
                        str(table.get("key")),
                        nativeColumnHeaderGroup);
                nativeMergeSegments.put(str(table.get("key")),
                        mergeSegmentVariable);
            }
            nativeTableElement =
                    nativeTableElements(definition).get(0);
            applyNativeBands(ctx, definition);
        } else {
            applyBands(ctx, definition, groups);
        }
        return design;
    }

    /** LANDSCAPE overflow policy: flip the page only when the shared
     *  solver proves the columns fit landscape but not portrait. */
    private boolean landscapeFlip(Map<String, Object> definition) {
        Map<String, Object> page = map(definition.get("page"));
        if ("LANDSCAPE".equals(str(page.get("orientation")))
                // CUSTOM is authored exact geometry (receipt/
                // mobile): a wide table must shrink/wrap, never
                // silently rotate the page the author sized.
                || ReportPageLayout.CUSTOM.equals(
                        str(page.get("size")))) {
            return false;
        }
        double[] size = ReportPageLayout.sizeMm(page);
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
        double[] size = ReportPageLayout.sizeMm(page);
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
        // Multi-column layout (lane D): native JasperReports
        // columnCount/columnSpacing/printOrder/titleNewPage/
        // summaryNewPage.
        // Detail/group bands repeat per column; title, page
        // header/footer and summary span the printable width.
        ReportPageLayout.Layout layout = ReportPageLayout.of(page);
        int printable = width - left - right;
        int spacing = pt(layout.columnSpacingMm());
        design.setColumnCount(layout.columnCount());
        design.setColumnSpacing(layout.multiColumn() ? spacing : 0);
        design.setColumnWidth(layout.multiColumn()
                ? Math.max(1, (printable
                        - (layout.columnCount() - 1) * spacing)
                        / layout.columnCount())
                : printable);
        design.setPrintOrder("HORIZONTAL".equals(layout.printOrder())
                ? PrintOrderEnum.HORIZONTAL
                : PrintOrderEnum.VERTICAL);
        design.setTitleNewPage(layout.titleNewPage());
        // Paired C6: authored SUMMARY closing on its own page.
        // Both lowerings set the summary band on this design
        // (NATIVE nativeBand, FLATTEN mergeSummary), so the
        // native JasperReports flag covers both; the TOC
        // two-pass refill then reads the real summary page.
        design.setSummaryNewPage(layout.summaryNewPage());
    }

    private void addStyles(JasperDesign design,
            List<Map<String, Object>> styles, String defaultFontFamily)
            throws JRException {
        JRDesignStyle base = new JRDesignStyle();
        base.setName("base");
        base.setFontName(ReportFonts.resolve(defaultFontFamily));
        base.setFontSize(10f);
        base.setPdfFontName(ReportFonts.resolve(defaultFontFamily));
        base.setPdfEncoding("UTF-8");
        design.addStyle(base);
        for (Map<String, Object> style : styles) {
            JRDesignStyle jr = new JRDesignStyle();
            jr.setName(str(style.get("key")));
            // Bundled-font allowlist (validator rejects the rest):
            // an authored family must print, not silently fall
            // back to the default set.
            String fontFamily = ReportFonts.resolve(
                    str(style.get("fontFamily")),
                    defaultFontFamily);
            jr.setFontName(fontFamily);
            jr.setPdfFontName(fontFamily);
            jr.setPdfEncoding("UTF-8");
            if (style.get("fontSizePt") instanceof Number n) {
                jr.setFontSize(n.floatValue());
            }
            jr.setBold(Boolean.TRUE.equals(style.get("bold")));
            jr.setItalic(Boolean.TRUE.equals(style.get("italic")));
            // PARITY28-E style depth: underline/strikethrough/
            // line spacing (validator bounds lineSpacing 0.8-3).
            jr.setUnderline(Boolean.TRUE.equals(style.get("underline")));
            jr.setStrikeThrough(
                    Boolean.TRUE.equals(style.get("strikethrough")));
            if (style.get("lineSpacing") instanceof Number n) {
                jr.getParagraph().setLineSpacing(
                        net.sf.jasperreports.engine.type
                                .LineSpacingEnum.PROPORTIONAL);
                jr.getParagraph().setLineSpacingSize(
                        (float) n.doubleValue());
            }
            if (str(style.get("color")) != null) {
                jr.setForecolor(Color.decode(str(style.get("color"))));
            }
            if (str(style.get("backgroundColor")) != null) {
                jr.setBackcolor(Color.decode(str(style.get("backgroundColor"))));
                jr.setMode(ModeEnum.OPAQUE);
            }
            if (Boolean.TRUE.equals(style.get("border"))) {
                float width = style.get("borderWidthPt")
                        instanceof Number n
                        ? (float) Math.max(0.25,
                                Math.min(3, n.doubleValue()))
                        : 0.5f;
                Color colour = str(style.get("borderColor")) != null
                        ? Color.decode(str(style.get("borderColor")))
                        : Color.decode("#94a3b8");
                for (var pen : new net.sf.jasperreports.engine.base.JRBoxPen[] {
                        jr.getLineBox().getTopPen(),
                        jr.getLineBox().getBottomPen(),
                        jr.getLineBox().getLeftPen(),
                        jr.getLineBox().getRightPen() }) {
                    pen.setLineWidth(width);
                    pen.setLineColor(colour);
                }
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
        for (Map<String, Object> secondary
                : list(dataset.get("secondaryDatasets"))) {
            String name = str(secondary.get("name"));
            for (Map<String, Object> field
                    : list(secondary.get("fields"))) {
                Map<String, Object> prefixed =
                        new java.util.LinkedHashMap<>(field);
                prefixed.put("key", name + "__" + str(field.get("key")));
                fields.add(prefixed);
            }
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
        // Master-detail flattening marks the synthetic row of an
        // empty master; the detail band printWhen reads it to hide
        // the blank bordered row (emptyDetailRow=HIDE, the default).
        if (!design.getFieldsMap().containsKey("__zebraIndex")) {
            JRDesignField jr = new JRDesignField();
            jr.setName("__zebraIndex");
            jr.setValueClass(Integer.class);
            design.addField(jr);
        }
        if (map(dataset.get("detail")) != null
                && !design.getFieldsMap().containsKey("__detailEmpty")) {
            JRDesignField jr = new JRDesignField();
            jr.setName("__detailEmpty");
            jr.setValueClass(Boolean.class);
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

    /**
     * IR aggregate name to the Jasper calculation adopted for it:
     * DISTINCT_COUNT/STDDEV/VARIANCE map to Jasper's native
     * DISTINCT_COUNT/STANDARD_DEVIATION/VARIANCE (population
     * variance/stddev, distinct non-null count); unknown names
     * keep the caller's legacy default, the validator having
     * already refused unknown authored values.
     */
    static CalculationEnum calculationEnum(String function,
                                           CalculationEnum fallback) {
        return switch (function == null ? "" : function) {
            case "SUM" -> CalculationEnum.SUM;
            case "COUNT" -> CalculationEnum.COUNT;
            case "AVERAGE" -> CalculationEnum.AVERAGE;
            case "MIN" -> CalculationEnum.LOWEST;
            case "MAX" -> CalculationEnum.HIGHEST;
            case "DISTINCT_COUNT" -> CalculationEnum.DISTINCT_COUNT;
            case "STDDEV" -> CalculationEnum.STANDARD_DEVIATION;
            case "VARIANCE" -> CalculationEnum.VARIANCE;
            default -> fallback;
        };
    }

    /**
     * Initial value for one aggregate variable. SUM / COUNT /
     * DISTINCT_COUNT of nothing print 0; AVERAGE / MIN / MAX /
     * STDDEV / VARIANCE of nothing print blank (no observation
     * is not zero, ReportAggregateMath). Seeding every variable
     * with ZERO broke the second rule on zero rows: the
     * calculator never increments, so VARIANCE/STDDEV printed
     * a fabricated 0, while all-null rows printed blank
     * (QA đội D F-P1, 2026-12-29). Blank aggregates therefore
     * start null; the calculator replaces it on first value.
     */
    private void setAggregateInitial(
            JRDesignVariable variable, String function) {
        if (ReportAggregateMath.isAggregate(function)
                && !ReportAggregateMath.zeroWhenEmpty(function)) {
            return;
        }
        variable.setInitialValueExpression(
                expression("java.math.BigDecimal.ZERO"));
    }

    private void addSortFields(JasperDesign design,
                               Map<String, Object> definition,
                               Map<String, Object> dataset)
            throws JRException {
        // MERGE_ROWS: Jasper must not undo the renderer's stable
        // group-first ordering with a secondary-only sort, so the
        // group fields lead the sort fields (declared direction
        // when present) and the declared sort orders within group.
        java.util.Set<String> emitted = new java.util.HashSet<>();
        if (ReportGroupMerge.hasMergeGroup(definition)
                || ReportGroupMerge.hasNestedGroup(definition)) {
            Map<String, String> declared = new LinkedHashMap<>();
            for (Map<String, Object> sort
                    : list(dataset.get("sort"))) {
                declared.putIfAbsent(str(sort.get("field")),
                        str(sort.get("direction")));
            }
            for (Map<String, Object> group
                    : ReportGroupMerge.groups(definition)) {
                String field = str(group.get("field"));
                if (field == null || !emitted.add(field)
                        || !design.getFieldsMap()
                                .containsKey(field)) {
                    continue;
                }
                JRDesignSortField jr = new JRDesignSortField();
                jr.setName(field);
                jr.setType(SortFieldTypeEnum.FIELD);
                jr.setOrder("DESC".equals(declared.get(field))
                        ? SortOrderEnum.DESCENDING
                        : SortOrderEnum.ASCENDING);
                design.addSortField(jr);
            }
        }
        for (Map<String, Object> sort : list(dataset.get("sort"))) {
            if (emitted.contains(str(sort.get("field")))) {
                continue;
            }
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
            // Multi-select and DATE_RANGE bind a List value.
            jr.setValueClass(Boolean.TRUE.equals(
                    parameter.get("multiValue"))
                    || "DATE_RANGE".equals(
                            str(parameter.get("type")))
                    ? java.util.List.class
                    : switch (str(parameter.get("type")) == null
                            ? "STRING"
                            : str(parameter.get("type"))) {
                        case "NUMBER" -> BigDecimal.class;
                        case "BOOLEAN" -> Boolean.class;
                        case "DATE" -> java.time.LocalDate.class;
                        case "DATETIME" ->
                                java.time.LocalDateTime.class;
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
        // Section heading over a FLATTEN table whose column
        // header repeats: the heading must print once, above
        // the column header, so it rides a synthetic outermost
        // group (constant expression, no reprint) and the
        // column header moves to a synthetic innermost group
        // with reprint (below). A page-header column header
        // would print above the heading on page one.
        Map<String, Object> sectionTable = findTable(bands);
        boolean sectionRepeat = sectionTable != null
                && sectionHeadingOf(sectionTable) != null
                && "REPEAT".equals(headerMode(sectionTable));
        if (sectionRepeat) {
            String name = "__section_heading";
            while (design.getGroupsMap().containsKey(name)) {
                name = name + "_";
            }
            JRDesignGroup section = new JRDesignGroup();
            section.setName(name);
            section.setExpression(expression("\"section\""));
            section.setReprintHeaderOnEachPage(false);
            section.setStartNewPage(false);
            section.setKeepTogether(false);
            section.setPreventOrphanFooter(false);
            // Heading + column header + one detail row start
            // together; never strand the heading at a page
            // bottom.
            section.setMinHeightToStartNewPage(
                    sectionHeadingHeightPt(
                            sectionHeadingOf(sectionTable))
                            + rowHeightPt(sectionTable, "header")
                            + bandHeightPt(detail, 6));
            design.addGroup(section);
            byKey.put(name, section);
            sectionHeadingGroupName = name;
        }
        for (Map<String, Object> group : groups) {
            JRDesignGroup jr = new JRDesignGroup();
            jr.setName(str(group.get("key")));
            jr.setExpression(expression(groupKeyExpression(
                    str(group.get("field")))));
            // Page-break policy (2026-12-26): page header/footer,
            // table header and group/master header/footer are
            // separate layers. CONTINUOUS joins masters on one
            // page (list reports); NEW_PAGE_PER_GROUP starts each
            // master on a fresh page (documents/invoices, the
            // default when the dataset is master-detail so a
            // group footer + next master header never reads as a
            // table broken mid-page); KEEP_TOGETHER keeps a
            // master on one page when it fits and repeats the
            // header when it must split. Legacy startNewPage /
            // header-band keepTogether still map onto the policy.
            String policy = groupPageBreakPolicy(group, definition,
                    groups);
            jr.setReprintHeaderOnEachPage(
                    !ReportGroupMerge.isMergeGroup(group)
                            && !Boolean.FALSE.equals(
                                    group.get("repeatHeader")));
            jr.setStartNewPage("NEW_PAGE_PER_GROUP".equals(policy));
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
            // Declared policy is final: CONTINUOUS/NEW_PAGE opt
            // out of legacy band keepTogether; only an undeclared
            // policy still honours the band checkbox.
            if ("KEEP_TOGETHER".equals(policy)
                    || (group.get("pageBreakPolicy") == null
                            && headerBand != null
                            && Boolean.TRUE.equals(
                                    headerBand.get("keepTogether")))) {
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
        // Repeat-header split (Slice A, 2026-12-26): when the
        // innermost group carries an authored header and the
        // table header repeats, merging the column header into
        // that group band made Jasper reprint the whole master
        // block on every continuation page (8 customer blocks
        // for 4 masters on the ugly-sales oracle). The anchor
        // contract repeats only the column header there. A
        // synthetic innermost group on the same field carries
        // just the column header with reprint on, independent
        // of the group repeat flag: table headerMode governs
        // the column header, group repeatHeader governs the
        // authored group header. The one exception is the
        // master-detail master block, which is a document
        // header, not a section header: it reprints only when
        // its band explicitly sets repeatOnNewPage.
        Map<String, Object> table = findTable(bands);
        String headerGroupKey = table != null
                && "REPEAT".equals(headerMode(table))
                ? headerGroupKey(definition, bands) : null;
        if (headerGroupKey != null && !groups.isEmpty()) {
            Map<String, Object> innermost =
                    groups.get(groups.size() - 1);
            if (byKey.containsKey(headerGroupKey)) {
                boolean masterDetail = map(definition.get("dataset"))
                        .get("detail") instanceof Map;
                Map<String, Object> headerBand = groupBand(bands,
                        "GROUP_HEADER", headerGroupKey);
                boolean bandRepeat = headerBand != null
                        && Boolean.TRUE.equals(
                                headerBand.get("repeatOnNewPage"));
                byKey.get(headerGroupKey)
                        .setReprintHeaderOnEachPage(bandRepeat
                                || (!masterDetail
                                        && !Boolean.FALSE.equals(
                                                innermost.get(
                                                        "repeatHeader"))));
                String name = "__colhdr_" + headerGroupKey;
                while (design.getGroupsMap().containsKey(name)) {
                    name = name + "_";
                }
                JRDesignGroup synthetic = new JRDesignGroup();
                synthetic.setName(name);
                synthetic.setExpression(expression(
                        groupKeyExpression(
                                str(innermost.get("field")))));
                synthetic.setReprintHeaderOnEachPage(true);
                synthetic.setStartNewPage(false);
                synthetic.setKeepTogether(false);
                synthetic.setPreventOrphanFooter(false);
                // Column header must not strand at a page bottom
                // without at least one detail row under it.
                synthetic.setMinHeightToStartNewPage(
                        rowHeightPt(table, "header")
                                + Math.max(1, rowCount(table,
                                        "detail",
                                        "minRowsAtPageStart", 1))
                                        * bandHeightPt(detail, 6));
                design.addGroup(synthetic);
                byKey.put(name, synthetic);
                columnHeaderGroupName = name;
            }
        }
        if (sectionRepeat && columnHeaderGroupName == null) {
            String name = "__colhdr_section";
            while (design.getGroupsMap().containsKey(name)) {
                name = name + "_";
            }
            JRDesignGroup synthetic = new JRDesignGroup();
            synthetic.setName(name);
            synthetic.setExpression(expression(groups.isEmpty()
                    ? "\"section\""
                    : groupKeyExpression(str(groups.get(
                            groups.size() - 1).get("field")))));
            synthetic.setReprintHeaderOnEachPage(true);
            synthetic.setStartNewPage(false);
            synthetic.setKeepTogether(false);
            synthetic.setPreventOrphanFooter(false);
            synthetic.setMinHeightToStartNewPage(
                    rowHeightPt(sectionTable, "header")
                            + Math.max(1, rowCount(sectionTable,
                                    "detail",
                                    "minRowsAtPageStart", 1))
                                    * bandHeightPt(detail, 6));
            design.addGroup(synthetic);
            byKey.put(name, synthetic);
            columnHeaderGroupName = name;
        }
        return byKey;
    }

    static String groupPageBreakPolicy(Map<String, Object> group,
            Map<String, Object> definition,
            List<Map<String, Object>> groups) {
        // Single resolution in the flow-layout IR; designer and
        // Pageless mirror ReportFlowLayout.effectivePolicy.
        return ReportFlowLayout.effectivePolicy(definition, group);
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
                              ReportDependencyGraph graph,
                              Map<String, Object> definition)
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
            jr.setCalculation(calculationEnum(str(variable.get("calculation")),
                        CalculationEnum.NOTHING));
            jr.setExpression(expression(compileExpr(map(variable.get("expression")))));
            setAggregateInitial(jr,
                    str(variable.get("calculation")));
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
        List<Map<String, Object>> groups =
                list(definition.get("groups"));
        if (!groups.isEmpty()
                && ReportGroupMerge.hasMergeGroup(definition)) {
            String name = "__mergeSegmentCount";
            while (design.getVariablesMap().containsKey(name)) {
                name = name + "_";
            }
            JRDesignVariable segment = new JRDesignVariable();
            segment.setName(name);
            segment.setValueClass(Integer.class);
            segment.setCalculation(CalculationEnum.COUNT);
            segment.setExpression(expression("1"));
            segment.setInitialValueExpression(expression("0"));
            segment.setResetType(ResetTypeEnum.GROUP);
            segment.setResetGroup(str(groups.get(
                    groups.size() - 1).get("key")));
            design.addVariable(segment);
            mergeSegmentVariable = name;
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
        boolean hasTitle = bands.stream()
                .anyMatch(b -> "TITLE".equals(str(b.get("type"))));
        String headerMode = table == null ? "NONE" : headerMode(table);
        Map<String, Object> nestedGroup = table == null ? null
                : ReportGroupMerge.nestedGroup(definition);
        boolean nested = nestedGroup != null;
        boolean nestedGrandTop = nested && "TOP".equals(
                ReportGroupMerge.nestedString(nestedGroup,
                        "grandTotalPosition"));
        if (nested) {
            // Summary header (+ grand total at TOP) prints once
            // above the first group; the group header band
            // (summary row + detail header) reprints on
            // continuation pages. A repeating page header would
            // repeat the grand total on every page.
            headerMode = "FIRST";
        }
        // Master-detail band flow: when the innermost group carries an
        // authored GROUP_HEADER (Khach hang / So chung tu / Ngay), the
        // column header belongs under that band, not in the page
        // header above it -- otherwise the free group text prints
        // between the column header and the first detail row, i.e.
        // inside the table (retest 2026-12-25). The column header
        // lives in the synthetic innermost group (addGroups) so it
        // repeats on continuation pages without reprinting the
        // master block. Groups without an
        // authored header band (flat grouped table) keep the
        // page-header placement.
        String headerGroupKey = table != null
                && "REPEAT".equals(headerMode)
                ? headerGroupKey(definition, bands) : null;
        Map<String, Object> heading = table == null ? null
                : sectionHeadingOf(table);
        boolean headingRepeat = heading != null
                && "REPEAT".equals(headerMode);
        if (table != null && "REPEAT".equals(headerMode)
                && headerGroupKey == null && !headingRepeat
                && !hasPageHeader) {
            JRDesignBand header = tableHeaderBand(ctx, table);
            suppressHeaderOnSummaryOnlyPage(header);
            design.setPageHeader(header);
        }
        if (table != null && "FIRST".equals(headerMode) && !hasTitle) {
            // First page only: the title band prints once, unlike the
            // page header which repeats on every page. The section
            // heading sits directly above the column header.
            design.setTitle(heading == null
                    ? tableHeaderBand(ctx, table)
                    : mergeBelow(sectionHeadingBand(table),
                            tableHeaderBand(ctx, table)));
        }
        boolean[] columnHeaderBandAdded = {false};
        for (Map<String, Object> band : bands) {
            JRDesignBand jr = band(ctx, band);
            // L34 native equivalents: a break element inside
            // SUMMARY leaves a trailing blank page, TITLE is
            // the first band so only breakAfter is meaningful.
            if ("SUMMARY".equals(str(band.get("type")))
                    && Boolean.TRUE.equals(band.get("breakBefore"))) {
                design.setSummaryNewPage(true);
            }
            if ("TITLE".equals(str(band.get("type")))
                    && Boolean.TRUE.equals(band.get("breakAfter"))) {
                design.setTitleNewPage(true);
            }
            switch (str(band.get("type"))) {
                case "TITLE" -> design.setTitle(table != null
                        && "FIRST".equals(headerMode)
                        ? mergeBelow(jr, heading == null
                                ? tableHeaderBand(ctx, table)
                                : mergeBelow(
                                        sectionHeadingBand(table),
                                        tableHeaderBand(ctx, table)))
                        : table != null && heading != null
                                && "NONE".equals(headerMode)
                                ? mergeBelow(jr,
                                        sectionHeadingBand(table))
                                : jr);
                case "PAGE_HEADER" -> design.setPageHeader(table != null
                        && "REPEAT".equals(headerMode)
                        && headerGroupKey == null && !headingRepeat
                        ? mergeHeader(ctx, jr, table) : jr);
                case "PAGE_FOOTER" -> design.setPageFooter(table != null
                        && "PAGE".equals(footerMode(table))
                        && hasFooter(table, "footerExpression")
                        ? mergeBelow(tableFooterBand(ctx, table, false, null), jr)
                        : jr);
                case "SUMMARY" -> design.setSummary(table != null
                        && "SUMMARY".equals(footerMode(table))
                        && !nestedGrandTop
                        ? mergeSummary(ctx, jr, table) : jr);
                case "NO_DATA" -> design.setNoData(jr);
                case "DETAIL" -> ((JRDesignSection) design.getDetailSection()).addBand(jr);
                case "GROUP_HEADER" -> {
                    if (nested) {
                        // Synthesized below; authored group bands
                        // are rejected by the validator.
                        break;
                    }
                    boolean carriesHeader = headerGroupKey != null
                            && headerGroupKey.equals(
                                    str(band.get("groupKey")));
                    ((JRDesignSection) groups
                            .get(str(band.get("groupKey")))
                            .getGroupHeaderSection()).addBand(
                                    carriesHeader
                                            && columnHeaderGroupName
                                                    == null
                                            ? mergeBelow(jr,
                                                    tableHeaderBand(
                                                            ctx, table))
                                            : jr);
                    if (carriesHeader
                            && columnHeaderGroupName != null
                            && !columnHeaderBandAdded[0]) {
                        columnHeaderBandAdded[0] = true;
                        ((JRDesignSection) groups
                                .get(columnHeaderGroupName)
                                .getGroupHeaderSection()).addBand(
                                        tableHeaderBand(ctx, table));
                    }
                }
                case "GROUP_FOOTER" -> {
                    if (nested) {
                        break;
                    }
                    JRDesignBand footer = table != null
                            && !"NONE".equals(footerMode(table))
                            ? mergeGroupFooter(ctx, jr, table,
                                    str(band.get("groupKey")))
                            : jr;
                    if (shouldDeferFinalNote(ctx, table)
                            && isOutermostGroup(ctx,
                                    str(band.get("groupKey")))) {
                        suppressFinalGroupNote(ctx, table, footer);
                    }
                    ((JRDesignSection) groups
                            .get(str(band.get("groupKey")))
                            .getGroupFooterSection()).addBand(footer);
                }
                default -> throw new IllegalArgumentException(
                        "Loại dải không hỗ trợ: " + band.get("type"));
            }
        }
        if (headingRepeat && sectionHeadingGroupName != null
                && groups.get(sectionHeadingGroupName) != null) {
            ((JRDesignSection) groups
                    .get(sectionHeadingGroupName)
                    .getGroupHeaderSection())
                    .addBand(sectionHeadingBand(table));
            if (!columnHeaderBandAdded[0]
                    && columnHeaderGroupName != null
                    && groups.get(columnHeaderGroupName) != null) {
                columnHeaderBandAdded[0] = true;
                ((JRDesignSection) groups
                        .get(columnHeaderGroupName)
                        .getGroupHeaderSection())
                        .addBand(tableHeaderBand(ctx, table));
            }
        }
        if (table != null && heading != null
                && "NONE".equals(headerMode) && !hasTitle
                && design.getTitle() == null) {
            design.setTitle(sectionHeadingBand(table));
        }
        boolean hasPageFooter = bands.stream()
                .anyMatch(b -> "PAGE_FOOTER".equals(str(b.get("type"))));
        if (table != null && !hasPageFooter
                && "PAGE".equals(footerMode(table))
                && hasFooter(table, "footerExpression")) {
            design.setPageFooter(tableFooterBand(ctx, table, false,
                    null));
        }
        if (nested && groups.get(
                str(nestedGroup.get("key"))) != null) {
            ((JRDesignSection) groups
                    .get(str(nestedGroup.get("key")))
                    .getGroupHeaderSection()).addBand(
                            nestedGroupHeaderBand(ctx, table,
                                    nestedGroup));
        }
        if (table != null && !hasSummary && !nestedGrandTop
                && "SUMMARY".equals(footerMode(table))
                && hasFooter(table, "footerExpression")) {
            JRDesignBand summary = tableFooterBand(ctx, table,
                    false, null);
            JRDesignBand note = deferredFinalNoteBand(ctx, table);
            if (note == null) {
                design.setSummary(summary);
            } else {
                JRDesignBand merged = mergeBelow(summary, note);
                applySummaryKeep(ctx, merged, null);
                design.setSummary(merged);
            }
        }
        if (table != null && !nested
                && !"NONE".equals(footerMode(table))
                && hasFooter(table, "groupFooterExpression")) {
            // Subtotal at every group level, reset by that level;
            // levels with a user GROUP_FOOTER band already got the
            // merged footer above.
            for (Map.Entry<String, JRDesignGroup> group
                    : groups.entrySet()) {
                if (group.getKey().equals(columnHeaderGroupName)
                        || group.getKey().equals(
                                sectionHeadingGroupName)) {
                    // Synthetic column-header / section-heading
                    // group: no subtotal of its own, the authored
                    // group resets it.
                    continue;
                }
                boolean hasBand = bands.stream().anyMatch(b ->
                        "GROUP_FOOTER".equals(str(b.get("type")))
                                && group.getKey().equals(
                                        str(b.get("groupKey"))));
                if (!hasBand) {
                    ((JRDesignSection) group.getValue()
                            .getGroupFooterSection()).addBand(
                                    tableFooterBand(ctx, table, true,
                                            group.getKey()));
                }
            }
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
                // Header + one detail row + group footer (unless the
                // author opted out of keepWithPrevious): a group must
                // not strand its header or subtotal at a page edge.
                Map<String, Object> footerBand = groupBand(bands,
                        "GROUP_FOOTER", str(band.get("groupKey")));
                int footerHeight = footerBand != null
                        && !Boolean.FALSE.equals(
                                footerBand.get("keepWithPrevious"))
                        ? pt(lengthMm(map(footerBand.get("height")))) : 0;
                Map<String, Object> tableEl = findTable(bands);
                int orphanRows = tableEl == null ? 1
                        : Math.max(1, rowCount(tableEl, "detail",
                                "minRowsAtPageStart", 1));
                int widowRows = tableEl == null ? 1
                        : rowCount(tableEl, "detail",
                                "minRowsAtPageEnd", 1);
                Map<String, Object> widowGroup = list(
                        definition.get("groups")).stream()
                        .filter(g -> str(band.get("groupKey"))
                                .equals(str(g.get("key"))))
                        .findFirst().orElse(Map.of());
                if (widowRows > 1 && !"CONTINUOUS".equals(
                        str(widowGroup.get("pageBreakPolicy")))) {
                    // Jasper has no exact widow-row control; keeping
                    // the group together is the fail-safe that never
                    // strands its last rows + subtotal on a new page
                    // (a group taller than a page still splits).
                    groups.get(str(band.get("groupKey")))
                            .setKeepTogether(true);
                }
                int mergedHeaderHeight = headerGroupKey != null
                        && headerGroupKey.equals(
                                str(band.get("groupKey")))
                        && tableEl != null
                        ? rowHeightPt(tableEl, "header") : 0;
                // keepWithNext=false is an explicit opt-out:
                // this second pass used to overwrite the
                // addGroups reservation unconditionally, so the
                // panel toggle was dead in FLATTEN (Robert ugly
                // round 2). Opt-out reserves nothing; the
                // synthetic column-header group still keeps the
                // column header with a detail row.
                groups.get(str(band.get("groupKey")))
                        .setMinHeightToStartNewPage(
                                Boolean.FALSE.equals(
                                        band.get("keepWithNext"))
                                        ? 0
                                        : pt(lengthMm(map(
                                                band.get("height"))))
                                                + mergedHeaderHeight
                                                + orphanRows
                                                        * detailHeight
                                                + footerHeight);
            }
        }
    }

    private JRDesignBand band(Ctx ctx, Map<String, Object> band) {
        JRDesignBand jr = new JRDesignBand();
        jr.setHeight(Math.max(1, pt(lengthMm(map(band.get("height"))))));
        boolean detailWithTableBand = "DETAIL".equals(str(band.get("type")))
                && list(band.get("elements")).stream()
                        .anyMatch(e -> "TABLE".equals(str(e.get("type"))));
        Map<String, Object> tableElement = list(band.get("elements"))
                .stream().filter(e -> "TABLE".equals(str(e.get("type"))))
                .findFirst().orElse(null);
        String splitDefault = detailWithTableBand
                || java.util.Set.of("GROUP_HEADER", "GROUP_FOOTER",
                        "SUMMARY", "TITLE")
                        .contains(str(band.get("type")))
                ? "PREVENT" : "STRETCH";
        String rowSplit = tableElement == null
                || !"DETAIL".equals(str(band.get("type"))) ? null
                : rowSplitType(tableElement, "detail")
                        == SplitTypeEnum.PREVENT ? "PREVENT" : "STRETCH";
        jr.setSplitType(switch (str(band.get("splitType")) == null
                ? rowSplit == null ? splitDefault : rowSplit
                : str(band.get("splitType"))) {
            case "PREVENT" -> SplitTypeEnum.PREVENT;
            case "IMMEDIATE" -> SplitTypeEnum.IMMEDIATE;
            default -> SplitTypeEnum.STRETCH;
        });
        if (band.get("printWhen") != null) {
            jr.setPrintWhenExpression(expression(
                    compilePrintWhen(map(band.get("printWhen")))));
        }
        // F C4: an empty DETAIL band (chart-only report, chart in
        // SUMMARY) must not print a blank page per data row.
        if ("DETAIL".equals(str(band.get("type")))
                && list(band.get("elements")).isEmpty()) {
            jr.setPrintWhenExpression(expression("Boolean.FALSE"));
        }
        if (detailWithTableBand && hideEmptyDetailRow(ctx, band)) {
            String notEmpty = "$F{__detailEmpty} == null"
                    + " || !Boolean.TRUE.equals($F{__detailEmpty})";
            String existing = jr.getPrintWhenExpression() == null ? null
                    : jr.getPrintWhenExpression().getText();
            jr.setPrintWhenExpression(expression(existing == null
                    ? notEmpty
                    : "(" + existing + ") && (" + notEmpty + ")"));
        }
        // Canonical flow layout: authored absolute y is row order,
        // not print geometry. Rows stack (ReportFlowLayout), so a
        // wrapping master/note text can never print over the row
        // below it and an element authored past the band height
        // grows the band instead of clipping on canvas vs PDF.
        ReportFlowLayout.BandFlow flow = ReportFlowLayout.bandFlow(band);
        jr.setHeight(Math.max(jr.getHeight(),
                Math.max(1, pt(flow.heightMm()))));
        Map<String, Object> flowTable = "GROUP_FOOTER".equals(
                str(band.get("type")))
                ? ReportFlowLayout.findTable(
                        list(ctx.definition().get("bands")))
                : null;
        double firstRowY = flow.rows().isEmpty() ? -1
                : flow.rows().get(0).yMm();
        for (Map<String, Object> element : list(band.get("elements"))) {
            Double flowY = flow.yByElementKey()
                    .get(str(element.get("key")));
            java.util.List<JRDesignElement> added =
                    new java.util.ArrayList<>();
            addElement(ctx, added::add, element, flowY);
            for (JRDesignElement jrElement : added) {
                // QA28-B-2: tag authored closing elements so the
                // renderer can tell a summary-only orphan page
                // from a page carrying detail.
                if ("SUMMARY".equals(str(band.get("type")))
                        && jrElement.getKey() == null) {
                    jrElement.setKey("summary:"
                            + str(element.get("key")));
                }
                jr.addElement(jrElement);
            }
            // Group footer in table geometry: a first-row footer
            // element whose edges land on table column edges is a
            // footer cell (border/background/padding), not free
            // text floating under the table. The note row below
            // stays free text.
            double[] footerSpan = flowTable != null && flowY != null
                    && Math.abs(flowY - firstRowY) < 0.01
                    && java.util.Set.of("TEXT", "FIELD")
                            .contains(str(element.get("type")))
                    ? footerCellSpan(ctx, flowTable, element) : null;
            if (footerSpan != null) {
                TableStyle style = tableStyle(flowTable);
                for (JRDesignElement jrElement : added) {
                    // Content redistribution moves column edges;
                    // the footer cell follows its column span.
                    jrElement.setX(pt(footerSpan[0]));
                    jrElement.setWidth(Math.max(1,
                            pt(footerSpan[1] - footerSpan[0])));
                    if (jrElement instanceof JRDesignTextElement text) {
                        applyTableCell(text, style, CellRole.FOOTER,
                                lengthMm(map(element.get("x")))
                                        <= pt(lengthMm(map(
                                                flowTable.get("x"))))
                                                * 25.4 / 72.0 + 0.6,
                                false, null, null, false);
                    }
                }
            }
        }
        // Band flow: a wrapping free text (long customer name, note)
        // stretches its own height; elements authored below it must
        // float down by the stretch instead of keeping their authored
        // y and being printed over (retest 2026-12-25: Ngay de len
        // dong thu hai cua Khach hang). Same-top elements do not move,
        // so table cells and side-by-side fields keep their geometry.
        for (net.sf.jasperreports.engine.JRElement element
                : jr.getElements()) {
            if (element instanceof JRDesignElement designElement) {
                designElement.setPositionType(PositionTypeEnum.FLOAT);
            }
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
        // L34: band breakBefore/breakAfter were dead panel
        // switches (validator/schema accepted, compiler never
        // read them). Lower to a native page-break element at
        // the band edge; page header/footer/no-data bands are
        // rejected by the validator instead of silently dead.
        if (!java.util.Set.of("PAGE_HEADER", "PAGE_FOOTER",
                "NO_DATA").contains(str(band.get("type")))) {
            if (Boolean.TRUE.equals(band.get("breakBefore"))
                    && !"SUMMARY".equals(str(band.get("type")))) {
                JRDesignBreak before = new JRDesignBreak(
                        ctx.design());
                before.setType(BreakTypeEnum.PAGE);
                before.setX(0);
                before.setY(0);
                before.setWidth(1);
                before.setHeight(1);
                jr.addElement(before);
            }
            if (Boolean.TRUE.equals(band.get("breakAfter"))
                    && !"TITLE".equals(str(band.get("type")))) {
                JRDesignBreak after = new JRDesignBreak(
                        ctx.design());
                after.setType(BreakTypeEnum.PAGE);
                after.setX(0);
                after.setY(Math.max(0, jr.getHeight() - 1));
                after.setWidth(1);
                after.setHeight(1);
                jr.addElement(after);
            }
        }
        return jr;
    }

    /** True when the element's left/right edges land on solved
     *  table column edges (within rounding), i.e. it is authored
     *  as a span of table columns. */
    /**
     * Solved [left,right] span when a group-footer element was
     * authored as a span of table columns. Authored edges are
     * matched against authored column widths (the design intent),
     * then mapped by column index onto solved edges, so content
     * redistribution keeps header/detail/footer on one geometry.
     */
    private double[] footerCellSpan(Ctx ctx,
                                    Map<String, Object> table,
                                    Map<String, Object> element) {
        try {
            ReportTableLayout.Parsed parsed = tableLayout(ctx, table);
            double origin = lengthMm(map(table.get("x")));
            java.util.List<Double> solved = new java.util.ArrayList<>();
            solved.add(origin);
            if (parsed.rowNumberMm() > 0) {
                solved.add(origin + parsed.rowNumberMm());
            }
            for (ReportColumnLayout.Leaf leaf
                    : parsed.result().leaves()) {
                solved.add(origin + parsed.rowNumberMm()
                        + leaf.xMm() + leaf.widthMm());
            }
            java.util.List<Double> authored = new java.util.ArrayList<>();
            authored.add(origin);
            Map<String, Object> tableProps = map(table.get("table"));
            if (parsed.rowNumberMm() > 0) {
                authored.add(origin + parsed.rowNumberMm());
            }
            for (Map<String, Object> column
                    : parsed.columns()) {
                if (Boolean.FALSE.equals(column.get("visible"))) {
                    continue;
                }
                double w = column.get("preferredWidth") instanceof Map
                        ? lengthMm(map(column.get("preferredWidth")))
                        : lengthMm(map(column.get("width")));
                authored.add(authored.get(authored.size() - 1) + w);
            }
            double left = lengthMm(map(element.get("x")));
            double right = left + lengthMm(map(element.get("width")));
            int li = edgeIndex(authored, left);
            int ri = edgeIndex(authored, right);
            if (li < 0 || ri <= li) {
                li = edgeIndex(solved, left);
                ri = edgeIndex(solved, right);
            }
            if (li < 0 || ri <= li || ri >= solved.size()) {
                return null;
            }
            return new double[] {solved.get(li), solved.get(ri)};
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static int edgeIndex(java.util.List<Double> edges,
                                 double value) {
        for (int i = 0; i < edges.size(); i++) {
            if (Math.abs(edges.get(i) - value) <= 0.6) {
                return i;
            }
        }
        return -1;
    }

    private boolean alignsToTableColumns(Ctx ctx,
                                         Map<String, Object> table,
                                         Map<String, Object> element) {
        try {
            ReportTableLayout.Parsed parsed = tableLayout(ctx, table);
            double origin = lengthMm(map(table.get("x")));
            java.util.Set<Double> edges = new java.util.TreeSet<>();
            edges.add(origin);
            edges.add(origin + parsed.rowNumberMm());
            for (ReportColumnLayout.Leaf leaf
                    : parsed.result().leaves()) {
                edges.add(origin + parsed.rowNumberMm() + leaf.xMm());
                edges.add(origin + parsed.rowNumberMm()
                        + leaf.xMm() + leaf.widthMm());
            }
            double left = lengthMm(map(element.get("x")));
            double right = left + lengthMm(map(element.get("width")));
            boolean leftOk = edges.stream()
                    .anyMatch(e -> Math.abs(e - left) <= 0.6);
            boolean rightOk = edges.stream()
                    .anyMatch(e -> Math.abs(e - right) <= 0.6);
            return leftOk && rightOk;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Apply authored rotation to one emitted element. */
    private JRDesignElement rotated(Ctx ctx,
            Map<String, Object> element, JRDesignElement emitted,
            int rotationDeg) {
        if (rotationDeg == 90 || rotationDeg == 270) {
            RotationEnum rotation = rotationDeg == 90
                    ? RotationEnum.RIGHT : RotationEnum.LEFT;
            if (emitted instanceof JRDesignTextElement text) {
                text.setRotation(rotation);
                return emitted;
            }
            if (emitted instanceof JRDesignImage image) {
                image.setRotation(rotation);
                return emitted;
            }
            // Graphic element: rotate the frame about its centre
            // (swap width/height), the print-truth equivalent.
            int cx = emitted.getX() + emitted.getWidth() / 2;
            int cy = emitted.getY() + emitted.getHeight() / 2;
            int w = emitted.getHeight();
            int h = emitted.getWidth();
            emitted.setX(cx - w / 2);
            emitted.setY(cy - h / 2);
            emitted.setWidth(Math.max(1, w));
            emitted.setHeight(Math.max(1, h));
            return emitted;
        }
        // -45 degrees: raster replacement, same frame/key/style.
        Map<String, Object> style = styleOf(ctx, element);
        String family = str(style.get("fontFamily"));
        float size = style.get("fontSizePt") instanceof Number n
                ? n.floatValue() : 10f;
        boolean bold = Boolean.TRUE.equals(style.get("bold"));
        boolean italic = Boolean.TRUE.equals(style.get("italic"));
        String color = str(style.get("color"));
        String align = str(element.get("align")) != null
                ? str(element.get("align")) : str(style.get("align"));
        String expressionText;
        if (emitted instanceof JRDesignTextField field
                && field.getExpression() != null) {
            String pattern = field.getPattern();
            expressionText = DOMAIN + "ReportRotatedText.renderText("
                    + field.getExpression().getText() + ", "
                    + (pattern == null ? "null"
                            : literal(pattern))
                    + ", " + rotationDeg + ", "
                    + emitted.getWidth() + ", "
                    + emitted.getHeight() + ", "
                    + literal(family == null ? "" : family)
                    + ", " + size + "f, " + bold + ", " + italic
                    + ", " + literal(color == null ? "" : color)
                    + ", " + literal(align == null ? "LEFT" : align)
                    + ")";
        } else if (emitted instanceof JRDesignStaticText text) {
            expressionText = DOMAIN + "ReportRotatedText.renderText("
                    + literal(text.getText() == null ? ""
                            : text.getText())
                    + ", null, " + rotationDeg + ", "
                    + emitted.getWidth() + ", "
                    + emitted.getHeight() + ", "
                    + literal(family == null ? "" : family)
                    + ", " + size + "f, " + bold + ", " + italic
                    + ", " + literal(color == null ? "" : color)
                    + ", " + literal(align == null ? "LEFT" : align)
                    + ")";
        } else if (emitted instanceof JRDesignImage image
                && image.getExpression() != null) {
            expressionText = DOMAIN + "ReportRotatedText.rotateImage("
                    + image.getExpression().getText() + ", "
                    + rotationDeg + ", " + emitted.getWidth()
                    + ", " + emitted.getHeight() + ")";
        } else {
            String kind = "LINE".equals(str(element.get("type")))
                    ? "LINE"
                    : str(element.get("shapeKind")) == null
                            ? "RECTANGLE"
                            : str(element.get("shapeKind"));
            expressionText = DOMAIN + "ReportRotatedText.renderShape("
                    + literal(kind) + ", " + rotationDeg + ", "
                    + emitted.getWidth() + ", "
                    + emitted.getHeight() + ", "
                    + literal(color == null ? "" : color) + ")";
        }
        JRDesignImage raster = new JRDesignImage(ctx.design());
        raster.setExpression(expression(expressionText));
        raster.setScaleImage(
                net.sf.jasperreports.engine.type.ScaleImageEnum
                        .FILL_FRAME);
        raster.setOnErrorType(OnErrorTypeEnum.BLANK);
        // The raster canvas is the rotated bounding box about
        // the frame centre (ReportRotatedText.bounds*Pt), so
        // the image element takes that box too; keeping the
        // unrotated frame clipped the rotated content
        // (F-ROT45-CLIP). Centre stays the authored centre,
        // matching the canvas CSS transform.
        int boundsWidth = ReportRotatedText.boundsWidthPt(
                emitted.getWidth(), emitted.getHeight(),
                rotationDeg);
        int boundsHeight = ReportRotatedText.boundsHeightPt(
                emitted.getWidth(), emitted.getHeight(),
                rotationDeg);
        raster.setX(emitted.getX()
                - (boundsWidth - emitted.getWidth()) / 2);
        raster.setY(emitted.getY()
                - (boundsHeight - emitted.getHeight()) / 2);
        raster.setWidth(boundsWidth);
        raster.setHeight(boundsHeight);
        raster.setStyleNameReference(
                emitted.getStyleNameReference());
        raster.setKey(emitted.getKey());
        if (emitted.getPrintWhenExpression() != null) {
            raster.setPrintWhenExpression(
                    emitted.getPrintWhenExpression());
        }
        if (emitted instanceof JRDesignTextField field
                && field.getAnchorNameExpression() != null) {
            raster.setAnchorNameExpression(
                    field.getAnchorNameExpression());
            raster.setBookmarkLevel(field.getBookmarkLevel());
        }
        return raster;
    }

    private Map<String, Object> styleOf(Ctx ctx,
            Map<String, Object> element) {
        String styleKey = str(element.get("styleKey"));
        if (styleKey == null) {
            return Map.of();
        }
        for (Map<String, Object> style
                : list(ctx.definition().get("styles"))) {
            if (styleKey.equals(str(style.get("key")))) {
                return style;
            }
        }
        return Map.of();
    }

    /** Canonical align is the named style's; a legacy
     * per-element align still wins until normalisation folds it
     * into a cloned style at the load/save boundary. */
    private String alignOf(Ctx ctx,
                           Map<String, Object> element) {
        String align = str(element.get("align"));
        return align != null ? align
                : str(styleOf(ctx, element).get("align"));
    }

    private void addElement(Ctx ctx,
                            java.util.function.Consumer<JRDesignElement> group,
                            Map<String, Object> element) {
        addElement(ctx, group, element, null);
    }

    private void addElement(Ctx ctx,
                            java.util.function.Consumer<JRDesignElement> group,
                            Map<String, Object> element, Double flowYMm) {
        // PARITY28-B element conditional style: wrap the sink so
        // every text element this element lowers to carries the
        // conditional style reference.
        if (effectiveConditional(element) != null
                && !"TABLE".equals(str(element.get("type")))) {
            String condStyle = conditionalStyleName(ctx,
                    "el_" + str(element.get("key")), element);
            java.util.function.Consumer<JRDesignElement> sink =
                    group;
            group = jrElement -> {
                if (jrElement instanceof JRDesignTextElement text
                        && condStyle != null) {
                    text.setStyleNameReference(condStyle);
                }
                sink.accept(jrElement);
            };
        }
        // PARITY28-E bookmark: every element the switch emits
        // carries the PDF outline level + anchor name, so TOC/
        // hyperlink local anchors resolve in the same print.
        // Composes with the conditional-style wrapper above:
        // both mutate the emitted element before the sink.
        Map<String, Object> bookmark = map(element.get("bookmark"));
        if ((bookmark == null || str(bookmark.get("anchor")) == null)
                && str(element.get("key")) != null) {
            // TOC outline: anchored element carries the entry
            // label as PDF bookmark/anchor (Bold TOC 1/2/3 +
            // document map). Authored bookmark wins above.
            Map<String, Object> tocEntry = tocBookmarks(
                    ctx.definition()).get(str(element.get("key")));
            if (tocEntry != null
                    && str(tocEntry.get("label")) != null) {
                bookmark = Map.of("anchor",
                        str(tocEntry.get("label")),
                        "level", tocEntry.get("level") instanceof Number
                                ? tocEntry.get("level") : 1);
            }
        }
        if (bookmark != null && str(bookmark.get("anchor")) != null) {
            java.util.function.Consumer<JRDesignElement> inner = group;
            Map<String, Object> bookmarkFinal = bookmark;
            boolean[] bookmarkPlaced = {false};
            group = emitted -> {
                int level = bookmarkFinal.get("level") instanceof Number n
                        ? Math.max(1, Math.min(3, n.intValue())) : 1;
                // Jasper 7: bookmark/anchor live on text fields.
                if (emitted instanceof JRDesignTextField text
                        && !bookmarkPlaced[0]) {
                    // FLATTEN table cells repeat per row/page:
                    // a bookmark level there duplicates the PDF
                    // outline once per detail row (paired C6
                    // flatten TOC). Repeating cells carry the
                    // anchor name only; the renderer resolves
                    // the TOC page from its first occurrence.
                    String emittedKey = text.getKey();
                    boolean repeatingCell = emittedKey != null
                            && (emittedKey.startsWith("detail:")
                                    || emittedKey.startsWith("thead:")
                                    || emittedKey.startsWith("tfoot:"));
                    if (!repeatingCell) {
                        text.setBookmarkLevel(level);
                    }
                    text.setAnchorNameExpression(expression(
                            literal(str(bookmarkFinal.get("anchor")))));
                    bookmarkPlaced[0] = true;
                }
                inner.accept(emitted);
                if (!bookmarkPlaced[0]) {
                    // Native table/chart component cannot carry a
                    // bookmark: a 1pt white label at the element
                    // origin carries outline + anchor instead.
                    JRDesignTextField mark = new JRDesignTextField();
                    mark.setExpression(expression(literal(
                            str(bookmarkFinal.get("anchor")))));
                    mark.setX(emitted.getX());
                    mark.setY(emitted.getY());
                    mark.setWidth(1);
                    mark.setHeight(1);
                    mark.setFontSize(1f);
                    mark.setForecolor(Color.WHITE);
                    mark.setBookmarkLevel(level);
                    mark.setAnchorNameExpression(expression(
                            literal(str(bookmarkFinal.get("anchor")))));
                    mark.setKey("toc-bookmark:"
                            + str(element.get("key")));
                    inner.accept(mark);
                    bookmarkPlaced[0] = true;
                }
            };
        }
        // Element rotation (lane D): 90/270 lower to the native
        // JasperReports RotationEnum on text/image (RIGHT =
        // 90 clockwise, LEFT = 270 clockwise); graphic elements
        // rotate their geometry. -45 has no native enum, so the
        // emitted element is replaced by a raster of the same
        // frame (ReportRotatedText), matching canvas/Pageless.
        int rotationDeg = ReportRotatedText.degreesOf(
                element.get("rotationDeg"));
        if (rotationDeg != 0) {
            java.util.function.Consumer<JRDesignElement> inner =
                    group;
            group = emitted -> inner.accept(
                    rotated(ctx, element, emitted, rotationDeg));
        }
        String type = str(element.get("type"));
        int x = pt(lengthMm(map(element.get("x"))));
        int y = flowYMm != null ? pt(flowYMm)
                : pt(lengthMm(map(element.get("y"))));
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
                    java.util.Set<String> groupFields = list(
                            ctx.definition().get("groups")).stream()
                            .map(g -> str(g.get("field")))
                            .filter(java.util.Objects::nonNull)
                            .collect(java.util.stream.Collectors
                                    .toSet());
                    JRDesignTextField field = textField(
                            ReportPlaceholder.jasperExpression(text,
                                    groupFields,
                                    emptyGroupLabel(
                                            ctx.definition()),
                                    // Native free band: the main
                                    // row is empty, so a placeholder
                                    // reads the first authorised row
                                    // through its hidden parameter.
                                    // Group/table cells keep $F.
                                    placeholderField -> nativeFreeBand
                                            && nativeFirstRowFields
                                                    .contains(
                                                            placeholderField)
                                            ? "$P{"
                                                    + nativeFirstRowParameter(
                                                            placeholderField)
                                                    + "}"
                                            : "$F{" + placeholderField
                                                    + "}"),
                            x, y, width, height, style, null,
                            alignOf(ctx, element), element);
                    group.accept(field);
                } else {
                    group.accept(stretchText(text, x, y, width,
                            height, style,
                            alignOf(ctx, element), element,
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
                        coalesceAggregate(ctx,
                                map(element.get("expression")),
                                compileExpr(map(
                                        element.get("expression")))),
                        x, y, width, height, style,
                        str(element.get("format")),
                        alignOf(ctx, element) == null
                                && str(element.get("format")) != null
                                && !DATE_FORMATS.contains(
                                        str(element.get("format")))
                                ? "RIGHT" : alignOf(ctx, element),
                        element);
                applyEvaluationTime(ctx, field,
                        map(element.get("expression")));
                group.accept(field);
            }
            case "PAGE_NUMBER" -> {
                if (asSubreport) {
                    // Parent page footer owns numbering (S6).
                    break;
                }
                String mode = str(map(element.get("pageNumber")).get("mode"));
                if ("CURRENT_TOTAL".equals(mode)) {
                    // F-minor C2: a fixed 60/40 split put the
                    // junction right of centre, so a centred
                    // footer printed ~1.8mm left of centre.
                    // Place the junction so the estimated text
                    // ("Trang N / " + total) is centred/aligned
                    // in the authored box.
                    String align = alignOf(ctx, element);
                    double fontPt = styleOf(ctx, element)
                            .get("fontSizePt") instanceof Number n
                            ? n.doubleValue() : 10;
                    double charPt = fontPt * 0.42;
                    double prefixPt = 11 * charPt;
                    double totalPt = 1.5 * charPt;
                    double junction = switch (align == null
                            ? "LEFT" : align) {
                        case "CENTER" -> width / 2.0
                                + (prefixPt - totalPt) / 2.0;
                        case "RIGHT" -> width - totalPt;
                        default -> prefixPt;
                    };
                    int currentWidth = Math.max(1, Math.min(
                            width - 1, (int) Math.round(junction)));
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
            case "IMAGE" -> {
                // Paired C5 F-C5-1: authored sizing/align/alt.
                // FIT_PROPORTIONAL (default, legacy behaviour) is
                // RETAIN_SHAPE letterboxed at the alignment;
                // STRETCH fills the frame; CLIP keeps natural
                // size; FIT covers keeping ratio via a crop to
                // the frame aspect, then fills without distortion.
                Map<String, Object> imageProps = map(element.get("image"));
                // Legacy UX fit (CONTAIN/FILL/CLIP) maps onto
                // sizing when the newer property is absent.
                String sizing = str(imageProps.get("sizing")) != null
                        ? str(imageProps.get("sizing"))
                        : switch (str(imageProps.get("fit")) == null
                                ? "CONTAIN" : str(imageProps.get("fit"))) {
                            case "FILL" -> "STRETCH";
                            case "CLIP" -> "CLIP";
                            default -> "FIT_PROPORTIONAL";
                        };
                String alignH = str(imageProps.get("alignH")) == null
                        ? "CENTER" : str(imageProps.get("alignH"));
                String alignV = str(imageProps.get("alignV")) == null
                        ? "MIDDLE" : str(imageProps.get("alignV"));
                ScaleImageEnum scale = switch (sizing) {
                    case "STRETCH", "FIT" -> ScaleImageEnum.FILL_FRAME;
                    case "CLIP" -> ScaleImageEnum.CLIP;
                    default -> ScaleImageEnum.RETAIN_SHAPE;
                };
                String compiled = compileExpr(
                        map(element.get("expression")));
                String expressionText = "FIT".equals(sizing)
                        ? DOMAIN + "ReportImageSource.coverCropped("
                                + compiled + ", " + width + ", " + height
                                + ", \"" + alignH + "\", \"" + alignV + "\")"
                        : DOMAIN + "ReportImageSource.toRenderable("
                                + compiled + ")";
                group.accept(imageElement(ctx, element, x, y, width,
                        height, style, expressionText, scale,
                        alignH, alignV, str(imageProps.get("altText"))));
            }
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
                        // 2D codes keep square modules; stretching
                        // them to the frame makes them unscannable.
                        "QR".equals(symbology)
                                || "DATAMATRIX".equals(symbology)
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
                                + literal(format) + ", "
                                + (reportTimezone == null ? "null"
                                        : literal(reportTimezone))
                                + ")",
                        x, y, width, height, style, null, null, element));
            }
            case "HYPERLINK" -> {
                JRDesignTextField field = textField(
                        literal(str(element.get("text")) == null ? "" : str(element.get("text"))),
                        x, y, width, height, style, null, null, element);
                Map<String, Object> link = map(element.get("hyperlink"));
                String anchor = link == null ? null : str(link.get("anchor"));
                if (anchor != null) {
                    // PARITY28-E internal anchor: jumps to the
                    // bookmark element in the same print; no file/
                    // URL target is ever constructed from it.
                    field.setHyperlinkType(HyperlinkTypeEnum.LOCAL_ANCHOR);
                    field.setHyperlinkAnchorExpression(expression(
                            literal(anchor)));
                } else {
                    field.setHyperlinkType(HyperlinkTypeEnum.REFERENCE);
                    field.setHyperlinkTarget(HyperlinkTargetEnum.BLANK);
                    field.setHyperlinkReferenceExpression(expression(
                            literal(str(link == null ? null
                                    : link.get("url")))));
                }
                field.setForecolor(Color.decode("#0e7490"));
                field.setUnderline(Boolean.TRUE);
                group.accept(field);
            }
            case "TOC" -> {
                // Anchored entries print the real page: renderer
                // fills once, finds the anchor element key in the
                // print, refills with __toc_<key> page map. First
                // pass (and unanchored entries) print label only;
                // no page number is ever fabricated.
                List<Map<String, Object>> entries =
                        list(map(element.get("toc")).get("entries"));
                int lineHeight = Math.max(12, height
                        / Math.max(1, entries.size()));
                int lineY = y;
                String tocParam = "__toc_" + str(element.get("key"));
                for (int entryIndex = 0; entryIndex < entries.size();
                        entryIndex++) {
                    Map<String, Object> entry = entries.get(entryIndex);
                    int level = entry.get("level") instanceof Number n
                            ? Math.max(1, Math.min(3, n.intValue())) : 1;
                    String label = str(entry.get("label")) == null
                            ? "" : str(entry.get("label"));
                    String anchor = tocAnchorKey(ctx.definition(),
                            entry, entryIndex);
                    JRDesignTextField line;
                    if (anchor == null) {
                        line = stretchText(label,
                                x + (level - 1) * 18, lineY,
                                Math.max(1, width - (level - 1) * 18),
                                lineHeight, style, null, element,
                                level == 1);
                    } else {
                        String expr = "($P{" + tocParam + "} == null"
                                + " || $P{" + tocParam + "}.get("
                                + literal(anchor) + ") == null ? "
                                + literal(label) + " : "
                                + literal(label + " .... ")
                                + " + $P{" + tocParam + "}.get("
                                + literal(anchor) + "))";
                        line = textField(expr,
                                x + (level - 1) * 18, lineY,
                                Math.max(1, width - (level - 1) * 18),
                                lineHeight, style, null, null,
                                element);
                        // Only force bold on (F31 devA): an
                        // element-level false would override an
                        // authored bold style.
                        if (level == 1) {
                            line.setBold(true);
                        }
                        // Clickable TOC: local anchor named by
                        // the entry label, set as bookmark on
                        // the anchored element (see wrapper).
                        line.setHyperlinkType(
                                HyperlinkTypeEnum.LOCAL_ANCHOR);
                        line.setHyperlinkAnchorExpression(
                                expression(literal(label)));
                    }
                    group.accept(line);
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
                // S6: renderer-owned child parameters (native
                // rows, first-row, final totals, catalog data)
                // travel as one map; authored mappings below
                // still override by name.
                sub.setParametersMapExpression(
                        expression("$P{__subparams_" + key + "}"));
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
        return imageElement(ctx, element, x, y, width, height, style,
                expressionText, scale, "CENTER", "MIDDLE", null);
    }

    private JRDesignImage imageElement(Ctx ctx, Map<String, Object> element,
                                       int x, int y, int width, int height,
                                       String style, String expressionText,
                                       ScaleImageEnum scale, String alignH,
                                       String alignV, String altText) {
        JRDesignImage image = new JRDesignImage(ctx.design());
        image.setExpression(expression(expressionText));
        image.setScaleImage(scale);
        image.setHorizontalImageAlign(switch (
                alignH == null ? "CENTER" : alignH) {
            case "LEFT" -> HorizontalImageAlignEnum.LEFT;
            case "RIGHT" -> HorizontalImageAlignEnum.RIGHT;
            default -> HorizontalImageAlignEnum.CENTER;
        });
        image.setVerticalImageAlign(switch (
                alignV == null ? "MIDDLE" : alignV) {
            case "TOP" -> VerticalImageAlignEnum.TOP;
            case "BOTTOM" -> VerticalImageAlignEnum.BOTTOM;
            default -> VerticalImageAlignEnum.MIDDLE;
        });
        // JasperReports 7.1.1 core has no alt-text attribute on
        // JRImage; carry the authored accessible name as an
        // element property so JRXML export/import round-trips it
        // and HTML/Pageless renderers use the same value as img
        // alt. Tagged-PDF alt is not claimed.
        if (altText != null && !altText.isBlank()) {
            image.getPropertiesMap().setProperty(
                    "report.image.altText", altText);
        }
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
        // STACKED_LINE has no Jasper chart type: renderer
        // cumulates series per category, LINE then draws the
        // cumulative (stacked) lines. Everything else maps to a
        // native JasperReports/JFreeChart type.
        ChartTypeEnum jrType = switch (chartType) {
            case "LINE", "STACKED_LINE" -> ChartTypeEnum.LINE;
            case "AREA" -> ChartTypeEnum.AREA;
            case "STACKED_AREA" -> ChartTypeEnum.STACKEDAREA;
            case "STACKED_BAR" -> ChartTypeEnum.STACKEDBAR;
            case "SCATTER" -> ChartTypeEnum.SCATTER;
            case "TIME_SERIES" -> ChartTypeEnum.TIMESERIES;
            case "PIE", "DOUGHNUT" -> ChartTypeEnum.PIE;
            case "PIE_3D" -> ChartTypeEnum.PIE3D;
            case "COLUMN", "BAR" -> ChartTypeEnum.BAR;
            case "COLUMN_3D", "BAR_3D" -> ChartTypeEnum.BAR3D;
            case "GANTT" -> ChartTypeEnum.GANTT;
            default -> throw new IllegalArgumentException(
                    "REPORT_CHART_TYPE: " + chartType);
        };
        JRDesignChart jr = newChart(ctx, element, jrType, x, y, width, height, style);
        if ((jrType == ChartTypeEnum.BAR
                || jrType == ChartTypeEnum.BAR3D) && jr.getPlot() != null) {
            jr.getPlot().setOrientation("BAR".equals(chartType)
                    || "BAR_3D".equals(chartType)
                    ? PlotOrientationEnum.HORIZONTAL
                    : PlotOrientationEnum.VERTICAL);
        }
        // R6: explicit showLegend wins; absent keeps legacy rule.
        jr.setShowLegend(chart.get("showLegend") instanceof Boolean b
                ? b
                : "PIE".equals(chartType)
                        || "PIE_3D".equals(chartType)
                        || "DOUGHNUT".equals(chartType)
                        || chart.get("seriesExpression") != null);
        if (str(chart.get("legendPosition")) != null) {
            jr.setLegendPosition(EdgeEnum.valueOf(
                    str(chart.get("legendPosition"))));
        }
        if (jr.getPlot() instanceof JRDesignCategoryPlot plot) {
            if (str(chart.get("categoryAxisTitle")) != null
                    && !str(chart.get("categoryAxisTitle")).isBlank()) {
                plot.setCategoryAxisLabelExpression(expression(
                        literal(str(chart.get("categoryAxisTitle")))));
            }
            if (str(chart.get("valueAxisTitle")) != null
                    && !str(chart.get("valueAxisTitle")).isBlank()) {
                plot.setValueAxisLabelExpression(expression(
                        literal(str(chart.get("valueAxisTitle")))));
            }
        }
        // R8: data labels on unless explicitly switched off,
        // so category/value labels are readable in preview/PDF
        // by default (explicit false stays respected).
        boolean dataLabels = !Boolean.FALSE.equals(
                chart.get("showDataLabels"));
        java.util.List<?> seriesColors =
                chart.get("seriesColors") instanceof java.util.List<?> l
                        && !l.isEmpty() ? l
                        : java.util.List.of(
                                "#2563eb", "#16a34a", "#f59e0b");
        {
            // R7 chart colour: palette defaults always stamped
            // so panel blue = preview/PDF blue, never JFree red.
            jr.getPropertiesMap().setProperty("ux28.showDataLabels",
                    String.valueOf(dataLabels));
            jr.getPropertiesMap().setProperty("ux28.showGridlines",
                    String.valueOf(Boolean.TRUE.equals(
                            chart.get("showGridlines"))));
            for (String axisProp : new String[] {"valueAxisStep",
                    "valueAxisMin", "valueAxisMax",
                    "categoryLabelAngle"}) {
                if (chart.get(axisProp) instanceof Number n) {
                    jr.getPropertiesMap().setProperty(
                            "ux28." + axisProp, n.toString());
                }
            }
            for (String geomProp : new String[] {"titleAlign",
                    "valueAxisFormat", "dataLabelFormat",
                    "centerLabel"}) {
                if (str(chart.get(geomProp)) != null
                        && !str(chart.get(geomProp)).isBlank()) {
                    jr.getPropertiesMap().setProperty(
                            "ux28." + geomProp,
                            str(chart.get(geomProp)));
                }
            }
            for (String geomNum : new String[] {
                    "valueAxisDivisor", "barWidthRatio",
                    "startAngle"}) {
                if (chart.get(geomNum) instanceof Number n) {
                    jr.getPropertiesMap().setProperty(
                            "ux28." + geomNum, n.toString());
                }
            }
            jr.getPropertiesMap().setProperty("ux28.seriesColors", String.join(",",
                    seriesColors.stream().map(String::valueOf)
                            .toList()));
        }
        if (title != null && !title.isBlank()) {
            jr.setTitleExpression(expression(literal(title)));
        }
        // Renderer aggregates authorised rows by category (first
        // appearance order, duplicate categories summed) into a
        // hidden subdataset. Feeding the main dataset directly
        // made Jasper increment semantics drop all but the last
        // row (REPORT) or crash/overwrite on duplicate pie/
        // category keys (NONE); the subdataset has one row per
        // category, so every month/product prints exactly once.
        String key = str(element.get("key")) == null
                ? "chart" : str(element.get("key"));
        String datasetName = "__chart_"
                + key.replaceAll("[^A-Za-z0-9_]", "_");
        if (!ctx.design().getDatasetMap().containsKey(datasetName)) {
            try {
                JRDesignDataset sub = new JRDesignDataset(false);
                sub.setName(datasetName);
                JRDesignField categoryField = new JRDesignField();
                categoryField.setName("__category");
                categoryField.setValueClass(String.class);
                sub.addField(categoryField);
                JRDesignField valueField = new JRDesignField();
                valueField.setName("__value");
                valueField.setValueClass(BigDecimal.class);
                sub.addField(valueField);
                for (String[] extra : new String[][]{
                        {"__series", "java.lang.String"},
                        {"__x", "java.math.BigDecimal"},
                        {"__y", "java.math.BigDecimal"},
                        {"__date", "java.util.Date"},
                        {"__task", "java.lang.String"},
                        {"__start", "java.util.Date"},
                        {"__end", "java.util.Date"},
                        {"__progress", "java.lang.Double"}}) {
                    JRDesignField f = new JRDesignField();
                    f.setName(extra[0]);
                    f.setValueClassName(extra[1]);
                    sub.addField(f);
                }
                ctx.design().addDataset(sub);
            } catch (JRException e) {
                throw new IllegalStateException(
                        "REPORT_CHART_DATASET: không dựng được "
                                + "dữ liệu biểu đồ", e);
            }
        }
        JRDesignDatasetRun run = new JRDesignDatasetRun();
        run.setDatasetName(datasetName);
        run.setDataSourceExpression(
                expression("$P{__chartdata_" + key + "}"));
        String category = "$F{__category}";
        String value = "$F{__value}";
        if ("GANTT".equals(chartType)) {
            JRDesignGanttDataset dataset = new JRDesignGanttDataset(null);
            aggregateDataset(dataset);
            dataset.setDatasetRun(run);
            JRDesignGanttSeries series = new JRDesignGanttSeries();
            series.setSeriesExpression(expression("$F{__series}"));
            series.setTaskExpression(expression("$F{__task}"));
            // JasperReports Gantt fill builds a JFreeChart Task per
            // subtask; without a subtask expression it passes a
            // null description and the fill dies. One row is one
            // task here, so the subtask is the task itself.
            series.setSubtaskExpression(expression("$F{__task}"));
            series.setStartDateExpression(expression("$F{__start}"));
            series.setEndDateExpression(expression("$F{__end}"));
            series.setPercentExpression(expression("$F{__progress}"));
            series.setLabelExpression(expression("$F{__task}"));
            dataset.addGanttSeries(series);
            jr.setDataset(dataset);
        } else if (jrType == ChartTypeEnum.PIE
                || jrType == ChartTypeEnum.PIE3D) {
            JRDesignPieDataset dataset = new JRDesignPieDataset(null);
            aggregateDataset(dataset);
            dataset.setDatasetRun(run);
            dataset.setKeyExpression(expression(category));
            dataset.setValueExpression(expression(value));
            dataset.setLabelExpression(expression(category));
            jr.setDataset(dataset);
            if ("DOUGHNUT".equals(chartType)) {
                jr.setCustomizerClass(DOMAIN + "ReportChartCustomizers" + (char) 36 + "Doughnut");
            } else if (jr.getPropertiesMap().getProperty(
                    "ux28.seriesColors") != null) {
                jr.setCustomizerClass(DOMAIN + "ReportChartCustomizers" + (char) 36 + "LabelsColors");
            }
        } else if ("SCATTER".equals(chartType)) {
            JRDesignXyDataset dataset = new JRDesignXyDataset(null);
            aggregateDataset(dataset);
            dataset.setDatasetRun(run);
            JRDesignXySeries series = new JRDesignXySeries();
            series.setSeriesExpression(expression("$F{__series}"));
            series.setXValueExpression(expression("$F{__x}"));
            series.setYValueExpression(expression("$F{__y}"));
            series.setLabelExpression(expression("$F{__series}"));
            dataset.addXySeries(series);
            jr.setDataset(dataset);
            // B4: series colours/labels must reach XY plots too.
            jr.setCustomizerClass(DOMAIN
                    + "ReportChartCustomizers$LabelsColors");
        } else if ("TIME_SERIES".equals(chartType)) {
            JRDesignTimeSeriesDataset dataset =
                    new JRDesignTimeSeriesDataset(null);
            aggregateDataset(dataset);
            dataset.setDatasetRun(run);
            dataset.setTimePeriod(TimePeriodEnum.DAY);
            JRDesignTimeSeries series = new JRDesignTimeSeries();
            series.setSeriesExpression(expression("$F{__series}"));
            series.setTimePeriodExpression(expression("$F{__date}"));
            series.setValueExpression(expression(value));
            series.setLabelExpression(expression("$F{__series}"));
            dataset.addTimeSeries(series);
            jr.setDataset(dataset);
            // B4: series colours/labels must reach XY plots too.
            jr.setCustomizerClass(DOMAIN
                    + "ReportChartCustomizers$LabelsColors");
        } else {
            JRDesignCategoryDataset dataset = categoryDataset(
                    category, value,
                    title == null || title.isBlank()
                            ? "Giá trị" : title);
            // One series definition, series name per row: Jasper
            // splits rows into series by this expression value.
            ((JRDesignCategorySeries) dataset.getSeriesList().get(0))
                    .setSeriesExpression(expression("$F{__series}"));
            dataset.setDatasetRun(run);
            jr.setDataset(dataset);
            jr.setCustomizerClass(DOMAIN
                    + "ReportChartCustomizers" + (char) 36
                    + (jr.getPropertiesMap().getProperty(
                            "ux28.seriesColors") != null
                            ? "LabelsColors" : "CategoryLabels"));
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
        // QA28-C-3: the default "draw" renderer
        // (DrawChartRendererImpl) is not painted by the PDF
        // exporter: the chart existed in JasperPrint but the
        // exported PDF had no title, labels or bars. Raster
        // "image" rendering embeds in PDF/XLSX/DOCX alike.
        chart.setRenderType("image");
        chart.setEvaluationTime(EvaluationTimeEnum.REPORT);
        chart.setTitleFont(font(12f, true));
        chart.setLegendFont(font(10f, false));
        place(chart, x, y, width, height, style, element);
        return chart;
    }

    private static void aggregateDataset(JRDesignElementDataset dataset) {
        dataset.setIncrementType(IncrementTypeEnum.NONE);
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
    /** Crosstab geometry from measured content (Slice A,
     *  2026-12-26): row-header width fits the widest bucket label
     *  (capped, then wraps), cell width fits the widest measure
     *  aggregate including totals, header/cell heights fit the
     *  wrapped label lines. Fixed width/4 + 18pt clipped long
     *  row labels into the next row and shrank huge measures.
     *  Without a profile (designer/validator) the legacy
     *  fractions apply unchanged. */
    private record CrosstabGeom(int rowHeaderWidth, int cellWidth,
                                int headerHeight, int cellHeight) {
    }

    private CrosstabGeom crosstabGeom(Ctx ctx,
            Map<String, Object> element, int width) {
        Map<String, ReportContentProfile.ColumnContent> profile =
                ctx.contentProfile().getOrDefault(
                        str(element.get("key")), Map.of());
        int rowHeaderWidth = Math.max(70, Math.min(150, width / 4));
        int cellWidth = Math.max(60, (width - rowHeaderWidth) / 4);
        int headerHeight = 18;
        int cellHeight = 18;
        var row = profile.get("__row");
        var col = profile.get("__col");
        var measure = profile.get("__measure");
        if (row != null) {
            int desired = pt(row.desiredMm());
            rowHeaderWidth = Math.max(rowHeaderWidth,
                    Math.min(Math.min(220, width * 45 / 100), desired));
            int lines = Math.max(1, (int) Math.ceil(
                    (double) desired / Math.max(1, rowHeaderWidth)));
            cellHeight = Math.max(cellHeight,
                    Math.min(3, lines) * 15 + 3);
            headerHeight = Math.max(headerHeight, cellHeight);
        }
        if (measure != null) {
            int desired = pt(measure.desiredMm());
            // One measure column plus its total must stay
            // printable: cap at the width left beside the row
            // header, Jasper paginates the remaining columns
            // with repeated row headers.
            int cap = Math.max(60, width - rowHeaderWidth);
            cellWidth = Math.max(cellWidth,
                    Math.min(cap, desired));
        }
        if (col != null) {
            int desired = pt(col.desiredMm());
            int lines = Math.max(1, (int) Math.ceil(
                    (double) desired / Math.max(1, cellWidth)));
            headerHeight = Math.max(headerHeight,
                    Math.min(3, lines) * 15 + 3);
        }
        return new CrosstabGeom(rowHeaderWidth, cellWidth,
                headerHeight, cellHeight);
    }

    private JRDesignCrosstab matrixElement(Ctx ctx, Map<String, Object> element,
                                           int x, int y, int width, int height,
                                           String style) {
        Map<String, Object> matrix = map(element.get("matrix"));
        String rowField = str(matrix.get("rowField"));
        String colField = str(matrix.get("colField"));
        CrosstabGeom geom = crosstabGeom(ctx, element, width);
        int headerHeight = geom.headerHeight();
        int cellHeight = geom.cellHeight();
        int rowHeaderWidth = geom.rowHeaderWidth();
        int cellWidth = geom.cellWidth();
        try {
            JRDesignCrosstab crosstab = new JRDesignCrosstab(ctx.design());
            JRDesignCrosstabDataset dataset = new JRDesignCrosstabDataset();
            // Crosstab collects every main-dataset record as it flows
            // (increment NONE) and resets per report; increment REPORT
            // would starve it until the end and print nothing.
            dataset.setIncrementType(IncrementTypeEnum.NONE);
            dataset.setResetType(DatasetResetTypeEnum.REPORT);
            if (nativeTableElement != null && nativeDataset != null) {
                // Beside a native table the main dataset is one
                // empty row; collect from the table subdataset's
                // authorised rows instead (mục A).
                dataset.setDatasetRun(nativeDatasetRun(false));
            }
            crosstab.setDataset(dataset);
            crosstab.setRepeatColumnHeaders(true);
            crosstab.setRepeatRowHeaders(true);

            JRDesignCrosstabRowGroup rowGroup = new JRDesignCrosstabRowGroup();
            rowGroup.setName("row");
            rowGroup.setWidth(rowHeaderWidth);
            rowGroup.setBucket(bucket(ctx, rowField,
                    orderValues(matrix.get("rowOrder")), "row"));
            rowGroup.setHeader(cellContents(
                    textField("$V{row}", 0, 0, rowHeaderWidth, cellHeight,
                            "base", null, null, null), true));
            rowGroup.setTotalPosition(CrosstabTotalPositionEnum.END);
            rowGroup.setTotalHeader(cellContents(
                    staticText("Tổng", rowHeaderWidth, cellHeight, true), true));
            crosstab.addRowGroup(rowGroup);

            JRDesignCrosstabColumnGroup colGroup = new JRDesignCrosstabColumnGroup();
            colGroup.setName("col");
            colGroup.setHeight(headerHeight);
            colGroup.setBucket(bucket(ctx, colField,
                    orderValues(matrix.get("colOrder")), "col"));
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
            measure.setCalculation(calculationEnum(str(matrix.get("aggregation")),
                    CalculationEnum.SUM));
            measure.setValueExpression(expression(
                    compileExpr(map(matrix.get("valueExpression")))));
            crosstab.addMeasure(measure);

            crosstab.addCell(matrixCell(cellWidth, cellHeight, null, null, false));
            crosstab.addCell(matrixCell(cellWidth, cellHeight, "row", null, true));
            crosstab.addCell(matrixCell(cellWidth, cellHeight, null, "col", true));
            crosstab.addCell(matrixCell(cellWidth, cellHeight, "row", "col", true));

            place(crosstab, x, y, width, Math.max(height, headerHeight * 2),
                    style, element);
            return crosstab;
        } catch (JRException e) {
            throw new IllegalStateException(
                    "REPORT_MATRIX_COMPILE: không dựng được ma trận", e);
        }
    }

    private JRDesignCrosstabBucket bucket(Ctx ctx, String field) {
        return bucket(ctx, field, List.of(), null);
    }

    /**
     * S8 crosstab domain order (QA4-01/D-06): a Jasper bucket
     * with no order prints columns in first-seen order, so
     * shuffled input rows shuffled months/aging buckets.
     * Default is now ASCENDING (chronological ISO months,
     * numeric buckets); an authored rowOrder/columnOrder list
     * wins through an order-by rank expression, with unlisted
     * values last (never first, never dropped).
     */
    private JRDesignCrosstabBucket bucket(Ctx ctx, String field,
                                          List<String> order,
                                          String groupName) {
        JRDesignCrosstabBucket bucket = new JRDesignCrosstabBucket();
        bucket.setExpression(expression("$F{" + field + "}"));
        bucket.setValueClassName(
                valueClass(ctx.fieldTypes().get(field)).getName());
        bucket.setOrder(net.sf.jasperreports.engine.analytics
                .dataset.BucketOrder.ASCENDING);
        if (order != null && !order.isEmpty()) {
            StringBuilder list = new StringBuilder(
                    "java.util.Arrays.asList(");
            for (int i = 0; i < order.size(); i++) {
                if (i > 0) {
                    list.append(", ");
                }
                list.append('"').append(order.get(i)
                        .replace("\\", "\\\\")
                        .replace("\"", "\\\"")).append('"');
            }
            list.append(')');
            // Order-by evaluates in the crosstab dataset scope,
            // where main-dataset fields are not declared; the
            // bucket value is the group variable.
            String rank = list + ".indexOf(String.valueOf($V{"
                    + groupName + "}))";
            bucket.setOrderByExpression(expression(
                    "Integer.valueOf(" + rank + " < 0 ? 1000000 : "
                            + rank + ")"));
        }
        return bucket;
    }

    /** Authored domain order: strings only, de-duplicated,
     *  capped; anything else is ignored (validator rejects). */
    static List<String> orderValues(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        java.util.LinkedHashSet<String> out =
                new java.util.LinkedHashSet<>();
        for (Object item : list) {
            if (item instanceof String text && !text.isBlank()
                    && text.length() <= 200) {
                out.add(text);
            }
            if (out.size() >= 64) {
                break;
            }
        }
        return List.copyOf(out);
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
        // F31 devA+devC dedupe (verdicts f31-c12 C1, f31-c57 C5):
        // a trailing newline in authored literal text (the designer
        // text editor / caption textarea leaves one on Enter) is
        // measured by Jasper as a second empty line; the element
        // stretches, grows its band (+5.4mm detail offset, C1) and
        // FLOAT pushes elements below it in the same x-range down
        // (fit-proportional image frame +7pt, C5). Interior
        // newlines are authored line breaks and stay; trailing
        // ones print nothing.
        String literalText = text == null ? ""
                : text.replaceFirst("[\\r\\n]+$", "");
        JRDesignTextField field = textField(literal(literalText),
                x, y, width, height, style, null, align, source);
        // F31 devA: element-level bold=false overrides the named
        // style in JasperReports, so authored TEXT with
        // style bold=true printed Arimo-Regular (no Arimo-Bold
        // in the PDF). Only force bold on; never force it off
        // over an authored style.
        if (bold) {
            field.setBold(true);
        }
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
                landscapeUsableMm, 25.4 / 72.0, 0,
                ctx.contentProfile().getOrDefault(key, Map.of()));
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
                              Color borderColor, boolean borderColorAuthored,
                              float borderWidthPt,
                              Color headerBackground, Color headerColor,
                              boolean headerBold, boolean headerItalic,
                              boolean zebra,
                              Color oddRow, Color evenRow,
                              Color footerBackground, Color groupBackground,
                              boolean footerBold,
                              double footerSpacingMm,
                              int cellPaddingPt,
                              int cellPaddingVerticalPt,
                              String fontFamily, double fontSizePt,
                              Map<String, Object> borderSides) {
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
                color(style.get("borderColor"),
                        ReportFlowLayout.DEFAULT_BORDER_COLOR),
                // The panel stamps the default slate into some
                // definitions; that is not an authored frame
                // (canvas cannot distinguish it either, and
                // canvas/print must agree on the band pens).
                style.get("borderColor") instanceof String bc
                        && !bc.equalsIgnoreCase(
                                ReportFlowLayout
                                        .DEFAULT_BORDER_COLOR),
                number(style.get("borderWidthPt"), 0.5),
                color(style.get("headerBackgroundColor"),
                        ReportFlowLayout.DEFAULT_HEADER_BACKGROUND),
                color(style.get("headerColor"),
                        ReportFlowLayout.DEFAULT_HEADER_COLOR),
                !Boolean.FALSE.equals(style.get("headerBold")),
                Boolean.TRUE.equals(style.get("headerItalic")),
                Boolean.TRUE.equals(style.get("zebra")),
                color(style.get("oddRowColor"), "#ffffff"),
                color(style.get("evenRowColor"), "#f6f9fb"),
                color(style.get("footerBackgroundColor"),
                        ReportFlowLayout.DEFAULT_FOOTER_BACKGROUND),
                color(style.get("groupBackgroundColor"),
                        str(style.get("footerBackgroundColor")) == null
                                ? ReportFlowLayout.DEFAULT_FOOTER_BACKGROUND
                                : str(style.get("footerBackgroundColor"))),
                !Boolean.FALSE.equals(style.get("footerBold")),
                number(style.get("footerSpacingMm"), 0),
                paddingPt(style.get("cellPaddingPt"), 4, 12),
                paddingPt(style.get("cellPaddingVerticalPt"), 2, 8),
                ReportFonts.resolve(str(style.get("fontFamily"))),
                style.get("fontSizePt") instanceof Number size
                        && Double.isFinite(size.doubleValue())
                        ? Math.max(6, Math.min(24, size.doubleValue()))
                        : ReportFlowLayout.DEFAULT_TABLE_FONT_PT,
                map(style.get("borderSides")));
    }

    private static Color color(Object raw, String fallback) {
        String hex = raw instanceof String value
                && value.matches("#[0-9A-Fa-f]{6}") ? value : fallback;
        return Color.decode(hex);
    }

    private static int paddingPt(Object raw, int fallback, int max) {
        if (raw == null) {
            return fallback;
        }
        if (!(raw instanceof Number n)
                || !Double.isFinite(n.doubleValue())
                || n.doubleValue() < 0 || n.doubleValue() > max) {
            throw new IllegalArgumentException(
                    "REPORT_TABLE_CELL_PADDING: " + raw);
        }
        return (int) Math.round(n.doubleValue());
    }

    private static float number(Object raw, double fallback) {
        return raw instanceof Number value
                && Double.isFinite(value.doubleValue())
                ? value.floatValue() : (float) fallback;
    }


    /** Row height for a table role: authored element height, raised
     *  to the row def minHeightMm when declared. The 18pt cap only
     *  bounds the legacy default, never an explicit min height. */
    private int rowHeightPt(Map<String, Object> tableElement,
                            String role) {
        return ReportFlowLayout.tableRowHeightPt(tableElement, role);
    }

    private SplitTypeEnum rowSplitType(Map<String, Object> tableElement,
                                       String role) {
        Map<String, Object> row = ReportTableLayout.rowDef(
                map(tableElement.get("table")), role);
        // Report Gate RG-ROW-001: rows never break across pages;
        // legacy splitPolicy=ALLOW is normalized to PREVENT.
        return SplitTypeEnum.PREVENT;
    }

    private int rowCount(Map<String, Object> tableElement, String role,
                         String prop, int fallback) {
        Object raw = ReportTableLayout.rowDef(
                map(tableElement.get("table")), role).get(prop);
        return raw instanceof Number n
                ? Math.max(0, Math.min(10, n.intValue())) : fallback;
    }

    private enum CellRole { HEADER, DETAIL, FOOTER, GROUP_FOOTER }

    private void applyTableCell(
            JRDesignTextElement cell,
            TableStyle style, CellRole role, boolean first, boolean last) {
        applyTableCell(cell, style, role, first, last, null);
    }

    private void applyTableCell(
            JRDesignTextElement cell,
            TableStyle style, CellRole role, boolean first, boolean last,
            String verticalAlign) {
        applyTableCell(cell, style, role, first, last, verticalAlign,
                null);
    }

    private void applyTableCell(
            JRDesignTextElement cell,
            TableStyle style, CellRole role, boolean first, boolean last,
            String verticalAlign, Map<String, Object> column) {
        applyTableCell(cell, style, role, first, last, verticalAlign,
                column, true);
    }

    private void applyTableCell(
            JRDesignTextElement cell,
            TableStyle style, CellRole role, boolean first, boolean last,
            String verticalAlign, Map<String, Object> column,
            boolean defaultFont) {
        Map<String, Object> cellDef = ReportTableLayout.cellDef(column,
                switch (role) {
                    case HEADER -> "headerCell";
                    case FOOTER, GROUP_FOOTER -> "footerCell";
                    case DETAIL -> "cell";
                });
        if (cellDef.isEmpty() && role != CellRole.DETAIL) {
            cellDef = ReportTableLayout.cellDef(column, "cell");
        }
        int padH = cellDef.get("paddingPt") instanceof Number n
                ? paddingPt(n, style.cellPaddingPt(), 12)
                : style.cellPaddingPt();
        int padV = cellDef.get("paddingVerticalPt") instanceof Number n
                ? paddingPt(n, style.cellPaddingVerticalPt(), 8)
                : style.cellPaddingVerticalPt();
        // Dark header band at default density: +1pt top/bottom,
        // matching ReportFlowLayout.headerPadV row height so the
        // text stays centred in the taller band. Per-column
        // authored padding is respected.
        if (role == CellRole.HEADER
                && cellDef.get("paddingVerticalPt") == null
                && padV == 2) {
            Color band = cellDef.get("backgroundColor") != null
                    ? color(cellDef.get("backgroundColor"), "#ffffff")
                    : style.headerBackground();
            if (relativeLuminance(band) < 0.35) {
                padV = padV + 1;
            }
        }
        cell.getLineBox().setLeftPadding(padH);
        cell.getLineBox().setRightPadding(padH);
        cell.getLineBox().setTopPadding(padV);
        cell.getLineBox().setBottomPadding(padV);
        cell.setVerticalTextAlign(verticalAlign(verticalAlign));
        if (role == CellRole.DETAIL) {
            // Border/background of every cell in a row stretches to
            // the tallest (wrapped) cell: no half-height grid boxes
            // beside a multiline name.
            cell.setStretchType(StretchTypeEnum.CONTAINER_HEIGHT);
        } else if (role == CellRole.HEADER) {
            // Header height is solved as one row (group-span rows
            // plus tallest leaf row). No element may stretch into
            // the next header row or shrink below the shared row.
            cell.setStretchType(StretchTypeEnum.NO_STRETCH);
        } else if (role == CellRole.FOOTER || role == CellRole.GROUP_FOOTER) {
            // A footer row can share its band with a free note row
            // below it (group footer): container-height stretch
            // would grow the footer cells over the note and push
            // the note out of the band. Footer height is already
            // solved from label wrap, so it never stretches.
            cell.setStretchType(StretchTypeEnum.NO_STRETCH);
        }
        String preset = str(cellDef.get("borderPreset")) == null
                ? style.borderPreset() : str(cellDef.get("borderPreset"));
        // F-minor C2: HORIZONTAL printed a line only every ~5
        // detail rows: the bottom pen of a row is painted over
        // by the next row's opaque (zebra) background wherever
        // fractional row heights accumulate. The top pen is
        // drawn after the cell's own background, so every row
        // owning its top edge keeps the full horizontal grid.
        boolean top = switch (preset) {
            case "GRID", "HORIZONTAL" -> true;
            case "OUTER" -> role == CellRole.HEADER
                    || role == CellRole.FOOTER
                    || role == CellRole.GROUP_FOOTER;
            default -> false;
        };
        boolean bottom = switch (preset) {
            case "GRID", "HORIZONTAL" -> true;
            case "OUTER" -> role != CellRole.DETAIL;
            default -> false;
        };
        // Same paint-over on the vertical axis: each GRID cell
        // owns its left edge, the last cell also the right edge.
        boolean left = "GRID".equals(preset)
                || ("OUTER".equals(preset) && first);
        boolean right = "GRID".equals(preset)
                || ("OUTER".equals(preset) && last);
        // C7 border từng cạnh: explicit side toggles override the
        // preset on the outer edge only; inner grid stays preset.
        Map<String, Object> sides = style.borderSides() == null
                ? Map.of() : style.borderSides();
        if (role == CellRole.HEADER
                && sides.get("top") instanceof Boolean b) top = b;
        if ((role == CellRole.FOOTER || role == CellRole.GROUP_FOOTER)
                && sides.get("bottom") instanceof Boolean b) bottom = b;
        if (first && sides.get("left") instanceof Boolean b) left = b;
        if (last && sides.get("right") instanceof Boolean b) right = b;
        // Per-edge override (F C7): authored edge wins over
        // the preset, absent edges follow the preset.
        Map<String, Object> edges = map(cellDef.get("borderEdges"));
        if (edges != null) {
            if (edges.get("top") instanceof Boolean b) top = b;
            if (edges.get("bottom") instanceof Boolean b) {
                bottom = b;
            }
            if (edges.get("left") instanceof Boolean b) left = b;
            if (edges.get("right") instanceof Boolean b) {
                right = b;
            }
        }
        // F-close C3: a dark/saturated header band framed top
        // and bottom by the default slate grid line reads as a
        // muddy frame (and full-page OCR segmentation drops
        // the white-on-colour header row entirely; measured
        // psm3 0/6 -> 5/6, psm6 broken -> 6/6 when the two
        // horizontal pens take the band colour). Coloured
        // header bands in reference designers carry no dark
        // horizontal frame. Only the default border colour is
        // recoloured: an authored borderColor (cell or table),
        // authored borderEdges, or an explicit borderSides
        // top/bottom keep the author's frame exactly. Geometry,
        // band colour and font are untouched.
        Color headerBandPen = null;
        boolean darkHeaderBand = false;
        if ((role == CellRole.HEADER || role == CellRole.DETAIL)
                && cellDef.get("borderColor") == null
                && !style.borderColorAuthored()
                && cellDef.get("borderEdges") == null) {
            // Detail cells look at their column's headerCell:
            // the first detail row's top pen coincides with
            // the header band's bottom edge.
            Map<String, Object> headerCell = column == null
                    ? Map.of()
                    : ReportTableLayout.cellDef(column,
                            "headerCell");
            Object bandRaw = role == CellRole.HEADER
                    ? cellDef.get("backgroundColor")
                    : headerCell.get("backgroundColor");
            Color band = bandRaw != null
                    ? color(bandRaw, "#ffffff")
                    : style.headerBackground();
            if (relativeLuminance(band) < 0.35) {
                darkHeaderBand = true;
                headerBandPen = band;
            }
        }
        // The detail top pen would paint the default slate
        // line back over the band-coloured header bottom edge
        // (measured: header pens alone left OCR segmentation
        // dropping the header row). Border-collapse instead:
        // detail rows own their bottom edge, the header owns
        // the shared edge. Horizontal grid between detail
        // rows stays the bottom pen of the row above.
        if (role == CellRole.DETAIL && darkHeaderBand) {
            top = false;
        }
        Map<String, Object> sidesForPen = style.borderSides() == null
                ? Map.of() : style.borderSides();
        // The band-coloured horizontal pens are drawn wider
        // (1.5pt): at the default 0.5pt the slate vertical
        // pens' endpoints still tick through the band's top
        // and bottom edge rows and OCR segmentation breaks
        // the header row (measured: covering those edge rows
        // with band colour reads 6/6 at 200/300dpi, pens at
        // 0.5pt alone read 3/6). The wider pen is centred on
        // the edge, so geometry is unchanged.
        pen(cell.getLineBox().getTopPen(), style, top, cellDef,
                role != CellRole.HEADER
                        || sidesForPen.get("top")
                                instanceof Boolean
                        ? null : headerBandPen,
                headerBandPen != null
                        && role == CellRole.HEADER
                        && !(sidesForPen.get("top")
                                instanceof Boolean)
                        ? 1.5f : null);
        pen(cell.getLineBox().getBottomPen(), style, bottom, cellDef,
                role != CellRole.HEADER
                        || sidesForPen.get("bottom")
                                instanceof Boolean
                        ? null : headerBandPen,
                headerBandPen != null
                        && role == CellRole.HEADER
                        && !(sidesForPen.get("bottom")
                                instanceof Boolean)
                        ? 1.5f : null);
        // Vertical header pens also take the band colour: drawn
        // after the horizontal pens, their slate endpoints tick
        // through the band's edge rows and break OCR header
        // segmentation even under a wider band pen (measured).
        // A dark band prints as a solid band; detail grid
        // verticals below stay slate. Authored borderSides
        // left/right keep the author's frame.
        pen(cell.getLineBox().getLeftPen(), style, left, cellDef,
                role != CellRole.HEADER
                        || sidesForPen.get("left")
                                instanceof Boolean
                        ? null : headerBandPen);
        pen(cell.getLineBox().getRightPen(), style, right, cellDef,
                role != CellRole.HEADER
                        || sidesForPen.get("right")
                                instanceof Boolean
                        ? null : headerBandPen);
        if (role == CellRole.HEADER) {
            cell.setMode(ModeEnum.OPAQUE);
            cell.setBackcolor(style.headerBackground());
            cell.setForecolor(style.headerColor());
            cell.setBold(style.headerBold());
            cell.setItalic(style.headerItalic());
        } else if (role == CellRole.FOOTER
                || role == CellRole.GROUP_FOOTER) {
            cell.setMode(ModeEnum.OPAQUE);
            cell.setBackcolor(role == CellRole.GROUP_FOOTER
                    ? style.groupBackground()
                    : style.footerBackground());
            cell.setBold(style.footerBold());
        }
        if (cellDef.get("backgroundColor") != null) {
            cell.setMode(ModeEnum.OPAQUE);
            cell.setBackcolor(color(cellDef.get("backgroundColor"),
                    "#ffffff"));
        }
        if (cellDef.get("color") != null) {
            cell.setForecolor(color(cellDef.get("color"), "#1f2937"));
        }
        if (cellDef.get("fontSizePt") instanceof Number size) {
            cell.setFontSize((float) Math.max(6,
                    Math.min(24, size.doubleValue())));
        } else if (defaultFont) {
            // Table cells are invoice-density by default; the 10pt
            // base style made designer/example definitions print
            // tall rows the hand-tuned fixture never showed.
            cell.setFontSize((float) style.fontSizePt());
        }
        if (cellDef.get("bold") instanceof Boolean bold) {
            cell.setBold(bold);
        }
        if (cellDef.get("italic") instanceof Boolean italic) {
            cell.setItalic(italic);
        }
        if (cellDef.get("lineSpacing") instanceof Number spacing) {
            cell.getParagraph().setLineSpacing(
                    net.sf.jasperreports.engine.type
                            .LineSpacingEnum.PROPORTIONAL);
            cell.getParagraph().setLineSpacingSize(
                    (float) Math.max(0.8,
                            Math.min(3, spacing.doubleValue())));
        }
        cell.setFontName(ReportFonts.resolve(
                str(cellDef.get("fontFamily")), style.fontFamily()));
    }

    private VerticalTextAlignEnum verticalAlign(String align) {
        return switch (align == null ? "MIDDLE" : align) {
            case "TOP" -> VerticalTextAlignEnum.TOP;
            case "BOTTOM" -> VerticalTextAlignEnum.BOTTOM;
            default -> VerticalTextAlignEnum.MIDDLE;
        };
    }

    private void pen(net.sf.jasperreports.engine.base.JRBoxPen pen,
                     TableStyle style, boolean visible) {
        pen(pen, style, visible, Map.of());
    }

    private void pen(net.sf.jasperreports.engine.base.JRBoxPen pen,
                     TableStyle style, boolean visible,
                     Map<String, Object> cellDef) {
        pen(pen, style, visible, cellDef, null);
    }

    private void pen(net.sf.jasperreports.engine.base.JRBoxPen pen,
                     TableStyle style, boolean visible,
                     Map<String, Object> cellDef, Color override) {
        pen(pen, style, visible, cellDef, override, null);
    }

    private void pen(net.sf.jasperreports.engine.base.JRBoxPen pen,
                     TableStyle style, boolean visible,
                     Map<String, Object> cellDef, Color override,
                     Float minWidthPt) {
        float width = cellDef.get("borderWidthPt") instanceof Number n
                ? (float) Math.max(0, Math.min(3, n.doubleValue()))
                : style.borderWidthPt();
        if (minWidthPt != null) {
            width = Math.max(width, minWidthPt);
        }
        pen.setLineWidth(visible ? width : 0f);
        pen.setLineStyle(style.borderStyle());
        pen.setLineColor(override != null ? override
                : cellDef.get("borderColor") == null
                ? style.borderColor()
                : color(cellDef.get("borderColor"), "#cbd5e1"));
    }

    /** WCAG relative luminance, for the dark header band test. */
    private static double relativeLuminance(Color colour) {
        java.util.function.DoubleUnaryOperator linear = channel -> {
            double c = channel / 255.0;
            return c <= 0.03928 ? c / 12.92
                    : Math.pow((c + 0.055) / 1.055, 2.4);
        };
        return 0.2126 * linear.applyAsDouble(colour.getRed())
                + 0.7152 * linear.applyAsDouble(colour.getGreen())
                + 0.0722 * linear.applyAsDouble(colour.getBlue());
    }

    /**
     * PARITY28-B conditional style: one JR conditional style per
     * column/element, condition compiled from the allowlist AST
     * (never raw expression text). Returns the style name to
     * reference, or null when no conditional style is authored.
     * Masked holders never reach here (taint gate prints ***).
     */
    /** A "[Red]" negative format section synthesises
     *  expr < 0 -> red, because the Jasper pattern colour alone
     *  does not reach the print forecolor (F-minor C S5 seeded:
     *  (380.000) stayed black). It composes with an authored
     *  conditional instead of being shadowed by it: the C6
     *  money column carries both (>50tr preset + negative red)
     *  and the designer export printed the negative black. */
    private Map<String, Object> negativeRedConditional(
            Map<String, Object> holder) {
        String format = str(holder.get("format"));
        Map<String, Object> expr = map(holder.get("expression"));
        if (format == null || !format.contains("[Red]")
                || expr == null) {
            return null;
        }
        return Map.of(
                "expression", Map.of("kind", "BINARY",
                        "operator", "LT",
                        "args", List.of(expr,
                                Map.of("kind", "LITERAL",
                                        "value", 0))),
                "style", Map.of("color", "#FF0000"));
    }

    private Map<String, Object> effectiveConditional(
            Map<String, Object> holder) {
        Map<String, Object> conditional =
                ReportTableSemantics.conditionalOf(holder);
        return conditional != null ? conditional
                : negativeRedConditional(holder);
    }

    private void applyConditionalStyle(JRDesignTextField styled,
            Map<String, Object> styleDef) {
        if (styleDef.get("backgroundColor") != null) {
            styled.setMode(ModeEnum.OPAQUE);
            styled.setBackcolor(color(
                    styleDef.get("backgroundColor"), "#ffffff"));
        }
        if (styleDef.get("color") != null) {
            styled.setForecolor(color(styleDef.get("color"),
                    "#1f2937"));
        }
        if (styleDef.get("bold") instanceof Boolean bold) {
            styled.setBold(bold);
        }
        if (styleDef.get("italic") instanceof Boolean italic) {
            styled.setItalic(italic);
        }
        if (styleDef.get("fontSizePt") instanceof Number size) {
            styled.setFontSize((float) Math.max(6,
                    Math.min(24, size.doubleValue())));
        }
    }

    private String conditionalStyleName(Ctx ctx, String ownerKey,
            Map<String, Object> holder) {
        Map<String, Object> authored =
                ReportTableSemantics.conditionalOf(holder);
        Map<String, Object> negative =
                negativeRedConditional(holder);
        if (authored == null && negative == null) {
            return null;
        }
        // Negative red first: Jasper applies the first matching
        // conditional style, so a negative value stays red even
        // when the authored condition also matches.
        java.util.List<Map<String, Object>> conditionals =
                new java.util.ArrayList<>();
        if (negative != null) {
            conditionals.add(negative);
        }
        if (authored != null) {
            conditionals.add(authored);
        }
        String name = "__cond_"
                + String.valueOf(ownerKey)
                        .replaceAll("[^A-Za-z0-9_]", "_");
        if (ctx.design().getStylesMap().containsKey(name)) {
            return name;
        }
        try {
            JRDesignStyle jr = new JRDesignStyle();
            jr.setName(name);
            jr.setParentStyleNameReference("base");
            for (Map<String, Object> conditional : conditionals) {
                Map<String, Object> styleDef =
                        map(conditional.get("style"));
                JRDesignConditionalStyle cond =
                        new JRDesignConditionalStyle();
                cond.setConditionExpression(expression(
                        "java.lang.Boolean.TRUE.equals("
                                + expressions.compile(
                                        map(conditional
                                                .get("expression")))
                                + ")"));
                if (styleDef.get("backgroundColor") != null) {
                    cond.setMode(ModeEnum.OPAQUE);
                    cond.setBackcolor(color(
                            styleDef.get("backgroundColor"),
                            "#ffffff"));
                }
                if (styleDef.get("color") != null) {
                    cond.setForecolor(color(styleDef.get("color"),
                            "#1f2937"));
                }
                if (styleDef.get("bold") instanceof Boolean bold) {
                    cond.setBold(bold);
                }
                if (styleDef.get("fontSizePt") instanceof Number size) {
                    cond.setFontSize((float) Math.max(6,
                            Math.min(24, size.doubleValue())));
                }
                jr.addConditionalStyle(cond);
            }
            ctx.design().addStyle(jr);
        } catch (JRException e) {
            throw new IllegalStateException(
                    "Không tạo được kiểu điều kiện", e);
        }
        return name;
    }

    /** Authored section heading of a table, or null. Blank
     *  text is no heading (validator rejects it on save; the
     *  compiler stays total for draft definitions). */
    private Map<String, Object> sectionHeadingOf(
            Map<String, Object> tableElement) {
        Map<String, Object> heading = map(map(
                tableElement.get("table")).get("sectionHeading"));
        String text = str(heading.get("text"));
        return text == null || text.isBlank() ? null : heading;
    }

    /** Authored summary-row style (first detail row), or null. */
    private Map<String, Object> summaryRowOf(
            Map<String, Object> tableElement) {
        Map<String, Object> summary = map(map(
                tableElement.get("table")).get("summaryRow"));
        return summary.isEmpty() ? null : summary;
    }

    private double headingMm(Map<String, Object> heading,
            String prop, double fallback) {
        return heading.get(prop) instanceof Number value
                ? Math.max(0, Math.min(40, value.doubleValue()))
                : fallback;
    }

    /** Total flow height of a section heading: spacing above,
     *  the heading line, spacing below. */
    private int sectionHeadingHeightPt(
            Map<String, Object> heading) {
        return pt(headingMm(heading, "spacingBeforeMm", 4)
                + Math.max(3, headingMm(heading, "heightMm", 6))
                + headingMm(heading, "spacingAfterMm", 2));
    }

    /** Heading text field at flow offset {@code y} (the spacing
     *  above is inside the returned field's y). Width follows
     *  the authored table element. */
    private JRDesignTextField sectionHeadingField(
            Map<String, Object> tableElement, int y) {
        Map<String, Object> heading =
                sectionHeadingOf(tableElement);
        int x = pt(lengthMm(map(tableElement.get("x"))));
        int width = Math.max(1,
                pt(lengthMm(map(tableElement.get("width")))));
        JRDesignTextField field = textField(
                literal(str(heading.get("text"))), x,
                y + pt(headingMm(heading, "spacingBeforeMm", 4)),
                width,
                pt(Math.max(3, headingMm(heading, "heightMm", 6))),
                "base", null, str(heading.get("align")), null);
        field.setKey("section-heading:"
                + str(tableElement.get("key")));
        field.setBold(!Boolean.FALSE.equals(heading.get("bold")));
        field.setItalic(Boolean.TRUE.equals(heading.get("italic")));
        field.setFontSize((float) Math.max(6, Math.min(24,
                number(heading.get("fontSizePt"), 11))));
        field.setVerticalTextAlign(VerticalTextAlignEnum.MIDDLE);
        if (heading.get("color") != null) {
            field.setForecolor(color(heading.get("color"),
                    "#1f2937"));
        }
        if (heading.get("backgroundColor") != null) {
            field.setMode(ModeEnum.OPAQUE);
            field.setBackcolor(color(
                    heading.get("backgroundColor"), "#ffffff"));
        }
        return field;
    }

    /** Band holding only the section heading (FLATTEN title /
     *  synthetic group header placement). */
    private JRDesignBand sectionHeadingBand(
            Map<String, Object> tableElement) {
        JRDesignBand band = new JRDesignBand();
        band.setSplitType(SplitTypeEnum.PREVENT);
        band.setHeight(sectionHeadingHeightPt(
                sectionHeadingOf(tableElement)));
        band.addElement(sectionHeadingField(tableElement, 0));
        return band;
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
                    "$F{__zebraIndex} != null"
                            + " && $F{__zebraIndex} % 2 == 1"));
            jr.addConditionalStyle(even);
            ctx.design().addStyle(jr);
        } catch (JRException e) {
            throw new IllegalStateException(
                    "Không tạo được kiểu dòng chẵn lẻ", e);
        }
        return name;
    }

    /** F-minor C3: header-cell props shared by every column.
     * The STT row-number header is not a column, so styling
     * every column header left STT white; a unanimous column
     * header style is the table header style and STT takes
     * it. Mixed headers keep the table-level style. */
    private Map<String, Object> commonHeaderColumn(
            Map<String, Object> tableElement) {
        List<Map<String, Object>> columns = list(map(
                tableElement.get("table")).get("columns")).stream()
                .filter(c -> !Boolean.FALSE.equals(c.get("visible")))
                .toList();
        if (columns.isEmpty()) {
            return null;
        }
        Map<String, Object> header = new java.util.LinkedHashMap<>();
        for (String key : List.of("backgroundColor", "color",
                "bold", "italic", "fontSizePt")) {
            Object first = map(columns.get(0).get("headerCell"))
                    .get(key);
            if (first != null && columns.stream().allMatch(c ->
                    first.equals(map(c.get("headerCell"))
                            .get(key)))) {
                header.put(key, first);
            }
        }
        return header.isEmpty() ? null
                : Map.of("headerCell", header);
    }

    private boolean rowNumberEnabled(Map<String, Object> tableElement) {
        return Boolean.TRUE.equals(map(map(tableElement.get("table"))
                .get("rowNumber")).get("enabled"));
    }

    private double rowNumberWidthMm(Map<String, Object> tableElement) {
        return ReportTableLayout.rowNumberMm(
                map(tableElement.get("table")));
    }

    /** Cumulative pt geometry: each cell edge is rounded once from
     *  the solved mm edge, so adjacent cells share an edge exactly
     *  (no 1pt gaps/overlaps from rounding x and width separately)
     *  and header/detail/footer land on identical edges. */
    private record CellGeom(int x, int width) {
    }

    private CellGeom geom(int originX, int sttWidth, double xMm,
                          double widthMm) {
        int x = originX + sttWidth + pt(xMm);
        int end = originX + sttWidth + pt(xMm + widthMm);
        return new CellGeom(x, Math.max(1, end - x));
    }

    private String rowNumberExpression(Ctx ctx,
                                       Map<String, Object> tableElement) {
        Map<String, Object> rowNumber = map(map(tableElement.get("table"))
                .get("rowNumber"));
        // GROUP scope restarts at the innermost group (the group
        // each row most specifically belongs to, matching the
        // wizard's group-total default); first-group reset kept
        // counting across inner groups (QA pagination).
        String group = lastGroupKey(ctx);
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

    /** Longest single-line text (chars, incl. the ellipsis marker)
     *  whose measured width fits the cell: average-glyph maths
     *  over-truncated narrow text and under-truncated wide text. */
    private int ellipsisMaxChars(double availableMm) {
        double available = Math.max(1, availableMm);
        String probe = "abcdefghijklmnopqrstuvwxyz"
                + "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        double avgMm = ReportColumnLayout.textWidthMm(probe, false)
                / probe.length();
        int chars = Math.max(2, (int) Math.floor(available / avgMm));
        while (chars > 2 && ReportColumnLayout.textWidthMm(
                "m".repeat(chars - 1) + "…", false) > available) {
            chars--;
        }
        return chars;
    }

    /** Static header label shortened to the measured cell width
     *  with an ellipsis marker (headerWrapMode ELLIPSIS): the
     *  solver keeps the row one line, so the marker must be in
     *  the printed text itself for PDF/XLSX/DOCX alike. */
    private String ellipsizeLabel(String label, double widthMm,
                                  double paddingMm) {
        if (label == null) {
            return "";
        }
        double available = Math.max(1, widthMm - paddingMm);
        if (ReportColumnLayout.textWidthMm(label, true) <= available) {
            return label;
        }
        String cut = label;
        while (cut.length() > 1 && ReportColumnLayout.textWidthMm(
                cut + "…", true) > available) {
            cut = cut.substring(0, cut.length() - 1);
        }
        return cut.stripTrailing() + "…";
    }

    /** Text adjust for a table cell from its wrap contract.
     *  Formatted values (number/date) always scale the font: they
     *  never wrap mid-number and never clip a digit, whatever the
     *  legacy allowWrap flag says. Plain text wraps and stretches
     *  the row, or clips/ellipsises to one line when declared. */
    private void applyWrapMode(JRDesignTextField field,
                               Map<String, Object> column) {
        // PARITY28-B tokenPolicy wins over wrapMode for the
        // single-long-token contract: SCALE_FONT shrinks to fit
        // one line, BREAK_TOKEN/EXPAND_COLUMN stretch and wrap
        // (never cut, never ellipsis a token silently).
        String tokenPolicy = str(column.get("tokenPolicy"));
        if (ReportTableSemantics.TOKEN_SCALE.equals(tokenPolicy)) {
            field.setTextAdjust(net.sf.jasperreports.engine.type
                    .TextAdjustEnum.SCALE_FONT);
            return;
        }
        if (ReportTableSemantics.TOKEN_BREAK.equals(tokenPolicy)
                || ReportTableSemantics.TOKEN_EXPAND
                        .equals(tokenPolicy)) {
            field.setTextAdjust(net.sf.jasperreports.engine.type
                    .TextAdjustEnum.STRETCH_HEIGHT);
            return;
        }
        String mode = ReportTableLayout.wrapMode(column);
        if (mode == null) {
            throw new IllegalArgumentException(
                    "REPORT_TABLE_WRAP_MODE: " + column.get("wrapMode"));
        }
        boolean formatted = str(column.get("format")) != null;
        switch (mode) {
            case "CLIP", "ELLIPSIS" -> field.setTextAdjust(formatted
                    ? net.sf.jasperreports.engine.type.TextAdjustEnum
                            .SCALE_FONT
                    : net.sf.jasperreports.engine.type.TextAdjustEnum
                            .CUT_TEXT);
            case "SCALE_FONT" -> field.setTextAdjust(
                    net.sf.jasperreports.engine.type.TextAdjustEnum
                            .SCALE_FONT);
            default -> field.setTextAdjust(formatted
                    ? net.sf.jasperreports.engine.type.TextAdjustEnum
                            .SCALE_FONT
                    : net.sf.jasperreports.engine.type.TextAdjustEnum
                            .STRETCH_HEIGHT);
        }
    }

    /** FLATTEN summary-first-row clone: the base field is
     *  restricted to rows after the first and the returned
     *  clone carries the summary style on the first row.
     *  Composes with an existing printWhen (merge anchor). */
    private JRDesignTextField summaryClone(
            JRDesignTextField field,
            Map<String, Object> summary) {
        String first = "$F{__zebraIndex} != null"
                + " && $F{__zebraIndex} == 0";
        String existing = field.getPrintWhenExpression() == null
                ? null : field.getPrintWhenExpression().getText();
        JRDesignTextField styled =
                (JRDesignTextField) field.clone();
        applyConditionalStyle(styled, summary);
        styled.setPrintWhenExpression(expression(existing == null
                ? first : "(" + existing + ") && (" + first + ")"));
        field.setPrintWhenExpression(expression(existing == null
                ? "!(" + first + ")"
                : "(" + existing + ") && !(" + first + ")"));
        return styled;
    }

    private void addTableColumns(Ctx ctx,
                                 java.util.function.Consumer<JRDesignElement> group,
                                 Map<String, Object> element) {
        Map<String, Object> nestedGroup = nestedGroupOf(ctx);
        if (nestedGroup != null) {
            addNestedDetailColumns(ctx, group, element,
                    nestedGroup);
            return;
        }
        ReportTableLayout.Parsed parsed = tableLayout(ctx, element);
        Map<String, Map<String, Object>> byKey = columnsByKey(parsed);
        TableStyle style = tableStyle(element);
        String detailStyle = detailStyleName(ctx, element, style);
        int originX = pt(lengthMm(map(element.get("x"))));
        int y = pt(lengthMm(map(element.get("y"))));
        int height = rowHeightPt(element, "detail");
        int sttWidth = pt(parsed.rowNumberMm());
        var leaves = parsed.result().leaves();
        if (sttWidth > 0) {
            JRDesignTextField stt = textField(
                    rowNumberExpression(ctx, element), originX, y,
                    sttWidth, height, detailStyle, "#,##0", "CENTER",
                    element);
            stt.setKey(ReportGroupMerge.DETAIL_KEY_PREFIX + "__stt");
            applyTableCell(stt, style, CellRole.DETAIL, true,
                    leaves.isEmpty(), null,
                    commonHeaderColumn(element));
            group.accept(stt);
            Map<String, Object> sttSummary =
                    summaryRowOf(element);
            if (sttSummary != null) {
                group.accept(summaryClone(stt, sttSummary));
            }
        }
        Map<String, String> mergeColumns = ReportGroupMerge
                .mergeColumnsByKey(ctx.definition());
        for (int i = 0; i < leaves.size(); i++) {
            ReportColumnLayout.Leaf leaf = leaves.get(i);
            Map<String, Object> column = byKey.get(leaf.key());
            // A dynamic leaf has no column node of its own (the
            // template node carries the dependency), so also honour
            // a directly masked field: the expanded cell must print
            // *** instead of leaking the masked value.
            boolean masked = ctx.tainted().contains("column:"
                    + str(element.get("key")) + "." + leaf.key())
                    || ctx.tainted().contains("field:" + leaf.key());
            String expressionText = masked ? "\"***\""
                    : compileExpr(map(column.get("expression")));
            if (!masked && ReportTableSemantics.TOKEN_BREAK.equals(
                    str(column.get("tokenPolicy")))) {
                int chars = Math.max(4,
                        (int) (leaf.widthMm() / 1.9));
                expressionText = DOMAIN + "ReportMath.breakToken("
                        + expressionText + ", " + chars + ")";
            }
            if (!masked && "ELLIPSIS".equals(
                    ReportTableLayout.wrapMode(column))
                    && str(column.get("format")) == null) {
                int maxChars = ellipsisMaxChars(
                        leaf.widthMm() - ReportTableLayout.cellPaddingMm(
                                column, parsed.cellPaddingMm()));
                expressionText = DOMAIN + "ReportMath.ellipsis("
                        + expressionText + ", " + maxChars + ")";
            }
            CellGeom cell = geom(originX, sttWidth, leaf.xMm(),
                    leaf.widthMm());
            if (!masked && "IMAGE".equals(
                    str(column.get("contentType")))) {
                JRDesignImage image = imageCellElement(ctx, element,
                        column, style, cell.x(), y, cell.width(),
                        height, detailStyle,
                        i == 0 && sttWidth == 0,
                        i == leaves.size() - 1);
                image.setKey(ReportGroupMerge.DETAIL_KEY_PREFIX
                        + leaf.key());
                group.accept(image);
                Map<String, Object> imageSummary =
                        summaryRowOf(element);
                if (imageSummary != null
                        && imageSummary.get("backgroundColor")
                                != null) {
                    String first = "$F{__zebraIndex} != null"
                            + " && $F{__zebraIndex} == 0";
                    JRDesignImage styled =
                            (JRDesignImage) image.clone();
                    styled.setMode(ModeEnum.OPAQUE);
                    styled.setBackcolor(color(
                            imageSummary.get("backgroundColor"),
                            "#ffffff"));
                    styled.setPrintWhenExpression(
                            expression(first));
                    image.setPrintWhenExpression(
                            expression("!(" + first + ")"));
                    group.accept(styled);
                }
                continue;
            }
            JRDesignTextField field = textField(expressionText, cell.x(),
                    y, cell.width(), height, detailStyle,
                    masked ? null : str(column.get("format")),
                    str(column.get("align")), element);
            applyWrapMode(field, column);
            if (!masked) {
                applyEvaluationTime(ctx, field,
                        map(column.get("expression")));
            }
            applyTableCell(field, style, CellRole.DETAIL,
                    i == 0 && sttWidth == 0, i == leaves.size() - 1,
                    str(column.get("verticalAlign")), column);
            if (!masked) {
                String condStyle = conditionalStyleName(ctx,
                        str(element.get("key")) + "_" + leaf.key(),
                        column);
                if (condStyle != null) {
                    field.setStyleNameReference(condStyle);
                    field.setBackcolor(null);
                    field.setMode(null);
                }
            }
            String mergeGroup = mergeColumns.get(leaf.key());
            int mergeLevel = -1;
            if (mergeGroup != null) {
                List<Map<String, Object>> groupDefs =
                        list(ctx.definition().get("groups"));
                for (int gi = 0; gi < groupDefs.size(); gi++) {
                    if (mergeGroup.equals(
                            str(groupDefs.get(gi).get("key")))) {
                        mergeLevel = gi;
                    }
                }
            }
            if (mergeGroup != null && !masked) {
                // A null/blank group value is a real group, not a
                // rendering hole: print an explicit placeholder so
                // the first merged cell never looks like lost data.
                String empty = emptyGroupLabel(ctx.definition());
                field.setExpression(expression(
                        "(" + expressionText + " == null || String"
                                + ".valueOf(" + expressionText
                                + ").isBlank() ? "
                                + literal(empty) + " : String.valueOf("
                                + expressionText + "))"));
                field.setPattern(null);
            }
            if (mergeGroup != null) {
                // MERGE_ROWS anchor: value prints on the first
                // detail row of each segment (one innermost run)
                // null/blank rows coalesce into one placeholder anchor (S7),
                // no top/bottom pen inside the span; the print
                // post-process stretches it over the segment
                // rows, suffixes continuations and closes the
                // boundary border. printRepeatedValues alone
                // would suppress the same Tên hàng under the
                // next customer and every blank placeholder.
                field.setKey(ReportGroupMerge.MERGE_KEY_PREFIX
                        + leaf.key() + ":" + mergeGroup + ":"
                        + mergeLevel);
                field.setPrintRepeatedValues(true);
                if (mergeSegmentVariable != null) {
                    field.setPrintWhenExpression(expression(
                            "$V{" + mergeSegmentVariable + "} == null"
                            + " || $V{" + mergeSegmentVariable
                            + "}.intValue() <= 1"));
                } else {
                    field.setPrintRepeatedValues(false);
                }
                field.getLineBox().getTopPen().setLineWidth(0f);
                field.getLineBox().getBottomPen().setLineWidth(0f);
            } else {
                field.setKey(ReportGroupMerge.DETAIL_KEY_PREFIX
                        + leaf.key());
            }
            group.accept(field);
            Map<String, Object> summary = masked ? null
                    : summaryRowOf(element);
            if (summary != null) {
                group.accept(summaryClone(field, summary));
            }
        }
    }

    /** NESTED_SUMMARY lowering (FLATTEN only): summary header
     *  (+ grand total row at TOP) once, then per group a summary
     *  row (group value + group aggregates) and an indented
     *  detail sub-table with its own header/columns. */
    private Map<String, Object> nestedGroupOf(Ctx ctx) {
        return ReportGroupMerge.nestedGroup(ctx.definition());
    }

    private Map<String, Map<String, Object>> nestedColumnsByKey(
            Map<String, Object> tableElement) {
        Map<String, Map<String, Object>> byKey =
                new LinkedHashMap<>();
        for (Map<String, Object> column : list(
                map(tableElement.get("table")).get("columns"))) {
            byKey.put(str(column.get("key")), column);
        }
        return byKey;
    }

    private JRDesignBand nestedSummaryHeaderBand(Ctx ctx,
            Map<String, Object> tableElement,
            Map<String, Object> group) {
        TableStyle style = tableStyle(tableElement);
        int height = rowHeightPt(tableElement, "header");
        int originX = pt(lengthMm(map(tableElement.get("x"))));
        JRDesignBand band = new JRDesignBand();
        band.setSplitType(SplitTypeEnum.PREVENT);
        boolean grandTop = "TOP".equals(
                ReportGroupMerge.nestedString(group,
                        "grandTotalPosition"));
        band.setHeight(height * (grandTop ? 2 : 1));
        double labelWidth = ReportGroupMerge.nestedNumber(group,
                "summaryLabelWidthMm", 40);
        String label = ReportGroupMerge.nestedString(group,
                "summaryLabel");
        if (label == null || label.isBlank()) {
            label = str(group.get("label"));
        }
        JRDesignTextField labelCell = stretchText(
                label == null ? "" : label, originX, 0,
                pt(labelWidth), height, "base", "LEFT", null,
                style.headerBold());
        labelCell.setKey("nsummary:__label");
        labelCell.setTextAdjust(
                net.sf.jasperreports.engine.type.TextAdjustEnum
                        .CUT_TEXT);
        applyTableCell(labelCell, style, CellRole.HEADER, true,
                false);
        band.addElement(labelCell);
        Map<String, Map<String, Object>> byKey =
                nestedColumnsByKey(tableElement);
        var summaryColumns = ReportGroupMerge.nestedColumns(
                group, "summaryColumns");
        double xMm = labelWidth;
        for (int i = 0; i < summaryColumns.size(); i++) {
            Map<String, Object> item = summaryColumns.get(i);
            Map<String, Object> column = byKey.get(
                    str(item.get("key")));
            double widthMm = item.get("widthMm") instanceof Number n
                    ? n.doubleValue() : 30;
            CellGeom cell = geom(originX, 0, xMm, widthMm);
            JRDesignTextField head = stretchText(
                    column == null ? ""
                            : str(column.get("label")) == null
                                    ? "" : str(column.get("label")),
                    cell.x(), 0, cell.width(), height, "base",
                    column == null
                            || str(column.get("headerAlign")) == null
                            ? "CENTER"
                            : str(column.get("headerAlign")),
                    null, style.headerBold());
            head.setKey("nsummary:" + str(item.get("key")));
            head.setTextAdjust(
                    net.sf.jasperreports.engine.type.TextAdjustEnum
                            .CUT_TEXT);
            applyTableCell(head, style, CellRole.HEADER, false,
                    i == summaryColumns.size() - 1, null, column);
            band.addElement(head);
            xMm += widthMm;
        }
        if (grandTop) {
            addNestedGrandRow(ctx, tableElement, group, band,
                    height, height);
        }
        return band;
    }

    private void addNestedGrandRow(Ctx ctx,
            Map<String, Object> tableElement,
            Map<String, Object> group, JRDesignBand band,
            int y, int height) {
        TableStyle style = tableStyle(tableElement);
        int originX = pt(lengthMm(map(tableElement.get("x"))));
        double labelWidth = ReportGroupMerge.nestedNumber(group,
                "summaryLabelWidthMm", 40);
        Map<String, Object> footerLabel = map(
                map(tableElement.get("table")).get("footerLabel"));
        String labelText = footerLabel == null ? null
                : str(footerLabel.get("text"));
        boolean top = "TOP".equals(ReportGroupMerge.nestedString(
                group, "grandTotalPosition"));
        if (labelText == null && !top) {
            labelText = defaultGrandTotalLabel(ctx.definition());
        }
        JRDesignTextField labelCell = stretchText(
                labelText == null ? "" : labelText, originX, y,
                pt(labelWidth), height, "base", "LEFT", null,
                style.footerBold());
        labelCell.setKey("ngrand:__label");
        labelCell.setTextAdjust(
                net.sf.jasperreports.engine.type.TextAdjustEnum
                        .CUT_TEXT);
        applyTableCell(labelCell, style, CellRole.FOOTER, true,
                false);
        band.addElement(labelCell);
        Map<String, Map<String, Object>> byKey =
                nestedColumnsByKey(tableElement);
        var summaryColumns = ReportGroupMerge.nestedColumns(
                group, "summaryColumns");
        double xMm = labelWidth;
        for (int i = 0; i < summaryColumns.size(); i++) {
            Map<String, Object> item = summaryColumns.get(i);
            Map<String, Object> column = byKey.get(
                    str(item.get("key")));
            double widthMm = item.get("widthMm") instanceof Number n
                    ? n.doubleValue() : 30;
            CellGeom cell = geom(originX, 0, xMm, widthMm);
            boolean masked = column != null
                    && ctx.tainted().contains("subtotal:"
                            + str(tableElement.get("key")) + "."
                            + str(item.get("key")));
            Map<String, Object> expr = column == null ? Map.of()
                    : map(column.get("footerExpression"));
            JRDesignTextField field = textField(
                    masked || expr.isEmpty() ? "\"***\"" : coalesceAggregate(
                            ctx, expr, compileExpr(expr,
                                    aggregate -> footerVariable(ctx,
                                            aggregate, null,
                                            ReportMath.patternScale(
                                                    str(column.get(
                                                            "format")))))),
                    cell.x(), y, cell.width(), height, "base",
                    masked || column == null ? null
                            : str(column.get("format")),
                    column == null ? "RIGHT"
                            : str(column.get("align")), null);
            if (top) {
                // Title band evaluates before any row: delay to
                // REPORT so the grand total is final.
                field.setEvaluationTime(EvaluationTimeEnum.REPORT);
            }
            field.setKey("ngrand:" + str(item.get("key")));
            applyTableCell(field, style, CellRole.FOOTER, false,
                    i == summaryColumns.size() - 1, null, column);
            band.addElement(field);
            xMm += widthMm;
        }
    }

    private JRDesignBand nestedGroupHeaderBand(Ctx ctx,
            Map<String, Object> tableElement,
            Map<String, Object> group) {
        TableStyle style = tableStyle(tableElement);
        int summaryHeight = rowHeightPt(tableElement, "groupHeader");
        int detailHeadHeight = rowHeightPt(tableElement, "header");
        int originX = pt(lengthMm(map(tableElement.get("x"))));
        JRDesignBand band = new JRDesignBand();
        band.setSplitType(SplitTypeEnum.PREVENT);
        band.setHeight(summaryHeight + detailHeadHeight);
        double labelWidth = ReportGroupMerge.nestedNumber(group,
                "summaryLabelWidthMm", 40);
        String field = str(group.get("field"));
        String valueExpr = "($F{" + field + "} == null"
                + " || String.valueOf($F{" + field
                + "}).isBlank() ? "
                + literal(emptyGroupLabel(ctx.definition()))
                + " : String.valueOf($F{" + field + "}))";
        JRDesignTextField valueCell = textField(valueExpr, originX,
                0, pt(labelWidth), summaryHeight, "base", null,
                "LEFT", null);
        valueCell.setKey("ngroup:__value");
        valueCell.setBold(true);
        valueCell.setTextAdjust(
                net.sf.jasperreports.engine.type.TextAdjustEnum
                        .CUT_TEXT);
        applyTableCell(valueCell, style, CellRole.GROUP_FOOTER,
                true, false);
        String groupValueColor = ReportGroupMerge.nestedString(
                group, "groupValueColor");
        if (groupValueColor != null) {
            valueCell.setForecolor(color(groupValueColor, "#000000"));
        }
        band.addElement(valueCell);
        Map<String, Map<String, Object>> byKey =
                nestedColumnsByKey(tableElement);
        var summaryColumns = ReportGroupMerge.nestedColumns(
                group, "summaryColumns");
        double xMm = labelWidth;
        for (int i = 0; i < summaryColumns.size(); i++) {
            Map<String, Object> item = summaryColumns.get(i);
            Map<String, Object> column = byKey.get(
                    str(item.get("key")));
            double widthMm = item.get("widthMm") instanceof Number n
                    ? n.doubleValue() : 30;
            CellGeom cell = geom(originX, 0, xMm, widthMm);
            boolean masked = column != null
                    && ctx.tainted().contains("groupsubtotal:"
                            + str(tableElement.get("key")) + "."
                            + str(item.get("key")));
            Map<String, Object> expr = column == null ? Map.of()
                    : map(column.get("groupFooterExpression"));
            JRDesignTextField fieldCell = textField(
                    masked || expr.isEmpty() ? "\"***\""
                            : coalesceAggregate(ctx, expr,
                                    compileExpr(expr,
                                            aggregate -> footerVariable(
                                                    ctx, aggregate,
                                                    str(group.get("key")),
                                                    ReportMath.patternScale(
                                                            str(column.get(
                                                                    "format")))))),
                    cell.x(), 0, cell.width(), summaryHeight, "base",
                    masked || column == null ? null
                            : str(column.get("format")),
                    column == null ? "RIGHT"
                            : str(column.get("align")), null);
            // Group header evaluates at the first row of the
            // group: delay to GROUP so the subtotal is final.
            fieldCell.setEvaluationTime(EvaluationTimeEnum.GROUP);
            fieldCell.setEvaluationGroup(str(group.get("key")));
            fieldCell.setKey("ngroup:" + str(item.get("key")));
            applyTableCell(fieldCell, style, CellRole.GROUP_FOOTER,
                    false, i == summaryColumns.size() - 1, null,
                    column);
            band.addElement(fieldCell);
            xMm += widthMm;
        }
        // Indented detail header row.
        double indent = ReportGroupMerge.nestedNumber(group,
                "detailIndentMm", 0);
        var detailColumns = ReportGroupMerge.nestedColumns(
                group, "detailColumns");
        double dxMm = indent;
        for (int i = 0; i < detailColumns.size(); i++) {
            Map<String, Object> item = detailColumns.get(i);
            Map<String, Object> column = byKey.get(
                    str(item.get("key")));
            double widthMm = item.get("widthMm") instanceof Number n
                    ? n.doubleValue() : 30;
            CellGeom cell = geom(originX, 0, dxMm, widthMm);
            JRDesignTextField head = stretchText(
                    column == null
                            || str(column.get("label")) == null
                            ? "" : str(column.get("label")),
                    cell.x(), summaryHeight, cell.width(),
                    detailHeadHeight, "base",
                    column == null
                            || str(column.get("headerAlign")) == null
                            ? "LEFT"
                            : str(column.get("headerAlign")),
                    null, style.headerBold());
            head.setKey("ndetailhead:" + str(item.get("key")));
            head.setTextAdjust(
                    net.sf.jasperreports.engine.type.TextAdjustEnum
                            .CUT_TEXT);
            applyTableCell(head, style, CellRole.HEADER, i == 0,
                    i == detailColumns.size() - 1, null, column);
            String detailBg = ReportGroupMerge.nestedString(group,
                    "detailHeaderBackgroundColor");
            if (detailBg != null) {
                head.setMode(ModeEnum.OPAQUE);
                head.setBackcolor(color(detailBg, "#ffffff"));
            }
            String detailColor = ReportGroupMerge.nestedString(
                    group, "detailHeaderColor");
            if (detailColor != null) {
                head.setForecolor(color(detailColor, "#000000"));
            }
            band.addElement(head);
            dxMm += widthMm;
        }
        return band;
    }

    private void addNestedDetailColumns(Ctx ctx,
            java.util.function.Consumer<JRDesignElement> group,
            Map<String, Object> element,
            Map<String, Object> nestedGroup) {
        TableStyle style = tableStyle(element);
        String detailStyle = detailStyleName(ctx, element, style);
        int originX = pt(lengthMm(map(element.get("x"))));
        int y = pt(lengthMm(map(element.get("y"))));
        int height = rowHeightPt(element, "detail");
        Map<String, Map<String, Object>> byKey =
                nestedColumnsByKey(element);
        double indent = ReportGroupMerge.nestedNumber(nestedGroup,
                "detailIndentMm", 0);
        var detailColumns = ReportGroupMerge.nestedColumns(
                nestedGroup, "detailColumns");
        double xMm = indent;
        for (int i = 0; i < detailColumns.size(); i++) {
            Map<String, Object> item = detailColumns.get(i);
            Map<String, Object> column = byKey.get(
                    str(item.get("key")));
            double widthMm = item.get("widthMm") instanceof Number n
                    ? n.doubleValue() : 30;
            if (column != null) {
                boolean masked = ctx.tainted().contains("column:"
                        + str(element.get("key")) + "."
                        + str(item.get("key")))
                        || ctx.tainted().contains("field:"
                                + str(item.get("key")));
                CellGeom cell = geom(originX, 0, xMm, widthMm);
                JRDesignTextField field = textField(
                        masked ? "\"***\""
                                : compileExpr(map(column.get(
                                        "expression"))),
                        cell.x(), y, cell.width(), height,
                        detailStyle,
                        masked ? null : str(column.get("format")),
                        str(column.get("align")), element);
                applyWrapMode(field, column);
                if (!masked) {
                    applyEvaluationTime(ctx, field,
                            map(column.get("expression")));
                }
                applyTableCell(field, style, CellRole.DETAIL, i == 0,
                        i == detailColumns.size() - 1,
                        str(column.get("verticalAlign")), column);
                field.setKey(ReportGroupMerge.DETAIL_KEY_PREFIX
                        + str(item.get("key")));
                group.accept(field);
            }
            xMm += widthMm;
        }
    }

    private JRDesignBand tableHeaderBand(Ctx ctx,
                                         Map<String, Object> tableElement) {
        Map<String, Object> nestedGroup = nestedGroupOf(ctx);
        if (nestedGroup != null) {
            return nestedSummaryHeaderBand(ctx, tableElement,
                    nestedGroup);
        }
        ReportTableLayout.Parsed parsed = tableLayout(ctx, tableElement);
        Map<String, Map<String, Object>> byKey = columnsByKey(parsed);
        TableStyle style = tableStyle(tableElement);
        int rowHeight = rowHeightPt(tableElement, "header");
        int groupRowHeight = rowHeightPt(tableElement, "groupHeader");
        // Group header rows grow with their own label wrap, leaf
        // header row grows with the tallest leaf label: the band
        // height is the sum, so wrapped header text never overflows
        // into the first detail row.
        int groupDepth = parsed.result().spans().stream()
                .mapToInt(span -> span.depth() + 1).max().orElse(0);
        int[] depthLines = new int[groupDepth];
        for (ReportColumnLayout.Span span : parsed.result().spans()) {
            // Solved span lines already honour the group's own
            // headerWrapMode (only WRAP grows the group row).
            depthLines[span.depth()] = Math.max(depthLines[span.depth()],
                    span.headerLines());
        }
        int[] depthY = new int[groupDepth];
        int[] depthHeight = new int[groupDepth];
        int groupHeight = 0;
        for (int d = 0; d < groupDepth; d++) {
            depthY[d] = groupHeight;
            depthHeight[d] = Math.max(
                    Math.max(1, depthLines[d])
                            * ReportFlowLayout.tableRowLineHeightPt(
                                    tableElement, "groupHeader"),
                    ReportFlowLayout.rowMinHeightPt(
                            tableElement, "groupHeader"));
            groupHeight += depthHeight[d];
        }
        int headerLines = parsed.result().leaves().stream()
                .mapToInt(ReportColumnLayout.Leaf::headerLines).max()
                .orElse(1);
        int totalHeaderHeight = groupHeight + Math.max(
                headerLines * ReportFlowLayout.tableRowLineHeightPt(
                        tableElement, "header"),
                ReportFlowLayout.rowMinHeightPt(
                        tableElement, "header"));
        int broughtHeight = ReportTableSemantics
                .broughtForward(tableElement)
                ? rowHeightPt(tableElement, "footer") : 0;
        JRDesignBand band = new JRDesignBand();
        band.setSplitType(rowSplitType(tableElement, "header"));
        band.setHeight(totalHeaderHeight + broughtHeight);
        int originX = pt(lengthMm(map(tableElement.get("x"))));
        int sttWidth = pt(parsed.rowNumberMm());
        var leaves = parsed.result().leaves();
        double totalMm = parsed.result().totalMm();
        if (sttWidth > 0) {
            String text = str(map(map(tableElement.get("table"))
                    .get("rowNumber")).get("label"));
            // STT is never covered by a column group: it spans
            // the whole header rectangle (group rows + leaf row)
            // so the rectangle tiles with no hole above it.
            JRDesignTextField label = stretchText(
                    text == null || text.isBlank() ? "STT" : text,
                    originX, 0, sttWidth,
                    totalHeaderHeight, "base", "CENTER", null,
                    style.headerBold());
            label.setKey("thead:__stt");
            // Solved header row height is the row contract: a
            // one-line STT/short label must keep the full row
            // height beside a wrapped long header, not shrink to
            // its own text and leave a half-height background.
            label.setTextAdjust(
                    net.sf.jasperreports.engine.type.TextAdjustEnum
                            .CUT_TEXT);
            applyTableCell(label, style, CellRole.HEADER, true,
                    leaves.isEmpty(), null,
                    commonHeaderColumn(tableElement));
            band.addElement(label);
        }
        for (ReportColumnLayout.Span span : parsed.result().spans()) {
            CellGeom cell = geom(originX, sttWidth, span.xMm(),
                    span.widthMm());
            String spanText = "ELLIPSIS".equals(span.headerWrapMode())
                    ? ellipsizeLabel(span.label(), span.widthMm(),
                            parsed.cellPaddingMm())
                    : span.label() == null ? "" : span.label();
            JRDesignTextField label = stretchText(
                    spanText,
                    cell.x(), depthY[span.depth()], cell.width(),
                    Math.max(1, depthLines[span.depth()])
                            * groupRowHeight,
                    "base", span.align(), null, style.headerBold());
            label.setKey("thead:__span:" + span.key());
            label.setTextAdjust("SCALE_FONT".equals(
                    span.headerWrapMode())
                    ? net.sf.jasperreports.engine.type.TextAdjustEnum
                            .SCALE_FONT
                    : net.sf.jasperreports.engine.type.TextAdjustEnum
                            .CUT_TEXT);
            applyTableCell(label, style, CellRole.HEADER,
                    span.xMm() <= 0 && sttWidth == 0,
                    span.xMm() + span.widthMm() >= totalMm - 0.01);
            label.setFontSize((float) span.headerFontPt());
            band.addElement(label);
            if ((span.xMm() > 0.01 || sttWidth > 0)
                    && darkHeaderDivider(style, null)) {
                band.addElement(headerDivider(style, cell.x(),
                        depthY[span.depth()],
                        Math.max(1, depthLines[span.depth()])
                                * groupRowHeight));
            }
        }
        for (int i = 0; i < leaves.size(); i++) {
            ReportColumnLayout.Leaf leaf = leaves.get(i);
            Map<String, Object> column = byKey.get(leaf.key());
            CellGeom cell = geom(originX, sttWidth, leaf.xMm(),
                    leaf.widthMm());
            // Header alignment is its own contract (default CENTER,
            // the grid convention); it no longer inherits the
            // right-alignment of a money column.
            String headerAlign = str(column.get("headerAlign")) == null
                    ? "CENTER" : str(column.get("headerAlign"));
            // Header wrap is separate from detail wrapMode:
            // ELLIPSIS shortens the static label itself, SCALE_FONT
            // shrinks it, WRAP/CLIP print inside the solved row.
            String wrap = ReportTableLayout.headerWrapMode(column);
            if (wrap == null) {
                throw new IllegalArgumentException(
                        "REPORT_TABLE_HEADER_WRAP_MODE: "
                                + column.get("headerWrapMode"));
            }
            String headerText = "ELLIPSIS".equals(wrap)
                    ? ellipsizeLabel(str(column.get("label")),
                            leaf.widthMm(), ReportTableLayout
                                    .cellPaddingMm(column,
                                            parsed.cellPaddingMm()))
                    : str(column.get("label")) == null
                            ? "" : str(column.get("label"));
            // Uncovered leaves (and leaves covered only by an
            // outer group) start at the first group row that does
            // not cover them and span down to the header bottom:
            // the header rectangle tiles with no holes, and the
            // span above covered leaves keeps its own bottom
            // border above the child divider.
            int coveredTop = 0;
            for (ReportColumnLayout.Span span
                    : parsed.result().spans()) {
                if (leaf.xMm() >= span.xMm() - 0.01
                        && leaf.xMm() + leaf.widthMm()
                                <= span.xMm() + span.widthMm()
                                        + 0.01) {
                    coveredTop += depthHeight[span.depth()];
                }
            }
            JRDesignTextField label = stretchText(
                    headerText,
                    cell.x(), coveredTop, cell.width(),
                    totalHeaderHeight - coveredTop, "base",
                    headerAlign, null, style.headerBold());
            if ("SCALE_FONT".equals(wrap)) {
                label.setTextAdjust(
                        net.sf.jasperreports.engine.type.TextAdjustEnum
                                .SCALE_FONT);
            } else {
                // WRAP/CLIP/ELLIPSIS headers already carry the
                // solver's row height (tallest leaf label). CUT_TEXT
                // keeps every header cell at that one height with
                // shared top/bottom/border; STRETCH_HEIGHT shrank
                // short labels to one line and broke the row.
                label.setTextAdjust(
                        net.sf.jasperreports.engine.type.TextAdjustEnum
                                .CUT_TEXT);
            }
            label.setKey("thead:" + leaf.key());
            applyTableCell(label, style, CellRole.HEADER,
                    i == 0 && sttWidth == 0, i == leaves.size() - 1,
                    str(column.get("verticalAlign")), column);
            label.setFontSize((float) leaf.headerFontPt());
            band.addElement(label);
            if ((i > 0 || sttWidth > 0)
                    && darkHeaderDivider(style, column)) {
                band.addElement(headerDivider(style, cell.x(),
                        coveredTop,
                        totalHeaderHeight - coveredTop));
            }
        }
        addBroughtForwardRow(ctx, tableElement, band, parsed,
                style, totalHeaderHeight);
        return band;
    }

    /**
     * PARITY28-B "Mang sang" row under the repeating column
     * header (flatten): cumulative carry values through the
     * previous page. At header evaluation REPORT_COUNT is the
     * rows already printed, so page 1 (count 0) hides the row
     * values; the reserved row keeps geometry identical on
     * every page and XLSX (no pagination) shows it blank.
     */
    private void addBroughtForwardRow(Ctx ctx,
            Map<String, Object> tableElement, JRDesignBand band,
            ReportTableLayout.Parsed parsed, TableStyle style,
            int y) {
        if (!ReportTableSemantics.broughtForward(tableElement)) {
            return;
        }
        int height = rowHeightPt(tableElement, "footer");
        int originX = pt(lengthMm(map(tableElement.get("x"))));
        int sttWidth = pt(parsed.rowNumberMm());
        Map<String, Map<String, Object>> byKey =
                columnsByKey(parsed);
        java.util.Set<String> carry = new java.util.HashSet<>(
                ReportTableSemantics.carryColumnKeys(tableElement));
        String printWhen = "$V{REPORT_COUNT} != null"
                + " && $V{REPORT_COUNT}.intValue() > 0";
        if (sttWidth > 0) {
            JRDesignStaticText blank = new JRDesignStaticText();
            blank.setText("");
            blank.setX(originX);
            blank.setY(y);
            blank.setWidth(sttWidth);
            blank.setHeight(height);
            blank.setStyleNameReference("base");
            blank.setKey("carrybf:__stt");
            blank.setPrintWhenExpression(expression(printWhen));
            applyTableCell(blank, style, CellRole.FOOTER, true,
                    parsed.result().leaves().isEmpty());
            band.addElement(blank);
        }
        var leaves = parsed.result().leaves();
        for (int i = 0; i < leaves.size(); i++) {
            ReportColumnLayout.Leaf leaf = leaves.get(i);
            Map<String, Object> column = byKey.get(leaf.key());
            CellGeom cell = geom(originX, sttWidth, leaf.xMm(),
                    leaf.widthMm());
            JRDesignTextField field;
            if (i == 0 && sttWidth == 0) {
                field = stretchText(ReportTableSemantics
                        .broughtForwardLabel(tableElement),
                        cell.x(), y, cell.width(), height, "base",
                        "LEFT", null, style.footerBold());
            } else if (carry.contains(leaf.key())
                    && column != null) {
                boolean masked = ctx.tainted().contains(
                        "subtotal:" + str(tableElement.get("key"))
                                + "." + leaf.key());
                field = textField(masked ? "\"***\""
                        : coalesceAggregate(ctx,
                                carryAggregate(column),
                                compileExpr(carryAggregate(column),
                                        aggregate -> footerVariable(
                                                ctx, aggregate,
                                                null,
                                                ReportMath.patternScale(
                                                        str(column.get(
                                                                "format")))))),
                        cell.x(), y, cell.width(), height, "base",
                        masked ? null : str(column.get("format")),
                        str(column.get("align")), null);
            } else {
                field = stretchText("", cell.x(), y, cell.width(),
                        height, "base", "LEFT", null, false);
            }
            field.setKey("carrybf:" + leaf.key());
            field.setPrintWhenExpression(expression(printWhen));
            field.setRemoveLineWhenBlank(false);
            applyTableCell(field, style, CellRole.FOOTER,
                    i == 0 && sttWidth == 0,
                    i == leaves.size() - 1,
                    column == null ? null
                            : str(column.get("verticalAlign")),
                    column);
            band.addElement(field);
        }
    }

    private JRDesignBand tableFooterBand(Ctx ctx,
                                         Map<String, Object> tableElement,
                                         boolean groupFooter,
                                         String resetGroupKey) {
        Map<String, Object> nestedGroup = nestedGroupOf(ctx);
        if (nestedGroup != null && !groupFooter) {
            int height = rowHeightPt(tableElement, "footer");
            JRDesignBand band = new JRDesignBand();
            band.setSplitType(SplitTypeEnum.PREVENT);
            band.setHeight(height);
            addNestedGrandRow(ctx, tableElement, nestedGroup, band,
                    0, height);
            return band;
        }
        ReportTableLayout.Parsed parsed = tableLayout(ctx, tableElement);
        Map<String, Map<String, Object>> byKey = columnsByKey(parsed);
        TableStyle style = tableStyle(tableElement);
        String prop = groupFooter
                ? "groupFooterExpression" : "footerExpression";
        int rowHeight = rowHeightPt(tableElement,
                groupFooter ? "groupFooter" : "footer");
        int spacing = pt(style.footerSpacingMm());
        int originX = pt(lengthMm(map(tableElement.get("x"))));
        int sttWidth = pt(parsed.rowNumberMm());
        String resetGroup = groupFooter ? resetGroupKey : null;
        int groupLevel = -1;
        if (groupFooter && resetGroupKey != null) {
            List<Map<String, Object>> groupDefs =
                    list(ctx.definition().get("groups"));
            for (int gi = 0; gi < groupDefs.size(); gi++) {
                if (resetGroupKey.equals(
                        str(groupDefs.get(gi).get("key")))) {
                    groupLevel = gi;
                }
            }
        }
        String footerKeyPrefix = groupFooter
                ? "gsubtotal:" + resetGroupKey + ":" + groupLevel + ":"
                : "tfoot:";
        var leaves = parsed.result().leaves();
        // Supported colSpan: one label cell over the first leaf
        // columns (plus STT), totals keep their own columns. The
        // validator refuses a label covering a total cell.
        Map<String, Object> footerLabel = map(map(
                tableElement.get("table")).get(groupFooter
                        ? "groupFooterLabel" : "footerLabel"));
        int labelSpan = footerLabelSpan(leaves, byKey,
                footerLabel, groupFooter
                        ? "groupFooterExpression"
                        : "footerExpression",
                map(tableElement.get("table"))
                        .get("columnGroups"));
        int height = rowHeight;
        // Subtotal label semantics: a bare generic label
        // ("Cộng" / "Subtotal") is indistinguishable from the
        // grand total when several groups print in sequence, so
        // it carries the group value. An authored {group}
        // placeholder is substituted; a specific authored label
        // ("Cộng chứng từ") is left exactly as authored.
        String labelText = footerLabel == null ? null
                : str(footerLabel.get("text"));
        if (labelText == null && !groupFooter) {
            labelText = defaultGrandTotalLabel(
                    ctx.definition());
        }
        if (!groupFooter
                && ReportTableSemantics.pageTotal(tableElement)
                && ReportTableSemantics.carryOf(tableElement)
                        .get("pageTotal") instanceof Boolean) {
            labelText = ReportTableSemantics
                    .pageTotalLabel(tableElement);
            if (labelSpan == 0) {
                labelSpan = 1;
            }
        }
        String labelExpression = null;
        String labelGroupField = null;
        if (groupFooter && resetGroupKey != null
                && labelSpan > 0 && labelText != null) {
            Map<String, Object> groupDef = list(
                    ctx.definition().get("groups")).stream()
                    .filter(g -> resetGroupKey.equals(
                            str(g.get("key"))))
                    .findFirst().orElse(Map.of());
            String groupField = str(groupDef.get("field"));
            labelGroupField = groupField;
            boolean generic = labelText.isBlank()
                    || java.util.Set.of("cộng", "cộng nhóm",
                            "subtotal", "group subtotal",
                            "tổng nhóm")
                            .contains(labelText.trim()
                                    .toLowerCase(java.util.Locale.ROOT));
            boolean multiLevel = list(ctx.definition()
                    .get("groups")).size() > 1;
            if (groupField != null
                    && (labelText.contains("{group}")
                            || generic || multiLevel)) {
                String value = "($F{" + groupField + "} == null"
                        + " || String.valueOf($F{" + groupField
                        + "}).isBlank() ? "
                        + literal(emptyGroupLabel(ctx.definition()))
                        + " : String.valueOf($F{"
                        + groupField + "}))";
                if (labelText.contains("{group}")) {
                    String[] parts = labelText.split(
                            java.util.regex.Pattern.quote("{group}"),
                            -1);
                    StringBuilder expr = new StringBuilder();
                    for (int i = 0; i < parts.length; i++) {
                        if (i > 0) {
                            expr.append(" + ").append(value);
                        }
                        if (!parts[i].isEmpty()) {
                            if (expr.length() > 0) {
                                expr.append(" + ");
                            }
                            expr.append(literal(parts[i]));
                        }
                    }
                    labelExpression = expr.length() == 0
                            ? value : expr.toString();
                } else {
                    labelExpression = labelText.isBlank() ? value
                            : literal(labelText + " ") + " + "
                                    + value;
                }
            }
        }
        if (labelSpan > 0) {
            double labelWidthMm = leaves.subList(0, labelSpan).stream()
                    .mapToDouble(ReportColumnLayout.Leaf::widthMm).sum()
                    + parsed.rowNumberMm();
            String estimateText = labelExpression == null
                    ? labelText
                    : (labelText == null ? "" : labelText)
                            + " 12345678901234567890";
            int labelLines = ReportColumnLayout.headerLines(
                    estimateText, labelWidthMm,
                    parsed.cellPaddingMm());
            if (labelExpression != null && labelGroupField != null) {
                // The scoped label carries the real group value:
                // size the row from the measured widest group
                // value in the content profile, not a fixed
                // 20-char guess that left the total cell half
                // height beside a wrapped long label.
                var profile = ctx.contentProfile().getOrDefault(
                        str(tableElement.get("key")), Map.of());
                double groupMm = 0;
                var synthetic = profile.get(
                        "__group_label:" + resetGroupKey);
                if (synthetic != null) {
                    // Synthetic profile already includes the
                    // authored label prefix and cell padding.
                    int profileLines = (int) Math.ceil(
                            synthetic.desiredMm()
                                    / Math.max(1, labelWidthMm));
                    labelLines = Math.max(labelLines, profileLines);
                }
                for (Map<String, Object> column : byKey.values()) {
                    Map<String, Object> expr = map(
                            column.get("expression"));
                    if (labelGroupField.equals(str(expr.get("ref")))) {
                        var content = profile.get(
                                str(column.get("key")));
                        if (content != null) {
                            groupMm = Math.max(groupMm,
                                    content.desiredMm());
                        }
                    }
                }
                if (groupMm > 0 && labelWidthMm > 0) {
                    double labelMm = ReportColumnLayout.textWidthMm(
                            (labelText == null ? "" : labelText) + " ",
                            true);
                    int profileLines = (int) Math.ceil(
                            (labelMm + groupMm) / labelWidthMm);
                    labelLines = Math.max(labelLines, profileLines);
                }
            }
            height = Math.max(rowHeight, labelLines * rowHeight);
        }
        JRDesignBand band = new JRDesignBand();
        band.setSplitType(rowSplitType(tableElement,
                groupFooter ? "groupFooter" : "footer"));
        band.setHeight(spacing + height);
        if (groupFooter && resetGroupKey != null
                && isOutermostGroup(ctx, resetGroupKey)
                && hasFooter(tableElement, "footerExpression")
                && !"NONE".equals(footerMode(tableElement))) {
            // One outermost group + a grand total would print the
            // same money twice ("Cộng X" then "TỔNG CỘNG"). The
            // renderer supplies the distinct outermost group
            // count; the subtotal row only prints when it adds
            // information (more than one group). Authored note
            // bands merged below keep their own elements visible
            // via removeLineWhenBlank on the subtotal cells.
            band.setPrintWhenExpression(expression(
                    "$P{" + groupCountParameter(resetGroupKey)
                    + "} == null || $P{"
                    + groupCountParameter(resetGroupKey)
                    + "}.intValue() > 1"));
        }
        int firstLeaf = 0;
        if (labelSpan > 0) {
            double coveredMm = leaves.subList(0, labelSpan).stream()
                    .mapToDouble(ReportColumnLayout.Leaf::widthMm).sum();
            // Width lands exactly on the next leaf boundary
            // (sttWidth + pt(coveredMm), the same cumulative
            // rounding geom() gives that leaf); pt(STT + covered)
            // drifted 1pt and overlapped the next footer cell.
            CellGeom cell = new CellGeom(originX,
                    sttWidth + pt(coveredMm));
            JRDesignTextField label = labelExpression == null
                    ? stretchText(
                            labelText == null ? "" : labelText,
                            cell.x(), spacing, cell.width(), height,
                            "base",
                            footerLabel == null
                                    || str(footerLabel
                                            .get("align")) == null
                                    ? "LEFT"
                                    : str(footerLabel
                                            .get("align")),
                            null, style.footerBold())
                    : textField(labelExpression, cell.x(), spacing,
                            cell.width(), height, "base", null,
                            footerLabel == null
                                    || str(footerLabel
                                            .get("align")) == null
                                    ? "LEFT"
                                    : str(footerLabel
                                            .get("align")),
                            null);
            if (labelExpression != null) {
                label.setBold(style.footerBold());
            }
            // One footer row, one height: the solved height above
            // already funds the wrapped label lines, so CUT_TEXT
            // keeps label/value/blank cells on shared top/bottom
            // instead of STRETCH_HEIGHT shrinking short cells.
            label.setTextAdjust(
                    net.sf.jasperreports.engine.type.TextAdjustEnum
                            .CUT_TEXT);
            label.setKey(footerKeyPrefix + "__label");
            applyTableCell(label, style, groupFooter ? CellRole.GROUP_FOOTER : CellRole.FOOTER, true,
                    labelSpan >= leaves.size());
            band.addElement(label);
            firstLeaf = labelSpan;
        } else if (sttWidth > 0) {
            JRDesignStaticText blank = new JRDesignStaticText();
            blank.setText("");
            blank.setX(originX);
            blank.setY(spacing);
            blank.setWidth(sttWidth);
            blank.setHeight(height);
            blank.setStyleNameReference("base");
            blank.setKey(footerKeyPrefix + "__stt");
            applyTableCell(blank, style, groupFooter ? CellRole.GROUP_FOOTER : CellRole.FOOTER, true,
                    leaves.isEmpty());
            band.addElement(blank);
        }
        for (int i = firstLeaf; i < leaves.size(); i++) {
            ReportColumnLayout.Leaf leaf = leaves.get(i);
            Map<String, Object> column = byKey.get(leaf.key());
            CellGeom cell = geom(originX, sttWidth, leaf.xMm(),
                    leaf.widthMm());
            boolean carryValue = !groupFooter
                    && "PAGE".equals(footerMode(tableElement))
                    && ReportTableSemantics.carryColumnKeys(
                            tableElement).contains(leaf.key());
            boolean carrySubset = !groupFooter
                    && "PAGE".equals(footerMode(tableElement))
                    && !ReportTableSemantics.carryOf(tableElement)
                            .isEmpty();
            if ((column.get(prop) != null && !carrySubset)
                    || carryValue) {
                boolean masked = ctx.tainted().contains(
                        (groupFooter ? "groupsubtotal:" : "subtotal:")
                                + str(tableElement.get("key")) + "."
                                + leaf.key());
                boolean pageCarry = !groupFooter && "PAGE".equals(
                        footerMode(tableElement))
                        && "VARIABLE".equals(str(
                                map(column.get(prop)).get("kind")));
                Map<String, Object> footerExpr = column.get(prop) != null
                        ? map(column.get(prop))
                        : carryAggregate(column);
                JRDesignTextField field = textField(
                        masked ? "\"***\""
                                : coalesceAggregate(ctx,
                                        footerExpr,
                                        // PAGE carry reads the running
                                        // variable, not the precomputed
                                        // final-total parameter that
                                        // compileExpr would bind.
                                        pageCarry
                                                ? expressions.compile(
                                                        footerExpr)
                                                : compileExpr(
                                                        footerExpr,
                                                        aggregate -> footerVariable(
                                                                ctx, aggregate,
                                                                resetGroup,
                                                                ReportMath.patternScale(
                                                                        str(column.get(
                                                                                "format")))))),
                        cell.x(), spacing, cell.width(), height, "base",
                        masked ? null : str(column.get("format")),
                        str(column.get("align")), null);
                applyWrapMode(field, column);
                if (!groupFooter && "PAGE".equals(
                        footerMode(tableElement))) {
                    // footerMode PAGE = cong chuyen trang: the
                    // footer row repeats at the bottom of every
                    // page with the cumulative aggregate up to the
                    // end of that page (last page = grand total).
                    // The variable itself still resets at REPORT;
                    // PAGE evaluation snapshots it at page end.
                    // SUMMARY instead prints once after the last
                    // row with the grand total; NONE hides it.
                    // Pageless has no pages: PAGE renders as the
                    // sticky footer with the whole-set total.
                    field.setEvaluationTime(EvaluationTimeEnum.PAGE);
                }
                field.setKey(footerKeyPrefix + leaf.key());
                applyTableCell(field, style, groupFooter ? CellRole.GROUP_FOOTER : CellRole.FOOTER,
                        i == 0 && sttWidth == 0,
                        i == leaves.size() - 1,
                        str(column.get("verticalAlign")), column);
                band.addElement(field);
            } else {
                // Blank footer cell keeps the border/background
                // continuous instead of leaving a hole under
                // non-total columns.
                JRDesignStaticText blank = new JRDesignStaticText();
                blank.setText("");
                blank.setX(cell.x());
                blank.setY(spacing);
                blank.setWidth(cell.width());
                blank.setHeight(height);
                blank.setStyleNameReference("base");
                blank.setKey(footerKeyPrefix + leaf.key());
                applyTableCell(blank, style, groupFooter ? CellRole.GROUP_FOOTER : CellRole.FOOTER,
                        i == 0 && sttWidth == 0,
                        i == leaves.size() - 1,
                        str(column.get("verticalAlign")), column);
                band.addElement(blank);
            }
        }
        return band;
    }

    private String lastGroupKey(Ctx ctx) {
        List<Map<String, Object>> groups = list(ctx.definition().get("groups"));
        return groups.isEmpty() ? null
                : str(groups.get(groups.size() - 1).get("key"));
    }

    /**
     * Binds a footer aggregate (SUM(field) from the table wizard) to a
     * synthetic report variable. The validator allows aggregates only in
     * variables and table footers; without this the wizard's grand total
     * validated but refused at render time.
     */
    /** PARITY28-B carry aggregate for a column: its authored
     *  footer aggregate when present, else SUM of its field. */
    private Map<String, Object> carryAggregate(
            Map<String, Object> column) {
        Map<String, Object> authored =
                map(column.get("footerExpression"));
        if (!authored.isEmpty()) {
            return ReportTableSemantics.normalizedColumnTotal(
                    column, authored);
        }
        Map<String, Object> detail =
                map(column.get("expression"));
        if (!detail.isEmpty()) {
            return Map.of("kind", "FUNCTION", "function", "SUM",
                    "args", List.of(detail));
        }
        return Map.of("kind", "FUNCTION", "function", "SUM",
                "args", List.of(Map.of("kind", "FIELD",
                        "ref", str(column.get("key")))));
    }

    private String footerVariable(Ctx ctx, Map<String, Object> aggregate,
                                  String resetGroupKey) {
        return footerVariable(ctx, aggregate, resetGroupKey, null);
    }

    private String footerVariable(Ctx ctx, Map<String, Object> aggregate,
                                  String resetGroupKey,
                                  Integer displayScale) {
        String function = str(aggregate.get("function"));
        List<Map<String, Object>> args = list(aggregate.get("args"));
        String argument = args.isEmpty() ? "null" : compileExpr(args.get(0));
        if ("SUM".equals(function) && displayScale != null
                && !args.isEmpty()) {
            // Accounting total: sum of the displayed (rounded)
            // lines at the column format scale, HALF_UP.
            argument = DOMAIN + "ReportMath.round(" + argument
                    + ", " + displayScale + ")";
        }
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
        variable.setCalculation(calculationEnum(function, CalculationEnum.SUM));
        variable.setExpression(expression(argument));
        setAggregateInitial(variable, function);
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

    /**
     * Innermost group whose authored GROUP_HEADER band should carry
     * the repeating column header underneath it, or null when the
     * header stays in the page header: no groups, no authored header
     * band for the innermost group, or the author opted out of
     * reprinting the group header on each page (the column header
     * would then vanish on continuation pages).
     */
    private String headerGroupKey(Map<String, Object> definition,
            List<Map<String, Object>> bands) {
        List<Map<String, Object>> groups = list(definition.get("groups"));
        if (groups.isEmpty()) {
            return null;
        }
        Map<String, Object> innermost = groups.get(groups.size() - 1);
        String key = str(innermost.get("key"));
        if (key == null) {
            return null;
        }
        // The column header belongs under the group header,
        // never above it in the page header; addGroups splits
        // it into a synthetic group so column-header repeat and
        // group-header repeat stay independent layers.
        boolean authored = bands.stream().anyMatch(b ->
                "GROUP_HEADER".equals(str(b.get("type")))
                        && key.equals(str(b.get("groupKey"))));
        return authored ? key : null;
    }

    /** Page header content above the repeating column header. */
    private JRDesignBand mergeHeader(Ctx ctx, JRDesignBand existing,
                                     Map<String, Object> table) {
        if (table == null) {
            return existing;
        }
        JRDesignBand header = tableHeaderBand(ctx, table);
        // Authored page header still repeats on the summary
        // page; only the column-header cells suppress there.
        for (Object element : header.getElements()) {
            JRDesignElement jr = (JRDesignElement) element;
            jr.setPrintWhenExpression(
                    expression(headerPrintWhen()));
            jr.setRemoveLineWhenBlank(true);
        }
        return mergeBelow(existing, header);
    }

    /**
     * S9 header suppress (QA4-06/D-03): a REPEAT column header
     * in the page header reprinted above a summary/crosstab-
     * only page. At page-header evaluation REPORT_COUNT is
     * the detail rows already printed, so count == total
     * means no detail follows on this page. Zero-row reports
     * keep the header (no-data page still identifies columns).
     */
    private String headerPrintWhen() {
        return "$P{" + TOTAL_ROWS_PARAMETER + "} == null"
                + " || $P{" + TOTAL_ROWS_PARAMETER
                + "}.intValue() == 0"
                + " || $V{REPORT_COUNT}.intValue() < $P{"
                + TOTAL_ROWS_PARAMETER + "}.intValue()";
    }

    private void suppressHeaderOnSummaryOnlyPage(
            JRDesignBand header) {
        header.setPrintWhenExpression(
                expression(headerPrintWhen()));
    }

    /**
     * S9 summary keep (QA4-06/B4): a small closing summary
     * (grand-total label + value + note/signature) must not
     * split across pages. PREVENT only when the merged band
     * fits comfortably on one page and the author did not
     * declare a split policy; a tall crosstab/chart summary
     * keeps STRETCH so it can paginate.
     */
    private void applySummaryKeep(Ctx ctx, JRDesignBand merged,
                                  Map<String, Object> authored) {
        if (authored != null && authored.get("splitType") != null) {
            return;
        }
        int usable = ctx.design().getPageHeight()
                - ctx.design().getTopMargin()
                - ctx.design().getBottomMargin();
        if (merged.getHeight() <= Math.max(1, usable / 2)) {
            merged.setSplitType(SplitTypeEnum.PREVENT);
        }
    }

    /** Stacks {@code below} under {@code existing} without overlap. */
    private JRDesignBand mergeBelow(JRDesignBand existing,
                                    JRDesignBand below) {
        // The merged band must keep the existing band's split
        // policy: returning the synthetic footer/header band as-is
        // silently dropped GROUP_FOOTER/SUMMARY PREVENT, so a
        // subtotal could split away from its label (QA pagination).
        below.setSplitType(existing.getSplitType());
        int offset = existing.getHeight();
        below.setHeight(offset + below.getHeight());
        for (Object element : below.getElements()) {
            JRDesignElement jr = (JRDesignElement) element;
            jr.setY(jr.getY() + offset);
            // Anchor to the band bottom: when a free text in the
            // existing band wraps taller than authored, the band
            // stretches and the whole merged table header/footer
            // row moves down uniformly. FLOAT would shift each cell
            // by the stretch above its own x-range and step the row.
            jr.setPositionType(
                    PositionTypeEnum.FIX_RELATIVE_TO_BOTTOM);
        }
        for (Object element : existing.getElements()) {
            below.addElement((JRDesignElement) element);
        }
        // Draw/document order must match visual order: PDF text
        // extraction and DOCX table rows follow element order, so
        // a merged Cộng row above an authored Ghi chú must also
        // precede it in the band element list.
        below.getChildren().sort(java.util.Comparator
                .comparingInt(child -> child instanceof JRDesignElement e
                        ? e.getY() : 0)
                .thenComparingInt(child -> child instanceof JRDesignElement e
                        ? e.getX() : 0));
        return below;
    }

    /**
     * Stacks an authored closing band under a synthetic row
     * (table footer / deferred note). Unlike {@link #mergeBelow},
     * whose below band is a synthetic header/footer row anchored
     * to the band bottom, the authored band keeps its own split
     * policy (SUMMARY PREVENT keeps Cộng with its closing) and
     * its elements FLOAT: anchoring a page-break / crosstab /
     * signature closing to the band bottom starved the crosstab
     * of space when the footer moved above it.
     */
    private JRDesignBand mergeAuthoredBelow(JRDesignBand existing,
                                           JRDesignBand authored) {
        int offset = existing.getHeight();
        authored.setHeight(offset + authored.getHeight());
        for (Object element : authored.getElements()) {
            JRDesignElement jr = (JRDesignElement) element;
            jr.setY(jr.getY() + offset);
            jr.setPositionType(PositionTypeEnum.FLOAT);
        }
        for (Object element : existing.getElements()) {
            authored.addElement((JRDesignElement) element);
        }
        // Draw/document order must match visual order, as in
        // mergeBelow: Cộng precedes the authored closing in
        // PDF/DOCX extraction order too.
        authored.getChildren().sort(java.util.Comparator
                .comparingInt(child -> child instanceof JRDesignElement e
                        ? e.getY() : 0)
                .thenComparingInt(child -> child instanceof JRDesignElement e
                        ? e.getX() : 0));
        return authored;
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

    /** SUMMARY (grand total once, default), PAGE (footer row repeats
     *  on every page) or NONE (authored summary band carries the
     *  total; no auto footer row is merged into it). */
    private String footerMode(Map<String, Object> tableElement) {
        // PARITY28-B: carryForward.pageTotal is the authored
        // "Cong cuoi trang" declaration; footerMode PAGE is its
        // legacy spelling. Both lower to the column-footer carry.
        if (ReportTableSemantics.pageTotal(tableElement)
                && !"NONE".equals(str(map(tableElement.get("table"))
                        .get("footerMode")))) {
            return "PAGE";
        }
        String mode = str(map(tableElement.get("table"))
                .get("footerMode"));
        if (mode == null) {
            return "SUMMARY";
        }
        if (!java.util.Set.of("SUMMARY", "PAGE", "NONE").contains(mode)) {
            throw new IllegalArgumentException(
                    "REPORT_TABLE_FOOTER_MODE: " + mode);
        }
        return mode;
    }

    /** Master-detail empty master: hide the synthetic blank detail
     *  row by default; emptyDetailRow=SHOW restores the legacy row. */
    private boolean hideEmptyDetailRow(Ctx ctx,
                                       Map<String, Object> band) {
        if (map(map(ctx.definition().get("dataset"))
                .get("detail")) == null) {
            return false;
        }
        for (Map<String, Object> element : list(band.get("elements"))) {
            if ("TABLE".equals(str(element.get("type")))) {
                return !"SHOW".equals(str(map(element.get("table"))
                        .get("emptyDetailRow")));
            }
        }
        return false;
    }

    private JRDesignBand mergeSummary(Ctx ctx, JRDesignBand existing,
                                      Map<String, Object> table) {
        if (table == null || !hasFooter(table, "footerExpression")) {
            return existing;
        }
        JRDesignBand footer = tableFooterBand(ctx, table, false,
                null);
        // Closing order (RG-ORD-001): the table footer stays
        // with the table, immediately after the last detail
        // row; the authored SUMMARY band is the closing after
        // it (Tổng thanh toán -> amount-words/Ghi chú -> chữ
        // ký, or a chart/crosstab aggregate). Merging the
        // authored band above the footer printed Cộng after
        // the signature on multi-page invoices (designer E2E
        // invoice C, 2026-12-27). The deferred final group
        // note sits immediately after the grand total, before
        // the authored closing: Cộng -> Tổng cộng -> Ghi chú.
        JRDesignBand note = deferredFinalNoteBand(ctx, table);
        JRDesignBand closing = note == null ? footer
                : mergeBelow(footer, note);
        if (existing.getElements() == null
                || existing.getElements().length == 0) {
            // F-remaining C2: seeded empty SUMMARY band (12mm)
            // merged under the grand total printed a blank gap
            // and inflated the keep block (mirror of the empty
            // GROUP_FOOTER handling in mergeGroupFooter).
            closing.setSplitType(existing.getSplitType());
            applySummaryKeep(ctx, closing, null);
            return closing;
        }
        JRDesignBand merged = mergeAuthoredBelow(closing,
                existing);
        // S9: footer + deferred note + authored closing keep
        // together when they fit half a page (label/value
        // split B4); taller closings still stretch/paginate.
        applySummaryKeep(ctx, merged, null);
        return merged;
    }

    /** Closing-order contract (2026-12-27): an authored
     *  GROUP_FOOTER note repeats after each intermediate group,
     *  but the final outermost group's note must not sit between
     *  its Cộng row and the grand total. It is deferred to the
     *  summary, immediately below Tổng cộng. Only applies when
     *  a SUMMARY grand total actually prints. */
    private boolean shouldDeferFinalNote(Ctx ctx,
                                         Map<String, Object> table) {
        return shouldDeferFinalNote(ctx, table, false);
    }

    private boolean shouldDeferFinalNote(Ctx ctx,
                                         Map<String, Object> table,
                                         boolean staticOnly) {
        if (table == null
                || !"SUMMARY".equals(footerMode(table))
                || !hasFooter(table, "footerExpression")) {
            return false;
        }
        List<Map<String, Object>> groups =
                list(ctx.definition().get("groups"));
        if (groups.isEmpty()) {
            return false;
        }
        Map<String, Object> noteBand = groupBand(
                list(ctx.definition().get("bands")),
                "GROUP_FOOTER", str(groups.get(0).get("key")));
        if (noteBand == null) {
            return false;
        }
        List<Map<String, Object>> notes =
                groupNoteElements(ctx, table, noteBand);
        if (notes.isEmpty()) {
            return false;
        }
        if (!staticOnly) {
            return true;
        }
        // Native summary runs on the empty main row: only a
        // static note can move there without printing blank.
        // Field-reading notes stay in the native group cell.
        return notes.stream().allMatch(
                element -> ("TEXT".equals(str(element.get("type")))
                        && !ReportPlaceholder.hasPlaceholder(
                                str(element.get("text"))))
                        || "PAGE_NUMBER".equals(
                                str(element.get("type"))));
    }

    /** Authored GROUP_FOOTER elements that are the group note
     *  (Ghi chú), as opposed to the Cộng label/value authored in
     *  the same band. Only the note moves after the grand total;
     *  an authored subtotal label (e.g. SUBTOTALX) must stay with
     *  its subtotal value, and the final Cộng row must not be
     *  suppressed or duplicated below Tổng cộng. */
    private List<Map<String, Object>> groupNoteElements(
            Ctx ctx, Map<String, Object> table,
            Map<String, Object> noteBand) {
        List<Map<String, Object>> elements =
                list(noteBand.get("elements"));
        if (elements.isEmpty()) {
            return List.of();
        }
        double minY = elements.stream()
                .mapToDouble(e -> lengthMm(map(e.get("y"))))
                .min().orElse(0);
        String subtotalLabel = str(map(table.get(
                "groupFooterLabel")).get("text"));
        boolean hasSubtotal = hasFooter(table,
                "groupFooterExpression");
        List<Map<String, Object>> notes = new ArrayList<>();
        for (Map<String, Object> element : elements) {
            if (isGroupNoteElement(element, minY, subtotalLabel,
                    hasSubtotal, elements.size())) {
                notes.add(element);
            }
        }
        return notes;
    }

    private boolean isGroupNoteElement(
            Map<String, Object> element, double minY,
            String subtotalLabel, boolean hasSubtotal,
            int elementCount) {
        String type = str(element.get("type"));
        if (!java.util.Set.of("TEXT", "RICH_TEXT", "FIELD")
                .contains(type)) {
            return false;
        }
        String text = str(element.get("text"));
        String normalized = text == null ? ""
                : text.strip().toLowerCase(
                        java.util.Locale.ROOT);
        if (subtotalLabel != null && !subtotalLabel.isBlank()
                && normalized.equals(subtotalLabel.strip()
                        .toLowerCase(java.util.Locale.ROOT))) {
            return false;
        }
        if (normalized.startsWith("ghi chú")
                || normalized.startsWith("ghi chu")
                || normalized.startsWith("note:")
                || normalized.startsWith("note :")
                || normalized.startsWith("remark")) {
            return true;
        }
        java.util.Set<String> refs = new java.util.LinkedHashSet<>(
                ReportPlaceholder.fields(text));
        collectExpressionFieldRefs(
                map(element.get("expression")), refs);
        if (refs.stream().anyMatch(JasperDesignCompiler
                ::isNoteFieldKey)) {
            return true;
        }
        double y = lengthMm(map(element.get("y")));
        if (y > minY + 0.1) {
            // Below the authored Cộng row: free closing text.
            // A FIELD variable total authored there is still a
            // total, not a note.
            return !"FIELD".equals(type)
                    || !refs.isEmpty();
        }
        // Sole authored footer text with no synthetic subtotal:
        // it is the closing note/content, unless it reads as a
        // total label.
        return elementCount == 1 && !hasSubtotal
                && ("TEXT".equals(type)
                        || "RICH_TEXT".equals(type))
                && !normalized.startsWith("cộng")
                && !normalized.startsWith("tổng")
                && !normalized.startsWith("subtotal")
                && !normalized.startsWith("grand total");
    }

    private static boolean isNoteFieldKey(String key) {
        if (key == null) {
            return false;
        }
        String normalized = key.toLowerCase(java.util.Locale.ROOT)
                .replace("_", "").replace("-", "");
        return normalized.equals("note")
                || normalized.equals("ghichu")
                || normalized.equals("remark")
                || normalized.endsWith("note")
                || normalized.endsWith("ghichu")
                || normalized.endsWith("remark");
    }

    private static void collectExpressionFieldRefs(
            Map<String, Object> expression,
            java.util.Set<String> refs) {
        if (expression == null || expression.isEmpty()) {
            return;
        }
        if ("FIELD".equals(str(expression.get("kind")))
                && str(expression.get("ref")) != null) {
            refs.add(str(expression.get("ref")));
        }
        for (Map<String, Object> arg
                : list(expression.get("args"))) {
            collectExpressionFieldRefs(arg, refs);
        }
    }

    private JRDesignBand deferredFinalNoteBand(
            Ctx ctx, Map<String, Object> table) {
        return deferredFinalNoteBand(ctx, table, false);
    }

    private JRDesignBand deferredFinalNoteBand(
            Ctx ctx, Map<String, Object> table,
            boolean staticOnly) {
        if (!shouldDeferFinalNote(ctx, table, staticOnly)) {
            return null;
        }
        List<Map<String, Object>> groups =
                list(ctx.definition().get("groups"));
        Map<String, Object> noteBand = groupBand(
                list(ctx.definition().get("bands")),
                "GROUP_FOOTER", str(groups.get(0).get("key")));
        List<Map<String, Object>> notes =
                groupNoteElements(ctx, table, noteBand);
        double minY = notes.stream()
                .mapToDouble(e -> lengthMm(map(e.get("y"))))
                .min().orElse(0);
        double maxBottom = notes.stream()
                .mapToDouble(e -> lengthMm(map(e.get("y")))
                        + lengthMm(map(e.get("height"))))
                .max().orElse(minY + 6);
        Map<String, Object> filtered =
                new LinkedHashMap<>(noteBand);
        List<Map<String, Object>> shifted = new ArrayList<>();
        for (Map<String, Object> element : notes) {
            Map<String, Object> copy =
                    new LinkedHashMap<>(element);
            copy.put("y", Map.of("value",
                    Math.max(0, lengthMm(map(element.get("y")))
                            - minY),
                    "unit", "mm"));
            shifted.add(copy);
        }
        filtered.put("elements", shifted);
        filtered.put("height", Map.of("value",
                Math.max(1, maxBottom - minY), "unit", "mm"));
        JRDesignBand deferred = band(ctx, filtered);
        deferred.setSplitType(SplitTypeEnum.STRETCH);
        // A long deferred note must fund its wrapped height in the
        // summary band itself: unlike the intermediate group footer,
        // a PREVENT summary band drops a stretched element whose
        // bottom passes the authored band height (long-note oracle
        // 2026-12-27: final Ghi chú vanished after Tổng cộng).
        // Placeholder values are measured through the content
        // profile when the field is profiled; otherwise reserve
        // wrapped lines and let the STRETCH band flow.
        int index = 0;
        for (Map<String, Object> element : notes) {
            if (index >= deferred.getElements().length) {
                break;
            }
            JRDesignElement jr = (JRDesignElement)
                    deferred.getElements()[index++];
            jr.setPositionType(PositionTypeEnum.FLOAT);
            if (jr instanceof JRDesignTextField field) {
                field.setTextAdjust(
                        net.sf.jasperreports.engine.type
                                .TextAdjustEnum.STRETCH_HEIGHT);
            }
            String text = str(element.get("text"));
            double widthMm = Math.max(1,
                    lengthMm(map(element.get("width"))));
            int lines = text == null || text.isBlank() ? 1
                    : ReportColumnLayout.headerLines(text, widthMm);
            java.util.Set<String> refs =
                    new java.util.LinkedHashSet<>(
                            ReportPlaceholder.fields(text));
            collectExpressionFieldRefs(
                    map(element.get("expression")), refs);
            for (String ref : refs) {
                double desiredMm = ctx.contentProfile().values()
                        .stream()
                        .map(profile -> profile.get(ref))
                        .filter(java.util.Objects::nonNull)
                        .mapToDouble(ReportContentProfile
                                .ColumnContent::desiredMm)
                        .max().orElse(0);
                if (desiredMm > 0) {
                    lines = Math.max(lines, (int) Math.ceil(
                            desiredMm / widthMm));
                } else if (isNoteFieldKey(ref)) {
                    lines = Math.max(lines, 3);
                }
            }
            // 6mm authored height rounds to 17pt; one point of
            // slack keeps grand total + final note on the same
            // page when the closing rows exactly fill it.
            int lineHeight = Math.max(12, jr.getHeight() - 1);
            int needed = jr.getY() + lines * lineHeight;
            jr.setHeight(lines * lineHeight);
            if (needed > deferred.getHeight()) {
                deferred.setHeight(needed);
            }
        }
        return deferred;
    }

    /** Suppress only the final group's note elements in place;
     *  the authored Cộng label/value and synthetic subtotal stay
     *  before the grand total. */
    private void suppressFinalGroupNote(Ctx ctx,
            Map<String, Object> table, JRDesignBand footer) {
        List<Map<String, Object>> groups =
                list(ctx.definition().get("groups"));
        if (groups.isEmpty()) {
            return;
        }
        Map<String, Object> noteBand = groupBand(
                list(ctx.definition().get("bands")),
                "GROUP_FOOTER", str(groups.get(0).get("key")));
        if (noteBand == null) {
            return;
        }
        java.util.Set<String> fragments =
                new java.util.LinkedHashSet<>();
        for (Map<String, Object> element
                : groupNoteElements(ctx, table, noteBand)) {
            String text = str(element.get("text"));
            if (text != null && !text.isBlank()
                    && !ReportPlaceholder.hasPlaceholder(text)) {
                fragments.add(literal(text));
            }
            java.util.Set<String> refs =
                    new java.util.LinkedHashSet<>(
                            ReportPlaceholder.fields(text));
            collectExpressionFieldRefs(
                    map(element.get("expression")), refs);
            for (String ref : refs) {
                fragments.add("$F{" + ref + "}");
            }
            if (text != null) {
                String prefix = text.split("\\{\\{", 2)[0]
                        .strip();
                if (prefix.length() >= 4) {
                    fragments.add("\"" + prefix);
                }
            }
        }
        if (fragments.isEmpty()) {
            return;
        }
        for (Object element : footer.getElements()) {
            JRDesignElement jr = (JRDesignElement) element;
            if (jr.getKey() != null
                    && jr.getKey().startsWith("gsubtotal:")) {
                continue;
            }
            String expressionText = jr instanceof JRDesignTextField
                    field && field.getExpression() != null
                    ? field.getExpression().getText() : null;
            if (expressionText == null || fragments.stream()
                    .noneMatch(expressionText::contains)) {
                continue;
            }
            jr.setPrintWhenExpression(expression(
                    "$P{" + TOTAL_ROWS_PARAMETER + "} == null"
                            + " || $V{REPORT_COUNT}.intValue() < $P{"
                            + TOTAL_ROWS_PARAMETER
                            + "}.intValue()"));
            jr.setRemoveLineWhenBlank(true);
            jr.setPositionType(PositionTypeEnum.FLOAT);
        }
    }

    private JRDesignBand mergeGroupFooter(Ctx ctx, JRDesignBand existing,
                                          Map<String, Object> table,
                                          String groupKey) {
        if (table == null || !hasFooter(table, "groupFooterExpression")) {
            if (existing.getElements() == null
                    || existing.getElements().length == 0) {
                existing.setHeight(1);
            }
            return existing;
        }
        if (existing.getElements() == null
                || existing.getElements().length == 0) {
            // Designer seeds an empty GROUP_FOOTER band (8mm) for
            // every group; merging it under the subtotal printed a
            // blank gap between groups, breaking the table.
            return tableFooterBand(ctx, table, true, groupKey);
        }
        // The Cộng subtotal row belongs to the table geometry and
        // sits immediately under the detail rows; the authored
        // group footer (Ghi chú) follows below it, never above.
        JRDesignBand subtotal = tableFooterBand(ctx, table, true,
                groupKey);
        JRDesignBand merged = mergeBelow(subtotal, existing);
        merged.setSplitType(existing.getSplitType());
        if (subtotal.getPrintWhenExpression() != null) {
            // The authored note below must survive suppression of
            // a duplicate one-group subtotal: move the condition
            // onto the subtotal cells and let the note float up.
            merged.setPrintWhenExpression(null);
            for (Object element : merged.getElements()) {
                JRDesignElement jr = (JRDesignElement) element;
                if (jr.getKey() != null
                        && jr.getKey().startsWith("gsubtotal:")) {
                    jr.setPrintWhenExpression(
                            subtotal.getPrintWhenExpression());
                    jr.setRemoveLineWhenBlank(true);
                } else {
                    jr.setPositionType(PositionTypeEnum.FLOAT);
                }
            }
        }
        return merged;
    }

    /**
     * SUM/COUNT/DISTINCT_COUNT over an all-null group (empty
     * master-detail master) evaluates to null in Jasper and prints
     * a blank subtotal cell; a money/count total of nothing is 0.
     * AVERAGE/MIN/MAX/STDDEV/VARIANCE keep blank: no observation
     * is not zero.
     */
    private String coalesceAggregate(Ctx ctx,
                                     Map<String, Object> expr,
                                     String compiled) {
        String calculation = null;
        if ("VARIABLE".equals(str(expr.get("kind")))) {
            Map<String, Object> variable =
                    ctx.variablesByKey().get(str(expr.get("ref")));
            calculation = variable == null ? null
                    : str(variable.get("calculation"));
        } else if ("FUNCTION".equals(str(expr.get("kind")))) {
            calculation = str(expr.get("function"));
        }
        if (ReportAggregateMath.zeroWhenEmpty(calculation)) {
            return DOMAIN + "ReportMath.coalesce(" + compiled
                    + ", java.math.BigDecimal.ZERO)";
        }
        return compiled;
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
        Integer numericScale = ReportMath.patternScale(format);
        String effectiveExpression = format != null
                && DATE_FORMATS.contains(format)
                ? DOMAIN + "ReportMath.toUtilDate(" + expressionText
                        + ", " + (reportTimezone == null ? "null"
                                : literal(reportTimezone)) + ")"
                : numericScale != null
                        // Pre-round HALF_UP at the pattern scale:
                        // Jasper pattern formatting is HALF_EVEN
                        // and cannot be reconfigured, so the value
                        // reaching it must already be the displayed
                        // value (FE/Pageless/PDF one rounding).
                        ? DOMAIN + "ReportMath.round("
                                + expressionText + ", "
                                + numericScale + ")"
                        : expressionText;
        field.setExpression(expression(effectiveExpression));
        field.setX(x);
        field.setY(y);
        field.setWidth(width);
        field.setHeight(height);
        field.setStyleNameReference(style);
        if (source != null && str(source.get("key")) != null
                && field.getKey() == null) {
            field.setKey(str(source.get("key")));
        }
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
            field.setPattern(format.replace("[Red]", "")
                    .replace('"', '\''));
            // Default scale floor is 50% of the font size, still too wide
            // for a very large amount in a narrow column (tail clipped).
            field.getPropertiesMap().setProperty(
                    "net.sf.jasperreports.scale.font.step.limit", "0.3");
        }
        field.setHorizontalTextAlign(align(align));
        if (source != null && source.get("printWhen") != null) {
            field.setPrintWhenExpression(expression(
                    compilePrintWhen(map(source.get("printWhen")))));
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
        // TOC anchors resolve the printed page by element key
        // after the first fill; keys are authored identifiers,
        // never data values.
        if (source != null && str(source.get("key")) != null
                && element.getKey() == null) {
            element.setKey(str(source.get("key")));
        }
        if (source != null && source.get("printWhen") != null) {
            element.setPrintWhenExpression(expression(
                    compilePrintWhen(map(source.get("printWhen")))));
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
        CrosstabGeom geom = crosstabGeom(ctx, element, width);
        int headerHeight = geom.headerHeight();
        int cellHeight = geom.cellHeight();
        int rowHeaderWidth = geom.rowHeaderWidth();
        int cellWidth = geom.cellWidth();
        try {
            JRDesignCrosstab crosstab = new JRDesignCrosstab(ctx.design());
            JRDesignCrosstabDataset dataset =
                    new JRDesignCrosstabDataset();
            dataset.setIncrementType(IncrementTypeEnum.NONE);
            dataset.setResetType(DatasetResetTypeEnum.REPORT);
            dataset.setDataPreSorted(false);
            if (nativeTableElement != null && nativeDataset != null) {
                dataset.setDatasetRun(nativeDatasetRun(false));
            }
            crosstab.setDataset(dataset);
            crosstab.setRepeatColumnHeaders(true);
            crosstab.setRepeatRowHeaders(true);

            JRDesignCrosstabRowGroup rowGroup =
                    new JRDesignCrosstabRowGroup();
            rowGroup.setName("rowGroup");
            rowGroup.setWidth(rowHeaderWidth);
            rowGroup.setBucket(bucket(ctx, str(spec.get("rowField")),
                    orderValues(spec.get("rowOrder")), "rowGroup"));
            rowGroup.setHeader(cellContents(
                    textField("$V{rowGroup}", 0, 0, rowHeaderWidth,
                            cellHeight, "base", null, null, null),
                    true));
            rowGroup.setTotalPosition(totals
                    ? CrosstabTotalPositionEnum.END
                    : CrosstabTotalPositionEnum.NONE);
            rowGroup.setTotalHeader(cellContents(
                    staticText("Tổng", rowHeaderWidth, cellHeight,
                            true), true));
            crosstab.addRowGroup(rowGroup);

            JRDesignCrosstabColumnGroup colGroup =
                    new JRDesignCrosstabColumnGroup();
            colGroup.setName("columnGroup");
            colGroup.setHeight(headerHeight);
            colGroup.setBucket(bucket(ctx,
                    str(spec.get("columnField")),
                    orderValues(spec.get("columnOrder")),
                    "columnGroup"));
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
            measure.setCalculation(calculationEnum(aggregation, CalculationEnum.SUM));
            measure.setValueExpression(expression(
                    "COUNT".equals(aggregation)
                            ? "java.math.BigDecimal.ONE"
                            : "$F{" + str(spec.get("measureField"))
                                    + "}"));
            crosstab.addMeasure(measure);

            crosstab.addCell(crosstabCell(cellWidth, cellHeight,
                    null, null, format, false));
            if (totals) {
                crosstab.addCell(crosstabCell(cellWidth, cellHeight,
                        "rowGroup", null, format, true));
                crosstab.addCell(crosstabCell(cellWidth, cellHeight,
                        null, "columnGroup", format, true));
                crosstab.addCell(crosstabCell(cellWidth, cellHeight,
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

    /** Renderer-owned total authorised row count. Group-footer
     *  closing order uses it to recognise the final outermost
     *  group: detail -> Cộng -> Tổng cộng -> Ghi chú, while
     *  intermediate group notes stay with their own group. */
    public static final String TOTAL_ROWS_PARAMETER = "__total_rows";

    public static String groupCountParameter(String groupKey) {
        return "__group_count_"
                + String.valueOf(groupKey)
                        .replaceAll("[^A-Za-z0-9_]", "_");
    }

    private boolean isOutermostGroup(Ctx ctx, String groupKey) {
        List<Map<String, Object>> groups =
                list(ctx.definition().get("groups"));
        return !groups.isEmpty()
                && groupKey.equals(str(groups.get(0).get("key")));
    }

    /** Group key with null/blank coalesced: an empty customer is
     *  one group with one subtotal, never two same-labelled
     *  groups whose order differs between PDF and Pageless. */
    private static String groupKeyExpression(String field) {
        String ref = "$F{" + field + "}";
        return "(" + ref + " == null || String.valueOf(" + ref
                + ").isBlank() ? null : " + ref + ")";
    }

    static String emptyGroupLabel(Map<String, Object> definition) {
        String locale = definition == null ? ""
                : String.valueOf(definition.getOrDefault(
                        "locale", "vi-VN"));
        return locale.startsWith("en")
                ? "(No value)" : "(Không có giá trị)";
    }

    /** Declares renderer-filled hidden parameters for catalog elements. */
    private void addHiddenParameters(JasperDesign design,
                                     Map<String, Object> definition)
            throws JRException {
        for (String key : finalVariables) {
            addHidden(design, ReportFinalTotals.parameterName(key),
                    java.math.BigDecimal.class);
        }
        // COUNTIF printWhen: one renderer-filled hidden parameter
        // per distinct dataset-scope condition (ReportCountIf).
        int countIfCount = ReportCountIf.nodes(definition).size();
        for (int i = 0; i < countIfCount; i++) {
            addHidden(design, ReportCountIf.parameterName(i),
                    java.math.BigDecimal.class);
        }
        List<Map<String, Object>> groups =
                list(definition.get("groups"));
        if (!groups.isEmpty()) {
            addHidden(design,
                    groupCountParameter(str(groups.get(0).get("key"))),
                    Integer.class);
        }
        // PARITY28-B: own-group tables read their outermost
        // group count inside their subdataset too.
        for (Map<String, Object> table
                : ReportTableSemantics.tables(definition)) {
            List<Map<String, Object>> own =
                    ReportTableSemantics.groupsOf(definition, table);
            if (!own.isEmpty()) {
                String name = groupCountParameter(
                        str(own.get(0).get("key")));
                if (!design.getParametersMap().containsKey(name)) {
                    addHidden(design, name, Integer.class);
                }
            }
        }
        // S9 header suppress reads it even without groups.
        addHidden(design, TOTAL_ROWS_PARAMETER, Integer.class);
        Map<String, Object> nativeTable =
                nativeTableElement(definition);
        for (Map<String, Object> table
                : nativeTableElements(definition)) {
            addHidden(design, nativeRowsParameter(table),
                    java.util.Collection.class);
        }
        if (nativeTable != null) {
            // Renderer-owned authorised rows for the native table
            // subdataset; template authors cannot set hidden
            // parameters (allowlist in ReportParameters).
            // First-row values for native free bands (invoice
            // customer/invoiceCode in TITLE, grandTotal in
            // SUMMARY): typed like the dataset field they mirror
            // so formats and printWhen comparisons keep the field
            // contract. The renderer fills them from the first
            // authorised row, masked fields stripped to null.
            Map<String, String> fieldTypes = new LinkedHashMap<>();
            for (Map<String, Object> field : allDatasetFields(
                    map(definition.get("dataset")))) {
                fieldTypes.putIfAbsent(str(field.get("key")),
                        str(field.get("type")));
            }
            for (String field : nativeFirstRowFields) {
                addHidden(design, nativeFirstRowParameter(field),
                        valueClass(fieldTypes.get(field)));
            }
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
            } else if ("CHART".equals(type)) {
                addHidden(design, "__chartdata_" + key,
                        net.sf.jasperreports.engine.JRDataSource.class);
            } else if ("TOC".equals(type)) {
                addHidden(design, "__toc_" + key, java.util.Map.class);
            } else if ("SUBREPORT".equals(type)) {
                addHidden(design, "__sub_" + key,
                        net.sf.jasperreports.engine.JasperReport.class);
                addHidden(design, "__subdata_" + key,
                        net.sf.jasperreports.engine.JRDataSource.class);
                addHidden(design, "__subparams_" + key,
                        java.util.Map.class);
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

    /**
     * Anchor key for one TOC entry. Authored anchorKey wins;
     * the three default entries (overview/detail/summary) fall
     * back to the first element of TITLE/DETAIL/SUMMARY so a
     * TOC tile added before those bands had content still
     * prints real page numbers (paired C6: panel showed
     * "Không mốc" for every entry, PDF had no numbers).
     */
    public static String tocAnchorKey(Map<String, Object> definition,
                                      Map<String, Object> entry,
                                      int index) {
        String authored = str(entry.get("anchorKey"));
        if (authored != null && !authored.isBlank()) {
            return authored;
        }
        String[] bandTypes = {"TITLE", "DETAIL", "SUMMARY"};
        if (index < 0 || index >= bandTypes.length) {
            return null;
        }
        for (Map<String, Object> band : list(definition.get("bands"))) {
            if (!bandTypes[index].equals(str(band.get("type")))) {
                continue;
            }
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                String type = str(element.get("type"));
                if (!"TOC".equals(type) && !"PAGE_BREAK".equals(type)
                        && str(element.get("key")) != null) {
                    return str(element.get("key"));
                }
            }
        }
        return null;
    }

    /** TOC entries keyed by anchored element key: label+level
     *  for the PDF outline (bookmark) on the anchored element. */
    public static Map<String, Map<String, Object>> tocBookmarks(
            Map<String, Object> definition) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (Map<String, Object> element : allElements(definition)) {
            if (!"TOC".equals(str(element.get("type")))) {
                continue;
            }
            List<Map<String, Object>> entries =
                    list(map(element.get("toc")).get("entries"));
            for (int i = 0; i < entries.size(); i++) {
                String anchor = tocAnchorKey(definition,
                        entries.get(i), i);
                if (anchor != null) {
                    out.putIfAbsent(anchor, entries.get(i));
                }
            }
        }
        return out;
    }

    /** Background watermark band (page.watermark / forced sample mark). */
    private void applyWatermark(JasperDesign design,
                                Map<String, Object> definition) {
        Map<String, Object> page = map(definition.get("page"));
        String watermark = str(page.get("watermark"));
        boolean guilloche = ReportPageBackground.isGuilloche(page);
        if (!guilloche && (watermark == null || watermark.isBlank())) {
            return;
        }
        JRDesignBand background = new JRDesignBand();
        background.setHeight(design.getPageHeight()
                - design.getTopMargin() - design.getBottomMargin());
        if (guilloche) {
            ReportPageBackground.addGuilloche(background,
                    design.getColumnWidth(), background.getHeight(),
                    ReportPageBackground.color(page));
        }
        if (watermark == null || watermark.isBlank()) {
            design.setBackground(background);
            return;
        }
        // Canvas/Pageless watermark is diagonal (-24deg) and
        // faint; the PDF printed it horizontal and darker, so
        // preview and print disagreed (case04). Rasterise the
        // same diagonal through ReportRotatedText.
        JRDesignStaticText text = new JRDesignStaticText();
        text.setText(watermark);
        text.setX(0);
        text.setY(background.getHeight() / 2 - 30);
        text.setWidth(design.getColumnWidth());
        // L68: shrink-to-fit so an authored watermark never
        // prints silently truncated (42pt clipped portrait at
        // ~13 chars). Bold uppercase averages ~1.0em per char
        // in the embedded font; below the 10pt floor the text
        // wraps inside a taller band instead of clipping.
        double fit = design.getColumnWidth()
                / (double) Math.max(1, watermark.length());
        float fontSize = (float) Math.max(10,
                Math.min(52, fit));
        int lines = Math.max(1, (int) Math.ceil(
                watermark.length() * fontSize
                        / Math.max(1, design.getColumnWidth())));
        text.setHeight(Math.max(60,
                lines * (int) Math.ceil(fontSize * 1.4)));
        text.setY(Math.max(0, background.getHeight() / 2
                - text.getHeight() / 2));
        JRDesignImage raster = new JRDesignImage(design);
        raster.setExpression(expression(DOMAIN
                + "ReportRotatedText.renderText("
                + literal(watermark) + ", null, -24, "
                + text.getWidth() + ", " + text.getHeight()
                + ", \"\", " + fontSize + "f, true, false, "
                + literal("#e6ebf1") + ", "
                + literal("CENTER") + ")"));
        raster.setScaleImage(
                net.sf.jasperreports.engine.type.ScaleImageEnum
                        .FILL_FRAME);
        raster.setOnErrorType(OnErrorTypeEnum.BLANK);
        int boundsWidth = ReportRotatedText.boundsWidthPt(
                text.getWidth(), text.getHeight(), -24);
        int boundsHeight = ReportRotatedText.boundsHeightPt(
                text.getWidth(), text.getHeight(), -24);
        raster.setX(text.getX()
                - (boundsWidth - text.getWidth()) / 2);
        raster.setY(Math.max(0, text.getY()
                - (boundsHeight - text.getHeight()) / 2));
        raster.setWidth(boundsWidth);
        raster.setHeight(boundsHeight);
        background.addElement(raster);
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
        // G2 batch E (case03): an authored footer label with no
        // total column still prints its footer row (blank-form
        // "Cong" line); a blank label stays the explicit opt-out.
        String labelKey = "groupFooterExpression".equals(prop)
                ? "groupFooterLabel" : "footerLabel";
        String labelText = str(map(map(tableElement.get("table"))
                .get(labelKey)).get("text"));
        if (labelText != null && !labelText.isBlank()) {
            return true;
        }
        if ("footerExpression".equals(prop)
                && ReportTableSemantics.carryEnabled(tableElement)
                && !ReportTableSemantics.carryColumnKeys(
                        tableElement).isEmpty()) {
            return true;
        }
        return list(map(tableElement.get("table")).get("columns")).stream()
                .anyMatch(c -> c.get(prop) != null
                        && !Boolean.FALSE.equals(c.get("visible"))
                        && !Boolean.TRUE.equals(c.get("dynamic")));
    }

    /** G2 batch E: a label-only footer row is not a grand total,
     *  so it must not suppress the one-group subtotal. */
    private boolean hasFooterExpression(
            Map<String, Object> tableElement, String prop) {
        return list(map(tableElement.get("table")).get("columns"))
                .stream().anyMatch(c -> c.get(prop) != null
                        && !Boolean.FALSE.equals(c.get("visible"))
                        && !Boolean.TRUE.equals(c.get("dynamic")));
    }

    /**
     * Compiles an expression, rewriting references to final-total
     * variables to their precomputed hidden parameter so a percentage
     * denominator is the true report total at any band.
     */
    private String compileExpr(Map<String, Object> expr) {
        return bindFinalTotals(expressions.compile(
                bindNativeFirstRow(expr)));
    }

    private String compileExpr(Map<String, Object> expr,
                               java.util.function.Function<
                                       Map<String, Object>, String>
                                       aggregateResolver) {
        return bindFinalTotals(expressions.compile(
                bindNativeFirstRow(expr), aggregateResolver));
    }

    /**
     * QA28-C-4: an authored printWhen must compile to Boolean.
     * The designer Fx editor builds CONDITIONAL(cond, then,
     * else) with string-literal branches ("Đạt"/"Chưa đạt" by
     * default, "true"/"false" when typed); compiling that
     * verbatim made Jasper cast String to Boolean at fill and
     * the export failed with a generic error. Literal branches
     * lower positionally: affirmative then / negative else (or
     * any other literal pair) prints when cond holds, the
     * inverted pair prints when it does not, boolean-literal
     * branches keep their values. Every other shape goes
     * through ReportMath.truthy.
     */
    private String compilePrintWhen(Map<String, Object> expr) {
        // Dataset-scope COUNTIF binds to its precomputed hidden
        // parameter before any first-row rebinding: the condition
        // reads every authorised row, never the first row.
        expr = ReportCountIf.rewrite(expr, countIfDefinition);
        if (expr != null
                && "CONDITIONAL".equals(str(expr.get("kind")))) {
            List<Map<String, Object>> args = list(expr.get("args"));
            if (args.size() == 3
                    && "LITERAL".equals(str(args.get(1).get("kind")))
                    && "LITERAL".equals(str(args.get(2).get("kind")))) {
                Object thenValue = args.get(1).get("value");
                Object elseValue = args.get(2).get("value");
                Boolean thenBool = booleanLiteral(thenValue);
                Boolean elseBool = booleanLiteral(elseValue);
                String cond = "Boolean.TRUE.equals("
                        + compileExpr(args.get(0)) + ")";
                if (thenBool != null && elseBool != null) {
                    return "(" + cond + " ? " + thenBool
                            + " : " + elseBool + ")";
                }
                if (isNegativeLiteral(thenValue)
                        && isAffirmativeLiteral(elseValue)) {
                    return "(!" + cond + ")";
                }
                return "(" + cond + ")";
            }
        }
        return DOMAIN + "ReportMath.truthy("
                + compileExpr(expr) + ")";
    }

    private static Boolean booleanLiteral(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof Number number) {
            return number.doubleValue() != 0;
        }
        if (value instanceof String text) {
            return switch (text.trim()
                    .toLowerCase(java.util.Locale.ROOT)) {
                case "true" -> Boolean.TRUE;
                case "false" -> Boolean.FALSE;
                default -> null;
            };
        }
        return null;
    }

    private static boolean isAffirmativeLiteral(Object value) {
        return value instanceof String text
                && java.util.Set.of("true", "1", "yes", "có",
                        "co", "đạt", "dat", "hiện", "hien",
                        "show", "print", "in")
                        .contains(text.trim()
                                .toLowerCase(java.util.Locale.ROOT));
    }

    private static boolean isNegativeLiteral(Object value) {
        return value instanceof String text
                && java.util.Set.of("false", "0", "no", "không",
                        "khong", "chưa đạt", "chua dat", "ẩn",
                        "an", "hide")
                        .contains(text.trim()
                                .toLowerCase(java.util.Locale.ROOT));
    }

    /**
     * Native free bands run on the one empty main row, so a FIELD
     * reference there (element expression or printWhen) is rebound
     * to the first-row hidden parameter for that field. Done on
     * the expression AST, not the compiled string, so an authored
     * literal containing "$F{...}" is never rewritten. Outside a
     * native free band the expression is returned untouched:
     * table/group cells keep reading the subdataset row.
     */
    private Map<String, Object> bindNativeFirstRow(
            Map<String, Object> expr) {
        if (!nativeFreeBand || expr == null
                || nativeFirstRowFields.isEmpty()) {
            return expr;
        }
        if ("FIELD".equals(str(expr.get("kind")))
                && nativeFirstRowFields.contains(
                        str(expr.get("ref")))) {
            Map<String, Object> bound =
                    new LinkedHashMap<>(expr);
            bound.put("kind", "PARAMETER");
            bound.put("ref", nativeFirstRowParameter(
                    str(expr.get("ref"))));
            return bound;
        }
        List<Map<String, Object>> args = list(expr.get("args"));
        if (args.isEmpty()) {
            return expr;
        }
        Map<String, Object> copy = new LinkedHashMap<>(expr);
        List<Map<String, Object>> boundArgs = new ArrayList<>();
        for (Map<String, Object> arg : args) {
            boundArgs.add(bindNativeFirstRow(arg));
        }
        copy.put("args", boundArgs);
        return copy;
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

    // ---------------------------------------------------------------
    // Native Jasper table adapter (spike 2026-12-26).
    //
    // The designer IR stays canonical. When table.engine=NATIVE the
    // table element compiles to JasperReports' own table component
    // over a subdataset fed only with the authorised rows parameter;
    // title/page/summary bands stay in the main report (one empty
    // main row), group header/footer bands become native group rows,
    // and the content-aware width solver still owns column widths.
    // Free bands are document-level: a FIELD, {{placeholder}} or
    // printWhen field read there (invoice customer/invoiceCode in
    // TITLE, grandTotal in SUMMARY) binds to a renderer-supplied
    // first-row hidden parameter (__first_<field>), because the
    // empty main row would otherwise print blank. Semantics the
    // component cannot express fail closed here instead of silently
    // falling back to the flatten compiler.
    // ---------------------------------------------------------------

    /** Every native table element in band order (mục A:
     *  multiple tables, each with its own subdataset). */
    public static List<Map<String, Object>> nativeTableElements(
            Map<String, Object> definition) {
        List<Map<String, Object>> found = new ArrayList<>();
        for (Map<String, Object> band
                : list(definition == null ? null
                        : definition.get("bands"))) {
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                if (!"TABLE".equals(str(element.get("type")))) {
                    continue;
                }
                if (ReportTableEngine.ofTable(
                        map(element.get("table")))
                        != ReportTableEngine.NATIVE) {
                    continue;
                }
                found.add(element);
            }
        }
        return found;
    }

    public static Map<String, Object> nativeTableElement(
            Map<String, Object> definition) {
        List<Map<String, Object>> all =
                nativeTableElements(definition);
        return all.isEmpty() ? null : all.get(0);
    }

    public static boolean isNativeTable(
            Map<String, Object> definition) {
        return nativeTableElement(definition) != null;
    }

    public static String nativeRowsParameter(
            Map<String, Object> tableElement) {
        return "__native_rows_"
                + String.valueOf(tableElement.get("key"))
                        .replaceAll("[^A-Za-z0-9_]", "_");
    }

    /** Hidden parameter carrying one first-row field value into
     *  native free bands; renderer-filled only. */
    public static String nativeFirstRowParameter(String fieldKey) {
        return "__first_" + fieldKey;
    }

    /** Bands lowered as native free bands on the empty main row. */
    private static final java.util.Set<String> NATIVE_FREE_BANDS =
            java.util.Set.of("TITLE", "PAGE_HEADER", "PAGE_FOOTER",
                    "SUMMARY", "NO_DATA");

    /**
     * Declared dataset fields read by native free bands, in
     * first-use order: band/element printWhen, element expression
     * and TEXT {{placeholder}} references (containers recursed;
     * chart/sparkline/map aggregate over all rows through their
     * own renderer data, so only their printWhen counts). Empty
     * when the definition has no native table. The compiler
     * declares one hidden parameter per field and rewrites those
     * reads to it; the renderer supplies the first authorised
     * row's values, masked fields stripped to null. Undeclared
     * field references are not collected: nativeFreeBand refuses
     * them instead of silently printing blank.
     */
    public static java.util.Set<String> nativeFirstRowFields(
            Map<String, Object> definition) {
        java.util.Set<String> out =
                new java.util.LinkedHashSet<>();
        if (definition == null
                || nativeTableElement(definition) == null) {
            return out;
        }
        java.util.Set<String> declared =
                new java.util.LinkedHashSet<>();
        for (Map<String, Object> field : allDatasetFields(
                map(definition.get("dataset")))) {
            if (str(field.get("key")) != null) {
                declared.add(str(field.get("key")));
            }
        }
        for (Map<String, Object> band
                : list(definition.get("bands"))) {
            if ("DETAIL".equals(str(band.get("type")))) {
                // Elements beside a native table and the table
                // printWhen read the first row like free bands.
                for (Map<String, Object> element
                        : list(band.get("elements"))) {
                    collectDeclaredFieldRefs(
                            map(element.get("printWhen")),
                            declared, out);
                    if (!"TABLE".equals(str(element.get("type")))) {
                        collectNativeFreeElementFields(element,
                                declared, out);
                    }
                }
                continue;
            }
            if (!NATIVE_FREE_BANDS.contains(str(band.get("type")))) {
                continue;
            }
            collectDeclaredFieldRefs(map(band.get("printWhen")),
                    declared, out);
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                collectNativeFreeElementFields(element, declared,
                        out);
            }
        }
        return out;
    }

    private static void collectDeclaredFieldRefs(
            Map<String, Object> expr,
            java.util.Set<String> declared,
            java.util.Set<String> out) {
        java.util.Set<String> refs =
                new java.util.LinkedHashSet<>();
        collectExpressionFieldRefs(expr, refs);
        for (String ref : refs) {
            if (declared.contains(ref)) {
                out.add(ref);
            }
        }
    }

    private static void collectNativeFreeElementFields(
            Map<String, Object> element,
            java.util.Set<String> declared,
            java.util.Set<String> out) {
        String type = str(element.get("type"));
        collectDeclaredFieldRefs(map(element.get("printWhen")),
                declared, out);
        if (java.util.Set.of("TABLE", "MATRIX", "CROSSTAB",
                        "SUBREPORT")
                .contains(type)) {
            // Aggregate elements read authorised rows through
            // their own datasetRun/hidden parameters; only their
            // printWhen binds to the first row.
            return;
        }
        if ("CONTAINER".equals(type)) {
            List<Map<String, Object>> children =
                    list(map(element.get("container"))
                            .get("children"));
            if (children.isEmpty()) {
                children = list(map(element.get("container"))
                        .get("elements"));
            }
            for (Map<String, Object> child : children) {
                collectNativeFreeElementFields(child, declared,
                        out);
            }
            return;
        }
        if (java.util.Set.of("CHART", "SPARKLINE", "MAP")
                .contains(type)) {
            // Aggregate/catalog elements read every authorised row
            // through renderer-supplied data, never the first row.
            return;
        }
        collectDeclaredFieldRefs(map(element.get("expression")),
                declared, out);
        if ("TEXT".equals(type)) {
            for (String ref : ReportPlaceholder.fields(
                    str(element.get("text")))) {
                if (declared.contains(ref)) {
                    out.add(ref);
                }
            }
        }
    }

    private String nativeDatasetName() {
        return "__native_table_"
                + String.valueOf(nativeTableElement.get("key"))
                        .replaceAll("[^A-Za-z0-9_]", "_");
    }

    private JRDesignDatasetRun nativeDatasetRun(boolean returnValues) {
        JRDesignDatasetRun run = new JRDesignDatasetRun();
        run.setDatasetName(nativeDatasetName());
        // Security fence: the only data source expression the
        // adapter ever emits is the renderer-owned authorised-rows
        // parameter. No connection, query, scriptlet or URL can be
        // reached from a template definition.
        run.setDataSourceExpression(expression(
                "new net.sf.jasperreports.engine.data"
                        + ".JRMapCollectionDataSource($P{"
                        + nativeRowsParameter(nativeTableElement)
                        + "})"));
        for (net.sf.jasperreports.engine.JRParameter parameter
                : nativeDataset.getParametersList()) {
            if (parameter.isSystemDefined()) {
                continue;
            }
            JRDesignDatasetParameter pass =
                    new JRDesignDatasetParameter();
            pass.setName(parameter.getName());
            pass.setExpression(expression(
                    "$P{" + parameter.getName() + "}"));
            try {
                run.addParameter(pass);
            } catch (JRException e) {
                throw new IllegalStateException(
                        "REPORT_NATIVE_TABLE: không truyền được tham số"
                                + " xuống bảng native", e);
            }
        }
        if (returnValues) {
            for (Map<String, Object> variable
                    : list(nativeDefinition.get("variables"))) {
                String key = str(variable.get("key"));
                if (key == null
                        || !nativeDataset.getVariablesMap()
                                .containsKey(key)
                        || !nativeDesign.getVariablesMap()
                                .containsKey(key)) {
                    continue;
                }
                DesignReturnValue back = new DesignReturnValue();
                back.setFromVariable(key);
                back.setToVariable(key);
                back.setCalculation(CalculationEnum.NOTHING);
                run.addReturnValue(back);
            }
        }
        return run;
    }

    private void addNativeDataset(Ctx ctx,
                                  Map<String, Object> definition,
                                  ReportDependencyGraph graph)
            throws JRException {
        nativeDefinition = definition;
        nativeDesign = ctx.design();
        JRDesignDataset dataset = new JRDesignDataset(false);
        dataset.setName(nativeDatasetName());
        java.util.Set<String> required = graph.requiredFields();
        java.util.Set<String> groupFields = new java.util.HashSet<>();
        for (Map<String, Object> group
                : list(definition.get("groups"))) {
            groupFields.add(str(group.get("field")));
        }
        for (Map<String, Object> field
                : allDatasetFields(map(definition.get("dataset")))) {
            String key = str(field.get("key"));
            if (!required.contains(key)
                    && !groupFields.contains(key)
                    && !ReportTableSemantics.hasOwnDataset(
                            nativeTableElement)) {
                continue;
            }
            JRDesignField jr = new JRDesignField();
            jr.setName(key);
            jr.setValueClass(valueClass(str(field.get("type"))));
            dataset.addField(jr);
        }
        if (!dataset.getFieldsMap().containsKey("__zebraIndex")) {
            JRDesignField jr = new JRDesignField();
            jr.setName("__zebraIndex");
            jr.setValueClass(Integer.class);
            dataset.addField(jr);
        }
        if (map(definition.get("dataset")).get("detail") instanceof Map
                && !dataset.getFieldsMap()
                        .containsKey("__detailEmpty")) {
            JRDesignField jr = new JRDesignField();
            jr.setName("__detailEmpty");
            jr.setValueClass(Boolean.class);
            dataset.addField(jr);
        }
        // Parameters: copy the main design's declared + hidden
        // parameters (final totals, group count, catalog images) so
        // table expressions resolve identically; the rows parameter
        // and the free-band first-row parameters stay main-only
        // (table cells read the subdataset row, never row one).
        for (net.sf.jasperreports.engine.JRParameter parameter
                : ctx.design().getParametersList()) {
            if (parameter.isSystemDefined()
                    || parameter.getName().equals(
                            nativeRowsParameter(
                                    nativeTableElement))
                    || (parameter.getName().startsWith("__first_")
                            && nativeFirstRowFields.contains(
                                    parameter.getName()
                                            .substring(8)))) {
                continue;
            }
            JRDesignParameter copy = new JRDesignParameter();
            copy.setName(parameter.getName());
            copy.setValueClass(parameter.getValueClass());
            copy.setForPrompting(false);
            dataset.addParameter(copy);
        }
        addNativeSortFields(dataset, definition);
        addNativeGroups(dataset, definition);
        addNativeVariables(dataset, definition, graph);
        nativeDataset = dataset;
        ctx.design().addDataset(dataset);
    }

    private void addNativeSortFields(JRDesignDataset dataset,
                                     Map<String, Object> definition)
            throws JRException {
        java.util.Set<String> emitted = new java.util.HashSet<>();
        Map<String, Object> datasetDef = map(definition.get("dataset"));
        if (ReportGroupMerge.hasMergeGroup(definition)) {
            Map<String, String> declared = new LinkedHashMap<>();
            for (Map<String, Object> sort
                    : list(datasetDef.get("sort"))) {
                declared.putIfAbsent(str(sort.get("field")),
                        str(sort.get("direction")));
            }
            for (Map<String, Object> group
                    : ReportGroupMerge.groups(definition)) {
                String field = str(group.get("field"));
                if (field == null || !emitted.add(field)
                        || !dataset.getFieldsMap().containsKey(field)) {
                    continue;
                }
                addAliasSortField(dataset, field,
                        declared.get(field));
            }
        }
        for (Map<String, Object> sort : list(datasetDef.get("sort"))) {
            String field = str(sort.get("field"));
            if (field == null || !emitted.add(field)
                    || !dataset.getFieldsMap().containsKey(field)) {
                continue;
            }
            addAliasSortField(dataset, field,
                    str(sort.get("direction")));
        }
        // R7 BLIND-07: no implicit code-column tie-breaker;
        // equal declared keys keep original (insertion) order,
        // matching the resolver. The createdAt alias sort below
        // runs on a hidden field so Jasper draws no sort glyph
        // over the authored header.
        if (dataset.getFieldsMap().containsKey("createdAt")
                && emitted.add("createdAt")) {
            addTieSortField(dataset, "createdAt");
        }
    }

    private void addTieSortField(JRDesignDataset dataset,
                                 String key) throws JRException {
        addAliasSortField(dataset, key, "ASC");
    }

    /**
     * QA28-B-1: every native subdataset sort runs on the hidden
     * alias field __tie_<field> (renderer copies the value),
     * never on the column field itself. A sort field named like
     * a table column makes Jasper draw its interactive sort
     * header over our header cell: on REPEAT pages the authored
     * label ("Mã KH", "Mã hợp đồng") was replaced by the sort
     * glyph U+E001 alone. Declared and group sorts used the
     * real field name; only the tie-breaker was aliased.
     */
    private void addAliasSortField(JRDesignDataset dataset,
                                   String key, String direction)
            throws JRException {
        String alias = "__tie_" + key;
        for (net.sf.jasperreports.engine.JRSortField sort
                : dataset.getSortFields()) {
            if (alias.equals(sort.getName())) {
                alias = "__tie2_" + key;
                break;
            }
        }
        if (!dataset.getFieldsMap().containsKey(alias)) {
            JRDesignField field = new JRDesignField();
            field.setName(alias);
            field.setValueClass(dataset.getFieldsMap().get(key)
                    .getValueClass());
            dataset.addField(field);
        }
        JRDesignSortField jr = new JRDesignSortField();
        jr.setName(alias);
        jr.setType(SortFieldTypeEnum.FIELD);
        jr.setOrder("DESC".equals(direction)
                ? SortOrderEnum.DESCENDING
                : SortOrderEnum.ASCENDING);
        dataset.addSortField(jr);
    }

    private void addNativeGroups(JRDesignDataset dataset,
                                 Map<String, Object> definition)
            throws JRException {
        List<Map<String, Object>> bands = list(definition.get("bands"));
        List<Map<String, Object>> groups =
                list(definition.get("groups"));
        boolean masterDetail = map(map(definition.get("dataset"))
                .get("detail")) instanceof Map;
        for (Map<String, Object> group : groups) {
            JRDesignGroup jr = new JRDesignGroup();
            jr.setName(str(group.get("key")));
            // Same coalesced key as the flatten compiler: null
            // and blank are one empty group with one subtotal,
            // never two same-labelled groups.
            jr.setExpression(expression(groupKeyExpression(
                    str(group.get("field")))));
            String policy = groupPageBreakPolicy(group, definition,
                    groups);
            jr.setStartNewPage("NEW_PAGE_PER_GROUP".equals(policy));
            jr.setKeepTogether("KEEP_TOGETHER".equals(policy));
            Map<String, Object> headerBand = groupBand(bands,
                    "GROUP_HEADER", str(group.get("key")));
            Map<String, Object> footerBand = groupBand(bands,
                    "GROUP_FOOTER", str(group.get("key")));
            // Column header repeats through the table component
            // itself; the authored master/group header repeats only
            // under the same contract as the flatten compiler.
            boolean bandRepeat = headerBand != null
                    && Boolean.TRUE.equals(
                            headerBand.get("repeatOnNewPage"));
            jr.setReprintHeaderOnEachPage(
                    !ReportGroupMerge.isMergeGroup(group)
                            && (bandRepeat
                                    || (!masterDetail
                                            && !Boolean.FALSE.equals(
                                                    group.get(
                                                            "repeatHeader")))));
            boolean keepWithPrevious = footerBand == null
                    || !Boolean.FALSE.equals(
                            footerBand.get("keepWithPrevious"));
            jr.setPreventOrphanFooter(keepWithPrevious);
            // S9 native orphan keep (QA4-06/B1): the flatten
            // compiler reserved header + orphan rows + footer;
            // native reserved only authored header + 1 detail,
            // so a group header could strand at a page bottom
            // once the column header and subtotal row printed.
            // Reserve every row that must start together, even
            // without an authored header band (subtotal-only
            // groups still must not strand one detail row).
            if (headerBand == null
                    || !Boolean.FALSE.equals(
                            headerBand.get("keepWithNext"))) {
                int orphanRows = Math.max(1, rowCount(
                        nativeTableElement, "detail",
                        "minRowsAtPageStart", 1));
                int minHeight = bandHeightPt(headerBand, 0)
                        + ("REPEAT".equals(headerMode(
                                nativeTableElement))
                                ? rowHeightPt(nativeTableElement,
                                        "header") : 0)
                        + orphanRows * rowHeightPt(
                                nativeTableElement, "detail")
                        + (keepWithPrevious
                                ? Math.max(bandHeightPt(
                                                footerBand, 0),
                                        rowHeightPt(
                                                nativeTableElement,
                                                "groupFooter"))
                                : 0);
                jr.setMinHeightToStartNewPage(
                        Math.max(1, minHeight));
            }
            dataset.addGroup(jr);
        }
        // Column header under the authored master block: the
        // native component prints columnHeader before groupHeader,
        // which would put the column header above "Khách hàng"
        // and never repeat it for the next master. A synthetic
        // innermost group on the same field carries only the
        // column header (reprint on each page), mirroring the
        // flatten compiler's synthetic group; the authored group
        // keeps its own repeat contract.
        boolean authoredHeader = bands.stream().anyMatch(b ->
                "GROUP_HEADER".equals(str(b.get("type"))));
        if (authoredHeader && !groups.isEmpty()
                && "REPEAT".equals(headerMode(nativeTableElement))) {
            Map<String, Object> innermost =
                    groups.get(groups.size() - 1);
            String name = "__colhdr_" + str(innermost.get("key"));
            while (dataset.getGroupsMap().containsKey(name)) {
                name = name + "_";
            }
            JRDesignGroup synthetic = new JRDesignGroup();
            synthetic.setName(name);
            synthetic.setExpression(expression(
                    groupKeyExpression(
                            str(innermost.get("field")))));
            synthetic.setReprintHeaderOnEachPage(true);
            synthetic.setStartNewPage(false);
            synthetic.setKeepTogether(false);
            synthetic.setPreventOrphanFooter(false);
            synthetic.setMinHeightToStartNewPage(
                    rowHeightPt(nativeTableElement, "header")
                            + Math.max(1, rowCount(
                                    nativeTableElement, "detail",
                                    "minRowsAtPageStart", 1))
                                    * rowHeightPt(
                                            nativeTableElement,
                                            "detail"));
            dataset.addGroup(synthetic);
            nativeColumnHeaderGroup = name;
        }
    }

    private JRDesignVariable designVariable(
            Map<String, Object> variable) {
        JRDesignVariable jr = new JRDesignVariable();
        jr.setName(str(variable.get("key")));
        jr.setValueClass(BigDecimal.class);
        jr.setCalculation(calculationEnum(str(variable.get("calculation")),
                CalculationEnum.NOTHING));
        jr.setExpression(expression(
                compileExpr(map(variable.get("expression")))));
        setAggregateInitial(jr, str(variable.get("calculation")));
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
                case "REPORT" ->
                        jr.setIncrementType(IncrementTypeEnum.REPORT);
                case "PAGE" ->
                        jr.setIncrementType(IncrementTypeEnum.PAGE);
                case "GROUP" -> {
                    jr.setIncrementType(IncrementTypeEnum.GROUP);
                    jr.setIncrementGroup(
                            str(variable.get("incrementGroup")));
                }
                default -> jr.setIncrementType(IncrementTypeEnum.NONE);
            }
        }
        return jr;
    }

    private void addNativeVariables(JRDesignDataset dataset,
                                    Map<String, Object> definition,
                                    ReportDependencyGraph graph)
            throws JRException {
        java.util.Set<String> required = graph.requiredVariables();
        Map<String, Map<String, Object>> byKey =
                new LinkedHashMap<>();
        for (Map<String, Object> variable
                : list(definition.get("variables"))) {
            byKey.putIfAbsent(str(variable.get("key")), variable);
        }
        java.util.Set<String> emitted = new java.util.HashSet<>();
        for (String key : graph.variableEvaluationOrder()) {
            if (byKey.containsKey(key) && required.contains(key)
                    && emitted.add(key)) {
                dataset.addVariable(designVariable(byKey.get(key)));
            }
        }
        for (Map<String, Object> variable : byKey.values()) {
            if (required.contains(str(variable.get("key")))
                    && emitted.add(str(variable.get("key")))) {
                dataset.addVariable(designVariable(variable));
            }
        }
        List<Map<String, Object>> groups =
                list(definition.get("groups"));
        if (!groups.isEmpty()
                && ReportGroupMerge.hasMergeGroup(definition)) {
            String name = "__mergeSegmentCount";
            while (dataset.getVariablesMap().containsKey(name)) {
                name = name + "_";
            }
            JRDesignVariable segment = new JRDesignVariable();
            segment.setName(name);
            segment.setValueClass(Integer.class);
            segment.setCalculation(CalculationEnum.COUNT);
            segment.setExpression(expression("1"));
            segment.setInitialValueExpression(expression("0"));
            segment.setResetType(ResetTypeEnum.GROUP);
            segment.setResetGroup(str(groups.get(
                    groups.size() - 1).get("key")));
            dataset.addVariable(segment);
            mergeSegmentVariable = name;
        }
    }

    private record NativeNode(String key, int start, int end,
                              int widthPt,
                              StandardBaseColumn column,
                              ReportColumnLayout.Leaf leaf,
                              Map<String, Object> columnDef,
                              ReportColumnLayout.Span span,
                              List<NativeNode> children) {
        boolean isLeaf() {
            return children.isEmpty();
        }
    }

    private List<NativeNode> nativeLeafNodes(Ctx ctx,
                                             Map<String, Object> table,
                                             ReportTableLayout.Parsed parsed) {
        Map<String, Map<String, Object>> byKey = columnsByKey(parsed);
        List<NativeNode> leaves = new ArrayList<>();
        int sttWidth = pt(parsed.rowNumberMm());
        if (sttWidth > 0) {
            StandardColumn column = new StandardColumn();
            column.setWidth(sttWidth);
            leaves.add(new NativeNode("__stt", 0, 1, sttWidth,
                    column, null, null, null, List.of()));
        }
        int originX = 0;
        for (ReportColumnLayout.Leaf leaf : parsed.result().leaves()) {
            CellGeom geom = geom(originX, sttWidth, leaf.xMm(),
                    leaf.widthMm());
            StandardColumn column = new StandardColumn();
            column.setWidth(geom.width());
            int index = leaves.size();
            leaves.add(new NativeNode(leaf.key(), index, index + 1,
                    geom.width(), column, leaf, byKey.get(leaf.key()),
                    null, List.of()));
        }
        return leaves;
    }

    private List<NativeNode> nativeRange(List<NativeNode> leaves,
                                         int start, int end,
                                         List<ReportColumnLayout.Span> spans,
                                         int sttOffset) {
        List<NativeNode> out = new ArrayList<>();
        int cursor = start;
        while (cursor < end) {
            ReportColumnLayout.Span chosen = null;
            int chosenStart = -1;
            int chosenEnd = -1;
            for (ReportColumnLayout.Span span : spans) {
                int spanStart = sttOffset;
                int spanEnd = sttOffset;
                for (int i = sttOffset; i < leaves.size(); i++) {
                    ReportColumnLayout.Leaf leaf =
                            leaves.get(i).leaf();
                    if (leaf.xMm() < span.xMm() - 0.01) {
                        spanStart = i + 1;
                    }
                    if (leaf.xMm() + leaf.widthMm()
                            <= span.xMm() + span.widthMm() + 0.01) {
                        spanEnd = i + 1;
                    }
                }
                if (spanStart != cursor || spanEnd <= spanStart
                        || spanEnd > end) {
                    continue;
                }
                // Equal-range nested groups (FG2 case 10:
                // Chenh lech > Thua > Thieu over the same
                // leaves) arrive post-order, deepest first;
                // the tree level must match span depth or the
                // table component rejects every header height.
                if (chosen == null || spanEnd > chosenEnd
                        || (spanEnd == chosenEnd
                                && span.depth()
                                        < chosen.depth())) {
                    chosen = span;
                    chosenStart = spanStart;
                    chosenEnd = spanEnd;
                }
            }
            if (chosen == null) {
                out.add(leaves.get(cursor));
                cursor++;
                continue;
            }
            List<ReportColumnLayout.Span> rest =
                    new ArrayList<>(spans);
            rest.remove(chosen);
            List<NativeNode> children = nativeRange(leaves,
                    chosenStart, chosenEnd, rest, sttOffset);
            int width = children.stream()
                    .mapToInt(NativeNode::widthPt).sum();
            StandardColumnGroup group = new StandardColumnGroup();
            group.setWidth(width);
            for (NativeNode child : children) {
                group.addColumn(child.column());
            }
            out.add(new NativeNode(chosen.key(), chosenStart,
                    chosenEnd, width, group, null, null, chosen,
                    children));
            cursor = chosenEnd;
        }
        return out;
    }

    private NativeNode nativeWrap(String key,
                                  List<NativeNode> children) {
        int width = children.stream()
                .mapToInt(NativeNode::widthPt).sum();
        StandardColumnGroup group = new StandardColumnGroup();
        group.setWidth(width);
        for (NativeNode child : children) {
            group.addColumn(child.column());
        }
        return new NativeNode(key,
                children.isEmpty() ? 0 : children.get(0).start(),
                children.isEmpty() ? 0
                        : children.get(children.size() - 1).end(),
                width, group, null, null, null, children);
    }


    /** Dark header band divider: internal column boundaries
     *  print as slate verticals inset from the band's top and
     *  bottom edges. Full-height slate verticals tick through
     *  the edge rows and break full-page OCR header
     *  segmentation; no verticals at all also breaks it
     *  (measured psm6 0/6 solid band, 6/6 inset dividers at
     *  200/300dpi). Only the default border is redrawn this
     *  way; authored border colour/edges keep the frame. */
    private boolean darkHeaderDivider(TableStyle style,
                                      Map<String, Object> column) {
        if (!"GRID".equals(style.borderPreset())
                || style.borderColorAuthored()) {
            return false;
        }
        Map<String, Object> headerCell = column == null
                ? Map.of()
                : ReportTableLayout.cellDef(column, "headerCell");
        if (headerCell.get("borderColor") != null
                || headerCell.get("borderEdges") != null) {
            return false;
        }
        Color band = headerCell.get("backgroundColor") != null
                ? color(headerCell.get("backgroundColor"), "#ffffff")
                : style.headerBackground();
        return relativeLuminance(band) < 0.35;
    }

    private JRDesignLine headerDivider(TableStyle style, int x,
                                       int y, int height) {
        JRDesignLine line = new JRDesignLine();
        line.setX(x);
        line.setY(y + 2);
        line.setWidth(1);
        line.setHeight(Math.max(1, height - 4));
        line.getLinePen().setLineWidth(style.borderWidthPt());
        line.getLinePen().setLineColor(style.borderColor());
        line.setKey("thead:__divider");
        return line;
    }

    private DesignCell nativeCell(JRDesignElement element, int height) {
        DesignCell cell = new DesignCell();
        cell.setHeight(Math.max(1, height));
        cell.setStyleNameReference("base");
        if (element != null) {
            element.setX(0);
            // Keep authored y: footer spacing offsets the text
            // inside a taller cell. Inner pens stay: the merge
            // post-process and XLSX/DOCX border detection read the
            // print text box, and the cell pens coincide with it.
            cell.addElement(element);
            if (element instanceof JRDesignTextElement text) {
                cell.getLineBox().copyTopPen(
                        text.getLineBox().getTopPen());
                cell.getLineBox().copyBottomPen(
                        text.getLineBox().getBottomPen());
                cell.getLineBox().copyLeftPen(
                        text.getLineBox().getLeftPen());
                cell.getLineBox().copyRightPen(
                        text.getLineBox().getRightPen());
            } else if (element instanceof JRDesignImage image) {
                cell.getLineBox().copyTopPen(
                        image.getLineBox().getTopPen());
                cell.getLineBox().copyBottomPen(
                        image.getLineBox().getBottomPen());
                cell.getLineBox().copyLeftPen(
                        image.getLineBox().getLeftPen());
                cell.getLineBox().copyRightPen(
                        image.getLineBox().getRightPen());
            }
        }
        return cell;
    }

    private DesignCell nativeBlankCell(Ctx ctx,
                                       Map<String, Object> table,
                                       TableStyle style, CellRole role,
                                       int width, int height,
                                       boolean first, boolean last,
                                       Map<String, Object> column) {
        JRDesignStaticText blank = new JRDesignStaticText();
        blank.setText("");
        blank.setX(0);
        blank.setY(role == CellRole.FOOTER
                ? pt(style.footerSpacingMm()) : 0);
        blank.setWidth(width);
        blank.setHeight(height);
        blank.setStyleNameReference("base");
        applyTableCell(blank, style, role, first, last,
                column == null ? null
                        : str(column.get("verticalAlign")), column);
        return nativeCell(blank, role == CellRole.FOOTER
                ? height + pt(style.footerSpacingMm()) : height);
    }

    private String nativeFooterVariable(Ctx ctx,
                                        Map<String, Object> aggregate,
                                        String resetGroupKey) {
        return nativeFooterVariable(ctx, aggregate, resetGroupKey,
                null);
    }

    private String nativeFooterVariable(Ctx ctx,
                                        Map<String, Object> aggregate,
                                        String resetGroupKey,
                                        Integer displayScale) {
        String function = str(aggregate.get("function"));
        List<Map<String, Object>> args = list(aggregate.get("args"));
        String argument = args.isEmpty() ? "null"
                : compileExpr(args.get(0));
        if ("SUM".equals(function) && displayScale != null
                && !args.isEmpty()) {
            argument = DOMAIN + "ReportMath.round(" + argument
                    + ", " + displayScale + ")";
        }
        String cacheKey = function + "(" + argument + ")@"
                + (resetGroupKey == null ? "REPORT" : resetGroupKey);
        String existing = nativeFooterVariables.get(cacheKey);
        if (existing != null) {
            return "$V{" + existing + "}";
        }
        String base = "footer_"
                + String.valueOf(function)
                        .toLowerCase(java.util.Locale.ROOT)
                + "_" + argument.replaceAll("[^A-Za-z0-9_]", "_");
        if (base.length() > 56) {
            base = base.substring(0, 56);
        }
        String name = base;
        int suffix = 2;
        while (nativeDataset.getVariablesMap().containsKey(name)) {
            name = base + "_" + suffix;
            suffix++;
        }
        JRDesignVariable variable = new JRDesignVariable();
        variable.setName(name);
        variable.setValueClass(BigDecimal.class);
        variable.setCalculation(calculationEnum(function, CalculationEnum.SUM));
        variable.setExpression(expression(argument));
        setAggregateInitial(variable, function);
        if (resetGroupKey != null
                && nativeDataset.getGroupsMap()
                        .containsKey(resetGroupKey)) {
            variable.setResetType(ResetTypeEnum.GROUP);
            variable.setResetGroup(resetGroupKey);
        } else {
            variable.setResetType(ResetTypeEnum.REPORT);
        }
        try {
            nativeDataset.addVariable(variable);
        } catch (JRException e) {
            throw new IllegalStateException(
                    "REPORT_NATIVE_TABLE: không tạo được biến tổng"
                            + " trong subdataset", e);
        }
        nativeFooterVariables.put(cacheKey, name);
        return "$V{" + name + "}";
    }

    private String nativeRowNumberExpression(Ctx ctx,
                                             Map<String, Object> table) {
        Map<String, Object> rowNumber = map(map(table.get("table"))
                .get("rowNumber"));
        String group = lastGroupKey(ctx);
        if (!"GROUP".equals(str(rowNumber.get("scope")))
                || group == null) {
            return "$V{REPORT_COUNT}";
        }
        String name = "__rownum_"
                + String.valueOf(table.get("key"))
                        .replaceAll("[^A-Za-z0-9_]", "_");
        if (!nativeDataset.getVariablesMap().containsKey(name)) {
            JRDesignVariable variable = new JRDesignVariable();
            variable.setName(name);
            variable.setValueClass(BigDecimal.class);
            variable.setCalculation(CalculationEnum.COUNT);
            variable.setExpression(
                    expression("java.math.BigDecimal.ONE"));
            variable.setInitialValueExpression(
                    expression("java.math.BigDecimal.ZERO"));
            variable.setResetType(ResetTypeEnum.GROUP);
            variable.setResetGroup(group);
            try {
                nativeDataset.addVariable(variable);
            } catch (JRException e) {
                throw new IllegalStateException(
                        "REPORT_NATIVE_TABLE: không tạo được biến"
                                + " số thứ tự nhóm", e);
            }
        }
        return "$V{" + name + "}";
    }

    /** Solved native header geometry: one height per column-group
     *  depth plus the leaf row. Every root-to-leaf stack sums to
     *  {@code totalHeight} (uncovered leaves/STT take the whole
     *  stack), which is what the table component validates and
     *  what tiles the header rectangle with no holes. */
    private record NativeHeaderGeometry(int[] depthHeights,
            int totalHeight) {
    }

    private NativeHeaderGeometry nativeHeaderGeometry(
            Map<String, Object> table,
            ReportTableLayout.Parsed parsed) {
        int groupDepth = parsed.result().spans().stream()
                .mapToInt(span -> span.depth() + 1).max().orElse(0);
        int[] depthLines = new int[groupDepth];
        for (ReportColumnLayout.Span span
                : parsed.result().spans()) {
            depthLines[span.depth()] = Math.max(
                    depthLines[span.depth()], span.headerLines());
        }
        int groupRowHeight = rowHeightPt(table, "groupHeader");
        int[] depthHeights = new int[groupDepth];
        int total = 0;
        for (int d = 0; d < groupDepth; d++) {
            depthHeights[d] = Math.max(
                    Math.max(1, depthLines[d])
                            * ReportFlowLayout.tableRowLineHeightPt(
                                    table, "groupHeader"),
                    ReportFlowLayout.rowMinHeightPt(
                            table, "groupHeader"));
            total += depthHeights[d];
        }
        int headerLines = parsed.result().leaves().stream()
                .mapToInt(ReportColumnLayout.Leaf::headerLines)
                .max().orElse(1);
        total += Math.max(headerLines
                        * ReportFlowLayout.tableRowLineHeightPt(
                                table, "header"),
                ReportFlowLayout.rowMinHeightPt(table, "header"));
        if (ReportTableSemantics.broughtForward(table)) {
            total += rowHeightPt(table, "footer");
        }
        return new NativeHeaderGeometry(depthHeights, total);
    }

    private DesignCell nativeHeaderCell(Ctx ctx,
                                        Map<String, Object> table,
                                        TableStyle style,
                                        NativeNode node,
                                        int leafCount,
                                        ReportTableLayout.Parsed parsed,
                                        NativeHeaderGeometry geometry,
                                        int coveredAbove) {
        if (node.span() != null) {
            ReportColumnLayout.Span span = node.span();
            int height = geometry.depthHeights()[span.depth()];
            String text = "ELLIPSIS".equals(span.headerWrapMode())
                    ? ellipsizeLabel(span.label(), span.widthMm(),
                            parsed.cellPaddingMm())
                    : span.label() == null ? "" : span.label();
            JRDesignTextField label = stretchText(text, 0, 0,
                    node.widthPt(), height, "base", span.align(),
                    null, style.headerBold());
            label.setKey("thead:__span:" + span.key());
            label.setTextAdjust("SCALE_FONT".equals(
                    span.headerWrapMode())
                    ? net.sf.jasperreports.engine.type
                            .TextAdjustEnum.SCALE_FONT
                    : net.sf.jasperreports.engine.type
                            .TextAdjustEnum.CUT_TEXT);
            applyTableCell(label, style, CellRole.HEADER,
                    node.start() == 0, node.end() >= leafCount);
            label.setFontSize((float) span.headerFontPt());
            DesignCell spanCell = nativeCell(label, height);
            if (node.start() > 0
                    && darkHeaderDivider(style, null)) {
                spanCell.addElement(
                        headerDivider(style, 0, 0, height));
            }
            return spanCell;
        }
        int height = geometry.totalHeight() - coveredAbove;
        if (node.leaf() == null) {
            String text = str(map(map(table.get("table"))
                    .get("rowNumber")).get("label"));
            JRDesignTextField label = stretchText(
                    text == null || text.isBlank() ? "STT" : text,
                    0, 0, node.widthPt(), height, "base", "CENTER",
                    null, style.headerBold());
            label.setKey("thead:__stt");
            label.setTextAdjust(net.sf.jasperreports.engine.type
                    .TextAdjustEnum.CUT_TEXT);
            applyTableCell(label, style, CellRole.HEADER, true,
                    leafCount <= 1, null,
                    commonHeaderColumn(table));
            return nativeCell(label, height);
        }
        Map<String, Object> column = node.columnDef();
        String wrap = ReportTableLayout.headerWrapMode(column);
        if (wrap == null) {
            throw new IllegalArgumentException(
                    "REPORT_TABLE_HEADER_WRAP_MODE: "
                            + column.get("headerWrapMode"));
        }
        String headerText = "ELLIPSIS".equals(wrap)
                ? ellipsizeLabel(str(column.get("label")),
                        node.leaf().widthMm(),
                        ReportTableLayout.cellPaddingMm(column,
                                parsed.cellPaddingMm()))
                : str(column.get("label")) == null
                        ? "" : str(column.get("label"));
        String headerAlign = str(column.get("headerAlign")) == null
                ? "CENTER" : str(column.get("headerAlign"));
        JRDesignTextField label = stretchText(headerText, 0, 0,
                node.widthPt(), height, "base", headerAlign, null,
                style.headerBold());
        label.setTextAdjust("SCALE_FONT".equals(wrap)
                ? net.sf.jasperreports.engine.type
                        .TextAdjustEnum.SCALE_FONT
                : net.sf.jasperreports.engine.type
                        .TextAdjustEnum.CUT_TEXT);
        label.setKey("thead:" + node.key());
        applyTableCell(label, style, CellRole.HEADER,
                node.start() == 0, node.end() >= leafCount,
                str(column.get("verticalAlign")), column);
        label.setFontSize((float) node.leaf().headerFontPt());
        if (!ReportTableSemantics.broughtForward(table)) {
            DesignCell leafCell = nativeCell(label, height);
            if (node.start() > 0
                    && darkHeaderDivider(style, column)) {
                leafCell.addElement(
                        headerDivider(style, 0, 0, height));
            }
            return leafCell;
        }
        int broughtHeight = rowHeightPt(table, "footer");
        label.setHeight(Math.max(1, height - broughtHeight));
        DesignCell cell = nativeCell(label, height);
        cell.addElement(nativeBroughtElement(ctx, table, style,
                node, leafCount, height - broughtHeight,
                broughtHeight));
        return cell;
    }

    /**
     * PARITY28-B native "Mang sang" cell element under the
     * repeating column header: cumulative carry through the
     * previous page (header evaluation precedes this page's
     * detail rows), hidden on page 1 via REPORT_COUNT.
     */
    private JRDesignTextField nativeBroughtElement(Ctx ctx,
            Map<String, Object> table, TableStyle style,
            NativeNode node, int leafCount, int y, int height) {
        Map<String, Object> column = node.columnDef();
        boolean carry = column != null
                && ReportTableSemantics.carryColumnKeys(table)
                        .contains(node.key());
        JRDesignTextField field;
        if (node.start() == 0) {
            field = stretchText(ReportTableSemantics
                    .broughtForwardLabel(table), 0, y,
                    node.widthPt(), height, "base", "LEFT", null,
                    style.footerBold());
        } else if (carry) {
            boolean masked = ctx.tainted().contains("subtotal:"
                    + str(table.get("key")) + "." + node.key());
            field = textField(masked ? "\"***\""
                    : coalesceAggregate(ctx, carryAggregate(column),
                            compileExpr(carryAggregate(column),
                                    aggregate ->
                                            nativeFooterVariable(
                                                    ctx, aggregate,
                                                    null,
                                                    ReportMath.patternScale(
                                                            str(column.get(
                                                                    "format")))))),
                    0, y, node.widthPt(), height, "base",
                    masked ? null : str(column.get("format")),
                    str(column.get("align")), null);
        } else {
            field = stretchText("", 0, y, node.widthPt(), height,
                    "base", "LEFT", null, false);
        }
        field.setKey("carrybf:" + node.key());
        field.setPrintWhenExpression(expression(
                "$V{REPORT_COUNT} != null"
                        + " && $V{REPORT_COUNT}.intValue() > 0"));
        applyTableCell(field, style, CellRole.FOOTER,
                node.start() == 0, node.end() >= leafCount,
                column == null ? null
                        : str(column.get("verticalAlign")), column);
        return field;
    }

    /** Image detail cell (contentType=IMAGE): same gated image
     *  source as the IMAGE element (data URI / bytes only, never
     *  URL/path), RETAIN_SHAPE inside the cell frame, cell pens
     *  copied from the text-cell contract so grid borders match. */
    private JRDesignImage imageCellElement(Ctx ctx,
            Map<String, Object> tableElement,
            Map<String, Object> column, TableStyle style,
            int x, int y, int width, int height,
            String styleName, boolean first, boolean last) {
        String compiled = compileExpr(
                map(column.get("expression")));
        JRDesignImage image = imageElement(ctx, tableElement, x, y,
                width, height, styleName,
                DOMAIN + "ReportImageSource.toRenderable("
                        + compiled + ")",
                ScaleImageEnum.RETAIN_SHAPE,
                str(column.get("align")) == null ? "CENTER"
                        : str(column.get("align")),
                str(column.get("verticalAlign")) == null
                        ? "MIDDLE"
                        : str(column.get("verticalAlign")), null);
        JRDesignTextField frame = textField("\"\"", x, y, width,
                height, styleName, null, null, null);
        applyTableCell(frame, style, CellRole.DETAIL, first, last,
                str(column.get("verticalAlign")), column);
        image.getLineBox().copyTopPen(
                frame.getLineBox().getTopPen());
        image.getLineBox().copyBottomPen(
                frame.getLineBox().getBottomPen());
        image.getLineBox().copyLeftPen(
                frame.getLineBox().getLeftPen());
        image.getLineBox().copyRightPen(
                frame.getLineBox().getRightPen());
        image.getLineBox().setLeftPadding(
                frame.getLineBox().getLeftPadding());
        image.getLineBox().setRightPadding(
                frame.getLineBox().getRightPadding());
        image.getLineBox().setTopPadding(
                frame.getLineBox().getTopPadding());
        image.getLineBox().setBottomPadding(
                frame.getLineBox().getBottomPadding());
        return image;
    }

    /** Summary-first-row clone for a native detail cell that
     *  carries no conditional partition of its own (STT):
     *  base prints on rows after the first, the styled clone
     *  on the first row (__zebraIndex 0). */
    private void addSummaryClone(DesignCell cell,
            JRDesignTextField field,
            Map<String, Object> summary) {
        String first = "$F{__zebraIndex} != null"
                + " && $F{__zebraIndex} == 0";
        String existing = field.getPrintWhenExpression() == null
                ? null : field.getPrintWhenExpression().getText();
        JRDesignTextField styled =
                (JRDesignTextField) field.clone();
        applyConditionalStyle(styled, summary);
        styled.setPrintWhenExpression(expression(existing == null
                ? first : "(" + existing + ") && (" + first + ")"));
        field.setPrintWhenExpression(expression(existing == null
                ? "!(" + first + ")"
                : "(" + existing + ") && !(" + first + ")"));
        cell.addElement(styled);
    }

    private DesignCell nativeDetailCell(Ctx ctx,
                                        Map<String, Object> table,
                                        TableStyle style,
                                        NativeNode node,
                                        int leafCount,
                                        ReportTableLayout.Parsed parsed,
                                        String detailStyle) {
        int height = rowHeightPt(table, "detail");
        if (node.leaf() == null) {
            JRDesignTextField stt = textField(
                    nativeRowNumberExpression(ctx, table), 0, 0,
                    node.widthPt(), height, detailStyle, "#,##0",
                    "CENTER", table);
            stt.setKey(ReportGroupMerge.DETAIL_KEY_PREFIX + "__stt");
            applyTableCell(stt, style, CellRole.DETAIL, true,
                    leafCount <= 1, null,
                    commonHeaderColumn(table));
            DesignCell sttCell = nativeCell(stt, height);
            Map<String, Object> sttSummary = summaryRowOf(table);
            if (sttSummary != null) {
                addSummaryClone(sttCell, stt, sttSummary);
            }
            return sttCell;
        }
        Map<String, Object> column = node.columnDef();
        boolean masked = ctx.tainted().contains("column:"
                + str(table.get("key")) + "." + node.key())
                || ctx.tainted().contains("field:" + node.key());
        if (!masked && "IMAGE".equals(
                str(column.get("contentType")))) {
            JRDesignImage image = imageCellElement(ctx, table,
                    column, style, 0, 0, node.widthPt(), height,
                    detailStyle, node.start() == 0,
                    node.end() >= leafCount);
            image.setKey(ReportGroupMerge.DETAIL_KEY_PREFIX
                    + node.key());
            DesignCell imageCell = nativeCell(image, height);
            Map<String, Object> imageSummary =
                    summaryRowOf(table);
            if (imageSummary != null
                    && imageSummary.get("backgroundColor")
                            != null) {
                String first = "$F{__zebraIndex} != null"
                        + " && $F{__zebraIndex} == 0";
                JRDesignImage styled =
                        (JRDesignImage) image.clone();
                styled.setMode(ModeEnum.OPAQUE);
                styled.setBackcolor(color(
                        imageSummary.get("backgroundColor"),
                        "#ffffff"));
                styled.setPrintWhenExpression(
                        expression(first));
                image.setPrintWhenExpression(
                        expression("!(" + first + ")"));
                imageCell.addElement(styled);
            }
            return imageCell;
        }
        String expressionText = masked ? "\"***\""
                : compileExpr(map(column.get("expression")));
        if (!masked && ReportTableSemantics.TOKEN_BREAK.equals(
                str(column.get("tokenPolicy")))) {
            int chars = Math.max(4, (int) (node.leaf().widthMm()
                    / 1.9));
            expressionText = DOMAIN + "ReportMath.breakToken("
                    + expressionText + ", " + chars + ")";
        }
        if (!masked && "ELLIPSIS".equals(
                ReportTableLayout.wrapMode(column))
                && str(column.get("format")) == null) {
            int maxChars = ellipsisMaxChars(node.leaf().widthMm()
                    - ReportTableLayout.cellPaddingMm(column,
                            parsed.cellPaddingMm()));
            expressionText = DOMAIN + "ReportMath.ellipsis("
                    + expressionText + ", " + maxChars + ")";
        }
        JRDesignTextField field = textField(expressionText, 0, 0,
                node.widthPt(), height, detailStyle,
                masked ? null : str(column.get("format")),
                str(column.get("align")), table);
        applyWrapMode(field, column);
        if (!masked) {
            applyEvaluationTime(ctx, field,
                    map(column.get("expression")));
        }
        applyTableCell(field, style, CellRole.DETAIL,
                node.start() == 0, node.end() >= leafCount,
                str(column.get("verticalAlign")), column);
        // PARITY28-B conditional style is applied below as a
        // printWhen clone: a JR conditional style on a native
        // table cell evaluates in the main (empty) dataset,
        // never the subdataset row, so it would never fire.
        Map<String, String> mergeColumns =
                ReportGroupMerge.mergeColumnsByKey(ctx.definition());
        String mergeGroup = mergeColumns.get(node.key());
        if (mergeGroup != null) {
            int mergeLevel = -1;
            List<Map<String, Object>> groupDefs =
                    list(ctx.definition().get("groups"));
            for (int i = 0; i < groupDefs.size(); i++) {
                if (mergeGroup.equals(str(groupDefs.get(i)
                        .get("key")))) {
                    mergeLevel = i;
                }
            }
            if (!masked) {
                String empty = emptyGroupLabel(ctx.definition());
                field.setExpression(expression(
                        "(" + expressionText + " == null || String"
                                + ".valueOf(" + expressionText
                                + ").isBlank() ? " + literal(empty)
                                + " : String.valueOf("
                                + expressionText + "))"));
                field.setPattern(null);
            }
            // Native table has no dynamic rowSpan: repeated-value
            // suppression plus the existing print post-process is
            // the measured hybrid; the differential oracle decides
            // whether that is acceptable or a reject reason.
            field.setKey(ReportGroupMerge.MERGE_KEY_PREFIX
                    + node.key() + ":" + mergeGroup + ":"
                    + mergeLevel);
            field.setPrintRepeatedValues(true);
            if (mergeSegmentVariable != null) {
                field.setPrintWhenExpression(expression(
                        "$V{" + mergeSegmentVariable + "} == null"
                                + " || $V{" + mergeSegmentVariable
                                + "}.intValue() <= 1"));
            } else {
                field.setPrintRepeatedValues(false);
            }
            field.getLineBox().getTopPen().setLineWidth(0f);
            field.getLineBox().getBottomPen().setLineWidth(0f);
        } else {
            field.setKey(ReportGroupMerge.DETAIL_KEY_PREFIX
                    + node.key());
        }
        DesignCell cell = nativeCell(field, height);
        Map<String, Object> conditional = masked ? null
                : ReportTableSemantics.conditionalOf(column);
        Map<String, Object> negative = masked ? null
                : negativeRedConditional(column);
        Map<String, Object> summary = masked ? null
                : summaryRowOf(table);
        // PrintWhen-clone partitions: a JR conditional style on
        // a native table cell evaluates in the main (empty)
        // dataset, never the subdataset row, so conditional /
        // negative-red / summary-first-row / zebra all lower to
        // clones keyed on the row. Style precedence inside a
        // partition: zebra background, then summary row, then
        // authored conditional, then negative red. Zebra only
        // partitions when no conditional/negative is authored
        // (legacy behaviour); the summary row still composes
        // with zebra on the remaining rows.
        boolean zebraDim = style.zebra() && conditional == null
                && negative == null;
        if (conditional != null || negative != null
                || summary != null || zebraDim) {
            String cond = conditional == null ? null
                    : "java.lang.Boolean.TRUE.equals("
                            + expressions.compile(map(conditional
                                    .get("expression"))) + ")";
            String neg = negative == null ? null
                    : "java.lang.Boolean.TRUE.equals("
                            + expressions.compile(map(negative
                                    .get("expression"))) + ")";
            String sum = summary == null ? null
                    : "$F{__zebraIndex} != null"
                            + " && $F{__zebraIndex} == 0";
            String zeb = zebraDim
                    ? "$F{__zebraIndex} != null"
                            + " && $F{__zebraIndex} % 2 == 1"
                    : null;
            String[] dims = {sum, cond, neg, zeb};
            java.util.List<Integer> present =
                    new java.util.ArrayList<>();
            for (int d = 0; d < dims.length; d++) {
                if (dims[d] != null) {
                    present.add(d);
                }
            }
            String existing = field.getPrintWhenExpression()
                    == null ? null
                    : field.getPrintWhenExpression().getText();
            int combos = 1 << present.size();
            for (int mask = 0; mask < combos; mask++) {
                boolean[] on = new boolean[dims.length];
                java.util.List<String> literals =
                        new java.util.ArrayList<>();
                for (int b = 0; b < present.size(); b++) {
                    int d = present.get(b);
                    on[d] = (mask & (1 << b)) != 0;
                    literals.add(on[d] ? "(" + dims[d] + ")"
                            : "!(" + dims[d] + ")");
                }
                JRDesignTextField target = mask == 0 ? field
                        : (JRDesignTextField) field.clone();
                if (zebraDim) {
                    target.setMode(ModeEnum.OPAQUE);
                    target.setBackcolor(on[3] ? style.evenRow()
                            : style.oddRow());
                }
                if (on[0]) {
                    applyConditionalStyle(target, summary);
                }
                if (on[1]) {
                    applyConditionalStyle(target,
                            map(conditional.get("style")));
                }
                if (on[2]) {
                    target.setForecolor(
                            color("#FF0000", "#FF0000"));
                }
                String when = String.join(" && ", literals);
                target.setPrintWhenExpression(expression(
                        existing == null ? when
                                : "(" + existing + ") && ("
                                        + when + ")"));
                if (mask != 0) {
                    cell.addElement(target);
                }
            }
        }
        if (column.get("rowSpan") instanceof Number n
                && n.intValue() > 1) {
            // S4 fail-closed: print-once-per-block is not a
            // merged cell (no rowspan border/merge in any
            // format); refuse instead of silently hiding
            // values on the covered rows.
            throw new IllegalArgumentException(
                    "REPORT_TABLE_SPAN_UNSUPPORTED: gộp hàng"
                            + " ô chi tiết chưa hỗ trợ; dùng"
                            + " nhóm gom dòng hoặc nhóm cột");
        }
        return cell;
    }

    /** Default grand-total label when footerLabel is absent;
     *  mirror of FE grandTotalLabel messages. */
    public static String defaultGrandTotalLabel(
            Map<String, Object> definition) {
        String locale = definition == null ? null
                : str(definition.get("locale"));
        return locale != null && locale.startsWith("en")
                ? "Grand total" : "TỔNG CỘNG";
    }

    /** G2 P2 mirror of FE footerLabelSpan: authored colSpan
     *  is exact; absent colSpan auto-spans leading columns
     *  before the first total column (never trapped in the
     *  narrow STT column splitting Cong), all columns when
     *  no total, 1 when the first column is a total. Absent
     *  label text spans 0. */
    public static int footerLabelSpan(
            java.util.List<ReportColumnLayout.Leaf> leaves,
            Map<String, Map<String, Object>> byKey,
            Map<String, Object> footerLabel, String totalProp) {
        if (leaves.isEmpty()) {
            return 0;
        }
        if (footerLabel == null || footerLabel.isEmpty()) {
            // Canvas/Pageless promise a default grand-total
            // label when the author never set footerLabel
            // (wizard total, FG5-F C2/FG3: PDF printed the
            // number alone). Group subtotal has no such
            // promise and stays label-less.
            if (!"footerExpression".equals(totalProp)) {
                return 0;
            }
        } else if (str(footerLabel.get("text")) == null
                || str(footerLabel.get("text")).isBlank()) {
            return 0;
        }
        if (footerLabel != null
                && footerLabel.get("colSpan")
                        instanceof Number n) {
            return Math.max(1, Math.min(leaves.size(),
                    n.intValue()));
        }
        for (int i = 0; i < leaves.size(); i++) {
            Map<String, Object> column =
                    byKey.get(leaves.get(i).key());
            if (column != null && column.get(totalProp) != null) {
                return Math.max(1, i);
            }
        }
        return leaves.size();
    }

    /** Top-level column-group leaf ranges [start, end) in
     *  leaf order; nested children flatten to their leaves.
     *  A group whose leaves are not contiguous still reports
     *  its outer range (the native table cannot split it). */
    public static java.util.List<int[]> topColumnGroupRanges(
            java.util.List<ReportColumnLayout.Leaf> leaves,
            Object columnGroups) {
        java.util.List<int[]> ranges = new java.util.ArrayList<>();
        if (!(columnGroups instanceof java.util.List<?> groups)) {
            return ranges;
        }
        Map<String, Integer> index = new java.util.HashMap<>();
        for (int i = 0; i < leaves.size(); i++) {
            index.put(leaves.get(i).key(), i);
        }
        for (Object item : groups) {
            java.util.List<String> keys = new java.util.ArrayList<>();
            collectGroupLeafKeys(item, keys);
            int start = Integer.MAX_VALUE;
            int end = -1;
            for (String key : keys) {
                Integer i = index.get(key);
                if (i != null) {
                    start = Math.min(start, i);
                    end = Math.max(end, i + 1);
                }
            }
            if (end > start) {
                ranges.add(new int[] {start, end});
            }
        }
        return ranges;
    }

    private static void collectGroupLeafKeys(Object node,
            java.util.List<String> keys) {
        if (node instanceof String key) {
            keys.add(key);
        } else if (node instanceof Map<?, ?> group
                && group.get("children")
                        instanceof java.util.List<?> children) {
            for (Object child : children) {
                collectGroupLeafKeys(child, keys);
            }
        }
    }

    /** True when a label span ending at {@code span} cuts a
     *  top-level column group in two (FG2 case 10/14: the
     *  native table refused the whole export). */
    public static boolean footerLabelCutsColumnGroup(int span,
            java.util.List<ReportColumnLayout.Leaf> leaves,
            Object columnGroups) {
        for (int[] range : topColumnGroupRanges(leaves,
                columnGroups)) {
            if (range[0] < span && span < range[1]) {
                return true;
            }
        }
        return false;
    }

    /** Auto-span clamped to a top-level column-group
     *  boundary: an absent colSpan must never make export
     *  refuse a definition validate accepted (FG2 case
     *  10/14, footerLabel "Cong" auto-spanning into the
     *  first column group). The label shrinks to the group
     *  start, keeping the group header and every total
     *  column intact; 0 when the first group starts at the
     *  first leaf (validator refuses that shape). An
     *  authored colSpan stays exact and is the validator's
     *  to refuse when it cuts a group. Mirror of FE
     *  footerLabelSpan. */
    public static int footerLabelSpan(
            java.util.List<ReportColumnLayout.Leaf> leaves,
            Map<String, Map<String, Object>> byKey,
            Map<String, Object> footerLabel, String totalProp,
            Object columnGroups) {
        int span = footerLabelSpan(leaves, byKey, footerLabel,
                totalProp);
        if (span <= 0 || (footerLabel != null
                && footerLabel.get("colSpan")
                        instanceof Number)) {
            return span;
        }
        for (int[] range : topColumnGroupRanges(leaves,
                columnGroups)) {
            if (range[0] < span && span < range[1]) {
                return range[0];
            }
        }
        return span;
    }

    private int nativeFooterRowHeight(Ctx ctx,
                                      Map<String, Object> table,
                                      boolean groupFooter,
                                      String resetGroupKey,
                                      int labelWidthPt) {
        String key = groupFooter ? "group:" + resetGroupKey
                : "grand";
        Integer cached = nativeFooterRowHeights.get(key);
        if (cached != null) {
            return cached;
        }
        int base = rowHeightPt(table,
                groupFooter ? "groupFooter" : "footer");
        int height = base;
        if (labelWidthPt > 0) {
            Map<String, Object> footerLabel = map(map(
                    table.get("table")).get(groupFooter
                            ? "groupFooterLabel" : "footerLabel"));
            String labelText = footerLabel == null ? null
                    : str(footerLabel.get("text"));
            if (labelText == null && !groupFooter) {
                labelText = defaultGrandTotalLabel(
                        ctx.definition());
            }
            double labelWidthMm = labelWidthPt * 25.4 / 72.0;
            String estimate = (labelText == null ? "" : labelText)
                    + (groupFooter ? " 12345678901234567890" : "");
            int lines = ReportColumnLayout.headerLines(estimate,
                    labelWidthMm, 2.8);
            if (groupFooter && resetGroupKey != null) {
                var synthetic = ctx.contentProfile().getOrDefault(
                        str(table.get("key")), Map.of())
                        .get("__group_label:" + resetGroupKey);
                if (synthetic != null) {
                    lines = Math.max(lines, (int) Math.ceil(
                            synthetic.desiredMm()
                                    / Math.max(1, labelWidthMm)));
                }
            }
            height = Math.max(base, lines * base);
        }
        nativeFooterRowHeights.put(key, height);
        return height;
    }

    private DesignCell nativeFooterCell(Ctx ctx,
                                        Map<String, Object> table,
                                        TableStyle style,
                                        NativeNode node,
                                        int leafCount,
                                        boolean groupFooter,
                                        String resetGroupKey) {
        int height = nativeFooterRowHeight(ctx, table, groupFooter,
                resetGroupKey, 0);
        String prop = groupFooter
                ? "groupFooterExpression" : "footerExpression";
        boolean carryValue = !groupFooter
                && "PAGE".equals(footerMode(table))
                && ReportTableSemantics.carryColumnKeys(table)
                        .contains(node.key());
        boolean carrySubset = !groupFooter
                && "PAGE".equals(footerMode(table))
                && !ReportTableSemantics.carryOf(table).isEmpty();
        if (node.leaf() == null || node.columnDef() == null
                || (node.columnDef().get(prop) == null
                        && !carryValue)
                || (carrySubset && !carryValue)) {
            return nativeBlankCell(ctx, table, style, groupFooter ? CellRole.GROUP_FOOTER : CellRole.FOOTER,
                    node.widthPt(), height,
                    node.start() == 0,
                    node.end() >= leafCount, node.columnDef());
        }
        Map<String, Object> column = node.columnDef();
        boolean masked = ctx.tainted().contains(
                (groupFooter ? "groupsubtotal:" : "subtotal:")
                        + str(table.get("key")) + "." + node.key());
        boolean pageCarry = !groupFooter
                && "PAGE".equals(footerMode(table))
                && "VARIABLE".equals(str(
                        map(column.get(prop)).get("kind")));
        int spacing = pt(style.footerSpacingMm());
        Map<String, Object> footerExpr = column.get(prop) != null
                ? map(column.get(prop)) : carryAggregate(column);
        JRDesignTextField field = textField(
                masked ? "\"***\""
                        : coalesceAggregate(ctx, footerExpr,
                                pageCarry
                                        ? expressions.compile(
                                                footerExpr)
                                        : compileExpr(
                                                footerExpr,
                                                aggregate ->
                                                        nativeFooterVariable(
                                                                ctx,
                                                                aggregate,
                                                                resetGroupKey,
                                                                ReportMath.patternScale(
                                                                        str(column.get(
                                                                                "format")))))),
                0, spacing, node.widthPt(), height, "base",
                masked ? null : str(column.get("format")),
                str(column.get("align")), null);
        applyWrapMode(field, column);
        if (!groupFooter && "PAGE".equals(footerMode(table))) {
            field.setEvaluationTime(EvaluationTimeEnum.PAGE);
        }
        String prefix = groupFooter
                ? "gsubtotal:" + resetGroupKey + ":"
                        + nativeGroupLevel(ctx, resetGroupKey) + ":"
                : "tfoot:";
        field.setKey(prefix + node.key());
        applyTableCell(field, style, groupFooter ? CellRole.GROUP_FOOTER : CellRole.FOOTER,
                node.start() == 0, node.end() >= leafCount,
                str(column.get("verticalAlign")), column);
        return nativeCell(field, height + spacing);
    }

    private DesignCell nativeFooterLabelCell(Ctx ctx,
                                             Map<String, Object> table,
                                             TableStyle style,
                                             NativeNode node,
                                             int leafCount,
                                             boolean groupFooter,
                                             String resetGroupKey) {
        int height = nativeFooterRowHeight(ctx, table, groupFooter,
                resetGroupKey, node.widthPt());
        Map<String, Object> footerLabel = map(map(
                table.get("table")).get(groupFooter
                        ? "groupFooterLabel" : "footerLabel"));
        String labelText = footerLabel == null ? null
                : str(footerLabel.get("text"));
        if (labelText == null && !groupFooter) {
            labelText = defaultGrandTotalLabel(
                    ctx.definition());
        }
        if (!groupFooter
                && ReportTableSemantics.pageTotal(table)
                && ReportTableSemantics.carryOf(table)
                        .get("pageTotal") instanceof Boolean) {
            labelText = ReportTableSemantics.pageTotalLabel(table);
        }
        String labelExpression = null;
        if (groupFooter && resetGroupKey != null
                && labelText != null) {
            Map<String, Object> groupDef = list(
                    ctx.definition().get("groups")).stream()
                    .filter(g -> resetGroupKey.equals(
                            str(g.get("key"))))
                    .findFirst().orElse(Map.of());
            String groupField = str(groupDef.get("field"));
            boolean generic = labelText.isBlank()
                    || java.util.Set.of("cộng", "cộng nhóm",
                                    "subtotal", "group subtotal",
                                    "tổng nhóm")
                            .contains(labelText.trim()
                                    .toLowerCase(
                                            java.util.Locale.ROOT));
            boolean multiLevel = list(ctx.definition()
                    .get("groups")).size() > 1;
            if (groupField != null
                    && (labelText.contains("{group}")
                            || generic || multiLevel)) {
                String value = "($F{" + groupField + "} == null"
                        + " || String.valueOf($F{" + groupField
                        + "}).isBlank() ? "
                        + literal(emptyGroupLabel(ctx.definition()))
                        + " : String.valueOf($F{" + groupField
                        + "}))";
                if (labelText.contains("{group}")) {
                    String[] parts = labelText.split(
                            java.util.regex.Pattern.quote("{group}"),
                            -1);
                    StringBuilder expr = new StringBuilder();
                    for (int i = 0; i < parts.length; i++) {
                        if (i > 0) {
                            expr.append(" + ").append(value);
                        }
                        if (!parts[i].isEmpty()) {
                            if (expr.length() > 0) {
                                expr.append(" + ");
                            }
                            expr.append(literal(parts[i]));
                        }
                    }
                    labelExpression = expr.length() == 0
                            ? value : expr.toString();
                } else {
                    labelExpression = labelText.isBlank() ? value
                            : literal(labelText + " ") + " + "
                                    + value;
                }
            }
        }
        String align = footerLabel == null
                || str(footerLabel.get("align")) == null
                ? "LEFT" : str(footerLabel.get("align"));
        int spacing = pt(style.footerSpacingMm());
        // Height already solved from the real group-label
        // profile; every cell of this footer row shares it.
        int labelHeight = height;
        JRDesignTextField label = labelExpression == null
                ? stretchText(labelText == null ? "" : labelText,
                        0, spacing, node.widthPt(), labelHeight,
                        "base", align, null, style.footerBold())
                : textField(labelExpression, 0, spacing,
                        node.widthPt(), labelHeight, "base", null,
                        align, null);
        if (labelExpression != null) {
            label.setBold(style.footerBold());
        }
        label.setTextAdjust(
                net.sf.jasperreports.engine.type.TextAdjustEnum
                        .CUT_TEXT);
        label.setKey((groupFooter
                ? "gsubtotal:" + resetGroupKey + ":"
                        + nativeGroupLevel(ctx, resetGroupKey) + ":"
                : "tfoot:") + "__label");
        applyTableCell(label, style, groupFooter ? CellRole.GROUP_FOOTER : CellRole.FOOTER,
                node.start() == 0, node.end() >= leafCount);
        return nativeCell(label, labelHeight + spacing);
    }

    private DesignCell nativeAuthoredBandCell(Ctx ctx,
                                              Map<String, Object> table,
                                              Map<String, Object> band,
                                              NativeNode node) {
        return nativeAuthoredBandCell(ctx, table, band, node,
                false);
    }

    private DesignCell nativeAuthoredBandCell(Ctx ctx,
                                              Map<String, Object> table,
                                              Map<String, Object> band,
                                              NativeNode node,
                                              boolean collapseWhenBlank) {
        // Group-band printWhen maps onto every element of the
        // native group cell (subdataset row context), mục A.
        // Same canonical flow layout as flatten bands: authored
        // y is row order, rows stack, and the cell grows past
        // the authored band height when flow needs it.
        ReportFlowLayout.BandFlow flow =
                ReportFlowLayout.bandFlow(band);
        int height = Math.max(1, Math.max(
                pt(lengthMm(map(band.get("height")))),
                pt(flow.heightMm())));
        DesignCell cell = new DesignCell();
        // Deferred final note: only the note elements collapse
        // when suppressed on the last group, or a blank
        // note-height gap sits between Cộng and Tổng cộng (and
        // can push the deferred note to the next page). An
        // authored Cộng row in the same band (no synthetic
        // table subtotal) keeps its flow geometry above the
        // note; collapsing it too printed Cộng and Ghi chú on
        // top of each other. Intermediate notes stretch their
        // 1pt slot to element height at fill time.
        cell.setHeight(collapseWhenBlank ? 1 : height);
        cell.setStyleNameReference("base");
        java.util.Set<String> noteKeys = collapseWhenBlank
                ? groupNoteElements(ctx, table, band).stream()
                        .map(e -> str(e.get("key")))
                        .collect(java.util.stream.Collectors
                                .toSet())
                : java.util.Set.of();
        List<JRDesignElement> noteElements = new ArrayList<>();
        int nonNoteBottom = 0;
        double tableXMm = lengthMm(map(table.get("x")));
        for (Map<String, Object> element
                : list(band.get("elements"))) {
            String type = str(element.get("type"));
            if (java.util.Set.of("TABLE", "MATRIX", "CROSSTAB",
                    "SUBREPORT").contains(type)) {
                throw new IllegalArgumentException(
                        "REPORT_NATIVE_TABLE: phần tử " + type
                                + " trong dải nhóm chưa map được"
                                + " sang bảng native");
            }
            Map<String, Object> copy =
                    new LinkedHashMap<>(element);
            double xMm = Math.max(0,
                    lengthMm(map(element.get("x"))) - tableXMm);
            copy.put("x", Map.of("value", xMm, "unit", "mm"));
            List<JRDesignElement> added = new ArrayList<>();
            addElement(ctx, jr -> {
                added.add(jr);
                cell.addElement(jr);
            }, copy);
            if ("GROUP_FOOTER".equals(str(band.get("type")))) {
                // At the group footer the running variable
                // already holds the final group value (the
                // synthetic subtotal cell evaluates NOW for the
                // same reason); a deferred GROUP evaluation
                // inside a table-component cell prints blank.
                for (JRDesignElement jr : added) {
                    if (jr instanceof JRDesignTextField text
                            && text.getEvaluationTime()
                                    == EvaluationTimeEnum.GROUP) {
                        text.setEvaluationTime(
                                EvaluationTimeEnum.NOW);
                        text.setEvaluationGroup(null);
                    }
                }
            }
            // Cumulative-edge geometry, same rule as table cells
            // (geom): addElement rounds x and width separately,
            // so an element ending exactly at the table's right
            // edge in mm can land 1pt outside the group cell
            // (x 130mm + width 56mm -> 369 + 159 > 527pt cell)
            // and JRValidation rejects the whole design. Round
            // each edge once from mm, then clip to the cell: a
            // native group cell cannot exceed the table width,
            // so authored overflow past the right/bottom edge
            // is clipped instead of failing validation.
            double yMm = Math.max(0, flow.yByElementKey()
                    .getOrDefault(str(element.get("key")),
                            lengthMm(map(element.get("y")))));
            int x = Math.min(pt(xMm),
                    Math.max(0, node.widthPt() - 1));
            int y = Math.min(pt(yMm), Math.max(0, height - 1));
            int right = Math.min(node.widthPt(), pt(xMm
                    + lengthMm(map(element.get("width")))));
            int bottom = Math.min(height, pt(yMm
                    + lengthMm(map(element.get("height")))));
            for (JRDesignElement jr : added) {
                jr.setX(x);
                jr.setY(y);
                jr.setWidth(Math.max(1, right - x));
                jr.setHeight(Math.max(1, bottom - y));
                if (noteKeys.contains(str(element.get("key")))) {
                    noteElements.add(jr);
                } else if (collapseWhenBlank) {
                    nonNoteBottom = Math.max(nonNoteBottom,
                            y + jr.getHeight());
                }
                // Float like flatten band elements: a wrapping
                // master text (long customer name) stretches
                // past its authored row height at fill, and the
                // row below (issue date) must move down instead
                // of being printed over. Same-top elements do
                // not move, so side-by-side fields keep place.
                jr.setPositionType(PositionTypeEnum.FLOAT);
            }
        }
        if (band.get("printWhen") != null) {
            String printWhen = compilePrintWhen(
                    map(band.get("printWhen")));
            for (Object element : cell.getElements()) {
                JRDesignElement jr = (JRDesignElement) element;
                if (jr.getPrintWhenExpression() == null) {
                    jr.setPrintWhenExpression(
                            expression(printWhen));
                }
            }
        }
        if (collapseWhenBlank) {
            // Cell height funds the non-note rows (authored
            // Cộng) plus one 1pt slot per note element, stacked
            // in authored order below them: a suppressed final
            // note leaves no gap, an intermediate note stretches
            // its slot (FLOAT pushes any note below it down).
            cell.setHeight(Math.max(1,
                    nonNoteBottom + noteElements.size()));
            int slot = 0;
            for (JRDesignElement jr : noteElements) {
                jr.setY(Math.min(jr.getY(),
                        nonNoteBottom + slot));
                jr.setHeight(1);
                slot++;
                if (jr instanceof JRDesignTextField text) {
                    text.setTextAdjust(
                            net.sf.jasperreports.engine.type
                                    .TextAdjustEnum.STRETCH_HEIGHT);
                }
            }
        }
        return cell;
    }

    private void nativeAssignHeader(Ctx ctx,
                                    Map<String, Object> table,
                                    TableStyle style, NativeNode node,
                                    int leafCount,
                                    ReportTableLayout.Parsed parsed,
                                    String headerMode,
                                    NativeHeaderGeometry geometry,
                                    int coveredAbove,
                                    int coveredLevels) {
        if (node.span() != null || node.isLeaf()) {
            DesignCell cell = nativeHeaderCell(ctx, table, style,
                    node, leafCount, parsed, geometry,
                    coveredAbove);
            // The table component derives one row height per
            // header level; a leaf not covered by every group
            // level must declare the rowSpan it visually spans
            // (uncovered leaf/STT: all levels), or validation
            // compares its full height against a single level.
            int levels = geometry.depthHeights().length + 1;
            cell.setRowSpan(node.span() != null ? 1
                    : Math.max(1, levels - coveredLevels));
            if ("FIRST".equals(headerMode)) {
                node.column().setTableHeader(cell);
            } else if (nativeColumnHeaderGroup != null) {
                node.column().addGroupHeader(new StandardGroupCell(
                        nativeColumnHeaderGroup, cell));
            } else {
                node.column().setColumnHeader(cell);
            }
        }
        int childCoveredAbove = coveredAbove + (node.span() != null
                ? geometry.depthHeights()[node.span().depth()] : 0);
        int childCoveredLevels = coveredLevels
                + (node.span() != null ? 1 : 0);
        for (NativeNode child : node.children()) {
            nativeAssignHeader(ctx, table, style, child, leafCount,
                    parsed, headerMode, geometry,
                    childCoveredAbove, childCoveredLevels);
        }
    }

    private void nativeAssignDetail(Ctx ctx,
                                    Map<String, Object> table,
                                    TableStyle style, NativeNode node,
                                    int leafCount,
                                    ReportTableLayout.Parsed parsed,
                                    String detailStyle) {
        if (node.isLeaf()) {
            ((StandardColumn) node.column()).setDetailCell(
                    nativeDetailCell(ctx, table, style, node,
                            leafCount, parsed, detailStyle));
            return;
        }
        for (NativeNode child : node.children()) {
            nativeAssignDetail(ctx, table, style, child, leafCount,
                    parsed, detailStyle);
        }
    }

    /** One outermost group beside a grand total would print the
     *  same money twice. Suppress only the subtotal cells (label,
     *  values and blanks) when the renderer reports one group;
     *  the authored note cell keeps its own row and closing order.
     *  Without a grand total the Cộng row is the only total and
     *  must stay. */
    private void nativeSuppressOneGroupSubtotal(Ctx ctx,
            Map<String, Object> table, DesignCell cell,
            String resetGroupKey) {
        if (resetGroupKey == null
                || !isOutermostGroup(ctx, resetGroupKey)
                || !hasFooterExpression(table, "footerExpression")
                || "NONE".equals(footerMode(table))) {
            return;
        }
        for (Object element : cell.getElements()) {
            JRDesignElement jr = (JRDesignElement) element;
            jr.setPrintWhenExpression(expression(
                    "$P{" + groupCountParameter(resetGroupKey)
                    + "} == null || $P{"
                    + groupCountParameter(resetGroupKey)
                    + "}.intValue() > 1"));
            jr.setRemoveLineWhenBlank(true);
        }
    }

    private void nativeAssignFooter(Ctx ctx,
                                    Map<String, Object> table,
                                    TableStyle style, NativeNode node,
                                    int leafCount, boolean groupFooter,
                                    String resetGroupKey) {
        if ("__footer_label".equals(node.key())
                || (groupFooter
                        && "__footer_label_group".equals(node.key()))
                || (!groupFooter
                        && "__footer_label_grand".equals(node.key()))) {
            DesignCell cell = nativeFooterLabelCell(ctx, table,
                    style, node, leafCount, groupFooter,
                    resetGroupKey);
            if (groupFooter) {
                nativeSuppressOneGroupSubtotal(ctx, table, cell,
                        resetGroupKey);
                node.column().addGroupFooter(new StandardGroupCell(
                        resetGroupKey, cell));
            } else if ("PAGE".equals(footerMode(table))) {
                node.column().setColumnFooter(cell);
            } else {
                node.column().setTableFooter(cell);
            }
            return;
        }
        if (node.isLeaf()) {
            DesignCell cell = nativeFooterCell(ctx, table, style,
                    node, leafCount, groupFooter, resetGroupKey);
            if (groupFooter) {
                nativeSuppressOneGroupSubtotal(ctx, table, cell,
                        resetGroupKey);
                node.column().addGroupFooter(new StandardGroupCell(
                        resetGroupKey, cell));
            } else if ("PAGE".equals(footerMode(table))) {
                node.column().setColumnFooter(cell);
            } else {
                node.column().setTableFooter(cell);
            }
            return;
        }
        for (NativeNode child : node.children()) {
            nativeAssignFooter(ctx, table, style, child, leafCount,
                    groupFooter, resetGroupKey);
        }
    }

    /** Wrap consecutive top leaves covered by an authored
     *  detail colSpan into one column group whose detail cell
     *  spans them (header/footer still recurse per leaf). */
    private List<NativeNode> nativeDetailSpanWrappers(
            List<NativeNode> top, List<NativeNode> leaves) {
        List<NativeNode> out = new ArrayList<>();
        int i = 0;
        while (i < top.size()) {
            NativeNode node = top.get(i);
            int span = 1;
            if (node.isLeaf() && node.columnDef() != null
                    && node.columnDef().get("colSpan")
                            instanceof Number n) {
                span = Math.max(1, n.intValue());
            }
            if (span > 1) {
                // S4 fail-closed even when compile() is called
                // without the validator: the wrapper dropped
                // covered columns' values silently.
                throw new IllegalArgumentException(
                        "REPORT_TABLE_SPAN_UNSUPPORTED: gộp cột"
                                + " ô chi tiết chưa hỗ trợ; dùng"
                                + " nhóm cột hoặc nhãn chân bảng");
            }
            if (span <= 1 || i + span > top.size()) {
                out.add(node);
                i++;
                continue;
            }
            List<NativeNode> covered =
                    new ArrayList<>(top.subList(i, i + span));
            if (covered.stream().anyMatch(c -> !c.isLeaf())) {
                out.add(node);
                i++;
                continue;
            }
            // StandardColumnGroup has no detail cell in Jasper
            // 7.1.1, so the wrapper is one StandardColumn of the
            // summed width carrying header/detail/footer cells
            // over the spanned leaves (covered leaves' detail
            // values are the span semantics: not printed).
            int width = covered.stream()
                    .mapToInt(NativeNode::widthPt).sum();
            StandardColumn column = new StandardColumn();
            column.setWidth(width);
            out.add(new NativeNode(node.key(), node.start(),
                    covered.get(covered.size() - 1).end(), width,
                    column, node.leaf(), node.columnDef(), null,
                    List.of()));
            i += span;
        }
        return out;
    }

    private JRDesignComponentElement nativeTableComponent(
            Ctx ctx, Map<String, Object> definition,
            Map<String, Object> table) {
        // Table printWhen maps to the componentElement
        // printWhenExpression below (first-row bound), mục A.
        // Dynamic columns need no native special case: the shared
        // ReportTableLayout.parse below already expands the
        // template into one leaf per unbound, non-sensitive dataset
        // field (explicitly bound fields are not re-expanded, the
        // template footer expressions the validator forbids are
        // stripped), and the native leaves are exactly those
        // expanded columns. Masking a dynamic leaf still prints
        // *** through the field taint in nativeDetailCell.
        // Detail colSpan -> wrapper column group (below);
        // static rowSpan -> DesignCell.rowSpan.
        ReportTableLayout.Parsed parsed = tableLayout(ctx, table);
        TableStyle style = tableStyle(table);
        String detailStyle = detailStyleName(ctx, table, style);
        List<NativeNode> leaves = nativeLeafNodes(ctx, table, parsed);
        int leafCount = leaves.size();
        int sttOffset = pt(parsed.rowNumberMm()) > 0 ? 1 : 0;
        List<NativeNode> top = nativeRange(leaves, 0, leafCount,
                parsed.result().spans(), sttOffset);
        top = nativeDetailSpanWrappers(top, leaves);
        Map<String, Object> tableSpec = map(table.get("table"));
        // Cộng and Tổng cộng labels keep their own authored
        // colSpan: nested wrappers let the narrower label sit
        // inside the wider one instead of forcing both rows to
        // the maximum span.
        int grandSpan = hasFooter(table, "footerExpression")
                && !"NONE".equals(footerMode(table))
                ? footerLabelSpan(parsed.result().leaves(),
                        columnsByKey(parsed),
                        map(tableSpec.get("footerLabel")),
                        "footerExpression",
                        tableSpec.get("columnGroups"))
                : ReportTableSemantics.pageTotal(table)
                        && ReportTableSemantics.carryOf(table)
                                .get("pageTotal") instanceof Boolean
                        ? 1 : 0;
        int groupSpan = hasFooter(table, "groupFooterExpression")
                ? footerLabelSpan(parsed.result().leaves(),
                        columnsByKey(parsed),
                        map(tableSpec.get("groupFooterLabel")),
                        "groupFooterExpression",
                        tableSpec.get("columnGroups"))
                : 0;
        if (grandSpan == 0
                && ReportTableSemantics.pageTotal(table)
                && ReportTableSemantics.carryOf(table)
                        .get("pageTotal") instanceof Boolean) {
            grandSpan = 1;
        }
        int labelSpan = Math.max(grandSpan, groupSpan);
        if (labelSpan > 0) {
            int labelEnd = Math.min(leafCount,
                    sttOffset + labelSpan);
            List<NativeNode> inside = new ArrayList<>();
            List<NativeNode> outside = new ArrayList<>();
            for (NativeNode node : top) {
                if (node.end() <= labelEnd) {
                    inside.add(node);
                } else if (node.start() >= labelEnd) {
                    outside.add(node);
                } else {
                    throw new IllegalArgumentException(
                            "REPORT_NATIVE_TABLE: nhãn chân bảng"
                                    + " cắt ngang nhóm cột");
                }
            }
            if (!inside.isEmpty()) {
                NativeNode labelNode;
                if (grandSpan > 0 && groupSpan > 0
                        && grandSpan != groupSpan) {
                    int innerSpan = Math.min(grandSpan, groupSpan);
                    int innerEnd = Math.min(leafCount,
                            sttOffset + innerSpan);
                    List<NativeNode> inner = new ArrayList<>();
                    List<NativeNode> mid = new ArrayList<>();
                    for (NativeNode node : inside) {
                        if (node.end() <= innerEnd) {
                            inner.add(node);
                        } else if (node.start() >= innerEnd) {
                            mid.add(node);
                        } else {
                            throw new IllegalArgumentException(
                                    "REPORT_NATIVE_TABLE: nhãn"
                                            + " chân bảng cắt ngang"
                                            + " nhóm cột");
                        }
                    }
                    String innerKey = groupSpan < grandSpan
                            ? "__footer_label_group"
                            : "__footer_label_grand";
                    String outerKey = groupSpan < grandSpan
                            ? "__footer_label_grand"
                            : "__footer_label_group";
                    List<NativeNode> outerChildren =
                            new ArrayList<>();
                    outerChildren.add(nativeWrap(innerKey, inner));
                    outerChildren.addAll(mid);
                    labelNode = nativeWrap(outerKey, outerChildren);
                } else {
                    String key = grandSpan > 0 && groupSpan == 0
                            ? "__footer_label_grand"
                            : groupSpan > 0 && grandSpan == 0
                                    ? "__footer_label_group"
                                    : "__footer_label";
                    labelNode = nativeWrap(key, inside);
                }
                List<NativeNode> wrapped = new ArrayList<>();
                wrapped.add(labelNode);
                wrapped.addAll(outside);
                top = wrapped;
            }
        }
        // Solve both footer row heights before any cell is built
        // so label/value/blank share one height per row.
        if (grandSpan > 0) {
            int width = leaves.subList(0, Math.min(leafCount,
                    sttOffset + grandSpan)).stream()
                    .mapToInt(NativeNode::widthPt).sum();
            nativeFooterRowHeight(ctx, table, false, null, width);
        }
        if (groupSpan > 0) {
            int width = leaves.subList(0, Math.min(leafCount,
                    sttOffset + groupSpan)).stream()
                    .mapToInt(NativeNode::widthPt).sum();
            for (Map<String, Object> group
                    : list(definition.get("groups"))) {
                nativeFooterRowHeight(ctx, table, true,
                        str(group.get("key")), width);
            }
        }
        List<Map<String, Object>> bands = list(definition.get("bands"));
        boolean authoredGroupBand = bands.stream().anyMatch(b ->
                java.util.Set.of("GROUP_HEADER", "GROUP_FOOTER")
                        .contains(str(b.get("type"))));
        NativeNode root = null;
        if (authoredGroupBand) {
            root = nativeWrap("__group_span", top);
            top = List.of(root);
        }
        String headerMode = headerMode(table);
        NativeHeaderGeometry headerGeometry =
                nativeHeaderGeometry(table, parsed);
        for (NativeNode node : top) {
            if (!"NONE".equals(headerMode)) {
                nativeAssignHeader(ctx, table, style, node,
                        leafCount, parsed, headerMode,
                        headerGeometry, 0, 0);
            }
            nativeAssignDetail(ctx, table, style, node, leafCount,
                    parsed, detailStyle);
        }
        StandardTable nativeTable = new StandardTable();
        nativeTable.setDatasetRun(nativeDatasetRun(true));
        nativeTable.setShrinkWidth(false);
        nativeTable.setWhenNoDataType(
                WhenNoDataTypeTableEnum.ALL_SECTIONS_NO_DETAIL);
        nativeTable.setDetail(new StandardRow());
        ((StandardRow) nativeTable.getDetail()).setSplitType(
                rowSplitType(table, "detail"));
        if (map(definition.get("dataset")).get("detail")
                        instanceof Map
                && !"SHOW".equals(str(map(table.get("table"))
                        .get("emptyDetailRow")))) {
            // Empty master-detail master: hide the synthetic blank
            // detail row, same contract as the flatten band.
            ((StandardRow) nativeTable.getDetail()).setPrintWhenExpression(
                    expression("$F{__detailEmpty} == null"
                            + " || !Boolean.TRUE.equals("
                            + "$F{__detailEmpty})"));
        }
        if ("REPEAT".equals(headerMode)
                && nativeColumnHeaderGroup == null) {
            nativeTable.setColumnHeader(new StandardRow());
            ((StandardRow) nativeTable.getColumnHeader())
                    .setSplitType(rowSplitType(table, "header"));
            // S9: no column header above a footer-only page
            // fragment (B2: header lặp + Tổng alone).
            ((StandardRow) nativeTable.getColumnHeader())
                    .setPrintWhenExpression(
                            expression(headerPrintWhen()));
        } else if ("FIRST".equals(headerMode)) {
            nativeTable.setTableHeader(new StandardRow());
            ((StandardRow) nativeTable.getTableHeader()).setSplitType(
                    rowSplitType(table, "header"));
        }
        boolean hasFooter = hasFooter(table, "footerExpression");
        if (hasFooter && "SUMMARY".equals(footerMode(table))) {
            nativeTable.setTableFooter(new StandardRow());
            ((StandardRow) nativeTable.getTableFooter()).setSplitType(
                    rowSplitType(table, "footer"));
            for (NativeNode node : top) {
                nativeAssignFooter(ctx, table, style, node,
                        leafCount, false, null);
            }
        } else if (hasFooter && "PAGE".equals(footerMode(table))) {
            nativeTable.setColumnFooter(new StandardRow());
            ((StandardRow) nativeTable.getColumnFooter()).setSplitType(
                    rowSplitType(table, "footer"));
            for (NativeNode node : top) {
                nativeAssignFooter(ctx, table, style, node,
                        leafCount, false, null);
            }
        }
        for (Map<String, Object> group
                : list(definition.get("groups"))) {
            String groupKey = str(group.get("key"));
            Map<String, Object> headerBand = groupBand(bands,
                    "GROUP_HEADER", groupKey);
            Map<String, Object> footerBand = groupBand(bands,
                    "GROUP_FOOTER", groupKey);
            if (headerBand != null && root != null) {
                StandardRow groupHeaderRow = new StandardRow();
                groupHeaderRow.setSplitType(SplitTypeEnum.PREVENT);
                nativeTable.addGroupHeader(new StandardGroupRow(
                        groupKey, groupHeaderRow));
                root.column().addGroupHeader(new StandardGroupCell(
                        groupKey, nativeAuthoredBandCell(ctx, table,
                                headerBand, root)));
            }
            boolean subtotal = hasFooter(table,
                    "groupFooterExpression")
                    && !"NONE".equals(footerMode(table));
            if (subtotal || footerBand != null) {
                StandardRow groupFooterRow = new StandardRow();
                groupFooterRow.setSplitType(SplitTypeEnum.PREVENT);
                nativeTable.addGroupFooter(new StandardGroupRow(
                        groupKey, groupFooterRow));
                if (subtotal) {
                    for (NativeNode node : top) {
                        nativeAssignFooter(ctx, table, style, node,
                                leafCount, true, groupKey);
                    }
                }
                if (footerBand != null && root != null) {
                    DesignCell noteCell = nativeAuthoredBandCell(
                            ctx, table, footerBand, root,
                            shouldDeferFinalNote(ctx, table, true)
                                    && isOutermostGroup(ctx,
                                            groupKey));
                    if (shouldDeferFinalNote(ctx, table, true)
                            && isOutermostGroup(ctx, groupKey)) {
                        JRDesignBand wrapper = new JRDesignBand();
                        for (Object element
                                : noteCell.getElements()) {
                            wrapper.addElement(
                                    (JRDesignElement) element);
                        }
                        suppressFinalGroupNote(ctx, table, wrapper);
                    }
                    root.column().addGroupFooter(
                            new StandardGroupCell(groupKey,
                                    noteCell));
                }
            }
        }
        if (nativeColumnHeaderGroup != null) {
            StandardRow columnHeaderRow = new StandardRow();
            columnHeaderRow.setSplitType(
                    rowSplitType(table, "header"));
            nativeTable.addGroupHeader(new StandardGroupRow(
                    nativeColumnHeaderGroup, columnHeaderRow));
        }
        for (NativeNode node : top) {
            nativeTable.addColumn(node.column());
        }
        int totalWidth = top.stream()
                .mapToInt(NativeNode::widthPt).sum();
        JRDesignComponentElement component =
                new JRDesignComponentElement();
        component.setComponent(nativeTable);
        component.setX(pt(lengthMm(map(table.get("x")))));
        component.setY(0);
        component.setWidth(totalWidth);
        component.setHeight(Math.max(1,
                ("NONE".equals(headerMode) ? 0
                        : headerGeometry.totalHeight())
                        + rowHeightPt(table, "detail")
                        + rowHeightPt(table, "footer")));
        component.setStretchType(StretchTypeEnum.CONTAINER_HEIGHT);
        component.setKey("native-table:" + str(table.get("key")));
        if (table.get("printWhen") != null) {
            boolean previous = nativeFreeBand;
            nativeFreeBand = true;
            try {
                component.setPrintWhenExpression(expression(
                        compilePrintWhen(map(table.get("printWhen")))));
            } finally {
                nativeFreeBand = previous;
            }
        }
        return component;
    }

    /** Swap scalar native state to one table (multiple tables). */
    private void activateNativeTable(Map<String, Object> table) {
        nativeTableElement = table;
        nativeDataset = nativeDatasets.get(str(table.get("key")));
        nativeColumnHeaderGroup =
                nativeColumnHeaderGroups.get(str(table.get("key")));
        mergeSegmentVariable =
                nativeMergeSegments.get(str(table.get("key")));
        nativeFooterVariables.clear();
        nativeFooterRowHeights.clear();
    }

    /** Band containing native table(s) and/or beside elements:
     *  stack in authored order, table components at solved
     *  height, other elements as native free elements. Bands
     *  without a table keep the shared flow band lowering. */
    private JRDesignBand nativeBand(Ctx ctx,
                                    Map<String, Object> band) {
        return nativeBand(ctx, band, null);
    }

    private JRDesignBand nativeBand(Ctx ctx,
                                    Map<String, Object> band,
                                    Map<String, Object> only) {
        boolean hasTable = list(band.get("elements")).stream()
                .anyMatch(e -> "TABLE".equals(str(e.get("type")))
                        && ReportTableEngine.ofTable(
                                map(e.get("table")))
                                == ReportTableEngine.NATIVE);
        if (!hasTable && !"DETAIL".equals(str(band.get("type")))) {
            return nativeFreeBand(ctx, band);
        }
        for (Map<String, Object> element
                : list(band.get("elements"))) {
            if (!"TABLE".equals(str(element.get("type")))) {
                nativeAssertFreeElement(element);
            }
        }
        JRDesignBand jr = new JRDesignBand();
        jr.setSplitType(SplitTypeEnum.STRETCH);
        if (band.get("printWhen") != null) {
            nativeAssertFirstRowRefs(map(band.get("printWhen")),
                    "printWhen dải");
            boolean previous = nativeFreeBand;
            nativeFreeBand = true;
            try {
                jr.setPrintWhenExpression(expression(
                        compilePrintWhen(map(band.get("printWhen")))));
            } finally {
                nativeFreeBand = previous;
            }
        }
        int cursor = 0;
        for (Map<String, Object> element
                : list(band.get("elements"))) {
            if (only != null && element != only) {
                continue;
            }
            if ("TABLE".equals(str(element.get("type")))
                    && ReportTableEngine.ofTable(
                            map(element.get("table")))
                            == ReportTableEngine.NATIVE) {
                activateNativeTable(element);
                Ctx scoped = scopedCtx(ctx, element);
                var component = nativeTableComponent(scoped,
                        scoped.definition(), element);
                // Section heading interleaved in the flow
                // immediately above its table (multi-table
                // sections); it hides with the table printWhen.
                Map<String, Object> heading =
                        sectionHeadingOf(element);
                if (heading != null) {
                    JRDesignTextField headingField =
                            sectionHeadingField(element, cursor);
                    headingField.setPositionType(
                            PositionTypeEnum.FLOAT);
                    if (component.getPrintWhenExpression()
                            != null) {
                        headingField.setPrintWhenExpression(
                                expression(component
                                        .getPrintWhenExpression()
                                        .getText()));
                    }
                    jr.addElement(headingField);
                    cursor += sectionHeadingHeightPt(heading);
                }
                component.setY(cursor);
                // S5: a filled table stretches far beyond its
                // authored height; everything stacked below it
                // in this band must float by that stretch or
                // the second table/crosstab/subreport prints
                // under (overlapped by) the first table.
                component.setPositionType(
                        PositionTypeEnum.FLOAT);
                jr.addElement(component);
                cursor += Math.max(1, component.getHeight());
                continue;
            }
            // Beside element (text/crosstab/matrix/subreport/…):
            // aggregate elements collect from the first native
            // subdataset; field reads bind to the first row.
            activateNativeTable(
                    nativeTableElements(ctx.definition()).get(0));
            boolean previous = nativeFreeBand;
            nativeFreeBand = true;
            try {
                java.util.List<JRDesignElement> added =
                        new ArrayList<>();
                addElement(ctx, added::add, element, null);
                int bottom = cursor;
                for (JRDesignElement jrElement : added) {
                    jrElement.setY(cursor + jrElement.getY());
                    jrElement.setPositionType(
                            PositionTypeEnum.FLOAT);
                    jr.addElement(jrElement);
                    bottom = Math.max(bottom,
                            jrElement.getY()
                                    + jrElement.getHeight());
                }
                cursor = Math.max(cursor + 1, bottom);
            } finally {
                nativeFreeBand = previous;
            }
        }
        jr.setHeight(Math.max(1, cursor));
        return jr;
    }

    private void applyNativeBands(Ctx ctx,
                                  Map<String, Object> definition) {
        JasperDesign design = ctx.design();
        List<Map<String, Object>> bands = list(definition.get("bands"));
        boolean detailSeen = false;
        activateNativeTable(nativeTableElements(definition).get(0));
        for (Map<String, Object> band : bands) {
            String type = str(band.get("type"));
            switch (type == null ? "" : type) {
                case "TITLE" -> design.setTitle(
                        nativeBand(ctx, band));
                case "PAGE_HEADER" -> design.setPageHeader(
                        nativeBand(ctx, band));
                case "PAGE_FOOTER" -> design.setPageFooter(
                        nativeBand(ctx, band));
                case "SUMMARY" -> {
                    // Same closing order as FLATTEN: the native
                    // table footer (Cộng) prints inside the
                    // detail component, then the deferred final
                    // group note, then the authored SUMMARY
                    // closing (Tổng/Ghi chú/chữ ký).
                    JRDesignBand summary = nativeBand(ctx, band);
                    JRDesignBand note = deferredFinalNoteBand(ctx,
                            nativeTableElement, true);
                    JRDesignBand mergedSummary = note == null
                            ? summary
                            : mergeAuthoredBelow(note, summary);
                    applySummaryKeep(ctx, mergedSummary, band);
                    design.setSummary(mergedSummary);
                }
                case "NO_DATA" -> design.setNoData(
                        nativeBand(ctx, band));
                case "DETAIL" -> {
                    detailSeen = true;
                    // S5: one JR band per authored element.
                    // Two table components in one band lose the
                    // second table's first rows when the first
                    // splits across pages (FLOAT shift is
                    // computed inside the split segment);
                    // sequential detail bands each stretch and
                    // split independently, in authored order.
                    List<Map<String, Object>> elements =
                            list(band.get("elements"));
                    if (elements.isEmpty()) {
                        ((JRDesignSection) design
                                .getDetailSection())
                                .addBand(nativeBand(ctx, band));
                    }
                    for (Map<String, Object> element : elements) {
                        ((JRDesignSection) design
                                .getDetailSection())
                                .addBand(nativeBand(ctx, band,
                                        element));
                    }
                }
                case "GROUP_HEADER", "GROUP_FOOTER" -> {
                    // Mapped into native group rows by
                    // nativeTableComponent.
                }
                default -> throw new IllegalArgumentException(
                        "Loại dải không hỗ trợ: " + band.get("type"));
            }
        }
        if (!detailSeen) {
            // Table(s) may live in title/summary bands (mục A);
            // the empty main row still needs a detail band.
            JRDesignBand empty = new JRDesignBand();
            empty.setHeight(1);
            ((JRDesignSection) design.getDetailSection())
                    .addBand(empty);
        }
        if (design.getSummary() == null) {
            JRDesignBand note = deferredFinalNoteBand(ctx,
                    nativeTableElement, true);
            if (note != null) {
                design.setSummary(note);
            }
        }
    }

    private JRDesignBand nativeFreeBand(Ctx ctx,
                                        Map<String, Object> band) {
        // Band printWhen field reads bind to the first row like
        // element reads; an undeclared field has no first-row
        // parameter and would silently print blank, so it fails
        // closed (the validator rejects it earlier on the render
        // and JRXML paths).
        nativeAssertFirstRowRefs(map(band.get("printWhen")),
                "printWhen dải");
        for (Map<String, Object> element
                : list(band.get("elements"))) {
            nativeAssertFreeElement(element);
        }
        // Charts keep their renderer-aggregated __chartdata
        // subdataset (main 9fe6afaf): rewiring them to the table
        // subdataset breaks __category/__value field resolution.
        boolean previous = nativeFreeBand;
        nativeFreeBand = true;
        try {
            return band(ctx, band);
        } finally {
            nativeFreeBand = previous;
        }
    }

    /** Every FIELD ref in a native free-band expression must be a
     *  declared dataset field, i.e. have a first-row parameter. */
    private void nativeAssertFirstRowRefs(
            Map<String, Object> expr, String what) {
        java.util.Set<String> refs =
                new java.util.LinkedHashSet<>();
        collectExpressionFieldRefs(expr, refs);
        for (String ref : refs) {
            if (!nativeFirstRowFields.contains(ref)) {
                throw new IllegalArgumentException(
                        "REPORT_NATIVE_TABLE: " + what
                                + " đọc trường chưa khai trong"
                                + " nguồn dữ liệu: " + ref);
            }
        }
    }

    /** Free bands run on the one empty main row: parameters,
     *  variables (returned from the table dataset), literals, page
     *  numbers and charts (own aggregated subdataset) read data
     *  there as before, and FIELD / {{placeholder}} / printWhen
     *  field reads bind to first-row hidden parameters. What still
     *  fails closed: a second table/matrix/crosstab/subreport, an
     *  undeclared field reference, an expression-form sparkline
     *  and a coordinate map (both aggregate every row over the
     *  main dataset, which is empty here; their catalog forms --
     *  sparkline valueField, map regionField -- keep working
     *  through renderer-supplied images). */
    private void nativeAssertFreeElement(
            Map<String, Object> element) {
        String type = str(element.get("type"));
        if ("TABLE".equals(type)) {
            throw new IllegalArgumentException(
                    "REPORT_NATIVE_TABLE: bảng lồng trong container"
                            + " chưa hỗ trợ");
        }
        // MATRIX/CROSSTAB collect from the native subdataset
        // (datasetRun), SUBREPORT reads renderer hidden
        // parameters: both print beside the table (mục A).
        nativeAssertFirstRowRefs(map(element.get("printWhen")),
                "printWhen phần tử " + type);
        if ("CONTAINER".equals(type)) {
            List<Map<String, Object>> children =
                    list(map(element.get("container"))
                            .get("children"));
            if (children.isEmpty()) {
                children = list(map(element.get("container"))
                        .get("elements"));
            }
            for (Map<String, Object> child : children) {
                nativeAssertFreeElement(child);
            }
            return;
        }
        if ("CHART".equals(type)) {
            return;
        }
        if ("SPARKLINE".equals(type)) {
            Map<String, Object> sparkline =
                    map(element.get("sparkline"));
            if (sparkline.get("valueField") == null
                    && (nativeExpressionHasField(map(sparkline
                                    .get("categoryExpression")))
                            || nativeExpressionHasField(map(
                                    sparkline
                                            .get("valueExpression"))))) {
                throw new IllegalArgumentException(
                        "REPORT_NATIVE_TABLE: sparkline theo biểu"
                                + " thức trường ngoài bảng native"
                                + " chưa hỗ trợ; dùng valueField");
            }
            return;
        }
        if ("MAP".equals(type)) {
            if (map(element.get("map")).get("regionField")
                    == null) {
                throw new IllegalArgumentException(
                        "REPORT_NATIVE_TABLE: bản đồ toạ độ ngoài"
                                + " bảng native chưa hỗ trợ;"
                                + " dùng regionField");
            }
            return;
        }
        nativeAssertFirstRowRefs(map(element.get("expression")),
                "phần tử " + type);
        if ("TEXT".equals(type)) {
            for (String ref : ReportPlaceholder.fields(
                    str(element.get("text")))) {
                if (!nativeFirstRowFields.contains(ref)) {
                    throw new IllegalArgumentException(
                            "REPORT_NATIVE_TABLE: placeholder đọc"
                                    + " trường chưa khai trong nguồn"
                                    + " dữ liệu: " + ref);
                }
            }
        }
    }

    private boolean nativeExpressionHasField(
            Map<String, Object> expr) {
        if (expr == null || expr.isEmpty()) {
            return false;
        }
        if ("FIELD".equals(str(expr.get("kind")))) {
            return true;
        }
        for (Map<String, Object> arg : list(expr.get("args"))) {
            if (nativeExpressionHasField(arg)) {
                return true;
            }
        }
        return false;
    }


    private int nativeGroupLevel(Ctx ctx, String groupKey) {
        List<Map<String, Object>> groups =
                list(ctx.definition().get("groups"));
        for (int i = 0; i < groups.size(); i++) {
            if (groupKey != null
                    && groupKey.equals(str(groups.get(i)
                            .get("key")))) {
                return i;
            }
        }
        return -1;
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
