package com.example.spike.design.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** Consumer ghim binding vào typed contract của provider. */
@Entity
@Table(name = "typed_contract_pin",
        uniqueConstraints = @UniqueConstraint(columnNames = {
                "tenant_id", "consumer_type", "consumer_key",
                "provider_type", "provider_key"}))
public class TypedContractPinEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "consumer_type", nullable = false, length = 16)
    private String consumerType;
    @Column(name = "consumer_key", nullable = false)
    private String consumerKey;
    @Column(name = "provider_type", nullable = false, length = 16)
    private String providerType;
    @Column(name = "provider_key", nullable = false)
    private String providerKey;
    @Column(name = "binding_mode", nullable = false, length = 16)
    private String bindingMode;
    @Column(name = "pinned_contract_version")
    private Integer pinnedContractVersion;
    @Column(name = "created_by")
    private String createdBy;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public TypedContractPinEntity() {
    }

    public TypedContractPinEntity(String tenantId,
                                  String consumerType,
                                  String consumerKey,
                                  String providerType,
                                  String providerKey,
                                  String bindingMode,
                                  Integer pinnedContractVersion,
                                  String createdBy, Instant updatedAt) {
        this.tenantId = tenantId;
        this.consumerType = consumerType;
        this.consumerKey = consumerKey;
        this.providerType = providerType;
        this.providerKey = providerKey;
        this.bindingMode = bindingMode;
        this.pinnedContractVersion = pinnedContractVersion;
        this.createdBy = createdBy;
        this.updatedAt = updatedAt;
    }

    public void update(String bindingMode,
                       Integer pinnedContractVersion,
                       String createdBy, Instant updatedAt) {
        this.bindingMode = bindingMode;
        this.pinnedContractVersion = pinnedContractVersion;
        this.createdBy = createdBy;
        this.updatedAt = updatedAt;
    }

    public String getTenantId() { return tenantId; }
    public String getConsumerType() { return consumerType; }
    public String getConsumerKey() { return consumerKey; }
    public String getProviderType() { return providerType; }
    public String getProviderKey() { return providerKey; }
    public String getBindingMode() { return bindingMode; }
    public Integer getPinnedContractVersion() {
        return pinnedContractVersion;
    }
    public String getCreatedBy() { return createdBy; }
    public Instant getUpdatedAt() { return updatedAt; }
}
