package com.example.spike.sla.multilevel.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;

/**
 * Deadline extension request. Approver must differ from requester;
 * preview instants are computed at request time against the current
 * business/holiday calendar so approval never recalculates silently.
 */
@Entity
@Table(name = "sla_ml_override", uniqueConstraints = {
        @UniqueConstraint(name = "uq_sla_ml_override_pending",
                columnNames = {"pending_clock_key"})}, indexes = {
        @Index(name = "idx_sla_ml_override_clock", columnList = "tenant_id,clock_id,id")})
public class MlOverrideEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "clock_id", nullable = false)
    private Long clockId;

    @Column(name = "state", nullable = false, length = 32)
    private String state;

    @Column(name = "extension_business_minutes", nullable = false)
    private long extensionBusinessMinutes;

    @Column(name = "reason", length = 2000)
    private String reason;

    @Column(name = "requested_by", length = 256)
    private String requestedBy;

    @Column(name = "decided_by", length = 256)
    private String decidedBy;

    @Column(name = "preview_old_deadline_at", nullable = false)
    private Instant previewOldDeadlineAt;

    @Column(name = "preview_new_deadline_at", nullable = false)
    private Instant previewNewDeadlineAt;

    @Column(name = "decided_at")
    private Instant decidedAt;

    /** clock_id while the override is PENDING, null once decided;
     *  the unique constraint makes "one pending override per clock"
     *  race-proof (F-5-12), same pattern as the open-pause key. */
    @Column(name = "pending_clock_key")
    private Long pendingClockKey;

    /** Optimistic lock: an override is decided exactly once. */
    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public MlOverrideEntity() {
    }

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { this.tenantId = v; }
    public Long getClockId() { return clockId; }
    public void setClockId(Long v) { this.clockId = v; }
    public String getState() { return state; }
    public void setState(String v) { this.state = v; }
    public long getExtensionBusinessMinutes() { return extensionBusinessMinutes; }
    public void setExtensionBusinessMinutes(long v) { this.extensionBusinessMinutes = v; }
    public String getReason() { return reason; }
    public void setReason(String v) { this.reason = v; }
    public String getRequestedBy() { return requestedBy; }
    public void setRequestedBy(String v) { this.requestedBy = v; }
    public String getDecidedBy() { return decidedBy; }
    public void setDecidedBy(String v) { this.decidedBy = v; }
    public Instant getPreviewOldDeadlineAt() { return previewOldDeadlineAt; }
    public void setPreviewOldDeadlineAt(Instant v) { this.previewOldDeadlineAt = v; }
    public Instant getPreviewNewDeadlineAt() { return previewNewDeadlineAt; }
    public void setPreviewNewDeadlineAt(Instant v) { this.previewNewDeadlineAt = v; }
    public Instant getDecidedAt() { return decidedAt; }
    public void setDecidedAt(Instant v) { this.decidedAt = v; }
    public Long getPendingClockKey() { return pendingClockKey; }
    public void setPendingClockKey(Long v) { this.pendingClockKey = v; }
    public long getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
}
