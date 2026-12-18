package com.example.spike.content.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * A deployed document/content definition (content type). This batch only
 * seeds the three defaults per tenant (contract/general/policy); the
 * Design editor for document models is DOC-04, later.
 */
@Entity
@Table(name = "content_definition", uniqueConstraints = @UniqueConstraint(
        columnNames = {"tenant_id", "definition_key", "version"}))
public class ContentDefinitionEntity {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "definition_key", nullable = false)
    private String definitionKey;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "metadata_form_key")
    private String metadataFormKey;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public ContentDefinitionEntity() {
    }

    public ContentDefinitionEntity(String id, String tenantId, String definitionKey,
                                   String name, int version, Instant now) {
        this.id = id;
        this.tenantId = tenantId;
        this.definitionKey = definitionKey;
        this.name = name;
        this.version = version;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getDefinitionKey() { return definitionKey; }
    public String getName() { return name; }
    public int getVersion() { return version; }
    public String getMetadataFormKey() { return metadataFormKey; }
    public void setMetadataFormKey(String metadataFormKey) {
        this.metadataFormKey = metadataFormKey;
    }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
