package com.example.spike.search.infrastructure.persistence;

import java.time.Instant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Search index rebuild job row (Flyway V9). */
@Entity
@Table(name = "search_rebuild_job")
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
}
