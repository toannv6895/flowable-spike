package com.example.spike.report.domain;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Table lowering engine selected by {@code table.engine}.
 *
 * <p>The canonical report definition/IR is unchanged by this choice:
 * NATIVE is the default JasperReports table-component adapter,
 * FLATTEN is the fallback cell compiler, and DYNAMICJASPER lowers
 * the same solved table through DynamicJasper. Migration stamps an
 * absent engine explicitly: NATIVE when the definition is inside
 * the native capability gate ({@link #nativeUnsupportedReasons}),
 * FLATTEN otherwise, so a legacy definition the table component
 * cannot express keeps printing through the fallback instead of
 * failing at compile time. An explicit engine is never rewritten
 * by migration; an explicit NATIVE outside the gate is a validator
 * error ({@code REPORT_TABLE_ENGINE}), never a silent fallback.
 */
public enum ReportTableEngine {
    FLATTEN,
    NATIVE,
    DYNAMICJASPER;

    public static ReportTableEngine ofTable(Map<String, Object> table) {
        Object raw = table == null ? null : table.get("engine");
        if (raw == null) {
            return NATIVE;
        }
        try {
            return valueOf(String.valueOf(raw));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "REPORT_TABLE_ENGINE: engine bảng không thuộc "
                            + "danh sách cho phép");
        }
    }

    /** First table element using {@code engine}, or null
     *  (multiple native tables are supported, mục A). */
    public static Map<String, Object> tableElement(
            Map<String, Object> definition,
            ReportTableEngine engine) {
        Map<String, Object> found = null;
        for (Map<String, Object> band : list(
                definition == null ? null : definition.get("bands"))) {
            for (Map<String, Object> element : list(
                    band.get("elements"))) {
                if (!"TABLE".equals(str(element.get("type")))) {
                    continue;
                }
                if (ofTable(map(element.get("table"))) != engine) {
                    continue;
                }
                if (found == null) {
                    found = element;
                }
            }
        }
        return found;
    }

    public static boolean uses(Map<String, Object> definition,
                               ReportTableEngine engine) {
        return tableElement(definition, engine) != null;
    }

    /** Element types the native free bands cannot lower beside
     *  the table component (they aggregate over the main dataset,
     *  which is the one empty row there). */
    private static final List<String> BESIDE_TABLE_TYPES =
            List.of("MATRIX", "CROSSTAB", "SUBREPORT");

    /** Authored group-band elements the native group rows can
     *  carry; anything else has no native group-cell mapping. */
    private static final Set<String> GROUP_BAND_ELEMENT_TYPES =
            Set.of("TEXT", "FIELD", "PAGE_NUMBER");

    /**
     * The single native capability gate: stable reason codes for
     * every authored shape the JasperReports table component
     * adapter cannot express, in a fixed order, de-duplicated.
     * Empty means NATIVE is supported. A definition with no table
     * has no native question to answer and returns empty.
     *
     * <p>Mirrored exactly by {@code nativeUnsupportedReasons} in
     * the designer model; migration (absent engine), the
     * validator (explicit NATIVE) and the compiler fail-closed
     * points all read this one list of shapes.
     */
    public static List<String> nativeUnsupportedReasons(
            Map<String, Object> definition) {
        List<Map<String, Object>> bands = list(
                definition == null ? null : definition.get("bands"));
        List<Map<String, Object>> tables = new ArrayList<>();
        Set<String> beside = new LinkedHashSet<>();
        for (Map<String, Object> band : bands) {
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                collectNativeGateElements(element, tables, beside);
            }
        }
        if (tables.isEmpty()) {
            return List.of();
        }
        // Mục A (2026-12-27) + S4-S7 re-audit: printWhen,
        // group-band elements, multiple tables and
        // crosstab/matrix/subreport in TITLE/SUMMARY/DETAIL
        // lower to Jasper native. Detail colSpan/rowSpan do
        // NOT: the wrapper silently dropped covered columns
        // and rowSpan was print-once, not a merged cell
        // (QA C2 data loss), so span fail-closes in the
        // validator for every engine and stamps FLATTEN here.
        // Dynamic MERGE_ROWS rowspan stays FLATTEN. A table
        // or aggregate in a page/group/no-data band would
        // repeat per page/group, so that placement stamps
        // FLATTEN (placement matrix, S7).
        List<String> reasons = new ArrayList<>();
        for (Map<String, Object> band : bands) {
            String bandType = str(band.get("type"));
            boolean repeatBand = bandType != null
                    && (bandType.startsWith("PAGE_")
                            || bandType.startsWith("GROUP_")
                            || "NO_DATA".equals(bandType));
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                String type = str(element.get("type"));
                if (repeatBand && "TABLE".equals(type)
                        && !reasons.contains("TABLE_PLACEMENT")) {
                    reasons.add("TABLE_PLACEMENT");
                }
                // Placement matrix (S7): crosstab/matrix/
                // subreport beside a native table lower in
                // TITLE/SUMMARY only (the designer redirects
                // aggregates there); in DETAIL they would
                // repeat per row / float past the stretched
                // table, so they stamp FLATTEN.
                if ((repeatBand || "DETAIL".equals(bandType))
                        && type != null
                        && BESIDE_TABLE_TYPES.contains(type)) {
                    String reason = type + "_PLACEMENT";
                    if (!reasons.contains(reason)) {
                        reasons.add(reason);
                    }
                }
                if ("TABLE".equals(type)) {
                    for (Map<String, Object> column : list(
                            map(element.get("table"))
                                    .get("columns"))) {
                        if (column.get("colSpan") instanceof Number n
                                && n.doubleValue() > 1
                                && !reasons.contains(
                                        "DETAIL_COL_SPAN")) {
                            reasons.add("DETAIL_COL_SPAN");
                        }
                        if (column.get("rowSpan") instanceof Number n
                                && n.doubleValue() > 1
                                && !reasons.contains(
                                        "DETAIL_ROW_SPAN")) {
                            reasons.add("DETAIL_ROW_SPAN");
                        }
                    }
                }
            }
        }
        for (Map<String, Object> band : bands) {
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                String type = str(element.get("type"));
                if ("MAP".equals(type)
                        && map(element.get("map"))
                                .get("regionField") == null
                        && !reasons.contains("MAP_COORDINATE")) {
                    reasons.add("MAP_COORDINATE");
                }
                if ("SPARKLINE".equals(type)
                        && map(element.get("sparkline"))
                                .get("valueField") == null
                        && !reasons.contains(
                                "SPARKLINE_EXPRESSION")) {
                    reasons.add("SPARKLINE_EXPRESSION");
                }
            }
        }
        for (Map<String, Object> group
                : list(definition.get("groups"))) {
            if ("MERGE_ROWS".equals(str(group.get("displayMode")))) {
                reasons.add("MERGE_ROWS_GROUP");
                break;
            }
        }
        return List.copyOf(reasons);
    }

    /** Tables and beside-table element types, recursing into
     *  containers the way the native free-band assert does. */
    private static void collectNativeGateElements(
            Map<String, Object> element,
            List<Map<String, Object>> tables,
            Set<String> beside) {
        String type = str(element.get("type"));
        if ("TABLE".equals(type)) {
            tables.add(element);
        } else if (type != null
                && BESIDE_TABLE_TYPES.contains(type)) {
            beside.add(type);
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
                collectNativeGateElements(child, tables, beside);
            }
        }
    }

    /** The native component owns the one detail band: exactly
     *  one DETAIL band and the table its only element. */
    private static boolean isSoleDetailElement(
            List<Map<String, Object>> bands,
            Map<String, Object> table) {
        Map<String, Object> detail = null;
        for (Map<String, Object> band : bands) {
            if (!"DETAIL".equals(str(band.get("type")))) {
                continue;
            }
            if (detail != null) {
                return false;
            }
            detail = band;
        }
        if (detail == null) {
            return false;
        }
        List<Map<String, Object>> elements =
                list(detail.get("elements"));
        return elements.size() == 1 && elements.get(0) == table;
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
        java.util.List<Map<String, Object>> out =
                new java.util.ArrayList<>();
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
