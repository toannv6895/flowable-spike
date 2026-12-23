package com.example.spike.engineshared.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Edit lock on one modeling definition: at most one row per
 * tenant/type/key, held by {@code owner} until {@code expiresAt}
 * (5-minute TTL, refreshed by re-acquiring as the same owner).
 */
@Entity
@Table(name = "modeling_lock",
        uniqueConstraints = @UniqueConstraint(
                columnNames = {"tenant_id", "model_type", "definition_key"}))
public class ModelingLockEntity {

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
    private String owner;

    @Column(name = "acquired_at", nullable = false)
    private Instant acquiredAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    public ModelingLockEntity() {
    }

    public ModelingLockEntity(String tenantId, String modelType, String definitionKey,
                              String owner, Instant acquiredAt, Instant expiresAt) {
        this.tenantId = tenantId;
        this.modelType = modelType;
        this.definitionKey = definitionKey;
        this.owner = owner;
        this.acquiredAt = acquiredAt;
        this.expiresAt = expiresAt;
    }

    /** Takes (or refreshes) the lock for {@code owner} starting at {@code now}. */
    public void acquire(String owner, Instant now, Instant expiresAt) {
        this.owner = owner;
        this.acquiredAt = now;
        this.expiresAt = expiresAt;
    }

    public boolean isExpired(Instant now) {
        return !expiresAt.isAfter(now);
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

    public String getOwner() {
        return owner;
    }

    public Instant getAcquiredAt() {
        return acquiredAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
