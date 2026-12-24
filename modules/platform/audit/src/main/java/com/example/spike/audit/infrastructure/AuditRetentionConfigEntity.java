package com.example.spike.audit.infrastructure;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Per-tenant audit retention override. Absence of a row means the
 * platform default ({@code spike.audit.retention.default-days}).
 * {@code retentionDays=0} keeps rows forever.
 */
@Entity
@Table(name = "audit_retention_config")
public class AuditRetentionConfigEntity {
    @Id
    @Column(name = "tenant_id", length = 255)
    private String tenantId;
    @Column(name = "retention_days", nullable = false)
    private int retentionDays;
    @Column(name = "updated_by")
    private String updatedBy;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public int getRetentionDays() { return retentionDays; }
    public void setRetentionDays(int v) { retentionDays = v; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String v) { updatedBy = v; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant v) { updatedAt = v; }
}
