package com.example.spike.report.domain;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Final REPORT-scope aggregate values, precomputed from the authorised
 * rows before fill. A percentage such as groupTotal / grandTotal cannot
 * be expressed with Jasper evaluationTime alone: delaying the text field
 * to REPORT evaluates the numerator with its final (last group) value,
 * while evaluating at the group footer sees a running denominator.
 * Variables declared {@code evaluationTime=REPORT} with REPORT reset and
 * a per-row expression are therefore also bound as a hidden parameter
 * ({@code __final_<key>}, renderer-filled only) and references to them
 * compile to that parameter, so the numerator is captured at its band
 * while the denominator is the true final total.
 *
 * <p>Aggregation mirrors Jasper variable semantics: null row values are
 * skipped, SUM/COUNT start at zero, COUNT counts every non-null value
 * (text codes included, not only numbers), AVERAGE divides by the
 * non-null numeric count, MIN/MAX are null when no value exists.
 * expression reads a masked field yields null here; the DAG taint gate
 * already masks every display path that reads such a variable, so no
 * masked total can be inferred from the parameter.
 */
public final class ReportFinalTotals {

    private ReportFinalTotals() {
    }

    public static String parameterName(String variableKey) {
        return "__final_" + variableKey;
    }

    /** Variables eligible for final-total binding. */
    public static Set<String> finalVariableKeys(
            Map<String, Object> definition) {
        Set<String> keys = new LinkedHashSet<>();
        for (Map<String, Object> variable
                : list(definition.get("variables"))) {
            String key = str(variable.get("key"));
            String calculation = str(variable.get("calculation"));
            String increment = str(variable.get("incrementScope"));
            if (key == null
                    || !Set.of("SUM", "COUNT", "AVERAGE", "MIN", "MAX")
                            .contains(calculation == null ? "" : calculation)
                    || !"REPORT".equals(str(variable.get("resetScope")))
                    || !"REPORT".equals(str(variable.get("evaluationTime")))
                    || (increment != null && !"REPORT".equals(increment))
                    || !evaluable(map(variable.get("expression")))) {
                continue;
            }
            keys.add(key);
        }
        return keys;
    }

    /** Hidden parameter values for every eligible variable. */
    public static Map<String, Object> compute(
            Map<String, Object> definition,
            List<Map<String, Object>> rows,
            Map<String, Object> parameters,
            Set<String> maskedFieldKeys) {
        Map<String, Object> out = new LinkedHashMap<>();
        Set<String> masked = maskedFieldKeys == null
                ? Set.of() : maskedFieldKeys;
        ReportExpressionEvaluator evaluator = new ReportExpressionEvaluator();
        for (Map<String, Object> variable
                : list(definition.get("variables"))) {
            String key = str(variable.get("key"));
            if (key == null
                    || !finalVariableKeys(definition).contains(key)) {
                continue;
            }
            Map<String, Object> expression = map(variable.get("expression"));
            if (readsMaskedField(expression, masked)) {
                out.put(parameterName(key), null);
                continue;
            }
            BigDecimal sum = BigDecimal.ZERO;
            BigDecimal min = null;
            BigDecimal max = null;
            long count = 0;
            for (Map<String, Object> row
                    : rows == null ? List.<Map<String, Object>>of() : rows) {
                ReportExpressionEvaluator.TypedValue value =
                        evaluator.evaluateTyped(expression,
                                new ReportExpressionEvaluator.Context(
                                        row,
                                        parameters == null
                                                ? Map.of() : parameters,
                                        Map.of(), masked, Set.of()));
                if (value.state()
                        != ReportExpressionEvaluator.ValueState.VALUE
                        || value.value() == null) {
                    continue;
                }
                if ("COUNT".equals(
                        str(variable.get("calculation")))) {
                    // Jasper COUNT counts non-null expressions of
                    // any type; requiring Number made COUNT(code)
                    // denominators silently zero (QA pagination).
                    count++;
                    continue;
                }
                if (!(value.value() instanceof Number number)) {
                    continue;
                }
                BigDecimal decimal = new BigDecimal(number.toString());
                sum = sum.add(decimal);
                count++;
                min = min == null || decimal.compareTo(min) < 0
                        ? decimal : min;
                max = max == null || decimal.compareTo(max) > 0
                        ? decimal : max;
            }
            BigDecimal result = switch (str(variable.get("calculation"))) {
                case "COUNT" -> BigDecimal.valueOf(count);
                case "AVERAGE" -> count == 0 ? null
                        : sum.divide(BigDecimal.valueOf(count),
                                MathContext.DECIMAL64);
                case "MIN" -> min;
                case "MAX" -> max;
                default -> sum;
            };
            out.put(parameterName(key), result);
        }
        return out;
    }

    private static boolean evaluable(Map<String, Object> expr) {
        if (expr.isEmpty()) {
            return false;
        }
        String kind = str(expr.get("kind"));
        if (kind == null) {
            return false;
        }
        switch (kind) {
            case "LITERAL", "FIELD", "PARAMETER" -> {
                return true;
            }
            case "FUNCTION" -> {
                if (!Set.of("COALESCE", "ABS", "ROUND")
                        .contains(str(expr.get("function")))) {
                    return false;
                }
            }
            case "BINARY", "CONDITIONAL" -> {
                // fall through to args
            }
            default -> {
                return false;
            }
        }
        for (Map<String, Object> arg : list(expr.get("args"))) {
            if (!evaluable(arg)) {
                return false;
            }
        }
        return true;
    }

    private static boolean readsMaskedField(Map<String, Object> expr,
                                            Set<String> masked) {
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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        if (!(value instanceof List<?> raw)) {
            return List.of();
        }
        java.util.List<Map<String, Object>> out = new java.util.ArrayList<>();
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
