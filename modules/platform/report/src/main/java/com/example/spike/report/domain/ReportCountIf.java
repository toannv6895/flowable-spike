package com.example.spike.report.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Dataset-scope COUNTIF(condition) for printWhen (F-C6-AGG-PRINTWHEN).
 *
 * <p>An authored printWhen such as
 * {@code COUNTIF(trang_thai = 'Quá hạn') > 0} is a condition over the
 * whole authorised dataset, not over the first row: a warning in the
 * title band must show when any row matches, even when the first row
 * does not. Jasper variables cannot express that in a title band
 * (they have not folded any detail row yet when the title prints),
 * so — like {@link ReportFinalTotals} — each distinct COUNTIF node in
 * a band/element printWhen is precomputed from the authorised rows
 * before fill and bound as a renderer-owned hidden parameter
 * ({@code __countif_<n>}). The compiler rewrites the node to that
 * parameter; template authors can never name it (parameter allowlist).
 *
 * <p>Semantics: the single argument is a row-level boolean condition
 * evaluated once per authorised row; COUNTIF is the number of rows
 * where it is true (0 when none, including an empty dataset). A
 * condition reading a masked field yields null here; the dependency
 * DAG already refuses a masked printWhen before fill, so no masked
 * count can be inferred from the parameter. Nested aggregates inside
 * the condition are refused by the validator/analyzer.
 */
public final class ReportCountIf {

    private ReportCountIf() {
    }

    public static String parameterName(int index) {
        return "__countif_" + index;
    }

    public static boolean isCountIf(Map<String, Object> expr) {
        return expr != null
                && "FUNCTION".equals(str(expr.get("kind")))
                && "COUNTIF".equals(str(expr.get("function")));
    }

    /** Distinct COUNTIF nodes in band/element printWhen, in
     *  first-use order (band printWhen, then elements in order,
     *  container children recursed). Index = hidden parameter. */
    public static List<Map<String, Object>> nodes(
            Map<String, Object> definition) {
        Map<String, Map<String, Object>> found =
                new LinkedHashMap<>();
        if (definition == null) {
            return List.of();
        }
        for (Map<String, Object> band : list(definition.get("bands"))) {
            collect(map(band.get("printWhen")), found);
            for (Map<String, Object> element
                    : list(band.get("elements"))) {
                collectElement(element, found);
            }
        }
        return List.copyOf(found.values());
    }

    public static boolean containsCountIf(
            Map<String, Object> definition) {
        return !nodes(definition).isEmpty();
    }

    private static void collectElement(Map<String, Object> element,
            Map<String, Map<String, Object>> found) {
        collect(map(element.get("printWhen")), found);
        Map<String, Object> container = map(element.get("container"));
        List<Map<String, Object>> children =
                list(container.get("children"));
        if (children.isEmpty()) {
            children = list(container.get("elements"));
        }
        for (Map<String, Object> child : children) {
            collectElement(child, found);
        }
    }

    private static void collect(Map<String, Object> expr,
            Map<String, Map<String, Object>> found) {
        if (expr.isEmpty()) {
            return;
        }
        if (isCountIf(expr)) {
            found.putIfAbsent(canonical(expr), expr);
            return;
        }
        for (Map<String, Object> arg : list(expr.get("args"))) {
            collect(arg, found);
        }
    }

    /** Rewrites every COUNTIF node to its hidden parameter.
     *  Unknown nodes (not collected from this definition) stay
     *  untouched so the expression compiler refuses them. */
    public static Map<String, Object> rewrite(
            Map<String, Object> expr,
            Map<String, Object> definition) {
        if (expr == null) {
            return null;
        }
        List<Map<String, Object>> nodes = nodes(definition);
        if (nodes.isEmpty()) {
            return expr;
        }
        Map<String, Integer> indexByCanonical =
                new LinkedHashMap<>();
        for (int i = 0; i < nodes.size(); i++) {
            indexByCanonical.put(canonical(nodes.get(i)), i);
        }
        return rewriteNode(expr, indexByCanonical);
    }

    private static Map<String, Object> rewriteNode(
            Map<String, Object> expr,
            Map<String, Integer> indexByCanonical) {
        if (isCountIf(expr)) {
            Integer index = indexByCanonical.get(canonical(expr));
            if (index == null) {
                return expr;
            }
            Map<String, Object> bound = new LinkedHashMap<>();
            bound.put("kind", "PARAMETER");
            bound.put("ref", parameterName(index));
            return bound;
        }
        List<Map<String, Object>> args = list(expr.get("args"));
        if (args.isEmpty()) {
            return expr;
        }
        Map<String, Object> copy = new LinkedHashMap<>(expr);
        List<Map<String, Object>> rewritten = new ArrayList<>();
        for (Map<String, Object> arg : args) {
            rewritten.add(rewriteNode(arg, indexByCanonical));
        }
        copy.put("args", rewritten);
        return copy;
    }

    /** Hidden parameter values from the authorised rows only. */
    public static Map<String, Object> compute(
            Map<String, Object> definition,
            List<Map<String, Object>> rows,
            Map<String, Object> parameters,
            Set<String> maskedFieldKeys) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> nodes = nodes(definition);
        if (nodes.isEmpty()) {
            return out;
        }
        Set<String> masked = maskedFieldKeys == null
                ? Set.of() : maskedFieldKeys;
        ReportExpressionEvaluator evaluator =
                new ReportExpressionEvaluator();
        for (int i = 0; i < nodes.size(); i++) {
            List<Map<String, Object>> args =
                    list(nodes.get(i).get("args"));
            Map<String, Object> condition =
                    args.isEmpty() ? Map.of() : args.get(0);
            if (readsMaskedField(condition, masked)) {
                out.put(parameterName(i), null);
                continue;
            }
            long count = 0;
            for (Map<String, Object> row : rows == null
                    ? List.<Map<String, Object>>of() : rows) {
                ReportExpressionEvaluator.TypedValue value =
                        evaluator.evaluateTyped(condition,
                                new ReportExpressionEvaluator.Context(
                                        row,
                                        parameters == null
                                                ? Map.of() : parameters,
                                        Map.of(), masked, Set.of()));
                if (value.state()
                        == ReportExpressionEvaluator.ValueState.VALUE
                        && Boolean.TRUE.equals(value.value())) {
                    count++;
                }
            }
            out.put(parameterName(i), BigDecimal.valueOf(count));
        }
        return out;
    }

    private static boolean readsMaskedField(
            Map<String, Object> expr, Set<String> masked) {
        if (masked.isEmpty() || expr.isEmpty()) {
            return false;
        }
        if ("FIELD".equals(str(expr.get("kind")))
                && masked.contains(str(expr.get("ref")))) {
            return true;
        }
        for (Map<String, Object> arg : list(expr.get("args"))) {
            if (readsMaskedField(arg, masked)) {
                return true;
            }
        }
        return false;
    }

    /** Stable identity of an AST node (sorted keys, recursive). */
    static String canonical(Object value) {
        if (value instanceof Map<?, ?> raw) {
            StringBuilder out = new StringBuilder("{");
            for (Map.Entry<String, Object> entry
                    : new TreeMap<>(stringMap(raw)).entrySet()) {
                out.append(entry.getKey()).append('=')
                        .append(canonical(entry.getValue()))
                        .append(';');
            }
            return out.append('}').toString();
        }
        if (value instanceof List<?> raw) {
            StringBuilder out = new StringBuilder("[");
            for (Object item : raw) {
                out.append(canonical(item)).append(';');
            }
            return out.append(']').toString();
        }
        return String.valueOf(value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> stringMap(Map<?, ?> raw) {
        return (Map<String, Object>) raw;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map
                ? (Map<String, Object>) value : Map.of();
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
        return value instanceof String s ? s : null;
    }
}
