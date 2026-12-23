package com.example.spike.search.infrastructure.persistence;

import java.time.Instant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** Search index job row (Flyway V9, claim/dirty V30). */
@Entity
// Unique claim_key is the cross-node rebuild lock (V30 index in
// postgres; this constraint lets the dev profile, where Flyway is
// off and Hibernate owns DDL, enforce the same claim).
@Table(name = "search_rebuild_job", uniqueConstraints =
        @UniqueConstraint(name = "uq_search_rebuild_claim",
                columnNames = "claim_key"))
public class SearchRebuildJobEntity {
    @Id
    @Column(name = "id", nullable = false)
    private String id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "status", nullable = false)
    private String status;
    @Column(name = "case_count", nullable = false)
    private long caseCount;
    @Column(name = "process_count", nullable = false)
    private long processCount;
    @Column(name = "task_count", nullable = false)
    private long taskCount;
    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;
    @Column(name = "started_at", nullable = false)
    private Instant startedAt;
    @Column(name = "finished_at")
    private Instant finishedAt;
    @Column(name = "kind", nullable = false)
    private String kind = "full";
    @Column(name = "phase")
    private String phase;
    @Column(name = "heartbeat_at")
    private Instant heartbeatAt;
    /** Tenant id exactly while this job holds the index claim. */
    @Column(name = "claim_key")
    private String claimKey;
    @Column(name = "scope_type")
    private String scopeType;
    @Column(name = "scope_definition_key")
    private String scopeDefinitionKey;
    @Column(name = "purged_count", nullable = false)
    private long purgedCount;

    public SearchRebuildJobEntity() {
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public long getCaseCount() { return caseCount; }
    public void setCaseCount(long caseCount) { this.caseCount = caseCount; }
    public long getProcessCount() { return processCount; }
    public void setProcessCount(long processCount) { this.processCount = processCount; }
    public long getTaskCount() { return taskCount; }
    public void setTaskCount(long taskCount) { this.taskCount = taskCount; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant finishedAt) { this.finishedAt = finishedAt; }
    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public String getPhase() { return phase; }
    public void setPhase(String phase) { this.phase = phase; }
    public Instant getHeartbeatAt() { return heartbeatAt; }
    public void setHeartbeatAt(Instant heartbeatAt) { this.heartbeatAt = heartbeatAt; }
    public String getClaimKey() { return claimKey; }
    public void setClaimKey(String claimKey) { this.claimKey = claimKey; }
    public String getScopeType() { return scopeType; }
    public void setScopeType(String scopeType) { this.scopeType = scopeType; }
    public String getScopeDefinitionKey() { return scopeDefinitionKey; }
    public void setScopeDefinitionKey(String scopeDefinitionKey) { this.scopeDefinitionKey = scopeDefinitionKey; }
    public long getPurgedCount() { return purgedCount; }
    public void setPurgedCount(long purgedCount) { this.purgedCount = purgedCount; }
}
