package com.example.spike.platform.audit;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/** One row of the unified audit trail (all modules, tenant-scoped). */
@Entity
@Table(name = "unified_audit", indexes = {
        @Index(name = "idx_unified_audit_tenant_time",
                columnList = "tenant_id,created_at"),
        @Index(name = "idx_unified_audit_tenant_cat",
                columnList = "tenant_id,category,created_at"),
        @Index(name = "idx_unified_audit_resource",
                columnList = "tenant_id,resource_type,resource_id")})
public class UnifiedAuditEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    /** LOGIN|LOGOUT|DENIED|CONFIG|SYNC|DEPROVISION|RESOLVE|AUTHORITY|ABAC|SESSION|SECRET */
    @Column(nullable = false)
    private String category;
    @Column(nullable = false)
    private String action;
    /** USER|SYSTEM|ASYNC */
    @Column(name = "actor_type", nullable = false)
    private String actorType;
    @Column
    private String actor;
    @Column(name = "resource_type")
    private String resourceType;
    @Column(name = "resource_id")
    private String resourceId;
    /** ALLOW|DENY|SUCCESS|FAILURE */
    @Column(nullable = false)
    private String outcome;
    @Column(length = 2000)
    private String detail;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId = v; }
    public String getCategory() { return category; }
    public void setCategory(String v) { category = v; }
    public String getAction() { return action; }
    public void setAction(String v) { action = v; }
    public String getActorType() { return actorType; }
    public void setActorType(String v) { actorType = v; }
    public String getActor() { return actor; }
    public void setActor(String v) { actor = v; }
    public String getResourceType() { return resourceType; }
    public void setResourceType(String v) { resourceType = v; }
    public String getResourceId() { return resourceId; }
    public void setResourceId(String v) { resourceId = v; }
    public String getOutcome() { return outcome; }
    public void setOutcome(String v) { outcome = v; }
    public String getDetail() { return detail; }
    public void setDetail(String v) { detail = v; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { createdAt = v; }
}
