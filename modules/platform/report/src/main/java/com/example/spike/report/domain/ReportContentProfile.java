package com.example.spike.report.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Content profile for the flow-layout width solver: measured
 * formatted-value widths per table column from the rows that will
 * actually print (full dataset at export, sample rows at preview).
 *
 * <p>Rules by data kind, mirroring the wrap contract:
 * <ul>
 *   <li>formatted numbers/dates never wrap and never lose their
 *       tail, so their content width is the <b>maximum</b>
 *       formatted value (and the bold footer total when the
 *       column carries one); the solver may only shrink them to
 *       the scale-font floor, never clip a digit;</li>
 *   <li>wrapping text uses the <b>p95</b> value width (one long
 *       note must not starve every other column; it wraps), with
 *       the longest unbreakable token as its floor;</li>
 *   <li>clip/ellipsis/scale-font text uses the maximum, because
 *       those modes promise one line;</li>
 *   <li>masked fields profile as {@code ***} only: a width must
 *       never leak the length of a value the reader cannot see.</li>
 * </ul>
 *
 * <p>Slice A (2026-12-26) closes three measured gaps:
 * <ul>
 *   <li><b>Computed columns</b> ({@code qty * price}) profile by
 *       evaluating the validated expression AST per row through
 *       {@link ReportExpressionEvaluator} (allowlisted kinds only,
 *       masked propagates), not by header label alone;</li>
 *   <li><b>Group subtotals</b> profile per contiguous group run at
 *       every group level, so a subtotal larger than the grand
 *       total (opposite-sign groups cancelling out) still sizes
 *       its column, and the grand total no longer stands in for
 *       every level;</li>
 *   <li><b>Dynamic leaves</b> profile with the expanded field's
 *       own format/type and the same sensitive/explicit-bound
 *       exclusion as the layout, never the template format copied
 *       onto a mixed schema.</li>
 * </ul>
 * Crosstab/matrix elements profile under their element key with
 * {@code __row}/{@code __col}/{@code __measure} entries so the
 * compiler sizes row headers, column headers and measure cells
 * from the same measured content instead of fixed fractions.
 *
 * <p>Profiling is capped: beyond {@link #MAX_PROFILE_ROWS} rows a
 * deterministic stride sample is measured, so a 100k-row export
 * pays a bounded, predictable cost. A stride sample can understate
 * an aggregate; the renderer's shrink pass still guarantees no
 * wrapped or clipped tail. Widths are measured with the print
 * font at the default table cell size.
 */
public final class ReportContentProfile {

    public static final int MAX_PROFILE_ROWS = 20_000;
    private static final double FONT_PT =
            ReportFlowLayout.DEFAULT_TABLE_FONT_PT;
    private static final Set<String> AGGREGATES =
            Set.of("SUM", "COUNT", "AVERAGE", "MIN", "MAX");
    private static final ReportExpressionEvaluator EVALUATOR =
            new ReportExpressionEvaluator();

    /** Measured content for one column, all widths in mm and
     *  already including cell padding. */
    public record ColumnContent(double desiredMm, double floorMm,
                                boolean numeric, double headerMm,
                                double headerFloorMm,
                                double headerFitMm,
                                boolean headerOnly) {
        public ColumnContent(double desiredMm, double floorMm,
                             boolean numeric, double headerMm,
                             double headerFloorMm,
                             double headerFitMm) {
            this(desiredMm, floorMm, numeric, headerMm,
                    headerFloorMm, headerFitMm, false);
        }
        public ColumnContent(double desiredMm, double floorMm,
                             boolean numeric, double headerMm,
                             double headerFloorMm) {
            this(desiredMm, floorMm, numeric, headerMm,
                    headerFloorMm, 0);
        }
        public ColumnContent(double desiredMm, double floorMm,
                             boolean numeric) {
            this(desiredMm, floorMm, numeric, 0, 0);
        }
    }

    private ReportContentProfile() {
    }

    /**
     * Profiles every table/crosstab/matrix in the definition.
     *
     * @return element key to (column key to content); dynamic
     *         template leaves are keyed by field key, crosstab
     *         geometry by {@code __row}/{@code __col}/
     *         {@code __measure}
     */
    public static Map<String, Map<String, ColumnContent>> profile(
            Map<String, Object> definition,
            List<Map<String, Object>> rows,
            Set<String> maskedFieldKeys) {
        return profile(definition, rows, maskedFieldKeys,
                Map.of(), Map.of());
    }

    /** PARITY28-B: own-dataset tables profile over their own
     *  authorised rows/fields/groups, keyed by table element. */
    public static Map<String, Map<String, ColumnContent>> profile(
            Map<String, Object> definition,
            List<Map<String, Object>> rows,
            Set<String> maskedFieldKeys,
            Map<String, List<Map<String, Object>>> tableRows,
            Map<String, Set<String>> tableMasked) {
        Map<String, Map<String, ColumnContent>> out =
                new LinkedHashMap<>();
        // No rows is a header-only profile, not an empty one
        // (FE mirror, S8): an empty dataset still prints its
        // headers, and the solver funds a feasible one-line
        // header the same way it does with data rows, instead
        // of falling back to authored widths that wrap it.
        Set<String> masked = maskedFieldKeys == null
                ? Set.of() : maskedFieldKeys;
        List<Map<String, Object>> sample = rows == null
                ? List.of() : strideSample(rows);
        Map<String, Map<String, Object>> fieldByKey =
                new LinkedHashMap<>();
        for (Map<String, Object> field : allFields(definition)) {
            fieldByKey.putIfAbsent(str(field.get("key")), field);
        }
        List<Map<String, Object>> groups =
                list(definition.get("groups"));
        for (Map<String, Object> band : list(definition.get("bands"))) {
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                String type = str(element.get("type"));
                if ("TABLE".equals(type)) {
                    String tableKey = str(element.get("key"));
                    List<Map<String, Object>> own = tableRows == null
                            ? null : tableRows.get(tableKey);
                    if (own != null && !own.isEmpty()) {
                        Map<String, Object> scoped =
                                ReportTableSemantics
                                        .scopedDefinition(
                                                definition,
                                                element);
                        Map<String, Map<String, Object>>
                                ownFields = new LinkedHashMap<>();
                        for (Map<String, Object> field
                                : allFields(scoped)) {
                            ownFields.putIfAbsent(
                                    str(field.get("key")), field);
                        }
                        Set<String> ownMasked = tableMasked == null
                                ? masked
                                : tableMasked.getOrDefault(
                                        tableKey, masked);
                        profileTable(scoped, element,
                                strideSample(own), ownFields,
                                list(scoped.get("groups")),
                                ownMasked, out);
                    } else {
                        profileTable(definition, element, sample,
                                fieldByKey, groups, masked, out);
                    }
                } else if ("CROSSTAB".equals(type)
                        || "MATRIX".equals(type)) {
                    profileCrosstab(element, sample, fieldByKey,
                            masked, out);
                }
            }
        }
        return out;
    }

    private static void profileTable(
            Map<String, Object> definition,
            Map<String, Object> element,
            List<Map<String, Object>> sample,
            Map<String, Map<String, Object>> fieldByKey,
            List<Map<String, Object>> groups, Set<String> masked,
            Map<String, Map<String, ColumnContent>> out) {
        Map<String, Object> table = map(element.get("table"));
        // AUTHORED tables profile too: ReportTableLayout keeps
        // their geometry but needs the measured content to warn
        // (CONTENT_UNDERFUNDED) when an authored money column is
        // narrower than its detail/group/grand values, instead
        // of ellipsising silently in Pageless.
        double paddingMm = ReportTableLayout.cellPaddingMm(table);
        // DEV-C: measure at the font the table actually prints
        // (style fontSizePt, header headerFontSizePt), not the
        // 9pt default: builder cellSize 10/11 headers wrapped
        // mid-token because the profile under-measured ~11-22%.
        double fontPt = styleFontPt(table, "fontSizePt", FONT_PT);
        double headerFontPt = styleFontPt(table,
                "headerFontSizePt", fontPt);
        List<Map<String, Object>> columns =
                list(table.get("columns"));
        // Same exclusion contract as ReportTableLayout: every FIELD
        // ref inside an explicit column (computed included) is
        // bound, sensitive fields never expand dynamically.
        Set<String> explicitFieldKeys = new LinkedHashSet<>();
        for (Map<String, Object> column : columns) {
            if (!Boolean.TRUE.equals(column.get("dynamic"))) {
                collectFieldRefs(map(column.get("expression")),
                        explicitFieldKeys);
            }
        }
        Map<String, Map<String, Object>> variables =
                new LinkedHashMap<>();
        for (Map<String, Object> variable
                : list(definition.get("variables"))) {
            variables.putIfAbsent(str(variable.get("key")),
                    variable);
        }
        Map<String, ColumnContent> byColumn = new LinkedHashMap<>();
        Set<String> seenDynamic = new LinkedHashSet<>();
        for (Map<String, Object> column : columns) {
            if (Boolean.TRUE.equals(column.get("dynamic"))) {
                for (Map<String, Object> field : allFields(definition)) {
                    String key = str(field.get("key"));
                    if (key == null || key.isBlank()
                            || !seenDynamic.add(key)
                            || Boolean.TRUE.equals(
                                    field.get("sensitive"))
                            || explicitFieldKeys.contains(key)) {
                        continue;
                    }
                    explicitFieldKeys.add(key);
                    // Leaf copy mirrors the layout expansion: own
                    // label, own format by field type, no footer
                    // aggregate inherited from the template.
                    Map<String, Object> leaf =
                            new LinkedHashMap<>(column);
                    leaf.remove("dynamic");
                    leaf.remove("footerExpression");
                    leaf.remove("groupFooterExpression");
                    leaf.put("key", key);
                    leaf.put("label", field.get("label"));
                    String format = ReportTableLayout.dynamicFormat(
                            str(column.get("format")), field);
                    if (format == null) {
                        leaf.remove("format");
                    } else {
                        leaf.put("format", format);
                    }
                    leaf.put("expression", Map.of("kind", "FIELD",
                            "ref", key));
                    byColumn.put(key, measure(leaf, field, sample,
                            paddingMm, masked, groups, variables,
                            fontPt, headerFontPt));
                }
            } else {
                Map<String, Object> expr =
                        map(column.get("expression"));
                Map<String, Object> field = "FIELD".equals(
                        str(expr.get("kind")))
                        ? fieldByKey.get(str(expr.get("ref"))) : null;
                byColumn.put(str(column.get("key")),
                        measure(column, field, sample, paddingMm,
                                masked, groups, variables,
                                fontPt, headerFontPt));
            }
        }
        // Footer label geometry: "Cộng <group value>" wraps inside
        // its authored colSpan, so every compiler needs the widest
        // real group value even when the group field is not itself
        // a table column. Synthetic profile entries keep that
        // measurement in the same content contract; masked group
        // fields profile as *** only.
        Map<String, Object> groupLabel = map(
                table.get("groupFooterLabel"));
        String labelText = str(groupLabel.get("text"));
        for (Map<String, Object> group : groups) {
            String groupKey = str(group.get("key"));
            String field = str(group.get("field"));
            if (groupKey == null || field == null) {
                continue;
            }
            double desired = 0;
            if (masked.contains(field)) {
                desired = ReportTextMetrics.widthMm(
                        (labelText == null ? "" : labelText + " ")
                                + "***", true, fontPt)
                        + paddingMm;
            } else {
                for (Map<String, Object> row : sample) {
                    Object value = row.get(field);
                    String text = value == null
                            || String.valueOf(value).isBlank()
                            ? "(Không có giá trị)"
                            : String.valueOf(value);
                    String label = labelText == null ? text
                            : labelText.contains("{group}")
                                    ? labelText.replace("{group}",
                                            text)
                                    : labelText + " " + text;
                    desired = Math.max(desired,
                            ReportTextMetrics.widthMm(label, true,
                                    fontPt) + paddingMm);
                }
            }
            if (desired > 0) {
                byColumn.put("__group_label:" + groupKey,
                        new ColumnContent(round1(desired),
                                round1(desired), false));
            }
        }
        out.put(str(element.get("key")), byColumn);
    }

    private static void profileCrosstab(
            Map<String, Object> element,
            List<Map<String, Object>> sample,
            Map<String, Map<String, Object>> fieldByKey,
            Set<String> masked,
            Map<String, Map<String, ColumnContent>> out) {
        boolean matrix = "MATRIX".equals(str(element.get("type")));
        Map<String, Object> spec = map(element.get(
                matrix ? "matrix" : "crosstab"));
        String rowField = str(spec.get("rowField"));
        String colField = str(spec.get(
                matrix ? "colField" : "columnField"));
        String format = matrix ? "#,##0.##"
                : str(spec.get("format")) == null
                        ? "#,##0" : str(spec.get("format"));
        String aggregation = str(spec.get("aggregation")) == null
                ? "SUM" : str(spec.get("aggregation"));
        Map<String, Object> measureExpr = matrix
                ? map(spec.get("valueExpression"))
                : Map.of("kind", "FIELD", "ref",
                        str(spec.get("measureField")) == null
                                ? "" : str(spec.get("measureField")));
        // A masked row/column/measure field refuses at compile via
        // the dependency graph; profiling must not leak its length
        // either, so masked geometry collapses to ***.
        Set<String> refs = new LinkedHashSet<>();
        collectFieldRefs(measureExpr, refs);
        boolean tainted = masked.contains(rowField)
                || masked.contains(colField)
                || refs.stream().anyMatch(masked::contains);
        double paddingMm = 2.8;
        Map<String, ColumnContent> byKey = new LinkedHashMap<>();
        if (tainted) {
            double maskedMm = ReportTextMetrics.widthMm("***", false,
                    FONT_PT) + paddingMm;
            ColumnContent content =
                    new ColumnContent(maskedMm, maskedMm, true);
            byKey.put("__row", content);
            byKey.put("__col", content);
            byKey.put("__measure", content);
            out.put(str(element.get("key")), byKey);
            return;
        }
        byKey.put("__row", labelContent(sample, rowField,
                str(spec.get("rowLabel")), paddingMm));
        byKey.put("__col", labelContent(sample, colField, "Tổng",
                paddingMm));
        // Measure cells: every row x column aggregate plus row,
        // column and grand totals, formatted bold like the total
        // cells print. The widest of them sizes the cell.
        Map<String, List<BigDecimal>> cells = new LinkedHashMap<>();
        Map<String, List<BigDecimal>> rowTotals =
                new LinkedHashMap<>();
        Map<String, List<BigDecimal>> colTotals =
                new LinkedHashMap<>();
        List<BigDecimal> grand = new ArrayList<>();
        for (Map<String, Object> row : sample) {
            Object value = evaluate(measureExpr, row, masked);
            BigDecimal number = value instanceof Number n
                    ? new BigDecimal(n.toString())
                    : "COUNT".equals(aggregation) && value != null
                            ? BigDecimal.ONE : null;
            if (number == null) {
                continue;
            }
            String rowKey = String.valueOf(row.get(rowField));
            String colKey = String.valueOf(row.get(colField));
            cells.computeIfAbsent(rowKey + " " + colKey,
                    k -> new ArrayList<>()).add(number);
            rowTotals.computeIfAbsent(rowKey,
                    k -> new ArrayList<>()).add(number);
            colTotals.computeIfAbsent(colKey,
                    k -> new ArrayList<>()).add(number);
            grand.add(number);
        }
        double desired = 10;
        List<List<BigDecimal>> scopes = new ArrayList<>();
        scopes.addAll(cells.values());
        scopes.addAll(rowTotals.values());
        scopes.addAll(colTotals.values());
        scopes.add(grand);
        for (List<BigDecimal> scope : scopes) {
            BigDecimal aggregate = aggregate(aggregation, scope);
            String text = formatValue(aggregate, format, "MONEY");
            if (text != null) {
                desired = Math.max(desired, ReportTextMetrics
                        .widthMm(text, true, FONT_PT) + paddingMm);
            }
        }
        byKey.put("__measure", new ColumnContent(round1(desired),
                round1(Math.max(10, desired * 0.45)), true));
        out.put(str(element.get("key")), byKey);
    }

    /** Widest bucket label (max, not p95: a crosstab header cell
     *  has fixed height, so the longest label drives wrap lines). */
    private static ColumnContent labelContent(
            List<Map<String, Object>> rows, String field,
            String extraLabel, double paddingMm) {
        // Crosstab headers print at the base 10pt, not the 9pt
        // table-cell size: measuring at 9pt sized the row header
        // one line wide on paper and two lines in print.
        double headerPt = 10;
        double desired = 10;
        if (extraLabel != null && !extraLabel.isBlank()) {
            desired = Math.max(desired, ReportTextMetrics.widthMm(
                    extraLabel, true, headerPt) + paddingMm);
        }
        for (Map<String, Object> row : rows) {
            Object value = field == null ? null : row.get(field);
            if (value == null) {
                continue;
            }
            String text = formatValue(value, null, null);
            if (text != null && !text.isEmpty()) {
                desired = Math.max(desired, ReportTextMetrics
                        .widthMm(text, false, headerPt) + paddingMm);
            }
        }
        return new ColumnContent(round1(desired),
                round1(Math.max(5, Math.min(28, desired))), false);
    }

    /** Authored column width (preferredWidth wins), mm. */
    private static double authoredMm(Map<String, Object> column) {
        Object raw = column.get("preferredWidth") != null
                ? column.get("preferredWidth")
                : column.get("width");
        if (raw instanceof Map<?, ?> map
                && map.get("value") instanceof Number n
                && Double.isFinite(n.doubleValue())) {
            return n.doubleValue();
        }
        return 0;
    }

    private static List<Map<String, Object>> strideSample(
            List<Map<String, Object>> rows) {
        if (rows.size() <= MAX_PROFILE_ROWS) {
            return rows;
        }
        int stride = (int) Math.ceil(
                (double) rows.size() / MAX_PROFILE_ROWS);
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < rows.size(); i += stride) {
            out.add(rows.get(i));
        }
        return out;
    }

    private static double cellFontPt(Map<String, Object> column,
            String role, double fallback) {
        Object raw = column.get(role);
        if (raw instanceof Map<?, ?> map
                && map.get("fontSizePt") instanceof Number n
                && Double.isFinite(n.doubleValue())) {
            return Math.max(6, Math.min(24, n.doubleValue()));
        }
        return fallback;
    }

    private static double styleFontPt(Map<String, Object> table,
            String key, double fallback) {
        Object style = table.get("style");
        if (style instanceof Map<?, ?> map
                && map.get(key) instanceof Number n
                && Double.isFinite(n.doubleValue())) {
            return Math.max(6, Math.min(24, n.doubleValue()));
        }
        return fallback;
    }

    private static ColumnContent measure(
            Map<String, Object> column, Map<String, Object> field,
            List<Map<String, Object>> rows, double paddingMm,
            Set<String> maskedFieldKeys,
            List<Map<String, Object>> groups,
            Map<String, Map<String, Object>> variables,
            double fontPt, double headerFontPt) {
        // DEV-C: per-column cell/headerCell font overrides the
        // table style (wizard stamps cell 10 / header 9).
        fontPt = cellFontPt(column, "cell", fontPt);
        headerFontPt = cellFontPt(column, "headerCell",
                headerFontPt);
        if ("IMAGE".equals(str(column.get("contentType")))) {
            // Image cell: authored width is the contract; the
            // data-URI payload must never be measured as text.
            double authored = column.get("width") instanceof Map<?, ?> w
                    && w.get("value") instanceof Number n
                    ? n.doubleValue() : 25;
            double desired = Math.max(10, authored);
            return new ColumnContent(round1(desired),
                    round1(Math.min(desired, 15)), false);
        }
        String type = field == null ? null : str(field.get("type"));
        String format = str(column.get("format"));
        boolean numeric = "NUMBER".equals(type)
                || "MONEY".equals(type)
                || (format != null && (format.contains("#")
                        || format.contains("%")));
        boolean dated = "DATE".equals(type)
                || "DATETIME".equals(type)
                || (format != null && format.contains("yyyy"));
        String wrapMode = ReportTableLayout.wrapMode(column);
        boolean oneLine = numeric || dated
                || !"WRAP".equals(wrapMode);
        double columnPadding = ReportTableLayout.cellPaddingMm(
                column, paddingMm);
        // Masked dependency anywhere in detail/footer expressions:
        // profile *** only, never the hidden length.
        Set<String> refs = new LinkedHashSet<>();
        collectFieldRefs(map(column.get("expression")), refs);
        collectFieldRefs(map(column.get("footerExpression")), refs);
        collectFieldRefs(map(column.get("groupFooterExpression")),
                refs);
        // Footer aggregates are often VARIABLE refs (grandAmount
        // = SUM(amount)): expand them so masked checks and sizing
        // see the real aggregate, not a missing variable.
        collectVariableRefs(map(column.get("footerExpression")),
                variables, refs, 0);
        collectVariableRefs(
                map(column.get("groupFooterExpression")),
                variables, refs, 0);
        if (refs.stream().anyMatch(maskedFieldKeys::contains)) {
            double masked = ReportTextMetrics.widthMm("***", false,
                    fontPt) + columnPadding;
            return new ColumnContent(masked, masked, numeric);
        }
        Map<String, Object> expression =
                map(column.get("expression"));
        List<String> texts = new ArrayList<>();
        List<Double> widths = new ArrayList<>();
        boolean sawNumber = false;
        boolean sawDate = false;
        for (Map<String, Object> row : rows) {
            Object value = evaluate(expression, row, maskedFieldKeys);
            if (value == null) {
                continue;
            }
            sawNumber |= value instanceof Number;
            sawDate |= value instanceof LocalDate
                    || value instanceof LocalDateTime;
            String text = formatValue(value, format, type);
            if (text == null || text.isEmpty()) {
                continue;
            }
            texts.add(text);
            widths.add(ReportTextMetrics.widthMm(text, false, fontPt)
                    + columnPadding);
        }
        // Computed columns have no bound field type: infer the
        // one-line contract from the values they actually produce.
        numeric = numeric || sawNumber;
        dated = dated || sawDate;
        oneLine = oneLine || sawNumber || sawDate;
        // Intrinsic sizing (slice E, wired by integrator):
        // segment-aware min-content floor (SKU HD-2026/001-A
        // breaks after - and /, a formatted amount never does)
        // plus the header's own min-content, instead of the old
        // whitespace longest-word floor. Desired keeps the same
        // contract: one-line maximum, wrapping p95, header cap.
        ReportIntrinsicSizing.ColumnIntrinsic intrinsic =
                ReportIntrinsicSizing.profileColumn(texts,
                        str(column.get("label")), true, fontPt,
                        headerFontPt, columnPadding, oneLine);
        if (widths.isEmpty()) {
            // Header-only column (FE mirror, S8): desired is
            // the header term print would fund, formatted
            // columns also keep their format-sample width (a
            // short header must not shrink a date column),
            // wrapping text keeps authored width on unknown
            // content. Floor mirrors the rows-present formula
            // without the unknown content term.
            double authored = authoredMm(column);
            double desired = numeric || dated
                    ? Math.max(intrinsic.desiredMm(),
                            ReportColumnLayout.contentMinMm(
                                    str(column.get("label")),
                                    authored, format,
                                    columnPadding, type))
                    : Math.max(authored, intrinsic.desiredMm());
            double floor = numeric || dated
                    ? Math.max(Math.max(10, desired * 0.45),
                            intrinsic.headerFloorMm())
                    : Math.min(intrinsic.floorMm(), desired);
            return new ColumnContent(round1(desired),
                    round1(floor), numeric || dated,
                    intrinsic.headerMm(),
                    intrinsic.headerFloorMm(),
                    intrinsic.headerFitMm(), true);
        }
        double desired = intrinsic.desiredMm();
        // Footer/group totals print bold in the same column: the
        // column must fit its own totals, not only detail values.
        // Grand scope for footerExpression; every contiguous group
        // run at every level for groupFooterExpression.
        if (column.get("footerExpression") != null) {
            // A GROUP-reset variable printed in the summary holds
            // the last group subtotal; a REPORT variable holds
            // the grand total. Profile the scope it prints.
            List<List<Map<String, Object>>> scopes =
                    "GROUP".equals(variableResetScope(
                            map(column.get("footerExpression")),
                            variables)) && !groups.isEmpty()
                            ? groupRunScopes(rows, groups)
                            : List.of(rows);
            desired = Math.max(desired, aggregateWidth(
                    map(column.get("footerExpression")), scopes,
                    format, type, columnPadding, maskedFieldKeys,
                    variables, fontPt));
        }
        if (column.get("groupFooterExpression") != null) {
            List<List<Map<String, Object>>> scopes =
                    "REPORT".equals(variableResetScope(
                            map(column.get(
                                    "groupFooterExpression")),
                            variables))
                            ? List.of(rows)
                            : groups.isEmpty() ? List.of(rows)
                                    : groupRunScopes(rows, groups);
            desired = Math.max(desired, aggregateWidth(
                    map(column.get("groupFooterExpression")), scopes,
                    format, type, columnPadding, maskedFieldKeys,
                    variables, fontPt));
        }
        // Footer aggregates above may widen desired past the
        // intrinsic profile; the floor follows the final desired
        // for one-line kinds and stays at the intrinsic
        // min-content for wrapping text.
        double floor = numeric || dated
                // Scale-font floor: the compiler sets Jasper's
                // scale step limit to 0.3, so a number may shrink
                // to 45% of its measured width (about 4pt at the
                // 9pt cell default) before its tail could clip.
                // Extreme money therefore scales, never truncates.
                // The header's longest word still floors the
                // column: scaling data must not crush its label.
                ? Math.max(Math.max(10, desired * 0.45),
                        intrinsic.headerFloorMm())
                : Math.min(intrinsic.floorMm(), desired);
        return new ColumnContent(round1(desired), round1(floor),
                numeric || dated, intrinsic.headerMm(),
                intrinsic.headerFloorMm(),
                intrinsic.headerFitMm());
    }

    /** Contiguous runs per group level: Jasper breaks a group
     *  when its field value changes, so an unsorted repeat of the
     *  same key is a new subtotal scope, not one merged scope. */
    private static List<List<Map<String, Object>>> groupRunScopes(
            List<Map<String, Object>> rows,
            List<Map<String, Object>> groups) {
        List<List<Map<String, Object>>> scopes = new ArrayList<>();
        for (Map<String, Object> group : groups) {
            String field = str(group.get("field"));
            List<Map<String, Object>> run = new ArrayList<>();
            Object current = null;
            boolean started = false;
            for (Map<String, Object> row : rows) {
                Object key = field == null ? null : row.get(field);
                // Null/blank coalesce into one empty group, the
                // same contract the compiler prints, so the
                // merged subtotal sizes the column.
                if (key instanceof String text && text.isBlank()) {
                    key = null;
                }
                if (started && !java.util.Objects.equals(current,
                        key)) {
                    scopes.add(run);
                    run = new ArrayList<>();
                }
                current = key;
                started = true;
                run.add(row);
            }
            if (!run.isEmpty()) {
                scopes.add(run);
            }
        }
        return scopes;
    }

    /** Widest formatted aggregate value over the given scopes. */
    private static double aggregateWidth(
            Map<String, Object> expression,
            List<List<Map<String, Object>>> scopes, String format,
            String type, double paddingMm, Set<String> masked,
            Map<String, Map<String, Object>> variables,
            double fontPt) {
        double desired = 0;
        for (List<Map<String, Object>> scope : scopes) {
            Object value = evaluateAggregate(expression, scope,
                    masked, variables, 0);
            String text = formatValue(value, format, type);
            if (text != null) {
                desired = Math.max(desired, ReportTextMetrics
                        .widthMm(text, true, fontPt) + paddingMm);
            }
        }
        return desired;
    }

    /**
     * Evaluates a footer expression over one scope: aggregate
     * functions (SUM/COUNT/AVERAGE/MIN/MAX) are computed over the
     * scope and substituted back, so {@code SUM(amount) * 1.1}
     * profiles at its printed width. A plain expression profiles
     * at its widest row value (the footer prints the last row's
     * value; the maximum is the safe bound).
     */
    private static Object evaluateAggregate(
            Map<String, Object> expression,
            List<Map<String, Object>> scope, Set<String> masked,
            Map<String, Map<String, Object>> variables, int depth) {
        if (expression == null || expression.isEmpty()
                || depth > 8) {
            return null;
        }
        if ("VARIABLE".equals(str(expression.get("kind")))) {
            Map<String, Object> variable =
                    variables.get(str(expression.get("ref")));
            if (variable == null) {
                return null;
            }
            // Variable contract: calculation SUM over expression
            // FIELD amount (grandAmount), not a FUNCTION node.
            String calculation = str(variable.get("calculation"));
            Map<String, Object> inner =
                    map(variable.get("expression"));
            if (calculation != null
                    && AGGREGATES.contains(calculation)) {
                List<BigDecimal> values = new ArrayList<>();
                for (Map<String, Object> row : scope) {
                    Object value = evaluate(inner, row, masked);
                    if (value instanceof Number number) {
                        values.add(new BigDecimal(
                                number.toString()));
                    } else if ("COUNT".equals(calculation)
                            && value != null) {
                        values.add(BigDecimal.ONE);
                    }
                }
                return aggregate(calculation, values);
            }
            return evaluateAggregate(inner, scope, masked,
                    variables, depth + 1);
        }
        if (!containsAggregate(expression, variables, depth)) {
            Object widest = null;
            double widestMm = -1;
            for (Map<String, Object> row : scope) {
                Object value = evaluate(expression, row, masked);
                if (value == null) {
                    continue;
                }
                String text = formatValue(value, null, null);
                double mm = text == null ? 0
                        : ReportTextMetrics.widthMm(text, true,
                                FONT_PT);
                if (mm > widestMm) {
                    widestMm = mm;
                    widest = value;
                }
            }
            return widest;
        }
        Map<String, Object> substituted =
                substituteAggregates(expression, scope, masked,
                        variables, depth);
        // After substitution only literals remain; evaluate
        // against an empty row.
        return evaluate(substituted, Map.of(), masked);
    }

    private static boolean containsAggregate(
            Map<String, Object> expression,
            Map<String, Map<String, Object>> variables, int depth) {
        if (expression == null || expression.isEmpty()
                || depth > 8) {
            return false;
        }
        if ("FUNCTION".equals(str(expression.get("kind")))
                && AGGREGATES.contains(
                        str(expression.get("function")))) {
            return true;
        }
        if ("VARIABLE".equals(str(expression.get("kind")))) {
            Map<String, Object> variable =
                    variables.get(str(expression.get("ref")));
            return variable != null
                    && (AGGREGATES.contains(
                            str(variable.get("calculation")))
                            || containsAggregate(
                                    map(variable.get("expression")),
                                    variables, depth + 1));
        }
        for (Map<String, Object> arg : list(expression.get("args"))) {
            if (containsAggregate(arg, variables, depth)) {
                return true;
            }
        }
        return false;
    }

    private static String variableResetScope(
            Map<String, Object> expression,
            Map<String, Map<String, Object>> variables) {
        if (expression == null
                || !"VARIABLE".equals(str(expression.get("kind")))) {
            return null;
        }
        Map<String, Object> variable =
                variables.get(str(expression.get("ref")));
        return variable == null ? null
                : str(variable.get("resetScope"));
    }

    private static void collectVariableRefs(
            Map<String, Object> expression,
            Map<String, Map<String, Object>> variables,
            Set<String> out, int depth) {
        if (expression == null || expression.isEmpty()
                || depth > 8) {
            return;
        }
        if ("VARIABLE".equals(str(expression.get("kind")))) {
            Map<String, Object> variable =
                    variables.get(str(expression.get("ref")));
            if (variable != null) {
                Map<String, Object> inner =
                        map(variable.get("expression"));
                collectFieldRefs(inner, out);
                collectVariableRefs(inner, variables, out,
                        depth + 1);
            }
        }
        for (Map<String, Object> arg : list(expression.get("args"))) {
            collectVariableRefs(arg, variables, out, depth);
        }
    }

    private static Map<String, Object> substituteAggregates(
            Map<String, Object> expression,
            List<Map<String, Object>> scope, Set<String> masked,
            Map<String, Map<String, Object>> variables, int depth) {
        if ("VARIABLE".equals(str(expression.get("kind")))
                && depth <= 8) {
            Object value = evaluateAggregate(expression, scope,
                    masked, variables, depth);
            Map<String, Object> literal = new LinkedHashMap<>();
            literal.put("kind", "LITERAL");
            literal.put("value", value);
            return literal;
        }
        if ("FUNCTION".equals(str(expression.get("kind")))
                && AGGREGATES.contains(
                        str(expression.get("function")))) {
            String function = str(expression.get("function"));
            List<Map<String, Object>> args =
                    list(expression.get("args"));
            List<BigDecimal> values = new ArrayList<>();
            if (!args.isEmpty()) {
                for (Map<String, Object> row : scope) {
                    Object value = evaluate(args.get(0), row, masked);
                    if (value instanceof Number number) {
                        values.add(new BigDecimal(
                                number.toString()));
                    } else if ("COUNT".equals(function)
                            && value != null) {
                        values.add(BigDecimal.ONE);
                    }
                }
            }
            BigDecimal aggregate = aggregate(function, values);
            Map<String, Object> literal = new LinkedHashMap<>();
            literal.put("kind", "LITERAL");
            literal.put("value", aggregate);
            return literal;
        }
        Map<String, Object> copy = new LinkedHashMap<>(expression);
        List<Map<String, Object>> args = list(expression.get("args"));
        if (!args.isEmpty()) {
            List<Map<String, Object>> substituted =
                    new ArrayList<>();
            for (Map<String, Object> arg : args) {
                substituted.add(substituteAggregates(arg, scope,
                        masked, variables, depth));
            }
            copy.put("args", substituted);
        }
        return copy;
    }

    /** Aggregate semantics mirror the compiler variables: SUM and
     *  COUNT coalesce an empty scope to 0; AVERAGE/MIN/MAX stay
     *  blank with no observation. */
    private static BigDecimal aggregate(String function,
                                        List<BigDecimal> values) {
        return switch (function == null ? "SUM" : function) {
            case "COUNT" -> BigDecimal.valueOf(values.size());
            case "AVERAGE" -> values.isEmpty() ? null
                    : values.stream().reduce(BigDecimal.ZERO,
                            BigDecimal::add).divide(
                                    BigDecimal.valueOf(values.size()),
                                    10, RoundingMode.HALF_UP);
            case "MIN" -> values.stream().min(BigDecimal::compareTo)
                    .orElse(null);
            case "MAX" -> values.stream().max(BigDecimal::compareTo)
                    .orElse(null);
            default -> values.stream().reduce(BigDecimal.ZERO,
                    BigDecimal::add);
        };
    }

    /**
     * Per-row expression evaluation for profiling only. Masked,
     * missing, parameter/variable and aggregate inputs yield null
     * (skip), never a guessed width and never an exception that
     * would fail the export over a sizing estimate.
     */
    private static Object evaluate(Map<String, Object> expression,
                                   Map<String, Object> row,
                                   Set<String> masked) {
        if (expression == null || expression.isEmpty()) {
            return null;
        }
        try {
            var result = EVALUATOR.evaluateTyped(expression,
                    ReportExpressionEvaluator.Context.of(row)
                            .withMasked(masked, Set.of()));
            return result.state()
                    == ReportExpressionEvaluator.ValueState.VALUE
                    ? result.value() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static void collectFieldRefs(
            Map<String, Object> expression, Set<String> out) {
        if (expression == null || expression.isEmpty()) {
            return;
        }
        if ("FIELD".equals(str(expression.get("kind")))) {
            String ref = str(expression.get("ref"));
            if (ref != null && !"*".equals(ref)) {
                out.add(ref);
            }
        }
        for (Map<String, Object> arg : list(expression.get("args"))) {
            collectFieldRefs(arg, out);
        }
    }


    static String formatValue(Object value, String format,
                              String type) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            String pattern = format != null && format.contains("#")
                    ? format : "#,##0.##";
            DecimalFormatSymbols symbols =
                    DecimalFormatSymbols.getInstance(
                            Locale.forLanguageTag("vi-VN"));
            try {
                return new DecimalFormat(pattern, symbols)
                        .format(number);
            } catch (IllegalArgumentException e) {
                return number.toString();
            }
        }
        if (value instanceof Boolean bool) {
            return bool ? "Có" : "Không";
        }
        if (value instanceof LocalDate date) {
            return date.format(DateTimeFormatter.ofPattern(
                    format != null && format.contains("yyyy")
                            ? format : "dd/MM/yyyy"));
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.format(DateTimeFormatter.ofPattern(
                    format != null && format.contains("yyyy")
                            ? format : "dd/MM/yyyy HH:mm"));
        }
        return String.valueOf(value);
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private static List<Map<String, Object>> allFields(
            Map<String, Object> definition) {
        List<Map<String, Object>> fields = new ArrayList<>(
                list(map(definition.get("dataset")).get("fields")));
        fields.addAll(list(map(map(definition.get("dataset"))
                .get("detail")).get("fields")));
        return fields;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> raw
                ? (Map<String, Object>) raw : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        if (!(value instanceof List<?> raw)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : raw) {
            if (item instanceof Map<?, ?>) {
                out.add((Map<String, Object>) item);
            }
        }
        return out;
    }

    private static String str(Object value) {
        return value instanceof String text ? text : null;
    }
}
