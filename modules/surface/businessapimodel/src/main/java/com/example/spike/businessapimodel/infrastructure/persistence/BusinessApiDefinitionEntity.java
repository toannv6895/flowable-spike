package com.example.spike.businessapimodel.infrastructure.persistence;

import java.time.Instant;

import com.example.spike.design.infrastructure.persistence.VersionedModelEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "business_api_definition",
        uniqueConstraints = @UniqueConstraint(name = "uq_business_api_version",
                columnNames = {"tenant_id", "model_key", "version"}))
public class BusinessApiDefinitionEntity extends VersionedModelEntity {

    public BusinessApiDefinitionEntity() {
    }

    public BusinessApiDefinitionEntity(String id, String tenantId, String modelKey,
            String name, int version, String contentJson, Instant now) {
        super(id, tenantId, modelKey, name, version, contentJson, now);
    }
}
