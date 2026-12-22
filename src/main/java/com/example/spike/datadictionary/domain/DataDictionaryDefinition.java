package com.example.spike.datadictionary.domain;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Versioned data dictionary: a shared type system for forms, variables, services and data objects. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DataDictionaryDefinition(String key, String name, String tenantId, int version, List<TypeDef> types) {

    public String effectiveTenant() {
        return tenantId == null || tenantId.isBlank() ? DictionaryDefaults.DEFAULT_TENANT : tenantId;
    }

    public DataDictionaryDefinition withTenant(String newTenantId) {
        return new DataDictionaryDefinition(key, name, newTenantId, version, types);
    }

    public DataDictionaryDefinition withVersion(int newVersion) {
        return new DataDictionaryDefinition(key, name, effectiveTenant(), newVersion, types);
    }

    public List<TypeDef> safeTypes() {
        return types == null ? List.of() : types;
    }

    public TypeDef type(String typeName) {
        return safeTypes().stream().filter(t -> t.name().equals(typeName)).findFirst().orElse(null);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TypeDef(String name, String kind, List<FieldDef> fields, String itemType,
                          List<String> enumValues, Map<String, String> labels) {
        public List<FieldDef> safeFields() {
            return fields == null ? List.of() : fields;
        }
        public String effectiveKind() {
            if (kind == null || kind.isBlank()) return TypeKinds.OBJECT;
            return TypeKinds.CONTENT_ITEM.equalsIgnoreCase(kind) ? TypeKinds.CONTENT_ITEM : kind.toLowerCase();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FieldDef(String name, String typeRef, boolean required, String pattern,
                           Map<String, String> labels, Integer order) {
    }
}
