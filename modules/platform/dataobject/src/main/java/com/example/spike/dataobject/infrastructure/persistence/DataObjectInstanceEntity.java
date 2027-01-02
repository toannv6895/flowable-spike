package com.example.spike.dataobject.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "do_instance")
public class DataObjectInstanceEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "definition_key", nullable = false)
    private String definitionKey;

    @Column(name = "external_id")
    private String externalId;

    @Column(name = "business_key")
    private String businessKey;

    @Column(name = "data_json", nullable = false, length = 100000)
    private String dataJson;

    /** Q2 S3: JPA optimistic lock; Hibernate increments on flush and
     *  checks the loaded version in UPDATE/DELETE WHERE, so a
     *  concurrent writer loses with OptimisticLockException instead
     *  of silently overwriting (check-then-write race closed). */
    @Version
    @Column(nullable = false)
    private int version = 1;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    @Column(nullable = false)
    private Instant updatedAt = Instant.now();

    private String createdBy;
    private String updatedBy;

    public DataObjectInstanceEntity() {
    }

    public DataObjectInstanceEntity(String tenantId, String definitionKey, String externalId,
                                    String businessKey, String dataJson, String actor) {
        this.tenantId = tenantId;
        this.definitionKey = definitionKey;
        this.externalId = externalId;
        this.businessKey = businessKey;
        this.dataJson = dataJson;
        this.createdBy = actor;
        this.updatedBy = actor;
    }

    public void update(String externalId, String businessKey, String dataJson, String actor) {
        this.externalId = externalId;
        this.businessKey = businessKey;
        this.dataJson = dataJson;
        this.updatedAt = Instant.now();
        this.updatedBy = actor;
    }

    /** Ghi lại nguyên trạng khi rollback cắt chuyển (lát E): version
     *  và mốc tạo gốc được khôi phục, không tăng version như update. */
    public void restore(String externalId, String businessKey, String dataJson,
                        int version, java.time.Instant createdAt, String createdBy,
                        java.time.Instant updatedAt, String updatedBy) {
        this.externalId = externalId;
        this.businessKey = businessKey;
        this.dataJson = dataJson;
        this.version = version;
        this.createdAt = createdAt;
        this.createdBy = createdBy;
        this.updatedAt = updatedAt;
        this.updatedBy = updatedBy;
    }

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getDefinitionKey() { return definitionKey; }
    public String getExternalId() { return externalId; }
    public String getBusinessKey() { return businessKey; }
    public String getDataJson() { return dataJson; }
    public int getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public String getCreatedBy() { return createdBy; }
    public String getUpdatedBy() { return updatedBy; }
}
