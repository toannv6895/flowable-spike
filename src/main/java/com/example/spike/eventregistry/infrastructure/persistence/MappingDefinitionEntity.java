package com.example.spike.eventregistry.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "event_mapping_definition",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "mapping_key", "version"}))
public class MappingDefinitionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "mapping_key", nullable = false)
    private String mappingKey;

    @Column(nullable = false)
    private int version;

    @Column(name = "definition_json", nullable = false, length = 100000)
    private String definitionJson;

    @Column(nullable = false)
    private Instant deployedAt = Instant.now();

    public MappingDefinitionEntity() {
    }

    public MappingDefinitionEntity(String tenantId, String mappingKey, int version,
                                   String definitionJson) {
        this.tenantId = tenantId;
        this.mappingKey = mappingKey;
        this.version = version;
        this.definitionJson = definitionJson;
    }

    public String getMappingKey() {
        return mappingKey;
    }

    public int getVersion() {
        return version;
    }

    public String getDefinitionJson() {
        return definitionJson;
    }
}
