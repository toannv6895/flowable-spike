package com.example.spike.design.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * One deployed app-package version: the snapshot manifest (JSON) of
 * every model in the app at deploy time, including each definition's
 * snapshot content so a rollback can redeploy exactly that version.
 * Unique per tenant + workspace + app + package version.
 */
@Entity
@Table(name = "design_package",
        uniqueConstraints = @UniqueConstraint(columnNames = {
                "tenant_id", "workspace_key", "app_key", "version"}))
public class DesignPackageEntity {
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
    private int version;
    @Column(nullable = false)
    private String status;
    @Column(name = "manifest_json", length = 10000000, nullable = false)
    private String manifestJson;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public DesignPackageEntity() {
    }

    public DesignPackageEntity(String tenantId, String workspaceKey, String appKey,
                               int version, String status, String manifestJson,
                               Instant now) {
        this.tenantId = tenantId;
        this.workspaceKey = workspaceKey;
        this.appKey = appKey;
        this.version = version;
        this.status = status;
        this.manifestJson = manifestJson;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getTenantId() { return tenantId; }
    public String getWorkspaceKey() { return workspaceKey; }
    public String getAppKey() { return appKey; }
    public int getVersion() { return version; }
    public String getStatus() { return status; }
    public String getManifestJson() { return manifestJson; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
