package com.example.spike.content.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * A deployed template model version (DOC-09). {@code variationsJson}
 * carries the observed Enterprise shape: a list of
 * {@code {templateFileResourceId, templateResourceType, fileName,
 * country, language}}; the variation bytes live in the shared file
 * storage. Delete is soft so a removed seed is not re-seeded.
 */
@Entity
@Table(name = "template_definition", uniqueConstraints = @UniqueConstraint(
        columnNames = {"tenant_id", "template_key", "version"}))
public class TemplateDefinitionEntity {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "template_key", nullable = false)
    private String templateKey;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "template_type", nullable = false)
    private String templateType;

    @Column(name = "variation_content_type", nullable = false)
    private String variationContentType;

    @Lob
    @Column(name = "variations_json", nullable = false)
    private String variationsJson;

    @Column(name = "deleted", nullable = false)
    private boolean deleted;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public TemplateDefinitionEntity() {
    }

    public TemplateDefinitionEntity(String id, String tenantId, String templateKey,
                                    String name, int version, String templateType,
                                    String variationContentType,
                                    String variationsJson, Instant now) {
        this.id = id;
        this.tenantId = tenantId;
        this.templateKey = templateKey;
        this.name = name;
        this.version = version;
        this.templateType = templateType;
        this.variationContentType = variationContentType;
        this.variationsJson = variationsJson;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getTemplateKey() { return templateKey; }
    public String getName() { return name; }
    public int getVersion() { return version; }
    public String getTemplateType() { return templateType; }
    public String getVariationContentType() { return variationContentType; }
    public String getVariationsJson() { return variationsJson; }
    public boolean isDeleted() { return deleted; }
    public void setDeleted(boolean deleted) { this.deleted = deleted; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
