package com.example.spike.dmn.application;

import com.example.spike.engineshared.api.ExpressionSyntaxChecker;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Syntax check for DMN unary tests (input entries) and output entries
 * in the Flowable/JUEL dialect the editor writes: {@code -}
 * (any; an empty entry is rejected so a forgotten cell cannot become
 * a silent wildcard), comparisons ({@code >= 1000}, {@code != "HIGH"}), ranges
 * ({@code [1..10]}), comma lists, {@code not(...)}, literals and bare
 * variables / {@code ${...}} expressions. Grammar only — it never
 * evaluates. Without this, {@code >>== 1000 (((} validated clean,
 * deployed, and then evaluated to a silent empty result.
 */
final class DmnEntrySyntax {

    private static final Pattern NUMBER =
            Pattern.compile("-?\\d+(\\.\\d+)?");
    private static final Pattern QUOTED =
            Pattern.compile("\"([^\"]*)\"|'([^']*)'");
    private static final Pattern VARIABLE =
            Pattern.compile("[A-Za-z_$][\\w$]*(\\.[A-Za-z_$][\\w$]*)*");
    private static final Pattern COMPARISON =
            Pattern.compile("^(>=|<=|!=|>|<|=)\\s*(.+)$",
                    Pattern.DOTALL);

    private DmnEntrySyntax() {
    }

    /** Empty when the input entry is a usable unary test. */
    static Optional<String> unaryTestProblem(String entry) {
        if (entry == null) {
            return Optional.of("the entry is missing");
        }
        String text = entry.trim();
        if (text.isEmpty()) {
            return Optional.of("the entry is empty; write the condition "
                    + "or '-' for any value");
        }
        if (text.equals("-")) {
            return Optional.empty();
        }
        if (!balanced(text)) {
            return Optional.of("unbalanced quotes or brackets");
        }
        if (text.regionMatches(true, 0, "not", 0, 3)
                && text.substring(3).trim().startsWith("(")
                && text.endsWith(")")) {
            String inner = text.substring(text.indexOf('(') + 1,
                    text.length() - 1);
            return unaryTestProblem(inner);
        }
        List<String> parts = DmnXmlModel.splitTopLevel(text);
        if (parts.size() > 1) {
            for (String part : parts) {
                Optional<String> problem = unaryTestProblem(part);
                if (problem.isPresent()) {
                    return problem;
                }
            }
            return Optional.empty();
        }
        if (isRange(text)) {
            return Optional.empty();
        }
        var comparison = COMPARISON.matcher(text);
        if (comparison.matches()) {
            return operandProblem(comparison.group(2).trim());
        }
        return operandProblem(text);
    }

    /** Empty when the output entry is a usable literal/expression. */
    static Optional<String> outputEntryProblem(String entry) {
        if (entry == null) {
            return Optional.of("the entry is missing");
        }
        String text = entry.trim();
        if (text.isEmpty()) {
            return Optional.of("the output entry is empty");
        }
        if (!balanced(text)) {
            return Optional.of("unbalanced quotes or brackets");
        }
        if (text.equals("null")) {
            // The engine evaluates a null output to no result at all,
            // indistinguishable from "no rule matched"
            // (dmn-qa-adversarial-2).
            return Optional.of("null is not a usable output value; "
                    + "write the value the rule should return");
        }
        return operandProblem(text);
    }

    private static final Pattern DIVISION_BY_ZERO = Pattern.compile(
            "(?:/|\\bdiv\\b)\\s*\\(?\\s*-?0+(\\.0+)?\\s*\\)?(?![\\d.])");
    private static final Pattern FORBIDDEN_ACCESS = Pattern.compile(
            "(?i)(\\bT\\s*\\(|\\bnew\\s+[A-Za-z_$]|\\.class\\b"
                    + "|\\bclass\\s*\\.|getClass\\s*\\()");

    /** Literal (quoted/number/boolean/null), variable or ${...}. */
    private static Optional<String> operandProblem(String text) {
        if (text.isEmpty()) {
            return Optional.of("a value is missing");
        }
        if (FORBIDDEN_ACCESS.matcher(text).find()) {
            return Optional.of("type/constructor access is not a JUEL "
                    + "decision-table entry");
        }
        if (DIVISION_BY_ZERO.matcher(text).find()) {
            return Optional.of("division by zero");
        }
        if (QUOTED.matcher(text).matches()) {
            // JUEL string literals have no unicode-style escapes: the
            // engine fails the entry at evaluate time and the result
            // is a silent empty, so reject it here where the author
            // can fix it (dmn-qa-adversarial-2). \" \' and \\ stay.
            String inner = text.substring(1, text.length() - 1);
            for (int i = 0; i + 1 < inner.length(); i++) {
                if (inner.charAt(i) == '\\'
                        && "\"'\\".indexOf(inner.charAt(i + 1)) < 0) {
                    return Optional.of("backslash unicode escapes "
                            + "are not evaluated in a decision-table "
                            + "entry; write the character itself");
                }
            }
            return Optional.empty();
        }
        if (NUMBER.matcher(text).matches()
                || text.equals("true") || text.equals("false")
                || text.equals("null")
                || VARIABLE.matcher(text).matches()) {
            return Optional.empty();
        }
        if (text.startsWith("${") || text.startsWith("#{")) {
            return ExpressionSyntaxChecker.conditionProblem(text);
        }
        if (text.matches("[A-Za-z_$][\\w$]*(\\.[A-Za-z_$][\\w$]*)*\\s*\\(.*\\)")) {
            return Optional.of("a bare function/method call is not a "
                    + "JUEL decision-table entry; use a value, a "
                    + "comparison, or a ${...} expression");
        }
        // Arithmetic / function-call expressions are left to the
        // expression grammar; anything else (>>==, stray operators)
        // fails there with a position.
        return ExpressionSyntaxChecker.problem(text);
    }

    private static boolean isRange(String text) {
        if (!(text.startsWith("[") || text.startsWith("("))
                || !(text.endsWith("]") || text.endsWith(")"))) {
            return false;
        }
        String inner = text.substring(1, text.length() - 1);
        int dots = inner.indexOf("..");
        if (dots < 0) {
            return false;
        }
        return operandProblem(inner.substring(0, dots).trim()).isEmpty()
                && operandProblem(inner.substring(dots + 2).trim())
                        .isEmpty();
    }

    private static boolean balanced(String text) {
        int depth = 0;
        char quote = '\0';
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quote != '\0') {
                if (c == quote) {
                    quote = '\0';
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == ')' || c == ']' || c == '}') {
                if (--depth < 0) {
                    return false;
                }
            }
        }
        return depth == 0 && quote == '\0';
    }

    /** Literal value of an entry for outputValues/aggregation checks. */
    static Optional<Object> literal(String entry) {
        if (entry == null) {
            return Optional.empty();
        }
        String text = entry.trim();
        var quoted = QUOTED.matcher(text);
        if (quoted.matches()) {
            return Optional.of(quoted.group(1) != null
                    ? quoted.group(1) : quoted.group(2));
        }
        if (NUMBER.matcher(text).matches()) {
            return Optional.of(Double.parseDouble(text));
        }
        if (text.equals("true") || text.equals("false")) {
            return Optional.of(Boolean.parseBoolean(text));
        }
        return Optional.empty();
    }

    /** Normalized entry text for content/XML comparison. */
    static String normalize(String entry) {
        if (entry == null) {
            return "";
        }
        String text = entry.trim().replaceAll("\\s+", " ");
        return text.equals("-") ? "" : text;
    }
}
