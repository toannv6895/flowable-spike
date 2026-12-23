package com.example.spike.engineshared.api;


import java.util.Optional;

/**
 * Syntax of an sr:reference notification/decision key: a plain
 * key, or a key carrying {@code ${...}}/{@code #{...}}
 * expressions the delegate evaluates against the execution
 * variables (own-decision, W2-BPMN-REV-IDREF14). Validate exempts
 * expression keys from existence checks, so it must parse them
 * instead: an unclosed, empty or malformed expression deployed
 * clean and only failed at start with a generic message
 * (W2-BPMN-REV-IDREF18), while {@code #{...}} was blocked as a
 * ghost even though the runtime evaluates it. Text outside a
 * wrapper is template text the engine keeps, so each wrapper is
 * checked on its own; braces inside string literals do not
 * close a wrapper.
 */
public final class SrReferenceKeySyntax {

    /**
     * Editor-props key carrying the decision-service reference
     * (DL7-11): core's own copy of the one sr:reference constant
     * it reads, so core imports nothing from notification; a pin
     * test keeps the value equal to the notification vocabulary.
     */
    public static final String DECISION_SERVICE_KEY = "decisionServiceKey";

    private SrReferenceKeySyntax() {
    }

    public static boolean isExpression(String key) {
        return key != null
                && (key.contains("${") || key.contains("#{"));
    }

    /** Empty when every expression wrapper in the key parses. */
    public static Optional<String> problem(String key) {
        if (!isExpression(key)) {
            return Optional.empty();
        }
        int index = 0;
        while (index < key.length()) {
            int dollar = key.indexOf("${", index);
            int hash = key.indexOf("#{", index);
            int open = dollar < 0 ? hash
                    : hash < 0 ? dollar : Math.min(dollar, hash);
            if (open < 0) {
                return Optional.empty();
            }
            int close = wrapperClose(key, open);
            if (close < 0) {
                return Optional.of("the expression starting at '"
                        + key.substring(open)
                        + "' is not closed; close it with '}'");
            }
            Optional<String> inner = ExpressionSyntaxChecker
                    .problem(key.substring(open + 2, close));
            if (inner.isPresent()) {
                return inner;
            }
            index = close + 1;
        }
        return Optional.empty();
    }

    /** Index of the '}' closing the wrapper at {@code open}. */
    private static int wrapperClose(String key, int open) {
        int depth = 1;
        char quote = '\0';
        for (int i = open + 2; i < key.length(); i++) {
            char c = key.charAt(i);
            if (quote != '\0') {
                if (c == '\\') {
                    i++;
                } else if (c == quote) {
                    quote = '\0';
                }
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }
}
