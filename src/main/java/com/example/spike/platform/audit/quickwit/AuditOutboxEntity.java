package com.example.spike.platform.audit.quickwit;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * One pending/sent Quickwit document for a {@code unified_audit} row.
 * Written in the same transaction as the audit row; the relay flips
 * PENDING -&gt; SENDING -&gt; SENT (or back to PENDING with backoff,
 * FAILED after max attempts). See V16 migration.
 */
@Entity
@Table(name = "audit_outbox", indexes = {
        @Index(name = "idx_audit_outbox_due",
                columnList = "status,next_attempt_at,id"),
        @Index(name = "idx_audit_outbox_tenant_status",
                columnList = "tenant_id,status")})
public class AuditOutboxEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "audit_id", nullable = false, unique = true)
    private Long auditId;
    @Column(name = "event_id", nullable = false, unique = true,
            length = 128)
    private String eventId;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "payload_json", nullable = false,
            columnDefinition = "text")
    private String payloadJson;
    /** PENDING|SENDING|SENT|FAILED */
    @Column(nullable = false, length = 32)
    private String status = QuickwitConstants.PENDING;
    @Column(nullable = false)
    private int attempts;
    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt = Instant.now();
    @Column(name = "locked_at")
    private Instant lockedAt;
    @Column(name = "sent_at")
    private Instant sentAt;
    @Column(name = "last_error", length = 2000)
    private String lastError;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() { return id; }
    public Long getAuditId() { return auditId; }
    public void setAuditId(Long v) { auditId = v; }
    public String getEventId() { return eventId; }
    public void setEventId(String v) { eventId = v; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getPayloadJson() { return payloadJson; }
    public void setPayloadJson(String v) { payloadJson = v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { status = v; }
    public int getAttempts() { return attempts; }
    public void setAttempts(int v) { attempts = v; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
    public void setNextAttemptAt(Instant v) { nextAttemptAt = v; }
    public Instant getLockedAt() { return lockedAt; }
    public void setLockedAt(Instant v) { lockedAt = v; }
    public Instant getSentAt() { return sentAt; }
    public void setSentAt(Instant v) { sentAt = v; }
    public String getLastError() { return lastError; }
    public void setLastError(String v) { lastError = v; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { createdAt = v; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant v) { updatedAt = v; }
}
