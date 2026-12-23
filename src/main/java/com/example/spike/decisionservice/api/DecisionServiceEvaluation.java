package com.example.spike.decisionservice.api;

import java.util.Map;

/**
 * Decision-service evaluation for design simulation (step 7c2:
 * simulation moved from modeling to design, and the measured need
 * is exactly the evaluated outputs — no step detail, no audit
 * scope, no ensure capability is granted). Only the owning module
 * (decisionservice) and design may reference this contract;
 * ArchitectureRatchetTest enforces the allowlist.
 *
 * <p>Semantics delegate verbatim to the execution service: tenant
 * scoping (another tenant's service/DMN is never evaluated across
 * tenants), packaged-DMN refresh on direct evaluate, output
 * mapping merge, historic decision audit, and exception
 * type/status/error code/message unchanged.
 */
public interface DecisionServiceEvaluation {

    /** Evaluates the service and returns its output variables. */
    Map<String, Object> evaluateOutputs(String tenant, String key,
                                        Map<String, Object> variables);
}
