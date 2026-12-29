package com.example.spike.report.domain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PARITY28-B table semantics (2026-12-28): additive IR fields on a
 * table element -- its own subDataset ({@code table.dataset}), its
 * own groups ({@code table.groups}), page carry-forward
 * ({@code table.carryForward}), per-column token policy
 * ({@code column.tokenPolicy}) and conditional style
 * ({@code column/element.conditionalStyle}). Absent fields keep the
 * legacy report-level meaning exactly, so old definitions render
 * unchanged.
 *
 * <p>One lowering per report still holds for the main tables. A
 * table that cannot share that lowering -- a MERGE_ROWS table
 * beside native tables, or an own-dataset table inside a FLATTEN
 * (merge) report -- is lowered as a synthetic subreport carrying
 * the same table element over its scoped dataset/groups
 * ({@link #foreignTables}); the renderer supplies its authorised
 * rows through the existing subreport channel, never a query.
 */
public final class ReportTableSemantics {

    public static final String TOKEN_EXPAND = "EXPAND_COLUMN";
    public static final String TOKEN_SCALE = "SCALE_FONT";
    public static final String TOKEN_BREAK = "BREAK_TOKEN";

    private ReportTableSemantics() {
    }

    /** Every TABLE element in band order (containers recursed). */
    public static List<Map<String, Object>> tables(
            Map<String, Object> definition) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> band
                : list(definition == null ? null
                        : definition.get("bands"))) {
            collectTables(list(band.get("elements")), out);
        }
        return out;
    }

    private static void collectTables(
            List<Map<String, Object>> elements,
            List<Map<String, Object>> out) {
        for (Map<String, Object> element : elements) {
            if ("TABLE".equals(str(element.get("type")))) {
                out.add(element);
            }
            Map<String, Object> container =
                    map(element.get("container"));
            collectTables(list(container.get("children")), out);
            collectTables(list(container.get("elements")), out);
        }
    }

    public static Map<String, Object> tableSpec(
            Map<String, Object> tableElement) {
        return map(tableElement == null ? null
                : tableElement.get("table"));
    }

    /** The table's own dataset, or the report dataset. */
    public static Map<String, Object> datasetOf(
            Map<String, Object> definition,
            Map<String, Object> tableElement) {
        Map<String, Object> own = map(tableSpec(tableElement)
                .get("dataset"));
        return own.isEmpty()
                ? map(definition == null ? null
                        : definition.get("dataset"))
                : own;
    }

    public static boolean hasOwnDataset(
            Map<String, Object> tableElement) {
        return !map(tableSpec(tableElement).get("dataset"))
                .isEmpty();
    }

    /** The table's own groups, or the report groups. */
    public static List<Map<String, Object>> groupsOf(
            Map<String, Object> definition,
            Map<String, Object> tableElement) {
        Object own = tableSpec(tableElement).get("groups");
        return own instanceof List
                ? list(own)
                : list(definition == null ? null
                        : definition.get("groups"));
    }

    public static boolean hasOwnGroups(
            Map<String, Object> tableElement) {
        return tableSpec(tableElement).get("groups")
                instanceof List;
    }

    public static boolean hasMergeGroup(
            Map<String, Object> definition,
            Map<String, Object> tableElement) {
        return groupsOf(definition, tableElement).stream()
                .anyMatch(ReportGroupMerge::isMergeGroup);
    }

    /** Any MERGE_ROWS group at report level or on any table. */
    public static boolean hasAnyMergeGroup(
            Map<String, Object> definition) {
        if (ReportGroupMerge.hasMergeGroup(definition)) {
            return true;
        }
        return tables(definition).stream().anyMatch(
                table -> hasOwnGroups(table)
                        && hasMergeGroup(definition, table));
    }

    /**
     * Definition view scoped to one table: dataset/groups replaced
     * by the table's own when authored. Same map when the table
     * inherits both (legacy path byte-identical).
     */
    public static Map<String, Object> scopedDefinition(
            Map<String, Object> definition,
            Map<String, Object> tableElement) {
        if (!hasOwnDataset(tableElement)
                && !hasOwnGroups(tableElement)) {
            return definition;
        }
        Map<String, Object> scoped =
                new LinkedHashMap<>(definition);
        scoped.put("dataset",
                datasetOf(definition, tableElement));
        scoped.put("groups",
                groupsOf(definition, tableElement));
        pruneOutOfScopeVariables(scoped);
        return scoped;
    }

    /**
     * A scoped/foreign definition carries only its table's
     * dataset: report variables whose expression reads a field
     * outside that dataset (e.g. the SPI amount-words total
     * over the root amount, or an authored grand total) belong
     * to the parent document. Carrying them into the scoped
     * compile made Jasper refuse the design ("Field not
     * found") once such a variable existed beside an
     * own-dataset table. Variables over scoped fields, and
     * variables built only on kept variables, stay.
     */
    static void pruneOutOfScopeVariables(
            Map<String, Object> scoped) {
        Object raw = scoped.get("variables");
        if (!(raw instanceof List<?> variables)
                || variables.isEmpty()) {
            return;
        }
        java.util.Set<String> fields = new java.util.HashSet<>();
        Map<String, Object> dataset = map(scoped.get("dataset"));
        for (Map<String, Object> field
                : list(dataset.get("fields"))) {
            if (str(field.get("key")) != null) {
                fields.add(str(field.get("key")));
            }
        }
        for (Map<String, Object> field
                : list(map(dataset.get("detail")).get("fields"))) {
            if (str(field.get("key")) != null) {
                fields.add(str(field.get("key")));
            }
        }
        java.util.Set<String> kept = new java.util.HashSet<>();
        List<Object> out = new ArrayList<>();
        boolean changed = true;
        List<Map<String, Object>> pending =
                new ArrayList<>(list(raw));
        while (changed) {
            changed = false;
            var iterator = pending.iterator();
            while (iterator.hasNext()) {
                Map<String, Object> variable = iterator.next();
                java.util.Set<String> fieldRefs =
                        new java.util.HashSet<>();
                java.util.Set<String> variableRefs =
                        new java.util.HashSet<>();
                collectRefs(map(variable.get("expression")),
                        fieldRefs, variableRefs);
                if (fields.containsAll(fieldRefs)
                        && kept.containsAll(variableRefs)) {
                    out.add(variable);
                    if (str(variable.get("key")) != null) {
                        kept.add(str(variable.get("key")));
                    }
                    iterator.remove();
                    changed = true;
                }
            }
        }
        if (out.size() != variables.size()) {
            if (out.isEmpty()) {
                scoped.remove("variables");
            } else {
                scoped.put("variables", out);
            }
        }
    }

    private static void collectRefs(Map<String, Object> expr,
            java.util.Set<String> fieldRefs,
            java.util.Set<String> variableRefs) {
        if (expr == null || expr.isEmpty()) {
            return;
        }
        String kind = str(expr.get("kind"));
        if ("FIELD".equals(kind) && str(expr.get("ref")) != null) {
            fieldRefs.add(str(expr.get("ref")));
        } else if ("VARIABLE".equals(kind)
                && str(expr.get("ref")) != null) {
            variableRefs.add(str(expr.get("ref")));
        }
        for (Map<String, Object> arg : list(expr.get("args"))) {
            collectRefs(arg, fieldRefs, variableRefs);
        }
    }

    // ---- carry-forward -------------------------------------------

    public static Map<String, Object> carryOf(
            Map<String, Object> tableElement) {
        return map(tableSpec(tableElement).get("carryForward"));
    }

    /** Cumulative row at each page end. Legacy footerMode PAGE
     *  is the same declaration. */
    public static boolean pageTotal(
            Map<String, Object> tableElement) {
        Map<String, Object> carry = carryOf(tableElement);
        if (carry.get("pageTotal") instanceof Boolean flag) {
            return flag;
        }
        return "PAGE".equals(str(tableSpec(tableElement)
                .get("footerMode")));
    }

    /** Opening ("Mang sang") row at the top of pages 2+. */
    public static boolean broughtForward(
            Map<String, Object> tableElement) {
        return Boolean.TRUE.equals(
                carryOf(tableElement).get("broughtForward"));
    }

    public static boolean carryEnabled(
            Map<String, Object> tableElement) {
        return pageTotal(tableElement)
                || broughtForward(tableElement);
    }

    /**
     * Columns carried across pages: the authored columnKeys, else
     * every column with a footer aggregate. Only these columns
     * print a value on the carry rows; the label sits in the
     * footer label span (or the first non-carried column).
     */
    public static List<String> carryColumnKeys(
            Map<String, Object> tableElement) {
        List<String> authored = new ArrayList<>();
        for (Object key : list(carryOf(tableElement)
                .get("columnKeys"))) {
            if (key != null) {
                authored.add(String.valueOf(key));
            }
        }
        if (!authored.isEmpty()) {
            return authored;
        }
        List<String> out = new ArrayList<>();
        for (Map<String, Object> column
                : list(tableSpec(tableElement).get("columns"))) {
            if (column.get("footerExpression") != null
                    && str(column.get("key")) != null) {
                out.add(str(column.get("key")));
            }
        }
        return out;
    }

    public static String pageTotalLabel(
            Map<String, Object> tableElement) {
        String label = str(carryOf(tableElement)
                .get("pageTotalLabel"));
        return label == null || label.isBlank()
                ? "Cộng cuối trang" : label;
    }

    public static String broughtForwardLabel(
            Map<String, Object> tableElement) {
        String label = str(carryOf(tableElement)
                .get("broughtForwardLabel"));
        return label == null || label.isBlank()
                ? "Mang sang" : label;
    }

    // ---- token policy / conditional style ------------------------

    public static String tokenPolicyOf(
            Map<String, Object> column) {
        String policy = column == null ? null
                : str(column.get("tokenPolicy"));
        return policy == null ? TOKEN_EXPAND : policy;
    }

    public static Map<String, Object> conditionalOf(
            Map<String, Object> holder) {
        Map<String, Object> conditional =
                map(holder == null ? null
                        : holder.get("conditionalStyle"));
        return conditional.isEmpty() ? null : conditional;
    }

    /** I4-06 multi-rule: conditionalStyles when present,
     *  else the legacy single conditionalStyle. */
    public static List<Map<String, Object>> conditionalRulesOf(
            Map<String, Object> holder) {
        if (holder != null
                && holder.get("conditionalStyles")
                        instanceof List<?> raw
                && !raw.isEmpty()) {
            return list(holder.get("conditionalStyles"));
        }
        Map<String, Object> single = conditionalOf(holder);
        return single == null ? List.of() : List.of(single);
    }

    /** Rules painting one cell: ROW rules from every column
     *  plus CELL rules of the owning column, in column/rule
     *  order; later rules win per property. */
    public static List<Map<String, Object>> applicableRules(
            Map<String, Object> tableElement, String columnKey) {
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, Object> table =
                map(tableElement == null ? null
                        : tableElement.get("table"));
        for (Map<String, Object> column
                : list(table.get("columns"))) {
            for (Map<String, Object> rule
                    : conditionalRulesOf(column)) {
                if ("ROW".equals(str(rule.get("scope")))
                        || columnKey != null && columnKey.equals(
                                str(column.get("key")))) {
                    out.add(rule);
                }
            }
        }
        return out;
    }

    // ---- foreign (mixed-lowering) tables -------------------------

    /**
     * Tables that cannot share the report lowering and must ride
     * a synthetic subreport: under a FLATTEN winner every table
     * past the first, and any own-dataset table; under a NATIVE
     * winner a table whose own groups merge rows. A single
     * legacy table is never foreign.
     */
    public static List<Map<String, Object>> foreignTables(
            Map<String, Object> definition,
            ReportTableEngine winner) {
        List<Map<String, Object>> all = tables(definition);
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            Map<String, Object> table = all.get(i);
            boolean foreign = switch (winner) {
                case FLATTEN -> i > 0 || hasOwnDataset(table);
                case NATIVE -> hasOwnGroups(table)
                        && hasMergeGroup(definition, table);
                case DYNAMICJASPER -> i > 0
                        || hasOwnDataset(table);
            };
            if (foreign) {
                out.add(table);
            }
        }
        return out;
    }

    /** Synthetic subreport key for a foreign table. */
    public static String foreignReportKey(
            Map<String, Object> tableElement) {
        // Definition key pattern ^[A-Za-z][A-Za-z0-9_-]{0,63}$
        return "parity28b-table-"
                + String.valueOf(tableElement.get("key"))
                        .replaceAll("[^A-Za-z0-9_-]", "-");
    }

    /**
     * Scoped single-table definition for a foreign table: same
     * page/styles/parameters, its dataset/groups, one DETAIL band
     * holding the table (engine stamped to its own lowering:
     * MERGE_ROWS tables FLATTEN, others NATIVE). Group bands of
     * the parent are not carried: a foreign table's groups are
     * its own and render as group rows inside the table.
     */
    public static Map<String, Object> foreignDefinition(
            Map<String, Object> definition,
            Map<String, Object> tableElement) {
        Map<String, Object> scoped =
                new LinkedHashMap<>(definition);
        scoped.put("key", foreignReportKey(tableElement));
        scoped.put("dataset",
                datasetOf(definition, tableElement));
        scoped.put("groups",
                groupsOf(definition, tableElement));
        Map<String, Object> element =
                new LinkedHashMap<>(tableElement);
        Map<String, Object> spec =
                new LinkedHashMap<>(tableSpec(tableElement));
        spec.remove("dataset");
        spec.remove("groups");
        spec.put("engine", hasMergeGroup(definition, tableElement)
                ? "FLATTEN" : "NATIVE");
        element.put("table", spec);
        element.put("x", Map.of("value", 0, "unit", "mm"));
        element.put("y", Map.of("value", 0, "unit", "mm"));
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("key", "detail");
        detail.put("type", "DETAIL");
        detail.put("height", element.get("height"));
        detail.put("elements", List.of(element));
        // Only the table itself: title/summary/page bands belong
        // to the parent document and must not repeat per table.
        List<Map<String, Object>> bands = new ArrayList<>();
        bands.add(detail);
        scoped.put("bands", bands);
        pruneOutOfScopeVariables(scoped);
        return scoped;
    }

    /**
     * Parent definition with each foreign table replaced by a
     * SUBREPORT element of the same key/geometry, so band order,
     * float stacking and page flow stay authored.
     */
    public static Map<String, Object> parentWithForeign(
            Map<String, Object> definition,
            List<Map<String, Object>> foreign) {
        if (foreign.isEmpty()) {
            return definition;
        }
        java.util.Set<String> keys = new java.util.HashSet<>();
        foreign.forEach(t -> keys.add(str(t.get("key"))));
        Map<String, Object> out = new LinkedHashMap<>(definition);
        List<Map<String, Object>> bands = new ArrayList<>();
        // PARITY28-B: a foreign table authored in DETAIL cannot
        // stay there under a FLATTEN winner — the detail band
        // repeats per root row and the flatten compiler emits
        // only the winner table's cells, so the subreport never
        // printed (designer PART1: table 2 missing in every
        // export). It moves to the head of SUMMARY, after the
        // detail rows and group footers, before the authored
        // closing. Under a NATIVE winner the native band stacks
        // beside elements in authored order, so it stays.
        boolean flattenWinner = ReportTableEngine
                .resolveReportEngine(definition).engine()
                == ReportTableEngine.FLATTEN;
        List<Map<String, Object>> deferred = new ArrayList<>();
        for (Map<String, Object> band
                : list(definition.get("bands"))) {
            Map<String, Object> copy = new LinkedHashMap<>(band);
            List<Map<String, Object>> elements = new ArrayList<>();
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                if ("TABLE".equals(str(element.get("type")))
                        && keys.contains(str(element.get("key")))) {
                    Map<String, Object> sub =
                            new LinkedHashMap<>();
                    sub.put("key", element.get("key"));
                    sub.put("type", "SUBREPORT");
                    sub.put("x", element.get("x"));
                    sub.put("y", element.get("y"));
                    sub.put("width", element.get("width"));
                    sub.put("height", element.get("height"));
                    if (element.get("printWhen") != null) {
                        sub.put("printWhen",
                                element.get("printWhen"));
                    }
                    sub.put("subreport", Map.of("reportKey",
                            foreignReportKey(element),
                            "parameters", List.of()));
                    if (flattenWinner && "DETAIL".equals(
                            str(band.get("type")))) {
                        sub.put("y", Map.of("value", 0,
                                "unit", "mm"));
                        deferred.add(sub);
                    } else {
                        elements.add(sub);
                    }
                } else {
                    elements.add(element);
                }
            }
            copy.put("elements", elements);
            bands.add(copy);
        }
        if (!deferred.isEmpty()) {
            Map<String, Object> summary = null;
            for (Map<String, Object> band : bands) {
                if ("SUMMARY".equals(str(band.get("type")))) {
                    summary = band;
                    break;
                }
            }
            if (summary == null) {
                summary = new LinkedHashMap<>();
                summary.put("key", "summary");
                summary.put("type", "SUMMARY");
                summary.put("height", Map.of("value", 8,
                        "unit", "mm"));
                summary.put("elements", new ArrayList<>());
                bands.add(summary);
            }
            List<Map<String, Object>> elements =
                    new ArrayList<>(deferred);
            elements.addAll(list(summary.get("elements")));
            summary.put("elements", elements);
        }
        out.put("bands", bands);
        return out;
    }

    // ---- column totals over computed columns (PAIRED28-C3 F2) ----

    /**
     * Aggregate argument for a column total. A footer/group-footer
     * aggregate authored as {@code SUM(FIELD <columnKey>)} means
     * "total of this column": when the column detail expression is
     * computed (e.g. quantity x unit price on a borrowed system
     * field key), the aggregate must run over the detail expression
     * values, never over the raw field that happens to share the
     * column key. Returns the argument to aggregate, or null when
     * the aggregate has no argument.
     */
    public static Map<String, Object> columnTotalArgument(
            Map<String, Object> column,
            Map<String, Object> aggregate) {
        if (aggregate == null || aggregate.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> args = list(aggregate.get("args"));
        if (args.isEmpty()) {
            return null;
        }
        Map<String, Object> arg = args.get(0);
        Map<String, Object> detail = map(column == null ? null
                : column.get("expression"));
        if (!detail.isEmpty()
                && "FIELD".equals(str(arg.get("kind")))
                && str(arg.get("ref")) != null
                && str(arg.get("ref")).equals(
                        str(column.get("key")))
                && !("FIELD".equals(str(detail.get("kind")))
                        && str(arg.get("ref")).equals(
                                str(detail.get("ref"))))) {
            return detail;
        }
        return arg;
    }

    /** Aggregate expression with its argument normalised per
     *  {@link #columnTotalArgument}; same map when already right. */
    public static Map<String, Object> normalizedColumnTotal(
            Map<String, Object> column,
            Map<String, Object> aggregate) {
        Map<String, Object> argument =
                columnTotalArgument(column, aggregate);
        if (argument == null
                || argument == list(aggregate.get("args")).get(0)) {
            return aggregate;
        }
        Map<String, Object> copy = new LinkedHashMap<>(aggregate);
        List<Object> args = new ArrayList<>();
        args.add(deepCopy(argument));
        List<Map<String, Object>> rest =
                list(aggregate.get("args"));
        for (int i = 1; i < rest.size(); i++) {
            args.add(deepCopy(rest.get(i)));
        }
        copy.put("args", args);
        return copy;
    }

    /**
     * Deep-copied definition whose column footer/group-footer
     * aggregates run over the column detail expression (see
     * {@link #columnTotalArgument}). Legacy definitions authored
     * before the designer emitted the computed argument render the
     * column total they display, not a raw-field sum. The authored
     * definition is never mutated.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> normalizeColumnTotals(
            Map<String, Object> definition) {
        if (definition == null) {
            return null;
        }
        Map<String, Object> copy =
                (Map<String, Object>) deepCopy(definition);
        for (Map<String, Object> table : tables(copy)) {
            for (Map<String, Object> column
                    : list(tableSpec(table).get("columns"))) {
                for (String prop : List.of("footerExpression",
                        "groupFooterExpression")) {
                    Map<String, Object> aggregate =
                            map(column.get(prop));
                    if (!aggregate.isEmpty()) {
                        column.put(prop, normalizedColumnTotal(
                                column, aggregate));
                    }
                }
            }
        }
        return copy;
    }

    static Object deepCopy(Object value) {
        if (value instanceof Map<?, ?> mapValue) {
            Map<String, Object> copy = new LinkedHashMap<>();
            mapValue.forEach((k, v) -> copy.put(
                    String.valueOf(k), deepCopy(v)));
            return copy;
        }
        if (value instanceof List<?> listValue) {
            List<Object> copy = new ArrayList<>();
            listValue.forEach(item -> copy.add(deepCopy(item)));
            return copy;
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) {
        return value instanceof Map
                ? (Map<String, Object>) value : Map.of();
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> list(Object value) {
        return value instanceof List
                ? (List<Map<String, Object>>) value : List.of();
    }

    static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
