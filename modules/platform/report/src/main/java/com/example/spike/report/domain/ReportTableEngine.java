package com.example.spike.report.domain;

import com.example.spike.report.api.ReportValidationError;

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
 *
 * <p>S12 (2026-12-28): one lowering per report.
 * {@link #resolveReportEngine} is the single deterministic
 * decision for a definition whose tables disagree: the hardest
 * table wins (MERGE_ROWS forces explicit FLATTEN; a legacy
 * DYNAMICJASPER table keeps the whole report on the deprecated
 * render-only lowering; otherwise NATIVE wins inside its
 * capability gate, FLATTEN outside it). Every override of an
 * authored engine is a finding, never silent. DYNAMICJASPER is
 * deprecated: the designer must not offer it for new tables and
 * legacy definitions carry a {@code REPORT_ENGINE_DEPRECATED}
 * finding until migrated. See
 * {@code docs/report-designer/ADR-mixed-engine-s12.md}.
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

    /** One-lowering-per-report decision (S12): the resolved
     *  engine, every finding the decision raises (empty when the
     *  authored engines already agree), and the explicit engines
     *  found, in first-seen order. */
    public record Resolution(ReportTableEngine engine,
                             List<ReportValidationError> findings,
                             Set<ReportTableEngine> explicitEngines) {
    }

    private record TableRef(String path, ReportTableEngine explicit) {
    }

    /**
     * Deterministic mixed-engine resolution. Precedence, hardest
     * table wins: (1) a MERGE_ROWS group forces FLATTEN — the
     * dynamic rowspan only exists there; (2) any explicit
     * DYNAMICJASPER keeps the whole report on that deprecated
     * lowering (legacy render-only, never silently re-lowered);
     * (3) mixed explicit NATIVE/FLATTEN resolves to NATIVE inside
     * the capability gate, FLATTEN outside it; (4) a single
     * explicit engine stands; (5) all-absent stamps by capability
     * (NATIVE default). Absent tables follow the resolved engine;
     * they never create a mixed finding on their own. An unknown
     * engine value is left to the validator
     * ({@code REPORT_TABLE_ENGINE} via {@link #ofTable} callers)
     * and treated as absent here so resolution never throws on a
     * definition validation is about to reject.
     */
    public static Resolution resolveReportEngine(
            Map<String, Object> definition) {
        List<TableRef> tables = new ArrayList<>();
        List<Map<String, Object>> bands = list(
                definition == null ? null : definition.get("bands"));
        for (int bi = 0; bi < bands.size(); bi++) {
            collectTables(list(bands.get(bi).get("elements")),
                    "$.bands[" + bi + "].elements", tables);
        }
        Set<ReportTableEngine> explicit = new LinkedHashSet<>();
        for (TableRef table : tables) {
            if (table.explicit() != null) {
                explicit.add(table.explicit());
            }
        }
        List<ReportValidationError> findings = new ArrayList<>();
        if (tables.isEmpty()) {
            return new Resolution(NATIVE, List.of(), Set.of());
        }
        boolean mergeRows = list(definition.get("groups")).stream()
                .anyMatch(group -> "MERGE_ROWS".equals(
                        str(group.get("displayMode"))));
        // NESTED_SUMMARY likewise only exists in FLATTEN: the
        // summary/detail sub-tables are synthesized bands, the
        // native table component has one column grid.
        boolean nestedSummary = list(definition.get("groups"))
                .stream().anyMatch(group -> "NESTED_SUMMARY".equals(
                        str(group.get("displayMode"))));
        // PARITY28-B: when every table carries its own groups
        // (multi-table), a MERGE_ROWS table is foreign-lowered
        // as a FLATTEN subreport and must not flatten the whole
        // report. Root groups only govern tables inheriting
        // them; if some table inherits, root merge still wins.
        if (mergeRows && !tables.isEmpty()
                && ReportTableSemantics.tables(definition).stream()
                        .allMatch(ReportTableSemantics
                                ::hasOwnGroups)) {
            mergeRows = false;
        }
        if (nestedSummary) {
            for (TableRef table : tables) {
                if (table.explicit() != null
                        && table.explicit() != FLATTEN) {
                    findings.add(new ReportValidationError(
                            "REPORT_ENGINE_NESTED_FLATTEN",
                            table.path() + ".table.engine",
                            "Bảng tổng + chi tiết lồng nhau"
                                    + " (NESTED_SUMMARY) chỉ dựng được"
                                    + " bằng Dự phòng; cả báo cáo dùng"
                                    + " một cách dựng Dự phòng"));
                }
            }
            return new Resolution(FLATTEN, List.copyOf(findings),
                    Set.copyOf(explicit));
        }
        if (mergeRows) {
            for (TableRef table : tables) {
                if (table.explicit() != null
                        && table.explicit() != FLATTEN) {
                    findings.add(new ReportValidationError(
                            "REPORT_ENGINE_MERGE_FLATTEN",
                            table.path() + ".table.engine",
                            "Nhóm gộp dòng (MERGE_ROWS) chỉ dựng được "
                                    + "bằng Dự phòng; cả báo cáo dùng "
                                    + "một cách dựng Dự phòng"));
                }
            }
            return new Resolution(FLATTEN, List.copyOf(findings),
                    Set.copyOf(explicit));
        }
        if (explicit.contains(DYNAMICJASPER)) {
            for (TableRef table : tables) {
                if (table.explicit() == DYNAMICJASPER) {
                    findings.add(new ReportValidationError(
                            "REPORT_ENGINE_DEPRECATED",
                            table.path() + ".table.engine",
                            "Cách dựng bảng tự động đã ngừng khuyến "
                                    + "nghị: báo cáo cũ vẫn in được, "
                                    + "bảng mới dùng Chuẩn hoặc Dự phòng"));
                }
            }
            if (explicit.size() > 1) {
                findings.add(mixedFinding(explicit, DYNAMICJASPER));
            }
            return new Resolution(DYNAMICJASPER,
                    List.copyOf(findings), Set.copyOf(explicit));
        }
        if (explicit.size() > 1) {
            List<String> reasons =
                    nativeUnsupportedReasons(definition);
            ReportTableEngine winner =
                    reasons.isEmpty() ? NATIVE : FLATTEN;
            findings.add(mixedFinding(explicit, winner));
            return new Resolution(winner, List.copyOf(findings),
                    Set.copyOf(explicit));
        }
        if (explicit.size() == 1) {
            return new Resolution(explicit.iterator().next(),
                    List.of(), Set.copyOf(explicit));
        }
        ReportTableEngine stamped =
                nativeUnsupportedReasons(definition).isEmpty()
                        ? NATIVE : FLATTEN;
        return new Resolution(stamped, List.of(), Set.of());
    }

    /**
     * The definition as the one resolved lowering sees it (S12
     * wiring): every table's {@code engine} stamped to
     * {@link #resolveReportEngine}'s winner, so the compiler,
     * renderer fill and JRXML export cannot lower two tables of
     * one report two ways. Copy-on-write along the
     * bands/elements/table path only; a definition whose tables
     * already agree (absent counts as NATIVE, the
     * {@link #ofTable} default) is returned as-is. The authored
     * definition is never mutated — the override stays visible
     * through the resolution findings, and an unknown engine
     * value is left untouched for the validator to reject.
     */
    public static Map<String, Object> loweredDefinition(
            Map<String, Object> definition) {
        if (definition == null) {
            return null;
        }
        ReportTableEngine winner =
                resolveReportEngine(definition).engine();
        List<Map<String, Object>> bands =
                list(definition.get("bands"));
        List<Map<String, Object>> loweredBands = null;
        for (int bi = 0; bi < bands.size(); bi++) {
            List<Map<String, Object>> elements =
                    list(bands.get(bi).get("elements"));
            List<Map<String, Object>> loweredElements =
                    loweredElements(elements, winner);
            if (loweredElements != null) {
                if (loweredBands == null) {
                    loweredBands = new ArrayList<>(bands);
                }
                Map<String, Object> band =
                        new java.util.LinkedHashMap<>(
                                bands.get(bi));
                band.put("elements", loweredElements);
                loweredBands.set(bi, band);
            }
        }
        if (loweredBands == null) {
            return definition;
        }
        Map<String, Object> lowered =
                new java.util.LinkedHashMap<>(definition);
        lowered.put("bands", loweredBands);
        return lowered;
    }

    /** Stamped copy of {@code elements}, or null when every
     *  table already lowers as {@code winner}. */
    private static List<Map<String, Object>> loweredElements(
            List<Map<String, Object>> elements,
            ReportTableEngine winner) {
        List<Map<String, Object>> out = null;
        for (int i = 0; i < elements.size(); i++) {
            Map<String, Object> element = elements.get(i);
            Map<String, Object> lowered = null;
            String type = str(element.get("type"));
            if ("TABLE".equals(type)) {
                Map<String, Object> table =
                        map(element.get("table"));
                Object raw = table.get("engine");
                boolean known = raw == null || isEngine(raw);
                boolean agrees = raw == null
                        ? winner == NATIVE
                        : winner.name().equals(
                                String.valueOf(raw));
                if (known && !agrees && !table.isEmpty()) {
                    Map<String, Object> stampedTable =
                            new java.util.LinkedHashMap<>(table);
                    stampedTable.put("engine", winner.name());
                    lowered = new java.util.LinkedHashMap<>(
                            element);
                    lowered.put("table", stampedTable);
                }
            } else if ("CONTAINER".equals(type)) {
                // TABLE in a container is a validator error;
                // stamp anyway so resolution and lowering can
                // never disagree on a definition that reaches
                // the compiler unvalidated.
                Map<String, Object> container =
                        map(element.get("container"));
                String childKey = list(container.get("children"))
                        .isEmpty() ? "elements" : "children";
                List<Map<String, Object>> children =
                        loweredElements(
                                list(container.get(childKey)),
                                winner);
                if (children != null) {
                    Map<String, Object> stampedContainer =
                            new java.util.LinkedHashMap<>(
                                    container);
                    stampedContainer.put(childKey, children);
                    lowered = new java.util.LinkedHashMap<>(
                            element);
                    lowered.put("container",
                            stampedContainer);
                }
            }
            if (lowered != null) {
                if (out == null) {
                    out = new ArrayList<>(elements);
                }
                out.set(i, lowered);
            }
        }
        return out;
    }

    private static boolean isEngine(Object raw) {
        for (ReportTableEngine engine : values()) {
            if (engine.name().equals(String.valueOf(raw))) {
                return true;
            }
        }
        return false;
    }

    private static ReportValidationError mixedFinding(
            Set<ReportTableEngine> explicit,
            ReportTableEngine winner) {
        return new ReportValidationError("REPORT_ENGINE_MIXED",
                "$.bands",
                "Báo cáo trộn nhiều cách dựng bảng " + explicit
                        + "; cả báo cáo dùng một cách dựng "
                        + winner + " (bảng khó nhất thắng)");
    }

    private static void collectTables(
            List<Map<String, Object>> elements, String path,
            List<TableRef> out) {
        for (int i = 0; i < elements.size(); i++) {
            Map<String, Object> element = elements.get(i);
            String elementPath = path + "[" + i + "]";
            String type = str(element.get("type"));
            if ("TABLE".equals(type)) {
                Object raw = map(element.get("table")).get("engine");
                ReportTableEngine engine = null;
                if (raw != null) {
                    try {
                        engine = valueOf(String.valueOf(raw));
                    } catch (IllegalArgumentException unknown) {
                        engine = null;
                    }
                }
                out.add(new TableRef(elementPath, engine));
            } else if ("CONTAINER".equals(type)) {
                List<Map<String, Object>> children = list(
                        map(element.get("container")).get("children"));
                String childPath = elementPath + ".container.children";
                if (children.isEmpty()) {
                    children = list(map(element.get("container"))
                            .get("elements"));
                    childPath = elementPath + ".container.elements";
                }
                collectTables(children, childPath, out);
            }
        }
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
        boolean rootMergeInherited = ReportTableSemantics
                .tables(definition).stream().anyMatch(
                        table -> !ReportTableSemantics
                                .hasOwnGroups(table));
        if (rootMergeInherited) {
            for (Map<String, Object> group
                    : list(definition.get("groups"))) {
                if ("MERGE_ROWS".equals(
                        str(group.get("displayMode")))) {
                    reasons.add("MERGE_ROWS_GROUP");
                    break;
                }
                if ("NESTED_SUMMARY".equals(
                        str(group.get("displayMode")))) {
                    reasons.add("NESTED_SUMMARY_GROUP");
                    break;
                }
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
