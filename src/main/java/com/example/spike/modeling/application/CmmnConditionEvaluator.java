package com.example.spike.modeling.application;

import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Component;

/**
 * Small evaluator for CMMN rule conditions ({@code ${...}} or a bare
 * variable name) used to enforce applicability rules in the modeling
 * runtime, since the OSS engine ignores them. Supported grammar:
 * {@code ||}, {@code &&}, {@code !}, parentheses, comparisons
 * ({@code == != > < >= <=}) between a variable (dotted path) and a
 * literal (number, 'string', true/false/null) or another variable, and
 * a bare variable/literal as a truthiness test. Anything outside the
 * grammar returns null (unsupported) and the caller fails open with a
 * warning instead of guessing.
 */
@Component
public class CmmnConditionEvaluator {

    /**
     * Grammar support check without variables: true when {@link #evaluate}
     * can decide the condition for some variable values. Method calls,
     * arithmetic, ternary, indexing and word operators are outside the
     * small grammar, so a rule using them can never be enforced and
     * must be rejected at validate time (fail-closed) instead of
     * planning the discretionary item unconditionally.
     */
    public boolean isSupported(String condition) {
        if (condition == null || condition.isBlank()) {
            return false;
        }
        String expression = condition.trim();
        if (expression.startsWith("${") && expression.endsWith("}")) {
            expression = expression.substring(2, expression.length() - 1);
        }
        // Blank out string literals so operators inside them do not count.
        String stripped = expression
                .replaceAll("'[^']*'", "''")
                .replaceAll("\"[^\"]*\"", "\"\"");
        if (stripped.matches(".*[A-Za-z_]\\w*\\s*\\(.*")) {
            return false; // method/function call, e.g. checkAmount(amount)
        }
        if (stripped.matches(".*[+*/%?:\\[\\]].*")
                || stripped.contains(" - ")) {
            return false; // arithmetic / ternary / indexing
        }
        return !stripped.matches(
                ".*\\b(and|or|not|empty|div|mod|eq|ne|lt|gt|le|ge"
                        + "|instanceof)\\b.*");
    }

    /** True/false when supported, null when the expression is not. */
    public Boolean evaluate(String condition, Map<String, Object> variables) {
        if (condition == null || condition.isBlank()) {
            return null;
        }
        String expression = condition.trim();
        if (expression.startsWith("${") && expression.endsWith("}")) {
            expression = expression.substring(2, expression.length() - 1).trim();
        }
        if (expression.isEmpty()) {
            return null;
        }
        try {
            Parser parser = new Parser(expression,
                    variables == null ? Map.of() : variables);
            boolean result = parser.parseOr();
            parser.expectEnd();
            return result;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static final class Parser {
        private final String text;
        private final Map<String, Object> variables;
        private int pos;

        Parser(String text, Map<String, Object> variables) {
            this.text = text;
            this.variables = variables;
        }

        boolean parseOr() {
            boolean value = parseAnd();
            while (consume("||")) {
                boolean right = parseAnd();
                value = value || right;
            }
            return value;
        }

        boolean parseAnd() {
            boolean value = parseUnary();
            while (consume("&&")) {
                boolean right = parseUnary();
                value = value && right;
            }
            return value;
        }

        boolean parseUnary() {
            skipSpaces();
            if (consume("!") && !peek("=")) {
                return !parseUnary();
            }
            if (consume("(")) {
                boolean value = parseOr();
                if (!consume(")")) {
                    throw new IllegalArgumentException("missing )");
                }
                return value;
            }
            return parseComparison();
        }

        boolean parseComparison() {
            Object left = parseOperand();
            skipSpaces();
            for (String operator : new String[]{"==", "!=", ">=", "<=", ">", "<"}) {
                if (consume(operator)) {
                    Object right = parseOperand();
                    return compare(left, operator, right);
                }
            }
            return truthy(left);
        }

        Object parseOperand() {
            skipSpaces();
            if (pos >= text.length()) {
                throw new IllegalArgumentException("operand expected");
            }
            char c = text.charAt(pos);
            if (c == '\'' || c == '"') {
                int end = text.indexOf(c, pos + 1);
                if (end < 0) {
                    throw new IllegalArgumentException("unterminated string");
                }
                String value = text.substring(pos + 1, end);
                pos = end + 1;
                return value;
            }
            int start = pos;
            while (pos < text.length()
                    && (Character.isLetterOrDigit(text.charAt(pos))
                            || "._-".indexOf(text.charAt(pos)) >= 0)) {
                pos++;
            }
            if (start == pos) {
                throw new IllegalArgumentException("operand expected at " + pos);
            }
            String token = text.substring(start, pos);
            return switch (token) {
                case "true" -> Boolean.TRUE;
                case "false" -> Boolean.FALSE;
                case "null" -> null;
                default -> {
                    try {
                        yield Double.parseDouble(token);
                    } catch (NumberFormatException e) {
                        yield lookup(token);
                    }
                }
            };
        }

        Object lookup(String path) {
            Object current = variables;
            for (String part : path.split("\\.")) {
                if (!(current instanceof Map<?, ?> map)) {
                    return null;
                }
                current = map.get(part);
            }
            return current;
        }

        boolean compare(Object left, String operator, Object right) {
            if ("==".equals(operator) || "!=".equals(operator)) {
                boolean equal = valuesEqual(left, right);
                return "==".equals(operator) == equal;
            }
            Double a = asNumber(left);
            Double b = asNumber(right);
            if (a == null || b == null) {
                throw new IllegalArgumentException("numeric comparison only");
            }
            return switch (operator) {
                case ">" -> a > b;
                case "<" -> a < b;
                case ">=" -> a >= b;
                default -> a <= b;
            };
        }

        boolean valuesEqual(Object left, Object right) {
            Double a = asNumber(left);
            Double b = asNumber(right);
            if (a != null && b != null) {
                return a.doubleValue() == b.doubleValue();
            }
            if (left instanceof Boolean || right instanceof Boolean) {
                return truthy(left) == truthy(right)
                        && (left == null) == (right == null);
            }
            return Objects.equals(
                    left == null ? null : String.valueOf(left),
                    right == null ? null : String.valueOf(right));
        }

        Double asNumber(Object value) {
            if (value instanceof Number number) {
                return number.doubleValue();
            }
            if (value instanceof String string) {
                try {
                    return Double.parseDouble(string);
                } catch (NumberFormatException e) {
                    return null;
                }
            }
            return null;
        }

        boolean truthy(Object value) {
            if (value == null) {
                return false;
            }
            if (value instanceof Boolean bool) {
                return bool;
            }
            if (value instanceof Number number) {
                return number.doubleValue() != 0;
            }
            String string = String.valueOf(value);
            return !string.isBlank() && !"false".equalsIgnoreCase(string);
        }

        boolean consume(String token) {
            skipSpaces();
            if (text.startsWith(token, pos)) {
                pos += token.length();
                return true;
            }
            return false;
        }

        boolean peek(String token) {
            return text.startsWith(token, pos);
        }

        void skipSpaces() {
            while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) {
                pos++;
            }
        }

        void expectEnd() {
            skipSpaces();
            if (pos != text.length()) {
                throw new IllegalArgumentException("trailing input at " + pos);
            }
        }
    }
}
