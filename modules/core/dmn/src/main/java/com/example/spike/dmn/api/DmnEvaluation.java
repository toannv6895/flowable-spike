package com.example.spike.dmn.api;

import java.util.List;
import java.util.Map;

/**
 * DMN evaluation capability (step 7b inbound closure, contract
 * freeze). Home is {@code dmn.api}; step 7d moves
 * this contract to {@code dmn.api} unchanged. Consumers are
 * decisionservice and design/testmodel evaluation paths.
 *
 * <p>Semantics are exactly the DMN runtime's, delegated verbatim:
 * tenant scoping (another tenant's DMN is a 404, never evaluated
 * across tenants), {@code evaluate}/{@code evaluateDecision}
 * refresh the deployed copy from the latest saved XML first,
 * {@code evaluateDeployedDecision} lets the deployed copy govern
 * without promoting a newer draft, and the exception
 * type/status/error code/message are unchanged.
 */
public interface DmnEvaluation {

    record EvaluateResult(List<Map<String, Object>> results,
                          Map<String, Object> result,
                          List<String> warnings,
                          int definitionVersion,
                          int deployedVersion) {
    }

    /** Evaluates the main decision, refreshing the deployed copy. */
    EvaluateResult evaluate(String tenantId, String key,
                            Map<String, Object> variables);

    /**
     * Evaluates one decision inside a DMN model ({@code decisionId}
     * null/blank means the main decision), refreshing the deployed
     * copy from the latest saved XML first.
     */
    EvaluateResult evaluateDecision(String tenantId, String key,
                                    String decisionId,
                                    Map<String, Object> variables);

    /**
     * Runtime evaluate for process/case delegates: the deployed DMN
     * governs; a newer saved draft is neither promoted nor allowed
     * to block the running process.
     */
    EvaluateResult evaluateDeployedDecision(String tenantId, String key,
                                            String decisionId,
                                            Map<String, Object> variables);
}
