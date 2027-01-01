package com.example.spike.audit.infrastructure;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Legal hold (Robert L42): while a hold is active for a tenant,
 * retention purge and erasure execution for that tenant are refused
 * fail-closed. {@code resourceType}/{@code resourceId} null means
 * tenant-wide. Release is explicit and audited; rows are never
 * deleted, so the hold history itself is evidence.
 */
@Entity
@Table(name = "legal_hold")
public class LegalHoldEntity {
    @Id
    @Column(length = 64)
    private String id;
    @Column(name = "tenant_id", nullable = false, length = 255)
    private String tenantId;
    @Column(name = "resource_type", length = 255)
    private String resourceType;
    @Column(name = "resource_id", length = 255)
    private String resourceId;
    @Column(nullable = false, length = 2000)
    private String reason;
    @Column(name = "placed_by", nullable = false, length = 255)
    private String placedBy;
    @Column(name = "placed_at", nullable = false)
    private Instant placedAt = Instant.now();
    @Column(name = "released_by", length = 255)
    private String releasedBy;
    @Column(name = "released_at")
    private Instant releasedAt;

    public String getId() { return id; }
    public void setId(String v) { id = v; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getResourceType() { return resourceType; }
    public void setResourceType(String v) { resourceType = v; }
    public String getResourceId() { return resourceId; }
    public void setResourceId(String v) { resourceId = v; }
    public String getReason() { return reason; }
    public void setReason(String v) { reason = v; }
    public String getPlacedBy() { return placedBy; }
    public void setPlacedBy(String v) { placedBy = v; }
    public Instant getPlacedAt() { return placedAt; }
    public void setPlacedAt(Instant v) { placedAt = v; }
    public String getReleasedBy() { return releasedBy; }
    public void setReleasedBy(String v) { releasedBy = v; }
    public Instant getReleasedAt() { return releasedAt; }
    public void setReleasedAt(Instant v) { releasedAt = v; }
    public boolean isActive() { return releasedAt == null; }
}
