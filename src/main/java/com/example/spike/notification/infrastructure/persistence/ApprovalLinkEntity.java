package com.example.spike.notification.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * One single-use approval link for a human task (approve/reject from email
 * or mobile without a login). Only the SHA-256 hash of the token is stored;
 * the raw token is returned once at creation and never persisted. The
 * optimistic-lock version makes a concurrent double submit fail instead of
 * completing the task twice.
 */
@Entity
@Table(name = "notification_approval_link", indexes = {
        @Index(name = "idx_notif_approval_token", columnList = "token_hash",
                unique = true),
        @Index(name = "idx_notif_approval_task", columnList = "task_id")})
public class ApprovalLinkEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "task_id", nullable = false)
    private String taskId;

    /** CMMN or BPMN, decided when the link was created. */
    @Column(name = "task_engine", nullable = false)
    private String taskEngine;

    @Column(name = "case_instance_id")
    private String caseInstanceId;

    @Column(name = "process_instance_id")
    private String processInstanceId;

    /** Comma-separated outcome choices, e.g. "approve,reject". */
    @Column(name = "outcome_choices", nullable = false)
    private String outcomeChoices;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "used_at")
    private Instant usedAt;

    @Column(name = "used_outcome")
    private String usedOutcome;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "created_by")
    private String createdBy;

    @Version
    private long version;

    protected ApprovalLinkEntity() {
    }

    public ApprovalLinkEntity(String tokenHash, String tenantId, String taskId,
                              String taskEngine, String caseInstanceId,
                              String processInstanceId, String outcomeChoices,
                              Instant expiresAt, Instant createdAt,
                              String createdBy) {
        this.tokenHash = tokenHash;
        this.tenantId = tenantId;
        this.taskId = taskId;
        this.taskEngine = taskEngine;
        this.caseInstanceId = caseInstanceId;
        this.processInstanceId = processInstanceId;
        this.outcomeChoices = outcomeChoices;
        this.expiresAt = expiresAt;
        this.createdAt = createdAt;
        this.createdBy = createdBy;
    }

    public void markUsed(String outcome, Instant usedAt) {
        this.usedOutcome = outcome;
        this.usedAt = usedAt;
    }

    public Long getId() { return id; }
    public String getTokenHash() { return tokenHash; }
    public String getTenantId() { return tenantId; }
    public String getTaskId() { return taskId; }
    public String getTaskEngine() { return taskEngine; }
    public String getCaseInstanceId() { return caseInstanceId; }
    public String getProcessInstanceId() { return processInstanceId; }
    public String getOutcomeChoices() { return outcomeChoices; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getUsedAt() { return usedAt; }
    public String getUsedOutcome() { return usedOutcome; }
    public Instant getCreatedAt() { return createdAt; }
    public String getCreatedBy() { return createdBy; }
}
