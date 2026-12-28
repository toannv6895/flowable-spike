package com.example.spike.governance.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Once-only marker for the default-workspace designer/viewer seed
 * (SEC-3, 2026-12-28): one row per (tenant, workspace, app) means
 * the seed already ran (or pre-existing seed assignments were
 * adopted), so the boot backfill never resurrects assignments an
 * admin deleted. Same unique-key marker pattern as
 * identity_seen_user / record_template_install.
 */
@Entity
@Table(name = "gov_designer_seed")
public class GovDesignerSeedEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name="tenant_id")
    private String tenantId;
    @Column(name="workspace_key")
    private String workspaceKey;
    @Column(name="app_key")
    private String appKey;
    /** seeded | adopted-existing (GovernanceConstants). */
    @Column(name="source")
    private String source;
    @Column(name="created_at")
    private Instant createdAt;
    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { this.tenantId=v; }
    public String getWorkspaceKey() { return workspaceKey; }
    public void setWorkspaceKey(String v) { this.workspaceKey=v; }
    public String getAppKey() { return appKey; }
    public void setAppKey(String v) { this.appKey=v; }
    public String getSource() { return source; }
    public void setSource(String v) { this.source=v; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { this.createdAt=v; }
}
