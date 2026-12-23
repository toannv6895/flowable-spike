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
    /** Inclusive upper bound [observed max]; null = no cap. */
    @Column(name = "max_value")
    private Long maxValue;
    /** Wrap back to startValue past maxValue [observed cycle]. */
    @Column(name = "cycle", nullable = false)
    private boolean cycle;
    /** Formatted value prefix [observed format.prefix]. */
    @Column(name = "format_prefix")
    private String formatPrefix;
    /** Zero-pad width [observed format.digits]; null = no padding. */
    @Column(name = "format_digits")
    private Integer formatDigits;
    /** Soft delete (model API): deleted sequence reads as missing. */
    @Column(name = "deleted", nullable = false)
    private boolean deleted;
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

    /**
     * Hands out {@code count} values; caller must hold the row lock.
     * With a max: values past max wrap to startValue when cycle is on
     * (the wrapped values may repeat earlier business codes, which is
     * the observed cycle semantics), otherwise allocation fails with
     * IllegalStateException and the counter does not move.
     */
    public java.util.List<Long> allocateValues(int count, Instant now) {
        java.util.List<Long> values = new java.util.ArrayList<>(count);
        long cursor = currentValue;
        for (int i = 0; i < count; i++) {
            if (maxValue != null && cursor > maxValue) {
                if (!cycle) {
                    throw new IllegalStateException("Sequence '"
                            + sequenceKey + "' is exhausted (max "
                            + maxValue + ", cycle off)");
                }
                cursor = startValue;
            }
            values.add(cursor);
            try {
                cursor = Math.addExact(cursor, incrementBy);
            } catch (ArithmeticException e) {
                throw new IllegalStateException(
                        "Sequence '" + sequenceKey + "' is exhausted");
            }
        }
        // Keep the raw next cursor (may sit past max until the next
        // allocation wraps or fails); nextValue reporting wraps it.
        currentValue = cursor;
        updatedAt = now;
        return values;
    }

    /** Next value that will be handed out (wrapped when cycling). */
    public long nextValue() {
        if (maxValue != null && currentValue > maxValue && cycle) {
            return startValue;
        }
        return currentValue;
    }

    /** Formats one allocated value: prefix + zero-padded digits. */
    public String format(long value) {
        String digits = formatDigits == null || formatDigits <= 0
                ? Long.toString(value)
                : String.format("%0" + formatDigits + "d", value);
        return (formatPrefix == null ? "" : formatPrefix) + digits;
    }

    public void redefine(String name, long startValue, long incrementBy,
                         Long resetCurrentTo, Instant now) {
        redefine(name, startValue, incrementBy, maxValue, cycle,
                formatPrefix, formatDigits, resetCurrentTo, now);
    }

    public void redefine(String name, long startValue, long incrementBy,
                         Long maxValue, boolean cycle, String formatPrefix,
                         Integer formatDigits, Long resetCurrentTo,
                         Instant now) {
        this.name = name;
        this.startValue = startValue;
        this.incrementBy = incrementBy;
        this.maxValue = maxValue;
        this.cycle = cycle;
        this.formatPrefix = formatPrefix;
        this.formatDigits = formatDigits;
        this.deleted = false;
        if (resetCurrentTo != null) {
            this.currentValue = resetCurrentTo;
        }
        this.version++;
        this.updatedAt = now;
    }

    /** Sets definition fields without a version bump (fresh row). */
    public void define(String name, long startValue, long incrementBy,
                       Long maxValue, boolean cycle, String formatPrefix,
                       Integer formatDigits, Instant now) {
        this.name = name;
        this.startValue = startValue;
        this.incrementBy = incrementBy;
        this.maxValue = maxValue;
        this.cycle = cycle;
        this.formatPrefix = formatPrefix;
        this.formatDigits = formatDigits;
        this.currentValue = startValue;
        this.updatedAt = now;
    }

    public void setDeleted(boolean deleted, Instant now) {
        this.deleted = deleted;
        this.updatedAt = now;
    }

    public String getTenantId() { return tenantId; }
    public String getSequenceKey() { return sequenceKey; }
    public String getName() { return name; }
    public long getStartValue() { return startValue; }
    public long getIncrementBy() { return incrementBy; }
    public long getCurrentValue() { return currentValue; }
    public Long getMaxValue() { return maxValue; }
    public boolean isCycle() { return cycle; }
    public String getFormatPrefix() { return formatPrefix; }
    public Integer getFormatDigits() { return formatDigits; }
    public boolean isDeleted() { return deleted; }
    public int getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
