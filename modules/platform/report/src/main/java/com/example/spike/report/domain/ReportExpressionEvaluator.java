package com.example.spike.report.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Evaluates a validated expression AST against one row. Only the allowlisted
 * kinds/functions/operators from the schema exist here — there is no path to
 * reflection, class loading, files or network. Money arithmetic uses
 * {@link BigDecimal}; division by zero yields {@code null} (the validator
 * contract) instead of failing the whole report.
 *
 * <p>Missing, null and masked are three different states and are never
 * collapsed into a silent blank cell: {@link #evaluateTyped} reports them
 * distinctly, masked propagates through every operator (including
 * COALESCE, whose fallback would otherwise reveal whether the masked
 * value was null), and {@link #evaluate} refuses masked/missing results
 * instead of returning an empty value.
 */
public final class ReportExpressionEvaluator {

    /** Values an expression may read: current row, parameters, variables. */
    public record Context(Map<String, Object> fields,
                          Map<String, Object> parameters,
                          Map<String, Object> variables,
                          Set<String> maskedFields,
                          Set<String> maskedParameters) {
        public Context(Map<String, Object> fields,
                       Map<String, Object> parameters,
                       Map<String, Object> variables) {
            this(fields, parameters, variables, Set.of(), Set.of());
        }

        public static Context of(Map<String, Object> fields) {
            return new Context(fields, Map.of(), Map.of());
        }

        public Context withMasked(Set<String> maskedFieldKeys,
                                  Set<String> maskedParameterKeys) {
            return new Context(fields, parameters, variables,
                    maskedFieldKeys == null ? Set.of() : maskedFieldKeys,
                    maskedParameterKeys == null ? Set.of()
                            : maskedParameterKeys);
        }
    }

    public enum ValueState {
        VALUE, NULL, MISSING, MASKED
    }

    public record TypedValue(Object value, ValueState state) {
        static TypedValue of(Object value) {
            return new TypedValue(value,
                    value == null ? ValueState.NULL : ValueState.VALUE);
        }

        static final TypedValue MISSING =
                new TypedValue(null, ValueState.MISSING);
        static final TypedValue MASKED =
                new TypedValue(null, ValueState.MASKED);
        static final TypedValue NULL =
                new TypedValue(null, ValueState.NULL);
    }

    /**
     * Plain evaluation for callers that only accept a real value (or a
     * legitimate null, e.g. division by zero). Masked and missing inputs
     * throw instead of rendering as a blank cell.
     */
    public Object evaluate(Map<String, Object> expr, Context ctx) {
        TypedValue result = evaluateTyped(expr, ctx);
        return switch (result.state()) {
            case VALUE, NULL -> result.value();
            case MASKED -> throw new IllegalStateException(
                    "Biểu thức dùng dữ liệu bị che quyền");
            case MISSING -> throw new IllegalStateException(
                    "Biểu thức dùng trường không có trong dòng dữ liệu");
        };
    }

    public TypedValue evaluateTyped(Map<String, Object> expr, Context ctx) {
        if (expr == null) {
            return TypedValue.NULL;
        }
        String kind = str(expr.get("kind"));
        return switch (kind == null ? "" : kind) {
            case "LITERAL" -> TypedValue.of(expr.get("value"));
            case "FIELD" -> reference(ctx.fields(), ctx.maskedFields(),
                    str(expr.get("ref")));
            case "PARAMETER" -> reference(ctx.parameters(),
                    ctx.maskedParameters(), str(expr.get("ref")));
            case "VARIABLE" -> reference(ctx.variables(), Set.of(),
                    str(expr.get("ref")));
            case "FUNCTION" -> function(expr, ctx);
            case "BINARY" -> binary(expr, ctx);
            case "CONDITIONAL" -> {
                List<Map<String, Object>> args = list(expr.get("args"));
                TypedValue condition = evaluateTyped(args.get(0), ctx);
                if (condition.state() == ValueState.MASKED
                        || condition.state() == ValueState.MISSING) {
                    yield condition;
                }
                yield truthy(condition.value())
                        ? evaluateTyped(args.get(1), ctx)
                        : evaluateTyped(args.get(2), ctx);
            }
            default -> throw new IllegalArgumentException(
                    "Loại biểu thức không hỗ trợ: " + kind);
        };
    }

    private TypedValue reference(Map<String, Object> values,
                                 Set<String> masked, String ref) {
        if (ref != null && masked.contains(ref)) {
            return TypedValue.MASKED;
        }
        if (values == null || !values.containsKey(ref)) {
            return TypedValue.MISSING;
        }
        return TypedValue.of(values.get(ref));
    }

    private TypedValue function(Map<String, Object> expr, Context ctx) {
        String function = str(expr.get("function"));
        List<Map<String, Object>> args = list(expr.get("args"));
        return switch (function == null ? "" : function) {
            case "COALESCE" -> {
                for (Map<String, Object> arg : args) {
                    TypedValue value = evaluateTyped(arg, ctx);
                    if (value.state() == ValueState.MASKED) {
                        yield TypedValue.MASKED;
                    }
                    if (value.state() == ValueState.VALUE) {
                        yield value;
                    }
                }
                yield TypedValue.NULL;
            }
            case "ABS" -> mapNumeric(args.get(0), ctx,
                    value -> value == null ? null : value.abs());
            case "ROUND" -> {
                TypedValue value = evaluateTyped(args.get(0), ctx);
                TypedValue scale = args.size() > 1
                        ? evaluateTyped(args.get(1), ctx)
                        : TypedValue.of(0);
                yield propagate(value, scale, () -> TypedValue.of(
                        ReportMath.round(value.value(), scale.value())));
            }
            case "AMOUNT_WORDS_VI" -> {
                TypedValue value = evaluateTyped(args.get(0), ctx);
                yield propagate(value, null, () -> TypedValue.of(
                        ReportMath.amountWordsVi(value.value())));
            }
            case "FORMAT_NUMBER" -> {
                TypedValue value = evaluateTyped(args.get(0), ctx);
                yield propagate(value, null, () -> TypedValue.of(
                        ReportMath.formatNumber(value.value(), "#,##0")));
            }
            case "FORMAT_DATE" -> {
                TypedValue value = evaluateTyped(args.get(0), ctx);
                yield propagate(value, null, () -> value.value() == null
                        ? TypedValue.NULL
                        : TypedValue.of(formatDate(value.value())));
            }
            case "CONCAT" -> mapAll(args, ctx, values ->
                    ReportExpressionFunctions.concat(values));
            case "UPPER" -> mapOne(args, ctx,
                    ReportExpressionFunctions::upper);
            case "LOWER" -> mapOne(args, ctx,
                    ReportExpressionFunctions::lower);
            case "TRIM" -> mapOne(args, ctx,
                    ReportExpressionFunctions::trim);
            case "LENGTH" -> mapOne(args, ctx,
                    ReportExpressionFunctions::length);
            case "YEAR" -> mapOne(args, ctx,
                    ReportExpressionFunctions::year);
            case "MONTH" -> mapOne(args, ctx,
                    ReportExpressionFunctions::month);
            case "DAY" -> mapOne(args, ctx,
                    ReportExpressionFunctions::day);
            case "FLOOR" -> mapOne(args, ctx,
                    ReportExpressionFunctions::floor);
            case "CEIL" -> mapOne(args, ctx,
                    ReportExpressionFunctions::ceil);
            case "MOD" -> {
                TypedValue a = evaluateTyped(args.get(0), ctx);
                TypedValue b = evaluateTyped(args.get(1), ctx);
                yield propagate(a, b, () -> TypedValue.of(
                        ReportExpressionFunctions.mod(a.value(),
                                b.value())));
            }
            // Masked stays masked: IS_NULL must not reveal whether a
            // masked value was null (same taint rule as COALESCE).
            case "IS_NULL" -> mapOne(args, ctx,
                    ReportExpressionFunctions::isNull);
            // Aggregates are computed by the engine over a scope, not per row.
            case "SUM", "COUNT", "AVERAGE", "MIN", "MAX",
                    "DISTINCT_COUNT", "STDDEV", "VARIANCE" ->
                    throw new IllegalStateException(
                            "Hàm tổng hợp phải chạy theo phạm vi, không theo dòng: "
                                    + function);
            default -> throw new IllegalArgumentException(
                    "Hàm không hỗ trợ: " + function);
        };
    }

    private TypedValue binary(Map<String, Object> expr, Context ctx) {
        String operator = str(expr.get("operator"));
        List<Map<String, Object>> args = list(expr.get("args"));
        if ("NOT".equals(operator)) {
            TypedValue value = evaluateTyped(args.get(0), ctx);
            return propagate(value, null,
                    () -> TypedValue.of(!truthy(value.value())));
        }
        TypedValue left = evaluateTyped(args.get(0), ctx);
        TypedValue right = evaluateTyped(args.get(1), ctx);
        return propagate(left, right, () -> {
            Object a = left.value();
            Object b = right.value();
            return TypedValue.of(switch (operator == null ? "" : operator) {
                case "AND" -> truthy(a) && truthy(b);
                case "OR" -> truthy(a) || truthy(b);
                case "EQ" -> equalValues(a, b);
                case "NE" -> !equalValues(a, b);
                case "GT", "GTE", "LT", "LTE" -> compare(operator, a, b);
                case "ADD", "SUBTRACT", "MULTIPLY", "DIVIDE" ->
                        arithmetic(operator, a, b);
                default -> throw new IllegalArgumentException(
                        "Toán tử không hỗ trợ: " + operator);
            });
        });
    }

    /** MASKED wins over MISSING; both block the computation. */
    private TypedValue propagate(TypedValue a, TypedValue b,
                                 java.util.function.Supplier<TypedValue> body) {
        if (a.state() == ValueState.MASKED
                || b != null && b.state() == ValueState.MASKED) {
            return TypedValue.MASKED;
        }
        if (a.state() == ValueState.MISSING
                || b != null && b.state() == ValueState.MISSING) {
            return TypedValue.MISSING;
        }
        return body.get();
    }

    /** One-arg scalar: MASKED/MISSING propagate, never compute. */
    private TypedValue mapOne(List<Map<String, Object>> args, Context ctx,
                              java.util.function.Function<Object, Object> fn) {
        TypedValue value = evaluateTyped(args.get(0), ctx);
        return propagate(value, null,
                () -> TypedValue.of(fn.apply(value.value())));
    }

    /** Multi-arg scalar: every arg is read, MASKED wins over MISSING. */
    private TypedValue mapAll(List<Map<String, Object>> args, Context ctx,
                              java.util.function.Function<Object[], Object> fn) {
        Object[] values = new Object[args.size()];
        boolean missing = false;
        for (int i = 0; i < args.size(); i++) {
            TypedValue value = evaluateTyped(args.get(i), ctx);
            if (value.state() == ValueState.MASKED) {
                return TypedValue.MASKED;
            }
            missing |= value.state() == ValueState.MISSING;
            values[i] = value.value();
        }
        return missing ? TypedValue.MISSING
                : TypedValue.of(fn.apply(values));
    }

    private TypedValue mapNumeric(Map<String, Object> arg, Context ctx,
                                  java.util.function.Function<BigDecimal,
                                          BigDecimal> fn) {
        TypedValue value = evaluateTyped(arg, ctx);
        return propagate(value, null,
                () -> TypedValue.of(fn.apply(decimal(value.value()))));
    }

    private Object arithmetic(String operator, Object left, Object right) {
        if (left != null && decimal(left) == null
                || right != null && decimal(right) == null) {
            throw new IllegalArgumentException(
                    "Phép tính số học nhận giá trị không phải số");
        }
        return switch (operator) {
            case "ADD" -> ReportMath.add(left, right);
            case "SUBTRACT" -> ReportMath.subtract(left, right);
            case "MULTIPLY" -> ReportMath.multiply(left, right);
            case "DIVIDE" -> ReportMath.divide(left, right);
            default -> throw new IllegalArgumentException(operator);
        };
    }

    private boolean compare(String operator, Object left, Object right) {
        BigDecimal a = decimal(left);
        BigDecimal b = decimal(right);
        if (a == null || b == null) {
            return false;
        }
        int cmp = a.compareTo(b);
        return switch (operator) {
            case "GT" -> cmp > 0;
            case "GTE" -> cmp >= 0;
            case "LT" -> cmp < 0;
            default -> cmp <= 0;
        };
    }

    private boolean equalValues(Object left, Object right) {
        BigDecimal a = decimal(left);
        BigDecimal b = decimal(right);
        if (a != null && b != null) {
            return a.compareTo(b) == 0;
        }
        return left == null ? right == null : left.equals(right);
    }

    private String formatDate(Object value) {
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("dd/MM/yyyy");
        if (value instanceof LocalDate date) {
            return date.format(formatter);
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.format(formatter);
        }
        return String.valueOf(value);
    }

    static BigDecimal decimal(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal bd) {
            return bd;
        }
        if (value instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        String text = String.valueOf(value).trim();
        if (text.length() > 100) {
            return null;
        }
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static boolean truthy(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof Number n) {
            return n.doubleValue() != 0;
        }
        return value != null && !"false".equalsIgnoreCase(String.valueOf(value));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        return value instanceof List ? (List<Map<String, Object>>) value : List.of();
    }

    private static String str(Object value) {
        return value instanceof String s ? s : null;
    }
}
