package com.example.spike.engineshared.api;

import java.util.Optional;
import java.util.Set;

/**
 * Step 7c2: publicised to engineshared.api because design simulation
 * is a measured cross-module user; step 7d moves this utility to
 * engineshared.api unchanged, consumer allowlist {modeling,
 * design}.
 *
 * <p>Syntax check for the EL/JUEL expressions used in sentry if-parts and
 * completion conditions ({@code ${approved && amount > 100}}). The
 * engine only parses these when a case starts, so without this check a
 * malformed condition passes validate and deploy and then fails the
 * first case start with a raw parser error (validate ⇔ deployable
 * invariant). This is a grammar check only: it never evaluates, and
 * unknown variables/beans are not its concern.
 *
 * <p>Grammar: ternary, {@code or}/{@code ||}, {@code and}/{@code &&},
 * equality, relational (symbolic and word forms), additive,
 * multiplicative ({@code * / div % mod}), unary ({@code ! not - empty}),
 * postfix property/index/method access, literals (string, number,
 * {@code true/false/null}), identifiers (incl. {@code cmmn:...} style
 * namespaced roots) and parentheses.
 */
public final class ExpressionSyntaxChecker {

    private static final Set<String> WORD_OPERATORS = Set.of(
            "and", "or", "not", "empty", "div", "mod",
            "eq", "ne", "lt", "gt", "le", "ge", "instanceof");
    private static final Set<String> LITERALS = Set.of(
            "true", "false", "null");
    // Dotted path segments must each be identifiers: "a..b" and
    // "a." are not bare variables the engine can resolve.
    private static final java.util.regex.Pattern BARE_VARIABLE =
            java.util.regex.Pattern.compile("[A-Za-z_]\\w*(\\.[A-Za-z_]\\w*)*");

    private ExpressionSyntaxChecker() {
    }

    /**
     * Empty when {@code inner} (the text inside {@code ${...}}) is a
     * syntactically valid expression; otherwise a short plain-language
     * reason naming the position.
     */
    public static Optional<String> problem(String inner) {
        if (inner == null || inner.isBlank()) {
            return Optional.of("the expression is empty");
        }
        Parser parser = new Parser(inner);
        try {
            parser.parseExpression();
            parser.skipWhitespace();
            if (!parser.atEnd()) {
                throw parser.fail("unexpected '" + parser.peek() + "'");
            }
            return Optional.empty();
        } catch (SyntaxFailure failure) {
            return Optional.of(failure.getMessage());
        }
    }

    /**
     * Empty when a whole condition field is usable: exactly one
     * {@code ${...}}/{@code #{...}} wrapper spanning the full text, or
     * a bare variable name. Text outside the wrapper
     * ({@code ${approved} xyz}) is an error — the engine would not
     * evaluate it as the modeller wrote it. The closing brace scan is
     * quote-aware, so a string literal containing {@code }} (e.g.
     * {@code ${status == '}'}}) does not end the expression early.
     */
    public static Optional<String> conditionProblem(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        String trimmed = text.trim();
        if (BARE_VARIABLE.matcher(trimmed).matches()) {
            return Optional.empty();
        }
        int close = wrapperClose(trimmed);
        if (close < 0) {
            return Optional.of(
                    "the condition is not a closed ${...} expression");
        }
        if (close != trimmed.length() - 1) {
            return Optional.of("unexpected text after the closing '}'"
                    + " of the expression");
        }
        return problem(trimmed.substring(2, close));
    }

    /** True when the shape is a bare variable or one closed wrapper. */
    public static boolean hasConditionShape(String text) {
        if (text == null || text.isBlank()) {
            return true;
        }
        String trimmed = text.trim();
        return BARE_VARIABLE.matcher(trimmed).matches()
                || wrapperClose(trimmed) == trimmed.length() - 1;
    }

    /**
     * Index of the {@code }} closing a leading {@code ${}/{@code #{}
     * wrapper, or -1 when there is no such wrapper. Braces inside
     * string literals do not count.
     */
    private static int wrapperClose(String text) {
        if (text.length() < 3
                || (text.charAt(0) != '$' && text.charAt(0) != '#')
                || text.charAt(1) != '{') {
            return -1;
        }
        int depth = 1;
        char quote = '\0';
        for (int i = 2; i < text.length(); i++) {
            char c = text.charAt(i);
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

    private static final class SyntaxFailure extends RuntimeException {
        SyntaxFailure(String message) {
            super(message);
        }
    }

    private static final class Parser {
        private final String text;
        private int pos;

        Parser(String text) {
            this.text = text;
        }

        boolean atEnd() {
            return pos >= text.length();
        }

        char peek() {
            return atEnd() ? '\0' : text.charAt(pos);
        }

        void skipWhitespace() {
            while (!atEnd() && Character.isWhitespace(text.charAt(pos))) {
                pos++;
            }
        }

        SyntaxFailure fail(String detail) {
            return new SyntaxFailure(detail + " at position " + (pos + 1));
        }

        /** expression := orExpr ('?' expression ':' expression)? */
        void parseExpression() {
            parseOr();
            skipWhitespace();
            if (peek() == '?') {
                pos++;
                parseExpression();
                skipWhitespace();
                if (peek() != ':') {
                    throw fail("expected ':' in conditional expression");
                }
                pos++;
                parseExpression();
            }
        }

        private void parseOr() {
            parseAnd();
            while (matchSymbol("||") || matchWord("or")) {
                parseAnd();
            }
        }

        private void parseAnd() {
            parseEquality();
            while (matchSymbol("&&") || matchWord("and")) {
                parseEquality();
            }
        }

        private void parseEquality() {
            parseRelational();
            while (matchSymbol("==") || matchSymbol("!=")
                    || matchWord("eq") || matchWord("ne")) {
                parseRelational();
            }
        }

        private void parseRelational() {
            parseAdditive();
            while (matchSymbol("<=") || matchSymbol(">=")
                    || matchSymbol("<") || matchSymbol(">")
                    || matchWord("lt") || matchWord("gt")
                    || matchWord("le") || matchWord("ge")
                    || matchWord("instanceof")) {
                parseAdditive();
            }
        }

        private void parseAdditive() {
            parseMultiplicative();
            while (true) {
                skipWhitespace();
                if (peek() == '+' || peek() == '-') {
                    pos++;
                    parseMultiplicative();
                } else {
                    return;
                }
            }
        }

        private void parseMultiplicative() {
            parseUnary();
            while (true) {
                skipWhitespace();
                if (peek() == '*' || peek() == '/' || peek() == '%') {
                    pos++;
                    parseUnary();
                } else if (matchWord("div") || matchWord("mod")) {
                    parseUnary();
                } else {
                    return;
                }
            }
        }

        private void parseUnary() {
            parseUnary(false);
        }

        private void parseUnary(boolean negated) {
            skipWhitespace();
            if (peek() == '!') {
                // The engine expression parser rejects a repeated
                // negation (${!!!invalid} fails at deploy), so validate
                // must reject it too instead of calling it valid
                // (validate \u21d4 deployable).
                if (negated) {
                    throw fail("repeated '!' negation is not a valid"
                            + " expression; use a single '!'");
                }
                pos++;
                parseUnary(true);
                return;
            }
            if (peek() == '-' || peek() == '+') {
                pos++;
                parseUnary(negated);
                return;
            }
            if (matchWord("not")) {
                if (negated) {
                    throw fail("repeated negation is not a valid"
                            + " expression; use a single 'not'");
                }
                parseUnary(true);
                return;
            }
            if (matchWord("empty")) {
                parseUnary(negated);
                return;
            }
            parsePostfix();
        }

        private void parsePostfix() {
            parsePrimary();
            while (true) {
                skipWhitespace();
                if (peek() == '.') {
                    pos++;
                    skipWhitespace();
                    parseIdentifier("a property name after '.'");
                    skipWhitespace();
                    if (peek() == '(') {
                        parseArguments();
                    }
                } else if (peek() == '[') {
                    pos++;
                    parseExpression();
                    skipWhitespace();
                    if (peek() != ']') {
                        throw fail("expected ']'");
                    }
                    pos++;
                } else {
                    return;
                }
            }
        }

        private void parseArguments() {
            pos++; // '('
            skipWhitespace();
            if (peek() == ')') {
                pos++;
                return;
            }
            parseExpression();
            while (true) {
                skipWhitespace();
                if (peek() == ',') {
                    pos++;
                    parseExpression();
                } else if (peek() == ')') {
                    pos++;
                    return;
                } else {
                    throw fail("expected ',' or ')' in method call");
                }
            }
        }

        private void parsePrimary() {
            skipWhitespace();
            if (atEnd()) {
                throw fail("the expression ends unexpectedly; "
                        + "an operand is missing");
            }
            char c = peek();
            if (c == '(') {
                pos++;
                parseExpression();
                skipWhitespace();
                if (peek() != ')') {
                    throw fail("expected ')'");
                }
                pos++;
                return;
            }
            if (c == '\'' || c == '"') {
                parseString(c);
                return;
            }
            if (Character.isDigit(c)) {
                parseNumber();
                return;
            }
            if (Character.isLetter(c) || c == '_' || c == '$') {
                String word = parseIdentifier("a variable name");
                if (WORD_OPERATORS.contains(word)) {
                    throw fail("operator '" + word
                            + "' has no left-hand operand");
                }
                // Namespaced function such as
                // cmmn:isStageCompletable(): the ':' must touch the
                // prefix and a call must follow, otherwise the ':' is
                // the ternary separator (a ? b : c) and belongs to
                // parseExpression.
                if (peek() == ':' && !LITERALS.contains(word)
                        && namespacedCallAhead()) {
                    pos++;
                    parseIdentifier("a name after ':'");
                    skipWhitespace();
                    parseArguments();
                } else {
                    skipWhitespace();
                    if (peek() == '(' && !LITERALS.contains(word)) {
                        parseArguments();
                    }
                }
                return;
            }
            throw fail("unexpected '" + c + "'");
        }

        /** At a ':' — true for {@code :name(} (namespaced call). */
        private boolean namespacedCallAhead() {
            int i = pos + 1;
            if (i >= text.length()
                    || !(Character.isLetter(text.charAt(i))
                            || text.charAt(i) == '_'
                            || text.charAt(i) == '$')) {
                return false;
            }
            while (i < text.length()
                    && (Character.isLetterOrDigit(text.charAt(i))
                            || text.charAt(i) == '_'
                            || text.charAt(i) == '$')) {
                i++;
            }
            while (i < text.length()
                    && Character.isWhitespace(text.charAt(i))) {
                i++;
            }
            return i < text.length() && text.charAt(i) == '(';
        }

        private String parseIdentifier(String what) {
            skipWhitespace();
            int start = pos;
            if (atEnd() || !(Character.isLetter(peek())
                    || peek() == '_' || peek() == '$')) {
                throw fail("expected " + what);
            }
            pos++;
            while (!atEnd() && (Character.isLetterOrDigit(peek())
                    || peek() == '_' || peek() == '$')) {
                pos++;
            }
            return text.substring(start, pos);
        }

        private void parseString(char quote) {
            pos++;
            while (!atEnd()) {
                char c = text.charAt(pos++);
                if (c == '\\') {
                    pos++;
                } else if (c == quote) {
                    return;
                }
            }
            throw fail("unterminated string literal");
        }

        private void parseNumber() {
            while (!atEnd() && Character.isDigit(peek())) {
                pos++;
            }
            if (peek() == '.' && pos + 1 < text.length()
                    && Character.isDigit(text.charAt(pos + 1))) {
                pos++;
                while (!atEnd() && Character.isDigit(peek())) {
                    pos++;
                }
            }
            if (peek() == 'e' || peek() == 'E') {
                int saved = pos;
                pos++;
                if (peek() == '+' || peek() == '-') {
                    pos++;
                }
                if (!atEnd() && Character.isDigit(peek())) {
                    while (!atEnd() && Character.isDigit(peek())) {
                        pos++;
                    }
                } else {
                    pos = saved;
                }
            }
        }

        private boolean matchSymbol(String symbol) {
            skipWhitespace();
            if (text.startsWith(symbol, pos)) {
                // A single '&' or '|' is not a valid operator; the
                // two-character form is required, and '>>>' must not
                // parse as nested relational operators without operands
                // (the operand check in parsePrimary catches that).
                pos += symbol.length();
                return true;
            }
            return false;
        }

        private boolean matchWord(String word) {
            skipWhitespace();
            if (!text.startsWith(word, pos)) {
                return false;
            }
            int after = pos + word.length();
            if (after < text.length()
                    && (Character.isLetterOrDigit(text.charAt(after))
                            || text.charAt(after) == '_')) {
                return false;
            }
            pos = after;
            return true;
        }
    }
}
