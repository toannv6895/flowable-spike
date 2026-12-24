package com.example.spike.audit.infrastructure;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Per-tenant hash-chain head: the row lock on this row serialises
 * seq allocation for the tenant (same transaction/connection as
 * the audit insert, so success-path writes joining the caller
 * transaction never take a second pool connection). Tampering with
 * the head is detected by verification against the rows
 * (HEAD_MISMATCH), it is not itself trusted.
 */
@Entity
@Table(name = "audit_chain_head")
public class AuditChainHeadEntity {
    @Id
    @Column(name = "tenant_id", length = 255)
    private String tenantId;
    @Column(name = "last_seq", nullable = false)
    private long lastSeq;
    @Column(name = "last_hash", length = 64)
    private String lastHash;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public long getLastSeq() { return lastSeq; }
    public void setLastSeq(long v) { lastSeq = v; }
    public String getLastHash() { return lastHash; }
    public void setLastHash(String v) { lastHash = v; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant v) { updatedAt = v; }
}
