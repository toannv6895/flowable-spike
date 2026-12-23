package com.example.spike.cmmn.api;

/**
 * CMMN deployment capability (step 7b inbound closure, contract
 * freeze). Home is {@code cmmn.api}; step 7d moves this
 * contract to {@code cmmn.api} unchanged. Deploy semantics —
 * validation guard, event-listener registration warnings, lock
 * ordering, exception shape — are exactly the runtime's, delegated
 * verbatim.
 */
public interface CmmnDeployment {

    record DeployResult(String deploymentId, String key, int version,
                        java.util.List<String> warnings) {
    }

    DeployResult deploy(String tenantId, String key);
}
