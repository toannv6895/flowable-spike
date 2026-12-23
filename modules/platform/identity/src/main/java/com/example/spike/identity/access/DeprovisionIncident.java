package com.example.spike.identity.access;

import java.time.Instant;
import jakarta.persistence.*;
/** Batch4 identity/access persistence: DeprovisionIncident. */
@Entity @Table(name="identity_deprovision_incident")
public class DeprovisionIncident {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @Column(name="tenant_id", nullable=false)
    private String tenantId;
    @Column(name="user_id", nullable=false)
    private String userId;
    @Column(name="app_key")
    private String appKey;
    @Column(name="task_id")
    private String taskId;
    @Column(name="engine")
    private String engine;
    @Column(name="reason")
    private String reason;
    @Column(name="status", nullable=false)
    private String status;
    @Column(name="created_at", nullable=false) private Instant createdAt=Instant.now();
    @Column(name="updated_at", nullable=false) private Instant updatedAt=Instant.now();
    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId=v; }
    public String getUserId() { return userId; }
    public void setUserId(String v) { userId=v; }
    public String getAppKey() { return appKey; }
    public void setAppKey(String v) { appKey=v; }
    public String getTaskId() { return taskId; }
    public void setTaskId(String v) { taskId=v; }
    public String getEngine() { return engine; }
    public void setEngine(String v) { engine=v; }
    public String getReason() { return reason; }
    public void setReason(String v) { reason=v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { status=v; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { updatedAt=Instant.now(); }
}
