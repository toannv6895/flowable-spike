package com.example.spike.engineshared.api;

import org.flowable.common.engine.api.variable.VariableContainer;

/**
 * Driven port (step 7c outbound inversion, DL7-11): the
 * decision-DMN ensurer resolves an sr:reference expression key
 * against the start variables without depending on the
 * platform notification module. Step 8a (cluster A) completes
 * the move: the sr:reference vocabulary ({@code SrReference} /
 * {@code SrReferenceKeys}) lives in this package and
 * {@code engineshared.application.EngineSrReferenceKeyResolver}
 * implements this port directly, so decisionservice and
 * notification inject the port instead of the old notification
 * resolver class. Consumers are allowlisted in
 * ArchitectureRatchetTest (engineshared, dmn, decisionservice,
 * notification).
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
