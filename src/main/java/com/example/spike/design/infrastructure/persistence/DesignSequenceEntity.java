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
 * One named sequence per tenant: the runtime ordering registry.
 * {@code currentValue} is the next value to hand out; allocation takes
 * a pessimistic write lock on this row (see SequenceService) so
 * concurrent callers never receive the same value. Unique per
 * tenant + key.
 */
@Entity
@Table(name = "design_sequence",
        uniqueConstraints = @UniqueConstraint(
                columnNames = {"tenant_id", "sequence_key"}))
public class DesignSequenceEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "sequence_key", nullable = false)
    private String sequenceKey;
    private String name;
    @Column(name = "start_value", nullable = false)
    private long startValue;
    @Column(name = "increment_by", nullable = false)
    private long incrementBy;
    @Column(name = "current_value", nullable = false)
    private long currentValue;
    @Column(nullable = false)
    private int version;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public DesignSequenceEntity() {
    }

    public DesignSequenceEntity(String tenantId, String sequenceKey,
                                String name, long startValue,
                                long incrementBy, Instant now) {
        this.tenantId = tenantId;
        this.sequenceKey = sequenceKey;
        this.name = name;
        this.startValue = startValue;
        this.incrementBy = incrementBy;
        this.currentValue = startValue;
        this.version = 1;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** Hands out {@code count} values; caller must hold the row lock. */
    public long allocate(int count, Instant now) {
        long first = currentValue;
        try {
            currentValue = Math.addExact(currentValue,
                    Math.multiplyExact(incrementBy, (long) count));
        } catch (ArithmeticException e) {
            throw new IllegalStateException(
                    "Sequence '" + sequenceKey + "' is exhausted");
        }
        updatedAt = now;
        return first;
    }

    public void redefine(String name, long startValue, long incrementBy,
                         Long resetCurrentTo, Instant now) {
        this.name = name;
        this.startValue = startValue;
        this.incrementBy = incrementBy;
        if (resetCurrentTo != null) {
            this.currentValue = resetCurrentTo;
        }
        this.version++;
        this.updatedAt = now;
    }

    public String getTenantId() { return tenantId; }
    public String getSequenceKey() { return sequenceKey; }
    public String getName() { return name; }
    public long getStartValue() { return startValue; }
    public long getIncrementBy() { return incrementBy; }
    public long getCurrentValue() { return currentValue; }
    public int getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
