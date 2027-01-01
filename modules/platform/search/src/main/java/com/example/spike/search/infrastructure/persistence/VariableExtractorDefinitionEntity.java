package com.example.spike.search.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * One deployed variable-extractor model version (B2). Created by
 * BE-A because the B1 entity did not exist yet when B2 started;
 * BE-B owns the Flyway migration for table
 * {@code variable_extractor_definition} and must mirror these
 * columns instead of creating a second entity. {@code contentJson}
 * keeps the documented shape verbatim; unknown fields round-trip.
 * Delete is soft so version history (and scrub bookkeeping) stays.
 */
@Entity
@Table(name = "variable_extractor_definition",
        uniqueConstraints = @UniqueConstraint(columnNames = {
                "tenant_id", "extractor_key", "version"}))
public class VariableExtractorDefinitionEntity {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "extractor_key", nullable = false)
    private String extractorKey;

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

    public VariableExtractorDefinitionEntity() {
    }

    public VariableExtractorDefinitionEntity(String id,
                                             String tenantId,
                                             String extractorKey,
                                             String name, int version,
                                             String contentJson,
                                             Instant now) {
        this.id = id;
        this.tenantId = tenantId;
        this.extractorKey = extractorKey;
        this.name = name;
        this.version = version;
        this.contentJson = contentJson;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getExtractorKey() { return extractorKey; }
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
