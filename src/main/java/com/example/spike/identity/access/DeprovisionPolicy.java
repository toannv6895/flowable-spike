package com.example.spike.identity.access;

import java.time.Instant;
import jakarta.persistence.*;
/** Batch4 identity/access persistence: DeprovisionPolicy. */
@Entity @Table(name="identity_deprovision_policy")
public class DeprovisionPolicy {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @Column(name="tenant_id", nullable=false)
    private String tenantId;
    @Column(name="app_key")
    private String appKey;
    @Column(name="strategy", nullable=false)
    private String strategy;
    @Column(name="fallback_type")
    private String fallbackType;
    @Column(name="fallback_ref")
    private String fallbackRef;
    @Column(name="notify_targets")
    private String notifyTargets;
    @Column(name="notify_enabled", nullable=false)
    private Boolean notifyEnabled;
    @Column(name="created_at", nullable=false) private Instant createdAt=Instant.now();
    @Column(name="updated_at", nullable=false) private Instant updatedAt=Instant.now();
    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId=v; }
    public String getAppKey() { return appKey; }
    public void setAppKey(String v) { appKey=v; }
    public String getStrategy() { return strategy; }
    public void setStrategy(String v) { strategy=v; }
    public String getFallbackType() { return fallbackType; }
    public void setFallbackType(String v) { fallbackType=v; }
    public String getFallbackRef() { return fallbackRef; }
    public void setFallbackRef(String v) { fallbackRef=v; }
    public String getNotifyTargets() { return notifyTargets; }
    public void setNotifyTargets(String v) { notifyTargets=v; }
    public Boolean getNotifyEnabled() { return notifyEnabled; }
    public void setNotifyEnabled(Boolean v) { notifyEnabled=v; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { updatedAt=Instant.now(); }
}
