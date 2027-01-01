package com.example.spike.audit.infrastructure;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Erasure request (Robert L42): a recorded, auditable request to
 * erase one subject's personal data. Lifecycle:
 * REQUESTED -> EXECUTED | BLOCKED_LEGAL_HOLD | REJECTED.
 * Execution anonymises the subject's audit actor identity; business
 * record erasure stays with each record owner (see
 * docs/data-lifecycle.md). Assurance lane: QA vote required.
 */
@Entity
@Table(name = "erasure_request")
public class ErasureRequestEntity {
    @Id
    @Column(length = 64)
    private String id;
    @Column(name = "tenant_id", nullable = false, length = 255)
    private String tenantId;
    @Column(name = "subject_id", nullable = false, length = 255)
    private String subjectId;
    @Column(nullable = false, length = 2000)
    private String reason;
    @Column(nullable = false, length = 32)
    private String status = "REQUESTED";
    @Column(name = "requested_by", nullable = false, length = 255)
    private String requestedBy;
    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt = Instant.now();
    @Column(name = "executed_by", length = 255)
    private String executedBy;
    @Column(name = "executed_at")
    private Instant executedAt;
    @Column(name = "anonymised_rows")
    private Long anonymisedRows;

    public String getId() { return id; }
    public void setId(String v) { id = v; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getSubjectId() { return subjectId; }
    public void setSubjectId(String v) { subjectId = v; }
    public String getReason() { return reason; }
    public void setReason(String v) { reason = v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { status = v; }
    public String getRequestedBy() { return requestedBy; }
    public void setRequestedBy(String v) { requestedBy = v; }
    public Instant getRequestedAt() { return requestedAt; }
    public void setRequestedAt(Instant v) { requestedAt = v; }
    public String getExecutedBy() { return executedBy; }
    public void setExecutedBy(String v) { executedBy = v; }
    public Instant getExecutedAt() { return executedAt; }
    public void setExecutedAt(Instant v) { executedAt = v; }
    public Long getAnonymisedRows() { return anonymisedRows; }
    public void setAnonymisedRows(Long v) { anonymisedRows = v; }
}
