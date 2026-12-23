package com.example.spike.identity.access;

import java.time.Instant;
import jakarta.persistence.*;
/** Batch4 identity/access persistence: BearerDenylistEntry. */
@Entity @Table(name="identity_bearer_denylist")
public class BearerDenylistEntry {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @Column(name="tenant_id")
    private String tenantId;
    @Column(name="kind", nullable=false)
    private String kind;
    @Column(name="value_hash", nullable=false)
    private String valueHash;
    @Column(name="expires_at")
    private Instant expiresAt;
    @Column(name="reason")
    private String reason;
    @Column(name="created_at", nullable=false) private Instant createdAt=Instant.now();
    @Column(name="updated_at", nullable=false) private Instant updatedAt=Instant.now();
    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId=v; }
    public String getKind() { return kind; }
    public void setKind(String v) { kind=v; }
    public String getValueHash() { return valueHash; }
    public void setValueHash(String v) { valueHash=v; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant v) { expiresAt=v; }
    public String getReason() { return reason; }
    public void setReason(String v) { reason=v; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { updatedAt=Instant.now(); }
}
