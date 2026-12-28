package com.example.spike.design.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * One counter per (sequence, scope, period): the generic scope
 * dimension (branch, document type, ...) and the reset period each
 * get an independent counter. {@code currentValue} is the next
 * value to hand out. Allocation holds the definition row lock, so
 * counter creation and increments are serialised per sequence.
 */
@Entity
@Table(name = "design_sequence_counter",
        uniqueConstraints = @UniqueConstraint(columnNames = {
                "sequence_id", "scope_key", "period_key"}))
public class DesignSequenceCounterEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "sequence_id", nullable = false)
    private Long sequenceId;
    @Column(name = "scope_key", nullable = false, length = 128)
    private String scopeKey;
    @Column(name = "period_key", nullable = false, length = 32)
    private String periodKey;
    @Column(name = "current_value", nullable = false)
    private long currentValue;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public DesignSequenceCounterEntity() {
    }

    public DesignSequenceCounterEntity(Long sequenceId, String scopeKey,
                                       String periodKey, long currentValue,
                                       Instant now) {
        this.sequenceId = sequenceId;
        this.scopeKey = scopeKey;
        this.periodKey = periodKey;
        this.currentValue = currentValue;
        this.updatedAt = now;
    }

    public void setCurrentValue(long currentValue, Instant now) {
        this.currentValue = currentValue;
        this.updatedAt = now;
    }

    public Long getId() { return id; }
    public Long getSequenceId() { return sequenceId; }
    public String getScopeKey() { return scopeKey; }
    public String getPeriodKey() { return periodKey; }
    public long getCurrentValue() { return currentValue; }
    public Instant getUpdatedAt() { return updatedAt; }
}
