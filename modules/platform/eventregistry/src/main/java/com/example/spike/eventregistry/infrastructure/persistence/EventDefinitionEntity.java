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
@Table(name = "event_definition",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "event_key", "version"}))
public class EventDefinitionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "event_key", nullable = false)
    private String eventKey;

    @Column(nullable = false)
    private int version;

    @Column(name = "definition_json", nullable = false, length = 100000)
    private String definitionJson;

    @Column(name = "engine_deployment_id")
    private String engineDeploymentId;

    @Column(nullable = false)
    private Instant deployedAt = Instant.now();

    public EventDefinitionEntity() {
    }

    public EventDefinitionEntity(String tenantId, String eventKey, int version,
                                 String definitionJson, String engineDeploymentId) {
        this.tenantId = tenantId;
        this.eventKey = eventKey;
        this.version = version;
        this.definitionJson = definitionJson;
        this.engineDeploymentId = engineDeploymentId;
    }

    public String getEventKey() {
        return eventKey;
    }

    public int getVersion() {
        return version;
    }

    public String getDefinitionJson() {
        return definitionJson;
    }

    public String getEngineDeploymentId() {
        return engineDeploymentId;
    }
}
