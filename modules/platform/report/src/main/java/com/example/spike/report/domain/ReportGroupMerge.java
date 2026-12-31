package com.example.spike.report.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import net.sf.jasperreports.engine.JRPrintElement;
import net.sf.jasperreports.engine.JRPrintFrame;
import net.sf.jasperreports.engine.JRPrintPage;
import net.sf.jasperreports.engine.JRPrintText;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.base.JRBasePrintText;

/**
 * Group display modes (2026-12-26): a group is either
 * {@code MASTER_DETAIL} (the default: authored GROUP_HEADER master
 * block, detail rows, GROUP_FOOTER with Cộng before Ghi chú) or
 * {@code MERGE_ROWS} (no master block; every detail row of the group
 * shares one vertically merged cell in the merge columns, typically
 * Tên hàng, while the other columns stay ordinary detail cells).
 *
 * <p>Contract: {@code groups[].displayMode} plus
 * {@code groups[].mergeColumnKeys[]}. When mergeColumnKeys is absent
 * the merge column defaults to the table column bound directly to
 * the group field. The validator fail-closes unknown modes, merge
 * columns that do not exist, do not bind the group field, or bind a
 * sensitive field.
 *
 * <p>Multilevel (2026-12-26): any level may merge and levels may
 * mix with MASTER_DETAIL. A merge segment spans one innermost
 * run and never crosses a deeper master header / Cộng / Ghi chú
 * row or a page break; the next segment of the same run reprints
 * the value with a "(tiếp)" continuation suffix. One column may
 * be claimed by only one merge group (validator fail-closed).
 *
 * <p>Rendering is three cooperating layers, because Jasper has no
 * native row-span detail cell:
 * <ol>
 *   <li>rows are stable-sorted group-field first before fill, so
 *       non-contiguous equal values (Tên hàng lặp không liên tục)
 *       coalesce into one group; declared dataset sort becomes the
 *       within-group order;</li>
 *   <li>the compiler marks merge cells printRepeatedValues=false
 *       with no top/bottom pen and tags table cells by key
 *       (merge:/detail:/thead:/tfoot:/gsubtotal:);</li>
 *   <li>{@link #applyToPrint} stretches each merge anchor over its
 *       detail rows on the page (true visual rowspan, vertically
 *       centred, XLSX mergeCell / DOCX vMerge from the tall
 *       element) and re-prints the value with a "(tiếp)" suffix
 *       when a group continues on the next page, so a continuation
 *       page never shows a blank merged cell under a repeated
 *       column header.</li>
 * </ol>
 */
public final class ReportGroupMerge {

    public static final String MASTER_DETAIL = "MASTER_DETAIL";
    public static final String MERGE_ROWS = "MERGE_ROWS";
    public static final String NESTED_SUMMARY = "NESTED_SUMMARY";
    public static final String MERGE_KEY_PREFIX = "merge:";
    public static final String DETAIL_KEY_PREFIX = "detail:";
    public static final String CONTINUATION_SUFFIX = " (tiếp)";

    private ReportGroupMerge() {
    }

    public static String displayMode(Map<String, Object> group) {
        Object mode = group == null ? null : group.get("displayMode");
        return mode == null ? MASTER_DETAIL : String.valueOf(mode);
    }

    public static boolean isMergeGroup(Map<String, Object> group) {
        return MERGE_ROWS.equals(displayMode(group));
    }

    /** NESTED_SUMMARY: summary table (group value + aggregate
     *  columns, grand total TOP/BOTTOM) with an indented detail
     *  sub-table (own columns/header) under each group summary
     *  row. Single group level, FLATTEN lowering only. */
    public static boolean isNestedGroup(Map<String, Object> group) {
        return NESTED_SUMMARY.equals(displayMode(group));
    }

    public static boolean hasNestedGroup(
            Map<String, Object> definition) {
        return groups(definition).stream()
                .anyMatch(ReportGroupMerge::isNestedGroup);
    }

    /** The single nested group, or null. */
    public static Map<String, Object> nestedGroup(
            Map<String, Object> definition) {
        return groups(definition).stream()
                .filter(ReportGroupMerge::isNestedGroup)
                .findFirst().orElse(null);
    }

    public static Map<String, Object> nestedConfig(
            Map<String, Object> group) {
        return group == null ? Map.of() : map(group.get("nested"));
    }

    /** Nested sub-table columns [{key,widthMm}] in authored order. */
    public static List<Map<String, Object>> nestedColumns(
            Map<String, Object> group, String prop) {
        return list(nestedConfig(group).get(prop));
    }

    public static double nestedNumber(Map<String, Object> group,
            String prop, double fallback) {
        Object raw = nestedConfig(group).get(prop);
        return raw instanceof Number n ? n.doubleValue() : fallback;
    }

    public static String nestedString(Map<String, Object> group,
            String prop) {
        Object raw = nestedConfig(group).get(prop);
        return raw instanceof String text ? text : null;
    }

    public static boolean hasMergeGroup(Map<String, Object> definition) {
        return groups(definition).stream()
                .anyMatch(ReportGroupMerge::isMergeGroup);
    }

    public static List<Map<String, Object>> groups(
            Map<String, Object> definition) {
        return list(definition == null ? null : definition.get("groups"));
    }

    /** First TABLE element in band order, mirroring the compiler. */
    public static Map<String, Object> firstTable(
            Map<String, Object> definition) {
        for (Map<String, Object> band
                : list(definition == null ? null
                        : definition.get("bands"))) {
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                if ("TABLE".equals(str(element.get("type")))) {
                    return element;
                }
            }
        }
        return null;
    }

    public static List<Map<String, Object>> tableColumns(
            Map<String, Object> definition) {
        Map<String, Object> table = firstTable(definition);
        return table == null ? List.of()
                : list(map(table.get("table")).get("columns"));
    }

    /** Column key whose expression is a direct FIELD ref, or null. */
    public static String columnField(Map<String, Object> column) {
        Map<String, Object> expression = map(column.get("expression"));
        return "FIELD".equals(str(expression.get("kind")))
                ? str(expression.get("ref")) : null;
    }

    /**
     * Effective merge columns of one MERGE_ROWS group: the authored
     * mergeColumnKeys, or the single column bound to the group field
     * when the author left the list out. Empty when neither exists
     * (the validator reports that; the compiler then merges nothing
     * rather than guessing).
     */
    public static List<String> mergeColumnKeys(
            Map<String, Object> definition,
            Map<String, Object> group) {
        if (!isMergeGroup(group)) {
            return List.of();
        }
        Object raw = group.get("mergeColumnKeys");
        if (raw instanceof List<?> keys && !keys.isEmpty()) {
            List<String> out = new ArrayList<>();
            for (Object key : keys) {
                if (key instanceof String text && !out.contains(text)) {
                    out.add(text);
                }
            }
            return out;
        }
        String field = str(group.get("field"));
        for (Map<String, Object> column : tableColumns(definition)) {
            if (field != null && field.equals(columnField(column))
                    && !Boolean.FALSE.equals(column.get("visible"))) {
                return List.of(str(column.get("key")));
            }
        }
        return List.of();
    }

    /** Merge column key to owning group key, all merge groups. */
    public static Map<String, String> mergeColumnsByKey(
            Map<String, Object> definition) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map<String, Object> group : groups(definition)) {
            for (String columnKey : mergeColumnKeys(definition, group)) {
                out.putIfAbsent(columnKey, str(group.get("key")));
            }
        }
        return out;
    }

    /** Pageless/display metadata for every group, in group order. */
    public static List<Map<String, Object>> groupMetadata(
            Map<String, Object> definition) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> group : groups(definition)) {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("key", str(group.get("key")));
            meta.put("field", str(group.get("field")));
            meta.put("displayMode", displayMode(group));
            meta.put("mergeColumnKeys",
                    mergeColumnKeys(definition, group));
            if (isNestedGroup(group)) {
                meta.put("nested", nestedConfig(group));
            }
            out.add(meta);
        }
        return out;
    }

    /**
     * Stable group-first ordering for MERGE_ROWS definitions. Group
     * fields sort first (direction from the declared dataset sort
     * when present, else ascending, nulls first ascending), the
     * remaining declared sort keys order rows inside a group, and
     * the sort is stable so equal rows keep their input order.
     * Definitions without a merge group are returned untouched:
     * master-detail order stays exactly the resolver/Jasper order.
     */
    public static List<Map<String, Object>> sortedRows(
            Map<String, Object> definition,
            List<Map<String, Object>> rows) {
        // C2 round2: master-detail groups too — Pageless feed
        // rows arrive in DB collation order (Kinh doanh before
        // Kế toán) while preview/PDF sort vi-VN. Stable in-page
        // group-first sort aligns both; equal rows keep order.
        if (rows == null || rows.size() < 2
                || groups(definition).isEmpty()) {
            return rows;
        }
        Map<String, Boolean> declaredDirection = new LinkedHashMap<>();
        List<String> declaredOrder = new ArrayList<>();
        for (Map<String, Object> sort
                : list(map(definition.get("dataset")).get("sort"))) {
            String field = str(sort.get("field"));
            if (field != null && !declaredDirection.containsKey(field)) {
                declaredDirection.put(field,
                        !"DESC".equals(str(sort.get("direction"))));
                declaredOrder.add(field);
            }
        }
        List<String> keys = new ArrayList<>();
        for (Map<String, Object> group : groups(definition)) {
            String field = str(group.get("field"));
            if (field != null && !keys.contains(field)) {
                keys.add(field);
            }
        }
        for (String field : declaredOrder) {
            if (!keys.contains(field)) {
                keys.add(field);
            }
        }
        Comparator<Map<String, Object>> comparator = null;
        for (String field : keys) {
            boolean ascending =
                    declaredDirection.getOrDefault(field, true);
            Comparator<Map<String, Object>> byField = (a, b) -> {
                // S7: null/empty/whitespace are one placeholder
                // group, so they sort together and merge into
                // one anchor instead of four placeholders.
                boolean blankA = isBlank(a.get(field));
                boolean blankB = isBlank(b.get(field));
                if (blankA && blankB) {
                    return 0;
                }
                if (blankA || blankB) {
                    int compared = blankA ? -1 : 1;
                    return ascending ? compared : -compared;
                }
                int compared = compareValues(a.get(field), b.get(field));
                return ascending ? compared : -compared;
            };
            comparator = comparator == null ? byField
                    : comparator.thenComparing(byField);
        }
        if (comparator == null) {
            return rows;
        }
        List<Map<String, Object>> out = new ArrayList<>(rows);
        out.sort(comparator);
        return out;
    }

    /** Total order across the scalar shapes rows can carry. */
    public static int compareValues(Object a, Object b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        BigDecimal numberA = asNumber(a);
        BigDecimal numberB = asNumber(b);
        if (numberA != null && numberB != null) {
            return numberA.compareTo(numberB);
        }
        if (a instanceof Boolean boolA && b instanceof Boolean boolB) {
            return boolA.compareTo(boolB);
        }
        LocalDateTime timeA = asDateTime(a);
        LocalDateTime timeB = asDateTime(b);
        if (timeA != null && timeB != null) {
            return timeA.compareTo(timeB);
        }
        // Vietnamese collation so Pageless group order matches
        // preview/PDF (Kế toán < Kinh doanh < Kỹ thuật);
        // codepoint order put Kinh doanh first (C2).
        int cmp = java.text.Collator.getInstance(
                java.util.Locale.forLanguageTag("vi-VN"))
                .compare(String.valueOf(a), String.valueOf(b));
        return cmp != 0 ? cmp
                : String.valueOf(a).compareTo(String.valueOf(b));
    }

    private static BigDecimal asNumber(Object value) {
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof Number number) {
            try {
                return new BigDecimal(number.toString());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static LocalDateTime asDateTime(Object value) {
        if (value instanceof LocalDateTime dateTime) {
            return dateTime;
        }
        if (value instanceof LocalDate date) {
            return date.atStartOfDay();
        }
        return null;
    }

    /**
     * Annotates pageless rows with {@code __merge}: per merge
     * column {@code {groupKey, level, first, rowSpan, openEnded,
     * continuation}}. A segment spans one innermost run (every
     * group field equal), so the same Tên hàng under two customers
     * never merges across the customer boundary, and an outer
     * segment breaks at each inner Cộng with the next segment
     * marked continuation. Null/empty/whitespace coalesce into one
     * placeholder anchor (S7). openEnded marks a segment
     * touching the page end while more pages exist. Rows must
     * already be group-first ordered.
     */
    public static void annotateRows(Map<String, Object> definition,
            List<Map<String, Object>> rows, boolean morePages) {
        Map<String, String> mergeColumns = mergeColumnsByKey(definition);
        if (mergeColumns.isEmpty() || rows == null || rows.isEmpty()) {
            return;
        }
        List<Map<String, Object>> groups = groups(definition);
        List<String> groupFields = groups.stream()
                .map(g -> str(g.get("field"))).toList();
        Map<String, Integer> levelByGroupKey = new LinkedHashMap<>();
        for (int i = 0; i < groups.size(); i++) {
            levelByGroupKey.put(str(groups.get(i).get("key")), i);
        }
        for (Map.Entry<String, String> merge
                : mergeColumns.entrySet()) {
            int level = levelByGroupKey.getOrDefault(
                    merge.getValue(), groups.size() - 1);
            String field = groupFields.get(level);
            int segmentInRun = 0;
            int start = 0;
            while (start < rows.size()) {
                int end = start + 1;
                while (end < rows.size()
                        && sameTuple(rows.get(start), rows.get(end),
                            groupFields)) {
                    end++;
                }
                boolean continuation = segmentInRun > 0;
                for (int i = start; i < end; i++) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> annotation = rows.get(i)
                            .get("__merge") instanceof Map<?, ?> raw
                                    ? (Map<String, Object>) raw
                                    : new LinkedHashMap<>();
                    Map<String, Object> span = new LinkedHashMap<>();
                    span.put("groupKey", merge.getValue());
                    span.put("level", level);
                    span.put("first", i == start);
                    span.put("rowSpan", i == start ? end - start : 0);
                    span.put("continuation",
                            i == start && continuation);
                    span.put("openEnded", morePages
                            && end == rows.size());
                    annotation.put(merge.getKey(), span);
                    rows.get(i).put("__merge", annotation);
                }
                // Next segment continues this level's run only
                // while every ancestor field (up to this level)
                // stays equal; a change there starts a new run.
                segmentInRun = end < rows.size()
                        && sameTuple(rows.get(start), rows.get(end),
                            groupFields.subList(0, level + 1))
                        ? segmentInRun + 1 : 0;
                start = end;
            }
        }
    }

    private static boolean sameTuple(Map<String, Object> a,
            Map<String, Object> b, List<String> fields) {
        for (String field : fields) {
            if (field != null
                    && !sameGroupValue(a.get(field), b.get(field))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isBlank(Object value) {
        return value == null
                || (value instanceof String text && text.isBlank());
    }

    private static boolean sameGroupValue(Object a, Object b) {
        if (isBlank(a) || isBlank(b)) {
            return isBlank(a) && isBlank(b);
        }
        BigDecimal numberA = asNumber(a);
        BigDecimal numberB = asNumber(b);
        if (numberA != null && numberB != null) {
            return numberA.compareTo(numberB) == 0;
        }
        return a.equals(b);
    }

    // ---------- JasperPrint rowspan post-process ----------

    /**
     * Stretches merge anchors over their detail rows page by page
     * and inserts continuation anchors. No-op without merge anchors,
     * so master-detail prints are untouched.
     */
    public static void applyToPrint(JasperPrint print) {
        if (print == null) {
            return;
        }
        // Open span per merge column key carried over a page break:
        // the anchor to clone when the next page starts mid-group.
        boolean anyMerge = print.getPages().stream()
                .anyMatch(page -> containsMergeAnchor(
                        page.getElements()));
        if (!anyMerge) {
            return;
        }
        Map<String, JRPrintText> openAnchor = new LinkedHashMap<>();
        for (JRPrintPage page : print.getPages()) {
            // Native table component prints its cells inside
            // frames; flatten table-cell frames (absolute
            // coordinates preserved) so the segment logic and
            // the XLSX/DOCX merge detection see the same
            // top-level geometry as the flatten compiler.
            // Continuation pages carry no anchor of their own,
            // so every page of a merge report flattens, not
            // only pages with an anchor. Frames without table
            // keys (crosstab, container) stay untouched.
            page.setElements(flattenMergeFrames(
                    page.getElements(), 0, 0));
            applyToPage(page, openAnchor);
        }
    }

    private static List<JRPrintElement> flattenMergeFrames(
            List<JRPrintElement> elements, int offsetX,
            int offsetY) {
        List<JRPrintElement> out = new ArrayList<>();
        for (JRPrintElement element : elements) {
            if (element instanceof JRPrintFrame frame
                    && containsTableKey(frame.getElements())) {
                out.addAll(flattenMergeFrames(frame.getElements(),
                        offsetX + frame.getX(),
                        offsetY + frame.getY()));
            } else {
                if (offsetX != 0 || offsetY != 0) {
                    element.setX(element.getX() + offsetX);
                    element.setY(element.getY() + offsetY);
                }
                out.add(element);
            }
        }
        return out;
    }

    private static boolean containsMergeAnchor(
            List<JRPrintElement> elements) {
        for (JRPrintElement element : elements) {
            if (element.getKey() != null
                    && element.getKey()
                            .startsWith(MERGE_KEY_PREFIX)) {
                return true;
            }
            if (element instanceof JRPrintFrame frame
                    && containsMergeAnchor(frame.getElements())) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsTableKey(
            List<JRPrintElement> elements) {
        for (JRPrintElement element : elements) {
            String key = element.getKey();
            if (key != null && (key.startsWith(MERGE_KEY_PREFIX)
                    || key.startsWith(DETAIL_KEY_PREFIX)
                    || key.startsWith("thead:")
                    || key.startsWith("tfoot:")
                    || key.startsWith("gsubtotal:"))) {
                return true;
            }
            if (element instanceof JRPrintFrame frame
                    && containsTableKey(frame.getElements())) {
                return true;
            }
        }
        return false;
    }

    private static void applyToPage(JRPrintPage page,
            Map<String, JRPrintText> openAnchor) {
        List<JRPrintElement> elements = page.getElements();
        // Detail rows on this page: top -> bottom.
        TreeMap<Integer, Integer> detailRows = new TreeMap<>();
        List<Integer> boundaryTops = new ArrayList<>();
        // Boundary top -> group level it closes (tfoot / legacy
        // keys close every level: Integer.MIN_VALUE). An inner
        // Cộng (level deeper than a merge column) breaks that
        // column's segment but does not close its run.
        Map<Integer, Integer> boundaryLevel = new LinkedHashMap<>();
        Map<String, List<JRPrintText>> anchorsByColumn =
                new LinkedHashMap<>();
        for (JRPrintElement element : elements) {
            String key = element.getKey();
            if (key == null) {
                continue;
            }
            if (key.startsWith(DETAIL_KEY_PREFIX)
                    || key.startsWith(MERGE_KEY_PREFIX)) {
                detailRows.merge(element.getY(),
                        element.getY() + element.getHeight(),
                        Math::max);
            }
            if (key.startsWith(MERGE_KEY_PREFIX)
                    && element instanceof JRPrintText text) {
                anchorsByColumn.computeIfAbsent(key,
                        k -> new ArrayList<>()).add(text);
            }
            if (key.startsWith("thead:") || key.startsWith("tfoot:")
                    || key.startsWith("gsubtotal:")) {
                boundaryTops.add(element.getY());
                boundaryLevel.merge(element.getY(),
                        boundaryLevelOf(key), Math::min);
            }
        }
        if (detailRows.isEmpty()) {
            openAnchor.clear();
            return;
        }
        List<Integer> rowTops = new ArrayList<>(detailRows.keySet());
        int firstRowTop = rowTops.get(0);
        int lastRowBottom = detailRows.get(rowTops.get(rowTops.size() - 1));
        // A boundary below the last detail row closes a span
        // only when it closes that span's level or an outer one;
        // an inner Cộng at the page foot leaves the outer run
        // open, so the next page anchor is a continuation.
        java.util.function.IntPredicate closedAtPageEnd =
                mergeLevel -> boundaryTops.stream().anyMatch(top ->
                        top >= lastRowBottom - 1
                        && boundaryLevel.getOrDefault(top,
                                Integer.MIN_VALUE) <= mergeLevel);
        Map<String, JRPrintText> nextOpen = new LinkedHashMap<>();
        List<JRPrintElement> insertions = new ArrayList<>();
        java.util.Set<String> columns = new java.util.LinkedHashSet<>();
        columns.addAll(anchorsByColumn.keySet());
        columns.addAll(openAnchor.keySet());
        for (String column : columns) {
            List<JRPrintText> anchors = new ArrayList<>(
                    anchorsByColumn.getOrDefault(column, List.of()));
            anchors.sort(Comparator.comparingInt(JRPrintText::getY));
            int mergeLevel = mergeLevelOf(column);
            boolean firstRowAnchored = anchors.stream()
                    .anyMatch(a -> a.getY() == firstRowTop);
            if (firstRowAnchored && openAnchor.containsKey(column)) {
                // Segment boundary fell on the page break: the
                // anchor Jasper printed at the top continues the
                // run carried over, unless the value changed
                // (a new run whose closing row was suppressed).
                JRPrintText top = anchors.stream()
                        .filter(a -> a.getY() == firstRowTop)
                        .findFirst().orElse(null);
                if (top != null && sameAnchorText(top,
                        openAnchor.get(column))) {
                    addContinuationSuffix(top);
                }
            }
            if (!firstRowAnchored && openAnchor.containsKey(column)) {
                JRPrintText continuation = cloneAnchor(
                        openAnchor.get(column), firstRowTop);
                if (continuation != null) {
                    anchors.add(0, continuation);
                    insertions.add(continuation);
                }
            }
            for (int i = 0; i < anchors.size(); i++) {
                JRPrintText anchor = anchors.get(i);
                int limit = i + 1 < anchors.size()
                        ? anchors.get(i + 1).getY() : Integer.MAX_VALUE;
                for (int boundary : boundaryTops) {
                    if (boundary > anchor.getY() && boundary < limit) {
                        limit = boundary;
                    }
                }
                // Start from the anchor top, not its current
                // height: a continuation clone carries the
                // previous page span height.
                int bottom = anchor.getY();
                for (int top : rowTops) {
                    if (top < anchor.getY() || top >= limit) {
                        continue;
                    }
                    // Detail rows of one span are contiguous; a gap
                    // is a group header/footer band between groups.
                    if (top > bottom + 2) {
                        break;
                    }
                    bottom = Math.max(bottom, detailRows.get(top));
                }
                if (bottom > anchor.getY()) {
                    // Always set: a continuation clone carries the
                    // previous page span height, which must shrink
                    // to this page span or the merged cell border
                    // runs past the footer.
                    anchor.setHeight(bottom - anchor.getY());
                }
                if (i > 0 && !insertions.contains(anchor)) {
                    JRPrintText previous = anchors.get(i - 1);
                    boolean closedBetween = boundaryTops.stream()
                            .anyMatch(top -> top > previous.getY()
                                    && top < anchor.getY()
                                    && boundaryLevel.getOrDefault(top,
                                            Integer.MIN_VALUE)
                                            <= mergeLevel);
                    if (!closedBetween
                            && sameAnchorText(anchor, previous)) {
                        addContinuationSuffix(anchor);
                    }
                }
                boolean reachesPageEnd = bottom >= lastRowBottom - 1;
                if (reachesPageEnd
                        && !closedAtPageEnd.test(mergeLevel)
                        && i == anchors.size() - 1) {
                    nextOpen.put(column, anchor);
                } else {
                    closeBottomBorder(anchor);
                }
            }
        }
        elements.addAll(insertions);
        openAnchor.clear();
        openAnchor.putAll(nextOpen);
    }

    /** Level encoded in merge:<col>:<groupKey>:<level>; legacy
     * keys without a level close at any boundary. */
    private static int mergeLevelOf(String columnKey) {
        String[] parts = columnKey.split(":");
        if (parts.length >= 4) {
            try {
                return Integer.parseInt(parts[parts.length - 1]);
            } catch (NumberFormatException ignored) {
                return Integer.MAX_VALUE;
            }
        }
        return Integer.MAX_VALUE;
    }

    /** Level encoded in gsubtotal:<groupKey>:<level>:<leaf>;
     * tfoot and legacy keys close every level. A repeated column
     * header (thead) breaks a segment's height but never closes
     * a run: it reprints at inner group starts and page tops. */
    private static int boundaryLevelOf(String key) {
        if (key.startsWith("thead:")) {
            return Integer.MAX_VALUE;
        }
        if (key.startsWith("gsubtotal:")) {
            String[] parts = key.split(":");
            if (parts.length >= 4) {
                try {
                    return Integer.parseInt(parts[2]);
                } catch (NumberFormatException ignored) {
                    return Integer.MIN_VALUE;
                }
            }
        }
        return Integer.MIN_VALUE;
    }

    private static String baseAnchorText(JRPrintText anchor) {
        String text = anchor.getFullText();
        if (text != null && text.endsWith(CONTINUATION_SUFFIX)) {
            return text.substring(0,
                    text.length() - CONTINUATION_SUFFIX.length());
        }
        return text;
    }

    private static boolean sameAnchorText(JRPrintText a,
            JRPrintText b) {
        String textA = baseAnchorText(a);
        return textA != null && !textA.isBlank()
                && textA.equals(baseAnchorText(b));
    }

    private static boolean isEmptyPlaceholder(String text) {
        return "(Không có giá trị)".equals(text)
                || "(No value)".equals(text);
    }

    private static void addContinuationSuffix(JRPrintText anchor) {
        String text = anchor.getFullText();
        if (text != null && !text.isBlank()
                && !isEmptyPlaceholder(text)
                && !text.endsWith(CONTINUATION_SUFFIX)) {
            anchor.setText(text + CONTINUATION_SUFFIX);
            anchor.setValue(text + CONTINUATION_SUFFIX);
            anchor.setLineBreakOffsets(null);
            anchor.setTextTruncateIndex(null);
        }
    }

    /** JRPrintText is not cloneable in Jasper 7: copy the anchor
     *  element property by property for the continuation page. */
    private static JRPrintText cloneAnchor(JRPrintText anchor, int y) {
        JRBasePrintText clone = new JRBasePrintText(
                anchor.getDefaultStyleProvider());
        clone.setKey(anchor.getKey());
        clone.setOrigin(anchor.getOrigin());
        clone.setStyle(anchor.getStyle());
        clone.setMode(anchor.getOwnMode());
        clone.setX(anchor.getX());
        clone.setY(y);
        clone.setWidth(anchor.getWidth());
        clone.setHeight(anchor.getHeight());
        clone.setForecolor(anchor.getOwnForecolor());
        clone.setBackcolor(anchor.getOwnBackcolor());
        clone.setFont(anchor);
        clone.setHorizontalTextAlign(
                anchor.getOwnHorizontalTextAlign());
        clone.setVerticalTextAlign(anchor.getOwnVerticalTextAlign());
        clone.setRotation(anchor.getOwnRotation());
        clone.setRunDirection(anchor.getRunDirection());
        clone.setLineSpacingFactor(anchor.getLineSpacingFactor());
        clone.setLeadingOffset(anchor.getLeadingOffset());
        clone.setMarkup(anchor.getOwnMarkup());
        clone.setPattern(anchor.getPattern());
        clone.setValueClassName(anchor.getValueClassName());
        clone.setLocaleCode(anchor.getLocaleCode());
        clone.setTimeZoneId(anchor.getTimeZoneId());
        clone.setText(anchor.getFullText());
        clone.setValue(anchor.getValue());
        clone.setLineBreakOffsets(anchor.getLineBreakOffsets());
        clone.setTextHeight(anchor.getTextHeight());
        clone.setAverageCharWidth(anchor.getAverageCharWidth());
        if (anchor.getLineBox() != null
                && clone.getLineBox() != null) {
            var from = anchor.getLineBox();
            var to = clone.getLineBox();
            to.setLeftPadding(from.getLeftPadding());
            to.setRightPadding(from.getRightPadding());
            to.setTopPadding(from.getTopPadding());
            to.setBottomPadding(from.getBottomPadding());
            copyPen(from.getTopPen(), to.getTopPen());
            copyPen(from.getLeftPen(), to.getLeftPen());
            copyPen(from.getBottomPen(), to.getBottomPen());
            copyPen(from.getRightPen(), to.getRightPen());
        }
        addContinuationSuffix(clone);
        return clone;
    }

    private static void copyPen(
            net.sf.jasperreports.engine.base.JRBoxPen from,
            net.sf.jasperreports.engine.base.JRBoxPen to) {
        if (from == null || to == null) {
            return;
        }
        to.setLineWidth(from.getLineWidth());
        to.setLineStyle(from.getLineStyle());
        to.setLineColor(from.getLineColor());
    }

    /** Bottom pen matching the side pens: the group boundary line
     *  across the merged column (header/footer rows already carry
     *  theirs; without a footer this is the only boundary line). */
    private static void closeBottomBorder(JRPrintText anchor) {
        if (anchor.getLineBox() == null) {
            return;
        }
        var left = anchor.getLineBox().getLeftPen();
        var bottom = anchor.getLineBox().getBottomPen();
        if (left != null && bottom != null
                && left.getLineWidth() != null
                && left.getLineWidth() > 0) {
            bottom.setLineWidth(left.getLineWidth());
            bottom.setLineStyle(left.getLineStyle());
            bottom.setLineColor(left.getLineColor());
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map ? (Map<String, Object>) value
                : Map.of();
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
        return value instanceof String text ? text : null;
    }
}
