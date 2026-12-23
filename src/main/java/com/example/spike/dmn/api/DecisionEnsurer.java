package com.example.spike.dmn.api;

import java.util.List;
import java.util.Map;

/**
 * Referenced-decision ensurance for BPMN/CMMN deploy and start
 * (step 7d, design section 3.3): ensures the DMN tables behind a
 * model's decision references are deployed in the tenant before
 * the engine command runs, tracked so a later failure rolls back
 * exactly the promotions this call created. Consumers are bpmn
 * and cmmn only. Lock ordering, deploy-if-absent (a newer draft
 * is never promoted), tenant scoping and exception shape are
 * exactly the ensurer's, unchanged.
 */
public interface DecisionEnsurer {

    /** Per-tenant deploy/start lock (reentrant). */
    AutoCloseable acquireTenantLock(String tenantId);

    /** Ensure tracked at deploy time (no variables). */
    List<String> ensureForXmlTracked(String tenantId, String xml);

    /** Ensure tracked at start time (expression keys resolved). */
    List<String> ensureForXmlTracked(String tenantId, String xml,
                                     Map<String, Object> variables);

    /** Undo promotions an ensure created (best effort). */
    void rollbackPromotions(List<String> deploymentIds);
}
