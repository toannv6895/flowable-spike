package com.example.spike.inspect.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Breakpoint definition on one running instance [docs concept,
 * own-decision storage]. The OSS engine has no breakpoint hook, so
 * a definition takes effect at async jobs / wait states of that
 * activity (jobs are suspended, step executes one job).
 */
@Entity
@Table(name = "inspect_breakpoint",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_inspect_breakpoint",
                columnNames = {"tenant_id", "scope_type", "scope_id",
                        "activity_id", "position"}))
public class InspectBreakpointEntity {

    @Id
    @Column(name = "id", length = 255)
    private String id;

    @Column(name = "tenant_id", nullable = false, length = 255)
    private String tenantId;

    @Column(name = "scope_type", nullable = false, length = 32)
    private String scopeType;

    @Column(name = "scope_id", nullable = false, length = 255)
    private String scopeId;

    @Column(name = "activity_id", nullable = false, length = 255)
    private String activityId;

    /** before|after (V50); legacy rows default to before. */
    @Column(name = "position", nullable = false, length = 16)
    private String position = "before";

    @Column(name = "created_by", length = 255)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public InspectBreakpointEntity() {
    }

    public InspectBreakpointEntity(String id, String tenantId,
            String scopeType, String scopeId, String activityId,
            String createdBy, Instant createdAt) {
        this(id, tenantId, scopeType, scopeId, activityId, "before",
                createdBy, createdAt);
    }

    public InspectBreakpointEntity(String id, String tenantId,
            String scopeType, String scopeId, String activityId,
            String position, String createdBy, Instant createdAt) {
        this.id = id;
        this.tenantId = tenantId;
        this.scopeType = scopeType;
        this.scopeId = scopeId;
        this.activityId = activityId;
        this.position = position == null ? "before" : position;
        this.createdBy = createdBy;
        this.createdAt = createdAt;
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getScopeType() { return scopeType; }
    public String getScopeId() { return scopeId; }
    public String getActivityId() { return activityId; }
    public String getPosition() {
        return position == null ? "before" : position;
    }
    public String getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
}
