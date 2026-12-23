package com.example.spike.page.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * One deployed version of a page definition, unique per tenant + key +
 * version. Separate table from form_definition so page schema evolution
 * cannot break form definitions.
 */
@Entity
@Table(name = "page_definition",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "page_key", "version"}))
public class PageDefinitionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "page_key", nullable = false)
    private String pageKey;

    @Column(nullable = false)
    private int version;

    @Column(name = "definition_json", nullable = false, length = 100000)
    private String definitionJson;

    @Column(name = "deployed_at", nullable = false)
    private Instant deployedAt;

    public PageDefinitionEntity() {
    }

    public PageDefinitionEntity(String tenantId, String pageKey, int version, String definitionJson,
                                Instant deployedAt) {
        this.tenantId = tenantId;
        this.pageKey = pageKey;
        this.version = version;
        this.definitionJson = definitionJson;
        this.deployedAt = deployedAt;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getPageKey() {
        return pageKey;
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
