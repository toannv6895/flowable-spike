package com.example.spike.identity.directory.scim;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * SCIM filter parser/evaluator (RFC 7644 §3.4.2.2): comparison ops
 * eq/ne/co/sw/ew/gt/lt/ge/le/pr, logical and/or/not with parentheses,
 * and complex-attribute value filters ({@code emails[type eq "work"
 * and value co "@corp"]}, {@code members[value eq "x"]}). Attribute
 * values come from a resolver returning every value of an attribute
 * (multi-valued aware); a comparison matches when any value matches,
 * {@code ne} when no value equals.
 */
public final class ScimFilter {
    private ScimFilter() {}

    public interface Node {
        boolean test(Function<String, List<String>> attributes);
    }

    private record Or(List<Node> parts) implements Node {
        public boolean test(Function<String, List<String>> attrs) {
            return parts.stream().anyMatch(p -> p.test(attrs));
        }
    }

    private record And(List<Node> parts) implements Node {
        public boolean test(Function<String, List<String>> attrs) {
            return parts.stream().allMatch(p -> p.test(attrs));
        }
    }

    private record Not(Node inner) implements Node {
        public boolean test(Function<String, List<String>> attrs) {
            return !inner.test(attrs);
        }
    }

    private record Comparison(String attribute, String op, String expected)
            implements Node {
        public boolean test(Function<String, List<String>> attrs) {
            List<String> values = attrs.apply(attribute);
            if (values == null) {
                values = List.of();
            }
            return switch (op) {
                case "pr" -> values.stream().anyMatch(v -> v != null && !v.isBlank());
                case "eq" -> values.stream().anyMatch(v -> equalsValue(v, expected));
                case "ne" -> values.stream().noneMatch(v -> equalsValue(v, expected));
                case "co" -> values.stream().anyMatch(v -> v != null && expected != null
                        && v.toLowerCase().contains(expected.toLowerCase()));
                case "sw" -> values.stream().anyMatch(v -> v != null && expected != null
                        && v.toLowerCase().startsWith(expected.toLowerCase()));
                case "ew" -> values.stream().anyMatch(v -> v != null && expected != null
                        && v.toLowerCase().endsWith(expected.toLowerCase()));
                case "gt" -> values.stream().anyMatch(v -> compare(v, expected) > 0);
                case "lt" -> values.stream().anyMatch(v -> compare(v, expected) < 0);
                case "ge" -> values.stream().anyMatch(v -> compare(v, expected) >= 0);
                case "le" -> values.stream().anyMatch(v -> compare(v, expected) <= 0);
                default -> false;
            };
        }

        private boolean equalsValue(String actual, String expected) {
            return actual != null && expected != null
                    && actual.equalsIgnoreCase(expected);
        }

        private int compare(String actual, String expected) {
            if (actual == null || expected == null) {
                return -1;
            }
            try {
                return Double.compare(Double.parseDouble(actual),
                        Double.parseDouble(expected));
            } catch (NumberFormatException e) {
                return actual.compareToIgnoreCase(expected);
            }
        }
    }

    /** Complex attribute: emails[...] optionally followed by .sub pr/eq... */
    private record ValueFilter(String attribute, Node inner, String subPath,
                               String op, String expected) implements Node {
        public boolean test(Function<String, List<String>> attrs) {
            // Resolver exposes complex entries as attribute.sub values;
            // inner filter attributes are relative to the complex attr.
            Function<String, List<String>> relative = sub -> {
                List<String> direct = attrs.apply(attribute + "." + sub);
                return direct == null || direct.isEmpty()
                        ? attrs.apply(sub) : direct;
            };
            if (!inner.test(relative)) {
                return false;
            }
            if (op == null) {
                return true;
            }
            String target = subPath == null ? attribute
                    : attribute + "." + subPath;
            return new Comparison(target, op, expected).test(attrs);
        }
    }

    public static Node parse(String filter) {
        Parser parser = new Parser(tokenize(filter));
        Node node = parser.parseOr();
        if (parser.hasNext()) {
            throw new ScimService.ScimException(400, "invalidFilter",
                    "Unsupported filter: " + filter);
        }
        return node;
    }

    // ------------------------------------------------------------ tokenizer

    private enum Kind { WORD, STRING, LPAREN, RPAREN, LBRACKET, RBRACKET }
    private record Token(Kind kind, String text) {}

    private static List<Token> tokenize(String filter) {
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        while (i < filter.length()) {
            char c = filter.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '(') {
                tokens.add(new Token(Kind.LPAREN, "(")); i++;
            } else if (c == ')') {
                tokens.add(new Token(Kind.RPAREN, ")")); i++;
            } else if (c == '[') {
                tokens.add(new Token(Kind.LBRACKET, "[")); i++;
            } else if (c == ']') {
                tokens.add(new Token(Kind.RBRACKET, "]")); i++;
            } else if (c == '"') {
                StringBuilder value = new StringBuilder();
                i++;
                while (i < filter.length() && filter.charAt(i) != '"') {
                    if (filter.charAt(i) == '\\' && i + 1 < filter.length()) {
                        i++;
                    }
                    value.append(filter.charAt(i));
                    i++;
                }
                i++; // closing quote
                tokens.add(new Token(Kind.STRING, value.toString()));
            } else {
                int start = i;
                while (i < filter.length()
                        && !Character.isWhitespace(filter.charAt(i))
                        && "()[]\"".indexOf(filter.charAt(i)) < 0) {
                    i++;
                }
                tokens.add(new Token(Kind.WORD, filter.substring(start, i)));
            }
        }
        return tokens;
    }

    private static final class Parser {
        private final List<Token> tokens;
        private int pos;

        Parser(List<Token> tokens) { this.tokens = tokens; }

        boolean hasNext() { return pos < tokens.size(); }

        private Token peek() { return hasNext() ? tokens.get(pos) : null; }

        private Token next() { return tokens.get(pos++); }

        private boolean peekWord(String word) {
            Token token = peek();
            return token != null && token.kind() == Kind.WORD
                    && token.text().equalsIgnoreCase(word);
        }

        Node parseOr() {
            List<Node> parts = new ArrayList<>();
            parts.add(parseAnd());
            while (peekWord("or")) {
                next();
                parts.add(parseAnd());
            }
            return parts.size() == 1 ? parts.get(0) : new Or(parts);
        }

        Node parseAnd() {
            List<Node> parts = new ArrayList<>();
            parts.add(parseUnary());
            while (peekWord("and")) {
                next();
                parts.add(parseUnary());
            }
            return parts.size() == 1 ? parts.get(0) : new And(parts);
        }

        Node parseUnary() {
            if (peekWord("not")) {
                next();
                expect(Kind.LPAREN);
                Node inner = parseOr();
                expect(Kind.RPAREN);
                return new Not(inner);
            }
            if (peek() != null && peek().kind() == Kind.LPAREN) {
                next();
                Node inner = parseOr();
                expect(Kind.RPAREN);
                return inner;
            }
            return parseComparison();
        }

        Node parseComparison() {
            Token attribute = next();
            if (attribute.kind() != Kind.WORD) {
                throw invalid();
            }
            String attr = attribute.text().toLowerCase();
            if (peek() != null && peek().kind() == Kind.LBRACKET) {
                next();
                Node inner = parseOr();
                expect(Kind.RBRACKET);
                String subPath = null;
                String op = null;
                String expected = null;
                if (peek() != null && peek().kind() == Kind.WORD
                        && peek().text().startsWith(".")) {
                    subPath = next().text().substring(1).toLowerCase();
                }
                if (peek() != null && peek().kind() == Kind.WORD
                        && isOp(peek().text())) {
                    op = next().text().toLowerCase();
                    if (!"pr".equals(op)) {
                        expected = value();
                    }
                }
                return new ValueFilter(attr, inner, subPath, op, expected);
            }
            Token opToken = next();
            if (opToken.kind() != Kind.WORD || !isOp(opToken.text())) {
                throw invalid();
            }
            String op = opToken.text().toLowerCase();
            String expected = "pr".equals(op) ? null : value();
            return new Comparison(attr, op, expected);
        }

        private String value() {
            Token token = next();
            if (token.kind() == Kind.STRING || token.kind() == Kind.WORD) {
                return token.text();
            }
            throw invalid();
        }

        private void expect(Kind kind) {
            if (!hasNext() || next().kind() != kind) {
                throw invalid();
            }
        }

        private boolean isOp(String word) {
            return List.of("eq", "ne", "co", "sw", "ew", "gt", "lt", "ge",
                    "le", "pr").contains(word.toLowerCase());
        }

        private ScimService.ScimException invalid() {
            return new ScimService.ScimException(400, "invalidFilter",
                    "Unsupported filter syntax");
        }
    }
}
