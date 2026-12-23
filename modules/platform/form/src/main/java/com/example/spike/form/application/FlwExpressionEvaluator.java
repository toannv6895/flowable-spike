package com.example.spike.form.application;

import java.util.Map;

import org.springframework.stereotype.Component;

/**
 * Server-side evaluator for raw-string conditions using the {@code flw.*}
 * helper namespace (the string form of a condition, as opposed to the
 * condition tree). Supported grammar, deliberately small:
 *
 * <pre>
 *   expr    := or
 *   or      := and ("||" and)*
 *   and     := unary ("&amp;&amp;" unary)*
 *   unary   := "!" unary | "(" expr ")" | atom
 *   atom    := "flw.isEmpty(" variable ")" | "flw.isNotEmpty(" variable ")"
 *            | "flw.currentUser" ("==" | "!=") stringLiteral
 *            | stringLiteral ("==" | "!=") "flw.currentUser"
 *   variable:= dotted identifier path, e.g. applicant or address.city
 * </pre>
 *
 * Semantics match the condition tree: {@code isEmpty} is null or {@code ""},
 * a missing variable reads as null, and {@code flw.currentUser} is the
 * submitting actor (null for a system/anonymous submit, so {@code ==} is
 * false and {@code !=} is true). Anything outside this grammar is
 * unsupported: {@link #evaluate} returns null and the caller keeps the
 * historical fail-open behaviour for raw strings (visible / required).
 */
@Component
public class FlwExpressionEvaluator {

    /** True when the expression is entirely inside the supported grammar. */
    public boolean isSupported(String expression) {
        return parse(expression) != null;
    }

    /**
     * Evaluates the expression, or returns null when it is not a supported
     * {@code flw.*} expression (caller decides the fallback).
     */
    public Boolean evaluate(String expression, Map<String, Object> variables, String actor) {
        Node node = parse(expression);
        if (node == null) {
            return null;
        }
        Map<String, Object> context = variables == null ? Map.of() : variables;
        return node.eval(context, actor);
    }

    private sealed interface Node {
        boolean eval(Map<String, Object> variables, String actor);
    }

    private record Or(Node left, Node right) implements Node {
        public boolean eval(Map<String, Object> v, String actor) {
            return left.eval(v, actor) || right.eval(v, actor);
        }
    }

    private record And(Node left, Node right) implements Node {
        public boolean eval(Map<String, Object> v, String actor) {
            return left.eval(v, actor) && right.eval(v, actor);
        }
    }

    private record Not(Node child) implements Node {
        public boolean eval(Map<String, Object> v, String actor) {
            return !child.eval(v, actor);
        }
    }

    private record EmptyCheck(String variable, boolean negate) implements Node {
        public boolean eval(Map<String, Object> v, String actor) {
            Object value = lookup(v, variable);
            boolean empty = value == null || "".equals(value);
            return negate != empty;
        }
    }

    private record CurrentUserCheck(String expected, boolean negate) implements Node {
        public boolean eval(Map<String, Object> v, String actor) {
            boolean equal = expected.equals(actor);
            return negate != equal;
        }
    }

    private static Object lookup(Map<String, Object> variables, String path) {
        Object current = variables;
        for (String segment : path.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(segment);
        }
        return current;
    }

    private Node parse(String expression) {
        if (expression == null || expression.isBlank() || !expression.contains("flw.")) {
            return null;
        }
        Parser parser = new Parser(expression);
        Node node = parser.parseOr();
        parser.skipWhitespace();
        return node != null && parser.atEnd() ? node : null;
    }

    /** Recursive-descent parser; any mismatch yields null (unsupported). */
    private static final class Parser {
        private final String input;
        private int pos;

        Parser(String input) {
            this.input = input;
        }

        boolean atEnd() {
            return pos >= input.length();
        }

        void skipWhitespace() {
            while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) {
                pos++;
            }
        }

        Node parseOr() {
            Node left = parseAnd();
            if (left == null) {
                return null;
            }
            while (consume("||")) {
                Node right = parseAnd();
                if (right == null) {
                    return null;
                }
                left = new Or(left, right);
            }
            return left;
        }

        Node parseAnd() {
            Node left = parseUnary();
            if (left == null) {
                return null;
            }
            while (consume("&&")) {
                Node right = parseUnary();
                if (right == null) {
                    return null;
                }
                left = new And(left, right);
            }
            return left;
        }

        Node parseUnary() {
            skipWhitespace();
            if (consume("!") && !peek("=")) {
                Node child = parseUnary();
                return child == null ? null : new Not(child);
            }
            if (consume("(")) {
                Node inner = parseOr();
                return inner != null && consume(")") ? inner : null;
            }
            return parseAtom();
        }

        Node parseAtom() {
            skipWhitespace();
            if (consume("flw.isEmpty(")) {
                String variable = parseVariable();
                return variable != null && consume(")") ? new EmptyCheck(variable, false) : null;
            }
            if (consume("flw.isNotEmpty(")) {
                String variable = parseVariable();
                return variable != null && consume(")") ? new EmptyCheck(variable, true) : null;
            }
            if (consume("flw.currentUser")) {
                Boolean negate = parseEquality();
                String literal = negate == null ? null : parseStringLiteral();
                return literal == null ? null : new CurrentUserCheck(literal, negate);
            }
            String literal = parseStringLiteral();
            if (literal != null) {
                Boolean negate = parseEquality();
                if (negate != null && consume("flw.currentUser")) {
                    return new CurrentUserCheck(literal, negate);
                }
            }
            return null;
        }

        private Boolean parseEquality() {
            if (consume("==")) {
                return false;
            }
            if (consume("!=")) {
                return true;
            }
            return null;
        }

        private String parseVariable() {
            skipWhitespace();
            int start = pos;
            if (pos >= input.length() || !isIdentifierStart(input.charAt(pos))) {
                return null;
            }
            pos++;
            while (pos < input.length()) {
                char c = input.charAt(pos);
                if (isIdentifierPart(c)) {
                    pos++;
                } else if (c == '.' && pos + 1 < input.length()
                        && isIdentifierStart(input.charAt(pos + 1))) {
                    pos++;
                } else {
                    break;
                }
            }
            return input.substring(start, pos);
        }

        private String parseStringLiteral() {
            skipWhitespace();
            if (pos >= input.length()) {
                return null;
            }
            char quote = input.charAt(pos);
            if (quote != '\'' && quote != '"') {
                return null;
            }
            pos++;
            StringBuilder value = new StringBuilder();
            while (pos < input.length()) {
                char c = input.charAt(pos++);
                if (c == '\\' && pos < input.length()) {
                    value.append(input.charAt(pos++));
                } else if (c == quote) {
                    return value.toString();
                } else {
                    value.append(c);
                }
            }
            return null;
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

        private boolean isIdentifierStart(char c) {
            return Character.isLetter(c) || c == '_' || c == '$';
        }

        private boolean isIdentifierPart(char c) {
            return Character.isLetterOrDigit(c) || c == '_' || c == '$';
        }
    }
}
