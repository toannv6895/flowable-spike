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
@Table(name = "channel_definition",
        uniqueConstraints = @UniqueConstraint(columnNames = {"tenant_id", "channel_key", "version"}))
public class ChannelDefinitionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "channel_key", nullable = false)
    private String channelKey;

    @Column(nullable = false)
    private int version;

    @Column(name = "definition_json", nullable = false, length = 100000)
    private String definitionJson;

    @Column(name = "engine_deployment_id")
    private String engineDeploymentId;

    @Column(nullable = false)
    private Instant deployedAt = Instant.now();

    public ChannelDefinitionEntity() {
    }

    public ChannelDefinitionEntity(String tenantId, String channelKey, int version,
                                   String definitionJson, String engineDeploymentId) {
        this.tenantId = tenantId;
        this.channelKey = channelKey;
        this.version = version;
        this.definitionJson = definitionJson;
        this.engineDeploymentId = engineDeploymentId;
    }

    public String getChannelKey() {
        return channelKey;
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
