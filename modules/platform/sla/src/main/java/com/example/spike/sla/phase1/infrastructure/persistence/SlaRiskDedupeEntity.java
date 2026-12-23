package com.example.spike.sla.phase1.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Durable dedupe slot for phase-1 at-risk / breach-observed events
 * (F-12): one row per (tenant, instance, milestone, window bucket);
 * bucket -1 is the once-ever breach-observed slot. The unique
 * constraint is the claim mechanism — inserting the slot is what
 * authorises publishing, so restarts and parallel overview opens
 * cannot re-publish inside a window.
 */
@Entity
@Table(name = "sla_risk_dedupe",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_sla_risk_dedupe_slot",
                columnNames = {"tenant_id", "sla_instance_id",
                        "milestone", "window_bucket"}))
public class SlaRiskDedupeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "sla_instance_id", nullable = false)
    private long slaInstanceId;

    @Column(nullable = false, length = 64)
    private String milestone;

    @Column(name = "window_bucket", nullable = false)
    private long windowBucket;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public SlaRiskDedupeEntity() {
    }

    public SlaRiskDedupeEntity(String tenantId, long slaInstanceId,
                               String milestone, long windowBucket,
                               Instant createdAt) {
        this.tenantId = tenantId;
        this.slaInstanceId = slaInstanceId;
        this.milestone = milestone;
        this.windowBucket = windowBucket;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public long getSlaInstanceId() {
        return slaInstanceId;
    }

    public String getMilestone() {
        return milestone;
    }

    public long getWindowBucket() {
        return windowBucket;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
