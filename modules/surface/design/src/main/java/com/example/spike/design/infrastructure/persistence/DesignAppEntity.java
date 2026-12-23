package com.example.spike.design.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** One version of a design app (a package of models), unique per tenant + key + version. */
@Entity
@Table(name = "design_app",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "app_key", "version"}))
public class DesignAppEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "workspace_key", nullable = false)
    private String workspaceKey;
    @Column(name = "app_key", nullable = false)
    private String appKey;
    @Column(nullable = false)
    private String name;
    @Column(length = 2000)
    private String description;
    @Column(nullable = false)
    private int version;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public DesignAppEntity() {
    }

    public DesignAppEntity(String tenantId, String workspaceKey, String appKey, String name,
                           String description, int version, Instant now) {
        this.tenantId = tenantId;
        this.workspaceKey = workspaceKey;
        this.appKey = appKey;
        this.name = name;
        this.description = description;
        this.version = version;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getTenantId() { return tenantId; }
    public String getWorkspaceKey() { return workspaceKey; }
    public String getAppKey() { return appKey; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public int getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
