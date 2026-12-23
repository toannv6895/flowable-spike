package com.example.spike.sla.multilevel.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Escalation notification dedupe ledger: one row per
 * (subject, level, scope, milestone, recipient, window) per tenant.
 * The scope is part of the key: parallel stages of one case each
 * escalate on their own instead of deduping each other away.
 */
@Entity
@Table(name = "sla_ml_notification", uniqueConstraints = {
        @UniqueConstraint(name = "uq_sla_ml_notification_dedupe",
                columnNames = {"tenant_id", "subject_id", "clock_level", "scope_key",
                        "milestone", "recipient", "window_key"})})
public class MlNotificationEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "subject_id", nullable = false, length = 256)
    private String subjectId;

    @Column(name = "clock_level", nullable = false, length = 32)
    private String level;

    @Column(name = "scope_key", nullable = false, length = 256)
    private String scopeKey;

    @Column(name = "milestone", nullable = false, length = 64)
    private String milestone;

    @Column(name = "recipient", nullable = false, length = 256)
    private String recipient;

    @Column(name = "window_key", nullable = false, length = 128)
    private String windowKey;

    @Column(name = "clock_id", nullable = false)
    private Long clockId;

    @Column(name = "action", nullable = false, length = 32)
    private String action;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public MlNotificationEntity() {
    }

    public MlNotificationEntity(String tenantId, String subjectId, String level,
                                String scopeKey, String milestone, String recipient,
                                String windowKey, Long clockId, String action) {
        this.tenantId = tenantId;
        this.subjectId = subjectId;
        this.level = level;
        this.scopeKey = scopeKey;
        this.milestone = milestone;
        this.recipient = recipient;
        this.windowKey = windowKey;
        this.clockId = clockId;
        this.action = action;
    }

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getSubjectId() { return subjectId; }
    public String getLevel() { return level; }
    public String getScopeKey() { return scopeKey; }
    public String getMilestone() { return milestone; }
    public String getRecipient() { return recipient; }
    public String getWindowKey() { return windowKey; }
    public Long getClockId() { return clockId; }
    public String getAction() { return action; }
    public Instant getCreatedAt() { return createdAt; }
}
