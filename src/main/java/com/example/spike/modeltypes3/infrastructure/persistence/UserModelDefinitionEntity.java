package com.example.spike.modeltypes3.infrastructure.persistence;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "user_model_definition",
        uniqueConstraints = @UniqueConstraint(name = "uq_user_model_version",
                columnNames = {"tenant_id", "model_key", "version"}))
public class UserModelDefinitionEntity extends VersionedModelEntity {

    public UserModelDefinitionEntity() {
    }

    public UserModelDefinitionEntity(String id, String tenantId, String modelKey,
            String name, int version, String contentJson, Instant now) {
        super(id, tenantId, modelKey, name, version, contentJson, now);
    }
}
