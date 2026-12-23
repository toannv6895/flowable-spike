package com.example.spike.form.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.example.spike.form.domain.ValidationActionTypes;
import org.springframework.stereotype.Component;

/**
 * Parser + evaluator for the safe expression language shared by
 * {@code computed}, {@code defaultValue} templates ({@code {{expr}}}),
 * {@code assign}/{@code script} actions and string {@code custom}
 * validation conditions. No eval, no reflection, no member access on Java
 * objects: values are plain JSON-shaped data (String/Number/Boolean/
 * List/Map/null) read from the variable context.
 *
 * <pre>
 *   expr       := ternary
 *   ternary    := or ("?" expr ":" expr)?
 *   or         := and ("||" and)*
 *   and        := equality ("&amp;&amp;" equality)*
 *   equality   := comparison (("==" | "!=") comparison)*
 *   comparison := additive (("&gt;" | "&gt;=" | "&lt;" | "&lt;=") additive)*
 *   additive   := multiplicative (("+" | "-") multiplicative)*
 *   multiplicative := unary (("*" | "/" | "%") unary)*
 *   unary      := ("!" | "-" | "+") unary | primary
 *   primary    := number | 'string' | "string" | true | false | null
 *               | "(" expr ")" | function "(" args? ")" | path
 *   path       := identifier ("." identifier)*   // bare var, $temp.x,
 *               // $currentUser.id, $route.x (any $root reads the context)
 *   function   := len | upper | lower | coalesce | round | abs | min | max
 * </pre>
 *
 * Anything outside the grammar is a parse error, which is how the dangerous
 * constructs are blocked: {@code ;} and assignment inside an expression,
 * index/bracket access, unknown function calls, and the path segments
 * {@code constructor}/{@code __proto__}/{@code prototype}. Source length
 * and nesting depth are capped ({@link ValidationActionTypes}).
 *
 * <p>Semantics: a missing variable reads as null. Truthiness is
 * null/false/0/"" = false, everything else true; {@code &&}/{@code ||}/
 * {@code !} return booleans. {@code +} concatenates when either side is a
 * string (null stringifies as ""), otherwise adds numerically with null
 * counting as 0 (so computed totals tolerate empty inputs); numeric strings
 * coerce in arithmetic. {@code ==} is strict except numbers compare
 * numerically. Ordering compares numbers numerically or strings
 * lexicographically, anything else (incl. null) is false. Division/modulo
 * by zero is an evaluation error, not Infinity.
 *
 * <p>Script actions use an assignment list on top of the same grammar:
 * {@code target = expr} separated by {@code ;} (or newline), where target
 * is a bare variable or {@code $temp.x}.
 */
@Component("formSafeExpressionEvaluator")
public class SafeExpressionEvaluator {

    /** Parse or evaluation failure; message is safe to surface to designers. */
    public static class ExpressionException extends RuntimeException {
        public ExpressionException(String message) {
            super(message);
        }
    }

    private static final Set<String> FUNCTIONS =
            Set.of("len", "upper", "lower", "coalesce", "round", "abs", "min", "max");
    private static final String ROOT_TEMP = "$temp";
    private static final String ROOT_CURRENT_USER = "$currentUser";
    private static final int DIVISION_SCALE = 10;

    /** True when the expression parses inside the safe grammar. */
    public boolean isValid(String expression) {
        return validationError(expression) == null;
    }

    /** Parse error description, or null when the expression is valid. */
    public String validationError(String expression) {
        try {
            parse(expression);
            return null;
        } catch (ExpressionException e) {
            return e.getMessage();
        }
    }

    /** True when the script is a valid assignment list (script actions). */
    public boolean isValidAssignments(String script) {
        return assignmentsValidationError(script) == null;
    }

    /** Parse error description, or null when the assignment list is valid. */
    public String assignmentsValidationError(String script) {
        try {
            parseAssignments(script);
            return null;
        } catch (ExpressionException e) {
            return e.getMessage();
        }
    }

    public Object evaluate(String expression, Map<String, Object> variables) {
        return evaluate(expression, variables, null);
    }

    /**
     * Evaluates against the variable context. {@code actor} feeds
     * {@code $currentUser.id} when the context carries no explicit
     * {@code $currentUser} map; {@code $temp.x} falls back to the context
     * itself (submitted variables) when no {@code $temp} map is present.
     *
     * @throws ExpressionException on parse or evaluation failure
     */
    public Object evaluate(String expression, Map<String, Object> variables, String actor) {
        Node node = parse(expression);
        Map<String, Object> context = variables == null ? Map.of() : variables;
        return node.eval(context, actor);
    }

    /**
     * Runs an assignment list, returning target -&gt; value in order. Later
     * assignments see earlier ones (bare targets write into a copy of the
     * context, {@code $temp.x} writes under {@code x}).
     */
    public Map<String, Object> evaluateAssignments(String script,
                                                   Map<String, Object> variables,
                                                   String actor) {
        List<Assignment> assignments = parseAssignments(script);
        Map<String, Object> context = new LinkedHashMap<>(
                variables == null ? Map.of() : variables);
        Map<String, Object> result = new LinkedHashMap<>();
        for (Assignment assignment : assignments) {
            Object value = assignment.value().eval(context, actor);
            result.put(assignment.target(), value);
            context.put(bareTarget(assignment.target()), value);
        }
        return result;
    }

    /** Assignment target shape: bare identifier or {@code $temp.identifier}. */
    public static boolean isValidTarget(String target) {
        if (target == null || target.isBlank()) {
            return false;
        }
        String name = target.startsWith(ROOT_TEMP + ".")
                ? target.substring(ROOT_TEMP.length() + 1) : target;
        return isIdentifier(name)
                && !ValidationActionTypes.FORBIDDEN_SEGMENTS.contains(name);
    }

    private static String bareTarget(String target) {
        return target.startsWith(ROOT_TEMP + ".")
                ? target.substring(ROOT_TEMP.length() + 1) : target;
    }

    private static boolean isIdentifier(String value) {
        if (value == null || value.isEmpty()
                || !(Character.isLetter(value.charAt(0)) || value.charAt(0) == '_')) {
            return false;
        }
        for (int i = 1; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '_') {
                return false;
            }
        }
        return true;
    }

    // --- AST ---------------------------------------------------------------

    private sealed interface Node {
        Object eval(Map<String, Object> context, String actor);
    }

    private record Literal(Object value) implements Node {
        public Object eval(Map<String, Object> context, String actor) {
            return value;
        }
    }

    private record Path(List<String> segments) implements Node {
        public Object eval(Map<String, Object> context, String actor) {
            String root = segments.get(0);
            Object current;
            int from;
            if (ROOT_TEMP.equals(root) && !(context.get(ROOT_TEMP) instanceof Map)) {
                // No explicit $temp map: temp variables are the context itself.
                current = context;
                from = 1;
            } else if (ROOT_CURRENT_USER.equals(root)
                    && !(context.get(ROOT_CURRENT_USER) instanceof Map)) {
                Map<String, Object> user = new LinkedHashMap<>();
                user.put("id", actor);
                current = user;
                from = 1;
            } else {
                current = context.get(root);
                from = 1;
            }
            for (int i = from; i < segments.size(); i++) {
                if (!(current instanceof Map<?, ?> map)) {
                    return null;
                }
                current = map.get(segments.get(i));
            }
            return current;
        }
    }

    private record Unary(String operator, Node operand) implements Node {
        public Object eval(Map<String, Object> context, String actor) {
            Object value = operand.eval(context, actor);
            return switch (operator) {
                case "!" -> !truthy(value);
                case "-" -> negate(toNumber(value, "unary -"));
                default -> toNumber(value, "unary +");
            };
        }
    }

    private record Binary(String operator, Node left, Node right) implements Node {
        public Object eval(Map<String, Object> context, String actor) {
            // Short-circuiting logical operators return booleans.
            if ("&&".equals(operator)) {
                return truthy(left.eval(context, actor))
                        && truthy(right.eval(context, actor));
            }
            if ("||".equals(operator)) {
                return truthy(left.eval(context, actor))
                        || truthy(right.eval(context, actor));
            }
            Object a = left.eval(context, actor);
            Object b = right.eval(context, actor);
            return switch (operator) {
                case "+" -> plus(a, b);
                case "-" -> numberResult(toNumber(a, "-").subtract(toNumber(b, "-")));
                case "*" -> numberResult(toNumber(a, "*").multiply(toNumber(b, "*")));
                case "/" -> divide(a, b);
                case "%" -> remainder(a, b);
                case "==" -> strictEquals(a, b);
                case "!=" -> !strictEquals(a, b);
                default -> ordering(operator, a, b);
            };
        }
    }

    private record Ternary(Node condition, Node whenTrue, Node whenFalse) implements Node {
        public Object eval(Map<String, Object> context, String actor) {
            return truthy(condition.eval(context, actor))
                    ? whenTrue.eval(context, actor)
                    : whenFalse.eval(context, actor);
        }
    }

    private record Call(String function, List<Node> args) implements Node {
        public Object eval(Map<String, Object> context, String actor) {
            List<Object> values = new ArrayList<>();
            for (Node arg : args) {
                values.add(arg.eval(context, actor));
            }
            return switch (function) {
                case "len" -> length(values.get(0));
                case "upper" -> stringify(values.get(0)).toUpperCase(Locale.ROOT);
                case "lower" -> stringify(values.get(0)).toLowerCase(Locale.ROOT);
                case "coalesce" -> coalesce(values);
                case "round" -> round(values);
                case "abs" -> numberResult(toNumber(values.get(0), "abs").abs());
                case "min" -> minMax(values, true);
                case "max" -> minMax(values, false);
                default -> throw new ExpressionException("Unknown function: " + function);
            };
        }
    }

    private record Assignment(String target, Node value) {
    }

    // --- value semantics -----------------------------------------------------

    static boolean truthy(Object value) {
        if (value == null || Boolean.FALSE.equals(value)) {
            return false;
        }
        if (value instanceof Number number) {
            return number.doubleValue() != 0;
        }
        if (value instanceof String text) {
            return !text.isEmpty();
        }
        return true;
    }

    static String stringify(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.stripTrailingZeros().toPlainString();
        }
        return String.valueOf(value);
    }

    /** Numeric coercion: null counts as 0, numeric strings parse. */
    static BigDecimal toNumber(Object value, String operator) {
        if (value == null) {
            return BigDecimal.ZERO;
        }
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        if (value instanceof String text) {
            try {
                return new BigDecimal(text.trim());
            } catch (NumberFormatException e) {
                throw new ExpressionException(
                        "Value '" + text + "' is not a number (operator " + operator + ")");
            }
        }
        throw new ExpressionException(
                "Value is not a number (operator " + operator + ")");
    }

    /** Integral results surface as Long, fractional as BigDecimal. */
    static Object numberResult(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        if (stripped.scale() <= 0) {
            try {
                return stripped.longValueExact();
            } catch (ArithmeticException overflow) {
                return stripped;
            }
        }
        return stripped;
    }

    private static Object negate(BigDecimal value) {
        return numberResult(value.negate());
    }

    private static Object plus(Object a, Object b) {
        if (a instanceof String || b instanceof String) {
            return stringify(a) + stringify(b);
        }
        return numberResult(toNumber(a, "+").add(toNumber(b, "+")));
    }

    private static Object divide(Object a, Object b) {
        BigDecimal divisor = toNumber(b, "/");
        if (divisor.compareTo(BigDecimal.ZERO) == 0) {
            throw new ExpressionException("Division by zero");
        }
        return numberResult(toNumber(a, "/")
                .divide(divisor, DIVISION_SCALE, RoundingMode.HALF_UP));
    }

    private static Object remainder(Object a, Object b) {
        BigDecimal divisor = toNumber(b, "%");
        if (divisor.compareTo(BigDecimal.ZERO) == 0) {
            throw new ExpressionException("Division by zero");
        }
        return numberResult(toNumber(a, "%").remainder(divisor));
    }

    /** Strict equality, except numbers compare numerically. */
    static boolean strictEquals(Object a, Object b) {
        if (a == null || b == null) {
            return a == b;
        }
        if (a instanceof Number && b instanceof Number) {
            return toNumber(a, "==").compareTo(toNumber(b, "==")) == 0;
        }
        if (!a.getClass().equals(b.getClass())) {
            return false;
        }
        return a.equals(b);
    }

    private static boolean ordering(String operator, Object a, Object b) {
        Integer cmp = null;
        if ((a instanceof Number || isNumericString(a))
                && (b instanceof Number || isNumericString(b))) {
            cmp = toNumber(a, operator).compareTo(toNumber(b, operator));
        } else if (a instanceof String left && b instanceof String right) {
            cmp = left.compareTo(right);
        }
        if (cmp == null) {
            return false;
        }
        return switch (operator) {
            case ">" -> cmp > 0;
            case ">=" -> cmp >= 0;
            case "<" -> cmp < 0;
            default -> cmp <= 0;
        };
    }

    private static boolean isNumericString(Object value) {
        if (!(value instanceof String text) || text.isBlank()) {
            return false;
        }
        try {
            new BigDecimal(text.trim());
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static Object length(Object value) {
        if (value == null) {
            return 0L;
        }
        if (value instanceof String text) {
            return (long) text.length();
        }
        if (value instanceof List<?> list) {
            return (long) list.size();
        }
        if (value instanceof Map<?, ?> map) {
            return (long) map.size();
        }
        throw new ExpressionException("len() expects a string, list or object");
    }

    private static Object coalesce(List<Object> values) {
        for (Object value : values) {
            if (value != null && !"".equals(value)) {
                return value;
            }
        }
        return null;
    }

    private static Object round(List<Object> values) {
        int digits = values.size() > 1
                ? toNumber(values.get(1), "round").intValue() : 0;
        if (digits < 0 || digits > 10) {
            throw new ExpressionException("round() digits must be between 0 and 10");
        }
        return numberResult(toNumber(values.get(0), "round")
                .setScale(digits, RoundingMode.HALF_UP));
    }

    private static Object minMax(List<Object> values, boolean min) {
        BigDecimal best = null;
        for (Object value : values) {
            if (value == null) {
                continue;
            }
            BigDecimal number = toNumber(value, min ? "min" : "max");
            if (best == null || (min ? number.compareTo(best) < 0
                    : number.compareTo(best) > 0)) {
                best = number;
            }
        }
        return best == null ? null : numberResult(best);
    }

    // --- parser --------------------------------------------------------------

    private Node parse(String expression) {
        Parser parser = new Parser(expression);
        Node node = parser.parseExpression(0);
        parser.skipWhitespace();
        if (!parser.atEnd()) {
            throw parser.error("Unexpected trailing characters");
        }
        return node;
    }

    private List<Assignment> parseAssignments(String script) {
        Parser parser = new Parser(script);
        List<Assignment> assignments = new ArrayList<>();
        parser.skipWhitespaceAndSemicolons();
        while (!parser.atEnd()) {
            String target = parser.parseTarget();
            parser.expectAssignmentEquals();
            Node value = parser.parseExpression(0);
            assignments.add(new Assignment(target, value));
            parser.skipWhitespaceAndSemicolons();
        }
        if (assignments.isEmpty()) {
            throw new ExpressionException("Script must contain at least one assignment");
        }
        return assignments;
    }

    private static final class Parser {
        private final String input;
        private int pos;

        Parser(String input) {
            if (input == null || input.isBlank()) {
                throw new ExpressionException("Expression must not be blank");
            }
            if (input.length() > ValidationActionTypes.MAX_EXPRESSION_LENGTH) {
                throw new ExpressionException("Expression exceeds "
                        + ValidationActionTypes.MAX_EXPRESSION_LENGTH + " characters");
            }
            this.input = input;
        }

        boolean atEnd() {
            return pos >= input.length();
        }

        ExpressionException error(String message) {
            return new ExpressionException(message + " at position " + pos
                    + " in expression: " + input);
        }

        void skipWhitespace() {
            while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) {
                pos++;
            }
        }

        void skipWhitespaceAndSemicolons() {
            skipWhitespace();
            while (pos < input.length() && input.charAt(pos) == ';') {
                pos++;
                skipWhitespace();
            }
        }

        private boolean consume(String token) {
            skipWhitespace();
            if (input.startsWith(token, pos)) {
                pos += token.length();
                return true;
            }
            return false;
        }

        private boolean peek(String token) {
            skipWhitespace();
            return input.startsWith(token, pos);
        }

        private void checkDepth(int depth) {
            if (depth > ValidationActionTypes.MAX_EXPRESSION_DEPTH) {
                throw error("Expression is nested too deeply");
            }
        }

        Node parseExpression(int depth) {
            checkDepth(depth);
            Node condition = parseOr(depth);
            if (consume("?")) {
                Node whenTrue = parseExpression(depth + 1);
                if (!consume(":")) {
                    throw error("Ternary expression requires ':'");
                }
                Node whenFalse = parseExpression(depth + 1);
                return new Ternary(condition, whenTrue, whenFalse);
            }
            return condition;
        }

        private Node parseOr(int depth) {
            Node left = parseAnd(depth);
            while (consume("||")) {
                left = new Binary("||", left, parseAnd(depth));
            }
            return left;
        }

        private Node parseAnd(int depth) {
            Node left = parseEquality(depth);
            while (consume("&&")) {
                left = new Binary("&&", left, parseEquality(depth));
            }
            return left;
        }

        private Node parseEquality(int depth) {
            Node left = parseComparison(depth);
            while (true) {
                if (consume("==")) {
                    left = new Binary("==", left, parseComparison(depth));
                } else if (consume("!=")) {
                    left = new Binary("!=", left, parseComparison(depth));
                } else {
                    return left;
                }
            }
        }

        private Node parseComparison(int depth) {
            Node left = parseAdditive(depth);
            while (true) {
                // Two-character operators first so ">=" is not read as ">".
                if (consume(">=")) {
                    left = new Binary(">=", left, parseAdditive(depth));
                } else if (consume("<=")) {
                    left = new Binary("<=", left, parseAdditive(depth));
                } else if (consume(">")) {
                    left = new Binary(">", left, parseAdditive(depth));
                } else if (consume("<")) {
                    left = new Binary("<", left, parseAdditive(depth));
                } else {
                    return left;
                }
            }
        }

        private Node parseAdditive(int depth) {
            Node left = parseMultiplicative(depth);
            while (true) {
                if (consume("+")) {
                    left = new Binary("+", left, parseMultiplicative(depth));
                } else if (consume("-")) {
                    left = new Binary("-", left, parseMultiplicative(depth));
                } else {
                    return left;
                }
            }
        }

        private Node parseMultiplicative(int depth) {
            Node left = parseUnary(depth);
            while (true) {
                if (consume("*")) {
                    left = new Binary("*", left, parseUnary(depth));
                } else if (consume("/")) {
                    left = new Binary("/", left, parseUnary(depth));
                } else if (consume("%")) {
                    left = new Binary("%", left, parseUnary(depth));
                } else {
                    return left;
                }
            }
        }

        private Node parseUnary(int depth) {
            checkDepth(depth);
            if (peek("!") && !peek("!=")) {
                consume("!");
                return new Unary("!", parseUnary(depth + 1));
            }
            if (consume("-")) {
                return new Unary("-", parseUnary(depth + 1));
            }
            if (consume("+")) {
                return new Unary("+", parseUnary(depth + 1));
            }
            return parsePrimary(depth);
        }

        private Node parsePrimary(int depth) {
            skipWhitespace();
            if (atEnd()) {
                throw error("Unexpected end of expression");
            }
            char c = input.charAt(pos);
            if (c == '(') {
                pos++;
                Node inner = parseExpression(depth + 1);
                if (!consume(")")) {
                    throw error("Missing closing parenthesis");
                }
                return inner;
            }
            if (c == '\'' || c == '"') {
                return new Literal(parseStringLiteral());
            }
            if (Character.isDigit(c)) {
                return new Literal(parseNumberLiteral());
            }
            if (Character.isLetter(c) || c == '_' || c == '$') {
                return parseIdentifierPrimary(depth);
            }
            throw error("Unexpected character '" + c + "'");
        }

        private Node parseIdentifierPrimary(int depth) {
            String first = parseIdentifier();
            switch (first) {
                case "true" -> {
                    return new Literal(Boolean.TRUE);
                }
                case "false" -> {
                    return new Literal(Boolean.FALSE);
                }
                case "null" -> {
                    return new Literal(null);
                }
                default -> {
                    // fall through to function call / path
                }
            }
            if (peek("(")) {
                if (!FUNCTIONS.contains(first)) {
                    throw error("Function '" + first + "' is not allowed");
                }
                consume("(");
                List<Node> args = new ArrayList<>();
                if (!peek(")")) {
                    args.add(parseExpression(depth + 1));
                    while (consume(",")) {
                        args.add(parseExpression(depth + 1));
                    }
                }
                if (!consume(")")) {
                    throw error("Missing closing parenthesis in " + first + "()");
                }
                checkArity(first, args.size());
                return new Call(first, args);
            }
            List<String> segments = new ArrayList<>();
            segments.add(first);
            checkSegment(first);
            while (peek(".")) {
                consume(".");
                String segment = parseIdentifier();
                checkSegment(segment);
                segments.add(segment);
            }
            return new Path(segments);
        }

        private void checkSegment(String segment) {
            if (ValidationActionTypes.FORBIDDEN_SEGMENTS.contains(segment)) {
                throw error("Path segment '" + segment + "' is not allowed");
            }
        }

        private void checkArity(String function, int count) {
            boolean ok = switch (function) {
                case "len", "upper", "lower", "abs" -> count == 1;
                case "round" -> count == 1 || count == 2;
                default -> count >= 1; // coalesce / min / max
            };
            if (!ok) {
                throw error("Function '" + function + "' called with "
                        + count + " argument(s)");
            }
        }

        /** Assignment target: bare identifier or $temp.identifier. */
        String parseTarget() {
            skipWhitespace();
            String first = parseIdentifier();
            String target = first;
            if (peek(".")) {
                consume(".");
                String second = parseIdentifier();
                target = first + "." + second;
            }
            if (!isValidTarget(target)) {
                throw error("Assignment target '" + target
                        + "' must be a variable or $temp.<variable>");
            }
            return target;
        }

        void expectAssignmentEquals() {
            skipWhitespace();
            if (peek("==") || !consume("=")) {
                throw error("Assignment requires '='");
            }
        }

        private String parseIdentifier() {
            skipWhitespace();
            if (atEnd()) {
                throw error("Expected an identifier");
            }
            char first = input.charAt(pos);
            if (!Character.isLetter(first) && first != '_' && first != '$') {
                throw error("Expected an identifier");
            }
            int start = pos++;
            while (pos < input.length()) {
                char c = input.charAt(pos);
                if (Character.isLetterOrDigit(c) || c == '_' || c == '$') {
                    pos++;
                } else {
                    break;
                }
            }
            return input.substring(start, pos);
        }

        private String parseStringLiteral() {
            char quote = input.charAt(pos++);
            StringBuilder value = new StringBuilder();
            while (pos < input.length()) {
                char c = input.charAt(pos++);
                if (c == '\\' && pos < input.length()) {
                    char escaped = input.charAt(pos++);
                    value.append(switch (escaped) {
                        case 'n' -> '\n';
                        case 't' -> '\t';
                        case 'r' -> '\r';
                        default -> escaped;
                    });
                } else if (c == quote) {
                    return value.toString();
                } else {
                    value.append(c);
                }
            }
            throw error("Unterminated string literal");
        }

        private Object parseNumberLiteral() {
            int start = pos;
            while (pos < input.length() && Character.isDigit(input.charAt(pos))) {
                pos++;
            }
            if (pos < input.length() && input.charAt(pos) == '.'
                    && pos + 1 < input.length()
                    && Character.isDigit(input.charAt(pos + 1))) {
                pos++;
                while (pos < input.length() && Character.isDigit(input.charAt(pos))) {
                    pos++;
                }
            }
            if (pos < input.length()
                    && (input.charAt(pos) == 'e' || input.charAt(pos) == 'E')) {
                int mark = pos++;
                if (pos < input.length()
                        && (input.charAt(pos) == '+' || input.charAt(pos) == '-')) {
                    pos++;
                }
                if (pos < input.length() && Character.isDigit(input.charAt(pos))) {
                    while (pos < input.length()
                            && Character.isDigit(input.charAt(pos))) {
                        pos++;
                    }
                } else {
                    pos = mark;
                }
            }
            return numberResult(new BigDecimal(input.substring(start, pos)));
        }
    }
}
