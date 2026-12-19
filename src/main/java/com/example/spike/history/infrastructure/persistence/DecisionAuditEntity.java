package com.example.spike.history.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * One historic DMN decision execution recorded by this backend
 * (decisionService steps and direct DMN evaluate). Native engine
 * decision tasks are read from the DMN engine historic table instead
 * and merged at query time (source=engine), so they are not duplicated
 * here. Inputs/outputs are redacted and size-capped JSON.
 */
@Entity
@Table(name = "decision_audit", indexes = {
        @Index(name = "idx_decision_audit_tenant_time",
                columnList = "tenant_id,created_at"),
        @Index(name = "idx_decision_audit_process",
                columnList = "tenant_id,process_instance_id"),
        @Index(name = "idx_decision_audit_case",
                columnList = "tenant_id,case_instance_id"),
        @Index(name = "idx_decision_audit_key",
                columnList = "tenant_id,decision_key,created_at")})
public class DecisionAuditEntity {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    /** decisionService | dmnEvaluate. */
    @Column(nullable = false)
    private String source;

    /** Decision service model key when source=decisionService. */
    @Column(name = "decision_service_key")
    private String decisionServiceKey;

    @Column(name = "decision_key", nullable = false)
    private String decisionKey;

    @Column(name = "decision_id")
    private String decisionId;

    /** bpmn | cmmn | task | null (standalone evaluate). */
    @Column(name = "scope_type")
    private String scopeType;

    @Column(name = "scope_id")
    private String scopeId;

    @Column(name = "process_instance_id")
    private String processInstanceId;

    @Column(name = "case_instance_id")
    private String caseInstanceId;

    @Column(name = "task_id")
    private String taskId;

    @Column(name = "activity_id")
    private String activityId;

    private String actor;

    @Column(name = "inputs_json", columnDefinition = "text")
    private String inputsJson;

    @Column(name = "outputs_json", columnDefinition = "text")
    private String outputsJson;

    @Column(name = "results_json", columnDefinition = "text")
    private String resultsJson;

    @Column(nullable = false)
    private boolean failed;

    @Column(name = "error_message", length = 2000)
    private String errorMessage;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public DecisionAuditEntity() {
    }

    public String getId() { return id; }
    public void setId(String v) { id = v; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getSource() { return source; }
    public void setSource(String v) { source = v; }
    public String getDecisionServiceKey() { return decisionServiceKey; }
    public void setDecisionServiceKey(String v) { decisionServiceKey = v; }
    public String getDecisionKey() { return decisionKey; }
    public void setDecisionKey(String v) { decisionKey = v; }
    public String getDecisionId() { return decisionId; }
    public void setDecisionId(String v) { decisionId = v; }
    public String getScopeType() { return scopeType; }
    public void setScopeType(String v) { scopeType = v; }
    public String getScopeId() { return scopeId; }
    public void setScopeId(String v) { scopeId = v; }
    public String getProcessInstanceId() { return processInstanceId; }
    public void setProcessInstanceId(String v) { processInstanceId = v; }
    public String getCaseInstanceId() { return caseInstanceId; }
    public void setCaseInstanceId(String v) { caseInstanceId = v; }
    public String getTaskId() { return taskId; }
    public void setTaskId(String v) { taskId = v; }
    public String getActivityId() { return activityId; }
    public void setActivityId(String v) { activityId = v; }
    public String getActor() { return actor; }
    public void setActor(String v) { actor = v; }
    public String getInputsJson() { return inputsJson; }
    public void setInputsJson(String v) { inputsJson = v; }
    public String getOutputsJson() { return outputsJson; }
    public void setOutputsJson(String v) { outputsJson = v; }
    public String getResultsJson() { return resultsJson; }
    public void setResultsJson(String v) { resultsJson = v; }
    public boolean isFailed() { return failed; }
    public void setFailed(boolean v) { failed = v; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String v) { errorMessage = v; }
    public Long getDurationMs() { return durationMs; }
    public void setDurationMs(Long v) { durationMs = v; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { createdAt = v; }
}
