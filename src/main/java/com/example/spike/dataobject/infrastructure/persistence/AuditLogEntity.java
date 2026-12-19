package com.example.spike.dataobject.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Audit trail for data object changes (DO-09). */
@Entity
@Table(name = "do_audit_log")
public class AuditLogEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "definition_key", nullable = false)
    private String definitionKey;

    @Column(name = "instance_id")
    private Long instanceId;

    @Column(nullable = false)
    private String action;

    private String actor;

    @Column(length = 2000)
    private String summary;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    public AuditLogEntity() {
    }

    public AuditLogEntity(String tenantId, String definitionKey, Long instanceId,
                          String action, String actor, String summary) {
        this.tenantId = tenantId;
        this.definitionKey = definitionKey;
        this.instanceId = instanceId;
        this.action = action;
        this.actor = actor;
        this.summary = summary;
    }

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getDefinitionKey() { return definitionKey; }
    public Long getInstanceId() { return instanceId; }
    public String getAction() { return action; }
    public String getActor() { return actor; }
    public String getSummary() { return summary; }
    public Instant getCreatedAt() { return createdAt; }
}
