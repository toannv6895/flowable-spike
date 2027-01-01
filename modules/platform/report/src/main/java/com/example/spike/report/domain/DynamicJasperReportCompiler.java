package com.example.spike.report.domain;

import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import ar.com.fdvs.dj.core.DynamicJasperHelper;
import ar.com.fdvs.dj.core.layout.ClassicLayoutManager;
import ar.com.fdvs.dj.core.layout.LayoutException;
import ar.com.fdvs.dj.domain.AutoText;
import ar.com.fdvs.dj.domain.CustomExpression;
import ar.com.fdvs.dj.domain.DynamicReport;
import ar.com.fdvs.dj.domain.DJCalculation;
import ar.com.fdvs.dj.domain.DJChart;
import ar.com.fdvs.dj.domain.DJGroupLabel;
import ar.com.fdvs.dj.domain.Style;
import ar.com.fdvs.dj.domain.builders.ColumnBuilder;
import ar.com.fdvs.dj.domain.builders.CrosstabBuilder;
import ar.com.fdvs.dj.domain.builders.DJChartBuilder;
import ar.com.fdvs.dj.domain.builders.DynamicReportBuilder;
import ar.com.fdvs.dj.domain.builders.GroupBuilder;
import ar.com.fdvs.dj.domain.constants.Border;
import ar.com.fdvs.dj.domain.constants.Font;
import ar.com.fdvs.dj.domain.constants.GroupLayout;
import ar.com.fdvs.dj.domain.constants.HorizontalAlign;
import ar.com.fdvs.dj.domain.constants.LabelPosition;
import ar.com.fdvs.dj.domain.constants.Page;
import ar.com.fdvs.dj.domain.constants.Transparency;
import ar.com.fdvs.dj.domain.constants.VerticalAlign;
import ar.com.fdvs.dj.domain.entities.DJGroup;
import ar.com.fdvs.dj.domain.entities.columns.AbstractColumn;
import ar.com.fdvs.dj.domain.entities.columns.PropertyColumn;
import net.sf.jasperreports.engine.JRBand;
import net.sf.jasperreports.engine.JRElement;
import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.JasperReport;
import net.sf.jasperreports.engine.design.JRDesignBand;
import net.sf.jasperreports.engine.design.JRDesignElement;
import net.sf.jasperreports.engine.design.JRDesignExpression;
import net.sf.jasperreports.engine.design.JRDesignGroup;
import net.sf.jasperreports.engine.design.JasperDesign;
import net.sf.jasperreports.engine.design.JRDesignSection;
import net.sf.jasperreports.engine.design.JRDesignStaticText;
import net.sf.jasperreports.engine.design.JRDesignTextField;
import net.sf.jasperreports.engine.type.HorizontalTextAlignEnum;
import net.sf.jasperreports.engine.type.PositionTypeEnum;
import net.sf.jasperreports.engine.type.SplitTypeEnum;
import net.sf.jasperreports.engine.type.TextAdjustEnum;

/**
 * DynamicJasper lowering adapter (2026-12-27).
 *
 * <p>The canonical definition/IR remains the only designer model.
 * This adapter receives a definition already validated and rows
 * already authorised by the resolver/RBAC/masking layers, then
 * lowers the solved table through DynamicJasper 7.0.0 on the
 * project's pinned JasperReports 7.1.1. It never exposes
 * DynamicJasper's SQL/query, JRXML template, scriptlet, class-name,
 * URL/image, hyperlink or free-expression surfaces to a template:
 * every literal is escaped before it reaches a builder, computed
 * columns run through the server expression AST evaluator, and
 * semantics DynamicJasper cannot express fail closed instead of
 * silently falling back to another compiler.
 *
 * <p>Supplement kept in the IR (DynamicJasper does not own it):
 * dataset resolution, tenant/RBAC/ABAC/masking, Pageless, the
 * content-aware width solver, group/page-break policy, footer
 * label geometry, row-number injection and export governors.
 */
public final class DynamicJasperReportCompiler {

    /** Renderer-injected row-number field (never a dataset field). */
    public static final String ROW_NUMBER_FIELD = "__dj_row_number";

    private static final double MM_TO_PT = 72.0 / 25.4;
    private static final Pattern SAFE_PATTERN =
            Pattern.compile("^[#0,.\\-%/ :a-zA-Z;()\\[\\]]+$");
    private static final Pattern PLACEHOLDER = Pattern.compile(
            "\\{\\{\\s*([A-Za-z][A-Za-z0-9_]{0,63})\\s*\\}\\}");

    private final ReportExpressionEvaluator evaluator =
            new ReportExpressionEvaluator();

    /** Definition locale; DynamicJasper patterns otherwise use the
     * JVM default locale and print 210,000 for vi-VN. */
    private Locale locale = Locale.forLanguageTag("vi-VN");

    /** Server-side computed column: AST only, masked prints ***. */
    public static final class AstExpression implements CustomExpression {
        private static final long serialVersionUID = 1L;
        private final Map<String, Object> expression;
        private final String className;
        private final Set<String> maskedFields;

        public AstExpression(Map<String, Object> expression,
                             String className,
                             Set<String> maskedFields) {
            this.expression = expression;
            this.className = className;
            this.maskedFields = maskedFields == null
                    ? Set.of() : Set.copyOf(maskedFields);
        }

        @Override
        public Object evaluate(Map fields, Map variables,
                               Map parameters) {
            @SuppressWarnings("unchecked")
            Map<String, Object> row = fields == null
                    ? Map.of() : (Map<String, Object>) fields;
            @SuppressWarnings("unchecked")
            Map<String, Object> params = parameters == null
                    ? Map.of() : (Map<String, Object>) parameters;
            ReportExpressionEvaluator.TypedValue value =
                    new ReportExpressionEvaluator().evaluateTyped(
                            expression,
                            new ReportExpressionEvaluator.Context(
                                    row, params, Map.of(),
                                    maskedFields, Set.of()));
            return switch (value.state()) {
                case MASKED -> "***";
                case MISSING, NULL -> null;
                case VALUE -> value.value();
            };
        }

        @Override
        public String getClassName() {
            return className;
        }
    }

    /** Constant / group-label text evaluated server-side. */
    public static final class LabelExpression implements CustomExpression {
        private static final long serialVersionUID = 1L;
        private final String prefix;
        private final String field;
        private final String suffix;
        private final String emptyLabel;

        public LabelExpression(String prefix, String field,
                               String emptyLabel) {
            this(prefix, field, "", emptyLabel);
        }

        public LabelExpression(String prefix, String field,
                               String suffix, String emptyLabel) {
            this.prefix = prefix == null ? "" : prefix;
            this.field = field;
            this.suffix = suffix == null ? "" : suffix;
            this.emptyLabel = emptyLabel == null ? "" : emptyLabel;
        }

        @Override
        public Object evaluate(Map fields, Map variables,
                               Map parameters) {
            if (field == null) {
                return prefix + suffix;
            }
            Object value = fields == null ? null : fields.get(field);
            String text = value == null
                    || String.valueOf(value).isBlank()
                    ? emptyLabel : String.valueOf(value);
            return prefix + text + suffix;
        }

        @Override
        public String getClassName() {
            return String.class.getName();
        }
    }

    /**
     * Compiled report plus renderer-owned fill parameters.
     * DynamicJasper registers server CustomExpression objects into
     * the parameter map passed to generateJasperReport and the
     * generated expressions read them back from
     * REPORT_PARAMETERS_MAP at fill time; discarding that map
     * prints computed/masked columns blank (verified 2026-12-27).
     * The renderer merges these after client parameters so a
     * template/client can never override them.
     */
    /** Blank footer cell expression. DJCalculation.NOTHING would
     *  print the last row's field value in the footer, so a blank
     *  tiling cell must be a constant-empty custom expression. */
    public static final class BlankFooterExpression
            implements CustomExpression {
        private static final long serialVersionUID = 1L;

        @Override
        public Object evaluate(Map fields, Map variables,
                Map parameters) {
            return null;
        }

        @Override
        public String getClassName() {
            return String.class.getName();
        }
    }

    public record Compiled(JasperReport report,
                           Map<String, Object> fillParameters) {
    }

    /** JRXML text plus renderer-owned fill parameters. The JRXML
     *  alone cannot fill computed/masked columns: those expressions
     *  read server CustomExpression objects from the parameter map,
     *  which is exactly the supplement the IR keeps server-side. */
    public record JrxmlCompiled(String jrxml,
                                Map<String, Object> fillParameters) {
    }

    /** Solved footer geometry handed to the supplement layout
     *  manager. DynamicJasper owns variable registration, but the
     *  canonical IR owns the table geometry: every label, value
     *  and blank cell of one footer row shares y/height/bottom,
     *  and the final outermost group note closes after the grand
     *  total instead of sitting between Cộng and Tổng cộng. */
    private record FooterColumn(int x, int width, String key) {
    }

    private record FooterRowGeometry(int height, int labelColumns,
                                     String labelAlign,
                                     Set<Integer> valueColumns,
                                     boolean hasLabel) {
        int labelWidth(List<FooterColumn> columns) {
            int width = 0;
            for (int i = 0; i < Math.min(labelColumns,
                    columns.size()); i++) {
                width += columns.get(i).width();
            }
            return width;
        }
    }

    private record GroupFooterGeometry(FooterRowGeometry row,
                                       int noteHeight,
                                       String noteText,
                                       boolean suppressSubtotal,
                                       boolean deferFinalNote) {
    }

    private record FooterGeometry(List<FooterColumn> columns,
                                  int totalWidth, int spacing,
                                  Map<String, GroupFooterGeometry>
                                          groups,
                                  FooterRowGeometry grand,
                                  boolean hasGrand,
                                  String grandLabelText,
                                  String deferredNoteText,
                                  int deferredNoteHeight,
                                  Style footerStyle,
                                  Style noteStyle) {
    }

    private record BuiltReport(DynamicReport report,
                               FooterGeometry geometry,
                               String headerMode,
                               java.util.Set<String> headerLabels) {
    }

    public JasperReport compile(Map<String, Object> definition,
                                Set<String> maskedFieldKeys,
                                Map<String, Map<String,
                                        ReportContentProfile
                                                .ColumnContent>>
                                        contentProfile)
            throws JRException {
        return compile(definition, maskedFieldKeys, contentProfile, -1);
    }

    /**
     * @param outermostGroupCount distinct outermost groups in the
     *        authorised rows, or -1 when unknown (subreport). One
     *        group suppresses the duplicate group subtotal beside
     *        the grand total, matching the flatten compiler.
     */
    public JasperReport compile(Map<String, Object> definition,
                                Set<String> maskedFieldKeys,
                                Map<String, Map<String,
                                        ReportContentProfile
                                                .ColumnContent>>
                                        contentProfile,
                                int outermostGroupCount)
            throws JRException {
        return compileWithParameters(definition, maskedFieldKeys,
                contentProfile, outermostGroupCount).report();
    }

    public Compiled compileWithParameters(
            Map<String, Object> definition,
            Set<String> maskedFieldKeys,
            Map<String, Map<String, ReportContentProfile
                    .ColumnContent>> contentProfile,
            int outermostGroupCount) throws JRException {
        BuiltReport built = buildDynamicReport(definition,
                maskedFieldKeys, contentProfile, outermostGroupCount);
        Map<String, Object> fillParameters = new HashMap<>();
        JasperReport report = DynamicJasperHelper
                .generateJasperReport(built.report(),
                        new SupplementLayoutManager(built.geometry(),
                        built.headerMode(), built.headerLabels()),
                        fillParameters);
        // DynamicJasper registers REPORT_LOCALE (JVM default) and
        // REPORT_RESOURCE_BUNDLE into this map; only the adapter's
        // own CustomExpression objects may travel to fill, or the
        // definition locale/persona is silently overridden.
        fillParameters.keySet().removeIf(
                key -> key.startsWith("REPORT_"));
        return new Compiled(report, Map.copyOf(fillParameters));
    }

    /** Designer JRXML for the DynamicJasper lowering, generated by
     *  DynamicJasper itself (generateJRXML) so the file is the real
     *  engine artifact, not a re-serialisation guess. */
    public JrxmlCompiled compileJrxmlWithParameters(
            Map<String, Object> definition,
            Set<String> maskedFieldKeys,
            Map<String, Map<String, ReportContentProfile
                    .ColumnContent>> contentProfile,
            int outermostGroupCount) throws JRException {
        BuiltReport built = buildDynamicReport(definition,
                maskedFieldKeys, contentProfile, outermostGroupCount);
        Map<String, Object> fillParameters = new HashMap<>();
        String jrxml = DynamicJasperHelper.generateJRXML(
                built.report(),
                new SupplementLayoutManager(built.geometry(),
                        built.headerMode(), built.headerLabels()),
                fillParameters, "UTF-8");
        fillParameters.keySet().removeIf(
                key -> key.startsWith("REPORT_"));
        return new JrxmlCompiled(jrxml, Map.copyOf(fillParameters));
    }

    private BuiltReport buildDynamicReport(
            Map<String, Object> definition,
            Set<String> maskedFieldKeys,
            Map<String, Map<String, ReportContentProfile
                    .ColumnContent>> contentProfile,
            int outermostGroupCount) throws JRException {
        // PAIRED28-C3 F2: same column-total normalisation as the
        // native compiler (computed column detail expression).
        definition = ReportTableSemantics
                .normalizeColumnTotals(definition);
        Set<String> masked = maskedFieldKeys == null
                ? Set.of() : maskedFieldKeys;
        String localeTag = str(definition.get("locale"));
        locale = Locale.forLanguageTag(
                localeTag == null ? "vi-VN" : localeTag);
        gateMasking(definition, masked);
        Map<String, Object> tableElement = ReportTableEngine
                .tableElement(definition,
                        ReportTableEngine.DYNAMICJASPER);
        if (tableElement == null) {
            throw unsupported("không có bảng dùng cách dựng tự động");
        }
        checkSubset(definition, tableElement);

        Map<String, Object> table = map(tableElement.get("table"));
        Map<String, Object> dataset = map(definition.get("dataset"));
        List<Map<String, Object>> fields = allFields(dataset);
        Map<String, Map<String, Object>> fieldByKey =
                new LinkedHashMap<>();
        for (Map<String, Object> field : fields) {
            fieldByKey.putIfAbsent(str(field.get("key")), field);
        }
        double printableMm = printableMm(definition);
        Map<String, ReportContentProfile.ColumnContent> profile =
                contentProfile == null ? Map.of()
                        : contentProfile.getOrDefault(
                                str(tableElement.get("key")), Map.of());
        ReportTableLayout.Parsed parsed = ReportTableLayout.parse(
                tableElement, fields, printableMm, 25.4 / 72.0, 0,
                profile);
        if (!parsed.result().ok()) {
            throw unsupported("bố cục cột không khả thi: "
                    + parsed.result().diagnostics());
        }

        DynamicReportBuilder builder = new DynamicReportBuilder();
        builder.setReportName(reportName(definition, contentProfile,
                masked, outermostGroupCount));
        builder.setTitleIsJrExpression(false);
        applyPage(builder, definition);
        builder.setUseFullPageWidth(false);
        builder.setPrintBackgroundOnOddRows(false);
        builder.setWhenNoDataAllSectionNoDetail();
        Style titleStyle = style("djTitle", 14, true, null, null,
                "LEFT", table);
        titleStyle.setBorder(Border.NO_BORDER());
        Style subtitleStyle = style("djSubtitle", 11, false, null,
                null, "LEFT", table);
        subtitleStyle.setBorder(Border.NO_BORDER());
        Style headerStyle = headerStyle(table, null);
        Style detailStyle = detailStyle(table, null);
        Style footerStyle = footerStyle(table, null);
        Style noteStyle = style("djGroupNote", 9, false, null, null,
                "LEFT", table);
        FooterGeometry geometry = footerGeometry(definition, table,
                tableElement, parsed, profile, outermostGroupCount,
                footerStyle, noteStyle);
        builder.setDefaultStyles(titleStyle, subtitleStyle,
                headerStyle, detailStyle);
        builder.setGrandTotalLegendStyle(footerStyle);
        builder.setDetailHeight(ReportFlowLayout.tableRowHeightPt(
                tableElement, "detail"));
        int headerLines = Math.max(1, parsed.result().leaves()
                .stream().mapToInt(
                        ReportColumnLayout.Leaf::headerLines)
                .max().orElse(1));
        // Column-group span stacks its label row above the
        // child leaf row: the header rectangle is span lines
        // + child lines tall even when every leaf label fits
        // one line. Without this DJ design height was one row
        // (17pt) and fill-time text stretch tiled unevenly
        // (single 28 vs span+child 19+14, border oracle).
        for (ReportColumnLayout.Span span
                : parsed.result().spans()) {
            int childLines = parsed.result().leaves().stream()
                    .filter(leaf -> leaf.xMm() >= span.xMm() - 0.01
                            && leaf.xMm() + leaf.widthMm()
                                    <= span.xMm() + span.widthMm()
                                            + 0.01)
                    .mapToInt(ReportColumnLayout.Leaf::headerLines)
                    .max().orElse(1);
            headerLines = Math.max(headerLines,
                    Math.max(1, span.headerLines())
                            + Math.max(1, childLines));
        }
        builder.setHeaderHeight(ReportFlowLayout.tableRowHeightPt(
                tableElement, "header") * headerLines);
        builder.setFooterVariablesHeight(geometry.grand().height());
        builder.setGlobalFooterVariableHeight(
                geometry.grand().height());
        String headerMode = str(table.get("headerMode"));
        if (headerMode == null) {
            // Legacy repeatHeader=false means header on the first
            // page only (same contract as FLATTEN/NATIVE), not
            // no header at all.
            headerMode = Boolean.FALSE.equals(
                    table.get("repeatHeader")) ? "FIRST" : "REPEAT";
        }
        if (!java.util.Set.of("REPEAT", "FIRST", "NONE")
                .contains(headerMode)) {
            throw unsupported("chế độ tiêu đề cột " + headerMode);
        }
        // With groups, column headers belong under each master
        // block (GroupLayout VALUE_IN_HEADER_WITH_HEADERS...), not
        // above it; printColumnNames would also print them once at
        // the top of every page above the customer block.
        boolean grouped = !list(definition.get("groups")).isEmpty();
        builder.setPrintColumnNames(!"NONE".equals(headerMode)
                && !grouped);

        for (Map<String, Object> field : fields) {
            builder.addField(str(field.get("key")),
                    classOf(str(field.get("type"))));
        }
        if (rowNumberEnabled(table)) {
            builder.addField(ROW_NUMBER_FIELD, Integer.class);
        }
        for (Map<String, Object> parameter
                : list(definition.get("parameters"))) {
            builder.addParameter(str(parameter.get("key")),
                    parameterClass(str(parameter.get("type"))));
        }
        if (!list(definition.get("groups")).isEmpty()) {
            // Renderer-owned authorised row count: the supplement
            // suppresses the final outermost group note in the
            // group footer and reprints it after the grand total.
            // The renderer injects the value after fillParameters,
            // so a template/client parameter cannot override it.
            builder.addParameter(
                    JasperDesignCompiler.TOTAL_ROWS_PARAMETER,
                    Integer.class.getName());
        }

        // Visible leaf columns in solved order.
        Map<String, Map<String, Object>> columnByKey =
                new LinkedHashMap<>();
        for (Map<String, Object> column : parsed.columns()) {
            columnByKey.putIfAbsent(str(column.get("key")), column);
        }
        Map<String, AbstractColumn> djByKey = new LinkedHashMap<>();
        List<AbstractColumn> djColumns = new ArrayList<>();
        if (rowNumberEnabled(table)) {
            AbstractColumn stt = rowNumberColumn(table,
                    parsed.rowNumberMm());
            djColumns.add(stt);
            builder.addColumn(stt);
        }
        for (ReportColumnLayout.Leaf leaf : parsed.result().leaves()) {
            Map<String, Object> column = columnByKey.get(leaf.key());
            if (column == null) {
                throw unsupported("cột đã giải không còn định nghĩa: "
                        + leaf.key());
            }
            AbstractColumn dj = column(column, leaf, fieldByKey,
                    masked, table);
            djByKey.put(leaf.key(), dj);
            djColumns.add(dj);
            builder.addColumn(dj);
        }
        applyColumnGroups(builder, parsed, table,
                rowNumberEnabled(table) ? 1 : 0);

        List<Map<String, Object>> groups =
                list(definition.get("groups"));
        Map<String, DJGroup> djGroups = new LinkedHashMap<>();
        for (int i = 0; i < groups.size(); i++) {
            Map<String, Object> group = groups.get(i);
            GroupFooterGeometry groupGeometry = geometry.groups()
                    .get("dj_" + str(group.get("key")));
            DJGroup djGroup = group(definition, group, table,
                    tableElement, djByKey, fieldByKey, masked,
                    geometry, groupGeometry, groups.size() > 1);
            djGroups.put(str(group.get("key")), djGroup);
            builder.addGroup(djGroup);
        }
        applyFooter(builder, table, parsed, djByKey, masked,
                geometry);
        applyBands(builder, definition, table, djByKey, djGroups,
                fieldByKey, masked);
        java.util.Set<String> headerLabels =
                new java.util.LinkedHashSet<>();
        headerLabels.add("STT");
        for (Map<String, Object> column
                : list(table.get("columns"))) {
            if (str(column.get("label")) != null) {
                headerLabels.add(str(column.get("label")));
            }
        }
        for (Map<String, Object> cg
                : list(table.get("columnGroups"))) {
            if (str(cg.get("label")) != null) {
                headerLabels.add(str(cg.get("label")));
            }
        }
        return new BuiltReport(builder.build(), geometry,
                headerMode, headerLabels);
    }

    // ---------------------------------------------------------------
    // Gates
    // ---------------------------------------------------------------

    private void gateMasking(Map<String, Object> definition,
                             Set<String> masked) {
        ReportDependencyGraph graph =
                ReportDependencyGraph.build(definition);
        if (!graph.cycle().isEmpty()) {
            throw new IllegalStateException(
                    "REPORT_DEPENDENCY_CYCLE: "
                            + String.join(" -> ", graph.cycle()));
        }
        List<String> refused = new ArrayList<>(
                graph.structuralTaint(masked));
        for (String id : graph.aggregateVisualTaint(masked)) {
            if (!refused.contains(id)) {
                refused.add(id);
            }
        }
        if (!refused.isEmpty()) {
            throw new JasperDesignCompiler.MaskedDependency(refused);
        }
    }

    private void checkSubset(Map<String, Object> definition,
                             Map<String, Object> tableElement) {
        if (definition.get("variables") instanceof List<?> variables
                && !variables.isEmpty()) {
            throw unsupported("biến báo cáo tự khai");
        }
        Map<String, Object> page = map(definition.get("page"));
        if (page.get("watermark") != null
                && !String.valueOf(page.get("watermark")).isBlank()) {
            throw unsupported("hình mờ trang");
        }
        if (ReportPageBackground.isGuilloche(page)) {
            throw unsupported("nền hoa văn trang");
        }
        if (ReportTableLayout.lengthMm(map(tableElement.get("x")))
                > 0.5) {
            throw unsupported("bảng lệch khỏi lề trái");
        }
        Map<String, Object> table = map(tableElement.get("table"));
        String footerMode = str(table.get("footerMode"));
        if ("PAGE".equals(footerMode)) {
            throw unsupported("chân bảng lặp mỗi trang");
        }
        for (Map<String, Object> group
                : list(definition.get("groups"))) {
            if (ReportGroupMerge.isMergeGroup(group)) {
                throw unsupported("gộp dòng theo nhóm (MERGE_ROWS)");
            }
            String policy = ReportFlowLayout.effectivePolicy(
                    definition, group);
            if ("KEEP_TOGETHER".equals(policy)) {
                throw unsupported("giữ nhóm cùng trang");
            }
        }
        boolean detailSeen = false;
        for (Map<String, Object> band : list(definition.get("bands"))) {
            String bandType = str(band.get("type"));
            if (band.get("printWhen") != null) {
                throw unsupported("điều kiện hiện vùng");
            }
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                if (element.get("printWhen") != null) {
                    throw unsupported("điều kiện hiện phần tử");
                }
                String type = str(element.get("type"));
                if (element == tableElement) {
                    if (!"DETAIL".equals(bandType)) {
                        throw unsupported("bảng ngoài vùng chi tiết");
                    }
                    detailSeen = true;
                    continue;
                }
                switch (type == null ? "" : type) {
                    case "TABLE" -> throw unsupported(
                            "bảng thứ hai trong cùng báo cáo");
                    case "TEXT" -> {
                        if (!Set.of("TITLE", "PAGE_HEADER",
                                "GROUP_HEADER", "GROUP_FOOTER",
                                "PAGE_FOOTER", "SUMMARY")
                                .contains(bandType)) {
                            throw unsupported(
                                    "chữ tự do trong vùng " + bandType);
                        }
                    }
                    case "PAGE_NUMBER" -> {
                        if (!"PAGE_FOOTER".equals(bandType)
                                && !"PAGE_HEADER".equals(bandType)) {
                            throw unsupported(
                                    "số trang ngoài đầu/chân trang");
                        }
                    }
                    case "CHART", "CROSSTAB" -> {
                        // Lowered in applyBands; subset checked there.
                    }
                    default -> throw unsupported(
                            "phần tử " + type);
                }
            }
        }
        if (!detailSeen) {
            throw unsupported("bảng không nằm trong vùng chi tiết");
        }
    }

    private static IllegalArgumentException unsupported(String what) {
        return new IllegalArgumentException(
                "REPORT_DYNAMICJASPER_UNSUPPORTED: cách dựng bảng tự "
                        + "động chưa hỗ trợ " + what
                        + "; chọn cách dựng chuẩn cho báo cáo này");
    }

    // ---------------------------------------------------------------
    // Columns
    // ---------------------------------------------------------------

    private AbstractColumn column(Map<String, Object> column,
                                  ReportColumnLayout.Leaf leaf,
                                  Map<String, Map<String, Object>>
                                          fieldByKey,
                                  Set<String> masked,
                                  Map<String, Object> table) {
        Map<String, Object> expression = map(column.get("expression"));
        String format = str(column.get("format"));
        if (format != null && !SAFE_PATTERN.matcher(format).matches()) {
            throw unsupported("định dạng cột ngoài danh sách an toàn");
        }
        ColumnBuilder builder = ColumnBuilder.getNew()
                .setTitle(literal(str(column.get("label"))))
                .setWidth(Math.max(1, (int) Math.round(
                        leaf.widthMm() * MM_TO_PT)))
                .setFixedWidth(true)
                .setStyle(detailStyle(table, column))
                .setHeaderStyle(headerStyle(table, column));
        if (format != null) {
            builder.setPattern(format);
        }
        String wrap = ReportTableLayout.wrapMode(column);
        if ("ELLIPSIS".equals(wrap)) {
            builder.setTruncateSuffix("...");
        }
        boolean directField = "FIELD".equals(str(expression.get("kind")))
                && !masked.contains(str(expression.get("ref")));
        if (directField) {
            String ref = str(expression.get("ref"));
            Map<String, Object> field = fieldByKey.get(ref);
            if (field == null) {
                throw unsupported("cột trỏ trường không tồn tại: " + ref);
            }
            builder.setColumnProperty(ref,
                    classOf(str(field.get("type"))));
        } else {
            boolean tainted = expressionRefs(expression).stream()
                    .anyMatch(masked::contains);
            String className = tainted ? String.class.getName()
                    : expressionClass(expression, column, fieldByKey);
            // No column property: DynamicJasper registers the
            // expression under its own generated name. Naming the
            // property ourselves leaves the detail cell bound to a
            // non-existent field and prints blank (verified
            // 2026-12-27 masked-column oracle).
            builder.setCustomExpression(new AstExpression(
                    expression, className, masked));
        }
        try {
            AbstractColumn built = builder.build();
            applyLocaleFormatter(built, format);
            return built;
        } catch (Exception e) {
            throw new IllegalStateException(
                    "REPORT_DYNAMICJASPER: không dựng được cột "
                            + leaf.key(), e);
        }
    }

    private void applyLocaleFormatter(AbstractColumn column,
                                      String format) {
        if (format == null) {
            return;
        }
        try {
            if (format.contains("#") || format.contains("0")) {
                java.text.DecimalFormat decimalFormat =
                        new java.text.DecimalFormat(format,
                                java.text.DecimalFormatSymbols
                                        .getInstance(locale));
                decimalFormat.setRoundingMode(
                        java.math.RoundingMode.HALF_UP);
                column.setTextFormatter(decimalFormat);
            } else if (format.matches(".*[ydM].*")) {
                column.setTextFormatter(
                        new java.text.SimpleDateFormat(format,
                                locale));
            }
        } catch (IllegalArgumentException e) {
            throw unsupported("định dạng cột không hợp lệ: "
                    + format);
        }
    }

    private AbstractColumn rowNumberColumn(Map<String, Object> table,
                                           double widthMm) {
        Map<String, Object> rowNumber = map(table.get("rowNumber"));
        String label = str(rowNumber.get("label"));
        try {
            AbstractColumn built = ColumnBuilder.getNew()
                    .setTitle(literal(label == null ? "STT" : label))
                    .setWidth(Math.max(1, (int) Math.round(
                            widthMm * MM_TO_PT)))
                    .setFixedWidth(true)
                    .setPattern("#,##0")
                    .setStyle(style("djStt", 9, false, null, null,
                            "CENTER", table))
                    .setHeaderStyle(headerStyle(table, null))
                    .setColumnProperty(ROW_NUMBER_FIELD, Integer.class)
                    .build();
            applyLocaleFormatter(built, "#,##0");
            return built;
        } catch (Exception e) {
            throw new IllegalStateException(
                    "REPORT_DYNAMICJASPER: không dựng được cột STT", e);
        }
    }

    private void applyColumnGroups(DynamicReportBuilder builder,
                                   ReportTableLayout.Parsed parsed,
                                   Map<String, Object> table,
                                   int offset) {
        List<ReportColumnLayout.Leaf> leaves =
                parsed.result().leaves();
        int maxDepth = parsed.result().spans().stream()
                .mapToInt(ReportColumnLayout.Span::depth).max()
                .orElse(-1);
        if (maxDepth > 0) {
            throw unsupported("nhóm cột lồng nhiều cấp");
        }
        for (ReportColumnLayout.Span span : parsed.result().spans()) {
            int start = -1;
            int count = 0;
            for (int i = 0; i < leaves.size(); i++) {
                ReportColumnLayout.Leaf leaf = leaves.get(i);
                double leafEnd = leaf.xMm() + leaf.widthMm();
                double spanEnd = span.xMm() + span.widthMm();
                if (leaf.xMm() >= span.xMm() - 0.01
                        && leafEnd <= spanEnd + 0.01) {
                    if (start < 0) {
                        start = i;
                    }
                    count++;
                }
            }
            if (start < 0 || count == 0) {
                throw unsupported("nhóm cột không khớp cột đã giải");
            }
            Style spanStyle = headerStyle(table, null);
            spanStyle.setFont(new Font(
                    (int) Math.round(span.headerFontPt()),
                    spanStyle.getFont().getFontName(), true));
            builder.setColspan(offset + start, count,
                    literal(span.label()), spanStyle);
        }
    }

    // ---------------------------------------------------------------
    // Groups / footer
    // ---------------------------------------------------------------

    private FooterGeometry footerGeometry(
            Map<String, Object> definition,
            Map<String, Object> table,
            Map<String, Object> tableElement,
            ReportTableLayout.Parsed parsed,
            Map<String, ReportContentProfile.ColumnContent> profile,
            int outermostGroupCount,
            Style footerStyle, Style noteStyle) {
        int offset = rowNumberEnabled(table) ? 1 : 0;
        List<FooterColumn> columns = new ArrayList<>();
        int x = 0;
        if (offset > 0) {
            int width = Math.max(1, (int) Math.round(
                    parsed.rowNumberMm() * MM_TO_PT));
            columns.add(new FooterColumn(x, width, "__stt"));
            x += width;
        }
        Map<String, Map<String, Object>> columnByKey =
                new LinkedHashMap<>();
        for (Map<String, Object> column : parsed.columns()) {
            columnByKey.putIfAbsent(str(column.get("key")), column);
        }
        for (ReportColumnLayout.Leaf leaf : parsed.result().leaves()) {
            int width = Math.max(1, (int) Math.round(
                    leaf.widthMm() * MM_TO_PT));
            columns.add(new FooterColumn(x, width, leaf.key()));
            x += width;
        }
        int totalWidth = x;
        Map<String, Object> style = map(table.get("style"));
        double spacingMm = style.get("footerSpacingMm")
                instanceof Number n && Double.isFinite(n.doubleValue())
                ? Math.max(0, Math.min(20, n.doubleValue())) : 0;
        int spacing = (int) Math.round(spacingMm * MM_TO_PT);
        String footerMode = footerMode(table);
        boolean hasGrand = "SUMMARY".equals(footerMode)
                && (hasFooterExpression(parsed, columnByKey,
                        "footerExpression")
                    || authoredFooterLabel(table, "footerLabel"));
        boolean hasGroupSubtotal = !"NONE".equals(footerMode)
                && (hasFooterExpression(parsed, columnByKey,
                        "groupFooterExpression")
                    || authoredFooterLabel(table,
                        "groupFooterLabel"));
        FooterRowGeometry grand = footerRowGeometry(table,
                tableElement, parsed, columns, columnByKey,
                "footerLabel", "footerExpression", "footer",
                null, null, false,
                JasperDesignCompiler.defaultGrandTotalLabel(
                        definition));
        List<Map<String, Object>> groups =
                list(definition.get("groups"));
        Map<String, GroupFooterGeometry> groupGeometries =
                new LinkedHashMap<>();
        String deferredNoteText = null;
        int deferredNoteHeight = 0;
        for (int i = 0; i < groups.size(); i++) {
            Map<String, Object> group = groups.get(i);
            boolean suppress = !hasGroupSubtotal
                    || (i == 0 && outermostGroupCount == 1
                            && hasFooterExpression(parsed,
                                columnByKey, "footerExpression"));
            FooterRowGeometry row = footerRowGeometry(table,
                    tableElement, parsed, columns, columnByKey,
                    "groupFooterLabel", "groupFooterExpression",
                    "groupFooter", str(group.get("key")), profile,
                    groups.size() > 1, null);
            if (suppress) {
                row = new FooterRowGeometry(0, row.labelColumns(),
                        row.labelAlign(), row.valueColumns(),
                        row.hasLabel());
            }
            String note = groupFooterNote(definition, group);
            int noteHeight = note == null ? 0
                    : noteHeight(definition, group, tableElement,
                            note, totalWidth, parsed);
            boolean defer = i == 0 && hasGrand && note != null;
            if (defer) {
                deferredNoteText = note;
                deferredNoteHeight = noteHeight;
            }
            groupGeometries.put("dj_" + str(group.get("key")),
                    new GroupFooterGeometry(row, noteHeight, note,
                            suppress, defer));
        }
        String grandLabel = hasGrand && grand.hasLabel()
                ? str(map(table.get("footerLabel")).get("text"))
                        == null
                        ? JasperDesignCompiler
                                .defaultGrandTotalLabel(definition)
                        : str(map(table.get("footerLabel"))
                                .get("text"))
                : null;
        return new FooterGeometry(List.copyOf(columns), totalWidth,
                spacing, Map.copyOf(groupGeometries), grand,
                hasGrand, grandLabel, deferredNoteText,
                deferredNoteHeight, footerStyle, noteStyle);
    }

    /** G2 batch E mirror: authored footer label alone (no total
     *  column) still prints its footer row; blank = opt-out. */
    private boolean authoredFooterLabel(Map<String, Object> table,
            String labelKey) {
        String text = str(map(table.get(labelKey)).get("text"));
        return text != null && !text.isBlank();
    }

    private FooterRowGeometry footerRowGeometry(
            Map<String, Object> table,
            Map<String, Object> tableElement,
            ReportTableLayout.Parsed parsed,
            List<FooterColumn> columns,
            Map<String, Map<String, Object>> columnByKey,
            String labelKey, String expressionKey, String role,
            String groupKey,
            Map<String, ReportContentProfile.ColumnContent> profile,
            boolean multiLevel, String defaultLabel) {
        int offset = rowNumberEnabled(table) ? 1 : 0;
        Set<Integer> values = new LinkedHashSet<>();
        List<ReportColumnLayout.Leaf> leaves =
                parsed.result().leaves();
        for (int i = 0; i < leaves.size(); i++) {
            Map<String, Object> column =
                    columnByKey.get(leaves.get(i).key());
            if (column != null
                    && !map(column.get(expressionKey)).isEmpty()) {
                values.add(offset + i);
            }
        }
        Map<String, Object> labelMap = map(table.get(labelKey));
        String labelText = str(labelMap.get("text"));
        // Absent grand label defaults like the native/flatten
        // compilers (FG5-F C2/FG3); present-but-blank opts out.
        boolean defaulted = labelText == null
                && labelMap.isEmpty() && defaultLabel != null
                && !values.isEmpty();
        if (defaulted) {
            labelText = defaultLabel;
        }
        int span = labelMap.get("colSpan") instanceof Number n
                ? Math.max(0, Math.min(leaves.size(), n.intValue()))
                : labelText == null ? 0
                : defaulted ? values.stream()
                        .mapToInt(v -> v - offset).min()
                        .orElse(0)
                : 1;
        if (!values.isEmpty()) {
            int firstValueLeaf = values.stream()
                    .mapToInt(v -> v - offset).min().orElse(0);
            if (span > firstValueLeaf) {
                throw unsupported(
                        "nhãn chân bảng che cột tổng");
            }
        }
        int labelColumns = span == 0 ? 0 : offset + span;
        int labelWidthPt = 0;
        for (int i = 0; i < Math.min(labelColumns,
                columns.size()); i++) {
            labelWidthPt += columns.get(i).width();
        }
        double labelWidthMm = labelWidthPt / MM_TO_PT;
        int base = ReportFlowLayout.tableRowHeightPt(
                tableElement, role);
        int lines = 1;
        if (labelText != null && labelWidthMm > 0) {
            boolean appends = groupKey != null
                    && groupLabelAppendsValue(labelText, multiLevel);
            String estimate = appends && !labelText.contains(
                    "{group}")
                    ? labelText + " 12345678901234567890"
                    : labelText.replace("{group}",
                            "12345678901234567890");
            lines = ReportColumnLayout.headerLines(estimate,
                    labelWidthMm, parsed.cellPaddingMm());
            if (groupKey != null && profile != null) {
                var synthetic = profile.get(
                        "__group_label:" + groupKey);
                if (synthetic != null) {
                    lines = Math.max(lines, (int) Math.ceil(
                            synthetic.desiredMm()
                                    / Math.max(1, labelWidthMm)));
                }
            }
        }
        int height = Math.max(base, lines * base);
        String align = str(labelMap.get("align"));
        return new FooterRowGeometry(height, labelColumns,
                align == null ? "LEFT" : align,
                Set.copyOf(values), labelText != null && span > 0);
    }

    private boolean hasFooterExpression(
            ReportTableLayout.Parsed parsed,
            Map<String, Map<String, Object>> columnByKey,
            String expressionKey) {
        return parsed.result().leaves().stream().anyMatch(leaf -> {
            Map<String, Object> column = columnByKey.get(leaf.key());
            return column != null
                    && !map(column.get(expressionKey)).isEmpty();
        });
    }

    private int noteHeight(Map<String, Object> definition,
                           Map<String, Object> group,
                           Map<String, Object> tableElement,
                           String note, int totalWidthPt,
                           ReportTableLayout.Parsed parsed) {
        int base = ReportFlowLayout.tableRowHeightPt(
                tableElement, "groupFooter");
        double widthMm = Math.max(1, totalWidthPt / MM_TO_PT);
        int lines = ReportColumnLayout.headerLines(note, widthMm,
                parsed.cellPaddingMm());
        int height = Math.max(base, lines * base);
        for (Map<String, Object> band
                : list(definition.get("bands"))) {
            if ("GROUP_FOOTER".equals(str(band.get("type")))
                    && str(group.get("key")).equals(
                            str(band.get("groupKey")))) {
                int authored = (int) Math.round(
                        ReportTableLayout.lengthMm(
                                map(band.get("height"))) * MM_TO_PT);
                height = Math.max(height, authored);
            }
        }
        return height;
    }

    private String footerMode(Map<String, Object> table) {
        String mode = str(table.get("footerMode"));
        return mode == null ? "SUMMARY" : mode;
    }

    private boolean groupLabelAppendsValue(String labelText,
                                           boolean multiLevel) {
        if (labelText == null) {
            return false;
        }
        if (labelText.contains("{group}") || multiLevel) {
            return true;
        }
        return Set.of("", "cộng", "cộng nhóm", "subtotal",
                        "group subtotal", "tổng nhóm")
                .contains(labelText.trim()
                        .toLowerCase(Locale.ROOT));
    }

    private LabelExpression groupLabelExpression(
            Map<String, Object> definition,
            Map<String, Object> group, String labelText,
            boolean multiLevel) {
        String field = str(group.get("field"));
        String empty = emptyGroupLabel(definition);
        if (labelText.contains("{group}")) {
            String[] parts = labelText.split(
                    Pattern.quote("{group}"), -1);
            if (parts.length != 2) {
                throw unsupported(
                        "nhãn Cộng chứa nhiều {group}");
            }
            return new LabelExpression(parts[0], field, parts[1],
                    empty);
        }
        if (groupLabelAppendsValue(labelText, multiLevel)) {
            return new LabelExpression(
                    labelText.isBlank() ? "" : labelText + " ",
                    field, "", empty);
        }
        return new LabelExpression(labelText, null, "", empty);
    }

    private DJGroup group(Map<String, Object> definition,
                          Map<String, Object> group,
                          Map<String, Object> table,
                          Map<String, Object> tableElement,
                          Map<String, AbstractColumn> djByKey,
                          Map<String, Map<String, Object>> fieldByKey,
                          Set<String> masked,
                          FooterGeometry footerGeometry,
                          GroupFooterGeometry geometry,
                          boolean multiLevel) {
        String field = str(group.get("field"));
        if (masked.contains(field)) {
            throw new JasperDesignCompiler.MaskedDependency(
                    List.of("group:" + str(group.get("key"))));
        }
        Map<String, Object> fieldDef = fieldByKey.get(field);
        if (fieldDef == null) {
            throw unsupported("nhóm trỏ trường không tồn tại: " + field);
        }
        // Criteria column: reuse the visible column bound to the
        // group field when there is one; otherwise a hidden
        // criteria column whose header value is the master block.
        PropertyColumn criteria = null;
        for (Map<String, Object> column
                : list(table.get("columns"))) {
            Map<String, Object> expr = map(column.get("expression"));
            if ("FIELD".equals(str(expr.get("kind")))
                    && field.equals(str(expr.get("ref")))
                    && djByKey.get(str(column.get("key")))
                            instanceof PropertyColumn property) {
                criteria = property;
                break;
            }
        }
        String headerPrefix = groupHeaderPrefix(definition, group);
        boolean hiddenCriteria = criteria == null;
        if (hiddenCriteria) {
            try {
                criteria = (PropertyColumn) ColumnBuilder.getNew()
                        .setTitle(literal(headerPrefix == null
                                ? str(fieldDef.get("label"))
                                : headerPrefix))
                        // Width is the group-header label column:
                        // at 1pt the label wraps per character and
                        // stretches the whole header band.
                        .setWidth(90)
                        .setFixedWidth(true)
                        .setStyle(detailStyle(table, null))
                        .setHeaderStyle(headerStyle(table, null))
                        .setColumnProperty(field,
                                classOf(str(fieldDef.get("type"))))
                        .build();
            } catch (Exception e) {
                throw new IllegalStateException(
                        "REPORT_DYNAMICJASPER: không dựng được nhóm "
                                + str(group.get("key")), e);
            }
        }
        GroupBuilder builder = new GroupBuilder(
                "dj_" + str(group.get("key")))
                .setCriteriaColumn(criteria)
                .setGroupLayout(hiddenCriteria
                        ? GroupLayout
                                .VALUE_IN_HEADER_WITH_HEADERS_AND_COLUMN_NAME
                        : GroupLayout.VALUE_FOR_EACH)
                .setReprintHeaderOnEachPage(hiddenCriteria)
                .setStartInNewPage("NEW_PAGE_PER_GROUP".equals(
                        ReportFlowLayout.effectivePolicy(
                                definition, group)))
                .setAllowHeaderSplit(false)
                .setAllowFooterSplit(false)
                .setHeaderHeight(ReportFlowLayout.tableRowHeightPt(
                        tableElement, "groupHeader"), true)
                // DynamicJasper stacks a footer-variable label above
                // its value instead of beside it; the supplement
                // layout manager moves label + value + blanks onto
                // the solved footer row, then the authored note
                // below it. A suppressed one-group subtotal leaves
                // no empty Cộng row behind.
                .setFooterVariablesHeight(geometry.row().height())
                .setFooterHeight((geometry.row().height() > 0
                        ? footerGeometry.spacing()
                                + geometry.row().height() : 0)
                        + geometry.noteHeight(), true)
                .setDefaultFooterVariableStyle(
                        footerStyle(table, null));
        if (!geometry.suppressSubtotal()) {
            Map<String, Object> labelMap =
                    map(table.get("groupFooterLabel"));
            String labelText = str(labelMap.get("text"));
            boolean labelPending = labelText != null
                    && geometry.row().hasLabel();
            for (Map<String, Object> column
                    : list(table.get("columns"))) {
                Map<String, Object> footer = map(
                        column.get("groupFooterExpression"));
                AbstractColumn dj = djByKey.get(str(column.get("key")));
                if (dj == null) {
                    continue;
                }
                if (footer.isEmpty()) {
                    // No blank DJ variable here: SupplementLayout-
                    // Manager.ensureBlank tiles the footer row at
                    // design time; a blank variable-footer field
                    // would be mapped onto a real total column.
                    continue;
                }
                DJCalculation calculation = calculation(footer, masked, column);
                DJGroupLabel label = !labelPending ? null
                        : new DJGroupLabel(groupLabelExpression(
                                definition, group, labelText,
                                multiLevel),
                                footerStyle(table, null),
                                LabelPosition.LEFT);
                labelPending = false;
                builder.addFooterVariable(dj, calculation,
                        footerStyle(table, column), null, label);
            }
        }
        String note = geometry.noteText();
        if (note != null) {
            builder.setFooterLabel(new DJGroupLabel(
                    new LabelExpression(note, null, ""),
                    style("djGroupNote", 9, false, null, null,
                            "LEFT", table),
                    LabelPosition.BOTTOM));
        }
        return builder.build();
    }

    private void applyFooter(DynamicReportBuilder builder,
                             Map<String, Object> table,
                             ReportTableLayout.Parsed parsed,
                             Map<String, AbstractColumn> djByKey,
                             Set<String> masked,
                             FooterGeometry geometry) {
        String footerMode = footerMode(table);
        boolean anyFooter = list(table.get("columns")).stream()
                .anyMatch(c -> !map(c.get("footerExpression"))
                        .isEmpty());
        if ("NONE".equals(footerMode)) {
            if (anyFooter) {
                throw unsupported(
                        "tổng cuối bảng khi chân bảng tắt");
            }
            return;
        }
        if (!geometry.hasGrand()) {
            return;
        }
        Map<String, Object> labelMap = map(table.get("footerLabel"));
        String label = str(labelMap.get("text")) == null
                ? geometry.grandLabelText()
                : str(labelMap.get("text"));
        if (label != null && geometry.grand().hasLabel()) {
            builder.setGrandTotalLegend(literal(label));
        }
        Map<String, Map<String, Object>> columnByKey =
                new LinkedHashMap<>();
        for (Map<String, Object> column : parsed.columns()) {
            columnByKey.putIfAbsent(str(column.get("key")), column);
        }
        // Blank grand-footer cells are tiled by
        // SupplementLayoutManager.ensureBlank, not blank DJ
        // variables (see group footer note above).
        var leaves = parsed.result().leaves();
        for (int i = 0; i < leaves.size(); i++) {
            Map<String, Object> column =
                    columnByKey.get(leaves.get(i).key());
            if (column == null) {
                continue;
            }
            Map<String, Object> footer =
                    map(column.get("footerExpression"));
            AbstractColumn dj = djByKey.get(leaves.get(i).key());
            if (dj == null) {
                if (!footer.isEmpty()) {
                    throw unsupported(
                            "tổng cuối bảng trên cột ẩn");
                }
                continue;
            }
            if (!footer.isEmpty()) {
                builder.addGlobalFooterVariable(dj,
                        calculation(footer, masked, column),
                        footerStyle(table, column));
            }
        }
    }

    private DJCalculation calculation(Map<String, Object> expression,
                                      Set<String> masked,
                                      Map<String, Object> column) {
        if (!"FUNCTION".equals(str(expression.get("kind")))) {
            throw unsupported("tổng hợp không phải hàm tổng hợp");
        }
        // DynamicJasper aggregates the column it is attached to and
        // ignores the authored argument: SUM(qty) declared on the
        // amount column would silently total amount instead of qty
        // (QA 2026-12-27 F3). Only an argument that is exactly the
        // column's own field keeps flatten semantics; anything else
        // fails closed, including aggregates over computed/masked
        // columns.
        Map<String, Object> columnExpr = map(column.get("expression"));
        List<Map<String, Object>> args = list(expression.get("args"));
        boolean matches = args.size() == 1
                && "FIELD".equals(str(args.get(0).get("kind")))
                && "FIELD".equals(str(columnExpr.get("kind")))
                && str(args.get(0).get("ref")) != null
                && str(args.get(0).get("ref"))
                        .equals(str(columnExpr.get("ref")));
        if (!matches) {
            throw unsupported(
                    "tổng hợp không khớp trường của cột");
        }
        if (masked.contains(str(columnExpr.get("ref")))) {
            throw new JasperDesignCompiler.MaskedDependency(
                    List.of("subtotal:masked"));
        }
        if (expressionRefs(expression).stream()
                .anyMatch(masked::contains)) {
            throw new JasperDesignCompiler.MaskedDependency(
                    List.of("subtotal:masked"));
        }
        return switch (str(expression.get("function")) == null
                ? "" : str(expression.get("function"))) {
            case "SUM" -> DJCalculation.SUM;
            case "COUNT" -> DJCalculation.COUNT;
            case "AVERAGE" -> DJCalculation.AVERAGE;
            case "MIN" -> DJCalculation.LOWEST;
            case "MAX" -> DJCalculation.HIGHEST;
            case "DISTINCT_COUNT" -> DJCalculation.DISTINCT_COUNT;
            case "STDDEV" -> DJCalculation.STANDARD_DEVIATION;
            case "VARIANCE" -> DJCalculation.VARIANCE;
            default -> throw unsupported("hàm tổng hợp "
                    + str(expression.get("function")));
        };
    }

    // ---------------------------------------------------------------
    // Bands: title / page footer / chart / crosstab
    // ---------------------------------------------------------------

    private void applyBands(DynamicReportBuilder builder,
                            Map<String, Object> definition,
                            Map<String, Object> table,
                            Map<String, AbstractColumn> djByKey,
                            Map<String, DJGroup> djGroups,
                            Map<String, Map<String, Object>> fieldByKey,
                            Set<String> masked) {
        List<String> titleTexts = new ArrayList<>();
        for (Map<String, Object> band : list(definition.get("bands"))) {
            String bandType = str(band.get("type"));
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                String type = str(element.get("type"));
                switch (type == null ? "" : type) {
                    case "TEXT" -> {
                        String text = str(element.get("text"));
                        if ("TITLE".equals(bandType)) {
                            if (ReportPlaceholder.hasPlaceholder(text)) {
                                throw unsupported(
                                        "tiêu đề chứa trường dữ liệu");
                            }
                            titleTexts.add(text == null ? "" : text);
                        } else if ("PAGE_FOOTER".equals(bandType)
                                || "PAGE_HEADER".equals(bandType)) {
                            if (ReportPlaceholder.hasPlaceholder(text)) {
                                throw unsupported(
                                        "đầu/chân trang chứa trường");
                            }
                            builder.addAutoText(literal(text),
                                    "PAGE_HEADER".equals(bandType)
                                            ? AutoText.POSITION_HEADER
                                            : AutoText.POSITION_FOOTER,
                                    AutoText.ALIGNMENT_LEFT);
                        } else if ("SUMMARY".equals(bandType)) {
                            throw unsupported("chữ tự do cuối báo cáo");
                        }
                        // GROUP_HEADER/GROUP_FOOTER text is consumed
                        // by the group lowering above.
                    }
                    case "PAGE_NUMBER" -> builder.addAutoText(
                            AutoText.AUTOTEXT_PAGE_X_SLASH_Y,
                            "PAGE_HEADER".equals(bandType)
                                    ? AutoText.POSITION_HEADER
                                    : AutoText.POSITION_FOOTER,
                            AutoText.ALIGNMENT_RIGHT,
                            AutoText.PATTERN_DATE_DATE_ONLY);
                    case "CHART" -> applyChart(builder, definition,
                            element, djByKey, djGroups, masked);
                    case "CROSSTAB" -> applyCrosstab(builder,
                            definition, element, bandType,
                            fieldByKey, masked);
                    default -> {
                        // TABLE handled by the column lowering.
                    }
                }
            }
        }
        if (titleTexts.size() > 2) {
            throw unsupported("hơn hai dòng tiêu đề");
        }
        if (!titleTexts.isEmpty()) {
            builder.setTitle(literal(titleTexts.get(0)));
            builder.setTitleHeight(22);
        }
        if (titleTexts.size() > 1) {
            builder.setSubtitle(literal(titleTexts.get(1)));
            builder.setSubtitleHeight(18);
        }
    }

    private void applyChart(DynamicReportBuilder builder,
                            Map<String, Object> definition,
                            Map<String, Object> element,
                            Map<String, AbstractColumn> djByKey,
                            Map<String, DJGroup> djGroups,
                            Set<String> masked) {
        Map<String, Object> chart = map(element.get("chart"));
        String chartType = str(chart.get("chartType"));
        byte djType = switch (chartType == null ? "" : chartType) {
            case "COLUMN", "BAR" -> DJChart.BAR_CHART;
            case "PIE", "DOUGHNUT" -> DJChart.PIE_CHART;
            default -> throw unsupported("biểu đồ " + chartType);
        };
        Map<String, Object> category =
                map(chart.get("categoryExpression"));
        Map<String, Object> value = map(chart.get("valueExpression"));
        if (!"FIELD".equals(str(category.get("kind")))
                || !"FIELD".equals(str(value.get("kind")))) {
            throw unsupported("biểu đồ theo biểu thức tính toán");
        }
        String categoryField = str(category.get("ref"));
        String valueField = str(value.get("ref"));
        if (masked.contains(categoryField)
                || masked.contains(valueField)) {
            throw new JasperDesignCompiler.MaskedDependency(
                    List.of("chart:" + str(element.get("key"))));
        }
        DJGroup group = null;
        for (Map<String, Object> groupDef
                : list(definition.get("groups"))) {
            if (categoryField.equals(str(groupDef.get("field")))) {
                group = djGroups.get(str(groupDef.get("key")));
                break;
            }
        }
        if (group == null) {
            throw unsupported(
                    "biểu đồ theo trường không phải trường nhóm");
        }
        AbstractColumn valueColumn = null;
        Map<String, Object> tableElement = ReportTableEngine
                .tableElement(definition,
                        ReportTableEngine.DYNAMICJASPER);
        for (Map<String, Object> column : list(
                map(tableElement.get("table")).get("columns"))) {
            Map<String, Object> expr = map(column.get("expression"));
            if ("FIELD".equals(str(expr.get("kind")))
                    && valueField.equals(str(expr.get("ref")))) {
                valueColumn = djByKey.get(str(column.get("key")));
                break;
            }
        }
        if (valueColumn == null) {
            throw unsupported(
                    "biểu đồ theo trường không có cột bảng");
        }
        try {
            builder.addChart(new DJChartBuilder()
                    .addType(djType)
                    .addOperation(DJChart.CALCULATION_SUM)
                    .addColumnsGroup(group)
                    .addColumn(valueColumn)
                    .setHeight((int) Math.round(ReportTableLayout
                            .lengthMm(map(element.get("height")))
                            * MM_TO_PT))
                    .setWidth((int) Math.round(ReportTableLayout
                            .lengthMm(map(element.get("width")))
                            * MM_TO_PT))
                    .setPosition(ar.com.fdvs.dj.domain
                            .DJChartOptions.POSITION_HEADER)
                    .setShowLegend(false)
                    .setShowLabels(true)
                    .build());
        } catch (Exception e) {
            throw new IllegalStateException(
                    "REPORT_DYNAMICJASPER: không dựng được biểu đồ", e);
        }
    }

    private void applyCrosstab(DynamicReportBuilder builder,
                               Map<String, Object> definition,
                               Map<String, Object> element,
                               String bandType,
                               Map<String, Map<String, Object>>
                                       fieldByKey,
                               Set<String> masked) {
        Map<String, Object> spec = map(element.get("crosstab"));
        String rowField = str(spec.get("rowField"));
        String columnField = str(spec.get("columnField"));
        String measureField = str(spec.get("measureField"));
        if (masked.contains(rowField) || masked.contains(columnField)
                || masked.contains(measureField)) {
            throw new JasperDesignCompiler.MaskedDependency(
                    List.of("crosstab:" + str(element.get("key"))));
        }
        for (String field : List.of(rowField, columnField,
                measureField)) {
            if (!fieldByKey.containsKey(field)) {
                throw unsupported(
                        "bảng chéo trỏ trường không tồn tại: " + field);
            }
        }
        String format = str(spec.get("format"));
        if (format != null && !SAFE_PATTERN.matcher(format).matches()) {
            throw unsupported("định dạng bảng chéo ngoài danh sách");
        }
        boolean totals = !Boolean.FALSE.equals(spec.get("showTotals"));
        Style header = headerStyle(map(ReportTableEngine.tableElement(
                definition, ReportTableEngine.DYNAMICJASPER)
                .get("table")), null);
        Style cell = style("djCrosstabCell", 9, false, null, null,
                "RIGHT", Map.of());
        CrosstabBuilder crosstab = new CrosstabBuilder()
                .useMainReportDatasource(true)
                .setUseFullWidth(true)
                .setMainHeaderTitle(literal(str(spec.get("rowLabel"))))
                .addRow(literal(str(fieldByKey.get(rowField)
                                .get("label"))), rowField,
                        classOf(str(fieldByKey.get(rowField)
                                .get("type"))).getName(), totals)
                .addColumn(literal(str(fieldByKey.get(columnField)
                                .get("label"))), columnField,
                        classOf(str(fieldByKey.get(columnField)
                                .get("type"))).getName(), totals)
                .addMeasure(measureField,
                        classOf(str(fieldByKey.get(measureField)
                                .get("type"))).getName(),
                        calculation(Map.of("kind", "FUNCTION",
                                "function", str(spec.get(
                                        "aggregation")) == null
                                        ? "SUM"
                                        : str(spec.get("aggregation")),
                                "args", List.of(Map.of("kind", "FIELD",
                                        "ref", measureField))),
                                masked,
                                Map.of("expression", Map.of(
                                        "kind", "FIELD",
                                        "ref", measureField))),
                        format == null ? "#,##0" : format, cell)
                .setHeaderStyle(header)
                .setCellDimension(90, 18)
                .setRowHeaderWidth(120)
                .setColumnHeaderHeight(18);
        if ("SUMMARY".equals(bandType)
                || "GROUP_FOOTER".equals(bandType)) {
            builder.addFooterCrosstab(crosstab.build());
        } else {
            builder.addHeaderCrosstab(crosstab.build());
        }
    }

    // ---------------------------------------------------------------
    // Authored group header/footer text
    // ---------------------------------------------------------------

    /** Prefix before {{groupField}} in the authored group header. */
    private String groupHeaderPrefix(Map<String, Object> definition,
                                     Map<String, Object> group) {
        String text = bandText(definition, "GROUP_HEADER",
                str(group.get("key")));
        if (text == null) {
            return null;
        }
        Matcher matcher = PLACEHOLDER.matcher(text);
        if (!matcher.find()
                || !str(group.get("field")).equals(matcher.group(1))) {
            throw unsupported("đầu nhóm không theo mẫu trường nhóm");
        }
        String prefix = text.substring(0, matcher.start()).trim();
        String suffix = text.substring(matcher.end()).trim();
        if (!suffix.isEmpty()) {
            throw unsupported("đầu nhóm có chữ sau trường nhóm");
        }
        return prefix.replaceAll("[:：]\\s*$", "");
    }

    private String groupFooterNote(Map<String, Object> definition,
                                   Map<String, Object> group) {
        String text = bandText(definition, "GROUP_FOOTER",
                str(group.get("key")));
        if (text == null) {
            return null;
        }
        if (ReportPlaceholder.hasPlaceholder(text)) {
            throw unsupported("cuối nhóm chứa trường dữ liệu");
        }
        return text;
    }

    private String bandText(Map<String, Object> definition,
                            String bandType, String groupKey) {
        String found = null;
        for (Map<String, Object> band : list(definition.get("bands"))) {
            if (!bandType.equals(str(band.get("type")))
                    || !groupKey.equals(str(band.get("groupKey")))) {
                continue;
            }
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                if (!"TEXT".equals(str(element.get("type")))) {
                    throw unsupported("phần tử " + str(element.get("type"))
                            + " trong vùng nhóm");
                }
                if (found != null) {
                    throw unsupported("nhiều dòng chữ trong vùng nhóm");
                }
                found = str(element.get("text"));
            }
        }
        return found;
    }

    // ---------------------------------------------------------------
    // Styles / page / literals
    // ---------------------------------------------------------------

    private Style headerStyle(Map<String, Object> table,
                              Map<String, Object> column) {
        Map<String, Object> style = map(table.get("style"));
        Map<String, Object> cell = column == null ? Map.of()
                : ReportTableLayout.cellDef(column, "headerCell");
        String background = firstStr(cell.get("backgroundColor"),
                style.get("headerBackgroundColor"), "#ffffff");
        String color = firstStr(cell.get("color"),
                style.get("headerColor"), "#0f172a");
        Style out = style("djHeader", fontSize(cell, 9),
                !Boolean.FALSE.equals(style.get("headerBold"))
                        || Boolean.TRUE.equals(cell.get("bold")),
                background, color,
                column == null ? "CENTER"
                        : firstStr(column.get("headerAlign"), "CENTER"),
                table);
        applyWrap(out, column == null ? "WRAP"
                : ReportTableLayout.headerWrapMode(column));
        return out;
    }

    private Style detailStyle(Map<String, Object> table,
                              Map<String, Object> column) {
        Map<String, Object> cell = column == null ? Map.of()
                : ReportTableLayout.cellDef(column, "cell");
        Style out = style("djDetail", fontSize(cell, 9),
                Boolean.TRUE.equals(cell.get("bold")),
                str(cell.get("backgroundColor")),
                str(cell.get("color")),
                column == null ? "LEFT"
                        : firstStr(column.get("align"), "LEFT"),
                table);
        applyWrap(out, column == null ? "WRAP"
                : ReportTableLayout.wrapMode(column));
        return out;
    }

    private Style footerStyle(Map<String, Object> table,
                              Map<String, Object> column) {
        Map<String, Object> style = map(table.get("style"));
        Map<String, Object> cell = column == null ? Map.of()
                : ReportTableLayout.cellDef(column, "footerCell");
        Style out = style("djFooter", fontSize(cell, 9), true,
                firstStr(cell.get("backgroundColor"),
                        style.get("footerBackgroundColor"), "#eef6f8"),
                str(cell.get("color")),
                column == null ? "LEFT"
                        : firstStr(column.get("align"), "LEFT"),
                table);
        applyWrap(out, "WRAP");
        return out;
    }

    private Style style(String name, int fontSize, boolean bold,
                        String background, String color, String align,
                        Map<String, Object> table) {
        Style style = new Style(name);
        style.setFont(new Font(fontSize,
                ReportFonts.resolve(str(map(table.get("style"))
                        .get("fontFamily"))), bold));
        style.setHorizontalAlign(switch (align == null ? "LEFT" : align) {
            case "RIGHT" -> HorizontalAlign.RIGHT;
            case "CENTER" -> HorizontalAlign.CENTER;
            case "JUSTIFY" -> HorizontalAlign.JUSTIFY;
            default -> HorizontalAlign.LEFT;
        });
        style.setVerticalAlign(VerticalAlign.MIDDLE);
        if (background != null) {
            style.setBackgroundColor(parseColor(background));
            style.setTransparency(Transparency.OPAQUE);
        } else {
            style.setTransparency(Transparency.TRANSPARENT);
        }
        if (color != null) {
            style.setTextColor(parseColor(color));
        }
        if (name.startsWith("djTitle")
                || name.startsWith("djSubtitle")) {
            style.setBorder(Border.NO_BORDER());
            return style;
        }
        boolean groupNote = name.startsWith("djGroupNote");
        if (groupNote) {
            // A long authored note wraps inside its solved
            // height; without stretch it clips or overlaps
            // the grand total below it. Border still follows
            // the table preset below (S16 RG-BRD-001: the note
            // cell lost its bottom border under GRID while
            // canvas/Pageless/native drew it).
            style.setStretchWithOverflow(true);
            style.setPaddingLeft(4);
            style.setPaddingRight(4);
            style.setPaddingTop(2);
            style.setPaddingBottom(2);
        }
        Map<String, Object> tableStyle = map(table.get("style"));
        String preset = firstStr(tableStyle.get("borderPreset"),
                "GRID");
        float width = tableStyle.get("borderWidthPt") instanceof Number n
                ? (float) Math.max(0, Math.min(3, n.doubleValue()))
                : 0.5f;
        byte lineStyle = switch (firstStr(
                tableStyle.get("borderStyle"), "SOLID")) {
            case "DASHED" -> Border.BORDER_STYLE_DASHED;
            case "DOTTED" -> Border.BORDER_STYLE_DOTTED;
            case "DOUBLE" -> Border.BORDER_STYLE_DOUBLE;
            default -> Border.BORDER_STYLE_SOLID;
        };
        Color borderColor = parseColor(firstStr(
                tableStyle.get("borderColor"), "#94a3b8"));
        Border border = new Border(width, lineStyle, borderColor);
        switch (preset) {
            case "NONE" -> style.setBorder(Border.NO_BORDER());
            case "HORIZONTAL" -> {
                style.setBorderBottom(border);
                style.setBorderTop(border);
            }
            case "OUTER" -> style.setBorder(border);
            default -> style.setBorder(border);
        }
        if (groupNote) {
            return style;
        }
        int padding = tableStyle.get("cellPaddingPt") instanceof Number n
                ? (int) Math.round(Math.max(0,
                        Math.min(12, n.doubleValue())))
                : 4;
        style.setPaddingLeft(padding);
        style.setPaddingRight(padding);
        int paddingV = tableStyle.get("cellPaddingVerticalPt")
                instanceof Number n
                ? (int) Math.round(Math.max(0,
                        Math.min(8, n.doubleValue())))
                : 2;
        style.setPaddingTop(paddingV);
        style.setPaddingBottom(paddingV);
        style.setStretchWithOverflow(true);
        return style;
    }

    private void applyWrap(Style style, String wrapMode) {
        switch (wrapMode == null ? "WRAP" : wrapMode) {
            case "CLIP", "ELLIPSIS" -> style.setStretchWithOverflow(false);
            case "SCALE_FONT" -> {
                style.setStretchWithOverflow(false);
                style.SetTextAdjust(TextAdjustEnum.SCALE_FONT);
            }
            default -> style.setStretchWithOverflow(true);
        }
    }

    private void applyPage(DynamicReportBuilder builder,
                           Map<String, Object> definition) {
        Map<String, Object> page = map(definition.get("page"));
        double[] size = ReportPageLayout.sizeMm(page);
        boolean landscape = "LANDSCAPE".equals(
                str(page.get("orientation")));
        int widthPt = (int) Math.round(
                (landscape ? size[1] : size[0]) * MM_TO_PT);
        int heightPt = (int) Math.round(
                (landscape ? size[0] : size[1]) * MM_TO_PT);
        // DynamicJasper Page constructor is (height, width,
        // portrait) — swapping them silently prints landscape
        // geometry on a portrait definition (verified 2026-12-27).
        builder.setPageSizeAndOrientation(
                new Page(heightPt, widthPt, !landscape));
        Map<String, Object> margins = map(page.get("margins"));
        builder.setMargins(
                pt(margins.get("top")), pt(margins.get("bottom")),
                pt(margins.get("left")), pt(margins.get("right")));
    }

    private double printableMm(Map<String, Object> definition) {
        Map<String, Object> page = map(definition.get("page"));
        double[] size = ReportPageLayout.sizeMm(page);
        boolean landscape = "LANDSCAPE".equals(
                str(page.get("orientation")));
        Map<String, Object> margins = map(page.get("margins"));
        return (landscape ? size[1] : size[0])
                - ReportTableLayout.lengthMm(map(margins.get("left")))
                - ReportTableLayout.lengthMm(map(margins.get("right")));
    }

    /**
     * DynamicJasper embeds titles/labels into generated Jasper
     * expressions without escaping (verified 2026-12-27: a quote
     * breaks compilation and {@code $P{...}} becomes a parameter
     * reference). Escape every literal before it reaches a builder
     * so template text can never become expression code.
     */
    public static String literal(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> out.append(c);
            }
        }
        return out.toString()
                .replace("$P{", "$\u200bP{")
                .replace("$F{", "$\u200bF{")
                .replace("$V{", "$\u200bV{")
                .replace("$R{", "$\u200bR{")
                .replace("$X{", "$\u200bX{");
    }

    // ---------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------

    private String reportName(Map<String, Object> definition,
                              Map<String, Map<String,
                                      ReportContentProfile
                                              .ColumnContent>> profile,
                              Set<String> masked, int groupCount) {
        String key = str(definition.get("key"));
        String hash = ReportContentHash.of(definition);
        int suffix = Math.abs((hash + profile + masked + groupCount)
                .hashCode());
        return "dj_" + (key == null ? "report"
                : key.replaceAll("[^A-Za-z0-9_]", "_"))
                + "_" + Integer.toHexString(suffix);
    }

    private boolean rowNumberEnabled(Map<String, Object> table) {
        return Boolean.TRUE.equals(
                map(table.get("rowNumber")).get("enabled"));
    }

    private String emptyGroupLabel(Map<String, Object> definition) {
        String locale = str(definition.get("locale"));
        return locale != null && locale.startsWith("en")
                ? "(No value)" : "(Không có giá trị)";
    }

    private Set<String> expressionRefs(Map<String, Object> expression) {
        Set<String> refs = new LinkedHashSet<>();
        collectRefs(expression, refs);
        return refs;
    }

    private void collectRefs(Map<String, Object> expression,
                             Set<String> refs) {
        if (expression == null || expression.isEmpty()) {
            return;
        }
        if ("FIELD".equals(str(expression.get("kind")))) {
            String ref = str(expression.get("ref"));
            if (ref != null) {
                refs.add(ref);
            }
        }
        if (expression.get("args") instanceof List<?> args) {
            for (Object arg : args) {
                collectRefs(map(arg), refs);
            }
        }
    }

    private String expressionClass(Map<String, Object> expression,
                                   Map<String, Object> column,
                                   Map<String, Map<String, Object>>
                                           fieldByKey) {
        String kind = str(expression.get("kind"));
        if ("FIELD".equals(kind)) {
            Map<String, Object> field = fieldByKey.get(
                    str(expression.get("ref")));
            return classOf(field == null ? null
                    : str(field.get("type"))).getName();
        }
        if ("FUNCTION".equals(kind)) {
            return switch (str(expression.get("function")) == null
                    ? "" : str(expression.get("function"))) {
                case "AMOUNT_WORDS_VI", "FORMAT_NUMBER", "FORMAT_DATE",
                        "CONCAT", "UPPER", "LOWER", "TRIM" ->
                        String.class.getName();
                case "IS_NULL" -> Boolean.class.getName();
                default -> BigDecimal.class.getName();
            };
        }
        String format = str(column.get("format"));
        if (format != null && format.contains("#")) {
            return BigDecimal.class.getName();
        }
        return Object.class.getName();
    }

    private Class<?> classOf(String type) {
        return switch (type == null ? "" : type) {
            case "NUMBER", "MONEY" -> BigDecimal.class;
            case "BOOLEAN" -> Boolean.class;
            case "DATE" -> LocalDate.class;
            case "DATETIME" -> LocalDateTime.class;
            default -> String.class;
        };
    }

    private String parameterClass(String type) {
        return switch (type == null ? "" : type) {
            case "NUMBER" -> BigDecimal.class.getName();
            case "BOOLEAN" -> Boolean.class.getName();
            case "DATE" -> LocalDate.class.getName();
            case "DATETIME" -> LocalDateTime.class.getName();
            default -> String.class.getName();
        };
    }

    private List<Map<String, Object>> allFields(
            Map<String, Object> dataset) {
        List<Map<String, Object>> fields =
                new ArrayList<>(list(dataset.get("fields")));
        Map<String, Object> detail = map(dataset.get("detail"));
        if (!detail.isEmpty()) {
            fields.addAll(list(detail.get("fields")));
        }
        return fields;
    }

    private int pt(Object length) {
        return (int) Math.round(
                ReportTableLayout.lengthMm(map(length)) * MM_TO_PT);
    }

    private int fontSize(Map<String, Object> cell, int fallback) {
        return cell.get("fontSizePt") instanceof Number n
                ? (int) Math.round(Math.max(6,
                        Math.min(24, n.doubleValue())))
                : fallback;
    }

    private Color parseColor(String hex) {
        if (hex == null || !hex.matches("^#[0-9A-Fa-f]{6}$")) {
            return Color.BLACK;
        }
        return new Color(Integer.parseInt(hex.substring(1), 16));
    }

    private String firstStr(Object... values) {
        for (Object value : values) {
            if (value instanceof String s && !s.isBlank()) {
                return s;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map
                ? (Map<String, Object>) value : Map.of();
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

    /**
     * IR supplement for DynamicJasper footer geometry. DynamicJasper
     * stacks a subtotal label above its value, omits blank footer
     * cells, and prints the final group note inside the last group
     * footer. The canonical geometry instead is one footer row with
     * shared y/height/bottom for label/value/blank cells, then
     * detail -> Cộng -> Tổng cộng -> final Ghi chú. This layout
     * manager normalises the generated Jasper design at design time
     * (never by swapping printed text), so pagination and
     * PDF/XLSX/DOCX exporters all see the same closing order.
     */
    static final class SupplementLayoutManager
            extends ClassicLayoutManager {
        private static final String BLANK_KEY =
                "__dj_footer_blank:";
        private static final String DEFERRED_NOTE_KEY =
                "__dj_deferred_note";

        private final FooterGeometry geometry;
        private final String headerMode;
        private final java.util.Set<String> headerLabels;

        SupplementLayoutManager(FooterGeometry geometry,
                String headerMode,
                java.util.Set<String> headerLabels) {
            this.geometry = geometry;
            this.headerMode = headerMode == null
                    ? "REPEAT" : headerMode;
            this.headerLabels = headerLabels == null
                    ? java.util.Set.of() : headerLabels;
        }

        @Override
        protected void layoutGroupVariables(DJGroup group,
                JRDesignGroup jrGroup, int yOffset) {
            super.layoutGroupVariables(group, jrGroup, yOffset);
            GroupFooterGeometry groupGeometry =
                    geometry.groups().get(group.getName());
            if (groupGeometry != null) {
                normalizeGroupFooter(jrGroup, groupGeometry);
            }
        }

        @Override
        protected void endLayout() {
            super.endLayout();
            normalizeHeaderTiling();
            normalizeHeaderMode();
            normalizeGroupFooters();
            normalizeGlobalFooterGroup();
            normalizeSummary();
        }


        /** RG-HDR-001 supplement: DynamicJasper only knows
         *  printColumnNames (every page) and group headers with
         *  column names under each master. FIRST moves the
         *  ungrouped column header from the page header into the
         *  title band (first page only) and puts grouped column
         *  headers in their own group-header band printed only
         *  on page 1, so continuation pages and later masters
         *  carry no repeated header and no blank header row.
         *  NONE removes column-header elements everywhere. */
        private void normalizeHeaderMode() {
            if ("REPEAT".equals(headerMode) || getDesign() == null
                    || headerLabels.isEmpty()) {
                return;
            }
            // Ungrouped: column names live in the page header
            // or the dedicated column-header band. FIRST keeps
            // them in place (below the title, which DynamicJasper
            // lays out after endLayout) but prints only on page 1;
            // NONE removes them.
            for (Object bandRaw : new Object[] {
                    getDesign().getPageHeader(),
                    getDesign().getColumnHeader()}) {
                if (!(bandRaw instanceof JRDesignBand ph)) {
                    continue;
                }
                List<JRDesignElement> headers = headerElements(ph);
                if (headers.isEmpty()) {
                    continue;
                }
                if ("NONE".equals(headerMode)) {
                    int top = headers.stream()
                            .mapToInt(JRDesignElement::getY).min()
                            .orElse(0);
                    int bottom = headers.stream().mapToInt(
                            e -> e.getY() + e.getHeight()).max()
                            .orElse(top);
                    headers.forEach(ph::removeElement);
                    ph.setHeight(Math.max(0, ph.getHeight()
                            - (bottom - top)));
                } else {
                    for (JRDesignElement e : headers) {
                        e.setPrintWhenExpression(
                                new JRDesignExpression(
                                        "$V{PAGE_NUMBER} == 1"));
                        e.setRemoveLineWhenBlank(true);
                    }
                    if (elements(ph).size() == headers.size()) {
                        ph.setPrintWhenExpression(
                                new JRDesignExpression(
                                        "$V{PAGE_NUMBER} == 1"));
                    }
                }
            }
            // Grouped: column names under each master block.
            for (Object raw : getDesign().getGroupsList()) {
                if (!(raw instanceof JRDesignGroup jrGroup)) {
                    continue;
                }
                JRDesignSection section = (JRDesignSection)
                        jrGroup.getGroupHeaderSection();
                for (Object bandRaw : List.of(section.getBands())) {
                    if (!(bandRaw instanceof JRDesignBand band)) {
                        continue;
                    }
                    List<JRDesignElement> headers =
                            headerElements(band);
                    if (headers.isEmpty()) {
                        continue;
                    }
                    int top = headers.stream()
                            .mapToInt(JRDesignElement::getY).min()
                            .orElse(0);
                    int bottom = headers.stream().mapToInt(
                            e -> e.getY() + e.getHeight()).max()
                            .orElse(top);
                    headers.forEach(band::removeElement);
                    band.setHeight(Math.max(1, band.getHeight()
                            - (bottom - top)));
                    if ("FIRST".equals(headerMode)) {
                        JRDesignBand headerBand = new JRDesignBand();
                        headerBand.setHeight(bottom - top);
                        headerBand.setSplitType(
                                SplitTypeEnum.PREVENT);
                        headerBand.setPrintWhenExpression(
                                new JRDesignExpression(
                                        "$V{PAGE_NUMBER} == 1"));
                        for (JRDesignElement e : headers) {
                            e.setY(e.getY() - top);
                            headerBand.addElement(e);
                        }
                        section.addBand(headerBand);
                    }
                }
            }
        }

        /** Column-group (colspan) headers stack two rows; the
         *  single-column headers beside them kept the plain
         *  header height, leaving a borderless gap under them
         *  (flat border oracle: tiled area < header rect).
         *  Full-height header cells stretch with the band
         *  container at fill time. */
        private void normalizeHeaderTiling() {
            if (getDesign() == null || headerLabels.isEmpty()) {
                return;
            }
            List<JRDesignBand> bands = new ArrayList<>();
            if (getDesign().getPageHeader() instanceof JRDesignBand ph) {
                bands.add(ph);
            }
            if (getDesign().getColumnHeader()
                    instanceof JRDesignBand ch) {
                bands.add(ch);
            }
            for (Object raw : getDesign().getGroupsList()) {
                if (raw instanceof JRDesignGroup jrGroup) {
                    JRDesignSection section = (JRDesignSection)
                            jrGroup.getGroupHeaderSection();
                    for (Object bandRaw : List.of(section.getBands())) {
                        if (bandRaw instanceof JRDesignBand band) {
                            bands.add(band);
                        }
                    }
                }
            }
            for (JRDesignBand band : bands) {
                List<JRDesignElement> headers = headerElements(band);
                if (headers.size() < 2) {
                    continue;
                }
                int top = headers.stream()
                        .mapToInt(JRDesignElement::getY).min()
                        .orElse(0);
                int bottom = headers.stream().mapToInt(
                        e -> e.getY() + e.getHeight()).max()
                        .orElse(0);
                for (JRDesignElement e : headers) {
                    // Design geometry already tiles; the gap
                    // opens at fill time when wrapped header
                    // text stretches the band (single 28pt vs
                    // group stack 19+14=33pt). Full-height
                    // header cells must stretch with the band
                    // container, like native table cells.
                    if (e.getY() == top
                            && e.getY() + e.getHeight() == bottom) {
                        e.setStretchType(
                                net.sf.jasperreports.engine.type
                                        .StretchTypeEnum
                                        .CONTAINER_HEIGHT);
                    } else if (e.getY() > top) {
                        // Child row under a colspan header: DJ
                        // design bottom sits 1pt short of the
                        // band and fill stretch keeps the gap.
                        // Grow the child to the design bottom
                        // and pin it to the band bottom so fill
                        // stretch lands on the same edge as the
                        // full-height cells.
                        e.setStretchType(
                                net.sf.jasperreports.engine.type
                                        .StretchTypeEnum
                                        .CONTAINER_BOTTOM);
                    }
                }
            }
        }

        private List<JRDesignElement> headerElements(
                JRDesignBand band) {
            List<JRDesignElement> out = new ArrayList<>();
            for (JRDesignElement e : elements(band)) {
                String text = null;
                if (e instanceof JRDesignStaticText staticText) {
                    text = staticText.getText();
                } else if (e instanceof JRDesignTextField field
                        && field.getExpression() != null) {
                    // DynamicJasper column titles are literal
                    // text-field expressions: "Tên hàng".
                    String expr = field.getExpression().getText();
                    if (expr != null && expr.length() >= 2
                            && expr.startsWith("\"")
                            && expr.endsWith("\"")) {
                        text = expr.substring(1, expr.length() - 1);
                    }
                }
                if (text != null && headerLabels.contains(
                        text.strip())) {
                    out.add(e);
                }
            }
            return out;
        }

        private GroupFooterGeometry groupGeometryOf(
                String jrGroupName) {
            GroupFooterGeometry found =
                    geometry.groups().get(jrGroupName);
            return found != null ? found
                    : geometry.groups().get("dj_" + jrGroupName);
        }

        private void normalizeGroupFooters() {
            if (getDesign() == null) {
                return;
            }
            for (Object raw : getDesign().getGroupsList()) {
                if (raw instanceof JRDesignGroup jrGroup) {
                    GroupFooterGeometry groupGeometry =
                            groupGeometryOf(jrGroup.getName());
                    if (groupGeometry != null) {
                        normalizeGroupFooter(jrGroup,
                                groupGeometry);
                    }
                }
            }
        }

        private void normalizeGroupFooter(JRDesignGroup jrGroup,
                GroupFooterGeometry groupGeometry) {
            if (jrGroup.getGroupFooterSection().getBands().length
                    == 0) {
                return;
            }
            JRDesignBand band = (JRDesignBand) jrGroup
                    .getGroupFooterSection().getBands()[0];
            int closingBottom = normalizeFooterBand(band,
                    groupGeometry.row(), groupGeometry.noteText(),
                    groupGeometry.noteHeight(),
                    groupGeometry.deferFinalNote(), "group");
            band.setHeight(Math.max(1, closingBottom));
            band.setSplitType(SplitTypeEnum.PREVENT);
        }

        /** Grand-total row may live in DynamicJasper's global-
         *  variables group footer instead of the summary band
         *  (flat reports): normalize/tile it there too, or the
         *  non-total leaf columns stay borderless holes. */
        private void normalizeGlobalFooterGroup() {
            if (getDesign() == null || !geometry.hasGrand()) {
                return;
            }
            for (Object raw : getDesign().getGroupsList()) {
                if (!(raw instanceof JRDesignGroup jrGroup)
                        || groupGeometryOf(jrGroup.getName())
                                != null
                        || jrGroup.getGroupFooterSection()
                                .getBands().length == 0) {
                    continue;
                }
                JRDesignBand band = (JRDesignBand) jrGroup
                        .getGroupFooterSection().getBands()[0];
                boolean footerRow = elements(band).stream()
                        .anyMatch(e -> e instanceof JRDesignTextField f
                                && expressionText(f) != null
                                && expressionText(f).contains(
                                        "variable-footer")
                                || e.getKey() != null
                                && e.getKey().contains("legend"));
                if (!footerRow) {
                    continue;
                }
                int closingBottom = normalizeFooterBand(band,
                        geometry.grand(), null, 0, false, "grand");
                if (closingBottom > 0) {
                    band.setHeight(Math.max(band.getHeight(),
                            closingBottom));
                }
            }
        }

        private void normalizeSummary() {
            if (!geometry.hasGrand()
                    && geometry.deferredNoteText() == null) {
                return;
            }
            if (getDesign() == null) {
                return;
            }
            JRDesignBand summary =
                    (JRDesignBand) getDesign().getSummary();
            if (summary == null) {
                summary = new JRDesignBand();
                getDesign().setSummary(summary);
            }
            int closingBottom = normalizeFooterBand(summary,
                    geometry.grand(), null, 0, false, "grand");
            if (geometry.deferredNoteText() != null) {
                JRDesignTextField note = deferredNoteElement(summary);
                // Grand row may live in the global-variables group
                // footer, not the summary band: then closingBottom
                // is 0 and the note starts the summary. Assuming
                // spacing+grandHeight here printed a blank footer
                // row between Tổng cộng and Ghi chú.
                int noteY = closingBottom;
                note.setX(0);
                note.setY(noteY);
                note.setWidth(geometry.totalWidth());
                note.setHeight(geometry.deferredNoteHeight());
                note.setTextAdjust(TextAdjustEnum.STRETCH_HEIGHT);
                note.setPrintWhenExpression(null);
                note.setRemoveLineWhenBlank(false);
                note.setPositionType(
                        PositionTypeEnum.FIX_RELATIVE_TO_TOP);
                closingBottom = Math.max(closingBottom,
                        noteY + geometry.deferredNoteHeight());
            }
            shiftOtherSummaryElements(summary, closingBottom);
            int bottom = closingBottom;
            for (JRDesignElement element : elements(summary)) {
                bottom = Math.max(bottom,
                        element.getY() + element.getHeight());
            }
            summary.setHeight(Math.max(1, bottom));
        }

        private JRDesignTextField deferredNoteElement(
                JRDesignBand summary) {
            for (JRDesignElement element : elements(summary)) {
                if (DEFERRED_NOTE_KEY.equals(element.getKey())
                        && element instanceof JRDesignTextField field) {
                    return field;
                }
            }
            JRDesignTextField template = outermostNoteTemplate();
            JRDesignTextField note;
            if (template != null) {
                note = (JRDesignTextField) template.clone();
            } else {
                note = new JRDesignTextField();
                note.setExpression(new JRDesignExpression(
                        "\"" + literal(geometry.deferredNoteText())
                                + "\""));
                addStyleToDesign(geometry.noteStyle());
                applyStyleToElement(geometry.noteStyle(), note);
            }
            note.setKey(DEFERRED_NOTE_KEY);
            summary.addElement(note);
            return note;
        }

        private JRDesignTextField outermostNoteTemplate() {
            if (getDesign() == null) {
                return null;
            }
            for (Object raw : getDesign().getGroupsList()) {
                if (!(raw instanceof JRDesignGroup jrGroup)) {
                    continue;
                }
                GroupFooterGeometry groupGeometry =
                        groupGeometryOf(jrGroup.getName());
                if (groupGeometry == null
                        || !groupGeometry.deferFinalNote()
                        || jrGroup.getGroupFooterSection()
                                .getBands().length == 0) {
                    continue;
                }
                JRDesignBand band = (JRDesignBand) jrGroup
                        .getGroupFooterSection().getBands()[0];
                for (JRDesignElement element : elements(band)) {
                    if (element instanceof JRDesignTextField field
                            && isNoteField(field,
                                    groupGeometry.noteText())) {
                        return field;
                    }
                }
            }
            return null;
        }

        private int normalizeFooterBand(JRDesignBand band,
                FooterRowGeometry row, String noteText,
                int noteHeight, boolean deferNote, String scope) {
            JRDesignTextField label = null;
            List<JRDesignTextField> values = new ArrayList<>();
            JRDesignTextField note = null;
            Map<String, JRDesignElement> blanks =
                    new LinkedHashMap<>();
            for (JRDesignElement element : elements(band)) {
                String key = element.getKey();
                if (key != null && key.startsWith(BLANK_KEY)) {
                    blanks.put(key, element);
                    continue;
                }
                if (DEFERRED_NOTE_KEY.equals(key)) {
                    continue;
                }
                if (element instanceof JRDesignTextField field) {
                    String text = expressionText(field);
                    if (text != null
                            && text.contains("variable-footer")) {
                        if (text.contains("_labelExpression")) {
                            label = field;
                        } else {
                            values.add(field);
                        }
                        continue;
                    }
                    if (noteText != null
                            && isNoteField(field, noteText)) {
                        note = field;
                        continue;
                    }
                    if ("grand".equals(scope) && row.hasLabel()
                            && label == null
                            && isGrandLabel(field)) {
                        label = field;
                    }
                } else if ("grand".equals(scope) && row.hasLabel()
                        && label == null
                        && element instanceof JRDesignStaticText text
                        && geometry.grandLabelText() != null
                        && geometry.grandLabelText().equals(
                                text.getText())) {
                    // Grand legend as static text: wrap it in the
                    // same geometry pass through a text field clone
                    // is unnecessary; static text shares the row.
                    text.setX(0);
                    text.setY(geometry.spacing());
                    text.setWidth(row.labelWidth(
                            geometry.columns()));
                    text.setHeight(row.height());
                    text.setHorizontalTextAlign(
                            horizontalAlign(row.labelAlign()));
                    text.setPrintWhenExpression(null);
                    text.setRemoveLineWhenBlank(false);
                    text.setPositionType(
                            PositionTypeEnum.FIX_RELATIVE_TO_TOP);
                    label = new JRDesignTextField();
                    label.setKey("__dj_grand_static_label");
                }
            }
            int rowY = row.height() > 0 ? geometry.spacing() : 0;
            if (label != null
                    && !"__dj_grand_static_label".equals(
                            label.getKey())) {
                label.setX(0);
                label.setY(rowY);
                label.setWidth(row.labelWidth(geometry.columns()));
                label.setHeight(row.height());
                label.setTextAdjust(TextAdjustEnum.CUT_TEXT);
                label.setHorizontalTextAlign(
                        horizontalAlign(row.labelAlign()));
                label.setPrintWhenExpression(null);
                label.setRemoveLineWhenBlank(false);
                label.setPositionType(
                        PositionTypeEnum.FIX_RELATIVE_TO_TOP);
            }
            values.sort(java.util.Comparator.comparingInt(
                    JRDesignElement::getX));
            List<Integer> valueColumns = new ArrayList<>(
                    row.valueColumns());
            valueColumns.sort(Integer::compareTo);
            for (int i = 0; i < Math.min(values.size(),
                    valueColumns.size()); i++) {
                FooterColumn column = geometry.columns()
                        .get(valueColumns.get(i));
                JRDesignTextField value = values.get(i);
                value.setX(column.x());
                value.setY(rowY);
                value.setWidth(column.width());
                value.setHeight(row.height());
                value.setTextAdjust(TextAdjustEnum.CUT_TEXT);
                value.setPrintWhenExpression(null);
                value.setRemoveLineWhenBlank(false);
                value.setPositionType(
                        PositionTypeEnum.FIX_RELATIVE_TO_TOP);
            }
            boolean rowPresent = label != null || !values.isEmpty()
                    || !"grand".equals(scope);
            if (row.height() > 0 && rowPresent) {
                JRDesignElement template = label != null
                        && !"__dj_grand_static_label".equals(
                                label.getKey()) ? label
                        : values.isEmpty() ? null : values.get(0);
                if (label == null && row.labelColumns() > 0) {
                    ensureBlank(band, blanks, scope + ":label",
                            template, 0, rowY,
                            row.labelWidth(geometry.columns()),
                            row.height());
                }
                for (int i = row.labelColumns();
                        i < geometry.columns().size(); i++) {
                    if (row.valueColumns().contains(i)) {
                        continue;
                    }
                    FooterColumn column = geometry.columns().get(i);
                    ensureBlank(band, blanks, scope + ":" + i,
                            template, column.x(), rowY,
                            column.width(), row.height());
                }
            }
            int closingBottom = row.height() > 0 && rowPresent
                    ? rowY + row.height() : 0;
            if (note != null && noteText != null) {
                int noteY = closingBottom;
                note.setX(0);
                note.setY(noteY);
                note.setWidth(geometry.totalWidth());
                note.setHeight(noteHeight);
                note.setTextAdjust(TextAdjustEnum.STRETCH_HEIGHT);
                if (deferNote) {
                    note.setPrintWhenExpression(
                            new JRDesignExpression(
                                    "$P{" + JasperDesignCompiler
                                            .TOTAL_ROWS_PARAMETER
                                            + "} == null || $V{"
                                            + "REPORT_COUNT}"
                                            + ".intValue() < $P{"
                                            + JasperDesignCompiler
                                                    .TOTAL_ROWS_PARAMETER
                                            + "}.intValue()"));
                    note.setRemoveLineWhenBlank(true);
                    note.setPositionType(PositionTypeEnum.FLOAT);
                } else {
                    note.setPrintWhenExpression(null);
                    note.setRemoveLineWhenBlank(false);
                    note.setPositionType(
                            PositionTypeEnum.FIX_RELATIVE_TO_TOP);
                }
                closingBottom = noteY + noteHeight;
            }
            return closingBottom;
        }

        private void ensureBlank(JRDesignBand band,
                Map<String, JRDesignElement> blanks, String suffix,
                JRDesignElement template, int x, int y, int width,
                int height) {
            String key = BLANK_KEY + suffix;
            JRDesignElement blank = blanks.get(key);
            if (blank == null) {
                if (template instanceof JRDesignTextField field) {
                    JRDesignTextField copy =
                            (JRDesignTextField) field.clone();
                    copy.setExpression(
                            new JRDesignExpression("\"\""));
                    copy.setPattern(null);
                    blank = copy;
                } else if (template instanceof JRDesignStaticText text) {
                    JRDesignStaticText copy =
                            (JRDesignStaticText) text.clone();
                    copy.setText("");
                    blank = copy;
                } else {
                    JRDesignStaticText text =
                            new JRDesignStaticText();
                    text.setText("");
                    addStyleToDesign(geometry.footerStyle());
                    applyStyleToElement(geometry.footerStyle(),
                            text);
                    blank = text;
                }
                blank.setKey(key);
                band.addElement(blank);
                blanks.put(key, blank);
            }
            blank.setX(x);
            blank.setY(y);
            blank.setWidth(width);
            blank.setHeight(height);
            blank.setPrintWhenExpression(null);
            blank.setRemoveLineWhenBlank(false);
            blank.setPositionType(
                    PositionTypeEnum.FIX_RELATIVE_TO_TOP);
            if (blank instanceof JRDesignTextField field) {
                field.setTextAdjust(TextAdjustEnum.CUT_TEXT);
            }
        }

        private void shiftOtherSummaryElements(JRDesignBand summary,
                int closingBottom) {
            List<JRDesignElement> other = new ArrayList<>();
            for (JRDesignElement element : elements(summary)) {
                String key = element.getKey();
                if (key != null && (key.startsWith(BLANK_KEY)
                        || DEFERRED_NOTE_KEY.equals(key))) {
                    continue;
                }
                if (element instanceof JRDesignTextField field) {
                    String text = expressionText(field);
                    if (text != null
                            && text.contains("variable-footer")) {
                        continue;
                    }
                    if (isGrandLabel(field)) {
                        continue;
                    }
                }
                if (element instanceof JRDesignStaticText text
                        && geometry.grandLabelText() != null
                        && geometry.grandLabelText().equals(
                                text.getText())) {
                    continue;
                }
                other.add(element);
            }
            if (other.isEmpty()) {
                return;
            }
            int minY = other.stream()
                    .mapToInt(JRDesignElement::getY).min()
                    .orElse(closingBottom);
            if (minY >= closingBottom) {
                return;
            }
            int delta = closingBottom - minY;
            for (JRDesignElement element : other) {
                element.setY(element.getY() + delta);
                element.setPositionType(PositionTypeEnum.FLOAT);
            }
        }

        private boolean isNoteField(JRDesignTextField field,
                String noteText) {
            String text = expressionText(field);
            return text != null && !text.contains("variable-footer")
                    && (text.contains("_labelExpression")
                            || (noteText != null
                                    && text.contains(noteText)));
        }

        private boolean isGrandLabel(JRDesignTextField field) {
            String text = expressionText(field);
            return text != null
                    && geometry.grandLabelText() != null
                    && text.contains(geometry.grandLabelText());
        }

        private String expressionText(JRDesignTextField field) {
            return field.getExpression() == null ? null
                    : field.getExpression().getText();
        }

        private HorizontalTextAlignEnum horizontalAlign(
                String align) {
            return switch (align == null ? "LEFT" : align) {
                case "RIGHT" -> HorizontalTextAlignEnum.RIGHT;
                case "CENTER" -> HorizontalTextAlignEnum.CENTER;
                case "JUSTIFY" -> HorizontalTextAlignEnum.JUSTIFIED;
                default -> HorizontalTextAlignEnum.LEFT;
            };
        }

        private List<JRDesignElement> elements(JRDesignBand band) {
            List<JRDesignElement> out = new ArrayList<>();
            if (band.getElements() != null) {
                for (Object element : band.getElements()) {
                    if (element instanceof JRDesignElement design) {
                        out.add(design);
                    }
                }
            }
            return out;
        }
    }
}
