package com.example.spike.governance.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * One cross-instance promotion package received by this
 * deployment (lát D, own-decision). The row is the idempotency
 * record (unique tenant + idempotency key), the approval queue
 * entry for approval-required environments, and the rollback
 * record: the received package and the pre-state captured
 * before apply are stored verbatim so a retry never re-applies
 * and a rollback restores exactly what was there. Status:
 * RECEIVED, PENDING_APPROVAL, APPLYING, APPLIED, PARTIAL,
 * FAILED, REJECTED, ROLLED_BACK, ROLLBACK_PARTIAL. No secret
 * value is ever stored here.
 */
@Entity
@Table(name = "gov_promotion_inbound")
public class GovPromotionInboundEntity {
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
    @Column(name="idempotency_key", length=128)
    private String idempotencyKey;
    @Column(name="package_id", length=64)
    private String packageId;
    @Column(name="package_hash", length=128)
    private String packageHash;
    @Column(name="snapshot_hash", length=128)
    private String snapshotHash;
    @Column(name="source_instance_id")
    private String sourceInstanceId;
    @Column(name="source_actor")
    private String sourceActor;
    @Column(name="reason", length=1024)
    private String reason;
    @Column(name="status", length=32)
    private String status;
    @Column(name="package_json", length=16000000)
    private String packageJson;
    @Column(name="pre_state_json", length=16000000)
    private String preStateJson;
    @Column(name="result_json", length=2000000)
    private String resultJson;
    @Column(name="rollback_result_json", length=2000000)
    private String rollbackResultJson;
    @Column(name="decided_by")
    private String decidedBy;
    @Column(name="decision_reason", length=1024)
    private String decisionReason;
    @Column(name="created_at")
    private Instant createdAt;
    @Column(name="updated_at")
    private Instant updatedAt;

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { this.tenantId=v; }
    public String getWorkspaceKey() { return workspaceKey; }
    public void setWorkspaceKey(String v) { this.workspaceKey=v; }
    public String getAppKey() { return appKey; }
    public void setAppKey(String v) { this.appKey=v; }
    public String getEnvKey() { return envKey; }
    public void setEnvKey(String v) { this.envKey=v; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String v) {
        this.idempotencyKey=v;
    }
    public String getPackageId() { return packageId; }
    public void setPackageId(String v) { this.packageId=v; }
    public String getPackageHash() { return packageHash; }
    public void setPackageHash(String v) { this.packageHash=v; }
    public String getSnapshotHash() { return snapshotHash; }
    public void setSnapshotHash(String v) { this.snapshotHash=v; }
    public String getSourceInstanceId() {
        return sourceInstanceId;
    }
    public void setSourceInstanceId(String v) {
        this.sourceInstanceId=v;
    }
    public String getSourceActor() { return sourceActor; }
    public void setSourceActor(String v) { this.sourceActor=v; }
    public String getReason() { return reason; }
    public void setReason(String v) { this.reason=v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { this.status=v; }
    public String getPackageJson() { return packageJson; }
    public void setPackageJson(String v) { this.packageJson=v; }
    public String getPreStateJson() { return preStateJson; }
    public void setPreStateJson(String v) { this.preStateJson=v; }
    public String getResultJson() { return resultJson; }
    public void setResultJson(String v) { this.resultJson=v; }
    public String getRollbackResultJson() {
        return rollbackResultJson;
    }
    public void setRollbackResultJson(String v) {
        this.rollbackResultJson=v;
    }
    public String getDecidedBy() { return decidedBy; }
    public void setDecidedBy(String v) { this.decidedBy=v; }
    public String getDecisionReason() { return decisionReason; }
    public void setDecisionReason(String v) {
        this.decisionReason=v;
    }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { this.createdAt=v; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant v) { this.updatedAt=v; }
}
