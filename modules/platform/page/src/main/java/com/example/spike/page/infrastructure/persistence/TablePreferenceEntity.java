package com.example.spike.page.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Per-user datatable preference (column config + favorite views) for one
 * table component, unique per tenant + user + scope (page/form key) +
 * component id.
 */
@Entity
@Table(name = "table_preference",
        uniqueConstraints = @UniqueConstraint(columnNames = {
                "tenant_id", "user_id", "scope_key", "component_id"}))
public class TablePreferenceEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "user_id", nullable = false)
    private String userId;
    @Column(name = "scope_key", nullable = false)
    private String scopeKey;
    @Column(name = "component_id", nullable = false)
    private String componentId;
    @Column(name = "preference_json", length = 20000)
    private String preferenceJson;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public TablePreferenceEntity() {
    }

    public TablePreferenceEntity(String tenantId, String userId, String scopeKey,
                                 String componentId, String preferenceJson, Instant now) {
        this.tenantId = tenantId;
        this.userId = userId;
        this.scopeKey = scopeKey;
        this.componentId = componentId;
        this.preferenceJson = preferenceJson;
        this.updatedAt = now;
    }

    public void update(String preferenceJson, Instant now) {
        this.preferenceJson = preferenceJson;
        this.updatedAt = now;
    }

    public String getPreferenceJson() { return preferenceJson; }
    public String getScopeKey() { return scopeKey; }
    public String getComponentId() { return componentId; }
    public Instant getUpdatedAt() { return updatedAt; }
}
