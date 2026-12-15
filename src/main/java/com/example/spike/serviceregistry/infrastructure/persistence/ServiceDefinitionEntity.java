package com.example.spike.serviceregistry.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "sr_service_definition",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "service_key", "version"}))
public class ServiceDefinitionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "service_key", nullable = false)
    private String serviceKey;

    @Column(nullable = false)
    private int version;

    @Column(name = "definition_json", nullable = false, length = 100000)
    private String definitionJson;

    @Column(nullable = false)
    private Instant deployedAt = Instant.now();

    public ServiceDefinitionEntity() {
    }

    public ServiceDefinitionEntity(String tenantId, String serviceKey, int version, String definitionJson) {
        this.tenantId = tenantId;
        this.serviceKey = serviceKey;
        this.version = version;
        this.definitionJson = definitionJson;
    }

    public String getDefinitionJson() {
        return definitionJson;
    }

    public int getVersion() {
        return version;
    }
}
