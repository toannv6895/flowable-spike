package com.example.spike.modeltypes3.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

/**
 * One deployed model version (đợt 3). {@code contentJson} keeps the
 * model shape verbatim; unknown fields round-trip. Delete is soft so
 * a removed seed is not re-seeded.
 */
@MappedSuperclass
public abstract class VersionedModelEntity {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "model_key", nullable = false)
    private String modelKey;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "content_json", nullable = false,
            columnDefinition = "text")
    private String contentJson;

    @Column(name = "deleted", nullable = false)
    private boolean deleted;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected VersionedModelEntity() {
    }

    protected VersionedModelEntity(String id, String tenantId,
            String modelKey, String name, int version,
            String contentJson, Instant now) {
        this.id = id;
        this.tenantId = tenantId;
        this.modelKey = modelKey;
        this.name = name;
        this.version = version;
        this.contentJson = contentJson;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getModelKey() { return modelKey; }
    public String getName() { return name; }
    public int getVersion() { return version; }
    public String getContentJson() { return contentJson; }
    public boolean isDeleted() { return deleted; }
    public void setDeleted(boolean deleted) { this.deleted = deleted; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
