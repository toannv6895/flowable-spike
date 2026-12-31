package com.example.spike.report.domain;

import com.example.spike.report.api.ReportValidationError;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Static analysis of one expression AST: dependency extraction, type
 * inference, evaluation phase, aggregate placement and cost limits.
 *
 * <p>The AST is the only expression language a tenant may author. There is
 * deliberately no node kind for Java, SQL, scriptlet, JRXML or a URL, and
 * unknown keys on a node (for example {@code script}, {@code sql},
 * {@code className}, {@code url}) are rejected instead of ignored, so a
 * smuggled key can never become meaningful in a later compiler version.
 *
 * <p>Aggregate semantics are explicit and are the distinction report
 * authors most often get wrong:
 * <ul>
 *   <li><b>Aggregate over rows</b> — {@code SUM(price * qty)}: the argument
 *       is a row-level expression, evaluated once per record, then folded
 *       by the aggregate in its reset scope.</li>
 *   <li><b>Expression over aggregates</b> — {@code subTotal / grandTotal}:
 *       arithmetic whose operands are already-aggregated variables,
 *       evaluated once when the containing band is read. Wrapping such a
 *       value in another aggregate ({@code SUM(grandTotal)}) is rejected:
 *       it would fold a running total once per record.</li>
 * </ul>
 */
public final class ReportExpressionAnalyzer {

    public static final int MAX_DEPTH = 32;
    public static final int MAX_NODES_PER_EXPRESSION = 200;
    public static final int MAX_COST_PER_EXPRESSION = 1_000;
    public static final int MAX_LITERAL_TEXT = 500;

    private static final Pattern KEY =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_]{0,63}$");
    /** Allowlist (S15): aggregates + scalar math/text/date/logic.
     * Keep in sync with ReportExpressionEvaluator,
     * JasperExpressionCompiler and the designer catalog; the
     * validator/schema copies are Dev A's (patch-request). */
    public static final Set<String> FUNCTIONS = Set.of("SUM", "COUNT",
            "AVERAGE", "MIN", "MAX", "DISTINCT_COUNT", "STDDEV",
            "VARIANCE", "ROUND", "ABS", "COALESCE",
            "FORMAT_DATE", "FORMAT_NUMBER", "AMOUNT_WORDS_VI",
            "CONCAT", "UPPER", "LOWER", "TRIM", "LENGTH",
            "YEAR", "MONTH", "DAY", "FLOOR", "CEIL", "MOD", "IS_NULL",
            "COUNTIF");
    public static final Set<String> AGGREGATES =
            ReportAggregateMath.AGGREGATES;
    private static final Set<String> OPERATORS = Set.of("ADD", "SUBTRACT",
            "MULTIPLY", "DIVIDE", "EQ", "NE", "GT", "GTE", "LT", "LTE",
            "AND", "OR", "NOT");
    private static final Map<String, Set<String>> ALLOWED_KEYS = Map.of(
            "LITERAL", Set.of("kind", "value"),
            "FIELD", Set.of("kind", "ref"),
            "PARAMETER", Set.of("kind", "ref"),
            "VARIABLE", Set.of("kind", "ref"),
            "FUNCTION", Set.of("kind", "function", "args"),
            "BINARY", Set.of("kind", "operator", "args"),
            "CONDITIONAL", Set.of("kind", "args"));

    /** Inferred value type. UNKNOWN is permissive (untyped catalog data). */
    public enum ValueType {
        NUMBER, STRING, BOOLEAN, DATE, DATETIME, NULL, UNKNOWN;

        public static ValueType ofDeclared(String declared) {
            if (declared == null) {
                return UNKNOWN;
            }
            return switch (declared) {
                case "NUMBER", "MONEY" -> NUMBER;
                case "STRING", "ENUM", "RECORD_REF", "IMAGE_REF" -> STRING;
                case "BOOLEAN" -> BOOLEAN;
                case "DATE" -> DATE;
                case "DATETIME" -> DATETIME;
                default -> UNKNOWN;
            };
        }

        boolean numericOrUnknown() {
            return this == NUMBER || this == UNKNOWN || this == NULL;
        }
    }

    /**
     * When a value is read. AUTO resolves from the containing band:
     * detail reads now, a group footer reads at group end, a page footer
     * at page end and the summary at report end.
     */
    public enum Phase {
        NOW, PAGE, GROUP, REPORT, AUTO;

        public static Phase ofDeclared(String declared) {
            if (declared == null) {
                return AUTO;
            }
            return switch (declared) {
                case "NOW" -> NOW;
                case "PAGE" -> PAGE;
                case "GROUP" -> GROUP;
                case "REPORT" -> REPORT;
                case "AUTO" -> AUTO;
                default -> null;
            };
        }

        public Phase resolve(String bandType) {
            if (this != AUTO) {
                return this;
            }
            if (bandType == null) {
                return NOW;
            }
            return switch (bandType) {
                case "GROUP_FOOTER", "GROUP_HEADER" -> GROUP;
                case "PAGE_FOOTER", "PAGE_HEADER" -> PAGE;
                case "SUMMARY", "TITLE", "NO_DATA" -> REPORT;
                default -> NOW;
            };
        }
    }

    /** What a variable holds: a folded aggregate or a per-read calculation. */
    public enum VariableKind {
        AGGREGATE, CALCULATED
    }

    /** Symbol tables the analyzer resolves references against. */
    public record Symbols(Map<String, ValueType> fields,
                          Map<String, ValueType> parameters,
                          Map<String, ValueType> variables,
                          Map<String, VariableKind> variableKinds) {
        public static Symbols of(Map<String, ValueType> fields,
                                 Map<String, ValueType> parameters,
                                 Map<String, ValueType> variables,
                                 Map<String, VariableKind> variableKinds) {
            return new Symbols(fields == null ? Map.of() : fields,
                    parameters == null ? Map.of() : parameters,
                    variables == null ? Map.of() : variables,
                    variableKinds == null ? Map.of() : variableKinds);
        }
    }

    /**
     * @param aggregateScope true where an aggregate function may appear
     *        (table footer); variables declare their fold through
     *        {@code calculation} instead, so their expression must stay
     *        row-level and this is false there
     * @param phase declared or band-resolved read phase of the owner
     */
    public record Context(boolean aggregateScope, Phase phase,
                          boolean implicitAggregate,
                          boolean countIfScope) {
        public Context(boolean aggregateScope, Phase phase,
                       boolean implicitAggregate) {
            this(aggregateScope, phase, implicitAggregate, false);
        }

        public Context(boolean aggregateScope, Phase phase) {
            this(aggregateScope, phase, false, false);
        }

        /** printWhen owner: COUNTIF(condition) over the whole
         *  dataset may appear (F-C6-AGG-PRINTWHEN). */
        public static Context printWhen(Phase phase) {
            return new Context(false, phase, false, true);
        }
    }

    public record Analysis(Set<String> dependencies,
                           Set<String> fieldRefs,
                           Set<String> parameterRefs,
                           Set<String> variableRefs,
                           ValueType type,
                           Phase phase,
                           boolean containsAggregate,
                           boolean expressionOnAggregate,
                           int nodes,
                           int depth,
                           int cost,
                           List<ReportValidationError> errors) {
        public boolean valid() {
            return errors.isEmpty();
        }
    }

    private static final class Acc {
        final Set<String> dependencies = new LinkedHashSet<>();
        final Set<String> fieldRefs = new LinkedHashSet<>();
        final Set<String> parameterRefs = new LinkedHashSet<>();
        final Set<String> variableRefs = new LinkedHashSet<>();
        final List<ReportValidationError> errors = new ArrayList<>();
        boolean containsAggregate;
        boolean expressionOnAggregate;
        int nodes;
        int maxDepth;
        int cost;

        void error(String code, String path, String message) {
            errors.add(new ReportValidationError(code, path, message));
        }
    }

    public Analysis analyze(Map<String, Object> expr, String path,
                            Symbols symbols, Context context) {
        Acc acc = new Acc();
        ValueType type = walk(expr, path, symbols, context, acc, 0, false);
        if (acc.nodes > MAX_NODES_PER_EXPRESSION) {
            acc.error("REPORT_EXPRESSION_BUDGET", path,
                    "Biểu thức vượt quá giới hạn "
                            + MAX_NODES_PER_EXPRESSION + " nút");
        }
        if (acc.cost > MAX_COST_PER_EXPRESSION) {
            acc.error("REPORT_EXPRESSION_COST", path,
                    "Biểu thức vượt quá ngân sách chi phí tính toán");
        }
        Phase phase = context.phase() == null ? Phase.AUTO : context.phase();
        return new Analysis(Set.copyOf(acc.dependencies),
                Set.copyOf(acc.fieldRefs), Set.copyOf(acc.parameterRefs),
                Set.copyOf(acc.variableRefs), type, phase,
                acc.containsAggregate, acc.expressionOnAggregate,
                acc.nodes, acc.maxDepth, acc.cost, List.copyOf(acc.errors));
    }

    private ValueType walk(Map<String, Object> expr, String path,
                           Symbols symbols, Context context, Acc acc,
                           int depth, boolean insideAggregate) {
        if (expr == null) {
            acc.error("REPORT_EXPRESSION_EMPTY", path, "Biểu thức trống");
            return ValueType.UNKNOWN;
        }
        acc.nodes++;
        acc.maxDepth = Math.max(acc.maxDepth, depth);
        acc.cost += 1;
        if (depth > MAX_DEPTH) {
            acc.error("REPORT_EXPRESSION_DEPTH", path,
                    "Biểu thức lồng quá sâu (tối đa " + MAX_DEPTH + " cấp)");
            return ValueType.UNKNOWN;
        }
        String kind = str(expr.get("kind"));
        Set<String> allowed = kind == null ? null : ALLOWED_KEYS.get(kind);
        if (allowed == null) {
            acc.error("REPORT_EXPRESSION_KIND", path,
                    "Loại biểu thức không thuộc danh sách cho phép: " + kind);
            return ValueType.UNKNOWN;
        }
        for (String key : expr.keySet()) {
            if (!allowed.contains(key)) {
                acc.error("REPORT_EXPRESSION_KEY", path + "." + key,
                        "Thuộc tính biểu thức không thuộc danh sách cho phép: "
                                + key);
            }
        }
        return switch (kind) {
            case "LITERAL" -> literal(expr, path, acc);
            case "FIELD", "PARAMETER", "VARIABLE" -> reference(kind, expr,
                    path, symbols, acc,
                    insideAggregate || context.implicitAggregate());
            case "FUNCTION" -> function(expr, path, symbols, context, acc,
                    depth, insideAggregate);
            case "BINARY" -> binary(expr, path, symbols, context, acc,
                    depth, insideAggregate);
            case "CONDITIONAL" -> conditional(expr, path, symbols, context,
                    acc, depth, insideAggregate);
            default -> ValueType.UNKNOWN;
        };
    }

    private ValueType literal(Map<String, Object> expr, String path, Acc acc) {
        Object value = expr.get("value");
        if (value == null) {
            return ValueType.NULL;
        }
        if (value instanceof Boolean) {
            return ValueType.BOOLEAN;
        }
        if (value instanceof Number number) {
            try {
                BigDecimal decimal = new BigDecimal(number.toString());
                if (decimal.precision() > 38 || decimal.scale() > 20
                        || decimal.scale() < -20) {
                    acc.error("REPORT_EXPRESSION_LITERAL", path,
                            "Giá trị số cố định vượt giới hạn");
                }
            } catch (NumberFormatException e) {
                acc.error("REPORT_EXPRESSION_LITERAL", path,
                        "Giá trị số cố định không hợp lệ");
            }
            return ValueType.NUMBER;
        }
        if (value instanceof String text) {
            if (text.length() > MAX_LITERAL_TEXT) {
                acc.error("REPORT_EXPRESSION_LITERAL", path,
                        "Giá trị cố định tối đa " + MAX_LITERAL_TEXT + " ký tự");
            }
            return ValueType.STRING;
        }
        acc.error("REPORT_EXPRESSION_LITERAL", path,
                "Giá trị cố định chỉ nhận chữ, số, đúng/sai hoặc trống");
        return ValueType.UNKNOWN;
    }

    private ValueType reference(String kind, Map<String, Object> expr,
                                String path, Symbols symbols, Acc acc,
                                boolean insideAggregate) {
        String ref = str(expr.get("ref"));
        if (ref == null || !KEY.matcher(ref).matches()) {
            acc.error("REPORT_EXPRESSION_REF", path,
                    "Tham chiếu biểu thức không hợp lệ");
            return ValueType.UNKNOWN;
        }
        switch (kind) {
            case "FIELD" -> {
                acc.fieldRefs.add(ref);
                acc.dependencies.add("field:" + ref);
                if (!symbols.fields().containsKey(ref)) {
                    acc.error("REPORT_EXPRESSION_REF", path,
                            "Trường dữ liệu không tồn tại: " + ref);
                    return ValueType.UNKNOWN;
                }
                return symbols.fields().get(ref);
            }
            case "PARAMETER" -> {
                acc.parameterRefs.add(ref);
                acc.dependencies.add("param:" + ref);
                if (!symbols.parameters().containsKey(ref)) {
                    acc.error("REPORT_EXPRESSION_REF", path,
                            "Tham số không tồn tại: " + ref);
                    return ValueType.UNKNOWN;
                }
                return symbols.parameters().get(ref);
            }
            default -> {
                acc.variableRefs.add(ref);
                boolean aggregate = symbols.variableKinds().get(ref)
                        == VariableKind.AGGREGATE;
                acc.dependencies.add((aggregate ? "variable:" : "calculated:")
                        + ref);
                if (!symbols.variables().containsKey(ref)) {
                    acc.error("REPORT_EXPRESSION_REF", path,
                            "Biến không tồn tại: " + ref);
                    return ValueType.UNKNOWN;
                }
                if (aggregate && insideAggregate) {
                    acc.error("REPORT_EXPRESSION_AGGREGATE_OF_AGGREGATE",
                            path, "Không tổng hợp trên giá trị đã tổng hợp: "
                                    + ref);
                }
                if (aggregate && !insideAggregate) {
                    acc.expressionOnAggregate = true;
                }
                return symbols.variables().get(ref);
            }
        }
    }

    private ValueType function(Map<String, Object> expr, String path,
                               Symbols symbols, Context context, Acc acc,
                               int depth, boolean insideAggregate) {
        String function = str(expr.get("function"));
        List<Map<String, Object>> args = list(expr.get("args"));
        if (function == null || !FUNCTIONS.contains(function)) {
            acc.error("REPORT_EXPRESSION_FUNCTION", path,
                    "Hàm không thuộc danh sách cho phép: " + function);
            for (int i = 0; i < args.size(); i++) {
                walk(args.get(i), path + ".args[" + i + "]", symbols,
                        context, acc, depth + 1, insideAggregate);
            }
            return ValueType.UNKNOWN;
        }
        boolean countIf = "COUNTIF".equals(function);
        boolean aggregate = AGGREGATES.contains(function) || countIf;
        acc.cost += aggregate ? 50 : 5;
        boolean arityOk = switch (function) {
            case "ROUND" -> args.size() == 1 || args.size() == 2;
            case "COALESCE", "CONCAT" ->
                    args.size() >= 2 && args.size() <= 10;
            case "MOD" -> args.size() == 2;
            default -> args.size() == 1;
        };
        if (!arityOk) {
            acc.error("REPORT_EXPRESSION_ARITY", path,
                    "Số đối số của hàm " + function + " không đúng");
        }
        if (aggregate) {
            acc.containsAggregate = true;
            if (countIf && !context.countIfScope()) {
                acc.error("REPORT_EXPRESSION_AGGREGATE_SCOPE", path,
                        "COUNTIF chỉ dùng trong điều kiện hiện "
                                + "(printWhen) của dải hoặc phần tử");
            }
            if (!countIf && !context.aggregateScope()) {
                acc.error("REPORT_EXPRESSION_AGGREGATE_SCOPE", path,
                        "Hàm tổng hợp " + function
                                + " chỉ dùng ở chân bảng; biến khai phép "
                                + "tổng hợp qua calculation");
            }
            if (insideAggregate) {
                acc.error("REPORT_EXPRESSION_AGGREGATE_NESTED", path,
                        "Không lồng hàm tổng hợp trong hàm tổng hợp");
            }
        }
        List<ValueType> argTypes = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            argTypes.add(walk(args.get(i), path + ".args[" + i + "]",
                    symbols, context, acc, depth + 1,
                    insideAggregate || aggregate));
        }
        ValueType first = argTypes.isEmpty() ? ValueType.UNKNOWN
                : argTypes.get(0);
        return switch (function) {
            case "SUM", "AVERAGE", "MIN", "MAX", "STDDEV", "VARIANCE" -> {
                requireNumeric(first, path, acc,
                        "Hàm " + function + " chỉ nhận giá trị số");
                yield ValueType.NUMBER;
            }
            case "COUNTIF" -> {
                if (first != ValueType.BOOLEAN
                        && first != ValueType.UNKNOWN
                        && first != ValueType.NULL) {
                    acc.error("REPORT_EXPRESSION_TYPE", path,
                            "COUNTIF cần điều kiện đúng/sai theo dòng");
                }
                yield ValueType.NUMBER;
            }
            case "COUNT", "DISTINCT_COUNT" -> ValueType.NUMBER;
            case "ABS" -> {
                requireNumeric(first, path, acc, "ABS chỉ nhận giá trị số");
                yield ValueType.NUMBER;
            }
            case "ROUND" -> {
                requireNumeric(first, path, acc, "ROUND chỉ nhận giá trị số");
                if (argTypes.size() > 1) {
                    requireNumeric(argTypes.get(1), path, acc,
                            "Số chữ số của ROUND phải là số");
                }
                yield ValueType.NUMBER;
            }
            case "FORMAT_NUMBER" -> {
                requireNumeric(first, path, acc,
                        "FORMAT_NUMBER chỉ nhận giá trị số");
                yield ValueType.STRING;
            }
            case "AMOUNT_WORDS_VI" -> {
                requireNumeric(first, path, acc,
                        "AMOUNT_WORDS_VI chỉ nhận giá trị số");
                yield ValueType.STRING;
            }
            case "FORMAT_DATE" -> {
                if (first != ValueType.DATE && first != ValueType.DATETIME
                        && first != ValueType.UNKNOWN
                        && first != ValueType.NULL) {
                    acc.error("REPORT_EXPRESSION_TYPE", path,
                            "FORMAT_DATE chỉ nhận ngày hoặc ngày giờ");
                }
                yield ValueType.STRING;
            }
            case "COALESCE" -> argTypes.stream()
                    .filter(t -> t != ValueType.NULL)
                    .findFirst().orElse(ValueType.NULL);
            case "CONCAT" -> {
                for (int i = 0; i < argTypes.size(); i++) {
                    ValueType t = argTypes.get(i);
                    if (t == ValueType.BOOLEAN || t == ValueType.DATE
                            || t == ValueType.DATETIME) {
                        acc.error("REPORT_EXPRESSION_TYPE",
                                path + ".args[" + i + "]",
                                "CONCAT chỉ nối chữ hoặc số");
                    }
                }
                yield ValueType.STRING;
            }
            case "UPPER", "LOWER", "TRIM" -> {
                requireText(first, path, acc,
                        function + " chỉ nhận giá trị chữ");
                yield ValueType.STRING;
            }
            case "LENGTH" -> {
                requireText(first, path, acc,
                        "LENGTH chỉ nhận giá trị chữ");
                yield ValueType.NUMBER;
            }
            case "YEAR", "MONTH", "DAY" -> {
                if (first != ValueType.DATE && first != ValueType.DATETIME
                        && first != ValueType.UNKNOWN
                        && first != ValueType.NULL) {
                    acc.error("REPORT_EXPRESSION_TYPE", path,
                            function + " chỉ nhận ngày hoặc ngày giờ");
                }
                yield ValueType.NUMBER;
            }
            case "FLOOR", "CEIL" -> {
                requireNumeric(first, path, acc,
                        function + " chỉ nhận giá trị số");
                yield ValueType.NUMBER;
            }
            case "MOD" -> {
                requireNumeric(first, path, acc,
                        "MOD chỉ nhận giá trị số");
                if (argTypes.size() > 1) {
                    requireNumeric(argTypes.get(1),
                            path + ".args[1]", acc,
                            "MOD chỉ nhận giá trị số");
                }
                yield ValueType.NUMBER;
            }
            case "IS_NULL" -> ValueType.BOOLEAN;
            default -> ValueType.UNKNOWN;
        };
    }

    private ValueType binary(Map<String, Object> expr, String path,
                             Symbols symbols, Context context, Acc acc,
                             int depth, boolean insideAggregate) {
        String operator = str(expr.get("operator"));
        List<Map<String, Object>> args = list(expr.get("args"));
        if (operator == null || !OPERATORS.contains(operator)) {
            acc.error("REPORT_EXPRESSION_OPERATOR", path,
                    "Toán tử không thuộc danh sách cho phép: " + operator);
            args.forEach(arg -> walk(arg, path, symbols, context, acc,
                    depth + 1, insideAggregate));
            return ValueType.UNKNOWN;
        }
        acc.cost += "DIVIDE".equals(operator) ? 5 : 2;
        boolean unary = "NOT".equals(operator);
        if (args.size() != (unary ? 1 : 2)) {
            acc.error("REPORT_EXPRESSION_ARITY", path,
                    "Số đối số của toán tử " + operator + " không đúng");
            return ValueType.UNKNOWN;
        }
        ValueType left = walk(args.get(0), path + ".args[0]", symbols,
                context, acc, depth + 1, insideAggregate);
        if (unary) {
            requireBoolean(left, path, acc, "NOT chỉ nhận đúng/sai");
            return ValueType.BOOLEAN;
        }
        ValueType right = walk(args.get(1), path + ".args[1]", symbols,
                context, acc, depth + 1, insideAggregate);
        return switch (operator) {
            case "ADD", "SUBTRACT", "MULTIPLY", "DIVIDE" -> {
                requireNumeric(left, path, acc,
                        "Phép tính số học chỉ nhận giá trị số");
                requireNumeric(right, path, acc,
                        "Phép tính số học chỉ nhận giá trị số");
                yield ValueType.NUMBER;
            }
            case "AND", "OR" -> {
                requireBoolean(left, path, acc,
                        "Phép logic chỉ nhận đúng/sai");
                requireBoolean(right, path, acc,
                        "Phép logic chỉ nhận đúng/sai");
                yield ValueType.BOOLEAN;
            }
            case "EQ", "NE" -> {
                if (!comparable(left, right)) {
                    acc.error("REPORT_EXPRESSION_TYPE", path,
                            "Không so sánh hai kiểu giá trị khác nhau");
                }
                yield ValueType.BOOLEAN;
            }
            default -> {
                if (!comparable(left, right)
                        || left == ValueType.BOOLEAN
                        || right == ValueType.BOOLEAN) {
                    acc.error("REPORT_EXPRESSION_TYPE", path,
                            "Phép so sánh thứ tự cần hai giá trị cùng kiểu "
                                    + "số, chữ hoặc ngày");
                }
                yield ValueType.BOOLEAN;
            }
        };
    }

    private ValueType conditional(Map<String, Object> expr, String path,
                                  Symbols symbols, Context context, Acc acc,
                                  int depth, boolean insideAggregate) {
        List<Map<String, Object>> args = list(expr.get("args"));
        if (args.size() != 3) {
            acc.error("REPORT_EXPRESSION_ARITY", path,
                    "Biểu thức điều kiện cần đúng 3 phần: điều kiện, đúng, sai");
            return ValueType.UNKNOWN;
        }
        ValueType condition = walk(args.get(0), path + ".args[0]", symbols,
                context, acc, depth + 1, insideAggregate);
        requireBoolean(condition, path, acc,
                "Điều kiện phải là đúng/sai");
        ValueType whenTrue = walk(args.get(1), path + ".args[1]", symbols,
                context, acc, depth + 1, insideAggregate);
        ValueType whenFalse = walk(args.get(2), path + ".args[2]", symbols,
                context, acc, depth + 1, insideAggregate);
        if (whenTrue == whenFalse) {
            return whenTrue;
        }
        if (whenTrue == ValueType.NULL) {
            return whenFalse;
        }
        if (whenFalse == ValueType.NULL) {
            return whenTrue;
        }
        // Mixed display branches (text/number) are a legitimate report
        // idiom; the value is formatted at the element, so stay permissive.
        return ValueType.UNKNOWN;
    }

    private void requireNumeric(ValueType type, String path, Acc acc,
                                String message) {
        if (!type.numericOrUnknown()) {
            acc.error("REPORT_EXPRESSION_TYPE", path, message);
        }
    }

    private void requireText(ValueType type, String path, Acc acc,
                             String message) {
        if (type != ValueType.STRING && type != ValueType.UNKNOWN
                && type != ValueType.NULL) {
            acc.error("REPORT_EXPRESSION_TYPE", path, message);
        }
    }

    private void requireBoolean(ValueType type, String path, Acc acc,
                                String message) {
        if (type != ValueType.BOOLEAN && type != ValueType.UNKNOWN
                && type != ValueType.NULL) {
            acc.error("REPORT_EXPRESSION_TYPE", path, message);
        }
    }

    private boolean comparable(ValueType left, ValueType right) {
        if (left == ValueType.UNKNOWN || right == ValueType.UNKNOWN
                || left == ValueType.NULL || right == ValueType.NULL) {
            return true;
        }
        if (left == right) {
            return true;
        }
        return (left == ValueType.DATE || left == ValueType.DATETIME)
                && (right == ValueType.DATE || right == ValueType.DATETIME);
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
            } else {
                out.add(null);
            }
        }
        return out;
    }

    private static String str(Object value) {
        return value instanceof String s ? s : null;
    }
}
