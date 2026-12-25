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
     *  the authored {@code width} at the schema boundary. */
    public record Column(String key, String label, double minMm,
                         double preferredMm, boolean fixed,
                         double flexWeight, boolean allowWrap,
                         boolean allowShrink, boolean visible,
                         boolean sensitive) {
        public static Column legacy(String key, String label, double widthMm) {
            return new Column(key, label, Math.min(widthMm, 5), widthMm,
                    false, 0, true, true, true, false);
        }
    }

    /** Nested column group: children are leaf keys (String) or Groups. */
    public record Group(String key, String label, List<Object> children) {
    }

    /** code + visible-column index (-1 = whole table). No label/key. */
    public record Diagnostic(String code, int columnIndex, boolean error,
                             String message) {
    }

    public record Leaf(String key, double xMm, double widthMm,
                       boolean headerWrap, int headerLines, int page) {
    }

    /** Group header span; split pages produce one segment per page. */
    public record Span(String key, String label, int depth, double xMm,
                       double widthMm, int page) {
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

    /** Candidate field for a dynamic column template. */
    public record DynamicField(String key, String label, boolean sensitive) {
    }

    public static final int MAX_GROUP_DEPTH = 3;
    private static final double EPS = 1e-9;
    /** Average glyph advance at 10pt, mm; header-line estimate only. */
    private static final double CHAR_MM = 1.9;
    private static final double CELL_PADDING_MM = 2.0;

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
            out.add(new Column(field.key(), field.label(), template.minMm(),
                    template.preferredMm(), template.fixed(),
                    template.flexWeight(), template.allowWrap(),
                    template.allowShrink(), template.visible(), false));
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
        for (int i = 0; i < n; i++) {
            Column column = visible.get(i);
            double preferred = column.preferredMm();
            double minimum = column.minMm() > 0 ? column.minMm()
                    : Math.min(preferred, 5);
            if (!(preferred > 0) || !Double.isFinite(preferred)
                    || !Double.isFinite(minimum) || minimum < 0
                    || column.flexWeight() < 0
                    || !Double.isFinite(column.flexWeight())) {
                diagnostics.add(new Diagnostic("COLUMN_WIDTH", i, true,
                        "Chiều rộng cột không hợp lệ"));
                preferred = Math.max(preferred, 1);
                minimum = Math.min(minimum, preferred);
            }
            if (minimum > preferred + EPS) {
                diagnostics.add(new Diagnostic("MIN_GT_PREFERRED", i, false,
                        "Chiều rộng tối thiểu lớn hơn chiều rộng ưu tiên; "
                                + "lấy tối thiểu làm chuẩn"));
                preferred = minimum;
            }
            if (column.fixed() && column.flexWeight() > 0) {
                diagnostics.add(new Diagnostic("FIXED_IGNORES_FLEX", i, false,
                        "Cột cố định không nhận phần rộng thừa"));
            }
            base[i] = preferred;
            min[i] = column.fixed() ? preferred : minimum;
        }
        double baseTotal = sum(base);
        double minTotal = sum(min);
        double[] width = base.clone();
        double usable = usableMm;
        boolean landscapeSuggested = false;
        int[] pageOf = new int[n];
        boolean ok = diagnostics.stream().noneMatch(Diagnostic::error);

        if (baseTotal > usable + EPS) {
            switch (effective) {
                case DESIGN_ERROR -> {
                    diagnostics.add(new Diagnostic("OVERFLOW", -1, true,
                            "Tổng cột vượt chiều rộng dùng được; "
                                    + "sửa thiết kế hoặc chọn cách xử lý tràn"));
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
                distributeSurplus(visible, width, usable, quantum);
            }
        }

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
            int lines = headerLines(column.label(), width[i]);
            boolean wrap = column.allowWrap()
                    && (lines > 1 || width[i] < base[i] - EPS
                            && effective == OverflowPolicy.HEADER_WRAP);
            if (lines > 1 && !column.allowWrap()) {
                diagnostics.add(new Diagnostic("HEADER_MAY_CLIP", i, false,
                        "Tiêu đề cột dài hơn chiều rộng cột và cột "
                                + "không cho phép xuống dòng"));
            }
            Leaf leaf = new Leaf(column.key(), round(x), round(width[i]),
                    wrap, column.allowWrap() ? lines : 1, pageOf[i]);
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
            ok = buildSpans(groups, visible, byKey, spans, diagnostics) && ok;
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
        for (int i = 0; i < width.length; i++) {
            if (!shrinkable(visible.get(i)) || capacity <= EPS) {
                continue;
            }
            double room = Math.max(0, width[i] - min[i]);
            double cut = deficit * room / capacity;
            double shrunk = Math.floor((width[i] - cut) / quantum) * quantum;
            width[i] = Math.max(min[i], shrunk);
        }
        // Flooring can only help the total; min-clamping is the risk.
        return sum(width) <= usable + quantum;
    }

    private static boolean shrinkable(Column column) {
        return !column.fixed() && column.allowShrink();
    }

    /** Flex columns absorb surplus; last flex takes rounding residue. */
    private static void distributeSurplus(List<Column> visible,
                                          double[] width, double usable,
                                          double quantum) {
        List<Integer> flex = new ArrayList<>();
        double weightTotal = 0;
        for (int i = 0; i < width.length; i++) {
            Column column = visible.get(i);
            if (!column.fixed() && column.flexWeight() > 0) {
                flex.add(i);
                weightTotal += column.flexWeight();
            }
        }
        if (flex.isEmpty() || weightTotal <= EPS) {
            return;
        }
        double surplus = usable - sum(width);
        double target = Math.floor(usable / quantum) * quantum;
        for (int f = 0; f < flex.size(); f++) {
            int i = flex.get(f);
            if (f == flex.size() - 1) {
                width[i] = target - (sum(width) - width[i]);
            } else {
                double share = surplus * visible.get(i).flexWeight()
                        / weightTotal;
                width[i] += Math.floor(share / quantum) * quantum;
            }
        }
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
                                      List<Diagnostic> diagnostics) {
        Map<String, Integer> order = new LinkedHashMap<>();
        for (int i = 0; i < visible.size(); i++) {
            order.put(visible.get(i).key(), i);
        }
        Set<String> groupedLeaves = new HashSet<>();
        Set<String> groupKeys = new HashSet<>();
        boolean ok = true;
        for (Group group : groups) {
            ok = span(group, 0, order, byKey, groupedLeaves, groupKeys,
                    spans, diagnostics) && ok;
        }
        return ok;
    }

    private static boolean span(Group group, int depth,
                                Map<String, Integer> order,
                                Map<String, Leaf> byKey,
                                Set<String> groupedLeaves,
                                Set<String> groupKeys, List<Span> spans,
                                List<Diagnostic> diagnostics) {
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
                        groupKeys, spans, diagnostics) && ok;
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
                        spans.add(new Span(group.key(), group.label(), depth,
                                round(startX), round(spanWidth), page));
                    }
                    page = leaf.page();
                    startX = leaf.xMm();
                    spanWidth = 0;
                }
                spanWidth += leaf.widthMm();
            }
            spans.add(new Span(group.key(), group.label(), depth,
                    round(startX), round(spanWidth), page));
        }
        return ok;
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

    /** Header line estimate; combining marks (Vietnamese tones) add
     *  no advance width, so they are stripped before counting. */
    public static int headerLines(String label, double widthMm) {
        if (label == null || label.isBlank()) {
            return 1;
        }
        String plain = Normalizer.normalize(label, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        double textMm = plain.codePointCount(0, plain.length()) * CHAR_MM;
        double available = Math.max(1, widthMm - CELL_PADDING_MM);
        return Math.max(1, (int) Math.ceil(textMm / available - EPS));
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
