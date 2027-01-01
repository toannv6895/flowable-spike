package com.example.spike.design.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Append-only allocation audit row (one per handed-out value). */
@Entity
@Table(name = "design_sequence_allocation")
public class DesignSequenceAllocationEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "sequence_key", nullable = false)
    private String sequenceKey;
    @Column(name = "scope_key", nullable = false, length = 128)
    private String scopeKey;
    @Column(name = "period_key", nullable = false, length = 32)
    private String periodKey;
    @Column(name = "allocated_value", nullable = false)
    private long allocatedValue;
    @Column(name = "formatted_value", nullable = false)
    private String formattedValue;
    @Column(name = "allocated_at", nullable = false)
    private Instant allocatedAt;

    public DesignSequenceAllocationEntity() {
    }

    public DesignSequenceAllocationEntity(String tenantId,
            String sequenceKey, String scopeKey, String periodKey,
            long allocatedValue, String formattedValue, Instant now) {
        this.tenantId = tenantId;
        this.sequenceKey = sequenceKey;
        this.scopeKey = scopeKey;
        this.periodKey = periodKey;
        this.allocatedValue = allocatedValue;
        this.formattedValue = formattedValue;
        this.allocatedAt = now;
    }

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getSequenceKey() { return sequenceKey; }
    public String getScopeKey() { return scopeKey; }
    public String getPeriodKey() { return periodKey; }
    public long getAllocatedValue() { return allocatedValue; }
    public String getFormattedValue() { return formattedValue; }
    public Instant getAllocatedAt() { return allocatedAt; }
}
