package com.example.spike.report.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Evaluates a validated expression AST against one row. Only the allowlisted
 * kinds/functions/operators from the schema exist here — there is no path to
 * reflection, class loading, files or network. Money arithmetic uses
 * {@link BigDecimal}; division by zero yields {@code null} (the validator
 * contract) instead of failing the whole report.
 */
public final class ReportExpressionEvaluator {

    /** Values an expression may read: current row, parameters, variables. */
    public record Context(Map<String, Object> fields,
                          Map<String, Object> parameters,
                          Map<String, Object> variables) {
        public static Context of(Map<String, Object> fields) {
            return new Context(fields, Map.of(), Map.of());
        }
    }

    public Object evaluate(Map<String, Object> expr, Context ctx) {
        if (expr == null) {
            return null;
        }
        String kind = str(expr.get("kind"));
        return switch (kind == null ? "" : kind) {
            case "LITERAL" -> expr.get("value");
            case "FIELD" -> ctx.fields().get(str(expr.get("ref")));
            case "PARAMETER" -> ctx.parameters().get(str(expr.get("ref")));
            case "VARIABLE" -> ctx.variables().get(str(expr.get("ref")));
            case "FUNCTION" -> function(expr, ctx);
            case "BINARY" -> binary(expr, ctx);
            case "CONDITIONAL" -> {
                List<Map<String, Object>> args = list(expr.get("args"));
                yield truthy(evaluate(args.get(0), ctx))
                        ? evaluate(args.get(1), ctx) : evaluate(args.get(2), ctx);
            }
            default -> throw new IllegalArgumentException("Loại biểu thức không hỗ trợ: " + kind);
        };
    }

    private Object function(Map<String, Object> expr, Context ctx) {
        String function = str(expr.get("function"));
        List<Map<String, Object>> args = list(expr.get("args"));
        return switch (function == null ? "" : function) {
            case "COALESCE" -> {
                for (Map<String, Object> arg : args) {
                    Object value = evaluate(arg, ctx);
                    if (value != null) {
                        yield value;
                    }
                }
                yield null;
            }
            case "ABS" -> {
                BigDecimal value = decimal(evaluate(args.get(0), ctx));
                yield value == null ? null : value.abs();
            }
            case "ROUND" -> {
                BigDecimal value = decimal(evaluate(args.get(0), ctx));
                int scale = args.size() > 1
                        ? decimal(evaluate(args.get(1), ctx)).intValue() : 0;
                yield value == null ? null : value.setScale(scale, RoundingMode.HALF_UP);
            }
            case "FORMAT_NUMBER" -> {
                BigDecimal value = decimal(evaluate(args.get(0), ctx));
                yield value == null ? null
                        : String.format(Locale.forLanguageTag("vi-VN"), "%,.0f", value);
            }
            case "FORMAT_DATE" -> {
                Object value = evaluate(args.get(0), ctx);
                yield value == null ? null : formatDate(value);
            }
            // Aggregates are computed by the engine over a scope, not per row.
            case "SUM", "COUNT", "AVERAGE", "MIN", "MAX" ->
                    throw new IllegalStateException(
                            "Hàm tổng hợp phải chạy theo phạm vi, không theo dòng: " + function);
            default -> throw new IllegalArgumentException("Hàm không hỗ trợ: " + function);
        };
    }

    private Object binary(Map<String, Object> expr, Context ctx) {
        String operator = str(expr.get("operator"));
        List<Map<String, Object>> args = list(expr.get("args"));
        if ("NOT".equals(operator)) {
            return !truthy(evaluate(args.get(0), ctx));
        }
        Object left = evaluate(args.get(0), ctx);
        Object right = evaluate(args.get(1), ctx);
        return switch (operator == null ? "" : operator) {
            case "AND" -> truthy(left) && truthy(right);
            case "OR" -> truthy(left) || truthy(right);
            case "EQ" -> equalValues(left, right);
            case "NE" -> !equalValues(left, right);
            case "GT", "GTE", "LT", "LTE" -> compare(operator, left, right);
            case "ADD", "SUBTRACT", "MULTIPLY", "DIVIDE" -> arithmetic(operator, left, right);
            default -> throw new IllegalArgumentException("Toán tử không hỗ trợ: " + operator);
        };
    }

    private Object arithmetic(String operator, Object left, Object right) {
        BigDecimal a = decimal(left);
        BigDecimal b = decimal(right);
        if (a == null || b == null) {
            return null;
        }
        return switch (operator) {
            case "ADD" -> a.add(b);
            case "SUBTRACT" -> a.subtract(b);
            case "MULTIPLY" -> a.multiply(b);
            case "DIVIDE" -> b.signum() == 0 ? null
                    : a.divide(b, 10, RoundingMode.HALF_UP).stripTrailingZeros();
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
        try {
            return new BigDecimal(String.valueOf(value).trim());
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
