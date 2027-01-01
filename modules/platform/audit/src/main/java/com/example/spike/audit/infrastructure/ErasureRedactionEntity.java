package com.example.spike.audit.infrastructure;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One audit row redacted by an executed erasure (L42 FIX-QA,
 * V88). Written in the same transaction as the redacting UPDATE
 * so hash-chain verification can distinguish a registered
 * redaction from tampering: for a registered (tenant, seq) the
 * entry-hash recompute is skipped (the original actor/detail are
 * gone by design) while seq gaplessness, prev-hash linkage and
 * the head cross-check still apply. Carries no subject data.
 */
@Entity
@Table(name = "erasure_redaction")
public class ErasureRedactionEntity {
    @Id
    @Column(length = 64)
    private String id;
    @Column(name = "tenant_id", nullable = false, length = 255)
    private String tenantId;
    @Column(name = "request_id", nullable = false, length = 64)
    private String requestId;
    @Column(name = "audit_id", nullable = false)
    private Long auditId;
    @Column
    private Long seq;
    @Column(name = "redacted_at", nullable = false)
    private Instant redactedAt = Instant.now();

    public String getId() { return id; }
    public void setId(String v) { id = v; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getRequestId() { return requestId; }
    public void setRequestId(String v) { requestId = v; }
    public Long getAuditId() { return auditId; }
    public void setAuditId(Long v) { auditId = v; }
    public Long getSeq() { return seq; }
    public void setSeq(Long v) { seq = v; }
    public Instant getRedactedAt() { return redactedAt; }
    public void setRedactedAt(Instant v) { redactedAt = v; }
}
