package com.example.spike.engineshared.api;

import org.flowable.common.engine.api.variable.VariableContainer;

/**
 * Driven port (step 7c outbound inversion, DL7-11): the
 * decision-DMN ensurer resolves an sr:reference expression key
 * against the start variables without depending on the
 * platform notification module, which keeps owning the
 * sr:reference runtime vocabulary. Only the owning module
 * (modeling) and the adapter module (notification) may
 * reference this port; ArchitectureRatchetTest enforces the
 * allowlist. Home is {@code engineshared.api}; step 7d
 * moves this port to {@code engineshared.api} unchanged.
 *
 * <p>Semantics are the wrapped resolver's verbatim: a plain
 * key is returned as-is; an expression key is evaluated
 * against {@code scope} through the engine expression manager
 * and trimmed; an unevaluable, blank or non-text result throws
 * {@link IllegalStateException} naming the reference — the
 * ensurer's existing guard turns that into "not resolvable
 * yet, ensure nothing" and never guesses a seed service.
 */
public interface SrReferenceResolverPort {

    String resolve(String key, VariableContainer scope,
                   String referenceName);
}
