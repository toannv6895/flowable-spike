package com.example.spike.dataobject.domain;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Data object definition: a business entity with its own lifecycle, stored
 * internally or backed by Service Registry operations.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DataObjectDefinition(String key, String name, String tenantId, int version,
                                   String dictionaryKey, String typeName, String storageType,
                                   String serviceKey, Map<String, String> operations,
                                   String lookupKeyField, String externalIdField,
                                   List<String> allowedGroups, List<FieldMapping> fieldMappings) {

    public String effectiveTenant() {
        return tenantId == null || tenantId.isBlank() ? DataObjectDefaults.DEFAULT_TENANT : tenantId;
    }

    public String effectiveStorageType() {
        return storageType == null || storageType.isBlank() ? StorageTypes.INTERNAL : storageType.toUpperCase();
    }

    public boolean serviceBacked() {
        return StorageTypes.SERVICE.equals(effectiveStorageType());
    }

    public String operationFor(String action) {
        return operations == null ? null : operations.get(action);
    }

    public List<String> safeAllowedGroups() {
        return allowedGroups == null ? List.of() : allowedGroups;
    }

    public DataObjectDefinition withTenant(String newTenantId) {
        return new DataObjectDefinition(key, name, newTenantId, version, dictionaryKey, typeName,
                storageType, serviceKey, operations, lookupKeyField, externalIdField,
                allowedGroups, fieldMappings);
    }

    public DataObjectDefinition withVersion(int newVersion) {
        return new DataObjectDefinition(key, name, effectiveTenant(), newVersion, dictionaryKey, typeName,
                effectiveStorageType(), serviceKey, operations, lookupKeyField, externalIdField,
                allowedGroups, fieldMappings);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FieldMapping(String name, String path) {
    }
}
