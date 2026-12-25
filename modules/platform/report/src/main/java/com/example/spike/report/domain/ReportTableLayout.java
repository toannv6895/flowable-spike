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
     *  hidden columns kept for the designer but absent from result). */
    public record Parsed(List<Map<String, Object>> columns,
                         ReportColumnLayout.Result result,
                         ReportColumnLayout.OverflowPolicy policy) {
    }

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
        Map<String, Object> table = map(tableElement.get("table"));
        double usableMm = usableOverrideMm > 0 ? usableOverrideMm
                : lengthMm(map(tableElement.get("width")));
        ReportColumnLayout.OverflowPolicy policy = policy(table);
        List<ReportColumnLayout.Diagnostic> diagnostics = new ArrayList<>();
        if (policy == null) {
            diagnostics.add(new ReportColumnLayout.Diagnostic(
                    "OVERFLOW_POLICY", -1, true,
                    "Cách xử lý tràn cột không thuộc danh sách cho phép"));
            policy = ReportColumnLayout.OverflowPolicy.DESIGN_ERROR;
        }
        List<Map<String, Object>> authored = list(table.get("columns"));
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
                    sensitive));
        }
        Set<String> explicitFieldKeys = new LinkedHashSet<>();
        for (Map<String, Object> column : authored) {
            Map<String, Object> expression = map(column.get("expression"));
            if (!Boolean.TRUE.equals(column.get("dynamic"))
                    && "FIELD".equals(str(expression.get("kind")))) {
                explicitFieldKeys.add(str(expression.get("ref")));
            }
        }
        List<Map<String, Object>> columns = new ArrayList<>();
        List<ReportColumnLayout.Column> specs = new ArrayList<>();
        for (Map<String, Object> column : authored) {
            if (Boolean.TRUE.equals(column.get("dynamic"))) {
                ReportColumnLayout.Column template =
                        spec(column, sensitiveFields);
                List<ReportColumnLayout.Column> expanded =
                        ReportColumnLayout.expandDynamic(template,
                                dynamicFields, explicitFieldKeys,
                                diagnostics);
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
                    copy.put("expression", Map.of("kind", "FIELD",
                            "ref", leaf.key()));
                    columns.add(copy);
                    specs.add(leaf);
                }
            } else {
                columns.add(column);
                specs.add(spec(column, sensitiveFields));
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
            groups.add(group(group, diagnostics, 0));
        }
        ReportColumnLayout.Result solved = ReportColumnLayout.solve(
                usableMm, landscapeUsableMm, specs, groups, policy,
                quantumMm);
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
        return new Parsed(List.copyOf(columns), solved, policy);
    }

    private static ReportColumnLayout.Column spec(
            Map<String, Object> column, Set<String> sensitiveFields) {
        double width = lengthMm(map(column.get("width")));
        double preferred = column.get("preferredWidth") != null
                ? lengthMm(map(column.get("preferredWidth"))) : width;
        double min = column.get("minWidth") != null
                ? lengthMm(map(column.get("minWidth")))
                : Math.min(preferred, 5);
        Map<String, Object> expression = map(column.get("expression"));
        boolean sensitive = "FIELD".equals(str(expression.get("kind")))
                && sensitiveFields.contains(str(expression.get("ref")));
        return new ReportColumnLayout.Column(
                str(column.get("key")), str(column.get("label")), min,
                preferred, Boolean.TRUE.equals(column.get("fixed")),
                column.get("flexWeight") instanceof Number n
                        ? n.doubleValue() : 0,
                !Boolean.FALSE.equals(column.get("allowWrap")),
                !Boolean.FALSE.equals(column.get("allowShrink")),
                !Boolean.FALSE.equals(column.get("visible")), sensitive);
    }

    private static ReportColumnLayout.Group group(
            Map<String, Object> group,
            List<ReportColumnLayout.Diagnostic> diagnostics, int depth) {
        List<Object> children = new ArrayList<>();
        Object raw = group.get("children");
        if (raw instanceof List<?> list) {
            for (Object child : list) {
                if (child instanceof String key) {
                    children.add(key);
                } else if (child instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> nested = (Map<String, Object>) child;
                    children.add(group(nested, diagnostics, depth + 1));
                } else {
                    diagnostics.add(new ReportColumnLayout.Diagnostic(
                            "GROUP_CHILD", -1, true,
                            "Phần tử nhóm cột không hợp lệ"));
                }
            }
        }
        return new ReportColumnLayout.Group(str(group.get("key")),
                str(group.get("label")), List.copyOf(children));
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
}
