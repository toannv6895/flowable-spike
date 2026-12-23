package com.example.spike.decisionservice.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * One deployed decision service version. {@code contentJson} keeps
 * the observed shape verbatim; unknown fields round-trip. Delete is
 * soft so a removed seed is not re-seeded.
 */
@Entity
@Table(name = "decision_service_definition",
        uniqueConstraints = @UniqueConstraint(columnNames = {
                "tenant_id", "decision_service_key", "version"}))
public class DecisionServiceDefinitionEntity {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "decision_service_key", nullable = false)
    private String decisionServiceKey;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "version", nullable = false)
    private int version;
    @Column(name = "content_json", nullable = false, columnDefinition = "text")
    private String contentJson;

    @Column(name = "deleted", nullable = false)
    private boolean deleted;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public DecisionServiceDefinitionEntity() {
    }

    public DecisionServiceDefinitionEntity(String id, String tenantId,
            String decisionServiceKey, String name, int version,
            String contentJson, Instant now) {
        this.id = id;
        this.tenantId = tenantId;
        this.decisionServiceKey = decisionServiceKey;
        this.name = name;
        this.version = version;
        this.contentJson = contentJson;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getDecisionServiceKey() { return decisionServiceKey; }
    public String getName() { return name; }
    public int getVersion() { return version; }
    public String getContentJson() { return contentJson; }
    public void setContentJson(String contentJson) {
        this.contentJson = contentJson;
    }
    public boolean isDeleted() { return deleted; }
    public void setDeleted(boolean deleted) { this.deleted = deleted; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
