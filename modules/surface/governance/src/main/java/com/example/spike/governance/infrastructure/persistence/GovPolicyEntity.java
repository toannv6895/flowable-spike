package com.example.spike.governance.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "gov_policy")
public class GovPolicyEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name="tenant_id")
    private String tenantId;
    @Column(name="workspace_key")
    private String workspaceKey;
    @Column(name="app_key")
    private String appKey;
    @Column(name="approval_required")
    private boolean approvalRequired;
    @Column(name="git_remote_url", length=1000)
    private String gitRemoteUrl;
    @Column(name="git_branch")
    private String gitBranch;
    @Column(name="git_secret_ref", length=1000)
    private String gitSecretRef;
    @Column(name="git_provider", length=16)
    private String gitProvider;
    @Column(name="git_base_branch")
    private String gitBaseBranch;
    @Column(name="approver_users", length=2000)
    private String approverUsers;
    @Column(name="approver_groups", length=2000)
    private String approverGroups;
    @Column(name="updated_by")
    private String updatedBy;
    @Column(name="updated_at")
    private Instant updatedAt;
    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { this.tenantId=v; }
    public String getWorkspaceKey() { return workspaceKey; }
    public void setWorkspaceKey(String v) { this.workspaceKey=v; }
    public String getAppKey() { return appKey; }
    public void setAppKey(String v) { this.appKey=v; }
    public boolean getApprovalRequired() { return approvalRequired; }
    public void setApprovalRequired(boolean v) { this.approvalRequired=v; }
    public String getGitRemoteUrl() { return gitRemoteUrl; }
    public void setGitRemoteUrl(String v) { this.gitRemoteUrl=v; }
    public String getGitBranch() { return gitBranch; }
    public void setGitBranch(String v) { this.gitBranch=v; }
    public String getGitSecretRef() { return gitSecretRef; }
    public void setGitSecretRef(String v) { this.gitSecretRef=v; }
    public String getGitProvider() { return gitProvider; }
    public void setGitProvider(String v) { this.gitProvider=v; }
    public String getGitBaseBranch() { return gitBaseBranch; }
    public void setGitBaseBranch(String v) {
        this.gitBaseBranch=v;
    }
    public String getApproverUsers() { return approverUsers; }
    public void setApproverUsers(String v) { this.approverUsers=v; }
    public String getApproverGroups() { return approverGroups; }
    public void setApproverGroups(String v) { this.approverGroups=v; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String v) { this.updatedBy=v; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant v) { this.updatedAt=v; }
}
