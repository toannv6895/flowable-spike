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
 * outcome and actor. Channel GIT is the commit restore above;
 * channel DIRECT (lát D) is a package sent to another instance,
 * with the exact package stored so a retry after a timeout
 * resends byte-identical content under the same idempotency
 * key. The git PR channel stays available beside it.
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
    @Column(name="status", length=32)
    private String status;
    @Column(name="channel", length=16)
    private String channel;
    @Column(name="target_base_url", length=2048)
    private String targetBaseUrl;
    @Column(name="idempotency_key", length=128)
    private String idempotencyKey;
    @Column(name="package_hash", length=128)
    private String packageHash;
    @Column(name="remote_status", length=32)
    private String remoteStatus;
    @Column(name="package_json", length=16000000)
    private String packageJson;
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
    public String getChannel() { return channel; }
    public void setChannel(String v) { this.channel=v; }
    public String getTargetBaseUrl() { return targetBaseUrl; }
    public void setTargetBaseUrl(String v) {
        this.targetBaseUrl=v;
    }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String v) {
        this.idempotencyKey=v;
    }
    public String getPackageHash() { return packageHash; }
    public void setPackageHash(String v) { this.packageHash=v; }
    public String getRemoteStatus() { return remoteStatus; }
    public void setRemoteStatus(String v) {
        this.remoteStatus=v;
    }
    public String getPackageJson() { return packageJson; }
    public void setPackageJson(String v) { this.packageJson=v; }
    public String getActor() { return actor; }
    public void setActor(String v) { this.actor=v; }
    public String getReason() { return reason; }
    public void setReason(String v) { this.reason=v; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { this.createdAt=v; }
}
