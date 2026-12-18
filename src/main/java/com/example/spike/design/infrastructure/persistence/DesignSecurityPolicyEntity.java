package com.example.spike.design.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * One version of a security policy: policy key to allowed groups,
 * unique per tenant + key + version. Referenced from BPMN/CMMN models
 * via {@code securityPolicyKey}; enforced by the modeling runtime on
 * process/case start and case trigger/plan actions.
 */
@Entity
@Table(name = "design_security_policy",
        uniqueConstraints = @UniqueConstraint(
                columnNames = {"tenant_id", "policy_key", "version"}))
public class DesignSecurityPolicyEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "tenant_id", nullable = false)
    private String tenantId;
    @Column(name = "policy_key", nullable = false)
    private String policyKey;
    /** Model display name (security model type); null on legacy rows. */
    private String name;
    @Column(name = "allowed_groups", length = 2000)
    private String allowedGroups;
    /** JSON array of AssignmentTarget objects; subject must match one. */
    @Column(name = "assignment_targets_json", length = 4000)
    private String assignmentTargetsJson;
    /** JSON array of ABAC rules (action/subject/relation/...). */
    @Column(name = "rules_json", length = 12000)
    private String rulesJson;
    /**
     * JSON permission matrix [observed shape]: array of
     * {key, definition:{label, permissionValues:{owner, assignee,
     * candidate, participant, watcher}}}. Null on legacy policies.
     */
    @jakarta.persistence.Lob
    @Column(name = "permission_mappings_json")
    private String permissionMappingsJson;
    @Column(name = "validate_read_in_parent", nullable = false)
    private boolean validateReadInParent;
    @Column(name = "validate_write_in_parent", nullable = false)
    private boolean validateWriteInParent;
    @Column(name = "validate_delete_in_parent", nullable = false)
    private boolean validateDeleteInParent;
    /** Soft delete (model API): deleted policy reads as undefined. */
    @Column(name = "deleted", nullable = false)
    private boolean deleted;
    @Column(nullable = false)
    private int version;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public DesignSecurityPolicyEntity() {
    }

    public DesignSecurityPolicyEntity(String tenantId, String policyKey,
                                      String allowedGroups, int version, Instant now) {
        this.tenantId = tenantId;
        this.policyKey = policyKey;
        this.allowedGroups = allowedGroups;
        this.version = version;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public String getTenantId() { return tenantId; }
    public String getPolicyKey() { return policyKey; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getAllowedGroups() { return allowedGroups; }
    public String getAssignmentTargetsJson() { return assignmentTargetsJson; }
    public void setAssignmentTargetsJson(String v) { assignmentTargetsJson = v; }
    public String getRulesJson() { return rulesJson; }
    public void setRulesJson(String v) { rulesJson = v; }
    public String getPermissionMappingsJson() {
        return permissionMappingsJson;
    }
    public void setPermissionMappingsJson(String v) {
        permissionMappingsJson = v;
    }
    public boolean isValidateReadInParent() {
        return validateReadInParent;
    }
    public void setValidateReadInParent(boolean v) {
        validateReadInParent = v;
    }
    public boolean isValidateWriteInParent() {
        return validateWriteInParent;
    }
    public void setValidateWriteInParent(boolean v) {
        validateWriteInParent = v;
    }
    public boolean isValidateDeleteInParent() {
        return validateDeleteInParent;
    }
    public void setValidateDeleteInParent(boolean v) {
        validateDeleteInParent = v;
    }
    public boolean isDeleted() { return deleted; }
    public void setDeleted(boolean v) { deleted = v; }
    public int getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
