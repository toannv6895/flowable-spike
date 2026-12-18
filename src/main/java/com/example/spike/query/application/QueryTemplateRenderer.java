package com.example.spike.query.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.query.domain.QueryException;
import org.springframework.stereotype.Component;

/**
 * Whitelist mini-renderer for query {@code templateFilter} — NOT a
 * Freemarker engine and never evaluates template code. Supported
 * subset (the constructs the observed safe-query templates use):
 * {@code <#ftl ...>} header, {@code <#-- comment -->},
 * {@code <#if/elseif/else>} with conditions {@code param?has_content},
 * {@code param??}, {@code param == "lit"}, {@code param != "lit"},
 * {@code !}, {@code &&}, {@code ||}, parentheses; substitutions
 * {@code ${param}}, {@code ${param?json_string}}, {@code ?string},
 * {@code ?c} and {@code ${param!"default"}}. Anything else fails
 * 422 {@code QUERY_TEMPLATE_UNSUPPORTED} at deploy/execute time, so
 * a template can never reach arbitrary code or unescaped injection:
 * parameter values are only ever inserted as escaped text.
 */
@Component
public class QueryTemplateRenderer {

    private static final Pattern SUBSTITUTION = Pattern.compile(
            "^([A-Za-z_][A-Za-z0-9_]*)"
                    + "(?:!(\"[^\"]*\"|'[^']*'|true|false|-?[0-9.]+))?"
                    + "(?:\\?(json_string|string|c))?$");
    private static final Pattern IDENT =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    /** Parsed template; render with parameter values. */
    public static final class Template {
        private final List<Node> nodes;
        private final Set<String> usedParameters;

        private Template(List<Node> nodes, Set<String> usedParameters) {
            this.nodes = nodes;
            this.usedParameters = usedParameters;
        }

        public Set<String> usedParameters() {
            return usedParameters;
        }

        public String render(Map<String, Object> parameters) {
            StringBuilder out = new StringBuilder();
            Map<String, Object> values =
                    parameters == null ? Map.of() : parameters;
            for (Node node : nodes) {
                node.render(values, out);
            }
            return out.toString();
        }
    }

    private sealed interface Node {
        void render(Map<String, Object> values, StringBuilder out);
    }

    private record TextNode(String text) implements Node {
        public void render(Map<String, Object> values,
                           StringBuilder out) {
            out.append(text);
        }
    }

    private record SubstitutionNode(String parameter, String fallback,
                                    boolean jsonEscape) implements Node {
        public void render(Map<String, Object> values,
                           StringBuilder out) {
            Object value = values.get(parameter);
            String text = value == null || String.valueOf(value).isEmpty()
                    ? fallback : String.valueOf(value);
            if (text == null) {
                text = "";
            }
            out.append(jsonEscape ? escapeJson(text) : text);
        }
    }

    private record Branch(Condition condition, List<Node> body) {
    }

    private record IfNode(List<Branch> branches,
                          List<Node> elseBody) implements Node {
        public void render(Map<String, Object> values,
                           StringBuilder out) {
            for (Branch branch : branches) {
                if (branch.condition().test(values)) {
                    branch.body().forEach(
                            node -> node.render(values, out));
                    return;
                }
            }
            elseBody.forEach(node -> node.render(values, out));
        }
    }

    private interface Condition {
        boolean test(Map<String, Object> values);
    }

    /** Parses + validates a template; unsupported syntax is 422. */
    public Template parse(String templateFilter) {
        if (templateFilter == null || templateFilter.isBlank()) {
            throw QueryException.invalid(
                    "Field 'templateFilter' is required");
        }
        Parser parser = new Parser(templateFilter);
        List<Node> nodes = parser.parseNodes(Set.of());
        return new Template(nodes, parser.usedParameters);
    }

    private static String escapeJson(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    /** Recursive-descent parser over the template text. */
    private final class Parser {
        private final String text;
        private int pos;
        private final Set<String> usedParameters = new TreeSet<>();

        Parser(String text) {
            this.text = text;
        }

        /**
         * Parses nodes until EOF or one of the stop directives
         * (elseif/else//if), which is left for the caller to consume.
         */
        List<Node> parseNodes(Set<String> stopDirectives) {
            List<Node> nodes = new ArrayList<>();
            StringBuilder literal = new StringBuilder();
            while (pos < text.length()) {
                if (text.startsWith("<#--", pos)) {
                    int end = text.indexOf("-->", pos);
                    if (end < 0) {
                        throw unsupported("unterminated comment");
                    }
                    pos = end + 3;
                    continue;
                }
                if (text.startsWith("<#", pos)
                        || text.startsWith("</#", pos)) {
                    String directive = directiveName();
                    if (stopDirectives.contains(directive)) {
                        break;
                    }
                    flush(nodes, literal);
                    switch (directive) {
                        case "ftl" -> skipDirective();
                        case "if" -> nodes.add(parseIf());
                        default -> throw unsupported(
                                "directive <#" + directive + ">");
                    }
                    continue;
                }
                if (text.startsWith("${", pos)) {
                    flush(nodes, literal);
                    nodes.add(parseSubstitution());
                    continue;
                }
                literal.append(text.charAt(pos));
                pos++;
            }
            flush(nodes, literal);
            return nodes;
        }

        private void flush(List<Node> nodes, StringBuilder literal) {
            if (!literal.isEmpty()) {
                nodes.add(new TextNode(literal.toString()));
                literal.setLength(0);
            }
        }

        private String directiveName() {
            int start = text.startsWith("</#", pos) ? pos + 3 : pos + 2;
            Matcher matcher = IDENT.matcher(text.substring(start));
            if (!matcher.lookingAt()) {
                throw unsupported("malformed directive");
            }
            return (text.startsWith("</#", pos) ? "/" : "")
                    + matcher.group();
        }

        /** Consumes {@code <#name ...>} and returns the inner text. */
        private String consumeDirective(String expected) {
            String directive = directiveName();
            if (!directive.equals(expected)) {
                throw unsupported("expected <#" + expected + "> but found "
                        + directive);
            }
            int start = text.startsWith("</#", pos) ? pos + 3 : pos + 2;
            int end = text.indexOf('>', start);
            if (end < 0) {
                throw unsupported("unterminated directive <#" + expected);
            }
            String inner = text.substring(
                    start + expected.replace("/", "").length(), end)
                    .trim();
            pos = end + 1;
            return inner;
        }

        private void skipDirective() {
            consumeDirective("ftl");
        }

        private IfNode parseIf() {
            List<Branch> branches = new ArrayList<>();
            String conditionText = consumeDirective("if");
            branches.add(new Branch(parseCondition(conditionText),
                    parseNodes(Set.of("elseif", "else", "/if"))));
            List<Node> elseBody = List.of();
            while (true) {
                if (pos >= text.length()) {
                    throw unsupported("<#if> without </#if>");
                }
                String directive = directiveName();
                if (directive.equals("elseif")) {
                    String elseifText = consumeDirective("elseif");
                    branches.add(new Branch(
                            parseCondition(elseifText),
                            parseNodes(Set.of("elseif", "else", "/if"))));
                } else if (directive.equals("else")) {
                    consumeDirective("else");
                    elseBody = parseNodes(Set.of("/if"));
                    consumeDirective("/if");
                    break;
                } else if (directive.equals("/if")) {
                    consumeDirective("/if");
                    break;
                } else {
                    throw unsupported("directive " + directive
                            + " inside <#if>");
                }
            }
            return new IfNode(branches, elseBody);
        }

        private SubstitutionNode parseSubstitution() {
            int end = text.indexOf('}', pos);
            if (end < 0) {
                throw unsupported("unterminated ${...}");
            }
            String inner = text.substring(pos + 2, end).trim();
            pos = end + 1;
            Matcher matcher = SUBSTITUTION.matcher(inner);
            if (!matcher.matches()) {
                throw unsupported("substitution ${" + inner + "}");
            }
            String parameter = matcher.group(1);
            usedParameters.add(parameter);
            String fallback = unquote(matcher.group(2));
            boolean jsonEscape = "json_string".equals(matcher.group(3));
            return new SubstitutionNode(parameter, fallback, jsonEscape);
        }

        private String unquote(String literal) {
            if (literal == null) {
                return null;
            }
            if (literal.length() >= 2
                    && (literal.startsWith("\"")
                            || literal.startsWith("'"))) {
                return literal.substring(1, literal.length() - 1);
            }
            return literal;
        }

        private Condition parseCondition(String conditionText) {
            ConditionParser parser = new ConditionParser(conditionText);
            Condition condition = parser.parseOr();
            parser.requireEnd();
            return condition;
        }

        private QueryException unsupported(String what) {
            return QueryException.templateUnsupported(
                    "Unsupported templateFilter construct: " + what
                            + " (supported: <#if> with ?has_content / "
                            + "?? / == / !=, ${param?json_string})");
        }

        /** Condition grammar: or -> and -> unary -> atom. */
        private final class ConditionParser {
            private final String input;
            private int index;

            ConditionParser(String input) {
                this.input = input == null ? "" : input.trim();
            }

            Condition parseOr() {
                Condition left = parseAnd();
                while (consume("||")) {
                    Condition right = parseAnd();
                    Condition captured = left;
                    left = values -> captured.test(values)
                            || right.test(values);
                }
                return left;
            }

            Condition parseAnd() {
                Condition left = parseUnary();
                while (consume("&&")) {
                    Condition right = parseUnary();
                    Condition captured = left;
                    left = values -> captured.test(values)
                            && right.test(values);
                }
                return left;
            }

            Condition parseUnary() {
                if (consume("!")) {
                    Condition inner = parseUnary();
                    return values -> !inner.test(values);
                }
                if (consume("(")) {
                    Condition inner = parseOr();
                    if (!consume(")")) {
                        throw unsupported("condition '" + input + "'");
                    }
                    return inner;
                }
                return parseAtom();
            }

            Condition parseAtom() {
                skipSpaces();
                Matcher matcher = IDENT.matcher(input.substring(index));
                if (!matcher.lookingAt()) {
                    throw unsupported("condition '" + input + "'");
                }
                String parameter = matcher.group();
                index += parameter.length();
                usedParameters.add(parameter);
                if (consume("?has_content")) {
                    return values -> hasContent(values.get(parameter));
                }
                if (consume("??")) {
                    return values -> values.get(parameter) != null;
                }
                if (consume("==")) {
                    String literal = parseLiteral();
                    return values -> valuesEqual(values.get(parameter),
                            literal);
                }
                if (consume("!=")) {
                    String literal = parseLiteral();
                    return values -> !valuesEqual(values.get(parameter),
                            literal);
                }
                // Bare parameter: boolean truthiness.
                return values -> truthy(values.get(parameter));
            }

            private String parseLiteral() {
                skipSpaces();
                if (index >= input.length()) {
                    throw unsupported("condition '" + input + "'");
                }
                char quote = input.charAt(index);
                if (quote == '"' || quote == '\'') {
                    int end = input.indexOf(quote, index + 1);
                    if (end < 0) {
                        throw unsupported("condition '" + input + "'");
                    }
                    String literal = input.substring(index + 1, end);
                    index = end + 1;
                    return literal;
                }
                Matcher matcher = Pattern
                        .compile("true|false|-?[0-9]+(\\.[0-9]+)?")
                        .matcher(input.substring(index));
                if (!matcher.lookingAt()) {
                    throw unsupported("condition '" + input + "'");
                }
                index += matcher.group().length();
                return matcher.group();
            }

            boolean consume(String token) {
                skipSpaces();
                if (input.startsWith(token, index)) {
                    index += token.length();
                    return true;
                }
                return false;
            }

            void requireEnd() {
                skipSpaces();
                if (index < input.length()) {
                    throw unsupported("condition '" + input + "'");
                }
            }

            private void skipSpaces() {
                while (index < input.length()
                        && Character.isWhitespace(input.charAt(index))) {
                    index++;
                }
            }
        }
    }

    private static boolean hasContent(Object value) {
        return value != null && !String.valueOf(value).isBlank();
    }

    private static boolean truthy(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        return value != null
                && "true".equalsIgnoreCase(String.valueOf(value).trim());
    }

    private static boolean valuesEqual(Object value, String literal) {
        if (value == null) {
            return false;
        }
        String text = String.valueOf(value).trim();
        if (text.equals(literal)) {
            return true;
        }
        try {
            return Double.parseDouble(text)
                    == Double.parseDouble(literal);
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
