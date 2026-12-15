package com.example.spike.dataobject.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "do_definition",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "definition_key", "version"}))
public class DataObjectDefinitionEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "definition_key", nullable = false)
    private String definitionKey;

    @Column(nullable = false)
    private int version;

    @Column(name = "definition_json", nullable = false, length = 100000)
    private String definitionJson;

    @Column(nullable = false)
    private Instant deployedAt = Instant.now();

    public DataObjectDefinitionEntity() {
    }

    public DataObjectDefinitionEntity(String tenantId, String definitionKey, int version, String definitionJson) {
        this.tenantId = tenantId;
        this.definitionKey = definitionKey;
        this.version = version;
        this.definitionJson = definitionJson;
    }

    public String getDefinitionKey() { return definitionKey; }
    public int getVersion() { return version; }
    public String getDefinitionJson() { return definitionJson; }
}
