package com.example.spike.identity.access;

import java.time.Instant;
import jakarta.persistence.*;
/** Batch4 identity/access persistence: AppRolePermission. */
@Entity @Table(name="identity_app_role_permission")
public class AppRolePermission {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @Column(name="tenant_id", nullable=false)
    private String tenantId;
    @Column(name="role_key", nullable=false)
    private String roleKey;
    @Column(name="permission", nullable=false)
    private String permission;
    @Column(name="created_at", nullable=false) private Instant createdAt=Instant.now();
    @Column(name="updated_at", nullable=false) private Instant updatedAt=Instant.now();
    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId=v; }
    public String getRoleKey() { return roleKey; }
    public void setRoleKey(String v) { roleKey=v; }
    public String getPermission() { return permission; }
    public void setPermission(String v) { permission=v; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { updatedAt=Instant.now(); }
}
