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
    @Column(name = "format_suffix")
    private String formatSuffix;
    /** Inclusive lower bound [docs min]; null = startValue floor. */
    @Column(name = "min_value")
    private Long minValue;
    /** Reset period NONE|DAY|MONTH|YEAR (own-decision extension). */
    @Column(name = "reset_period", nullable = false, length = 16)
    private String resetPeriod = "NONE";
    @Column(name = "reset_timezone", nullable = false, length = 64)
    private String resetTimezone = "Asia/Ho_Chi_Minh";
    /** Scope dimension mode NONE|OPTIONAL|REQUIRED. */
    @Column(name = "scope_mode", nullable = false, length = 16)
    private String scopeMode = "NONE";
    /** Format pattern with {yyyy}/{MM}/{dd}/{seq}/{scope} tokens. */
    @Column(name = "format_pattern")
    private String formatPattern;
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
            cursor = wrapOrFail(cursor);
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

    /**
     * Hands out {@code count} values starting at {@code fromValue}
     * (a scope/period counter cursor); returns the values and leaves
     * {@link #pendingCursor()} as the next cursor. Does not move the
     * legacy definition counter.
     */
    private transient long pendingCursor;

    public java.util.List<Long> allocateValuesFrom(long fromValue,
                                                   int count) {
        java.util.List<Long> values = new java.util.ArrayList<>(count);
        long cursor = fromValue;
        for (int i = 0; i < count; i++) {
            cursor = wrapOrFail(cursor);
            values.add(cursor);
            try {
                cursor = Math.addExact(cursor, incrementBy);
            } catch (ArithmeticException e) {
                throw new IllegalStateException(
                        "Sequence '" + sequenceKey + "' is exhausted");
            }
        }
        pendingCursor = cursor;
        return values;
    }

    public long pendingCursor() {
        return pendingCursor;
    }

    /** Next cursor wrapped for reporting (cycle past max). */
    public long wrapCursor(long cursor) {
        if (!cycle) {
            return cursor;
        }
        if (incrementBy > 0 && maxValue != null && cursor > maxValue) {
            return floor();
        }
        if (incrementBy < 0 && cursor < floor()) {
            return maxValue != null ? maxValue : startValue;
        }
        return cursor;
    }

    private long floor() {
        return minValue != null ? minValue : startValue;
    }

    private long wrapOrFail(long cursor) {
        if (incrementBy > 0 && maxValue != null && cursor > maxValue) {
            if (!cycle) {
                throw new IllegalStateException("Sequence '"
                        + sequenceKey + "' is exhausted (max "
                        + maxValue + ", cycle off)");
            }
            return floor();
        }
        if (incrementBy < 0 && cursor < floor()) {
            if (!cycle) {
                throw new IllegalStateException("Sequence '"
                        + sequenceKey + "' is exhausted (min "
                        + floor() + ", cycle off)");
            }
            return maxValue != null ? maxValue : startValue;
        }
        return cursor;
    }

    public void setCurrentValueMirror(long value, Instant now) {
        this.currentValue = value;
        this.updatedAt = now;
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
        return (formatPrefix == null ? "" : formatPrefix) + digits
                + (formatSuffix == null ? "" : formatSuffix);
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

    public void redefineExtended(String resetPeriod,
            String resetTimezone, String scopeMode,
            String formatPattern) {
        this.resetPeriod = resetPeriod;
        this.resetTimezone = resetTimezone;
        this.scopeMode = scopeMode;
        this.formatPattern = formatPattern;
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
    public String getResetPeriod() {
        return resetPeriod == null ? "NONE" : resetPeriod;
    }
    public String getResetTimezone() {
        return resetTimezone == null ? "Asia/Ho_Chi_Minh" : resetTimezone;
    }
    public String getScopeMode() {
        return scopeMode == null ? "NONE" : scopeMode;
    }
    public String getFormatPattern() { return formatPattern; }
    public String getFormatSuffix() { return formatSuffix; }
    public Long getMinValue() { return minValue; }
    public void setFormatSuffix(String formatSuffix) {
        this.formatSuffix = formatSuffix;
    }
    public void setMinValue(Long minValue) { this.minValue = minValue; }
    public Long getId() { return id; }
    public boolean isDeleted() { return deleted; }
    public int getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
