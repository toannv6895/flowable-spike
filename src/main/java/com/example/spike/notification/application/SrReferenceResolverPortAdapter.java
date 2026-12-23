package com.example.spike.notification.application;

import com.example.spike.engineshared.api.SrReferenceResolverPort;
import com.example.spike.notification.api.SrReferenceKeyResolver;
import org.flowable.common.engine.api.variable.VariableContainer;
import org.springframework.stereotype.Component;

/**
 * Adapter for modeling's {@link SrReferenceResolverPort}
 * (step 7c, cluster C, DL7-11): the notification file that
 * references the port. Pure delegation to
 * {@link SrReferenceKeyResolver} — plain key as-is, expression
 * evaluated against the supplied scope, unevaluable/blank/
 * non-text still throws {@link IllegalStateException} for the
 * ensurer's existing guard. No catch, no guessing.
 */
@Component
public class SrReferenceResolverPortAdapter
        implements SrReferenceResolverPort {

    private final SrReferenceKeyResolver keyResolver;

    public SrReferenceResolverPortAdapter(
            SrReferenceKeyResolver keyResolver) {
        this.keyResolver = keyResolver;
    }

    @Override
    public String resolve(String key, VariableContainer scope,
                          String referenceName) {
        return keyResolver.resolve(key, scope, referenceName);
    }
}
