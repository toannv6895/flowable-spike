package com.example.spike.org.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * Directory profile for one user id (the same id tasks are assigned to).
 * {@code managerUserId} is the direct reporting line; positions are held
 * through {@link UserPosition} rows.
 */
@Entity
@Table(name = "org_user_profile",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "user_id"}),
        indexes = @Index(name = "idx_org_user_manager", columnList = "tenant_id,manager_user_id"))
public class UserProfile {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Column
    private String email;

    /**
     * Mã nhân viên nghiệp vụ gắn với tài khoản (overlay tổ chức,
     * HR fix A 2026-12-24): nguồn {@code subjectAttr.employeeId}
     * cho data policy tự phục vụ. Duy nhất theo tenant khi có giá
     * trị; đồng bộ IdP không ghi đè khi DTO không mang giá trị.
     */
    @Column(name = "employee_id", length = 128)
    private String employeeId;

    @Column(name = "org_unit_id")
    private Long orgUnitId;

    @Column(name = "manager_user_id")
    private String managerUserId;

    /**
     * Local manager override (field ownership: IdP owns managerUserId,
     * the org overlay may override it until the expiry; sync must not
     * silently overwrite an active override).
     */
    @Column(name = "manager_override_user_id")
    private String managerOverrideUserId;

    @Column(name = "manager_override_expires_at")
    private Instant managerOverrideExpiresAt;

    @Column(nullable = false)
    private boolean active = true;

    /** Immutable IdP object id (Graph object id / LDAP DN / SCIM id); null for local profiles. */
    @Column(name = "external_id")
    private String externalId;

    /** Directory source: local | microsoft-graph | wso2-scim | ldap | scim. */
    @Column(name = "source")
    private String source;

    @Column
    private String department;

    @Column(name = "job_title")
    private String jobTitle;

    /** Last directory sync / SCIM provision time; tombstoned rows keep it. */
    @Column(name = "last_sync_at")
    private Instant lastSyncAt;

    /** SCIM extension attributes JSON (WSO2/custom schemas), round-tripped. */
    @Column(name = "scim_extension_json", length = 20000)
    private String scimExtensionJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getEmail() { return email; }
    public String getEmployeeId() { return employeeId; }
    public void setEmployeeId(String employeeId) { this.employeeId = employeeId; }
    public void setEmail(String email) { this.email = email; }
    public Long getOrgUnitId() { return orgUnitId; }
    public void setOrgUnitId(Long orgUnitId) { this.orgUnitId = orgUnitId; }
    public String getManagerUserId() {
        if (managerOverrideUserId != null && !managerOverrideUserId.isBlank()
                && (managerOverrideExpiresAt == null
                        || managerOverrideExpiresAt.isAfter(Instant.now()))) {
            return managerOverrideUserId;
        }
        return managerUserId;
    }
    /** Raw IdP-owned manager, ignoring any local override. */
    public String getIdpManagerUserId() { return managerUserId; }
    public void setManagerUserId(String managerUserId) { this.managerUserId = managerUserId; }
    public String getManagerOverrideUserId() { return managerOverrideUserId; }
    public void setManagerOverrideUserId(String v) { managerOverrideUserId = v; }
    public Instant getManagerOverrideExpiresAt() { return managerOverrideExpiresAt; }
    public void setManagerOverrideExpiresAt(Instant v) { managerOverrideExpiresAt = v; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public String getExternalId() { return externalId; }
    public void setExternalId(String externalId) { this.externalId = externalId; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getDepartment() { return department; }
    public void setDepartment(String department) { this.department = department; }
    public String getJobTitle() { return jobTitle; }
    public void setJobTitle(String jobTitle) { this.jobTitle = jobTitle; }
    public Instant getLastSyncAt() { return lastSyncAt; }
    public void setLastSyncAt(Instant lastSyncAt) { this.lastSyncAt = lastSyncAt; }
    public String getScimExtensionJson() { return scimExtensionJson; }
    public void setScimExtensionJson(String v) { scimExtensionJson = v; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { this.updatedAt = Instant.now(); }
}
