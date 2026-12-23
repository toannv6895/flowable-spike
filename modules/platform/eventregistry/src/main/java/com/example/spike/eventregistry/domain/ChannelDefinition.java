package com.example.spike.eventregistry.domain;

import com.example.spike.eventregistry.api.EventDefaults;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Versioned channel definition in our own schema. Pipeline config:
 * format (serializer/deserializer), event key detection, tenant detection,
 * payload extraction mappings. Broker/REST specifics live in options
 * (url, method, groupId, concurrency, exchange, routingKey, ...).
 * Credentials are only ever secret:// references, never plain values.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ChannelDefinition(String key, String name, String description, String tenantId,
                                Integer version, String direction, String type, String eventKey,
                                String destination, String format,
                                String eventKeyDetectionMode, String eventKeyDetectionValue,
                                String tenantDetectionMode, String tenantDetectionValue,
                                List<PayloadMapping> payloadMappings,
                                String authMode, String authSecretRef, String authHeader,
                                Map<String, String> options,
                                String engineStatus, String engineDeploymentId) {

    public List<PayloadMapping> safePayloadMappings() {
        return payloadMappings == null ? List.of() : payloadMappings;
    }

    public Map<String, String> safeOptions() {
        return options == null ? Map.of() : options;
    }

    public String option(String name) {
        String value = safeOptions().get(name);
        return value == null || value.isBlank() ? null : value;
    }

    public boolean isInbound() {
        return ChannelTypes.INBOUND.equals(direction);
    }

    public String effectiveTenant() {
        return tenantId == null || tenantId.isBlank() ? EventDefaults.DEFAULT_TENANT : tenantId;
    }

    public ChannelDefinition withVersionAndEngine(String tenant, int newVersion,
                                                  String status, String deploymentId) {
        return new ChannelDefinition(key, name, description, tenant, newVersion, direction, type,
                eventKey, destination, format, eventKeyDetectionMode, eventKeyDetectionValue,
                tenantDetectionMode, tenantDetectionValue, safePayloadMappings(), authMode,
                authSecretRef, authHeader, safeOptions(), status, deploymentId);
    }
}
