package com.example.spike.sla.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Durable intent for an SLA signal whose execution happens after the
 * source transaction commits (S5/S6, design §4): scope completion
 * (F-5-2) and multilevel escalation action (F-5-4). The row is
 * written <em>inside</em> the source transaction — engine
 * transaction for completion, evaluate transaction for escalation —
 * so a rollback leaves no row and a commit leaves a replayable
 * intent even if the JVM dies before the afterCommit fast path runs.
 *
 * <p>This is the SLA module's own narrow safety net, not a generic
 * outbox: one table, two signal kinds, typed payload columns shared
 * where the two kinds overlap (clock level/subject/scope key).
 * {@code dedupe_key} is unique; recording the same signal twice is
 * a no-op. Semantics are at-least-once: handlers must be idempotent
 * (completion closes classic + multilevel halves independently,
 * escalation actions dedupe on this key downstream).
 *
 * <p>Lifecycle: {@code PENDING} (fast path may still run; the
 * sweeper only claims rows whose {@code next_attempt_at} has passed
 * and whose claim lease is absent/expired) → {@code DONE} (kept for
 * a retention window for audit/debug, then deleted by the sweeper)
 * or {@code FAILED} after the attempt budget, with {@code last_error}
 * and a unified-audit row — never silently dropped.
 */
@Entity
@Table(name = "sla_pending_signal",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_sla_pending_signal_dedupe",
                columnNames = "dedupe_key"),
        indexes = @Index(name = "idx_sla_pending_signal_due",
                columnList = "state,next_attempt_at,id"))
public class SlaPendingSignalEntity {

    public static final String KIND_COMPLETION = "COMPLETION";
    public static final String KIND_ESCALATION_ACTION = "ESCALATION_ACTION";

    public static final String STATE_PENDING = "PENDING";
    public static final String STATE_DONE = "DONE";
    public static final String STATE_FAILED = "FAILED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(nullable = false, length = 32)
    private String kind;

    @Column(name = "dedupe_key", nullable = false, length = 1024)
    private String dedupeKey;

    // Completion payload (also reused by escalation where noted).
    @Column(name = "scope_type", length = 32)
    private String scopeType;

    @Column(name = "scope_id", length = 256)
    private String scopeId;

    @Column(length = 256)
    private String actor;

    /** Multilevel clock level (both kinds). */
    @Column(name = "clock_level", length = 32)
    private String clockLevel;

    /** Multilevel clock subject id (both kinds). */
    @Column(name = "clock_subject_id", length = 256)
    private String clockSubjectId;

    /** Multilevel clock scope key (both kinds). */
    @Column(name = "clock_scope_key", length = 256)
    private String clockScopeKey;

    @Column(name = "clock_outcome", length = 32)
    private String clockOutcome;

    // Escalation-action payload.
    @Column(name = "clock_id")
    private Long clockId;

    @Column(name = "task_id", length = 256)
    private String taskId;

    @Column(length = 64)
    private String milestone;

    @Column(length = 32)
    private String action;

    @Column(length = 256)
    private String recipient;

    @Column(name = "window_key", length = 128)
    private String windowKey;

    @Column(name = "occurred_at")
    private Instant occurredAt;

    // Lifecycle / claim bookkeeping.
    @Column(nullable = false, length = 16)
    private String state = STATE_PENDING;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "claimed_until")
    private Instant claimedUntil;

    @Column(name = "last_error", length = 1000)
    private String lastError;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public SlaPendingSignalEntity() {
    }

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public String getDedupeKey() { return dedupeKey; }
    public void setDedupeKey(String dedupeKey) { this.dedupeKey = dedupeKey; }
    public String getScopeType() { return scopeType; }
    public void setScopeType(String scopeType) { this.scopeType = scopeType; }
    public String getScopeId() { return scopeId; }
    public void setScopeId(String scopeId) { this.scopeId = scopeId; }
    public String getActor() { return actor; }
    public void setActor(String actor) { this.actor = actor; }
    public String getClockLevel() { return clockLevel; }
    public void setClockLevel(String clockLevel) { this.clockLevel = clockLevel; }
    public String getClockSubjectId() { return clockSubjectId; }
    public void setClockSubjectId(String clockSubjectId) { this.clockSubjectId = clockSubjectId; }
    public String getClockScopeKey() { return clockScopeKey; }
    public void setClockScopeKey(String clockScopeKey) { this.clockScopeKey = clockScopeKey; }
    public String getClockOutcome() { return clockOutcome; }
    public void setClockOutcome(String clockOutcome) { this.clockOutcome = clockOutcome; }
    public Long getClockId() { return clockId; }
    public void setClockId(Long clockId) { this.clockId = clockId; }
    public String getTaskId() { return taskId; }
    public void setTaskId(String taskId) { this.taskId = taskId; }
    public String getMilestone() { return milestone; }
    public void setMilestone(String milestone) { this.milestone = milestone; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getRecipient() { return recipient; }
    public void setRecipient(String recipient) { this.recipient = recipient; }
    public String getWindowKey() { return windowKey; }
    public void setWindowKey(String windowKey) { this.windowKey = windowKey; }
    public Instant getOccurredAt() { return occurredAt; }
    public void setOccurredAt(Instant occurredAt) { this.occurredAt = occurredAt; }
    public String getState() { return state; }
    public void setState(String state) { this.state = state; }
    public int getAttempts() { return attempts; }
    public void setAttempts(int attempts) { this.attempts = attempts; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
    public void setNextAttemptAt(Instant nextAttemptAt) { this.nextAttemptAt = nextAttemptAt; }
    public Instant getClaimedUntil() { return claimedUntil; }
    public void setClaimedUntil(Instant claimedUntil) { this.claimedUntil = claimedUntil; }
    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
