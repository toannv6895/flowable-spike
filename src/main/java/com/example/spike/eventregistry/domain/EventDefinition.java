package com.example.spike.eventregistry.domain;

import com.example.spike.eventregistry.api.EventDefaults;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Versioned event definition in our own schema (source of truth, like
 * Form/SLA). The adapter generates OSS .event JSON from this record.
 * engineStatus/engineDeploymentId describe the OSS engine deployment of
 * this version (DEPLOYED / CONFIG_ONLY / INTERNAL_RUNTIME / FAILED).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EventDefinition(String key, String name, String description, String tenantId,
                              Integer version, List<PayloadField> fields,
                              String engineStatus, String engineDeploymentId) {

    public List<PayloadField> safeFields() {
        return fields == null ? List.of() : fields;
    }

    public List<PayloadField> correlationFields() {
        return safeFields().stream().filter(PayloadField::isCorrelation).toList();
    }

    public String effectiveTenant() {
        return tenantId == null || tenantId.isBlank() ? EventDefaults.DEFAULT_TENANT : tenantId;
    }

    public EventDefinition withVersionAndEngine(String tenant, int newVersion,
                                                String status, String deploymentId) {
        return new EventDefinition(key, name, description, tenant, newVersion,
                safeFields(), status, deploymentId);
    }
}
