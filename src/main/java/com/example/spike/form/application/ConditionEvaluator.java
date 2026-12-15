package com.example.spike.form.application;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import com.example.spike.form.domain.ConditionTypes;
import com.example.spike.form.domain.FormFields;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Server-side evaluator for the form condition tree, mirroring the frontend
 * semantics in {@code frontend/src/formspike/condition.ts}:
 * {@code and/or/not}, strict {@code eq/ne} (no type coercion, numbers compare
 * numerically), {@code gt/gte/lt/lte} on numbers or strings,
 * {@code empty} = null or "", {@code notEmpty} its inverse, and
 * {@code in} = strict membership. A missing variable reads as null.
 * The legacy {@code {"type": ...}} node format is accepted too.
 * Raw string expressions in the {@code flw.*} helper grammar
 * ({@link FlwExpressionEvaluator}: flw.isEmpty/flw.isNotEmpty/flw.currentUser)
 * are evaluated server-side. Other raw strings are rejected at
 * validate/deploy time ({@code rawConditionNotSupported}); the fail-open
 * fallback below only still applies to definitions deployed before that
 * rule, whose stored content is not re-validated on submit.
 */
@Component
public class ConditionEvaluator {

    private final FlwExpressionEvaluator flwEvaluator;

    public ConditionEvaluator(FlwExpressionEvaluator flwEvaluator) {
        this.flwEvaluator = flwEvaluator;
    }

    public boolean evaluate(JsonNode condition, Map<String, Object> variables) {
        return evaluate(condition, variables, null);
    }

    /** Actor feeds {@code flw.currentUser} in raw-string conditions. */
    public boolean evaluate(JsonNode condition, Map<String, Object> variables, String actor) {
        if (condition == null || condition.isNull()) {
            return true;
        }
        if (condition.isString()) {
            Boolean flw = flwEvaluator.evaluate(condition.asString(), variables, actor);
            return flw == null || flw;
        }
        if (!condition.isObject()) {
            return true;
        }
        String op = text(condition, FormFields.OP);
        if (op == null) {
            String type = text(condition, FormFields.TYPE);
            if (ConditionTypes.COMPARISON.equals(type)) {
                return compare(text(condition, FormFields.OPERATOR),
                        variables.get(text(condition, FormFields.VARIABLE)),
                        toJava(condition.get(FormFields.VALUE)));
            }
            op = type;
        }
        if (op == null) {
            return true;
        }
        return switch (op) {
            case ConditionTypes.AND -> children(condition).stream()
                    .allMatch(child -> evaluate(child, variables, actor));
            case ConditionTypes.OR -> children(condition).stream()
                    .anyMatch(child -> evaluate(child, variables, actor));
            case ConditionTypes.NOT -> !evaluate(child(condition), variables, actor);
            case ConditionTypes.EMPTY -> isEmpty(variables.get(text(condition, FormFields.VARIABLE)));
            case ConditionTypes.NOT_EMPTY -> !isEmpty(variables.get(text(condition, FormFields.VARIABLE)));
            case ConditionTypes.OP_IN -> {
                Object actual = variables.get(text(condition, FormFields.VARIABLE));
                JsonNode values = condition.get(FormFields.VALUES);
                if (values == null || !values.isArray()) {
                    values = condition.get(FormFields.VALUE);
                }
                boolean found = false;
                if (values != null && values.isArray()) {
                    for (JsonNode candidate : values) {
                        if (strictEquals(actual, toJava(candidate))) {
                            found = true;
                            break;
                        }
                    }
                }
                yield found;
            }
            default -> compare(op, variables.get(text(condition, FormFields.VARIABLE)),
                    toJava(condition.get(FormFields.VALUE)));
        };
    }

    private boolean compare(String operator, Object actual, Object expected) {
        if (operator == null) {
            return true;
        }
        return switch (operator) {
            case ConditionTypes.OP_EQ -> strictEquals(actual, expected);
            case ConditionTypes.OP_NE -> !strictEquals(actual, expected);
            case ConditionTypes.OP_GT, ConditionTypes.OP_GTE,
                    ConditionTypes.OP_LT, ConditionTypes.OP_LTE -> {
                Integer cmp = ordering(actual, expected);
                if (cmp == null) {
                    yield false;
                }
                yield switch (operator) {
                    case ConditionTypes.OP_GT -> cmp > 0;
                    case ConditionTypes.OP_GTE -> cmp >= 0;
                    case ConditionTypes.OP_LT -> cmp < 0;
                    default -> cmp <= 0;
                };
            }
            case ConditionTypes.OP_CONTAINS -> actual instanceof String s
                    && expected instanceof String e && s.contains(e);
            case ConditionTypes.OP_IN -> expected instanceof List<?> list
                    && list.stream().anyMatch(v -> strictEquals(actual, v));
            default -> true;
        };
    }

    /** JS === semantics: same type, numbers compared by value. */
    static boolean strictEquals(Object actual, Object expected) {
        if (actual == null || expected == null) {
            return actual == expected;
        }
        if (actual instanceof Number a && expected instanceof Number e) {
            return toBigDecimal(a).compareTo(toBigDecimal(e)) == 0;
        }
        if (!actual.getClass().equals(expected.getClass())) {
            return false;
        }
        return actual.equals(expected);
    }

    private Integer ordering(Object actual, Object expected) {
        if (actual instanceof Number a && expected instanceof Number e) {
            return toBigDecimal(a).compareTo(toBigDecimal(e));
        }
        if (actual instanceof String a && expected instanceof String e) {
            return a.compareTo(e);
        }
        return null;
    }

    private boolean isEmpty(Object value) {
        return value == null || "".equals(value);
    }

    private List<JsonNode> children(JsonNode condition) {
        JsonNode children = condition.get(FormFields.CONDITIONS);
        if (children == null) {
            children = condition.get(FormFields.CHILDREN);
        }
        if (children == null || !children.isArray()) {
            return List.of();
        }
        List<JsonNode> result = new java.util.ArrayList<>();
        children.forEach(result::add);
        return result;
    }

    private JsonNode child(JsonNode condition) {
        JsonNode child = condition.get(FormFields.CONDITION);
        return child != null ? child : condition.get(FormFields.CHILD);
    }

    /** JsonNode -> plain Java value (String/Number/Boolean/List/Map/null). */
    public static Object toJava(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isString()) {
            return node.asString();
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isIntegralNumber()) {
            return node.asLong();
        }
        if (node.isNumber()) {
            return node.asDouble();
        }
        if (node.isArray()) {
            List<Object> list = new java.util.ArrayList<>();
            node.forEach(e -> list.add(toJava(e)));
            return list;
        }
        if (node.isObject()) {
            Map<String, Object> map = new java.util.LinkedHashMap<>();
            node.properties().forEach(e -> map.put(e.getKey(), toJava(e.getValue())));
            return map;
        }
        return node.asString();
    }

    private static BigDecimal toBigDecimal(Number number) {
        return number instanceof BigDecimal bd ? bd : new BigDecimal(number.toString());
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }
}
