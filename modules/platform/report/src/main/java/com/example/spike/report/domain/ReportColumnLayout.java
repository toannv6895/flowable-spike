package com.example.spike.report.domain;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure column-layout tree + width solver shared by every table band
 * (column-group header, leaf header, detail, group footer/subtotal and
 * summary). Bands never recompute x/width on their own: they all read
 * the single {@link Result} produced here, so a column cannot drift
 * between header, detail and footer.
 *
 * <p>Clean-room reference notes (behaviour only, no code copied):
 * DynamicReports' column grid (dynamic columns, nested column groups,
 * subtotal/grand-total sharing one grid) and tsreport-style table
 * columns (fixed/min/preferred/flex sizing). The solver itself is
 * original and dependency-free; JasperReports stays the renderer.
 *
 * <p>Invariants:
 * <ul>
 *   <li>Never silently cuts a column: overflow that cannot be solved
 *       inside the declared policy is an error diagnostic, and the
 *       caller must refuse the design instead of printing a clipped
 *       table.</li>
 *   <li>Hidden columns take no width and expose no label/span.</li>
 *   <li>Diagnostics never carry a column label; for sensitive columns
 *       they do not carry the key either (index + code only).</li>
 *   <li>When flex columns absorb surplus, rounding error is dumped
 *       into the last flex column so the total equals the usable
 *       width exactly (to the caller's quantum, e.g. 1pt).</li>
 *   <li>Legacy tables (no flex, no overflow) keep their authored
 *       widths untouched: backward compatible.</li>
 * </ul>
 */
public final class ReportColumnLayout {

    public enum OverflowPolicy {
        DESIGN_ERROR, SHRINK_PROPORTIONAL, HEADER_WRAP, LANDSCAPE,
        SPLIT_HORIZONTAL
    }

    /** One leaf column. Widths in mm; {@code preferredMm} falls back to
     *  the authored {@code width} at the schema boundary.
     *  {@code minMm <= 0} means "derive the floor from content"
     *  (header longest word / value format), never the old flat 5mm
     *  that let a quantity/money column crush below readability.
     *  {@code maxMm <= 0} means no ceiling. */
    public record Column(String key, String label, double minMm,
                         double preferredMm, boolean fixed,
                         double flexWeight, boolean allowWrap,
                         boolean allowShrink, boolean visible,
                         boolean sensitive, double maxMm,
                         boolean explicitMin,
                         double contentMm, double contentFloorMm,
                         int shrinkPriority, double headerMm,
                         double headerFloorMm,
                         boolean headerAllowWrap,
                         double headerFontPt,
                         double headerFitMm,
                         boolean headerOnly) {
        public Column(String key, String label, double minMm,
                      double preferredMm, boolean fixed,
                      double flexWeight, boolean allowWrap,
                      boolean allowShrink, boolean visible,
                      boolean sensitive, double maxMm,
                      boolean explicitMin, double contentMm,
                      double contentFloorMm, int shrinkPriority,
                      double headerMm, double headerFloorMm,
                      boolean headerAllowWrap,
                      double headerFontPt,
                      double headerFitMm) {
            this(key, label, minMm, preferredMm, fixed, flexWeight,
                    allowWrap, allowShrink, visible, sensitive, maxMm,
                    explicitMin, contentMm, contentFloorMm,
                    shrinkPriority, headerMm, headerFloorMm,
                    headerAllowWrap, headerFontPt, headerFitMm,
                    false);
        }
        public Column(String key, String label, double minMm,
                      double preferredMm, boolean fixed,
                      double flexWeight, boolean allowWrap,
                      boolean allowShrink, boolean visible,
                      boolean sensitive, double maxMm,
                      boolean explicitMin, double contentMm,
                      double contentFloorMm, int shrinkPriority,
                      double headerMm, double headerFloorMm,
                      boolean headerAllowWrap,
                      double headerFontPt) {
            this(key, label, minMm, preferredMm, fixed, flexWeight,
                    allowWrap, allowShrink, visible, sensitive, maxMm,
                    explicitMin, contentMm, contentFloorMm,
                    shrinkPriority, headerMm, headerFloorMm,
                    headerAllowWrap, headerFontPt, 0);
        }
        public Column(String key, String label, double minMm,
                      double preferredMm, boolean fixed,
                      double flexWeight, boolean allowWrap,
                      boolean allowShrink, boolean visible,
                      boolean sensitive, double maxMm,
                      boolean explicitMin, double contentMm,
                      double contentFloorMm, int shrinkPriority,
                      double headerMm, double headerFloorMm,
                      boolean headerAllowWrap) {
            this(key, label, minMm, preferredMm, fixed, flexWeight,
                    allowWrap, allowShrink, visible, sensitive, maxMm,
                    explicitMin, contentMm, contentFloorMm,
                    shrinkPriority, headerMm, headerFloorMm,
                    headerAllowWrap, 0);
        }
        public Column(String key, String label, double minMm,
                      double preferredMm, boolean fixed,
                      double flexWeight, boolean allowWrap,
                      boolean allowShrink, boolean visible,
                      boolean sensitive, double maxMm,
                      boolean explicitMin, double contentMm,
                      double contentFloorMm, int shrinkPriority) {
            this(key, label, minMm, preferredMm, fixed, flexWeight,
                    allowWrap, allowShrink, visible, sensitive, maxMm,
                    explicitMin, contentMm, contentFloorMm,
                    shrinkPriority, 0, 0, allowWrap);
        }
        public Column(String key, String label, double minMm,
                      double preferredMm, boolean fixed,
                      double flexWeight, boolean allowWrap,
                      boolean allowShrink, boolean visible,
                      boolean sensitive, double maxMm,
                      boolean explicitMin) {
            this(key, label, minMm, preferredMm, fixed, flexWeight,
                    allowWrap, allowShrink, visible, sensitive, maxMm,
                    explicitMin, 0, 0, allowWrap ? 2 : 0);
        }
        public Column(String key, String label, double minMm,
                      double preferredMm, boolean fixed,
                      double flexWeight, boolean allowWrap,
                      boolean allowShrink, boolean visible,
                      boolean sensitive, double maxMm) {
            this(key, label, minMm, preferredMm, fixed, flexWeight,
                    allowWrap, allowShrink, visible, sensitive, maxMm,
                    minMm > 0);
        }

        public Column(String key, String label, double minMm,
                      double preferredMm, boolean fixed,
                      double flexWeight, boolean allowWrap,
                      boolean allowShrink, boolean visible,
                      boolean sensitive) {
            this(key, label, minMm, preferredMm, fixed, flexWeight,
                    allowWrap, allowShrink, visible, sensitive, 0,
                    minMm > 0);
        }

        public static Column legacy(String key, String label, double widthMm) {
            return new Column(key, label, 0, widthMm,
                    false, 0, true, true, true, false, 0);
        }
    }

    /** Nested column group: children are leaf keys (String) or Groups.
     *  {@code align} defaults CENTER and {@code headerWrapMode}
     *  defaults WRAP at the schema boundary when undeclared. */
    public record Group(String key, String label, List<Object> children,
                        String align, String headerWrapMode) {
        public Group(String key, String label, List<Object> children) {
            this(key, label, children, "CENTER", "WRAP");
        }
    }

    /** code + visible-column index (-1 = whole table). No label/key. */
    public record Diagnostic(String code, int columnIndex, boolean error,
                             String message) {
    }

    public record Leaf(String key, double xMm, double widthMm,
                       boolean headerWrap, int headerLines, int page,
                       double headerFontPt) {
        public Leaf(String key, double xMm, double widthMm,
                    boolean headerWrap, int headerLines, int page) {
            this(key, xMm, widthMm, headerWrap, headerLines, page, 9);
        }
    }

    /** Group header span; split pages produce one segment per page.
     *  Carries the authored align/wrap contract and the solved
     *  label line count so compiler, canvas and Pageless size the
     *  group row from one geometry. */
    public record Span(String key, String label, int depth, double xMm,
                       double widthMm, int page, String align,
                       String headerWrapMode, int headerLines,
                       double headerFontPt) {
        public Span(String key, String label, int depth, double xMm,
                    double widthMm, int page, String align,
                    String headerWrapMode, int headerLines) {
            this(key, label, depth, xMm, widthMm, page, align,
                    headerWrapMode, headerLines, 9);
        }
        public Span(String key, String label, int depth, double xMm,
                    double widthMm, int page) {
            this(key, label, depth, xMm, widthMm, page, "CENTER",
                    "WRAP", 1, 9);
        }
    }

    public record Result(boolean ok, List<Leaf> leaves, List<Span> spans,
                         List<List<String>> pages, double totalMm,
                         double usableMm, double leftoverMm,
                         boolean landscapeSuggested,
                         List<Diagnostic> diagnostics) {
        public Leaf leaf(String key) {
            for (Leaf leaf : leaves) {
                if (leaf.key().equals(key)) {
                    return leaf;
                }
            }
            return null;
        }
    }

    /** Candidate field for a dynamic column template. {@code format}
     *  drives the content-derived minimum width of the expanded leaf. */
    public record DynamicField(String key, String label, boolean sensitive,
                               String format, String type) {
        public DynamicField(String key, String label, boolean sensitive,
                            String format) {
            this(key, label, sensitive, format, null);
        }

        public DynamicField(String key, String label, boolean sensitive) {
            this(key, label, sensitive, null, null);
        }
    }

    public static final int MAX_GROUP_DEPTH = 3;
    private static final double EPS = 1e-9;
    /** Header/body print size the solver measures at, pt. Widths
     *  come from {@link ReportTextMetrics} (real DejaVu metrics),
     *  never a flat mm-per-character estimate. */
    /** Matches the compiler's default table cell font
     *  (ReportFlowLayout.DEFAULT_TABLE_FONT_PT). */
    private static final double FONT_PT = 9;
    /** Default cell padding both sides: 4pt + 4pt in mm. The solver
     *  must assume the padding the compiler actually prints. */
    public static final double DEFAULT_CELL_PADDING_MM = 8 * 25.4 / 72.0;
    private static final double CELL_PADDING_MM =
            DEFAULT_CELL_PADDING_MM;
    /** Absolute floor for a derived minimum, mm. */
    private static final double MIN_FLOOR_MM = 5;

    private ReportColumnLayout() {
    }

    /**
     * Expands one dynamic column template over dataset fields.
     * Sensitive fields and fields already bound by an explicit column
     * are excluded; the exclusion is reported as a count only, so a
     * masked field's key/label/width never leaks into layout output.
     */
    public static List<Column> expandDynamic(Column template,
                                             List<DynamicField> fields,
                                             Set<String> explicitFieldKeys,
                                             List<Diagnostic> diagnostics) {
        return expandDynamic(template, fields, explicitFieldKeys,
                diagnostics, CELL_PADDING_MM);
    }

    public static List<Column> expandDynamic(Column template,
                                             List<DynamicField> fields,
                                             Set<String> explicitFieldKeys,
                                             List<Diagnostic> diagnostics,
                                             double cellPaddingMm) {
        List<Column> out = new ArrayList<>();
        int excluded = 0;
        // Stable first-wins order: a duplicated field key in the
        // dataset (schema drift) must not spawn two columns bound to
        // the same field, and must not reorder the surviving ones.
        Set<String> seen = new HashSet<>();
        for (DynamicField field : fields) {
            if (field.key() == null || field.key().isBlank()
                    || !seen.add(field.key())
                    || field.sensitive()
                    || explicitFieldKeys.contains(field.key())) {
                excluded++;
                continue;
            }
            // A template without an authored minWidth derives each
            // leaf floor from that field's own label/format: a money
            // leaf must not inherit a text leaf's 5mm floor.
            double leafMin = template.minMm() > 0 ? template.minMm()
                    : contentMinMm(field.label(),
                            template.preferredMm(), field.format(),
                            cellPaddingMm, field.type());
            out.add(new Column(field.key(), field.label(), leafMin,
                    template.preferredMm(), template.fixed(),
                    template.flexWeight(), template.allowWrap(),
                    template.allowShrink(), template.visible(), false,
                    template.maxMm(), template.minMm() > 0, 0, 0,
                    template.allowWrap() ? 2 : 0, 0, 0,
                    template.headerAllowWrap()));
        }
        if (excluded > 0) {
            diagnostics.add(new Diagnostic("DYNAMIC_EXCLUDED", -1, false,
                    excluded + " trường không đưa vào cột động "
                            + "(đã khai riêng hoặc thuộc diện che)"));
        }
        return out;
    }

    public static Result solve(double usableMm, double landscapeUsableMm,
                               List<Column> columns, List<Group> groups,
                               OverflowPolicy policy, double quantumMm) {
        return solve(usableMm, landscapeUsableMm, columns, groups, policy,
                quantumMm, CELL_PADDING_MM);
    }

    /** @param cellPaddingMm total horizontal cell padding (both sides)
     *  the compiler will print; header wrap is estimated against the
     *  width left after padding, not the raw column width. */
    public static Result solve(double usableMm, double landscapeUsableMm,
                               List<Column> columns, List<Group> groups,
                               OverflowPolicy policy, double quantumMm,
                               double cellPaddingMm) {
        return solve(usableMm, landscapeUsableMm, columns, groups,
                policy, quantumMm, cellPaddingMm, false, FONT_PT);
    }

    public static Result solve(double usableMm, double landscapeUsableMm,
                               List<Column> columns, List<Group> groups,
                               OverflowPolicy policy, double quantumMm,
                               double cellPaddingMm,
                               boolean authoredMode) {
        return solve(usableMm, landscapeUsableMm, columns, groups,
                policy, quantumMm, cellPaddingMm, authoredMode,
                FONT_PT);
    }

    /** @param authoredMode panel-typed widths stand exactly:
     *  no derived-floor raise, no flex surplus fill; a total
     *  below usable stays leftover with a WIDTH_LEFTOVER
     *  warning (FE mirror, RETEST3 C2).
     *  @param headerFontPt size headers actually print at
     *  (table style); line estimation at the 9pt default
     *  under-counted lines for 10-11pt tables (DEV-C). */
    public static Result solve(double usableMm, double landscapeUsableMm,
                               List<Column> columns, List<Group> groups,
                               OverflowPolicy policy, double quantumMm,
                               double cellPaddingMm,
                               boolean authoredMode,
                               double headerFontPt) {
        double paddingMm = cellPaddingMm > 0 && Double.isFinite(cellPaddingMm)
                ? cellPaddingMm : CELL_PADDING_MM;
        List<Diagnostic> diagnostics = new ArrayList<>();
        double quantum = quantumMm > 0 ? quantumMm : 0.01;
        OverflowPolicy effective = policy == null
                ? OverflowPolicy.DESIGN_ERROR : policy;
        if (!(usableMm > 0) || !Double.isFinite(usableMm)) {
            diagnostics.add(new Diagnostic("USABLE_WIDTH", -1, true,
                    "Chiều rộng dùng được phải lớn hơn 0"));
            return result(false, List.of(), List.of(), List.of(), 0,
                    usableMm, false, diagnostics);
        }
        List<Column> visible = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        int hidden = 0;
        for (Column column : columns == null ? List.<Column>of() : columns) {
            if (column.key() == null || column.key().isBlank()
                    || !seenKeys.add(column.key())) {
                diagnostics.add(new Diagnostic("COLUMN_KEY", -1, true,
                        "Khoá cột trống hoặc bị trùng"));
                continue;
            }
            if (!column.visible()) {
                hidden++;
                continue;
            }
            visible.add(column);
        }
        if (hidden > 0) {
            diagnostics.add(new Diagnostic("HIDDEN_COLUMNS", -1, false,
                    hidden + " cột đang ẩn, không chiếm chiều rộng"));
        }
        if (visible.isEmpty()) {
            diagnostics.add(new Diagnostic("NO_VISIBLE_COLUMNS", -1, true,
                    "Bảng không còn cột nào hiển thị"));
            return result(false, List.of(), List.of(), List.of(), 0,
                    usableMm, false, diagnostics);
        }

        int n = visible.size();
        double[] base = new double[n];
        double[] min = new double[n];
        double[] authored = new double[n];
        boolean[] derivedRaise = new boolean[n];
        for (int i = 0; i < n; i++) {
            Column column = visible.get(i);
            double preferred = column.preferredMm();
            double minimum = column.minMm() > 0 ? column.minMm()
                    : contentMinMm(column.label(), preferred, null,
                            paddingMm);
            if (!(preferred > 0) || !Double.isFinite(preferred)
                    || !Double.isFinite(minimum) || minimum < 0
                    || column.flexWeight() < 0
                    || !Double.isFinite(column.flexWeight())) {
                diagnostics.add(new Diagnostic("COLUMN_WIDTH", i, true,
                        "Chiều rộng cột không hợp lệ"));
                preferred = Math.max(preferred, 1);
                minimum = Math.min(minimum, preferred);
            }
            if (minimum > preferred + EPS && !column.fixed()
                    && !(authoredMode && !column.explicitMin())) {
                if (column.explicitMin()) {
                    // Authored min above preferred is a design
                    // contradiction the validator must surface.
                    diagnostics.add(new Diagnostic("MIN_GT_PREFERRED",
                            i, false,
                            "Chiều rộng tối thiểu lớn hơn chiều rộng "
                                    + "ưu tiên; lấy tối thiểu làm chuẩn"));
                }
                // Derived min-content floor: raising a too-narrow
                // column to its floor is the contract, not an error.
                preferred = minimum;
            }
            if (column.fixed() && column.flexWeight() > 0) {
                diagnostics.add(new Diagnostic("FIXED_IGNORES_FLEX", i, false,
                        "Cột cố định không nhận phần rộng thừa"));
            }
            if (column.maxMm() > 0 && Double.isFinite(column.maxMm())) {
                if (minimum > column.maxMm() + EPS) {
                    diagnostics.add(new Diagnostic("MIN_GT_MAX", i, true,
                            "Chiều rộng tối thiểu lớn hơn chiều rộng "
                                    + "tối đa của cột"));
                    minimum = column.maxMm();
                }
                if (preferred > column.maxMm() + EPS) {
                    diagnostics.add(new Diagnostic("MAX_CAPS_PREFERRED", i,
                            false, "Chiều rộng ưu tiên vượt trần tối đa; "
                                    + "lấy trần làm chuẩn"));
                    preferred = column.maxMm();
                }
            } else if (column.maxMm() < 0
                    || !Double.isFinite(column.maxMm())) {
                diagnostics.add(new Diagnostic("COLUMN_WIDTH", i, true,
                        "Chiều rộng tối đa của cột không hợp lệ"));
            }
            authored[i] = column.preferredMm();
            derivedRaise[i] = !column.fixed() && !column.explicitMin()
                    && preferred > authored[i] + EPS;
            base[i] = preferred;
            min[i] = column.fixed() ? preferred
                    : Math.min(minimum, preferred);
        }
        // A derived floor raise must not turn a legacy authored
        // table that fits into a design error: under DESIGN_ERROR
        // the authored widths stand (header wraps, band grows).
        // Under a shrink policy the raise stands and shrink
        // redistributes inside the usable width instead.
        if (effective == OverflowPolicy.DESIGN_ERROR
                && sum(base) > usableMm + EPS
                && sum(authored) <= usableMm + EPS) {
            for (int i = 0; i < n; i++) {
                if (derivedRaise[i]) {
                    base[i] = authored[i];
                    min[i] = Math.min(min[i], authored[i]);
                }
            }
        }
        // Content-aware redistribution (flow IR): authored widths
        // are the design intent; measured content adjusts them at
        // the margins. Low-content columns (quantity) release
        // surplus, money/number columns expand toward their
        // widest formatted value — detail, group subtotal, grand
        // total and header already folded into contentMm by the
        // profile — with no authored-relative cap: a wizard-narrow
        // 18mm Thành tiền must reach the 21mm its 85.000.000
        // needs and the ~28mm its billion grand total needs, not
        // stop at authored x 1.35 and ellipsise in Pageless.
        // Wrapping text expands toward its p95. When the pool of
        // released width cannot fund a numeric column, width is
        // reclaimed from wrapping/one-line text down to its
        // keep-bound (see reclaimForNumeric); one extreme master
        // still cannot crush the text column, because reclaim
        // funding stops at a readable money width and any
        // remaining shortfall is a CONTENT_UNDERFUNDED warning
        // with controlled scale-font, never a silent tail cut.
        // Total is then solved inside the usable width by shrink
        // priority.
        // RETEST2-F mirror of the FE solver: authored widths that
        // fit the usable width with every column at/above its
        // content floor stand exactly; redistribution only funds
        // a below-floor column or a total past usable, and then
        // reports WIDTH_REDISTRIBUTED instead of moving silently.
        boolean keepAuthored = sum(authored) <= usableMm + EPS
                && visible.stream().allMatch(c ->
                        c.preferredMm() >= c.minMm() - 0.05
                        && c.preferredMm() >= (c.shrinkPriority() == 0
                                ? c.contentMm()
                                : c.contentFloorMm()) - 0.05
                        // DEV-C: a feasible one-line header
                        // (below the 45mm wrap cap) must also
                        // fit authored, else redistribution
                        // funds it from donors instead of the
                        // header wrapping mid-token (G2 06/07).
                        && (c.headerMm() <= 0
                                || c.headerMm() >= 45 - EPS
                                || c.preferredMm()
                                        >= c.headerMm() - 0.05)
                        && (c.headerFitMm() <= 0
                                || c.preferredMm()
                                        >= c.headerFitMm()
                                                - 0.05));
        if (keepAuthored) {
            base = authored.clone();
        }
        boolean contentAware = !keepAuthored && visible.stream()
                .anyMatch(c -> c.contentMm() > 0);
        if (contentAware) {
            double[] target = base.clone();
            for (int i = 0; i < n; i++) {
                Column column = visible.get(i);
                if (column.fixed() || column.contentMm() <= 0) {
                    continue;
                }
                double authoredWidth = base[i];
                // Numeric/date columns (shrink priority 0) carry
                // no authored-relative cap; text keeps its cap so
                // one long note cannot starve the table.
                double cap = column.shrinkPriority() == 0
                        ? usableMm * 0.8
                        : Math.min(authoredWidth
                                        * (column.allowWrap()
                                                ? 1.6 : 1.35),
                                usableMm * (column.allowWrap()
                                        ? 0.5 : 0.8));
                if (column.maxMm() > 0) {
                    cap = Math.min(cap, column.maxMm());
                }
                double headerKeep = Math.min(
                        headerKeepMm(column, authoredWidth),
                        column.maxMm() > 0 ? column.maxMm()
                                : Double.POSITIVE_INFINITY);
                double floorBound = Math.max(Math.max(
                        Math.min(Math.max(column.contentFloorMm(),
                                column.headerFloorMm()), cap),
                        Math.min(authoredWidth * 0.6, cap)),
                        headerKeep);
                target[i] = Math.max(floorBound,
                        Math.min(column.contentMm(), cap));
                min[i] = Math.min(target[i], Math.max(Math.max(
                        Math.min(Math.max(column.contentFloorMm(),
                                column.headerFloorMm()), cap),
                        column.explicitMin()
                                ? Math.min(column.minMm(), cap) : 0),
                        headerKeep));
                if (target[i] < authoredWidth) {
                    // Release surplus immediately; deficit columns
                    // are funded from the pool below.
                    base[i] = target[i];
                }
            }
            double pool = usableMm - sum(base);
            // Fund one-line headers before extreme content tails:
            // a short label such as "Số lượng" / "Tính toán" must
            // not wrap merely because a money column's maximum
            // value claimed the whole surplus first. When the pool
            // cannot fund every header, headers wrap and the
            // compiler equalises the header row height instead.
            if (pool > EPS) {
                double headerNeed = 0;
                for (int i = 0; i < n; i++) {
                    double headerTarget = Math.min(target[i],
                            visible.get(i).headerMm());
                    if (headerTarget > base[i]) {
                        headerNeed += headerTarget - base[i];
                    }
                }
                if (headerNeed > EPS) {
                    double grant = Math.min(pool, headerNeed);
                    for (int i = 0; i < n; i++) {
                        double headerTarget = Math.min(target[i],
                                visible.get(i).headerMm());
                        if (headerTarget > base[i]) {
                            base[i] += grant
                                    * (headerTarget - base[i])
                                    / headerNeed;
                        }
                    }
                    pool -= grant;
                }
            }
            if (pool > EPS) {
                for (int tier = 0; tier <= 2 && pool > EPS; tier++) {
                    double needTotal = 0;
                    for (int i = 0; i < n; i++) {
                        if (visible.get(i).shrinkPriority() == tier
                                && target[i] > base[i]) {
                            needTotal += target[i] - base[i];
                        }
                    }
                    if (needTotal <= EPS) {
                        continue;
                    }
                    double grant = Math.min(pool, needTotal);
                    for (int i = 0; i < n; i++) {
                        if (visible.get(i).shrinkPriority() == tier
                                && target[i] > base[i]) {
                            base[i] += grant * (target[i] - base[i])
                                    / needTotal;
                        }
                    }
                    pool -= grant;
                }
            }
            // A tight table (authored widths already fill the
            // usable width) releases no pool, so pool funding
            // alone left every money column at its authored
            // width. Reclaim from text instead.
            reclaimForNumeric(visible, base, target, min, authored,
                    usableMm);
            for (int i = 0; i < n; i++) {
                if (Math.abs(base[i] - authored[i]) > 0.05) {
                    diagnostics.add(new Diagnostic(
                            "WIDTH_REDISTRIBUTED", -1, false,
                            "Rộng cột đã tự điều chỉnh theo nội dung"
                                    + " vì có cột chưa đủ rộng hoặc"
                                    + " tổng vượt vùng in"));
                    break;
                }
            }
        }
        double baseTotal = sum(base);
        double minTotal = sum(min);
        double[] width = base.clone();
        double usable = usableMm;
        boolean landscapeSuggested = false;
        int[] pageOf = new int[n];
        boolean ok = diagnostics.stream().noneMatch(Diagnostic::error);

        if (baseTotal > usable + EPS && contentAware
                && effective != OverflowPolicy.SPLIT_HORIZONTAL
                && effective != OverflowPolicy.LANDSCAPE) {
            // Content redistribution outranks the authored
            // overflow policy: the data, not the canvas, decides
            // which column gives width back.
            if (!shrinkByPriority(visible, width, min, usable,
                    quantum)) {
                diagnostics.add(new Diagnostic("OVERFLOW_CONTENT", -1,
                        true,
                        "Nội dung thật vượt chiều rộng dùng được kể "
                                + "cả khi thu hẹp theo ưu tiên; không "
                                + "cắt mất đuôi số, hãy giảm cột hoặc "
                                + "xoay ngang trang"));
                ok = false;
            }
        } else if (baseTotal > usable + EPS) {
            switch (effective) {
                case DESIGN_ERROR -> {
                    diagnostics.add(new Diagnostic("OVERFLOW", -1, true,
                            "Tổng cột " + Math.round(sum(width) * 10.0) / 10.0
                                    + "mm vượt chiều rộng dùng được "
                                    + Math.round(usable * 10.0) / 10.0
                                    + "mm; thu hẹp cột, chọn khổ lớn/"
                                    + "xoay ngang hoặc chọn cách xử lý "
                                    + "tràn ở thuộc tính bảng"));
                    ok = false;
                }
                case SHRINK_PROPORTIONAL, HEADER_WRAP -> {
                    if (!shrink(visible, width, min, usable, quantum)) {
                        diagnostics.add(overflowMin());
                        ok = false;
                    }
                }
                case LANDSCAPE -> {
                    if (landscapeUsableMm >= minTotal - EPS
                            && landscapeUsableMm > usable) {
                        usable = landscapeUsableMm;
                        landscapeSuggested = true;
                        if (baseTotal > usable + EPS
                                && !shrink(visible, width, min, usable,
                                        quantum)) {
                            diagnostics.add(overflowMin());
                            ok = false;
                        }
                    } else {
                        diagnostics.add(new Diagnostic("OVERFLOW_LANDSCAPE",
                                -1, true,
                                "Xoay ngang trang vẫn không đủ chỗ cho "
                                        + "chiều rộng tối thiểu của các cột"));
                        ok = false;
                    }
                }
                case SPLIT_HORIZONTAL -> {
                    ok = split(visible, width, min, usable, pageOf,
                            diagnostics) && ok;
                }
            }
        }
        if (ok && effective != OverflowPolicy.SPLIT_HORIZONTAL) {
            double total = sum(width);
            if (total < usable - EPS) {
                if (contentAware) {
                    distributeContentSurplus(visible, width, usable);
                } else if (!authoredMode) {
                    distributeSurplus(visible, width, usable, quantum);
                } else {
                    diagnostics.add(new Diagnostic("WIDTH_LEFTOVER",
                            -1, false,
                            "Tổng rộng cột còn thừa "
                                    + Math.round((usable - total) * 10)
                                            / 10.0
                                    + "mm so với vùng in — phần thừa "
                                    + "để trống, nới cột nếu muốn "
                                    + "lấp đầy"));
                }
            }
        }

        if (contentAware) {
            // Never silent: a numeric column still narrower than
            // its widest formatted detail/group/grand/header
            // value prints scale-font (PDF/XLSX/DOCX) and must
            // scale, not ellipsise, in Pageless. Fixed columns
            // land here too: their geometry stands, the warning
            // is the designer's signal to widen or unfix.
            for (int i = 0; i < n; i++) {
                Column column = visible.get(i);
                // Header-only desired is not measured content:
                // it funds header geometry, never this warning.
                if (column.shrinkPriority() == 0
                        && !column.headerOnly()
                        && column.contentMm() > 0
                        && width[i] < column.contentMm() - 0.05) {
                    diagnostics.add(new Diagnostic(
                            "CONTENT_UNDERFUNDED", i, false,
                            "Cột số/tiền chưa đủ rộng cho giá trị "
                                    + "dài nhất (kể cả tổng nhóm và "
                                    + "tổng cộng); bản in thu nhỏ "
                                    + "chữ thay vì cắt đuôi — cân "
                                    + "nhắc nới cột, xoay ngang "
                                    + "hoặc giảm cột"));
                }
            }
        }

        double headerDemandMm = 0;
        for (Column column : visible) {
            double pt = authoredHeaderPt(column, headerFontPt);
            headerDemandMm += Math.min(45,
                    ReportTextMetrics.widthMm(
                            column.label() == null ? "" : column.label(),
                            true, pt)
                    + paddingMm
                    + ReportIntrinsicSizing.headerSafetyMm(pt));
        }
        boolean shrinkHeaders = headerDemandMm > usable + EPS;
        List<Leaf> leaves = new ArrayList<>();
        Map<String, Leaf> byKey = new LinkedHashMap<>();
        double x = 0;
        int currentPage = 0;
        for (int i = 0; i < n; i++) {
            if (pageOf[i] != currentPage) {
                currentPage = pageOf[i];
                x = 0;
            }
            Column column = visible.get(i);
            double leafHeaderPt = shrinkHeaders
                    ? fitHeaderFontPt(column.label(), width[i],
                            paddingMm,
                            authoredHeaderPt(column, headerFontPt))
                    : authoredHeaderPt(column, headerFontPt);
            int lines = headerLines(column.label(), width[i],
                    paddingMm, leafHeaderPt);
            // Header wrap is its own contract (headerWrapMode),
            // independent of the detail-cell wrapMode: a CLIP
            // header over wrapping detail cells stays one line,
            // a WRAP header over clipped detail cells still grows
            // the header row. Legacy columns default the header
            // flag to allowWrap, so old definitions are unchanged.
            boolean wrap = column.headerAllowWrap()
                    && (lines > 1 || width[i] < base[i] - EPS
                            && effective == OverflowPolicy.HEADER_WRAP);
            if (lines > 1 && !column.headerAllowWrap()) {
                diagnostics.add(new Diagnostic("HEADER_MAY_CLIP", i, false,
                        "Tiêu đề cột dài hơn chiều rộng cột và tiêu "
                                + "đề không cho phép xuống dòng"));
            }
            Leaf leaf = new Leaf(column.key(), round(x), round(width[i]),
                    wrap, column.headerAllowWrap() ? lines : 1,
                    pageOf[i], leafHeaderPt);
            leaves.add(leaf);
            byKey.put(column.key(), leaf);
            x += width[i];
        }
        List<List<String>> pages = new ArrayList<>();
        for (Leaf leaf : leaves) {
            while (pages.size() <= leaf.page()) {
                pages.add(new ArrayList<>());
            }
            pages.get(leaf.page()).add(leaf.key());
        }
        List<Span> spans = new ArrayList<>();
        if (groups != null && !groups.isEmpty()) {
            ok = buildSpans(groups, visible, byKey, spans, diagnostics,
                    paddingMm, headerFontPt) && ok;
        }
        double total = effective == OverflowPolicy.SPLIT_HORIZONTAL
                ? pages.stream().mapToDouble(page -> page.stream()
                        .mapToDouble(key -> byKey.get(key).widthMm()).sum())
                        .max().orElse(0)
                : sum(width);
        return result(ok, leaves, spans, pages, total, usable,
                landscapeSuggested, diagnostics);
    }

    private static Diagnostic overflowMin() {
        return new Diagnostic("OVERFLOW_MIN", -1, true,
                "Thu hẹp tới chiều rộng tối thiểu vẫn vượt trang; "
                        + "không cắt cột, hãy giảm cột hoặc xoay ngang");
    }

    /** Proportional shrink toward min; false when capacity is short. */
    private static boolean shrink(List<Column> visible, double[] width,
                                  double[] min, double usable,
                                  double quantum) {
        double deficit = sum(width) - usable;
        double capacity = 0;
        for (int i = 0; i < width.length; i++) {
            if (shrinkable(visible.get(i))) {
                capacity += Math.max(0, width[i] - min[i]);
            }
        }
        if (capacity < deficit - EPS) {
            return false;
        }
        double[] preferred = width.clone();
        for (int i = 0; i < width.length; i++) {
            if (!shrinkable(visible.get(i)) || capacity <= EPS) {
                continue;
            }
            double room = Math.max(0, width[i] - min[i]);
            double cut = deficit * room / capacity;
            double shrunk = Math.floor((width[i] - cut) / quantum) * quantum;
            width[i] = Math.max(min[i], shrunk);
        }
        // Quantum flooring leaves a residue gap at the right edge
        // (up to one quantum per column): hand it back, widest
        // shrink room first, never above the preferred width, so
        // the table still fills its authored width exactly.
        double residue = usable - sum(width);
        while (residue > EPS) {
            int best = -1;
            double bestRoom = EPS;
            for (int i = 0; i < width.length; i++) {
                double room = preferred[i] - width[i];
                if (shrinkable(visible.get(i)) && room > bestRoom) {
                    best = i;
                    bestRoom = room;
                }
            }
            if (best < 0) {
                break;
            }
            double add = Math.min(bestRoom,
                    Math.max(quantum, Math.floor(residue / quantum)
                            * quantum));
            add = Math.min(add, residue);
            width[best] += add;
            residue -= add;
        }
        // Min-clamping is the remaining overflow risk.
        return sum(width) <= usable + quantum;
    }

    /** Readable money width reclaim funding stops at, mm at the
     *  9pt cell default: a bold decimal grand total such as
     *  2.423.783.999,75 measures ~34mm, so 36mm funds real
     *  invoice totals at full font size. Beyond it the value
     *  scales its font (with the CONTENT_UNDERFUNDED warning)
     *  instead of crushing the text column for every other row. */
    private static final double RECLAIM_READABLE_MM = 36;

    /**
     * Funds numeric/date columns (shrink priority 0) that the
     * released-width pool could not reach, by reclaiming width
     * from wrapping text (priority 2) then one-line text (1).
     * A donor never drops below its keep-bound: its measured
     * floor, header floor, explicit minWidth, a one-line header
     * it may not wrap, or 55% of its authored width, whichever
     * is widest — so Tên hàng keeps a readable column while
     * Thành tiền/Tiền thuế/Tổng cộng reach their measured
     * detail+group+grand width. Recipients are funded
     * proportionally to their deficit, capped at the readable
     * money width (or 125% of an already-wide authored column);
     * fixed columns neither give nor receive. Total width is
     * unchanged: this is redistribution inside the usable width,
     * so header/detail/group-footer/grand-footer geometry and
     * the header row height stay shared.
     */
    /** Donor keep-bound for a feasible one-line header
     *  (FE mirror headerKeepMm): never steal below the width
     *  that prints the header on one line at the 7.5pt shrink
     *  floor; authored itself when the full-size header
     *  already exceeds authored (G2 case02 text starvation). */
    static double headerKeepMm(Column column, double authored) {
        if (column.headerFitMm() <= 0) {
            return 0;
        }
        return Math.min(authored, column.headerFitMm());
    }

    private static void reclaimForNumeric(List<Column> visible,
                                          double[] base,
                                          double[] target,
                                          double[] min,
                                          double[] authored,
                                          double usableMm) {
        int n = visible.size();
        double[] reclaimTarget = new double[n];
        boolean[] headerRecipientOf = new boolean[n];
        for (int i = 0; i < n; i++) {
            Column column = visible.get(i);
            // DEV-C: a wrapping-text column whose feasible
            // one-line header (<45mm cap) is underfunded is a
            // reclaim recipient for the header width only, so
            // "Khach hang" does not wrap mid-token while a
            // donor column holds surplus (G2 case06).
            boolean headerRecipient = column.shrinkPriority() != 0
                    && ((column.headerMm() > base[i] + EPS
                            && column.headerMm() < 45 - EPS)
                            || column.headerFitMm()
                                    > base[i] + EPS);
            if (column.fixed() || (column.shrinkPriority() != 0
                    && !headerRecipient)
                    || column.contentMm() <= 0) {
                reclaimTarget[i] = base[i];
                continue;
            }
            headerRecipientOf[i] = headerRecipient;
            if (headerRecipient) {
                reclaimTarget[i] = Math.min(Math.max(
                        column.headerMm() < 45 - EPS
                                ? column.headerMm() : 0,
                        column.headerFitMm()), usableMm * 0.8);
                if (column.maxMm() > 0) {
                    reclaimTarget[i] = Math.min(reclaimTarget[i],
                            column.maxMm());
                }
                continue;
            }
            // Feasible one-line header exempt from readable cap
            // (FE mirror): safety margin at 10pt put case07
            // header at 36.2mm, cap left it wrapping.
            double cap = Math.max(RECLAIM_READABLE_MM,
                    Math.max(authored[i] * 1.25, Math.max(
                            Math.min(column.headerMm(), 45),
                            column.headerFitMm())));
            if (column.maxMm() > 0) {
                cap = Math.min(cap, column.maxMm());
            }
            // Reclaim only when it can reach full size: an
            // extreme value wider than the readable cap scales
            // its font either way, so taking text width for it
            // would crush Tên hàng without making the money
            // readable. Pool funding above still applies.
            reclaimTarget[i] = column.contentMm() <= cap + EPS
                    ? Math.min(target[i],
                            Math.min(cap, usableMm * 0.8))
                    : base[i];
        }
        // Money first (FE mirror) only under overflow: hard
        // mins exceed usable while money desired + text floors
        // fit; feasible tables keep mixed proportional reclaim.
        double minSum = 0;
        double moneyDesired = 0;
        double otherFloor = 0;
        for (int i = 0; i < n; i++) {
            Column column = visible.get(i);
            minSum += min[i];
            if (column.shrinkPriority() == 0) {
                moneyDesired += target[i];
            } else {
                otherFloor += Math.max(column.contentFloorMm(),
                        Math.max(column.headerFloorMm(),
                                column.explicitMin()
                                        ? column.minMm() : 0));
            }
        }
        boolean overflowMins = minSum > usableMm + EPS
                && moneyDesired + otherFloor <= usableMm + EPS;
        if (overflowMins) {
            for (int i = 0; i < n; i++) {
                Column column = visible.get(i);
                if (column.shrinkPriority() == 2
                        && !column.fixed()) {
                    min[i] = Math.min(min[i], Math.max(
                            column.contentFloorMm(), Math.max(
                                    column.headerFloorMm(),
                                    column.explicitMin()
                                            ? column.minMm() : 0)));
                }
            }
        }
        for (int phase = overflowMins ? 0 : 2;
                phase <= (overflowMins ? 1 : 2); phase++) {
        for (int tier = 2; tier >= 1; tier--) {
            double deficitTotal = 0;
            for (int i = 0; i < n; i++) {
                if (phase <= 1 && (phase == 0) == headerRecipientOf[i]) {
                    continue;
                }
                deficitTotal += Math.max(0,
                        reclaimTarget[i] - base[i]);
            }
            if (deficitTotal <= EPS) {
                continue;
            }
            double[] keep = new double[n];
            double roomTotal = 0;
            for (int i = 0; i < n; i++) {
                Column column = visible.get(i);
                if (column.fixed() || !column.allowShrink()
                        || column.shrinkPriority() != tier) {
                    keep[i] = base[i];
                    continue;
                }
                // 55% of authored, capped: a very wide text
                // column (102mm Tên hàng on A4) can give more
                // than 45% and still stay the widest column.
                keep[i] = Math.max(min[i], Math.max(
                        column.headerFloorMm(), Math.max(
                                Math.min(40, authored[i] * 0.55),
                                // Money phase (FE mirror): wrappable
                                // header keep does not outrank money.
                                phase == 0 && overflowMins ? 0
                                        : headerKeepMm(column,
                                                authored[i]))));
                if (column.explicitMin()) {
                    keep[i] = Math.max(keep[i], column.minMm());
                }
                if (!column.headerAllowWrap()) {
                    keep[i] = Math.max(keep[i], column.headerMm());
                }
                roomTotal += Math.max(0, base[i] - keep[i]);
            }
            if (roomTotal <= EPS) {
                continue;
            }
            double grant = Math.min(deficitTotal, roomTotal);
            for (int i = 0; i < n; i++) {
                if (phase <= 1 && (phase == 0) == headerRecipientOf[i]) {
                    continue;
                }
                double deficit = Math.max(0,
                        reclaimTarget[i] - base[i]);
                if (deficit > EPS) {
                    base[i] += grant * deficit / deficitTotal;
                }
            }
            for (int i = 0; i < n; i++) {
                double room = Math.max(0, base[i] - keep[i]);
                if (room > EPS
                        && visible.get(i).shrinkPriority() == tier) {
                    base[i] -= grant * room / roomTotal;
                }
            }
        }
        }
    }

    /**
     * Tiered shrink for content-aware solving: wrapping text
     * (priority 2) gives width back first, one-line text (1)
     * next, formatted numbers/dates (0) last and never below
     * their scale-font floor. Within a tier the cut is
     * proportional to shrink room.
     */
    private static boolean shrinkByPriority(List<Column> visible,
                                            double[] width,
                                            double[] min,
                                            double usable,
                                            double quantum) {
        for (int tier = 2; tier >= 0; tier--) {
            double deficit = sum(width) - usable;
            if (deficit <= EPS) {
                return true;
            }
            double capacity = 0;
            for (int i = 0; i < width.length; i++) {
                if (shrinkable(visible.get(i))
                        && visible.get(i).shrinkPriority() == tier) {
                    capacity += Math.max(0, width[i] - min[i]);
                }
            }
            if (capacity <= EPS) {
                continue;
            }
            double cutTotal = Math.min(deficit, capacity);
            for (int i = 0; i < width.length; i++) {
                if (!shrinkable(visible.get(i))
                        || visible.get(i).shrinkPriority() != tier) {
                    continue;
                }
                double room = Math.max(0, width[i] - min[i]);
                double cut = cutTotal * room / capacity;
                width[i] = Math.max(min[i],
                        Math.floor((width[i] - cut) / quantum)
                                * quantum);
            }
        }
        return sum(width) <= usable + quantum;
    }

    /** Surplus after content solving goes to wrapping text first
     *  (it converts width into fewer wrapped lines), then to any
     *  non-fixed column below its ceiling. */
    private static void distributeContentSurplus(
            List<Column> visible, double[] width, double usable) {
        for (int tier = 2; tier >= 0; tier--) {
            double surplus = usable - sum(width);
            if (surplus <= EPS) {
                return;
            }
            double weight = 0;
            for (int i = 0; i < width.length; i++) {
                Column column = visible.get(i);
                if (!column.fixed()
                        && column.shrinkPriority() == tier
                        && roomToMax(column, width[i]) > EPS) {
                    weight += Math.max(width[i], 1);
                }
            }
            if (weight <= EPS) {
                continue;
            }
            for (int i = 0; i < width.length; i++) {
                Column column = visible.get(i);
                if (column.fixed()
                        || column.shrinkPriority() != tier) {
                    continue;
                }
                double share = surplus * Math.max(width[i], 1)
                        / weight;
                width[i] += Math.min(roomToMax(column, width[i]),
                        share);
            }
        }
    }

    private static boolean shrinkable(Column column) {
        return !column.fixed() && column.allowShrink();
    }

    /** Flex columns absorb surplus up to their maxWidth ceiling;
     *  the last uncapped flex column takes the rounding residue so
     *  the total equals the usable width (to the quantum) when
     *  capacity allows. Surplus nobody may take stays as leftover,
     *  never forced into a capped column. */
    private static void distributeSurplus(List<Column> visible,
                                          double[] width, double usable,
                                          double quantum) {
        double target = Math.floor(usable / quantum) * quantum;
        for (int round = 0; round <= width.length; round++) {
            if (target - sum(width) <= EPS) {
                return;
            }
            double surplus = usable - sum(width);
            List<Integer> flex = new ArrayList<>();
            double weightTotal = 0;
            for (int i = 0; i < width.length; i++) {
                Column column = visible.get(i);
                if (!column.fixed() && column.flexWeight() > 0
                        && roomToMax(column, width[i]) > EPS) {
                    flex.add(i);
                    weightTotal += column.flexWeight();
                }
            }
            if (flex.isEmpty() || weightTotal <= EPS) {
                return;
            }
            boolean cappedAny = false;
            for (int f = 0; f < flex.size(); f++) {
                int i = flex.get(f);
                double room = roomToMax(visible.get(i), width[i]);
                double share = surplus * visible.get(i).flexWeight()
                        / weightTotal;
                double add;
                if (f == flex.size() - 1) {
                    // Residue method: last flex lands the total on
                    // the quantum target, unless its ceiling binds.
                    add = Math.min(room, target - sum(width));
                    if (room < target - sum(width) - EPS) {
                        cappedAny = true;
                    }
                } else {
                    add = Math.min(room,
                            Math.floor(share / quantum) * quantum);
                    if (room < share - EPS) {
                        cappedAny = true;
                    }
                }
                width[i] += Math.max(0, add);
            }
            if (!cappedAny) {
                return;
            }
        }
    }

    private static double roomToMax(Column column, double width) {
        return column.maxMm() > 0
                ? Math.max(0, column.maxMm() - width)
                : Double.POSITIVE_INFINITY;
    }

    /** Greedy horizontal pages; a lone over-wide column shrinks to fit
     *  only when it allows shrink and its min fits, else error. */
    private static boolean split(List<Column> visible, double[] width,
                                 double[] min, double usable, int[] pageOf,
                                 List<Diagnostic> diagnostics) {
        boolean ok = true;
        int page = 0;
        double used = 0;
        for (int i = 0; i < width.length; i++) {
            if (width[i] > usable + EPS) {
                if (shrinkable(visible.get(i)) && min[i] <= usable + EPS) {
                    width[i] = usable;
                } else {
                    diagnostics.add(new Diagnostic("OVERFLOW_COLUMN", i,
                            true, "Một cột rộng hơn trang và không thu "
                                    + "hẹp được; không cắt cột"));
                    ok = false;
                }
            }
            if (used > 0 && used + width[i] > usable + EPS) {
                page++;
                used = 0;
            }
            pageOf[i] = page;
            used += width[i];
        }
        return ok;
    }

    private static boolean buildSpans(List<Group> groups,
                                      List<Column> visible,
                                      Map<String, Leaf> byKey,
                                      List<Span> spans,
                                      List<Diagnostic> diagnostics,
                                      double paddingMm,
                                      double headerFontPt) {
        Map<String, Integer> order = new LinkedHashMap<>();
        for (int i = 0; i < visible.size(); i++) {
            order.put(visible.get(i).key(), i);
        }
        Set<String> groupedLeaves = new HashSet<>();
        Set<String> groupKeys = new HashSet<>();
        boolean ok = true;
        for (Group group : groups) {
            ok = span(group, 0, order, byKey, groupedLeaves, groupKeys,
                    spans, diagnostics, paddingMm, headerFontPt) && ok;
        }
        return ok;
    }

    private static boolean span(Group group, int depth,
                                Map<String, Integer> order,
                                Map<String, Leaf> byKey,
                                Set<String> groupedLeaves,
                                Set<String> groupKeys, List<Span> spans,
                                List<Diagnostic> diagnostics,
                                double paddingMm,
                                double headerFontPt) {
        if (depth >= MAX_GROUP_DEPTH) {
            diagnostics.add(new Diagnostic("GROUP_DEPTH", -1, true,
                    "Nhóm cột lồng quá " + MAX_GROUP_DEPTH + " cấp"));
            return false;
        }
        if (group.key() == null || group.key().isBlank()
                || !groupKeys.add(group.key())) {
            diagnostics.add(new Diagnostic("GROUP_KEY", -1, true,
                    "Khoá nhóm cột trống hoặc bị trùng"));
            return false;
        }
        List<String> leaves = new ArrayList<>();
        // Duplicate detection is per subtree: a leaf legitimately
        // appears in both a group and its nested subgroup, but never
        // twice inside one subtree or in two top-level groups.
        boolean ok = collectLeaves(group, order, new HashSet<>(), leaves,
                diagnostics);
        if (depth == 0) {
            for (String leaf : leaves) {
                if (!groupedLeaves.add(leaf)) {
                    diagnostics.add(new Diagnostic("GROUP_LEAF_DUPLICATE",
                            -1, true, "Một cột thuộc nhiều nhóm cột"));
                    ok = false;
                }
            }
        }
        // Contiguity in visible order keeps header spans rectangular.
        for (int i = 1; i < leaves.size(); i++) {
            if (order.get(leaves.get(i)) != order.get(leaves.get(i - 1)) + 1) {
                diagnostics.add(new Diagnostic("GROUP_NOT_CONTIGUOUS", -1,
                        true, "Cột trong một nhóm phải nằm kề nhau"));
                ok = false;
                break;
            }
        }
        for (Object child : group.children() == null
                ? List.of() : group.children()) {
            if (child instanceof Group nested) {
                ok = span(nested, depth + 1, order, byKey, groupedLeaves,
                        groupKeys, spans, diagnostics, paddingMm,
                        headerFontPt) && ok;
            }
        }
        if (!leaves.isEmpty() && ok) {
            int page = -1;
            double startX = 0;
            double spanWidth = 0;
            for (String key : leaves) {
                Leaf leaf = byKey.get(key);
                if (leaf.page() != page) {
                    if (page >= 0) {
                        spans.add(spanOf(group, depth, startX, spanWidth,
                                page, paddingMm, spanHeaderPt(
                                        leaves, byKey, headerFontPt)));
                    }
                    page = leaf.page();
                    startX = leaf.xMm();
                    spanWidth = 0;
                }
                spanWidth += leaf.widthMm();
            }
            spans.add(spanOf(group, depth, startX, spanWidth, page,
                    paddingMm, spanHeaderPt(leaves, byKey,
                            headerFontPt)));
        }
        return ok;
    }

    /** One span segment with the group's align/wrap contract; only
     *  a WRAP group label grows its row, CLIP/ELLIPSIS/SCALE_FONT
     *  stay one line like leaf headers. */
    private static Span spanOf(Group group, int depth, double startX,
                               double spanWidth, int page,
                               double paddingMm, double headerFontPt) {
        String mode = group.headerWrapMode() == null
                ? "WRAP" : group.headerWrapMode();
        double effectivePt = "WRAP".equals(mode)
                ? fitHeaderFontPt(group.label(), spanWidth, paddingMm,
                        headerFontPt)
                : headerFontPt;
        int lines = "WRAP".equals(mode)
                ? headerLines(group.label(), spanWidth, paddingMm,
                        effectivePt) : 1;
        return new Span(group.key(), group.label(), depth,
                round(startX), round(spanWidth), page,
                group.align() == null ? "CENTER" : group.align(),
                mode, lines, effectivePt);
    }

    private static boolean collectLeaves(Group group,
                                         Map<String, Integer> order,
                                         Set<String> groupedLeaves,
                                         List<String> leaves,
                                         List<Diagnostic> diagnostics) {
        boolean ok = true;
        for (Object child : group.children() == null
                ? List.of() : group.children()) {
            if (child instanceof String key) {
                if (!order.containsKey(key)) {
                    // Hidden/unknown/dynamic-template leaf: design
                    // error, never a silently dropped group header.
                    // No key echoed back (may name a masked field).
                    diagnostics.add(new Diagnostic("GROUP_LEAF", -1, true,
                            "Nhóm cột chứa cột không hiển thị, cột mẫu "
                                    + "động hoặc cột không tồn tại"));
                    continue;
                }
                if (!groupedLeaves.add(key)) {
                    diagnostics.add(new Diagnostic("GROUP_LEAF_DUPLICATE",
                            -1, true, "Một cột thuộc nhiều nhóm cột"));
                    ok = false;
                    continue;
                }
                leaves.add(key);
            } else if (child instanceof Group nested) {
                ok = collectLeaves(nested, order, groupedLeaves, leaves,
                        diagnostics) && ok;
            } else {
                diagnostics.add(new Diagnostic("GROUP_CHILD", -1, true,
                        "Phần tử nhóm cột không hợp lệ"));
                ok = false;
            }
        }
        leaves.sort((a, b) -> Integer.compare(order.get(a), order.get(b)));
        return ok;
    }

    static double authoredHeaderPt(Column column, double fallbackPt) {
        double pt = column.headerFontPt() > 0
                ? column.headerFontPt() : fallbackPt;
        return Math.max(6, Math.min(24, pt));
    }

    private static double spanHeaderPt(List<String> leaves,
                                       Map<String, Leaf> byKey,
                                       double fallbackPt) {
        double pt = 0;
        for (String key : leaves) {
            Leaf leaf = byKey.get(key);
            if (leaf != null) {
                pt = Math.max(pt, leaf.headerFontPt());
            }
        }
        return pt > 0 ? pt : fallbackPt;
    }

    /** Mirror of FE fitHeaderFontPt: shrink a wrapping header to
     *  one line, never below 7.5pt, never when floor wraps. */
    public static double fitHeaderFontPt(String label, double widthMm,
                                         double paddingMm,
                                         double authoredPt) {
        if (authoredPt <= 7.5 || label == null || label.isBlank()
                || headerLines(label, widthMm, paddingMm,
                        authoredPt) <= 1) {
            return authoredPt;
        }
        double textMm = ReportTextMetrics.widthMm(label, true,
                authoredPt);
        if (!(textMm > 0)) {
            return authoredPt;
        }
        double available = widthMm - paddingMm
                - ReportIntrinsicSizing.headerSafetyMm(authoredPt);
        double fitted = Math.max(7.5, Math.floor(
                authoredPt * available / textMm * 10) / 10);
        if (fitted < authoredPt
                && headerLines(label, widthMm, paddingMm, fitted) <= 1) {
            return fitted;
        }
        // Mirror of FE: shed a header line when one line is
        // unreachable but the 7.5pt floor wraps fewer lines
        // than the authored size (3 -> 2); shrink only as far
        // as the line drop needs, never below the floor.
        int authoredLines = headerLines(label, widthMm, paddingMm,
                authoredPt);
        if (authoredLines >= 3
                && headerLines(label, widthMm, paddingMm, 7.5) <= 2) {
            for (double pt = Math.floor((authoredPt - 0.1) * 10) / 10;
                    pt >= 7.5; pt = Math.round((pt - 0.1) * 10) / 10) {
                if (headerLines(label, widthMm, paddingMm, pt)
                        < authoredLines) {
                    return pt;
                }
            }
        }
        return authoredPt;
    }

    /** Header line estimate with word-boundary wrapping (the way the
     *  renderer breaks): greedy words per line, a word wider than the
     *  cell breaks by character, explicit newlines force a line.
     *  Combining marks (Vietnamese tones) add no advance width. */
    public static int headerLines(String label, double widthMm) {
        return headerLines(label, widthMm, CELL_PADDING_MM);
    }

    public static int headerLines(String label, double widthMm,
                                  double cellPaddingMm) {
        return headerLines(label, widthMm, cellPaddingMm, FONT_PT);
    }

    public static int headerLines(String label, double widthMm,
                                  double cellPaddingMm,
                                  double headerFontPt) {
        if (label == null || label.isBlank()) {
            return 1;
        }
        // Border pens + pt rounding: an exact-fit label wraps in
        // print, so line estimation keeps the same safety margin
        // the intrinsic sizer funds.
        double available = Math.max(1, widthMm - cellPaddingMm
                - ReportIntrinsicSizing.headerSafetyMm(
                        headerFontPt));
        int lines = 0;
        for (String paragraph : Normalizer.normalize(label,
                Normalizer.Form.NFC).split("\\n", -1)) {
            lines += paragraphLines(paragraph, available,
                    headerFontPt);
        }
        return Math.max(1, lines);
    }

    private static int paragraphLines(String paragraph,
                                      double available,
                                      double headerFontPt) {
        String plain = paragraph.trim();
        if (plain.isEmpty()) {
            return 1;
        }
        int lines = 1;
        double lineMm = 0;
        double spaceMm = ReportTextMetrics.widthMm(" ", true,
                headerFontPt);
        for (String word : plain.split("\\s+")) {
            double wordMm = ReportTextMetrics.widthMm(word, true,
                    headerFontPt);
            if (wordMm > available + EPS) {
                // Long unbreakable token: break by measured
                // characters, the way the renderer breaks it.
                if (lineMm > 0) {
                    lines++;
                    lineMm = 0;
                }
                int[] cps = word.codePoints().toArray();
                int i = 0;
                while (i < cps.length) {
                    double takeMm = 0;
                    int take = 0;
                    while (i + take < cps.length) {
                        String ch = new String(cps, i + take, 1);
                        double chMm = ReportTextMetrics.widthMm(
                                ch, true, headerFontPt);
                        if (take > 0 && takeMm + chMm > available + EPS) {
                            break;
                        }
                        takeMm += chMm;
                        take++;
                    }
                    i += Math.max(1, take);
                    if (i < cps.length) {
                        lines++;
                    } else {
                        lineMm = takeMm;
                    }
                }
                continue;
            }
            double needed = lineMm == 0 ? wordMm
                    : lineMm + spaceMm + wordMm;
            if (needed > available + EPS) {
                lines++;
                lineMm = wordMm;
            } else {
                lineMm = needed;
            }
        }
        return lines;
    }

    /**
     * Min-content floor when the author declared no minWidth: the
     * header's longest word and a representative formatted value,
     * both measured with real font metrics, plus the cell padding
     * print will use. The floor is a real minimum (CSS table
     * min-content semantics): {@link #solve} raises a narrower
     * authored column to it and shrink/flex redistributes, unless
     * the column is fixed or carries an explicit minWidth. The old
     * cap at the preferred width is what let narrow quantity/money
     * columns stay broken in print.
     */
    public static double contentMinMm(String label, double preferredMm,
                                      String format, double cellPaddingMm) {
        return contentMinMm(label, preferredMm, format, cellPaddingMm,
                null);
    }

    public static double contentMinMm(String label, double preferredMm,
                                      String format, double cellPaddingMm,
                                      String fieldType) {
        double padding = cellPaddingMm > 0 ? cellPaddingMm
                : CELL_PADDING_MM;
        double longestWordMm = 0;
        if (label != null) {
            for (String word : Normalizer.normalize(label,
                    Normalizer.Form.NFC).split("\\s+")) {
                longestWordMm = Math.max(longestWordMm,
                        ReportTextMetrics.widthMm(word, true, FONT_PT));
            }
        }
        double needed = longestWordMm + padding;
        String sample = formatSample(format, fieldType);
        if (sample != null) {
            needed = Math.max(needed, ReportTextMetrics.widthMm(
                    sample, false, FONT_PT) + padding);
        }
        double floor = Math.max(MIN_FLOOR_MM, Math.min(45, needed));
        return Math.round(floor * 10.0) / 10.0;
    }

    /** Representative formatted value flooring a column, mirror of
     *  the frontend formatSample table. */
    public static String formatSample(String format, String fieldType) {
        if (format != null) {
            String sample = switch (format) {
                case "#,##0" -> "12.345.678";
                case "#,##0.00" -> "12.345,67";
                case "#,##0.##" -> "1.234,56";
                case "0.00%" -> "100,00%";
                case "0.0%" -> "100,0%";
                case "dd/MM/yyyy" -> "25/12/2026";
                case "yyyy-MM-dd" -> "2026-12-25";
                case "dd/MM/yyyy HH:mm" -> "25/12/2026 23:59";
                case "dd/MM/yyyy HH:mm:ss" -> "25/12/2026 23:59:59";
                case "HH:mm" -> "23:59";
                default -> null;
            };
            if (sample != null) {
                return sample;
            }
            if (format.contains("₫")) {
                return "12.345.678 ₫";
            }
            if (format.contains("đ")) {
                return "12.345.678 đ";
            }
            if (format.contains("%")) {
                return "100,00%";
            }
            if (format.contains("#")) {
                return "12.345.678";
            }
            return null;
        }
        return switch (fieldType == null ? "" : fieldType) {
            case "MONEY" -> "12.345.678";
            case "NUMBER" -> "1.234,56";
            case "DATE" -> "25/12/2026";
            case "DATETIME" -> "25/12/2026 23:59";
            case "BOOLEAN" -> "Không";
            default -> null;
        };
    }

    /** Measured width of a text at print size, for ellipsis and
     *  other layout decisions that must match the renderer. */
    public static double textWidthMm(String text, boolean bold) {
        return ReportTextMetrics.widthMm(text, bold, FONT_PT);
    }

    private static Result result(boolean ok, List<Leaf> leaves,
                                 List<Span> spans,
                                 List<List<String>> pages, double total,
                                 double usable, boolean landscape,
                                 List<Diagnostic> diagnostics) {
        return new Result(ok, List.copyOf(leaves), List.copyOf(spans),
                pages.stream().map(List::copyOf).toList(), round(total),
                round(usable), round(Math.max(0, usable - total)),
                landscape, List.copyOf(diagnostics));
    }

    private static double sum(double[] values) {
        double total = 0;
        for (double value : values) {
            total += value;
        }
        return total;
    }

    private static double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }
}
