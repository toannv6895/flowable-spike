package com.example.spike.audit.infrastructure;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * Retention-purge anchor: after purging chained rows up to
 * {@code upToSeq}, verification of the remaining suffix starts
 * from {@code anchorHash} (the entry hash of the last purged
 * row). Append-only like the trail itself (V52 trigger).
 */
@Entity
@Table(name = "audit_chain_checkpoint", indexes = {
        @Index(name = "idx_audit_checkpoint_tenant",
                columnList = "tenant_id,up_to_seq")})
public class AuditChainCheckpointEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "up_to_seq", nullable = false)
    private long upToSeq;
    @Column(name = "anchor_hash", length = 64, nullable = false)
    private String anchorHash;
    @Column(name = "purged_rows", nullable = false)
    private long purgedRows;
    @Column(name = "retention_days", nullable = false)
    private int retentionDays;
    @Column(name = "purged_by")
    private String purgedBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public long getUpToSeq() { return upToSeq; }
    public void setUpToSeq(long v) { upToSeq = v; }
    public String getAnchorHash() { return anchorHash; }
    public void setAnchorHash(String v) { anchorHash = v; }
    public long getPurgedRows() { return purgedRows; }
    public void setPurgedRows(long v) { purgedRows = v; }
    public int getRetentionDays() { return retentionDays; }
    public void setRetentionDays(int v) { retentionDays = v; }
    public String getPurgedBy() { return purgedBy; }
    public void setPurgedBy(String v) { purgedBy = v; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { createdAt = v; }
}
