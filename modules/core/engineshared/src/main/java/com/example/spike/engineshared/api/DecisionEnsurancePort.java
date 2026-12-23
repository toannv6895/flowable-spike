package com.example.spike.engineshared.api;

import java.util.List;

/**
 * Driven port (step 7c, cluster A; design DL7-5 — the need is
 * ensure-deployed-tracked, not execute): publish the packaged
 * DMN of a referenced decision service in the tenant before a
 * CMMN deploy/start engine command, without core depending on
 * the decisionservice module.
 *
 * <p>Contract, verbatim from the pre-port behaviour: returns the
 * DMN deployment ids this call created so the caller merges them
 * into its own rollback list; a failure mid-ensure rolls back
 * its own creations before rethrowing; exceptions propagate
 * unchanged (the caller translates non-modeling failures to its
 * 422 naming the service, exactly as before). The tenant is
 * passed verbatim; a service or packaged DMN missing in this
 * tenant fails — never satisfied from another tenant. Missing
 * bean in Spring wiring fails startup (required constructor
 * dependency); hand-built wiring with a null port keeps today's
 * fail-closed 422 in the caller.
 */
public interface DecisionEnsurancePort {

    List<String> ensurePackagedDeployedTracked(String tenantId,
                                               String serviceKey);
}
