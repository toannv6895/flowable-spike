package com.example.spike.governance.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "gov_approval")
public class GovApprovalEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name="tenant_id")
    private String tenantId;
    @Column(name="workspace_key")
    private String workspaceKey;
    @Column(name="app_key")
    private String appKey;
    @Column(name="requester")
    private String requester;
    @Column(name="status")
    private String status;
    @Column(name="reason", length=2000)
    private String reason;
    @Column(name="decision_reason", length=2000)
    private String decisionReason;
    @Column(name="decided_by")
    private String decidedBy;
    @Column(name="snapshot_json", length=4000000)
    private String snapshotJson;
    @Column(name="diff_json", length=2000000)
    private String diffJson;
    @Column(name="package_version")
    private Integer packageVersion;
    @Column(name="created_at")
    private Instant createdAt;
    @Column(name="decided_at")
    private Instant decidedAt;
    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { this.tenantId=v; }
    public String getWorkspaceKey() { return workspaceKey; }
    public void setWorkspaceKey(String v) { this.workspaceKey=v; }
    public String getAppKey() { return appKey; }
    public void setAppKey(String v) { this.appKey=v; }
    public String getRequester() { return requester; }
    public void setRequester(String v) { this.requester=v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { this.status=v; }
    public String getReason() { return reason; }
    public void setReason(String v) { this.reason=v; }
    public String getDecisionReason() { return decisionReason; }
    public void setDecisionReason(String v) { this.decisionReason=v; }
    public String getDecidedBy() { return decidedBy; }
    public void setDecidedBy(String v) { this.decidedBy=v; }
    public String getSnapshotJson() { return snapshotJson; }
    public void setSnapshotJson(String v) { this.snapshotJson=v; }
    public String getDiffJson() { return diffJson; }
    public void setDiffJson(String v) { this.diffJson=v; }
    public Integer getPackageVersion() { return packageVersion; }
    public void setPackageVersion(Integer v) { this.packageVersion=v; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { this.createdAt=v; }
    public Instant getDecidedAt() { return decidedAt; }
    public void setDecidedAt(Instant v) { this.decidedAt=v; }
}
