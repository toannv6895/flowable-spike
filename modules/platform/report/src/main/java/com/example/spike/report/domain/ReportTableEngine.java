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

    /** The single table element using {@code engine}, or null. */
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
                if (found != null) {
                    throw new IllegalArgumentException(
                            "REPORT_TABLE_ENGINE: chỉ một bảng "
                                    + engine + " trong một báo cáo");
                }
                found = element;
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
        List<String> reasons = new ArrayList<>();
        if (tables.size() > 1) {
            reasons.add("MULTIPLE_TABLES");
        } else if (!isSoleDetailElement(bands, tables.get(0))) {
            reasons.add("TABLE_NOT_SOLE_DETAIL_ELEMENT");
        }
        for (String type : BESIDE_TABLE_TYPES) {
            if (beside.contains(type)) {
                reasons.add(type + "_BESIDE_TABLE");
            }
        }
        for (Map<String, Object> group
                : list(definition.get("groups"))) {
            if ("MERGE_ROWS".equals(str(group.get("displayMode")))) {
                reasons.add("MERGE_ROWS_GROUP");
                break;
            }
        }
        boolean colSpan = false;
        boolean rowSpan = false;
        boolean tablePrintWhen = false;
        for (Map<String, Object> table : tables) {
            if (table.get("printWhen") != null) {
                tablePrintWhen = true;
            }
            for (Map<String, Object> column
                    : list(map(table.get("table")).get("columns"))) {
                if (column.get("colSpan") instanceof Number n
                        && n.doubleValue() > 1) {
                    colSpan = true;
                }
                if (column.get("rowSpan") instanceof Number n
                        && n.doubleValue() > 1) {
                    rowSpan = true;
                }
            }
        }
        if (colSpan) {
            reasons.add("DETAIL_COL_SPAN");
        }
        if (rowSpan) {
            reasons.add("DETAIL_ROW_SPAN");
        }
        boolean groupBandElement = false;
        boolean groupPrintWhen = false;
        for (Map<String, Object> band : bands) {
            String type = str(band.get("type"));
            if (!"GROUP_HEADER".equals(type)
                    && !"GROUP_FOOTER".equals(type)) {
                continue;
            }
            if (band.get("printWhen") != null) {
                groupPrintWhen = true;
            }
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                String elementType = str(element.get("type"));
                if (elementType == null
                        || !GROUP_BAND_ELEMENT_TYPES.contains(
                                elementType)) {
                    groupBandElement = true;
                }
            }
        }
        if (groupBandElement) {
            reasons.add("GROUP_BAND_ELEMENT");
        }
        if (tablePrintWhen) {
            reasons.add("TABLE_PRINT_WHEN");
        }
        if (groupPrintWhen) {
            reasons.add("GROUP_BAND_PRINT_WHEN");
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
