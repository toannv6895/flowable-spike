package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.SrReferenceResolverPort;
import org.flowable.common.engine.api.variable.VariableContainer;
import org.flowable.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.springframework.stereotype.Component;

/**
 * Resolves an sr:reference key at runtime: a plain key is used
 * as-is, a key carrying an expression ({@code ${...}} /
 * {@code #{...}}) is evaluated against the execution variables
 * through the engine ExpressionManager, like every other
 * Flowable expression field (own-decision, W2-BPMN-REV-IDREF14:
 * validate exempts expression keys from existence checks, so
 * the delegate must evaluate them instead of looking the literal
 * text up). An expression that cannot be evaluated (missing
 * variable, malformed syntax in a model deployed before
 * validate parsed it) or resolves to a blank/non-text value
 * fails with a clear message naming the reference and the
 * expression, never a generic engine failure
 * (W2-BPMN-REV-IDREF18); the start services surface that
 * message instead of their generic fallback.
 *
 * <p>Step 8a (cluster A): the former notification
 * SrReferenceKeyResolver moved here
 * as the direct implementation of {@link SrReferenceResolverPort}
 * (same signature and messages); the notification adapter
 * that only delegated to it is deleted, and
 * decisionservice/notification inject the port.
 */
@Component
public class EngineSrReferenceKeyResolver
        implements SrReferenceResolverPort {

    private final ProcessEngineConfigurationImpl engineConfiguration;

    public EngineSrReferenceKeyResolver(
            ProcessEngineConfigurationImpl engineConfiguration) {
        this.engineConfiguration = engineConfiguration;
    }

    @Override
    public String resolve(String key, VariableContainer scope,
                          String referenceName) {
        if (key == null || (!key.contains("${")
                && !key.contains("#{"))) {
            return key;
        }
        Object value;
        try {
            value = engineConfiguration.getExpressionManager()
                    .createExpression(key).getValue(scope);
        } catch (RuntimeException e) {
            throw new IllegalStateException(referenceName
                    + " expression '" + key
                    + "' could not be evaluated; check the "
                    + "variables it reads are set before the task "
                    + "runs", e);
        }
        if (value == null || (value instanceof String text
                && text.isBlank())) {
            throw new IllegalStateException(referenceName
                    + " expression '" + key
                    + "' resolved to no key; set the variable it "
                    + "reads before the task runs");
        }
        if (!(value instanceof String text)) {
            throw new IllegalStateException(referenceName
                    + " expression '" + key
                    + "' resolved to a non-text value; the variable "
                    + "it reads must hold the key as text");
        }
        return text.trim();
    }
}
