package com.example.spike.governance.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "gov_assignment")
public class GovAssignmentEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name="tenant_id")
    private String tenantId;
    @Column(name="workspace_key")
    private String workspaceKey;
    @Column(name="app_key")
    private String appKey;
    @Column(name="role_key")
    private String roleKey;
    @Column(name="subject_type")
    private String subjectType;
    @Column(name="subject_key")
    private String subjectKey;
    @Column(name="created_at")
    private Instant createdAt;
    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { this.tenantId=v; }
    public String getWorkspaceKey() { return workspaceKey; }
    public void setWorkspaceKey(String v) { this.workspaceKey=v; }
    public String getAppKey() { return appKey; }
    public void setAppKey(String v) { this.appKey=v; }
    public String getRoleKey() { return roleKey; }
    public void setRoleKey(String v) { this.roleKey=v; }
    public String getSubjectType() { return subjectType; }
    public void setSubjectType(String v) { this.subjectType=v; }
    public String getSubjectKey() { return subjectKey; }
    public void setSubjectKey(String v) { this.subjectKey=v; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { this.createdAt=v; }
}
