package com.example.spike.assignment.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * One assignment resolution or authority-enforcement check, snapshotted at
 * runtime: the target JSON, the resolved assignee/candidates, and for
 * authority checks the amount, the completer's effective limit, initiator
 * and completer plus the allow/deny reason. Preview/dry-run resolutions
 * write no row.
 */
@Entity
@Table(name = "assignment_audit",
        indexes = {
                @Index(name = "idx_assignment_audit_tenant_kind",
                        columnList = "tenant_id,kind,created_at"),
                @Index(name = "idx_assignment_audit_task",
                        columnList = "tenant_id,task_id")})
public class AssignmentAuditEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    /** RESOLVE | AUTHORITY_CHECK (AssignmentDefaults.AUDIT_*). */
    @Column(nullable = false)
    private String kind;

    @Column
    private String actor;

    @Column(name = "task_id")
    private String taskId;

    @Column(name = "target_json", length = 4000)
    private String targetJson;

    @Column
    private String assignee;

    @Column(name = "candidate_users", length = 2000)
    private String candidateUsers;

    @Column(name = "candidate_groups", length = 2000)
    private String candidateGroups;

    @Column(length = 2000)
    private String warnings;

    @Column(name = "empty_result", nullable = false)
    private boolean emptyResult;

    @Column(precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "authority_limit", precision = 19, scale = 2)
    private BigDecimal authorityLimit;

    @Column
    private String initiator;

    @Column
    private String completer;

    @Column
    private Boolean allowed;

    @Column(length = 2000)
    private String reason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getKind() { return kind; }
    public void setKind(String v) { kind = v; }
    public String getActor() { return actor; }
    public void setActor(String v) { actor = v; }
    public String getTaskId() { return taskId; }
    public void setTaskId(String v) { taskId = v; }
    public String getTargetJson() { return targetJson; }
    public void setTargetJson(String v) { targetJson = v; }
    public String getAssignee() { return assignee; }
    public void setAssignee(String v) { assignee = v; }
    public String getCandidateUsers() { return candidateUsers; }
    public void setCandidateUsers(String v) { candidateUsers = v; }
    public String getCandidateGroups() { return candidateGroups; }
    public void setCandidateGroups(String v) { candidateGroups = v; }
    public String getWarnings() { return warnings; }
    public void setWarnings(String v) { warnings = v; }
    public boolean isEmptyResult() { return emptyResult; }
    public void setEmptyResult(boolean v) { emptyResult = v; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal v) { amount = v; }
    public BigDecimal getAuthorityLimit() { return authorityLimit; }
    public void setAuthorityLimit(BigDecimal v) { authorityLimit = v; }
    public String getInitiator() { return initiator; }
    public void setInitiator(String v) { initiator = v; }
    public String getCompleter() { return completer; }
    public void setCompleter(String v) { completer = v; }
    public Boolean getAllowed() { return allowed; }
    public void setAllowed(Boolean v) { allowed = v; }
    public String getReason() { return reason; }
    public void setReason(String v) { reason = v; }
    public Instant getCreatedAt() { return createdAt; }
}
