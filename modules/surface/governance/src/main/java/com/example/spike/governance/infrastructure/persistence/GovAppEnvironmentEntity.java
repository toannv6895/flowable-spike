package com.example.spike.governance.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/**
 * One deployment environment of an app in this deployment
 * (design 2026-12-24 §4.1/§4.4): its own git remote/branch/base/
 * provider/secret reference and approval rule. The secret is a
 * reference only; {@code production} forces
 * {@code approvalRequired} at the service layer. Cross-instance
 * promotion (lát D) adds a nullable direct target (base URL +
 * secret reference) and an inbound switch + secret reference,
 * both off/unset by default.
 */
@Entity
@Table(name = "gov_app_environment")
@IdClass(GovAppEnvironmentEntity.Key.class)
public class GovAppEnvironmentEntity {

    public static class Key implements Serializable {
        public String tenantId;
        public String workspaceKey;
        public String appKey;
        public String envKey;

        public Key() {
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key
                    && Objects.equals(tenantId, key.tenantId)
                    && Objects.equals(workspaceKey,
                            key.workspaceKey)
                    && Objects.equals(appKey, key.appKey)
                    && Objects.equals(envKey, key.envKey);
        }

        @Override
        public int hashCode() {
            return Objects.hash(tenantId, workspaceKey, appKey,
                    envKey);
        }
    }

    @Id @Column(name="tenant_id")
    private String tenantId;
    @Id @Column(name="workspace_key")
    private String workspaceKey;
    @Id @Column(name="app_key")
    private String appKey;
    @Id @Column(name="env_key")
    private String envKey;
    @Column(name="display_name")
    private String displayName;
    @Column(name="git_remote_url", length=2048)
    private String gitRemoteUrl;
    @Column(name="git_branch")
    private String gitBranch;
    @Column(name="git_base_branch")
    private String gitBaseBranch;
    @Column(name="git_provider", length=16)
    private String gitProvider;
    @Column(name="git_secret_ref", length=512)
    private String gitSecretRef;
    @Column(name="approval_required")
    private boolean approvalRequired;
    @Column(name="production")
    private boolean production;
    @Column(name="target_base_url", length=2048)
    private String targetBaseUrl;
    @Column(name="target_secret_ref", length=512)
    private String targetSecretRef;
    @Column(name="inbound_enabled")
    private boolean inboundEnabled;
    @Column(name="inbound_secret_ref", length=512)
    private String inboundSecretRef;
    @Column(name="version")
    private long version;
    @Column(name="updated_by")
    private String updatedBy;
    @Column(name="updated_at")
    private Instant updatedAt;

    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { this.tenantId=v; }
    public String getWorkspaceKey() { return workspaceKey; }
    public void setWorkspaceKey(String v) { this.workspaceKey=v; }
    public String getAppKey() { return appKey; }
    public void setAppKey(String v) { this.appKey=v; }
    public String getEnvKey() { return envKey; }
    public void setEnvKey(String v) { this.envKey=v; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String v) { this.displayName=v; }
    public String getGitRemoteUrl() { return gitRemoteUrl; }
    public void setGitRemoteUrl(String v) { this.gitRemoteUrl=v; }
    public String getGitBranch() { return gitBranch; }
    public void setGitBranch(String v) { this.gitBranch=v; }
    public String getGitBaseBranch() { return gitBaseBranch; }
    public void setGitBaseBranch(String v) {
        this.gitBaseBranch=v;
    }
    public String getGitProvider() { return gitProvider; }
    public void setGitProvider(String v) { this.gitProvider=v; }
    public String getGitSecretRef() { return gitSecretRef; }
    public void setGitSecretRef(String v) { this.gitSecretRef=v; }
    public boolean isApprovalRequired() {
        return approvalRequired;
    }
    public void setApprovalRequired(boolean v) {
        this.approvalRequired=v;
    }
    public boolean isProduction() { return production; }
    public void setProduction(boolean v) { this.production=v; }
    public String getTargetBaseUrl() { return targetBaseUrl; }
    public void setTargetBaseUrl(String v) {
        this.targetBaseUrl=v;
    }
    public String getTargetSecretRef() {
        return targetSecretRef;
    }
    public void setTargetSecretRef(String v) {
        this.targetSecretRef=v;
    }
    public boolean isInboundEnabled() { return inboundEnabled; }
    public void setInboundEnabled(boolean v) {
        this.inboundEnabled=v;
    }
    public String getInboundSecretRef() {
        return inboundSecretRef;
    }
    public void setInboundSecretRef(String v) {
        this.inboundSecretRef=v;
    }
    public long getVersion() { return version; }
    public void setVersion(long v) { this.version=v; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String v) { this.updatedBy=v; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant v) { this.updatedAt=v; }
}
