package com.example.spike.report.domain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Schema boundary for {@link ReportColumnLayout}: turns the canonical
 * table map (columns / columnGroups / overflowPolicy) plus dataset
 * fields into one solved layout. Validator and Jasper compiler both
 * call this, so the design-time check and the printed geometry are
 * the same computation, never two copies that can drift.
 *
 * <p>Backward compatible: a legacy column only needs key/label/width/
 * expression; every sizing attribute is optional with the defaults
 * documented on {@link ReportColumnLayout.Column#legacy}.
 */
public final class ReportTableLayout {

    /** Expanded leaf column maps (dynamic template already expanded,
     *  hidden columns kept for the designer but absent from result).
     *  {@code cellPaddingMm} is the total horizontal padding the
     *  compiler prints; {@code rowNumberMm} is the synthetic STT
     *  column width already subtracted from the solver usable width,
     *  so leaves + STT share one geometry instead of the compiler
     *  rescaling leaves after the fact. */
    public record Parsed(List<Map<String, Object>> columns,
                         ReportColumnLayout.Result result,
                         ReportColumnLayout.OverflowPolicy policy,
                         double cellPaddingMm, double rowNumberMm) {
    }

    public static final java.util.Set<String> WRAP_MODES =
            java.util.Set.of("WRAP", "CLIP", "ELLIPSIS", "SCALE_FONT");
    private static final double PT_MM = 25.4 / 72.0;

    public static final int MAX_COLUMNS = 50;
    private static final double PT_TO_MM = 25.4 / 72.0;

    private ReportTableLayout() {
    }

    public static ReportColumnLayout.OverflowPolicy policy(
            Map<String, Object> table) {
        String value = str(table.get("overflowPolicy"));
        if (value == null) {
            return ReportColumnLayout.OverflowPolicy.DESIGN_ERROR;
        }
        try {
            return ReportColumnLayout.OverflowPolicy.valueOf(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static Parsed parse(Map<String, Object> tableElement,
                               List<Map<String, Object>> datasetFields,
                               double landscapeUsableMm, double quantumMm) {
        return parse(tableElement, datasetFields, landscapeUsableMm,
                quantumMm, 0);
    }

    /** @param usableOverrideMm portrait printable width for LANDSCAPE
     *  detection when the authored element is already landscape-wide;
     *  0 keeps the authored element width as usable. */
    public static Parsed parse(Map<String, Object> tableElement,
                               List<Map<String, Object>> datasetFields,
                               double landscapeUsableMm, double quantumMm,
                               double usableOverrideMm) {
        return parse(tableElement, datasetFields, landscapeUsableMm,
                quantumMm, usableOverrideMm, Map.of());
    }

    /**
     * Content-aware parse: measured column content (full dataset
     * at export, sample at preview) drives width redistribution
     * in the solver. Empty profile = authored-width solving, the
     * designer/validator path. {@code widthMode: AUTHORED} on the
     * table keeps authored geometry even when a profile is
     * supplied, but a numeric column narrower than its measured
     * detail/group/grand content still earns a
     * CONTENT_UNDERFUNDED warning here.
     */
    public static Parsed parse(Map<String, Object> tableElement,
                               List<Map<String, Object>> datasetFields,
                               double landscapeUsableMm, double quantumMm,
                               double usableOverrideMm,
                               Map<String, ReportContentProfile
                                       .ColumnContent> content) {
        Map<String, Object> table = map(tableElement.get("table"));
        boolean authoredMode = "AUTHORED".equals(
                str(table.get("widthMode")));
        // DEV-C: AUTHORED geometry stands for content/money,
        // but a feasible one-line header is still funded from
        // donor surplus (desired' = max(header, authored), so
        // no column releases below authored and money never
        // redistributes). Typed widths from the wizard stamp
        // AUTHORED, so without this every builder table kept
        // wrapping headers mid-token (G2 06/07).
        double usableMm = usableOverrideMm > 0 ? usableOverrideMm
                : lengthMm(map(tableElement.get("width")));
        double cellPaddingMm = cellPaddingMm(table);
        double rowNumberMm = rowNumberMm(table);
        Map<String, ReportContentProfile.ColumnContent> solveContent =
                authoredMode ? headerOnlyContent(table, content,
                        Math.max(0, usableMm - rowNumberMm))
                        : content;
        // The STT column lives inside the authored table width: the
        // solver sees only the width left for leaf columns, so min
        // widths and the overflow policy govern the shrink instead
        // of a post-hoc proportional rescale crushing narrow columns.
        usableMm = Math.max(0, usableMm - rowNumberMm);
        // (solveContent above already used the same usable)
        ReportColumnLayout.OverflowPolicy policy = policy(table);
        if (rowNumberMm > 0 && table.get("overflowPolicy") == null
                && policy == ReportColumnLayout.OverflowPolicy
                        .DESIGN_ERROR) {
            // Legacy migration: STT used to rescale leaves silently;
            // keep that behaviour as an explicit shrink policy when
            // the author declared no overflow policy at all.
            policy = ReportColumnLayout.OverflowPolicy
                    .SHRINK_PROPORTIONAL;
        }
        List<ReportColumnLayout.Diagnostic> diagnostics = new ArrayList<>();
        if (policy == null) {
            diagnostics.add(new ReportColumnLayout.Diagnostic(
                    "OVERFLOW_POLICY", -1, true,
                    "Cách xử lý tràn cột không thuộc danh sách cho phép"));
            policy = ReportColumnLayout.OverflowPolicy.DESIGN_ERROR;
        }
        List<Map<String, Object>> authored = list(table.get("columns"));
        String dynamicTemplateFormat = null;
        for (Map<String, Object> column : authored) {
            if (Boolean.TRUE.equals(column.get("dynamic"))) {
                dynamicTemplateFormat = str(column.get("format"));
                break;
            }
        }
        Set<String> sensitiveFields = new LinkedHashSet<>();
        List<ReportColumnLayout.DynamicField> dynamicFields =
                new ArrayList<>();
        for (Map<String, Object> field : datasetFields) {
            boolean sensitive = Boolean.TRUE.equals(field.get("sensitive"));
            if (sensitive) {
                sensitiveFields.add(str(field.get("key")));
            }
            dynamicFields.add(new ReportColumnLayout.DynamicField(
                    str(field.get("key")), str(field.get("label")),
                    sensitive,
                    dynamicFormat(dynamicTemplateFormat, field),
                    str(field.get("type"))));
        }
        // Every FIELD ref inside an explicit column expression counts
        // as bound: a computed column over amount must not let the
        // dynamic template re-expand raw amount beside it.
        Set<String> explicitFieldKeys = new LinkedHashSet<>();
        for (Map<String, Object> column : authored) {
            if (!Boolean.TRUE.equals(column.get("dynamic"))) {
                collectFieldRefs(map(column.get("expression")),
                        explicitFieldKeys);
            }
        }
        Map<String, Map<String, Object>> fieldByKey =
                new LinkedHashMap<>();
        for (Map<String, Object> field : datasetFields) {
            fieldByKey.putIfAbsent(str(field.get("key")), field);
        }
        List<Map<String, Object>> columns = new ArrayList<>();
        List<ReportColumnLayout.Column> specs = new ArrayList<>();
        // Dynamic template key -> expanded leaf keys, in leaf order.
        // A column group may name the template key (the only key the
        // author can see at design time); it expands to the leaves
        // the template actually produced (Slice A, 2026-12-26:
        // dynamic-nested column groups were a design error before).
        Map<String, List<String>> dynamicLeaves =
                new LinkedHashMap<>();
        for (Map<String, Object> column : authored) {
            checkCellContract(column, diagnostics,
                    !"FLATTEN".equals(str(table.get("engine")))
                            && !"DYNAMICJASPER".equals(
                                    str(table.get("engine"))));
            if (Boolean.TRUE.equals(column.get("dynamic"))) {
                ReportColumnLayout.Column template =
                        spec(column, sensitiveFields, cellPaddingMm, true,
                                null, null);
                List<ReportColumnLayout.Column> expanded =
                        ReportColumnLayout.expandDynamic(template,
                                dynamicFields, explicitFieldKeys,
                                diagnostics, cellPaddingMm);
                dynamicLeaves.put(str(column.get("key")), expanded
                        .stream()
                        .map(ReportColumnLayout.Column::key)
                        .toList());
                for (ReportColumnLayout.Column leaf : expanded) {
                    // A second dynamic template in the same table
                    // must not re-expand fields the first one took.
                    explicitFieldKeys.add(leaf.key());
                    Map<String, Object> copy = new LinkedHashMap<>(column);
                    copy.remove("dynamic");
                    copy.remove("footerExpression");
                    copy.remove("groupFooterExpression");
                    copy.put("key", leaf.key());
                    copy.put("label", leaf.label());
                    // Format follows the expanded field type, never a
                    // verbatim template copy onto a mixed schema.
                    String format = dynamicFormat(
                            str(column.get("format")),
                            fieldByKey.get(leaf.key()));
                    if (format == null) {
                        copy.remove("format");
                    } else {
                        copy.put("format", format);
                    }
                    copy.put("expression", Map.of("kind", "FIELD",
                            "ref", leaf.key()));
                    // Template align describes the template, not
                    // every expanded field: derive the leaf align
                    // from the field type, exactly like the
                    // designer solver (effectiveAlign), so canvas,
                    // Pageless and print align identically.
                    Map<String, Object> leafField =
                            fieldByKey.get(leaf.key());
                    copy.put("align", derivedAlign(
                            leafField == null ? null
                                    : str(leafField.get("type")),
                            format));
                    columns.add(copy);
                    // Text leaves absorb surplus when the template
                    // declared no flex weight (designer mirror).
                    double flex = column.get("flexWeight") == null
                            && leafField != null
                            && "STRING".equals(
                                    str(leafField.get("type")))
                            ? 1 : leaf.flexWeight();
                    specs.add(withContent(leaf, flex,
                            solveContent.get(leaf.key()),
                            shrinkPriority(column, leafField),
                            column.get("shrinkPriority") != null));
                }
            } else {
                // Copy first: the authored definition map is never
                // mutated. No authored align: derive from the bound
                // field type / format (designer effectiveAlign
                // mirror). No authored format ("Mặc định"): the
                // type default applies, so reverting to Mặc định
                // keeps thousand grouping (C7-F3).
                Map<String, Object> expr =
                        map(column.get("expression"));
                Map<String, Object> bound = expr == null ? null
                        : fieldByKey.get(str(expr.get("ref")));
                Map<String, Object> copy =
                        new LinkedHashMap<>(column);
                if (str(column.get("align")) == null) {
                    copy.put("align", derivedAlign(
                            bound == null ? null
                                    : str(bound.get("type")),
                            str(column.get("format"))));
                }
                if (str(column.get("format")) == null && bound != null) {
                    String format = dynamicFormat(null, bound);
                    if (format != null) {
                        copy.put("format", format);
                    }
                }
                columns.add(copy);
                Map<String, Object> boundField = fieldByKey.get(
                        str(map(column.get("expression")).get("ref")));
                specs.add(spec(column, sensitiveFields, cellPaddingMm,
                        false,
                        solveContent.get(str(column.get("key"))),
                        boundField));
            }
        }
        if (specs.size() > MAX_COLUMNS) {
            diagnostics.add(new ReportColumnLayout.Diagnostic(
                    "COLUMN_LIMIT", -1, true,
                    "Bảng vượt quá " + MAX_COLUMNS
                            + " cột sau khi mở cột động"));
        }
        List<ReportColumnLayout.Group> groups = new ArrayList<>();
        for (Map<String, Object> group : list(table.get("columnGroups"))) {
            groups.add(group(group, diagnostics, 0, dynamicLeaves));
        }
        ReportColumnLayout.Result solved = ReportColumnLayout.solve(
                usableMm,
                Math.max(0, landscapeUsableMm - rowNumberMm),
                specs, groups, policy, quantumMm, cellPaddingMm,
                authoredMode, headerFontPt(table));
        // Intrinsic floor diagnostic (slice E totalFloorMm, wired
        // by integrator): when the measured min-content floors
        // alone exceed the usable width, print must scale/wrap
        // below min-content. Warning, not error: the declared
        // overflow policy still governs, but the designer shows
        // it before render instead of after.
        if (authoredMode && !content.isEmpty()) {
            // Authored geometry stands; warn per numeric column
            // whose authored width cannot hold its widest
            // formatted detail/group/grand/header value.
            for (int i = 0; i < columns.size(); i++) {
                Map<String, Object> column = columns.get(i);
                ReportContentProfile.ColumnContent measured =
                        content.get(str(column.get("key")));
                if (measured == null || !measured.numeric()
                        || measured.headerOnly()
                        || Boolean.FALSE.equals(
                                column.get("visible"))) {
                    continue;
                }
                double authoredWidth = column.get("preferredWidth")
                        != null
                        ? lengthMm(map(column.get("preferredWidth")))
                        : lengthMm(map(column.get("width")));
                if (authoredWidth < measured.desiredMm() - 0.05) {
                    diagnostics.add(new ReportColumnLayout
                            .Diagnostic("CONTENT_UNDERFUNDED", i,
                                    false,
                                    "Chiều rộng theo thiết kế chưa "
                                            + "đủ cho giá trị số/tiền "
                                            + "dài nhất (kể cả tổng "
                                            + "nhóm và tổng cộng); bản "
                                            + "in thu nhỏ chữ thay vì "
                                            + "cắt đuôi — nới cột hoặc "
                                            + "đổi sang rộng theo nội "
                                            + "dung"));
                }
            }
        }
        if (!solveContent.isEmpty()) {
            double totalFloor = 0;
            for (ReportColumnLayout.Column spec : specs) {
                if (spec.visible()) {
                    totalFloor += spec.contentFloorMm();
                }
            }
            if (totalFloor > usableMm + 0.05) {
                diagnostics.add(new ReportColumnLayout.Diagnostic(
                        "FLOOR_OVERFLOW", -1, false,
                        "Tổng chiều rộng tối thiểu theo nội dung ("
                                + Math.round(totalFloor)
                                + " mm) vượt khổ in ("
                                + Math.round(usableMm)
                                + " mm): cân nhắc xoay ngang, tách "
                                + "bảng hoặc giảm cột"));
            }
        }
        if (!diagnostics.isEmpty()) {
            List<ReportColumnLayout.Diagnostic> merged =
                    new ArrayList<>(diagnostics);
            merged.addAll(solved.diagnostics());
            boolean ok = solved.ok() && diagnostics.stream()
                    .noneMatch(ReportColumnLayout.Diagnostic::error);
            solved = new ReportColumnLayout.Result(ok, solved.leaves(),
                    solved.spans(), solved.pages(), solved.totalMm(),
                    solved.usableMm(), solved.leftoverMm(),
                    solved.landscapeSuggested(), List.copyOf(merged));
        }
        return new Parsed(List.copyOf(columns), solved, policy,
                cellPaddingMm, rowNumberMm);
    }

    /** Wrap mode of a column: explicit {@code wrapMode} wins, legacy
     *  {@code allowWrap=false} maps to CLIP, absent means WRAP.
     *  Returns null for an unknown mode (fail-closed diagnostic). */
    public static String wrapMode(Map<String, Object> column) {
        String mode = str(column.get("wrapMode"));
        if (mode != null) {
            return WRAP_MODES.contains(mode) ? mode : null;
        }
        return Boolean.FALSE.equals(column.get("allowWrap"))
                ? "CLIP" : "WRAP";
    }

    /** Header wrap mode of a column, separate from the detail
     *  {@link #wrapMode}: explicit {@code headerWrapMode} wins,
     *  absent inherits the detail mode (legacy definitions keep
     *  their exact header geometry). Null for an unknown mode. */
    public static String headerWrapMode(Map<String, Object> column) {
        String mode = str(column.get("headerWrapMode"));
        if (mode != null) {
            return WRAP_MODES.contains(mode) ? mode : null;
        }
        return wrapMode(column);
    }

    /** Header wrap mode of a column group; absent means WRAP (the
     *  pre-existing group-label behaviour). Null when unknown. */
    public static String groupHeaderWrapMode(
            Map<String, Object> group) {
        String mode = str(group.get("headerWrapMode"));
        if (mode == null) {
            return "WRAP";
        }
        return WRAP_MODES.contains(mode) ? mode : null;
    }

    /** Cell contract that must never render into the wrong cell:
     *  detail colSpan/rowSpan are not implemented as merged detail
     *  cells (header groups and footer labels carry the supported
     *  spans), so anything above 1 is a design error here and in
     *  the validator, not a silently misaligned row. */
    private static void checkCellContract(Map<String, Object> column,
            List<ReportColumnLayout.Diagnostic> diagnostics,
            boolean nativeSpan) {
        if (wrapMode(column) == null) {
            diagnostics.add(new ReportColumnLayout.Diagnostic(
                    "WRAP_MODE", -1, true,
                    "Cách xuống dòng của cột không thuộc danh sách "
                            + "cho phép"));
        }
        if (headerWrapMode(column) == null) {
            diagnostics.add(new ReportColumnLayout.Diagnostic(
                    "HEADER_WRAP_MODE", -1, true,
                    "Cách xuống dòng tiêu đề cột không thuộc danh "
                            + "sách cho phép"));
        }
        for (String span : List.of("colSpan", "rowSpan")) {
            Object raw = column.get(span);
            if (raw != null && (!(raw instanceof Number n)
                    || n.doubleValue() != Math.floor(n.doubleValue())
                    || n.doubleValue() != 1)) {
                diagnostics.add(new ReportColumnLayout.Diagnostic(
                        "SPAN_UNSUPPORTED", -1, true,
                        "Gộp ô chi tiết theo cột/hàng chưa hỗ trợ; "
                                + "dùng nhóm cột hoặc nhãn chân bảng"));
            }
        }
    }

    /** Align derived from field type/format when the author left it
     *  unset: numbers right, dates/booleans centre, text left.
     *  Mirror of designer effectiveAlign; one contract for canvas,
     *  Pageless and print. */
    static String derivedAlign(String fieldType, String format) {
        if ("NUMBER".equals(fieldType) || "MONEY".equals(fieldType)
                || (format != null && (format.contains("#")
                        || format.contains("%")))) {
            return "RIGHT";
        }
        if ("BOOLEAN".equals(fieldType) || "DATE".equals(fieldType)
                || "DATETIME".equals(fieldType)
                || (format != null && (format.contains("yyyy")
                        || format.contains("HH:mm")))) {
            return "CENTER";
        }
        return "LEFT";
    }

    /** Shrink priority: formatted numbers/dates give width back
     *  last (0), one-line text next (1), wrapping text first (2).
     *  An authored {@code shrinkPriority} always wins. */
    static int shrinkPriority(Map<String, Object> column,
                              Map<String, Object> field) {
        if (column.get("shrinkPriority") instanceof Number n) {
            return Math.max(0, Math.min(2, n.intValue()));
        }
        String format = str(column.get("format"));
        String type = field == null ? null : str(field.get("type"));
        boolean numeric = "NUMBER".equals(type)
                || "MONEY".equals(type)
                || "DATE".equals(type) || "DATETIME".equals(type)
                || (format != null && (format.contains("#")
                        || format.contains("%")
                        || format.contains("yyyy")));
        if (numeric) {
            return 0;
        }
        return "WRAP".equals(wrapMode(column)) ? 2 : 1;
    }

    private static ReportColumnLayout.Column withContent(
            ReportColumnLayout.Column leaf, double flexWeight,
            ReportContentProfile.ColumnContent content,
            int shrinkPriority, boolean explicitPriority) {
        // A dynamic leaf whose measured values are numeric is a
        // money/number column whatever its declared field type:
        // it expands and reclaims like one, unless the template
        // authored an explicit shrink priority.
        if (content != null && content.numeric()
                && !explicitPriority) {
            shrinkPriority = 0;
        }
        return new ReportColumnLayout.Column(
                leaf.key(), leaf.label(), leaf.minMm(),
                leaf.preferredMm(), leaf.fixed(), flexWeight,
                leaf.allowWrap(), leaf.allowShrink(), leaf.visible(),
                leaf.sensitive(), leaf.maxMm(), leaf.explicitMin(),
                content == null ? 0 : content.desiredMm(),
                content == null ? 0 : content.floorMm(),
                shrinkPriority,
                content == null ? 0 : content.headerMm(),
                content == null ? 0 : content.headerFloorMm(),
                leaf.headerAllowWrap(), leaf.headerFontPt(),
                content == null ? 0 : content.headerFitMm(),
                content != null && content.headerOnly());
    }

    private static ReportColumnLayout.Column spec(
            Map<String, Object> column, Set<String> sensitiveFields,
            double cellPaddingMm, boolean dynamicTemplate,
            ReportContentProfile.ColumnContent content,
            Map<String, Object> boundField) {
        double width = lengthMm(map(column.get("width")));
        double preferred = column.get("preferredWidth") != null
                ? lengthMm(map(column.get("preferredWidth"))) : width;
        // No authored minWidth: derive the floor from header/format
        // content. A dynamic template defers to each expanded leaf.
        double columnPaddingMm = cellPaddingMm(column, cellPaddingMm);
        boolean explicitMin = column.get("minWidth") != null;
        double min = explicitMin
                ? lengthMm(map(column.get("minWidth")))
                : dynamicTemplate ? 0
                        : ReportColumnLayout.contentMinMm(
                                str(column.get("label")), preferred,
                                str(column.get("format")),
                                columnPaddingMm);
        double max = column.get("maxWidth") != null
                ? lengthMm(map(column.get("maxWidth"))) : 0;
        Map<String, Object> expression = map(column.get("expression"));
        boolean sensitive = "FIELD".equals(str(expression.get("kind")))
                && sensitiveFields.contains(str(expression.get("ref")));
        String wrap = wrapMode(column);
        int priority = shrinkPriority(column, boundField);
        if (content != null && content.numeric()
                && column.get("shrinkPriority") == null) {
            // Computed money (qty x price) has no bound field
            // type and may carry no format: the measured values
            // decide it is numeric, so it must not shrink or
            // ellipsise like wrapping text.
            priority = 0;
        }
        // PARITY28-B tokenPolicy (RG-TXT-004), only when the
        // author declared it: EXPAND_COLUMN funds the longest
        // token (floor = desired), SCALE_FONT/BREAK_TOKEN keep
        // the authored width and shrink/break inside the token.
        String tokenPolicy = str(column.get("tokenPolicy"));
        double desiredMm = content == null ? 0
                : content.desiredMm();
        double floorMm = content == null ? 0 : content.floorMm();
        boolean allowWrap = "WRAP".equals(wrap);
        if (ReportTableSemantics.TOKEN_EXPAND.equals(tokenPolicy)
                && content != null && !content.numeric()) {
            floorMm = Math.max(floorMm, desiredMm);
            allowWrap = true;
        } else if (ReportTableSemantics.TOKEN_SCALE
                .equals(tokenPolicy)) {
            desiredMm = Math.min(desiredMm, preferred);
            floorMm = Math.min(floorMm, preferred);
            allowWrap = false;
        } else if (ReportTableSemantics.TOKEN_BREAK
                .equals(tokenPolicy)) {
            desiredMm = Math.min(desiredMm, preferred);
            floorMm = Math.min(floorMm, preferred);
            allowWrap = true;
        }
        return new ReportColumnLayout.Column(
                str(column.get("key")), str(column.get("label")), min,
                preferred, Boolean.TRUE.equals(column.get("fixed")),
                column.get("flexWeight") instanceof Number n
                        ? n.doubleValue() : 0,
                allowWrap,
                !Boolean.FALSE.equals(column.get("allowShrink")),
                !Boolean.FALSE.equals(column.get("visible")), sensitive,
                max, explicitMin,
                desiredMm,
                floorMm,
                priority,
                content == null ? 0 : content.headerMm(),
                content == null ? 0 : content.headerFloorMm(),
                "WRAP".equals(headerWrapMode(column)),
                cellDef(column, "headerCell").get("fontSizePt")
                        instanceof Number n
                        && Double.isFinite(n.doubleValue())
                        ? Math.max(6, Math.min(24, n.doubleValue()))
                        : 0,
                content == null ? 0 : content.headerFitMm(),
                content != null && content.headerOnly());
    }

    /** Total horizontal cell padding (mm) from table style; the
     *  compiler prints exactly this, the solver estimates with it. */
    private static Map<String, ReportContentProfile.ColumnContent>
            headerOnlyContent(Map<String, Object> table,
                    Map<String, ReportContentProfile.ColumnContent>
                            content, double usableMm) {
        if (content == null || content.isEmpty()) {
            return Map.of();
        }
        // Header-only profile (no sample rows) funds
        // feasible headers from donor room inside the
        // authored total (S8 fclose, FE mirror); measured
        // content is surplus-only: with no spare width the
        // authored geometry stands exactly (money test
        // 2026-12-26), never steal below authored.
        boolean headerOnly = content.values().stream()
                .allMatch(c -> c.headerOnly());
        double authoredTotal = 0;
        for (Map<String, Object> column : list(table.get("columns"))) {
            authoredTotal += column.get("preferredWidth") != null
                    ? lengthMm(map(column.get("preferredWidth")))
                    : lengthMm(map(column.get("width")));
        }
        double surplus = usableMm - authoredTotal;
        if (!headerOnly && surplus <= 0.05) {
            return Map.of();
        }
        double headerNeed = 0;
        for (Map<String, Object> column : list(table.get("columns"))) {
            ReportContentProfile.ColumnContent c =
                    content.get(str(column.get("key")));
            if (c == null) {
                continue;
            }
            double authored = column.get("preferredWidth") != null
                    ? lengthMm(map(column.get("preferredWidth")))
                    : lengthMm(map(column.get("width")));
            headerNeed += Math.max(0, Math.max(
                    Math.min(c.headerMm(), 45), c.headerFitMm())
                    - authored);
        }
        double scale = headerOnly ? 1
                : headerNeed > surplus
                        ? surplus / headerNeed : 1;
        Map<String, ReportContentProfile.ColumnContent> out =
                new LinkedHashMap<>();
        for (Map<String, Object> column : list(table.get("columns"))) {
            String key = str(column.get("key"));
            ReportContentProfile.ColumnContent c = content.get(key);
            if (c == null) {
                continue;
            }
            double authored = column.get("preferredWidth") != null
                    ? lengthMm(map(column.get("preferredWidth")))
                    : lengthMm(map(column.get("width")));
            double desired = headerOnly
                    ? Math.max(authored, Math.max(
                            Math.min(c.headerMm(), 45),
                            c.headerFitMm()))
                    : authored + scale * Math.max(0,
                            Math.max(Math.min(c.headerMm(), 45),
                                    c.headerFitMm()) - authored);
            out.put(key, new ReportContentProfile.ColumnContent(
                    desired, Math.min(c.floorMm(), authored),
                    c.numeric(), c.headerMm(), c.headerFloorMm(),
                    c.headerFitMm(), c.headerOnly()));
        }
        return out;
    }

    /** DEV-C: header print size from table style (headerFontSizePt
     *  else fontSizePt else the 9pt default), clamped like the
     *  compiler's cell font. */
    public static double headerFontPt(Map<String, Object> table) {
        Map<String, Object> style = map(table.get("style"));
        double font = ReportFlowLayout.DEFAULT_TABLE_FONT_PT;
        for (String key : List.of("headerFontSizePt", "fontSizePt")) {
            if (style.get(key) instanceof Number n
                    && Double.isFinite(n.doubleValue())) {
                font = Math.max(6, Math.min(24, n.doubleValue()));
                break;
            }
        }
        // Style size only: per-column headerCell sizes travel on
        // each Column spec; taking the max here made every leaf
        // (and group span) measure at the largest header font.
        return font;
    }

    public static double cellPaddingMm(Map<String, Object> table) {
        Map<String, Object> style = map(table.get("style"));
        Object raw = style.get("cellPaddingPt");
        double perSidePt = raw instanceof Number n
                && Double.isFinite(n.doubleValue())
                ? Math.max(0, Math.min(12, n.doubleValue())) : 4;
        return 2 * perSidePt * PT_MM;
    }

    /** Synthetic STT column width (mm), 0 when disabled. */
    public static double rowNumberMm(Map<String, Object> table) {
        Map<String, Object> rowNumber = map(table.get("rowNumber"));
        if (!Boolean.TRUE.equals(rowNumber.get("enabled"))) {
            return 0;
        }
        Object raw = rowNumber.get("widthMm");
        return raw instanceof Number n && Double.isFinite(n.doubleValue())
                ? Math.max(0, n.doubleValue()) : 12;
    }

    private static ReportColumnLayout.Group group(
            Map<String, Object> group,
            List<ReportColumnLayout.Diagnostic> diagnostics, int depth,
            Map<String, List<String>> dynamicLeaves) {
        List<Object> children = new ArrayList<>();
        Object raw = group.get("children");
        if (raw instanceof List<?> list) {
            for (Object child : list) {
                if (child instanceof String key) {
                    List<String> leaves = dynamicLeaves.get(key);
                    if (leaves == null) {
                        children.add(key);
                    } else if (leaves.isEmpty()) {
                        // The template expanded to nothing (every
                        // field sensitive or explicitly bound): a
                        // group header over zero columns must fail
                        // loudly, never silently vanish.
                        diagnostics.add(new ReportColumnLayout
                                .Diagnostic("GROUP_DYNAMIC_EMPTY", -1,
                                        true,
                                        "Nhóm cột chứa cột động "
                                                + "không còn trường "
                                                + "nào để hiển thị"));
                    } else {
                        // Sensitive/explicit fields were already
                        // excluded by expandDynamic, so expansion
                        // here can never resurrect them. Contiguity
                        // and duplicate checks stay in the solver.
                        children.addAll(leaves);
                    }
                } else if (child instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> nested = (Map<String, Object>) child;
                    children.add(group(nested, diagnostics, depth + 1,
                            dynamicLeaves));
                } else {
                    diagnostics.add(new ReportColumnLayout.Diagnostic(
                            "GROUP_CHILD", -1, true,
                            "Phần tử nhóm cột không hợp lệ"));
                }
            }
        }
        String groupMode = groupHeaderWrapMode(group);
        if (groupMode == null) {
            diagnostics.add(new ReportColumnLayout.Diagnostic(
                    "HEADER_WRAP_MODE", -1, true,
                    "Cách xuống dòng tiêu đề nhóm cột không thuộc "
                            + "danh sách cho phép"));
            groupMode = "WRAP";
        }
        String groupAlign = str(group.get("align"));
        return new ReportColumnLayout.Group(str(group.get("key")),
                str(group.get("label")), List.copyOf(children),
                groupAlign == null ? "CENTER" : groupAlign, groupMode);
    }

    public static double lengthMm(Map<String, Object> length) {
        if (length == null || !(length.get("value") instanceof Number n)) {
            return 0;
        }
        return "pt".equals(str(length.get("unit")))
                ? n.doubleValue() * PT_TO_MM : n.doubleValue();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : Map.of();
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> list(Object value) {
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

    static String str(Object value) {
        return value instanceof String s ? s : null;
    }

    private static void collectFieldRefs(Map<String, Object> expression,
                                         Set<String> out) {
        if (expression == null || expression.isEmpty()) {
            return;
        }
        if ("FIELD".equals(str(expression.get("kind")))) {
            String ref = str(expression.get("ref"));
            if (ref != null && !"*".equals(ref)) {
                out.add(ref);
            }
        }
        Object args = expression.get("args");
        if (args instanceof List<?> list) {
            for (Object arg : list) {
                collectFieldRefs(map(arg), out);
            }
        }
    }


    /** Row definition for a table role (detail/header/groupHeader/
     *  groupFooter/footer); empty map when undeclared. One contract
     *  object: minHeightMm, splitPolicy, keepTogether,
     *  minRowsAtPageStart (orphan), minRowsAtPageEnd (widow). */
    public static Map<String, Object> rowDef(Map<String, Object> table,
                                             String role) {
        return map(map(table.get("rows")).get(role));
    }

    /** Cell definition for a column role (cell/headerCell/
     *  footerCell); empty map when undeclared. */
    public static Map<String, Object> cellDef(
            Map<String, Object> column, String role) {
        return column == null ? Map.of() : map(column.get(role));
    }

    /** Horizontal padding (mm, both sides) a column's cells print
     *  with: per-column cell def wins over the table style. The
     *  solver floor and the compiler both read this, so a wider
     *  authored padding widens the floor instead of clipping. */
    public static double cellPaddingMm(Map<String, Object> column,
                                       double tablePaddingMm) {
        Object raw = cellDef(column, "cell").get("paddingPt");
        if (raw instanceof Number n && Double.isFinite(n.doubleValue())) {
            return 2 * Math.max(0, Math.min(12, n.doubleValue())) * PT_MM;
        }
        return tablePaddingMm;
    }

    private static final Set<String> NUMBER_FORMATS =
            Set.of("#,##0", "#,##0.##", "#,##0.00", "#,##0 ₫",
                    "#,##0\" đ\"", "#,##0;(#,##0)",
                    "#,##0;[Red](#,##0)", "0.00%", "0.0%");
    private static final Set<String> DATE_FORMATS = Set.of("dd/MM/yyyy",
            "dd/MM/yyyy HH:mm", "dd/MM/yyyy HH:mm:ss", "yyyy-MM-dd",
            "HH:mm");

    /** Per-field authored format wins; the template format applies
     *  only when it matches the field type family; otherwise a
     *  type default (money/date) or no format. */
    static String dynamicFormat(String templateFormat,
                                        Map<String, Object> field) {
        if (field == null) {
            return null;
        }
        String authored = str(field.get("format"));
        if (authored != null && !authored.isBlank()) {
            return authored;
        }
        String type = str(field.get("type"));
        boolean numeric = "NUMBER".equals(type) || "MONEY".equals(type);
        boolean dated = "DATE".equals(type) || "DATETIME".equals(type);
        if (templateFormat != null
                && ((numeric && NUMBER_FORMATS.contains(templateFormat))
                        || (dated && DATE_FORMATS.contains(
                                templateFormat)))) {
            return templateFormat;
        }
        return switch (type == null ? "" : type) {
            case "MONEY" -> "#,##0";
            case "NUMBER" -> "#,##0.##";
            case "DATE" -> "dd/MM/yyyy";
            case "DATETIME" -> "dd/MM/yyyy HH:mm";
            default -> null;
        };
    }
}
