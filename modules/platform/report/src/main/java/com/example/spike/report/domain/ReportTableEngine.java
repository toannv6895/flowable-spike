package com.example.spike.report.domain;

import java.util.List;
import java.util.Map;

/**
 * Table lowering engine selected by {@code table.engine}.
 *
 * <p>The canonical report definition/IR is unchanged by this choice:
 * FLATTEN is the incumbent Jasper cell compiler, NATIVE is the
 * JasperReports table-component adapter, and DYNAMICJASPER lowers the
 * same solved table through DynamicJasper. Absent means FLATTEN so old
 * definitions keep their content hash and print path.
 */
public enum ReportTableEngine {
    FLATTEN,
    NATIVE,
    DYNAMICJASPER;

    public static ReportTableEngine ofTable(Map<String, Object> table) {
        Object raw = table == null ? null : table.get("engine");
        if (raw == null) {
            return FLATTEN;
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
