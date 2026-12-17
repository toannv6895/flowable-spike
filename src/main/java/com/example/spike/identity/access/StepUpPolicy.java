package com.example.spike.identity.access;

import java.time.Instant;
import jakarta.persistence.*;
/** Batch4 identity/access persistence: StepUpPolicy. */
@Entity @Table(name="identity_step_up_policy")
public class StepUpPolicy {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @Column(name="tenant_id", nullable=false)
    private String tenantId;
    @Column(name="enabled", nullable=false)
    private Boolean enabled;
    @Column(name="required_acr")
    private String requiredAcr;
    @Column(name="required_amr")
    private String requiredAmr;
    @Column(name="max_auth_age_seconds")
    private Long maxAuthAgeSeconds;
    @Column(name="actions")
    private String actions;
    @Column(name="authority_threshold")
    private Double authorityThreshold;
    @Column(name="created_at", nullable=false) private Instant createdAt=Instant.now();
    @Column(name="updated_at", nullable=false) private Instant updatedAt=Instant.now();
    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId=v; }
    public Boolean getEnabled() { return enabled; }
    public void setEnabled(Boolean v) { enabled=v; }
    public String getRequiredAcr() { return requiredAcr; }
    public void setRequiredAcr(String v) { requiredAcr=v; }
    public String getRequiredAmr() { return requiredAmr; }
    public void setRequiredAmr(String v) { requiredAmr=v; }
    public Long getMaxAuthAgeSeconds() { return maxAuthAgeSeconds; }
    public void setMaxAuthAgeSeconds(Long v) { maxAuthAgeSeconds=v; }
    public String getActions() { return actions; }
    public void setActions(String v) { actions=v; }
    public Double getAuthorityThreshold() { return authorityThreshold; }
    public void setAuthorityThreshold(Double v) { authorityThreshold=v; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { updatedAt=Instant.now(); }
}
