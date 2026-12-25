package com.example.spike.design.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** Một version typed contract của model BPMN/CMMN/DMN. */
@Entity
@Table(name = "typed_contract",
        uniqueConstraints = @UniqueConstraint(columnNames = {
                "tenant_id", "model_type", "model_key",
                "contract_version"}))
public class TypedContractEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "model_type", nullable = false, length = 16)
    private String modelType;
    @Column(name = "model_key", nullable = false)
    private String modelKey;
    @Column(name = "contract_version", nullable = false)
    private int contractVersion;
    @Column(name = "model_version", nullable = false)
    private int modelVersion;
    @Column(name = "content_hash", nullable = false, length = 64)
    private String contentHash;
    @Column(name = "definition_json", nullable = false,
            columnDefinition = "text")
    private String definitionJson;
    @Column(name = "updated_by")
    private String updatedBy;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public TypedContractEntity() {
    }

    public TypedContractEntity(String tenantId, String modelType,
                               String modelKey, int contractVersion,
                               int modelVersion, String contentHash,
                               String definitionJson,
                               String updatedBy, Instant updatedAt) {
        this.tenantId = tenantId;
        this.modelType = modelType;
        this.modelKey = modelKey;
        this.contractVersion = contractVersion;
        this.modelVersion = modelVersion;
        this.contentHash = contentHash;
        this.definitionJson = definitionJson;
        this.updatedBy = updatedBy;
        this.updatedAt = updatedAt;
    }

    public String getTenantId() { return tenantId; }
    public String getModelType() { return modelType; }
    public String getModelKey() { return modelKey; }
    public int getContractVersion() { return contractVersion; }
    public int getModelVersion() { return modelVersion; }
    public String getContentHash() { return contentHash; }
    public String getDefinitionJson() { return definitionJson; }
    public String getUpdatedBy() { return updatedBy; }
    public Instant getUpdatedAt() { return updatedAt; }
}
