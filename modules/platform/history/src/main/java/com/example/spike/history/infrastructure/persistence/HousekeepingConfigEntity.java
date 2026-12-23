package com.example.spike.history.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** Per-tenant history cleaning config (default 365 days [docs]). */
@Entity
@Table(name = "housekeeping_config")
public class HousekeepingConfigEntity {

    @Id
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "retention_days", nullable = false)
    private int retentionDays;

    /** Scheduled cleaning opt-in per tenant; off by default. */
    @Column(name = "schedule_enabled", nullable = false)
    private boolean scheduleEnabled;

    @Column(name = "updated_by")
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public HousekeepingConfigEntity() {
    }

    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public int getRetentionDays() { return retentionDays; }
    public void setRetentionDays(int v) { retentionDays = v; }
    public boolean isScheduleEnabled() { return scheduleEnabled; }
    public void setScheduleEnabled(boolean v) { scheduleEnabled = v; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String v) { updatedBy = v; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant v) { updatedAt = v; }
}
