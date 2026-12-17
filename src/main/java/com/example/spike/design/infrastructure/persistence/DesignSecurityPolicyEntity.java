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
    @Column(name = "allowed_groups", length = 2000)
    private String allowedGroups;
    /** JSON array of AssignmentTarget objects; subject must match one. */
    @Column(name = "assignment_targets_json", length = 4000)
    private String assignmentTargetsJson;
    /** JSON array of ABAC rules (action/subject/relation/...). */
    @Column(name = "rules_json", length = 12000)
    private String rulesJson;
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
    public String getAllowedGroups() { return allowedGroups; }
    public String getAssignmentTargetsJson() { return assignmentTargetsJson; }
    public void setAssignmentTargetsJson(String v) { assignmentTargetsJson = v; }
    public String getRulesJson() { return rulesJson; }
    public void setRulesJson(String v) { rulesJson = v; }
    public int getVersion() { return version; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
