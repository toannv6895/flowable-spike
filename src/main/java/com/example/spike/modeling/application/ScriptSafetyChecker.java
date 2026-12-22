package com.example.spike.modeling.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Allowlist check for script-task scripts (Groovy/JavaScript).
 *
 * <p>The engine runs scripts inside the application JVM without
 * isolation (Enterprise docs: Groovy has no isolation and is being
 * disabled by default; scripts must use a secure engine). Until a
 * secure engine exists here, validate/deploy only accept the safe
 * subset modelers actually need: assignments and
 * {@code execution.setVariable(...)} over process variables with
 * arithmetic/comparison/string expressions. Anything that can reach
 * a Java class, the file system, reflection or the runtime —
 * {@code new File(...)}, {@code System.exit(0)}, {@code x.class},
 * imports, closures, method calls other than the execution variable
 * API and {@code Math.*} — is a validation error, so a script can
 * never read server files or kill the backend (adversarial-1).
 * Complex logic belongs in a service task / service registry
 * operation, not in an inline script.
 */
public final class ScriptSafetyChecker {

    private static final int MAX_LENGTH = 4000;

    private static final Set<String> EXECUTION_METHODS = Set.of(
            "setVariable", "setVariableLocal", "getVariable",
            "getVariableLocal", "hasVariable");

    private static final Set<String> KEYWORDS = Set.of(
            "new", "import", "package", "class", "interface", "enum",
            "trait", "extends", "implements", "def", "void", "static",
            "final", "abstract", "native", "transient", "volatile",
            "try", "catch", "finally", "throw", "throws", "while",
            "for", "do", "switch", "case", "synchronized", "instanceof",
            "as", "in", "function", "var", "let", "const", "this",
            "super", "owner", "delegate", "binding", "delete", "typeof",
            "yield", "async", "await", "goto", "assert");

    /** Property names that reach class/reflection internals. */
    private static final Set<String> FORBIDDEN_PROPERTIES = Set.of(
            "class", "classLoader", "metaClass", "binding", "properties",
            "methods", "fields", "constructors", "declaredMethods",
            "declaredFields", "protectionDomain", "codeSource");

    private ScriptSafetyChecker() {
    }

    private record Token(String kind, String text) {
    }

    /**
     * Empty when {@code script} stays inside the safe subset;
     * otherwise a plain-language reason (no script echo).
     */
    public static Optional<String> problem(String script) {
        if (script == null || script.isBlank()) {
            return Optional.empty();
        }
        if (script.length() > MAX_LENGTH) {
            return Optional.of("the script is too long; move the "
                    + "logic to a service task");
        }
        List<Token> tokens;
        try {
            tokens = tokenize(script);
        } catch (IllegalArgumentException e) {
            return Optional.of(e.getMessage());
        }
        for (int i = 0; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            Token prev = i > 0 ? tokens.get(i - 1) : null;
            Token next = i + 1 < tokens.size() ? tokens.get(i + 1) : null;
            if ("symbol".equals(token.kind())) {
                if (Set.of("{", "}", "@", "`", "\\").contains(token.text())) {
                    return Optional.of("blocks, closures and "
                            + "annotations are not allowed in a script "
                            + "task; use simple assignments or a "
                            + "service task");
                }
                if ((".".equals(token.text())
                        || "?.".equals(token.text())) && next != null
                        && "ident".equals(next.kind())
                        && FORBIDDEN_PROPERTIES.contains(next.text())) {
                    return Optional.of("accessing '" + next.text()
                            + "' is not allowed in a script task");
                }
                continue;
            }
            if ("string".equals(token.kind()) && prev != null
                    && "[".equals(prev.text())
                    && FORBIDDEN_PROPERTIES.contains(token.text())) {
                return Optional.of("accessing '" + token.text()
                        + "' is not allowed in a script task");
            }
            if (!"ident".equals(token.kind())) {
                continue;
            }
            String name = token.text();
            boolean property = prev != null
                    && (".".equals(prev.text())
                            || "?.".equals(prev.text()));
            if (KEYWORDS.contains(name)) {
                return Optional.of("'" + name + "' is not allowed in "
                        + "a script task; use simple assignments or a "
                        + "service task");
            }
            if (!property && Character.isUpperCase(name.charAt(0))
                    && !"Math".equals(name)) {
                return Optional.of("using Java class '" + name
                        + "' is not allowed in a script task; use "
                        + "process variables or a service task");
            }
            if ("execution".equals(name) && !property) {
                boolean ok = next != null && ".".equals(next.text())
                        && i + 2 < tokens.size()
                        && EXECUTION_METHODS.contains(
                                tokens.get(i + 2).text());
                if (!ok) {
                    return Optional.of("only execution.setVariable / "
                            + "getVariable may be used in a script task");
                }
            }
            // Method call: ident '(' — only the execution variable
            // API and Math.* survive.
            if (next != null && "(".equals(next.text())) {
                boolean executionCall = property && i >= 2
                        && "execution".equals(tokens.get(i - 2).text())
                        && EXECUTION_METHODS.contains(name);
                boolean mathCall = property && i >= 2
                        && "Math".equals(tokens.get(i - 2).text());
                if (!executionCall && !mathCall) {
                    return Optional.of("calling '" + name + "(...)' "
                            + "is not allowed in a script task; use "
                            + "assignments, execution.setVariable or "
                            + "a service task");
                }
            }
            // Assignment to a property (a.b = ...) mutates objects
            // the script does not own.
            if (property && next != null
                    && Set.of("=", "+=", "-=", "*=", "/=")
                            .contains(next.text())) {
                return Optional.of("assigning to a property is not "
                        + "allowed in a script task; use "
                        + "execution.setVariable");
            }
        }
        return Optional.empty();
    }

    private static List<Token> tokenize(String script) {
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        while (i < script.length()) {
            char c = script.charAt(i);
            if (Character.isWhitespace(c) || c == ';') {
                i++;
                continue;
            }
            if (c == '/' && i + 1 < script.length()
                    && script.charAt(i + 1) == '/') {
                while (i < script.length() && script.charAt(i) != '\n') {
                    i++;
                }
                continue;
            }
            if (c == '/' && i + 1 < script.length()
                    && script.charAt(i + 1) == '*') {
                int end = script.indexOf("*/", i + 2);
                if (end < 0) {
                    throw new IllegalArgumentException(
                            "the script has an unclosed comment");
                }
                i = end + 2;
                continue;
            }
            if (c == '\'' || c == '"') {
                int end = i + 1;
                while (end < script.length()
                        && script.charAt(end) != c) {
                    if (script.charAt(end) == '\\') {
                        end++;
                    }
                    end++;
                }
                if (end >= script.length()) {
                    throw new IllegalArgumentException(
                            "the script has an unclosed string");
                }
                String body = script.substring(i + 1, end);
                if (c == '"' && body.contains("${")) {
                    throw new IllegalArgumentException(
                            "string interpolation ${...} is not "
                                    + "allowed in a script task");
                }
                tokens.add(new Token("string", body));
                i = end + 1;
                continue;
            }
            if (Character.isDigit(c)) {
                int end = i;
                while (end < script.length()
                        && (Character.isDigit(script.charAt(end))
                                || script.charAt(end) == '.')) {
                    end++;
                }
                tokens.add(new Token("number", script.substring(i, end)));
                i = end;
                continue;
            }
            if (Character.isLetter(c) || c == '_' || c == '$') {
                int end = i;
                while (end < script.length()
                        && (Character.isLetterOrDigit(script.charAt(end))
                                || script.charAt(end) == '_'
                                || script.charAt(end) == '$')) {
                    end++;
                }
                tokens.add(new Token("ident", script.substring(i, end)));
                i = end;
                continue;
            }
            String two = i + 1 < script.length()
                    ? script.substring(i, i + 2) : "";
            if (Set.of("+=", "-=", "*=", "/=", "==", "!=", "<=", ">=",
                    "&&", "||", "?.", "->", "::", "..", "++", "--")
                    .contains(two)) {
                if (Set.of("->", "::", "..", "++", "--").contains(two)) {
                    throw new IllegalArgumentException(
                            "closures, ranges and increment operators "
                                    + "are not allowed in a script task");
                }
                tokens.add(new Token("symbol", two));
                i += 2;
                continue;
            }
            tokens.add(new Token("symbol", String.valueOf(c)));
            i++;
        }
        return tokens;
    }
}
