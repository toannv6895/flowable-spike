package com.example.spike.design.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * One version of a design model registry entry, unique per
 * tenant + type + key + version. The registry holds metadata plus a
 * {@code refKey} pointing at the real definition owned by its module
 * (form/page/service/sla/data...); {@code content} carries inline XML/JSON
 * for types without a dedicated store yet (bpmn/cmmn/dmn/channel).
 */
@Entity
@Table(name = "design_model",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "model_type", "model_key", "version"}))
public class DesignModelEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "workspace_key", nullable = false)
    private String workspaceKey;
    @Column(name = "app_key", nullable = false)
    private String appKey;
    @Column(name = "model_type", nullable = false)
    private String modelType;
    @Column(name = "model_key", nullable = false)
    private String modelKey;
    @Column(nullable = false)
    private String name;
    @Column(length = 2000)
    private String description;
    @Column(name = "ref_key")
    private String refKey;
    @Column(length = 200000)
    private String content;
    @Column(nullable = false)
    private int version;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    /** Explorer state [bundle tabs]: starred / locked / last editor. */
    @Column(nullable = false)
    private boolean starred;
    @Column(name = "locked_by")
    private String lockedBy;
    @Column(name = "updated_by")
    private String updatedBy;

    public DesignModelEntity() {
    }

    public DesignModelEntity(String tenantId, String workspaceKey, String appKey, String modelType,
                             String modelKey, String name, String description, String refKey,
                             String content, int version, Instant now) {
        this.tenantId = tenantId;
        this.workspaceKey = workspaceKey;
        this.appKey = appKey;
        this.modelType = modelType;
        this.modelKey = modelKey;
        this.name = name;
        this.description = description;
        this.refKey = refKey;
        this.content = content;
        this.version = version;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getTenantId() { return tenantId; }
    public String getWorkspaceKey() { return workspaceKey; }
    public String getAppKey() { return appKey; }
    public String getModelType() { return modelType; }
    public String getModelKey() { return modelKey; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getRefKey() { return refKey; }
    public String getContent() { return content; }
    public int getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public boolean isStarred() { return starred; }
    public void setName(String name) { this.name = name; }
    public void setWorkspaceKey(String workspaceKey) { this.workspaceKey = workspaceKey; }
    public void setAppKey(String appKey) { this.appKey = appKey; }
    public void setStarred(boolean starred) { this.starred = starred; }
    public String getLockedBy() { return lockedBy; }
    public void setLockedBy(String lockedBy) { this.lockedBy = lockedBy; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
