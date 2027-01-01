package com.example.spike.audit.infrastructure;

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
                columnList = "tenant_id,resource_type,resource_id"),
        @Index(name = "idx_unified_audit_scope",
                columnList = "tenant_id,scope_type,scope_id,created_at"),
        @Index(name = "idx_unified_audit_correlation",
                columnList = "tenant_id,correlation_id"),
        @Index(name = "idx_unified_audit_tenant_module",
                columnList = "tenant_id,source_module,created_at"),
        @Index(name = "idx_unified_audit_tenant_screen",
                columnList = "tenant_id,screen,created_at"),
        @Index(name = "idx_unified_audit_tenant_session",
                columnList = "tenant_id,session_ref,created_at")})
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
    // Scoped business audit (V17, Enterprise audit-instance shape).
    // Null on plain system audit rows. scope_type is free-form:
    // cmmn|bpmn|task|conversation|user|user-account or a custom scope.
    @Column(name = "scope_type")
    private String scopeType;
    @Column(name = "scope_id")
    private String scopeId;
    @Column(name = "sub_scope_id")
    private String subScopeId;
    @Column(name = "scope_definition_id")
    private String scopeDefinitionId;
    /** Business audit type (free-form, e.g. approval). */
    @Column(name = "audit_type")
    private String auditType;
    @Column(name = "sub_type")
    private String subType;
    /** Structured payload JSON, redacted before insert. */
    @Column(name = "payload_json", columnDefinition = "text")
    private String payloadJson;
    @Column(name = "correlation_id")
    private String correlationId;
    // Hash chain (V56): per-tenant seq + prev/entry hash. Null on
    // pre-V56 legacy rows, which stay outside the chain.
    @Column(name = "seq")
    private Long seq;
    @Column(name = "prev_hash", length = 64)
    private String prevHash;
    @Column(name = "entry_hash", length = 64)
    private String entryHash;
    @Column(name = "hash_alg", length = 16)
    private String hashAlg;
    /** Producing module (identity/hub/governance/...). */
    @Column(name = "source_module", length = 64)
    private String sourceModule;
    /** Screen/route that produced the row, ids normalised out. */
    @Column(name = "screen", length = 255)
    private String screen;
    /** Truncated SHA-256 of the session id; never the raw id. */
    @Column(name = "session_ref", length = 32)
    private String sessionRef;
    /** Truncated IP prefix (IPv4 /24, IPv6 /48); never raw IP. */
    @Column(name = "ip_prefix", length = 64)
    private String ipPrefix;
    /** Masked field diff JSON (mask + hash per side). */
    @Column(name = "diff_json", columnDefinition = "text")
    private String diffJson;
    @Column(name = "diff_hash", length = 64)
    private String diffHash;
    /** Sensitive view/export or secret/policy/role change. */
    @Column(name = "sensitive", nullable = false)
    private boolean sensitive;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public Long getId() { return id; }
    public void setId(Long v) { id = v; }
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
    public String getScopeType() { return scopeType; }
    public void setScopeType(String v) { scopeType = v; }
    public String getScopeId() { return scopeId; }
    public void setScopeId(String v) { scopeId = v; }
    public String getSubScopeId() { return subScopeId; }
    public void setSubScopeId(String v) { subScopeId = v; }
    public String getScopeDefinitionId() { return scopeDefinitionId; }
    public void setScopeDefinitionId(String v) { scopeDefinitionId = v; }
    public String getAuditType() { return auditType; }
    public void setAuditType(String v) { auditType = v; }
    public String getSubType() { return subType; }
    public void setSubType(String v) { subType = v; }
    public String getPayloadJson() { return payloadJson; }
    public void setPayloadJson(String v) { payloadJson = v; }
    public String getCorrelationId() { return correlationId; }
    public void setCorrelationId(String v) { correlationId = v; }
    public Long getSeq() { return seq; }
    public void setSeq(Long v) { seq = v; }
    public String getPrevHash() { return prevHash; }
    public void setPrevHash(String v) { prevHash = v; }
    public String getEntryHash() { return entryHash; }
    public void setEntryHash(String v) { entryHash = v; }
    public String getHashAlg() { return hashAlg; }
    public void setHashAlg(String v) { hashAlg = v; }
    public String getSourceModule() { return sourceModule; }
    public void setSourceModule(String v) { sourceModule = v; }
    public String getScreen() { return screen; }
    public void setScreen(String v) { screen = v; }
    public String getSessionRef() { return sessionRef; }
    public void setSessionRef(String v) { sessionRef = v; }
    public String getIpPrefix() { return ipPrefix; }
    public void setIpPrefix(String v) { ipPrefix = v; }
    public String getDiffJson() { return diffJson; }
    public void setDiffJson(String v) { diffJson = v; }
    public String getDiffHash() { return diffHash; }
    public void setDiffHash(String v) { diffHash = v; }
    public boolean isSensitive() { return sensitive; }
    public void setSensitive(boolean v) { sensitive = v; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { createdAt = v; }
}
