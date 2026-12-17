package com.example.spike.identity.access;

import java.time.Instant;
import jakarta.persistence.*;
/** Batch4 identity/access persistence: SyncScheduleConfig. */
@Entity @Table(name="identity_sync_schedule")
public class SyncScheduleConfig {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @Column(name="tenant_id", nullable=false)
    private String tenantId;
    @Column(name="enabled", nullable=false)
    private Boolean enabled;
    @Column(name="interval_minutes")
    private Long intervalMinutes;
    @Column(name="cron")
    private String cron;
    @Column(name="mode")
    private String mode;
    @Column(name="next_run_at")
    private Instant nextRunAt;
    @Column(name="last_run_at")
    private Instant lastRunAt;
    @Column(name="created_at", nullable=false) private Instant createdAt=Instant.now();
    @Column(name="updated_at", nullable=false) private Instant updatedAt=Instant.now();
    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId=v; }
    public Boolean getEnabled() { return enabled; }
    public void setEnabled(Boolean v) { enabled=v; }
    public Long getIntervalMinutes() { return intervalMinutes; }
    public void setIntervalMinutes(Long v) { intervalMinutes=v; }
    public String getCron() { return cron; }
    public void setCron(String v) { cron=v; }
    public String getMode() { return mode; }
    public void setMode(String v) { mode=v; }
    public Instant getNextRunAt() { return nextRunAt; }
    public void setNextRunAt(Instant v) { nextRunAt=v; }
    public Instant getLastRunAt() { return lastRunAt; }
    public void setLastRunAt(Instant v) { lastRunAt=v; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { updatedAt=Instant.now(); }
}
