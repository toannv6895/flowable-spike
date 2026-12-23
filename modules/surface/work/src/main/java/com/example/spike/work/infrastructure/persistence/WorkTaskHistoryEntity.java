package com.example.spike.work.infrastructure.persistence;

import java.time.Instant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * Typed task history written by the Work service itself. The engine
 * records no historic task log for standalone tasks (no process/case
 * definition history level), so Work mutations persist their own
 * entry here and detail merges it with any engine log entries.
 */
@Entity
@Table(name = "work_task_history", indexes = @Index(
        name = "idx_work_task_history_task", columnList = "task_id, id"))
public class WorkTaskHistoryEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "task_id", nullable = false, length = 128)
    private String taskId;
    @Column(name = "tenant_id", length = 128)
    private String tenantId;
    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;
    @Column(name = "user_id", length = 128)
    private String userId;
    @Column(name = "detail", length = 2000)
    private String detail;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public WorkTaskHistoryEntity() {
    }

    public WorkTaskHistoryEntity(String taskId, String tenantId,
                                 String eventType, String userId,
                                 String detail, Instant createdAt) {
        this.taskId = taskId;
        this.tenantId = tenantId;
        this.eventType = eventType;
        this.userId = userId;
        this.detail = detail;
        this.createdAt = createdAt;
    }

    public String getTaskId() { return taskId; }
    public String getEventType() { return eventType; }
    public String getUserId() { return userId; }
    public String getDetail() { return detail; }
    public Instant getCreatedAt() { return createdAt; }
}
