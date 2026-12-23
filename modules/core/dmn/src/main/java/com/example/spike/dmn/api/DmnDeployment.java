package com.example.spike.dmn.api;

import java.util.List;

/**
 * DMN deployment capability (step 7b inbound closure, contract
 * freeze). Home is {@code dmn.api}; step 7d moves this
 * contract to {@code dmn.api}. Cluster A (design) measured only
 * {@code deploy}; cluster C (decisionservice) added the frozen
 * {@code decisionIds}/{@code ensureDeployed}/
 * {@code deleteDeployments} its consumer calls.
 * {@code deployIfAbsent}/{@code deployIfAbsentTracked} stay off this
 * contract: no external consumer measured at 7b calls them (the
 * ensurer is modeling-internal until 7c/7d), so no consumer holds
 * that capability speculatively.
 *
 * <p>Semantics are exactly the runtime's, delegated verbatim:
 * tenant scoping (another tenant's DMN is a 404 and is never
 * deployed across tenants), deploy-if-absent idempotence of
 * {@code ensureDeployed} (an already-deployed model publishes no
 * new version and a newer draft is never promoted), best-effort
 * rollback in {@code deleteDeployments} (a rollback failure never
 * masks the original error), and exception shape unchanged.
 */
public interface DmnDeployment {

    record DeployResult(String deploymentId, String key, int version) {
    }

    DeployResult deploy(String tenantId, String key);

    /** Decision ids declared in the saved DMN XML of this tenant. */
    List<String> decisionIds(String tenantId, String key);

    /**
     * Deploys the saved DMN model only when it is not in the engine
     * yet; returns the DMN deployment ids this call created (empty
     * when a deployed version already governed) so the caller can
     * roll back exactly this promotion on a later failure.
     */
    List<String> ensureDeployed(String tenantId, String key);

    /** Best-effort rollback of deployments an ensure created. */
    void deleteDeployments(List<String> deploymentIds);
}
