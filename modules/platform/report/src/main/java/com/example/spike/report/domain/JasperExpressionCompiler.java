package com.example.spike.report.domain;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Compiles a validated expression AST to a Jasper (Java) expression string.
 * Only allowlisted constructs exist: field/parameter/variable references,
 * escaped literals, {@link ReportMath} calls and ternaries. There is no
 * path from template text to arbitrary Java.
 */
public final class JasperExpressionCompiler {

    private static final String MATH = "com.example.spike.report.domain.ReportMath";
    private static final String FN =
            "com.example.spike.report.domain.ReportExpressionFunctions";

    private String timezone;

    /** Report timezone for FORMAT_DATE; null = product default. */
    public void setTimezone(String timezone) {
        this.timezone = timezone;
    }

    public String compile(Map<String, Object> expr) {
        return compile(expr, null);
    }

    /**
     * @param aggregateResolver when non-null, aggregate functions
     *        (SUM/COUNT/AVERAGE/MIN/MAX/DISTINCT_COUNT/STDDEV/VARIANCE)
     *        compile through it — the table
     *        footer uses this to bind each aggregate to a synthetic
     *        report variable the engine maintains. Null keeps the
     *        fail-closed behaviour everywhere else.
     */
    public String compile(Map<String, Object> expr,
                          Function<Map<String, Object>, String> aggregateResolver) {
        if (expr == null) {
            return "null";
        }
        String kind = str(expr.get("kind"));
        return switch (kind == null ? "" : kind) {
            case "LITERAL" -> literal(expr.get("value"));
            case "FIELD" -> "$F{" + ref(expr) + "}";
            case "PARAMETER" -> "$P{" + parameterRef(expr) + "}";
            case "VARIABLE" -> "$V{" + ref(expr) + "}";
            case "FUNCTION" -> function(expr, aggregateResolver);
            case "BINARY" -> binary(expr, aggregateResolver);
            case "CONDITIONAL" -> {
                List<Map<String, Object>> args = list(expr.get("args"));
                yield "(Boolean.TRUE.equals("
                        + compile(args.get(0), aggregateResolver) + ") ? "
                        + compile(args.get(1), aggregateResolver) + " : "
                        + compile(args.get(2), aggregateResolver) + ")";
            }
            default -> throw new IllegalArgumentException(
                    "Loại biểu thức không hỗ trợ: " + kind);
        };
    }

    private String function(Map<String, Object> expr,
                            Function<Map<String, Object>, String> aggregateResolver) {
        String function = str(expr.get("function"));
        List<Map<String, Object>> args = list(expr.get("args"));
        return switch (function == null ? "" : function) {
            case "COALESCE" -> MATH + ".coalesce("
                    + join(args, aggregateResolver) + ")";
            case "ABS" -> MATH + ".abs("
                    + compile(args.get(0), aggregateResolver) + ")";
            case "ROUND" -> MATH + ".round("
                    + compile(args.get(0), aggregateResolver) + ", "
                    + (args.size() > 1
                            ? compile(args.get(1), aggregateResolver) : "0") + ")";
            case "AMOUNT_WORDS_VI" -> MATH + ".amountWordsVi("
                    + compile(args.get(0), aggregateResolver) + ")";
            case "FORMAT_NUMBER" -> MATH + ".formatNumber("
                    + compile(args.get(0), aggregateResolver)
                    + ", \"#,##0\")";
            // FORMAT_DATE prints dd/MM/yyyy like the evaluator
            // and the catalogue description; toString() printed
            // ISO (2026-12-28) in PDF while preview/Pageless
            // showed 28/12/2026 (paired C1 "Ngay: " prefix).
            case "FORMAT_DATE" -> MATH + ".formatDateTime("
                    + compile(args.get(0), aggregateResolver)
                    + ", \"dd/MM/yyyy\", "
                    + (timezone == null ? "null"
                            : "\"" + timezone + "\"") + ")";
            case "CONCAT" -> FN + ".concat("
                    + join(args, aggregateResolver) + ")";
            case "UPPER", "LOWER", "TRIM", "LENGTH", "YEAR", "MONTH",
                    "DAY", "FLOOR", "CEIL" -> FN + "."
                    + function.toLowerCase(java.util.Locale.ROOT) + "("
                    + compile(args.get(0), aggregateResolver) + ")";
            case "MOD" -> FN + ".mod("
                    + compile(args.get(0), aggregateResolver) + ", "
                    + compile(args.get(1), aggregateResolver) + ")";
            case "IS_NULL" -> FN + ".isNull("
                    + compile(args.get(0), aggregateResolver) + ")";
            // Aggregates bind to a variable the engine maintains. Only the
            // table footer supplies a resolver (synthetic variable); a raw
            // aggregate anywhere else means the validator scope rule was
            // bypassed and stays fail-closed.
            case "SUM", "COUNT", "AVERAGE", "MIN", "MAX",
                    "DISTINCT_COUNT", "STDDEV", "VARIANCE" -> {
                if (aggregateResolver == null) {
                    throw new IllegalStateException(
                            "Hàm tổng hợp phải khai thành biến: " + function);
                }
                yield aggregateResolver.apply(expr);
            }
            // COUNTIF is precomputed over the authorised rows and
            // rewritten to a hidden parameter by the design
            // compiler (ReportCountIf); reaching here means it was
            // authored outside printWhen — fail closed.
            case "COUNTIF" -> throw new IllegalStateException(
                    "COUNTIF chỉ dùng trong điều kiện hiện (printWhen)");
            default -> throw new IllegalArgumentException("Hàm không hỗ trợ: " + function);
        };
    }

    private String binary(Map<String, Object> expr,
                          Function<Map<String, Object>, String> aggregateResolver) {
        String operator = str(expr.get("operator"));
        List<Map<String, Object>> args = list(expr.get("args"));
        if ("NOT".equals(operator)) {
            return "(!Boolean.TRUE.equals("
                    + compile(args.get(0), aggregateResolver) + "))";
        }
        String left = compile(args.get(0), aggregateResolver);
        String right = compile(args.get(1), aggregateResolver);
        return switch (operator == null ? "" : operator) {
            case "ADD" -> MATH + ".add(" + left + ", " + right + ")";
            case "SUBTRACT" -> MATH + ".subtract(" + left + ", " + right + ")";
            case "MULTIPLY" -> MATH + ".multiply(" + left + ", " + right + ")";
            case "DIVIDE" -> MATH + ".divide(" + left + ", " + right + ")";
            case "GT" -> MATH + ".gt(" + left + ", " + right + ")";
            case "GTE" -> MATH + ".gte(" + left + ", " + right + ")";
            case "LT" -> MATH + ".lt(" + left + ", " + right + ")";
            case "LTE" -> MATH + ".lte(" + left + ", " + right + ")";
            case "EQ" -> MATH + ".eq(" + left + ", " + right + ")";
            case "NE" -> "(!Boolean.TRUE.equals(" + MATH + ".eq(" + left + ", " + right + ")))";
            case "AND" -> "(Boolean.TRUE.equals(" + left
                    + ") && Boolean.TRUE.equals(" + right + "))";
            case "OR" -> "(Boolean.TRUE.equals(" + left
                    + ") || Boolean.TRUE.equals(" + right + "))";
            default -> throw new IllegalArgumentException(
                    "Toán tử không hỗ trợ: " + operator);
        };
    }

    private String join(List<Map<String, Object>> args,
                        Function<Map<String, Object>, String> aggregateResolver) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < args.size(); i++) {
            if (i > 0) {
                out.append(", ");
            }
            out.append(compile(args.get(i), aggregateResolver));
        }
        return out.toString();
    }

    private String literal(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Boolean b) {
            return b.toString();
        }
        if (value instanceof Number n) {
            return "new java.math.BigDecimal(\"" + n + "\")";
        }
        return "\"" + String.valueOf(value)
                .replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r") + "\"";
    }

    private String ref(Map<String, Object> expr) {
        String ref = str(expr.get("ref"));
        if (ref == null || !ref.matches("^[A-Za-z][A-Za-z0-9_]{0,63}$")) {
            throw new IllegalArgumentException("Tham chiếu biểu thức không hợp lệ");
        }
        return ref;
    }

    /**
     * Authored parameters keep the plain key pattern (the validator
     * also requires a declared parameter). The one generated name
     * allowed here is the native free-band first-row parameter
     * {@code __first_<field>}, produced only by the design
     * compiler's AST rewrite of a FIELD reference; its value is
     * the first authorised row's field, masked fields stripped by
     * the renderer, so naming it directly gains an author nothing
     * a FIELD element in the same band would not already print.
     * The dataset-scope COUNTIF rewrite (ReportCountIf) likewise
     * binds {@code __countif_<n>}; naming it directly only reads
     * a count the authored printWhen already reveals, and with
     * no COUNTIF in the definition the parameter is undeclared
     * so compilation fails closed. Other hidden parameters
     * (__native_rows_*, __final_*, __chartdata_*, __sub_*) stay
     * unnameable.
     */
    private String parameterRef(Map<String, Object> expr) {
        String ref = str(expr.get("ref"));
        if (ref != null && (ref.matches(
                "^__first_[A-Za-z][A-Za-z0-9_]{0,63}$")
                || ref.matches("^__countif_[0-9]{1,3}$"))) {
            return ref;
        }
        return ref(expr);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        return value instanceof List ? (List<Map<String, Object>>) value : List.of();
    }

    private static String str(Object value) {
        return value instanceof String s ? s : null;
    }
}
