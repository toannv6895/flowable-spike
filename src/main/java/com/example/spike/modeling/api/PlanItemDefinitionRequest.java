package com.example.spike.modeling.api;

/**
 * Case runtime action body: {@code {planItemDefinitionId:"approveLoan"}} —
 * the editor node id / CMMN plan-item definition id to trigger (user event
 * listener) or plan (discretionary item).
 */
public record PlanItemDefinitionRequest(String planItemDefinitionId) {
}
