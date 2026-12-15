package com.example.spike.serviceregistry.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.serviceregistry.domain.ErrorCodes;
import com.example.spike.serviceregistry.domain.ServiceRegistryException;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.SimpleEvaluationContext;
import org.springframework.stereotype.Component;

/**
 * Evaluates an input mapping expression against process/case variables.
 * Supports bare or wrapped forms: customer.id, ${customer.id}, {{customer.id}},
 * concatenation and arithmetic, e.g. customer.firstName + ' ' + customer.lastName.
 * Runs in a read-only SpEL sandbox with no bean/type access.
 */
@Component
public class InputExpressionEvaluator {

    private static final List<String> KEYWORDS = List.of("true", "false", "null", "and", "or", "not");
    private static final Pattern IDENTIFIER = Pattern.compile("(?<![\\w.'#])([A-Za-z_][A-Za-z0-9_]*)");
    private static final Pattern TOKEN = Pattern.compile(
            "'[^']*'|(?<![\\w.#])([A-Za-z_][A-Za-z0-9_]*)((?:\\.[A-Za-z_][A-Za-z0-9_]*)+)?");

    public Object evaluate(String expression, Function<String, Object> variableReader) {
        String expr = unwrap(expression.trim());
        Map<String, Object> variables = collectVariables(expr, variableReader);
        String spel = toSpel(expr);
        try {
            var context = SimpleEvaluationContext.forReadOnlyDataBinding().withRootObject(variables).build();
            variables.forEach(context::setVariable);
            return new SpelExpressionParser().parseExpression(spel).getValue(context);
        } catch (Exception e) {
            throw new ServiceRegistryException(ErrorCodes.INPUT_EXPRESSION_INVALID, 400,
                    "Cannot evaluate input expression " + expression + ": " + e.getMessage());
        }
    }

    private String unwrap(String expr) {
        if (expr.startsWith("${") && expr.endsWith("}")) {
            return expr.substring(2, expr.length() - 1).trim();
        }
        if (expr.startsWith("{{") && expr.endsWith("}}")) {
            return expr.substring(2, expr.length() - 2).trim();
        }
        return expr;
    }

    private Map<String, Object> collectVariables(String expr, Function<String, Object> variableReader) {
        Map<String, Object> variables = new LinkedHashMap<>();
        Matcher identifiers = IDENTIFIER.matcher(expr.replaceAll("'[^']*'", "''"));
        while (identifiers.find()) {
            String name = identifiers.group(1);
            if (!KEYWORDS.contains(name)) {
                variables.putIfAbsent(name, variableReader.apply(name));
            }
        }
        return variables;
    }

    /** customer.id -> #customer['id']; bare amount -> #amount (outside string literals). */
    private String toSpel(String expr) {
        StringBuilder spel = new StringBuilder();
        Matcher tokens = TOKEN.matcher(expr);
        while (tokens.find()) {
            String replacement;
            if (tokens.group(1) == null || KEYWORDS.contains(tokens.group(1))) {
                replacement = tokens.group();
            } else {
                replacement = "#" + tokens.group(1);
                if (tokens.group(2) != null) {
                    for (String segment : tokens.group(2).substring(1).split("\\.")) {
                        replacement += "['" + segment + "']";
                    }
                }
            }
            tokens.appendReplacement(spel, Matcher.quoteReplacement(replacement));
        }
        tokens.appendTail(spel);
        return spel.toString();
    }
}
