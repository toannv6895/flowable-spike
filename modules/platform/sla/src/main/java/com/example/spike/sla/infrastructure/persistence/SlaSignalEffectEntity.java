package com.example.spike.sla.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * One applied consumer effect of an at-least-once SLA pending
 * signal, keyed by the signal's dedupe key (same bounded form as
 * {@code sla_pending_signal.dedupe_key}). Written in the same
 * transaction as the effect itself (email-queue enqueue, task
 * reassign/complete), so the pair is atomic: a crash-window replay
 * finds this row and suppresses the duplicate effect instead of
 * re-sending / re-assigning / re-completing.
 *
 * <p>Retention follows the FAILED pending-signal window (the
 * operator-requeue horizon): deleting the ledger earlier than the
 * pending row could be requeued would re-open the duplicate
 * window. The sweeper deletes aged rows; the unified audit rows
 * for the executed and duplicate-suppressed outcomes remain.
 */
@Entity
@Table(name = "sla_signal_effect",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_sla_signal_effect_dedupe",
                columnNames = "dedupe_key"))
public class SlaSignalEffectEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "dedupe_key", nullable = false, length = 1024)
    private String dedupeKey;

    @Column(nullable = false, length = 32)
    private String action;

    @Column(name = "applied_at", nullable = false)
    private Instant appliedAt;

    public SlaSignalEffectEntity() {
    }

    public SlaSignalEffectEntity(String tenantId, String dedupeKey,
                                 String action, Instant appliedAt) {
        this.tenantId = tenantId;
        this.dedupeKey = dedupeKey;
        this.action = action;
        this.appliedAt = appliedAt;
    }

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getDedupeKey() { return dedupeKey; }
    public String getAction() { return action; }
    public Instant getAppliedAt() { return appliedAt; }
}
