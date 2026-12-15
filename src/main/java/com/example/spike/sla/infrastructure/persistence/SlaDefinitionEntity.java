package com.example.spike.sla.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "sla_definition",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "sla_key", "version"}))
public class SlaDefinitionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "sla_key", nullable = false)
    private String slaKey;

    @Column(nullable = false)
    private int version;

    @Column(name = "definition_json", nullable = false, length = 100000)
    private String definitionJson;

    @Column(nullable = false)
    private Instant deployedAt = Instant.now();

    public SlaDefinitionEntity() {
    }

    public SlaDefinitionEntity(String tenantId, String slaKey, int version, String definitionJson) {
        this.tenantId = tenantId;
        this.slaKey = slaKey;
        this.version = version;
        this.definitionJson = definitionJson;
    }

    public String getSlaKey() {
        return slaKey;
    }

    public int getVersion() {
        return version;
    }

    public String getDefinitionJson() {
        return definitionJson;
    }
}
