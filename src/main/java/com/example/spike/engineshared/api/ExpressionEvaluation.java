package com.example.spike.engineshared.api;

import java.util.Map;

/**
 * Sandboxed engine-expression evaluation (step 7b inbound closure,
 * contract freeze; named admission exception DL7-2). Temporary home
 * is {@code engineshared.api} since the step 7d physical split. Consumers are design
 * (simulation) and notification (model condition) only.
 *
 * <p>Semantics are exactly the wrapped evaluator's: the small
 * recursive-descent grammar over the supplied variables, no method
 * invocation, no type access, no I/O, hard timeout and length/step
 * caps. Anything outside the grammar raises
 * {@link IllegalArgumentException} from {@code evaluate}/
 * {@code runScript}; {@code evaluateCondition} returns null for an
 * unsupported or blank condition instead of guessing.
 */
public interface ExpressionEvaluation {

    /** Evaluates one expression ({@code ${...}} wrapper optional). */
    Object evaluate(String expression, Map<String, Object> variables);

    /** Boolean view of {@link #evaluate}; null when unsupported. */
    Boolean evaluateCondition(String condition,
                              Map<String, Object> variables);

    /**
     * Runs a script of assignments against {@code variables}
     * (mutated). Returns the value of a trailing bare expression,
     * or null.
     */
    Object runScript(String script, Map<String, Object> variables);
}
