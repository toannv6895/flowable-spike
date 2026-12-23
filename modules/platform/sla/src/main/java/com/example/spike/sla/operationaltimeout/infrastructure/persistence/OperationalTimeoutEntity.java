package com.example.spike.sla.operationaltimeout.infrastructure.persistence;

import java.time.Instant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;

/**
 * One operational-timeout job (machine/service task), tracked
 * independently of human SLA instances. Deadlines are materialised
 * columns so the timeout scan is an indexed range check, and
 * {@code version} is the optimistic-lock token callers may echo back
 * as {@code expectedVersion} for fail-closed writes.
 */
@Entity
@Table(name = "sla_operational_timeout",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_sla_operational_timeout_tenant_job",
                columnNames = {"tenant_id", "job_key"}),
        indexes = {
                @Index(name = "idx_sla_op_timeout_tenant_state",
                        columnList = "tenant_id, state"),
                @Index(name = "idx_sla_op_timeout_deadlines",
                        columnList = "state, start_deadline, "
                                + "close_deadline, heartbeat_deadline, "
                                + "next_retry_at")})
public class OperationalTimeoutEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;
    @Column(name = "job_key", nullable = false, length = 128)
    private String jobKey;
    @Column(name = "service_key", length = 128)
    private String serviceKey;
    @Column(name = "operation_key", length = 128)
    private String operationKey;
    @Column(name = "scope_type", length = 32)
    private String scopeType;
    @Column(name = "scope_id", length = 128)
    private String scopeId;
    @Column(nullable = false, length = 32)
    private String state;
    @Column(nullable = false)
    private int attempt;
    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;
    @Column(name = "schedule_to_start_seconds", nullable = false)
    private long scheduleToStartSeconds;
    @Column(name = "start_to_close_seconds", nullable = false)
    private long startToCloseSeconds;
    @Column(name = "heartbeat_timeout_seconds")
    private Long heartbeatTimeoutSeconds;
    @Column(name = "retry_backoff_seconds", nullable = false)
    private long retryBackoffSeconds;
    @Column(name = "scheduled_at", nullable = false)
    private Instant scheduledAt;
    @Column(name = "started_at")
    private Instant startedAt;
    @Column(name = "last_heartbeat_at")
    private Instant lastHeartbeatAt;
    @Column(name = "start_deadline", nullable = false)
    private Instant startDeadline;
    @Column(name = "close_deadline")
    private Instant closeDeadline;
    @Column(name = "heartbeat_deadline")
    private Instant heartbeatDeadline;
    @Column(name = "next_retry_at")
    private Instant nextRetryAt;
    @Column(name = "worker_id", length = 128)
    private String workerId;
    @Column(name = "last_error_reason", length = 64)
    private String lastErrorReason;
    @Column(name = "last_error", length = 2000)
    private String lastError;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    @Column(name = "completed_at")
    private Instant completedAt;
    @Version
    @Column(nullable = false)
    private long version;

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getJobKey() { return jobKey; }
    public void setJobKey(String jobKey) { this.jobKey = jobKey; }
    public String getServiceKey() { return serviceKey; }
    public void setServiceKey(String serviceKey) {
        this.serviceKey = serviceKey;
    }
    public String getOperationKey() { return operationKey; }
    public void setOperationKey(String operationKey) {
        this.operationKey = operationKey;
    }
    public String getScopeType() { return scopeType; }
    public void setScopeType(String scopeType) {
        this.scopeType = scopeType;
    }
    public String getScopeId() { return scopeId; }
    public void setScopeId(String scopeId) { this.scopeId = scopeId; }
    public String getState() { return state; }
    public void setState(String state) { this.state = state; }
    public int getAttempt() { return attempt; }
    public void setAttempt(int attempt) { this.attempt = attempt; }
    public int getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }
    public long getScheduleToStartSeconds() {
        return scheduleToStartSeconds;
    }
    public void setScheduleToStartSeconds(long seconds) {
        this.scheduleToStartSeconds = seconds;
    }
    public long getStartToCloseSeconds() { return startToCloseSeconds; }
    public void setStartToCloseSeconds(long seconds) {
        this.startToCloseSeconds = seconds;
    }
    public Long getHeartbeatTimeoutSeconds() {
        return heartbeatTimeoutSeconds;
    }
    public void setHeartbeatTimeoutSeconds(Long seconds) {
        this.heartbeatTimeoutSeconds = seconds;
    }
    public long getRetryBackoffSeconds() { return retryBackoffSeconds; }
    public void setRetryBackoffSeconds(long seconds) {
        this.retryBackoffSeconds = seconds;
    }
    public Instant getScheduledAt() { return scheduledAt; }
    public void setScheduledAt(Instant scheduledAt) {
        this.scheduledAt = scheduledAt;
    }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }
    public Instant getLastHeartbeatAt() { return lastHeartbeatAt; }
    public void setLastHeartbeatAt(Instant lastHeartbeatAt) {
        this.lastHeartbeatAt = lastHeartbeatAt;
    }
    public Instant getStartDeadline() { return startDeadline; }
    public void setStartDeadline(Instant startDeadline) {
        this.startDeadline = startDeadline;
    }
    public Instant getCloseDeadline() { return closeDeadline; }
    public void setCloseDeadline(Instant closeDeadline) {
        this.closeDeadline = closeDeadline;
    }
    public Instant getHeartbeatDeadline() { return heartbeatDeadline; }
    public void setHeartbeatDeadline(Instant heartbeatDeadline) {
        this.heartbeatDeadline = heartbeatDeadline;
    }
    public Instant getNextRetryAt() { return nextRetryAt; }
    public void setNextRetryAt(Instant nextRetryAt) {
        this.nextRetryAt = nextRetryAt;
    }
    public String getWorkerId() { return workerId; }
    public void setWorkerId(String workerId) { this.workerId = workerId; }
    public String getLastErrorReason() { return lastErrorReason; }
    public void setLastErrorReason(String lastErrorReason) {
        this.lastErrorReason = lastErrorReason;
    }
    public String getLastError() { return lastError; }
    public void setLastError(String lastError) {
        this.lastError = lastError;
    }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
    public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant completedAt) {
        this.completedAt = completedAt;
    }
    public long getVersion() { return version; }
}
