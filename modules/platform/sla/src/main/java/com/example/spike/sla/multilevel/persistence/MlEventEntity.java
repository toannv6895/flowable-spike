package com.example.spike.sla.multilevel.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/** Append-only clock history/audit. No update or delete path exists. */
@Entity
@Table(name = "sla_ml_event", indexes = {
        @Index(name = "idx_sla_ml_event_clock", columnList = "tenant_id,clock_id,id")})
public class MlEventEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "clock_id", nullable = false)
    private Long clockId;

    @Column(name = "subject_id", nullable = false, length = 256)
    private String subjectId;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(name = "actor", length = 256)
    private String actor;

    @Column(name = "reason_code", length = 64)
    private String reasonCode;

    @Column(name = "note", length = 2000)
    private String note;

    @Column(name = "detail", length = 4000)
    private String detail;

    /** Business instant the action refers to (may be backfilled). */
    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public MlEventEntity() {
    }

    public MlEventEntity(String tenantId, Long clockId, String subjectId, String eventType,
                         String actor, String reasonCode, String note, String detail,
                         Instant occurredAt) {
        this.tenantId = tenantId;
        this.clockId = clockId;
        this.subjectId = subjectId;
        this.eventType = eventType;
        this.actor = actor;
        this.reasonCode = reasonCode;
        this.note = note;
        this.detail = detail;
        this.occurredAt = occurredAt;
    }

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public Long getClockId() { return clockId; }
    public String getSubjectId() { return subjectId; }
    public String getEventType() { return eventType; }
    public String getActor() { return actor; }
    public String getReasonCode() { return reasonCode; }
    public String getNote() { return note; }
    public String getDetail() { return detail; }
    public Instant getOccurredAt() { return occurredAt; }
    public Instant getCreatedAt() { return createdAt; }
}
