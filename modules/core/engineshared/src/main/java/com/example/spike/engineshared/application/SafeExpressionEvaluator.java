package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.ExpressionEvaluation;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.stereotype.Component;

/**
 * Sandboxed expression/script evaluator for simulation (and only
 * simulation): a small recursive-descent grammar over the simulation
 * variables — literals, dotted variable paths, arithmetic
 * ({@code + - * / %}, string concatenation with {@code +}), comparisons,
 * {@code && || !}, ternary {@code ?:}, parentheses, and the pure
 * functions {@code min/max/abs/length/upper/lower}. There is no method
 * invocation, no type access ({@code T(...)}), no assignment inside an
 * expression and no I/O, so a modelled script cannot reach Java.
 *
 * <p>A script is a {@code ;}/newline separated list of assignments
 * {@code name = expression} (also the common Flowable form
 * {@code execution.setVariable('name', expression)} /
 * {@code planItemInstance.setVariable(...)}), or one bare expression
 * whose value is returned. Anything outside the grammar (real
 * Groovy/JavaScript) raises {@link IllegalArgumentException}; the
 * caller reports it as a simulation warning instead of executing it.
 * Evaluation runs on a daemon thread with a hard timeout and length /
 * step caps, so a pathological expression cannot hang the request.
 */
@Component
public class SafeExpressionEvaluator implements ExpressionEvaluation {

    static final int MAX_LENGTH = 4000;
    static final long TIMEOUT_MS = 500;

    private final ExecutorService executor =
            com.example.spike.kernel.concurrent.BoundedExecutors
                    .boundedPool("modeling-simulation", 8, 128);

    /** Evaluates one expression ({@code ${...}} wrapper optional). */
    public Object evaluate(String expression, Map<String, Object> variables) {
        String body = unwrap(expression);
        return run(() -> {
            Parser parser = new Parser(body, variables);
            Object value = parser.parseTernary();
            parser.expectEnd();
            return value;
        });
    }

    /** Boolean view of {@link #evaluate}; null when unsupported. */
    public Boolean evaluateCondition(String condition,
                                     Map<String, Object> variables) {
        if (condition == null || condition.isBlank()) {
            return null;
        }
        try {
            return truthy(evaluate(condition, variables));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Runs a script of assignments against {@code variables} (mutated).
     * Returns the value of a trailing bare expression, or null.
     */
    public Object runScript(String script, Map<String, Object> variables) {
        if (script == null || script.isBlank()) {
            return null;
        }
        if (script.length() > MAX_LENGTH) {
            throw new IllegalArgumentException(
                    "script exceeds " + MAX_LENGTH + " characters");
        }
        return run(() -> {
            Object last = null;
            for (String raw : script.split("[;\\n]")) {
                String statement = raw.trim();
                if (statement.isEmpty()) {
                    continue;
                }
                last = runStatement(statement, variables);
            }
            return last;
        });
    }

    private Object runStatement(String statement,
                                Map<String, Object> variables) {
        // execution.setVariable('name', expr) and friends.
        var setVariable = java.util.regex.Pattern.compile(
                "^(?:execution|planItemInstance|caseInstance|variables)"
                        + "\\.setVariable\\(\\s*['\"]([A-Za-z_]\\w*)['\"]"
                        + "\\s*,\\s*(.+)\\)$").matcher(statement);
        if (setVariable.matches()) {
            Object value = new Parser(setVariable.group(2), variables)
                    .parseAll();
            variables.put(setVariable.group(1), value);
            return value;
        }
        var assignment = java.util.regex.Pattern.compile(
                "^([A-Za-z_]\\w*)\\s*=(?!=)\\s*(.+)$").matcher(statement);
        if (assignment.matches()) {
            Object value = new Parser(assignment.group(2), variables)
                    .parseAll();
            variables.put(assignment.group(1), value);
            return value;
        }
        return new Parser(unwrap(statement), variables).parseAll();
    }

    private Object run(java.util.concurrent.Callable<Object> task) {
        Future<Object> future;
        try {
            future = executor.submit(task);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            // Robert L74: bounded pool saturated surfaces as a
            // simulation warning, not unbounded thread growth.
            throw new IllegalArgumentException(
                    "expression executor saturated");
        }
        try {
            return future.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new IllegalArgumentException(
                    "expression timed out after " + TIMEOUT_MS + "ms");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IllegalArgumentException illegal) {
                throw illegal;
            }
            throw new IllegalArgumentException(
                    "expression failed: " + e.getCause().getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalArgumentException("expression interrupted");
        }
    }

    static String unwrap(String expression) {
        if (expression == null) {
            throw new IllegalArgumentException("expression is required");
        }
        String body = expression.trim();
        if (body.startsWith("${") && body.endsWith("}")) {
            body = body.substring(2, body.length() - 1).trim();
        }
        if (body.isEmpty() || body.length() > MAX_LENGTH) {
            throw new IllegalArgumentException(
                    "expression is empty or exceeds " + MAX_LENGTH
                            + " characters");
        }
        return body;
    }

    static boolean truthy(Object value) {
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

    private static final class Parser {
        private final String text;
        private final Map<String, Object> variables;
        private int pos;
        private int steps;

        Parser(String text, Map<String, Object> variables) {
            this.text = text;
            this.variables = variables == null ? Map.of() : variables;
        }

        Object parseAll() {
            Object value = parseTernary();
            expectEnd();
            return value;
        }

        void expectEnd() {
            skipSpaces();
            if (pos != text.length()) {
                throw new IllegalArgumentException(
                        "unsupported syntax at " + pos + " in '" + text + "'");
            }
        }

        Object parseTernary() {
            Object condition = parseOr();
            skipSpaces();
            if (consume("?")) {
                Object whenTrue = parseTernary();
                if (!consume(":")) {
                    throw new IllegalArgumentException("missing : in ternary");
                }
                Object whenFalse = parseTernary();
                return truthy(condition) ? whenTrue : whenFalse;
            }
            return condition;
        }

        Object parseOr() {
            Object value = parseAnd();
            while (consume("||")) {
                Object right = parseAnd();
                value = truthy(value) || truthy(right);
            }
            return value;
        }

        Object parseAnd() {
            Object value = parseComparison();
            while (consume("&&")) {
                Object right = parseComparison();
                value = truthy(value) && truthy(right);
            }
            return value;
        }

        Object parseComparison() {
            Object left = parseAdditive();
            skipSpaces();
            for (String operator
                    : new String[]{"==", "!=", ">=", "<=", ">", "<"}) {
                if (consume(operator)) {
                    Object right = parseAdditive();
                    return compare(left, operator, right);
                }
            }
            return left;
        }

        Object parseAdditive() {
            Object value = parseMultiplicative();
            while (true) {
                if (consume("+")) {
                    value = add(value, parseMultiplicative());
                } else if (consume("-")) {
                    value = arithmetic(value, parseMultiplicative(), "-");
                } else {
                    return value;
                }
            }
        }

        Object parseMultiplicative() {
            Object value = parseUnary();
            while (true) {
                if (consume("*")) {
                    value = arithmetic(value, parseUnary(), "*");
                } else if (consume("/")) {
                    value = arithmetic(value, parseUnary(), "/");
                } else if (consume("%")) {
                    value = arithmetic(value, parseUnary(), "%");
                } else {
                    return value;
                }
            }
        }

        Object parseUnary() {
            skipSpaces();
            if (consume("!") && !peek("=")) {
                return !truthy(parseUnary());
            }
            if (consume("-")) {
                return -number(parseUnary());
            }
            if (consume("(")) {
                Object value = parseTernary();
                if (!consume(")")) {
                    throw new IllegalArgumentException("missing )");
                }
                return value;
            }
            return parseOperand();
        }

        Object parseOperand() {
            step();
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
                            || "._".indexOf(text.charAt(pos)) >= 0)) {
                pos++;
            }
            if (start == pos) {
                throw new IllegalArgumentException(
                        "operand expected at " + pos);
            }
            String token = text.substring(start, pos);
            skipSpaces();
            if (peek("(")) {
                return callFunction(token);
            }
            return switch (token) {
                case "true" -> Boolean.TRUE;
                case "false" -> Boolean.FALSE;
                case "null" -> null;
                default -> {
                    try {
                        yield token.contains(".")
                                ? (Object) Double.parseDouble(token)
                                : (Object) Long.parseLong(token);
                    } catch (NumberFormatException e) {
                        yield lookup(token);
                    }
                }
            };
        }

        /** Pure allowlisted functions only; anything else is rejected. */
        Object callFunction(String name) {
            if (!List.of("min", "max", "abs", "length", "upper", "lower")
                    .contains(name)) {
                throw new IllegalArgumentException(
                        "function '" + name + "' is not allowed in "
                                + "simulation expressions");
            }
            consume("(");
            java.util.List<Object> args = new java.util.ArrayList<>();
            if (!peek(")")) {
                args.add(parseTernary());
                while (consume(",")) {
                    args.add(parseTernary());
                }
            }
            if (!consume(")")) {
                throw new IllegalArgumentException("missing ) after " + name);
            }
            return switch (name) {
                case "min" -> Math.min(number(arg(args, 0, name)),
                        number(arg(args, 1, name)));
                case "max" -> Math.max(number(arg(args, 0, name)),
                        number(arg(args, 1, name)));
                case "abs" -> Math.abs(number(arg(args, 0, name)));
                case "length" -> {
                    Object value = arg(args, 0, name);
                    yield value instanceof java.util.Collection<?> coll
                            ? coll.size()
                            : String.valueOf(value == null ? "" : value)
                                    .length();
                }
                case "upper" -> String.valueOf(arg(args, 0, name))
                        .toUpperCase();
                default -> String.valueOf(arg(args, 0, name)).toLowerCase();
            };
        }

        Object arg(List<Object> args, int index, String name) {
            if (index >= args.size()) {
                throw new IllegalArgumentException(
                        name + " needs argument " + (index + 1));
            }
            return args.get(index);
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

        Object add(Object left, Object right) {
            if (left instanceof String || right instanceof String) {
                return String.valueOf(left == null ? "" : left)
                        + String.valueOf(right == null ? "" : right);
            }
            return arithmetic(left, right, "+");
        }

        Object arithmetic(Object left, Object right, String operator) {
            double a = number(left);
            double b = number(right);
            double result = switch (operator) {
                case "+" -> a + b;
                case "-" -> a - b;
                case "*" -> a * b;
                case "/" -> {
                    if (b == 0) {
                        throw new IllegalArgumentException("division by zero");
                    }
                    yield a / b;
                }
                default -> {
                    if (b == 0) {
                        throw new IllegalArgumentException("modulo by zero");
                    }
                    yield a % b;
                }
            };
            // Keep integral results integral so variables stay clean JSON.
            return result == Math.rint(result) && Math.abs(result) < 9e15
                    ? (Object) (long) result : (Object) result;
        }

        boolean compare(Object left, String operator, Object right) {
            if ("==".equals(operator) || "!=".equals(operator)) {
                boolean equal = valuesEqual(left, right);
                return "==".equals(operator) == equal;
            }
            double a = number(left);
            double b = number(right);
            return switch (operator) {
                case ">" -> a > b;
                case "<" -> a < b;
                case ">=" -> a >= b;
                default -> a <= b;
            };
        }

        boolean valuesEqual(Object left, Object right) {
            if (left instanceof Number && right instanceof Number) {
                return ((Number) left).doubleValue()
                        == ((Number) right).doubleValue();
            }
            if (left instanceof Boolean || right instanceof Boolean) {
                return truthy(left) == truthy(right)
                        && (left == null) == (right == null);
            }
            return Objects.equals(
                    left == null ? null : String.valueOf(left),
                    right == null ? null : String.valueOf(right));
        }

        double number(Object value) {
            if (value instanceof Number number) {
                return number.doubleValue();
            }
            if (value instanceof Boolean bool) {
                return bool ? 1 : 0;
            }
            if (value != null) {
                try {
                    return Double.parseDouble(String.valueOf(value));
                } catch (NumberFormatException e) {
                    // fall through
                }
            }
            throw new IllegalArgumentException(
                    "numeric value expected, got " + value);
        }

        void step() {
            if (++steps > 1000) {
                throw new IllegalArgumentException("expression too complex");
            }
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
            skipSpaces();
            return text.startsWith(token, pos);
        }

        void skipSpaces() {
            while (pos < text.length()
                    && Character.isWhitespace(text.charAt(pos))) {
                pos++;
            }
        }
    }
}
