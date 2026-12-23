package com.example.spike.testmodel.infrastructure.persistence;

import java.time.Instant;

import com.example.spike.design.infrastructure.persistence.VersionedModelEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "test_model_definition",
        uniqueConstraints = @UniqueConstraint(name = "uq_test_model_version",
                columnNames = {"tenant_id", "model_key", "version"}))
public class TestModelDefinitionEntity extends VersionedModelEntity {

    public TestModelDefinitionEntity() {
    }

    public TestModelDefinitionEntity(String id, String tenantId, String modelKey,
            String name, int version, String contentJson, Instant now) {
        super(id, tenantId, modelKey, name, version, contentJson, now);
    }
}
