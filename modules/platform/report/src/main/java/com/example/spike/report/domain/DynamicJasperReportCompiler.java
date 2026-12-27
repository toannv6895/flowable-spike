package com.example.spike.report.domain;

import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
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
import net.sf.jasperreports.engine.design.JRDesignGroup;
import net.sf.jasperreports.engine.design.JasperDesign;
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
    private static final Map<String, double[]> PAGE_MM = Map.of(
            "A4", new double[]{210, 297},
            "A5", new double[]{148, 210},
            "LETTER", new double[]{216, 279});
    private static final Pattern SAFE_PATTERN =
            Pattern.compile("^[#0,.\\-%/ :a-zA-Z]+$");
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
        private final String emptyLabel;

        public LabelExpression(String prefix, String field,
                               String emptyLabel) {
            this.prefix = prefix == null ? "" : prefix;
            this.field = field;
            this.emptyLabel = emptyLabel == null ? "" : emptyLabel;
        }

        @Override
        public Object evaluate(Map fields, Map variables,
                               Map parameters) {
            if (field == null) {
                return prefix;
            }
            Object value = fields == null ? null : fields.get(field);
            String text = value == null
                    || String.valueOf(value).isBlank()
                    ? emptyLabel : String.valueOf(value);
            return prefix + text;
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
        DynamicReport dynamicReport = buildDynamicReport(definition,
                maskedFieldKeys, contentProfile, outermostGroupCount);
        Map<String, Object> fillParameters = new HashMap<>();
        JasperReport report = DynamicJasperHelper
                .generateJasperReport(dynamicReport,
                        new SupplementLayoutManager(firstPageHeader(definition)), fillParameters);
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
        DynamicReport dynamicReport = buildDynamicReport(definition,
                maskedFieldKeys, contentProfile, outermostGroupCount);
        Map<String, Object> fillParameters = new HashMap<>();
        String jrxml = DynamicJasperHelper.generateJRXML(
                dynamicReport, new SupplementLayoutManager(firstPageHeader(definition)),
                fillParameters, "UTF-8");
        fillParameters.keySet().removeIf(
                key -> key.startsWith("REPORT_"));
        return new JrxmlCompiled(jrxml, Map.copyOf(fillParameters));
    }

    private DynamicReport buildDynamicReport(
            Map<String, Object> definition,
            Set<String> maskedFieldKeys,
            Map<String, Map<String, ReportContentProfile
                    .ColumnContent>> contentProfile,
            int outermostGroupCount) throws JRException {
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
        builder.setDefaultStyles(titleStyle, subtitleStyle,
                headerStyle, detailStyle);
        builder.setGrandTotalLegendStyle(footerStyle);
        builder.setDetailHeight(ReportFlowLayout.tableRowHeightPt(
                tableElement, "detail"));
        int headerLines = Math.max(1, parsed.result().leaves()
                .stream().mapToInt(
                        ReportColumnLayout.Leaf::headerLines)
                .max().orElse(1));
        builder.setHeaderHeight(ReportFlowLayout.tableRowHeightPt(
                tableElement, "header") * headerLines);
        builder.setFooterVariablesHeight(
                ReportFlowLayout.tableRowHeightPt(tableElement,
                        "footer"));
        String headerMode = str(table.get("headerMode"));
        if (headerMode == null) {
            // Same legacy mapping as the flatten compiler:
            // repeatHeader=false means FIRST, not NONE.
            headerMode = Boolean.FALSE.equals(
                    table.get("repeatHeader")) ? "FIRST" : "REPEAT";
        }
        boolean groupedHeader = !list(definition.get("groups"))
                .isEmpty();
        if ("FIRST".equals(headerMode) && groupedHeader) {
            // Grouped column headers live in the group header
            // band; moving only the flat column header to the
            // title would strand the master block. Fail closed
            // instead of printing the header on every page.
            throw unsupported(
                    "tiêu đề cột chỉ trang đầu khi có nhóm");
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
            DJGroup djGroup = group(definition, group, table,
                    tableElement, djByKey, fieldByKey, masked,
                    i == 0 && outermostGroupCount == 1);
            djGroups.put(str(group.get("key")), djGroup);
            builder.addGroup(djGroup);
        }
        applyFooter(builder, table, parsed, djByKey, djColumns,
                masked);
        applyBands(builder, definition, table, djByKey, djGroups,
                fieldByKey, masked);
        return builder.build();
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
                column.setTextFormatter(new java.text.DecimalFormat(
                        format, java.text.DecimalFormatSymbols
                                .getInstance(locale)));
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
            builder.setColspan(offset + start, count,
                    literal(span.label()),
                    headerStyle(table, null));
        }
    }

    // ---------------------------------------------------------------
    // Groups / footer
    // ---------------------------------------------------------------

    private DJGroup group(Map<String, Object> definition,
                          Map<String, Object> group,
                          Map<String, Object> table,
                          Map<String, Object> tableElement,
                          Map<String, AbstractColumn> djByKey,
                          Map<String, Map<String, Object>> fieldByKey,
                          Set<String> masked,
                          boolean suppressSubtotal) {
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
                // layout manager moves label + value onto one row
                // (label spanning the columns before the value), so
                // the band is subtotal row + authored note row.
                .setFooterVariablesHeight(
                        ReportFlowLayout.tableRowHeightPt(
                                tableElement, "groupFooter"))
                .setFooterHeight(ReportFlowLayout.tableRowHeightPt(
                        tableElement, "groupFooter")
                        + (groupFooterNote(definition, group) == null
                                ? 0
                                : ReportFlowLayout.tableRowHeightPt(
                                        tableElement, "groupFooter")),
                        true)
                .setDefaultFooterVariableStyle(footerStyle(table, null));
        if (!suppressSubtotal) {
            Map<String, Object> labelMap =
                    map(table.get("groupFooterLabel"));
            String labelText = str(labelMap.get("text"));
            boolean labelPending = labelText != null;
            List<Map<String, Object>> authoredColumns =
                    list(table.get("columns"));
            int groupLabelSpan = labelMap.get("colSpan")
                    instanceof Number n
                    ? Math.max(0, n.intValue()) : 0;
            for (int ci = 0; ci < authoredColumns.size(); ci++) {
                Map<String, Object> column = authoredColumns.get(ci);
                Map<String, Object> footer = map(
                        column.get("groupFooterExpression"));
                AbstractColumn dj = djByKey.get(str(column.get("key")));
                if (dj == null) {
                    continue;
                }
                if (footer.isEmpty()) {
                    // Blank footer cell: tile the subtotal row
                    // instead of leaving a borderless hole beside
                    // or between the totals (same contract as the
                    // grand footer and the flatten compiler).
                    if (ci >= groupLabelSpan) {
                        builder.addFooterVariable(dj,
                                new BlankFooterExpression(),
                                footerStyle(table, column));
                    }
                    continue;
                }
                DJCalculation calculation = calculation(footer, masked, column);
                DJGroupLabel label = !labelPending ? null
                        : new DJGroupLabel(new LabelExpression(
                                labelText + " ", field,
                                emptyGroupLabel(definition)),
                                footerStyle(table, null),
                                LabelPosition.LEFT);
                labelPending = false;
                builder.addFooterVariable(dj, calculation,
                        footerStyle(table, column), null, label);
            }
        }
        String note = groupFooterNote(definition, group);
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
                             List<AbstractColumn> djColumns,
                             Set<String> masked) {
        String footerMode = str(table.get("footerMode"));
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
        Map<String, Object> labelMap = map(table.get("footerLabel"));
        String label = str(labelMap.get("text"));
        if (label != null) {
            builder.setGrandTotalLegend(literal(label));
        }
        Map<String, Map<String, Object>> columnByKey =
                new LinkedHashMap<>();
        for (Map<String, Object> column : parsed.columns()) {
            columnByKey.putIfAbsent(str(column.get("key")), column);
        }
        var leaves = parsed.result().leaves();
        int firstTotal = leaves.size();
        for (int i = 0; i < leaves.size(); i++) {
            Map<String, Object> column =
                    columnByKey.get(leaves.get(i).key());
            if (column != null && !map(column.get(
                    "footerExpression")).isEmpty()) {
                firstTotal = i;
                break;
            }
        }
        // Authored label span (leaf columns, STT included in the
        // legend cell). DynamicJasper's legend spans up to the
        // first footer variable, so blank variables on
        // every non-total leaf at/after the span both tile the
        // footer row (no borderless holes beside/between totals)
        // and pin the legend to the authored span.
        int labelSpan = labelMap.get("colSpan") instanceof Number n
                ? Math.max(0, Math.min(n.intValue(), leaves.size()))
                : label != null ? firstTotal : 0;
        if (label == null && rowNumberEnabled(table)
                && !djColumns.isEmpty()) {
            builder.addGlobalFooterVariable(djColumns.get(0),
                    new BlankFooterExpression(),
                    footerStyle(table, null));
        }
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
            } else if (i >= labelSpan) {
                builder.addGlobalFooterVariable(dj,
                        new BlankFooterExpression(),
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
                style.get("headerBackgroundColor"), "#0e7490");
        String color = firstStr(cell.get("color"),
                style.get("headerColor"), "#ffffff");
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
                JasperDesignCompiler.FONT_FAMILY, bold));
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
                || name.startsWith("djSubtitle")
                || name.startsWith("djGroupNote")) {
            style.setBorder(Border.NO_BORDER());
            return style;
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
        double[] size = PAGE_MM.getOrDefault(str(page.get("size")),
                PAGE_MM.get("A4"));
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
        double[] size = PAGE_MM.getOrDefault(str(page.get("size")),
                PAGE_MM.get("A4"));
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
                case "AMOUNT_WORDS_VI", "FORMAT_NUMBER", "FORMAT_DATE" ->
                        String.class.getName();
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
     * IR supplement for DynamicJasper layout gaps in the group
     * footer: DynamicJasper stacks the subtotal label above its
     * value in the value column (narrow, wrapping) instead of
     * spanning the columns before it like the canonical footer
     * geometry. Move label + value onto the subtotal row, label
     * spanning from the left edge to the first value column; the
     * authored note (BOTTOM group label) then sits exactly one row
     * below, giving detail -&gt; Cong -&gt; note with no overlap.
     */
    /** Flat FIRST header: DynamicJasper only knows a repeating
     *  column header, so the supplement layout moves that band
     *  into the title (prints once) after layout. */
    private static boolean firstPageHeader(
            Map<String, Object> definition) {
        Map<String, Object> tableElement = ReportTableEngine
                .tableElement(definition,
                        ReportTableEngine.DYNAMICJASPER);
        if (tableElement == null
                || !list(definition.get("groups")).isEmpty()) {
            return false;
        }
        Map<String, Object> table = map(tableElement.get("table"));
        String mode = str(table.get("headerMode"));
        if (mode == null) {
            mode = Boolean.FALSE.equals(table.get("repeatHeader"))
                    ? "FIRST" : "REPEAT";
        }
        return "FIRST".equals(mode);
    }

    static final class SupplementLayoutManager
            extends ClassicLayoutManager {

        private final boolean firstPageHeader;

        SupplementLayoutManager(boolean firstPageHeader) {
            this.firstPageHeader = firstPageHeader;
        }

        @Override
        public void applyLayout(JasperDesign design,
                DynamicReport dynamicReport)
                throws LayoutException {
            super.applyLayout(design, dynamicReport);
            if (!firstPageHeader) {
                return;
            }
            JRBand columnHeader = design.getColumnHeader();
            if (columnHeader == null
                    || columnHeader.getHeight() <= 0) {
                return;
            }
            JRBand title = design.getTitle();
            int titleHeight = title == null ? 0 : title.getHeight();
            JRDesignBand merged = new JRDesignBand();
            merged.setHeight(titleHeight
                    + columnHeader.getHeight());
            if (title != null) {
                merged.setSplitType(title.getSplitType());
                for (JRElement element : title.getElements()) {
                    merged.addElement((JRDesignElement)
                            ((JRDesignElement) element).clone());
                }
            }
            for (JRElement element
                    : columnHeader.getElements()) {
                JRDesignElement copy = (JRDesignElement)
                        ((JRDesignElement) element).clone();
                copy.setY(copy.getY() + titleHeight);
                merged.addElement(copy);
            }
            design.setTitle(merged);
            design.setColumnHeader(new JRDesignBand());
        }
        @Override
        protected void layoutGroupVariables(DJGroup group,
                JRDesignGroup jrGroup, int yOffset) {
            super.layoutGroupVariables(group, jrGroup, yOffset);
            if (jrGroup.getGroupFooterSection().getBands().length
                    == 0) {
                return;
            }
            var band = (net.sf.jasperreports.engine.design
                    .JRDesignBand) jrGroup.getGroupFooterSection()
                    .getBands()[0];
            net.sf.jasperreports.engine.design.JRDesignTextField
                    label = null;
            int firstValueX = Integer.MAX_VALUE;
            for (var element : band.getElements()) {
                if (!(element instanceof net.sf.jasperreports.engine
                        .design.JRDesignTextField field)
                        || field.getExpression() == null) {
                    continue;
                }
                String text = field.getExpression().getText();
                if (text == null
                        || !text.contains("variable-footer")) {
                    continue;
                }
                // Report Gate RG-GEO-001/003: one footer row, one
                // height — label and value share y + height and
                // never overlap the last detail row above.
                int rowHeight = group.getFooterVariablesHeight();
                field.setY(yOffset);
                if (rowHeight > 0) {
                    field.setHeight(rowHeight);
                }
                if (text.contains("_labelExpression")) {
                    label = field;
                } else {
                    firstValueX = Math.min(firstValueX,
                            field.getX());
                }
            }
            if (label != null
                    && firstValueX != Integer.MAX_VALUE) {
                label.setX(0);
                label.setY(yOffset);
                label.setWidth(firstValueX);
                if (group.getFooterVariablesHeight() > 0) {
                    label.setHeight(
                            group.getFooterVariablesHeight());
                }
            }
        }
    }
}
