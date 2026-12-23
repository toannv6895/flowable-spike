package com.example.spike.engineshared.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** One saved version of a modeling definition; every save inserts a new row. */
@Entity
@Table(name = "modeling_definition",
        uniqueConstraints = @UniqueConstraint(
                columnNames = {"tenant_id", "model_type", "definition_key", "version"}))
public class ModelingDefinitionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "model_type", nullable = false)
    private String modelType;

    @Column(name = "definition_key", nullable = false)
    private String definitionKey;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private int version;

    @Column(name = "content_json", length = 2000000)
    private String contentJson;

    @Column(name = "xml", length = 2000000)
    private String xml;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public ModelingDefinitionEntity() {
    }

    public ModelingDefinitionEntity(String tenantId, String modelType, String definitionKey,
                                    String name, int version, String contentJson, String xml,
                                    Instant updatedAt) {
        this.tenantId = tenantId;
        this.modelType = modelType;
        this.definitionKey = definitionKey;
        this.name = name;
        this.version = version;
        this.contentJson = contentJson;
        this.xml = xml;
        this.updatedAt = updatedAt;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getModelType() {
        return modelType;
    }

    public String getDefinitionKey() {
        return definitionKey;
    }

    public String getName() {
        return name;
    }

    public int getVersion() {
        return version;
    }

    public String getContentJson() {
        return contentJson;
    }

    public String getXml() {
        return xml;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
