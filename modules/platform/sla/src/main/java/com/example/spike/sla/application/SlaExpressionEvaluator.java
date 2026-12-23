package com.example.spike.sla.application;

import java.util.HashMap;
import java.util.Map;

import com.example.spike.sla.domain.ErrorCodes;
import com.example.spike.sla.api.SlaException;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.SimpleEvaluationContext;
import org.springframework.expression.spel.support.DataBindingPropertyAccessor;
import org.springframework.expression.spel.support.MapAccessor;
import org.springframework.stereotype.Component;

/**
 * Evaluates SLA condition/value expressions. Accepts Flowable-style
 * ${...} wrappers; inside, scope variables, a `task` attribute map and
 * `authenticatedUserId` are visible as bare names, e.g.
 * ${task.assignee != null}, ${amount > 1000}.
 *
 * <p>Expressions are author-supplied, so evaluation runs in a
 * read-only {@link SimpleEvaluationContext} sandbox (P0-12, same
 * pattern as serviceregistry's InputExpressionEvaluator): no type
 * access {@code T(...)}, no bean references, no constructors, no
 * method invocation and no assignment — only data binding over the
 * context map (bare names and nested maps via {@link MapAccessor}).
 * A probe outside that surface fails with the same
 * {@code EXPRESSION_INVALID} 400 as any unevaluable expression.
 */
@Component
public class SlaExpressionEvaluator {

    private final ExpressionParser parser = new SpelExpressionParser();

    public boolean evaluateCondition(String expression, Map<String, Object> context) {
        if (expression == null || expression.isBlank()) {
            return true;
        }
        Object result = evaluate(expression, context);
        return result instanceof Boolean bool ? bool : result != null;
    }

    public Object evaluate(String expression, Map<String, Object> context) {
        if (expression == null || expression.isBlank()) {
            return null;
        }
        String body = unwrap(expression.trim());
        try {
            SimpleEvaluationContext evaluationContext =
                    SimpleEvaluationContext.forPropertyAccessors(
                                    new MapAccessor(),
                                    DataBindingPropertyAccessor
                                            .forReadOnlyAccess())
                            .withAssignmentDisabled()
                            .withRootObject(new HashMap<>(
                                    context == null ? Map.of() : context))
                            .build();
            return parser.parseExpression(body).getValue(evaluationContext);
        } catch (Exception e) {
            throw new SlaException(ErrorCodes.EXPRESSION_INVALID, 400,
                    "SLA expression cannot be evaluated: " + expression + " (" + e.getMessage() + ")");
        }
    }

    public double evaluateNumber(String expression, Map<String, Object> context) {
        Object result = evaluate(expression, context);
        if (result instanceof Number number) {
            return number.doubleValue();
        }
        if (result != null) {
            return Double.parseDouble(String.valueOf(result));
        }
        throw new SlaException(ErrorCodes.EXPRESSION_INVALID, 400,
                "SLA expression did not produce a number: " + expression);
    }

    /** Renders ${...} placeholders inside a template string (email subject/body). */
    public String renderTemplate(String template, Map<String, Object> context) {
        if (template == null) {
            return null;
        }
        StringBuilder result = new StringBuilder();
        int index = 0;
        while (index < template.length()) {
            int start = template.indexOf("${", index);
            if (start < 0) {
                result.append(template.substring(index));
                break;
            }
            int end = template.indexOf('}', start);
            if (end < 0) {
                result.append(template.substring(index));
                break;
            }
            result.append(template, index, start);
            Object value = evaluate(template.substring(start, end + 1), context);
            result.append(value == null ? "" : String.valueOf(value));
            index = end + 1;
        }
        return result.toString();
    }

    private String unwrap(String expression) {
        if (expression.startsWith("${") && expression.endsWith("}")) {
            return expression.substring(2, expression.length() - 1);
        }
        return expression;
    }
}
