package com.example.spike.identity.access;

import java.time.Instant;
import jakarta.persistence.*;
/** Batch4 identity/access persistence: DepartmentOrgUnitMapping. */
@Entity @Table(name="identity_department_org_unit")
public class DepartmentOrgUnitMapping {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @Column(name="tenant_id", nullable=false)
    private String tenantId;
    @Column(name="department", nullable=false)
    private String department;
    @Column(name="org_unit_code", nullable=false)
    private String orgUnitCode;
    @Column(name="enabled", nullable=false)
    private Boolean enabled;
    @Column(name="created_at", nullable=false) private Instant createdAt=Instant.now();
    @Column(name="updated_at", nullable=false) private Instant updatedAt=Instant.now();
    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId=v; }
    public String getDepartment() { return department; }
    public void setDepartment(String v) { department=v; }
    public String getOrgUnitCode() { return orgUnitCode; }
    public void setOrgUnitCode(String v) { orgUnitCode=v; }
    public Boolean getEnabled() { return enabled; }
    public void setEnabled(Boolean v) { enabled=v; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { updatedAt=Instant.now(); }
}
