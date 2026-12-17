package com.example.spike.identity.sync;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Per (tenant, source) sync state: delta watermark (advanced only after
 * a successful apply), DB lock with expiry (multi-node safe), and the
 * last successful run time shown as sync health in the admin UI.
 */
@Entity
@Table(name = "identity_sync_state",
        uniqueConstraints = @UniqueConstraint(
                columnNames = {"tenant_id", "source"}))
public class IdentitySyncState {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(nullable = false)
    private String source;
    @Column(length = 2000)
    private String watermark;
    @Column(name = "lock_owner")
    private String lockOwner;
    @Column(name = "lock_expires_at")
    private Instant lockExpiresAt;
    @Column(name = "last_successful_at")
    private Instant lastSuccessfulAt;
    @Column(name = "last_run_id")
    private Long lastRunId;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getSource() { return source; }
    public void setSource(String v) { source = v; }
    public String getWatermark() { return watermark; }
    public void setWatermark(String v) { watermark = v; }
    public String getLockOwner() { return lockOwner; }
    public void setLockOwner(String v) { lockOwner = v; }
    public Instant getLockExpiresAt() { return lockExpiresAt; }
    public void setLockExpiresAt(Instant v) { lockExpiresAt = v; }
    public Instant getLastSuccessfulAt() { return lastSuccessfulAt; }
    public void setLastSuccessfulAt(Instant v) { lastSuccessfulAt = v; }
    public Long getLastRunId() { return lastRunId; }
    public void setLastRunId(Long v) { lastRunId = v; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { updatedAt = Instant.now(); }
}
