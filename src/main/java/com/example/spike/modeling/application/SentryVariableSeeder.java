package com.example.spike.modeling.application;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/**
 * Seeds case variables referenced by sentry if-part conditions so the
 * engine can evaluate entry/exit criteria at case start instead of
 * failing with "unknown property" before any task had a chance to set
 * them. The seed value is inferred from how the variable is compared:
 * boolean comparisons and bare/negated use seed {@code false}, numeric
 * comparisons seed {@code 0}, string comparisons seed {@code ""}, and
 * anything else seeds {@code null}. Explicit start variables always win;
 * a form submission or task completion overwrites the seed later.
 */
public final class SentryVariableSeeder {

    private static final Pattern EXPRESSION = Pattern.compile(
            "\\$\\{([^}]*)}|#\\{([^}]*)}");
    private static final Pattern IDENTIFIER = Pattern.compile(
            "(?<![\\w.:])([A-Za-z_]\\w*)"
                    + "(?=\\s*(?:==|!=|>=|<=|>|<|&&|\\|\\||\\)|$))"
                    + "|(?<=!\\s?)([A-Za-z_]\\w*)"
                    + "|(?<=&&\\s?|\\|\\|\\s?|\\(\\s?)([A-Za-z_]\\w*)"
                    + "(?=\\s*(?:&&|\\|\\||\\)|$))");
    private static final Pattern DOTTED_ROOT = Pattern.compile(
            "(?<![\\w.:])([A-Za-z_]\\w*)\\.([A-Za-z_]\\w*)(?!\\w|\\s*\\()");
    private static final Pattern COMPARISON = Pattern.compile(
            "(?<![\\w.])([A-Za-z_]\\w*)\\s*(==|!=|>=|<=|>|<)\\s*"
                    + "('[^']*'|\"[^\"]*\"|true|false|-?\\d+(?:\\.\\d+)?)"
                    + "|('[^']*'|\"[^\"]*\"|true|false|-?\\d+(?:\\.\\d+)?)"
                    + "\\s*(==|!=|>=|<=|>|<)\\s*(?<![\\w.])([A-Za-z_]\\w*)");
    private static final Set<String> KEYWORDS = Set.of(
            "true", "false", "null", "empty", "not", "and", "or",
            "div", "mod", "eq", "ne", "lt", "gt", "le", "ge",
            "instanceof", "cmmn", "initiator");

    private SentryVariableSeeder() {
    }

    /**
     * Variables referenced by conditions in the editor content (sentry
     * conditions, lifecycle conditions, completion conditions) and in
     * the deployed XML if-parts, mapped to their inferred seed value.
     */
    public static Map<String, Object> seeds(JsonNode content, String xml) {
        Map<String, Object> seeds = new LinkedHashMap<>();
        if (content != null) {
            collectFromJson(content, seeds);
        }
        if (xml != null) {
            Matcher ifParts = Pattern.compile(
                    "<ifPart>.*?</ifPart>", Pattern.DOTALL).matcher(xml);
            while (ifParts.find()) {
                collectFromText(ifParts.group(), seeds);
            }
        }
        return seeds;
    }

    /** Adds seeds for variables not already present in {@code variables}. */
    public static void seedMissing(Map<String, Object> variables,
                                   JsonNode content, String xml) {
        seeds(content, xml).forEach(variables::putIfAbsent);
    }

    private static final Pattern BEAN_METHOD = Pattern.compile(
            "(?<![\\w.:])([A-Za-z_]\\w*)\\.([A-Za-z_]\\w*)\\s*\\(");
    /** Engine-provided expression roots, never user beans. */
    private static final Set<String> ENGINE_ROOTS = Set.of(
            "cmmn", "caseInstance", "caseExecution", "execution", "task");

    /**
     * Roots of method calls in sentry/completion conditions
     * ({@code ${bean.check()}}), mapped to the first method name. Such a
     * root resolves against engine beans, not case variables, so an
     * unregistered name only fails when the case starts; the validator
     * warns about it up front instead.
     */
    public static Map<String, String> beanMethodCalls(JsonNode content,
                                                      String xml) {
        Map<String, String> calls = new LinkedHashMap<>();
        Consumer<String> scan = text -> {
            Matcher expressions = EXPRESSION.matcher(text);
            while (expressions.find()) {
                String expression = expressions.group(1) != null
                        ? expressions.group(1) : expressions.group(2);
                Matcher methods = BEAN_METHOD.matcher(expression);
                while (methods.find()) {
                    String root = methods.group(1);
                    if (!KEYWORDS.contains(root)
                            && !ENGINE_ROOTS.contains(root)) {
                        calls.putIfAbsent(root, methods.group(2));
                    }
                }
            }
        };
        if (content != null) {
            collectConditionTexts(content, scan);
        }
        if (xml != null) {
            Matcher ifParts = Pattern.compile(
                    "<ifPart>.*?</ifPart>", Pattern.DOTALL).matcher(xml);
            while (ifParts.find()) {
                scan.accept(ifParts.group());
            }
        }
        return calls;
    }

    private static final Set<String> CONDITION_FIELDS = Set.of(
            "condition", "lifecycleCondition", "lifecycleEntryCondition",
            "lifecycleReturnCondition", "completionCondition");

    /**
     * Every condition text in the editor content and in the XML
     * if-parts, in encounter order, duplicates kept once. Used by the
     * validator's expression syntax check so content and XML are
     * checked with the same net the runtime seeds variables from.
     */
    public static java.util.List<String> conditionTexts(JsonNode content,
                                                        String xml) {
        java.util.LinkedHashSet<String> texts = new java.util.LinkedHashSet<>();
        if (content != null) {
            collectConditionTexts(content, text -> {
                if (!text.isBlank()) {
                    texts.add(text.trim());
                }
            });
        }
        if (xml != null) {
            Matcher ifParts = Pattern.compile(
                    "<ifPart>.*?</ifPart>", Pattern.DOTALL).matcher(xml);
            while (ifParts.find()) {
                Matcher conditions = Pattern.compile(
                        "<condition[^>]*>(.*?)</condition>",
                        Pattern.DOTALL).matcher(ifParts.group());
                while (conditions.find()) {
                    String text = conditions.group(1)
                            .replace("<![CDATA[", "").replace("]]>", "")
                            .replace("&lt;", "<").replace("&gt;", ">")
                            .replace("&quot;", "\"").replace("&apos;", "'")
                            .replace("&amp;", "&")
                            .trim();
                    if (!text.isBlank()) {
                        texts.add(text);
                    }
                }
            }
        }
        return new java.util.ArrayList<>(texts);
    }

    private static void collectConditionTexts(JsonNode node,
                                              Consumer<String> sink) {
        if (node.isObject()) {
            node.properties().forEach(entry -> {
                JsonNode value = entry.getValue();
                if (value.isTextual()
                        && CONDITION_FIELDS.contains(entry.getKey())) {
                    sink.accept(value.asString());
                } else {
                    collectConditionTexts(value, sink);
                }
            });
        } else if (node.isArray()) {
            node.forEach(child -> collectConditionTexts(child, sink));
        }
    }

    private static void collectFromJson(JsonNode node,
                                        Map<String, Object> seeds) {
        if (node.isObject()) {
            node.properties().forEach(entry -> {
                String field = entry.getKey();
                JsonNode value = entry.getValue();
                if (value.isTextual()
                        && CONDITION_FIELDS.contains(field)) {
                    collectFromText(value.asString(), seeds);
                } else {
                    collectFromJson(value, seeds);
                }
            });
        } else if (node.isArray()) {
            node.forEach(child -> collectFromJson(child, seeds));
        }
    }

    private static void collectFromText(String text,
                                        Map<String, Object> seeds) {
        Matcher expressions = EXPRESSION.matcher(text);
        boolean found = false;
        while (expressions.find()) {
            found = true;
            String expression = expressions.group(1) != null
                    ? expressions.group(1) : expressions.group(2);
            collectFromExpression(expression, seeds);
        }
        if (!found && text.trim().matches("[A-Za-z_]\\w*")) {
            putSeed(seeds, text.trim(), Boolean.FALSE);
        }
    }

    private static void collectFromExpression(String expression,
                                              Map<String, Object> seeds) {
        // Typed seeds from literal comparisons win over the generic
        // boolean seed for the same variable.
        Matcher comparisons = COMPARISON.matcher(expression);
        while (comparisons.find()) {
            String variable = comparisons.group(1) != null
                    ? comparisons.group(1) : comparisons.group(6);
            String literal = comparisons.group(3) != null
                    ? comparisons.group(3) : comparisons.group(4);
            if (variable != null && !KEYWORDS.contains(variable)) {
                seeds.put(variable, seedFor(literal));
            }
        }
        Matcher identifiers = IDENTIFIER.matcher(expression.trim());
        while (identifiers.find()) {
            for (int group = 1; group <= identifiers.groupCount(); group++) {
                String variable = identifiers.group(group);
                if (variable != null && !KEYWORDS.contains(variable)) {
                    putSeed(seeds, variable, Boolean.FALSE);
                }
            }
        }
        // Property access root (${order.total}): seed an empty map so
        // the property reads as null instead of unknown-property.
        // Method calls (${bean.check()}) are left to the engine beans.
        Matcher dotted = DOTTED_ROOT.matcher(expression);
        while (dotted.find()) {
            String root = dotted.group(1);
            if (!KEYWORDS.contains(root)) {
                putSeed(seeds, root, new LinkedHashMap<>());
            }
        }
        // Bare variable expression: ${approved}
        String bare = expression.trim();
        if (bare.matches("[A-Za-z_]\\w*") && !KEYWORDS.contains(bare)) {
            putSeed(seeds, bare, Boolean.FALSE);
        }
    }

    private static Object seedFor(String literal) {
        if (literal == null) {
            return Boolean.FALSE;
        }
        if (literal.equals("true") || literal.equals("false")) {
            return Boolean.FALSE;
        }
        if (literal.startsWith("'") || literal.startsWith("\"")) {
            return "";
        }
        if (literal.contains(".")) {
            return 0.0d;
        }
        return 0;
    }

    private static void putSeed(Map<String, Object> seeds, String variable,
                                Object value) {
        seeds.putIfAbsent(variable, value);
    }
}
