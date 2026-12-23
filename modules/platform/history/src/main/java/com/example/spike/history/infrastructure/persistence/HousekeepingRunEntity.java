package com.example.spike.history.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** One housekeeping run (manual or scheduled), monitor surface. */
@Entity
@Table(name = "housekeeping_run", indexes = {
        @Index(name = "idx_housekeeping_run_tenant_time",
                columnList = "tenant_id,started_at")})
public class HousekeepingRunEntity {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    /** manual | scheduled. */
    @Column(name = "trigger_type", nullable = false)
    private String triggerType;

    @Column(name = "dry_run", nullable = false)
    private boolean dryRun;

    @Column(name = "retention_days", nullable = false)
    private int retentionDays;

    @Column(nullable = false)
    private Instant cutoff;

    /** RUNNING | COMPLETED | FAILED | STOPPED. */
    @Column(nullable = false)
    private String status;

    @Column(name = "started_by")
    private String startedBy;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "process_instances", nullable = false)
    private long processInstances;

    @Column(name = "case_instances", nullable = false)
    private long caseInstances;

    @Column(name = "audit_rows", nullable = false)
    private long auditRows;

    @Column(name = "document_rows", nullable = false)
    private long documentRows;

    @Column(name = "comment_rows", nullable = false)
    private long commentRows;

    @Column(name = "index_rows", nullable = false)
    private long indexRows;

    @Column(name = "decision_rows", nullable = false)
    private long decisionRows;

    /** True when more eligible instances remain after this run. */
    @Column(nullable = false)
    private boolean truncated;

    @Column(name = "error_message", length = 2000)
    private String errorMessage;

    /** Wizard run name (manual runs) [docs]. */
    @Column(name = "run_name", length = 255)
    private String name;

    /** all | process | case (manual-run filter). */
    @Column(name = "scope_type", length = 32)
    private String scopeType;

    @Column(name = "definition_key", length = 255)
    private String definitionKey;

    @Column(name = "batch_size")
    private Integer batchSize;

    public HousekeepingRunEntity() {
    }

    public String getId() { return id; }
    public void setId(String v) { id = v; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getTriggerType() { return triggerType; }
    public void setTriggerType(String v) { triggerType = v; }
    public boolean isDryRun() { return dryRun; }
    public void setDryRun(boolean v) { dryRun = v; }
    public int getRetentionDays() { return retentionDays; }
    public void setRetentionDays(int v) { retentionDays = v; }
    public Instant getCutoff() { return cutoff; }
    public void setCutoff(Instant v) { cutoff = v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { status = v; }
    public String getStartedBy() { return startedBy; }
    public void setStartedBy(String v) { startedBy = v; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant v) { startedAt = v; }
    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant v) { finishedAt = v; }
    public long getProcessInstances() { return processInstances; }
    public void setProcessInstances(long v) { processInstances = v; }
    public long getCaseInstances() { return caseInstances; }
    public void setCaseInstances(long v) { caseInstances = v; }
    public long getAuditRows() { return auditRows; }
    public void setAuditRows(long v) { auditRows = v; }
    public long getDocumentRows() { return documentRows; }
    public void setDocumentRows(long v) { documentRows = v; }
    public long getCommentRows() { return commentRows; }
    public void setCommentRows(long v) { commentRows = v; }
    public long getIndexRows() { return indexRows; }
    public void setIndexRows(long v) { indexRows = v; }
    public long getDecisionRows() { return decisionRows; }
    public void setDecisionRows(long v) { decisionRows = v; }
    public boolean isTruncated() { return truncated; }
    public void setTruncated(boolean v) { truncated = v; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String v) { errorMessage = v; }
    public String getName() { return name; }
    public void setName(String v) { name = v; }
    public String getScopeType() { return scopeType; }
    public void setScopeType(String v) { scopeType = v; }
    public String getDefinitionKey() { return definitionKey; }
    public void setDefinitionKey(String v) { definitionKey = v; }
    public Integer getBatchSize() { return batchSize; }
    public void setBatchSize(Integer v) { batchSize = v; }
}
