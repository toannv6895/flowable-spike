package com.example.spike.governance.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * One promotion of a git commit snapshot into an environment
 * of this deployment (design 2026-12-24 §4.1/§4.4). The row is
 * the traceability record: environment, commit, snapshot hash,
 * outcome and actor. Cross-instance promotion goes through git
 * PR merge + pull at the target instance, never through here.
 */
@Entity
@Table(name = "gov_promotion")
public class GovPromotionEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name="tenant_id")
    private String tenantId;
    @Column(name="workspace_key")
    private String workspaceKey;
    @Column(name="app_key")
    private String appKey;
    @Column(name="env_key")
    private String envKey;
    @Column(name="commit_sha", length=64)
    private String commitSha;
    @Column(name="snapshot_hash", length=128)
    private String snapshotHash;
    @Column(name="status", length=16)
    private String status;
    @Column(name="actor")
    private String actor;
    @Column(name="reason", length=1024)
    private String reason;
    @Column(name="created_at")
    private Instant createdAt;

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { this.tenantId=v; }
    public String getWorkspaceKey() { return workspaceKey; }
    public void setWorkspaceKey(String v) { this.workspaceKey=v; }
    public String getAppKey() { return appKey; }
    public void setAppKey(String v) { this.appKey=v; }
    public String getEnvKey() { return envKey; }
    public void setEnvKey(String v) { this.envKey=v; }
    public String getCommitSha() { return commitSha; }
    public void setCommitSha(String v) { this.commitSha=v; }
    public String getSnapshotHash() { return snapshotHash; }
    public void setSnapshotHash(String v) { this.snapshotHash=v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { this.status=v; }
    public String getActor() { return actor; }
    public void setActor(String v) { this.actor=v; }
    public String getReason() { return reason; }
    public void setReason(String v) { this.reason=v; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { this.createdAt=v; }
}
