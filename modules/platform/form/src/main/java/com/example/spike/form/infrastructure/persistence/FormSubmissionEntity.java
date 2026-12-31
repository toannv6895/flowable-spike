package com.example.spike.form.infrastructure.persistence;

import java.time.Instant;

import com.example.spike.form.domain.ScopeTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One accepted form submission; doubles as the basic audit record (who
 * submitted which outcome of which definition version, with which cleaned
 * variables, optionally completing which task).
 */
@Entity
@Table(name = "form_submission")
public class FormSubmissionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "form_key", nullable = false)
    private String formKey;

    @Column(name = "definition_version", nullable = false)
    private int definitionVersion;

    @Column(nullable = false)
    private String outcome;

    @Column(name = "variables_json", nullable = false, length = 100000)
    private String variablesJson;

    @Column(nullable = false)
    private String actor;

    @Column(name = "task_id")
    private String taskId;

    /** task | process | case; null for standalone/start-form submissions. */
    @Column(name = "scope_type")
    private String scopeType;

    @Column(name = "scope_id")
    private String scopeId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** L58: client Idempotency-Key for standalone submit dedupe. */
    @Column(name = "idempotency_key", length = 128)
    private String idempotencyKey;

    /** SHA-256 of outcome+variables for the idempotency key. */
    @Column(name = "payload_hash", length = 64)
    private String payloadHash;

    public FormSubmissionEntity() {
    }

    public FormSubmissionEntity(String tenantId, String formKey, int definitionVersion, String outcome,
                                String variablesJson, String actor, String taskId, Instant createdAt) {
        this(tenantId, formKey, definitionVersion, outcome, variablesJson, actor, taskId,
                taskId == null ? null : ScopeTypes.TASK, taskId, createdAt);
    }

    public FormSubmissionEntity(String tenantId, String formKey, int definitionVersion, String outcome,
                                String variablesJson, String actor, String taskId,
                                String scopeType, String scopeId, Instant createdAt) {
        this.tenantId = tenantId;
        this.formKey = formKey;
        this.definitionVersion = definitionVersion;
        this.outcome = outcome;
        this.variablesJson = variablesJson;
        this.actor = actor;
        this.taskId = taskId;
        this.scopeType = scopeType;
        this.scopeId = scopeId;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getFormKey() {
        return formKey;
    }

    public int getDefinitionVersion() {
        return definitionVersion;
    }

    public String getOutcome() {
        return outcome;
    }

    public String getVariablesJson() {
        return variablesJson;
    }

    public String getActor() {
        return actor;
    }

    public String getTaskId() {
        return taskId;
    }

    public String getScopeType() {
        return scopeType;
    }

    public String getScopeId() {
        return scopeId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getPayloadHash() {
        return payloadHash;
    }

    public void setIdempotency(String key, String hash) {
        this.idempotencyKey = key;
        this.payloadHash = hash;
    }
}
