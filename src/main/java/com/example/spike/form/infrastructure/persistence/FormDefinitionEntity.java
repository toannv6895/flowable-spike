package com.example.spike.form.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** One deployed version of a form definition, unique per tenant + key + version. */
@Entity
@Table(name = "form_definition",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "form_key", "version"}))
public class FormDefinitionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "form_key", nullable = false)
    private String formKey;

    @Column(nullable = false)
    private int version;

    @Column(name = "definition_json", nullable = false, length = 100000)
    private String definitionJson;

    @Column(name = "deployed_at", nullable = false)
    private Instant deployedAt;

    public FormDefinitionEntity() {
    }

    public FormDefinitionEntity(String tenantId, String formKey, int version, String definitionJson,
                                Instant deployedAt) {
        this.tenantId = tenantId;
        this.formKey = formKey;
        this.version = version;
        this.definitionJson = definitionJson;
        this.deployedAt = deployedAt;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getFormKey() {
        return formKey;
    }

    public int getVersion() {
        return version;
    }

    public String getDefinitionJson() {
        return definitionJson;
    }

    public Instant getDeployedAt() {
        return deployedAt;
    }
}
