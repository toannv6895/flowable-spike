package com.example.spike.sla.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * One running (or finished) SLA on a task/case/process scope.
 * Carries the audit fields of SLA-06; the definition snapshot pins the
 * version that was current when the scope was created.
 */
@Entity
@Table(name = "sla_instance", indexes = {
        @Index(name = "idx_sla_instance_scope", columnList = "scope_id,state,completion_due"),
        @Index(name = "idx_sla_instance_task", columnList = "task_id")})
public class SlaInstanceEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "definition_key", nullable = false)
    private String definitionKey;

    @Column(name = "definition_version", nullable = false)
    private int definitionVersion;

    @Column(name = "definition_snapshot", nullable = false, length = 100000)
    private String definitionSnapshot;

    @Column(name = "scope_type", nullable = false)
    private String scopeType;

    @Column(name = "scope_id", nullable = false)
    private String scopeId;

    @Column(name = "task_id")
    private String taskId;

    @Column(name = "process_instance_id")
    private String processInstanceId;

    @Column(name = "case_instance_id")
    private String caseInstanceId;

    @Column(nullable = false)
    private String state;

    @Column(nullable = false)
    private String timezone;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "initial_assignee")
    private String initialAssignee;

    @Column(name = "last_assignee")
    private String lastAssignee;

    @Column(name = "initial_assignment_consumed", nullable = false)
    private boolean initialAssignmentConsumed;

    @Column(name = "reaction_due")
    private Instant reactionDue;

    @Column(name = "reaction_actual")
    private Instant reactionActual;

    @Column(name = "reaction_actor")
    private String reactionActor;

    @Column(name = "reaction_breached", nullable = false)
    private boolean reactionBreached;

    @Column(name = "completion_due")
    private Instant completionDue;

    @Column(name = "completion_actual")
    private Instant completionActual;

    @Column(name = "completion_actor")
    private String completionActor;

    @Column(name = "completion_breached", nullable = false)
    private boolean completionBreached;

    @Column(name = "claimed_by")
    private String claimedBy;

    @Column(name = "claimed_at")
    private Instant claimedAt;

    @Column(name = "suspended_at")
    private Instant suspendedAt;

    @Column(name = "suspended_total_seconds", nullable = false)
    private long suspendedTotalSeconds;

    @Column(name = "suspend_count", nullable = false)
    private int suspendCount;

    @Column(name = "remaining_reaction_seconds")
    private Long remainingReactionSeconds;

    @Column(name = "remaining_completion_seconds")
    private Long remainingCompletionSeconds;

    @Column(name = "fired_escalation_step_ids", length = 2000)
    private String firedEscalationStepIds;

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getDefinitionKey() { return definitionKey; }
    public void setDefinitionKey(String definitionKey) { this.definitionKey = definitionKey; }
    public int getDefinitionVersion() { return definitionVersion; }
    public void setDefinitionVersion(int definitionVersion) { this.definitionVersion = definitionVersion; }
    public String getDefinitionSnapshot() { return definitionSnapshot; }
    public void setDefinitionSnapshot(String definitionSnapshot) { this.definitionSnapshot = definitionSnapshot; }
    public String getScopeType() { return scopeType; }
    public void setScopeType(String scopeType) { this.scopeType = scopeType; }
    public String getScopeId() { return scopeId; }
    public void setScopeId(String scopeId) { this.scopeId = scopeId; }
    public String getTaskId() { return taskId; }
    public void setTaskId(String taskId) { this.taskId = taskId; }
    public String getProcessInstanceId() { return processInstanceId; }
    public void setProcessInstanceId(String processInstanceId) { this.processInstanceId = processInstanceId; }
    public String getCaseInstanceId() { return caseInstanceId; }
    public void setCaseInstanceId(String caseInstanceId) { this.caseInstanceId = caseInstanceId; }
    public String getState() { return state; }
    public void setState(String state) { this.state = state; }
    public String getTimezone() { return timezone; }
    public void setTimezone(String timezone) { this.timezone = timezone; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public String getInitialAssignee() { return initialAssignee; }
    public void setInitialAssignee(String initialAssignee) { this.initialAssignee = initialAssignee; }
    public String getLastAssignee() { return lastAssignee; }
    public void setLastAssignee(String lastAssignee) { this.lastAssignee = lastAssignee; }
    public boolean isInitialAssignmentConsumed() { return initialAssignmentConsumed; }
    public void setInitialAssignmentConsumed(boolean v) { this.initialAssignmentConsumed = v; }
    public Instant getReactionDue() { return reactionDue; }
    public void setReactionDue(Instant reactionDue) { this.reactionDue = reactionDue; }
    public Instant getReactionActual() { return reactionActual; }
    public void setReactionActual(Instant reactionActual) { this.reactionActual = reactionActual; }
    public String getReactionActor() { return reactionActor; }
    public void setReactionActor(String reactionActor) { this.reactionActor = reactionActor; }
    public boolean isReactionBreached() { return reactionBreached; }
    public void setReactionBreached(boolean v) { this.reactionBreached = v; }
    public Instant getCompletionDue() { return completionDue; }
    public void setCompletionDue(Instant completionDue) { this.completionDue = completionDue; }
    public Instant getCompletionActual() { return completionActual; }
    public void setCompletionActual(Instant completionActual) { this.completionActual = completionActual; }
    public String getCompletionActor() { return completionActor; }
    public void setCompletionActor(String completionActor) { this.completionActor = completionActor; }
    public boolean isCompletionBreached() { return completionBreached; }
    public void setCompletionBreached(boolean v) { this.completionBreached = v; }
    public String getClaimedBy() { return claimedBy; }
    public void setClaimedBy(String claimedBy) { this.claimedBy = claimedBy; }
    public Instant getClaimedAt() { return claimedAt; }
    public void setClaimedAt(Instant claimedAt) { this.claimedAt = claimedAt; }
    public Instant getSuspendedAt() { return suspendedAt; }
    public void setSuspendedAt(Instant suspendedAt) { this.suspendedAt = suspendedAt; }
    public long getSuspendedTotalSeconds() { return suspendedTotalSeconds; }
    public void setSuspendedTotalSeconds(long v) { this.suspendedTotalSeconds = v; }
    public int getSuspendCount() { return suspendCount; }
    public void setSuspendCount(int suspendCount) { this.suspendCount = suspendCount; }
    public Long getRemainingReactionSeconds() { return remainingReactionSeconds; }
    public void setRemainingReactionSeconds(Long v) { this.remainingReactionSeconds = v; }
    public Long getRemainingCompletionSeconds() { return remainingCompletionSeconds; }
    public void setRemainingCompletionSeconds(Long v) { this.remainingCompletionSeconds = v; }
    public String getFiredEscalationStepIds() { return firedEscalationStepIds; }
    public void setFiredEscalationStepIds(String v) { this.firedEscalationStepIds = v; }
}
