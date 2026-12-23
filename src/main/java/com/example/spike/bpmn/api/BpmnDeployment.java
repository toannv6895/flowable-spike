package com.example.spike.bpmn.api;

/**
 * BPMN deployment capability (step 7b inbound closure, contract
 * freeze). Home is {@code bpmn.api}; step 7d moves this
 * contract to {@code bpmn.api} unchanged. Deploy semantics —
 * validation guard, referenced-decision ensurance, lock ordering,
 * exception shape — are exactly the runtime's, delegated verbatim.
 */
public interface BpmnDeployment {

    record DeployResult(String deploymentId, String key, int version) {
    }

    DeployResult deploy(String tenantId, String key);
}
