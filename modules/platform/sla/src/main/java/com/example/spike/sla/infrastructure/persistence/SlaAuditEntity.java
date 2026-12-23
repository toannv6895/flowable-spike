package com.example.spike.sla.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Append-only SLA audit event (step executions, breach, suspend, email...). */
@Entity
@Table(name = "sla_audit_event")
public class SlaAuditEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "sla_instance_id")
    private Long slaInstanceId;

    @Column(name = "event_type", nullable = false)
    private String eventType;

    @Column
    private String actor;

    @Column(length = 4000)
    private String detail;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public SlaAuditEntity() {
    }

    public SlaAuditEntity(String tenantId, Long slaInstanceId, String eventType, String actor, String detail) {
        this.tenantId = tenantId;
        this.slaInstanceId = slaInstanceId;
        this.eventType = eventType;
        this.actor = actor;
        this.detail = detail;
    }

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public Long getSlaInstanceId() { return slaInstanceId; }
    public String getEventType() { return eventType; }
    public String getActor() { return actor; }
    public String getDetail() { return detail; }
    public Instant getCreatedAt() { return createdAt; }
}
