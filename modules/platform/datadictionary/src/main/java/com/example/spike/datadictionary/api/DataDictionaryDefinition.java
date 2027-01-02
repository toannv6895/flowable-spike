package com.example.spike.datadictionary.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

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
                          List<String> enumValues, Map<String, String> labels,
                          @JsonInclude(JsonInclude.Include.NON_NULL)
                          Map<String, EnumStyle> enumStyles) {

        /** Compat constructor: enum hybrid styles optional. */
        public TypeDef(String name, String kind, List<FieldDef> fields, String itemType,
                       List<String> enumValues, Map<String, String> labels) {
            this(name, kind, fields, itemType, enumValues, labels, null);
        }
        public List<FieldDef> safeFields() {
            return fields == null ? List.of() : fields;
        }
        public String effectiveKind() {
            if (kind == null || kind.isBlank()) return TypeKinds.OBJECT;
            return TypeKinds.CONTENT_ITEM.equalsIgnoreCase(kind) ? TypeKinds.CONTENT_ITEM : kind.toLowerCase();
        }
    }

    /** Enum hybrid presentation defaults: value -> badge
     *  background/text color + canonical icon name. Form/Page
     *  properties may override per value. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record EnumStyle(
            @JsonInclude(JsonInclude.Include.NON_NULL) String background,
            @JsonInclude(JsonInclude.Include.NON_NULL) String color,
            @JsonInclude(JsonInclude.Include.NON_NULL) String icon) {
    }

    /**
     * Dictionary field. The components after {@code order} are the
     * additive-only core-generic GĐ1 extension (gd1-design.md §2.1):
     * all optional, {@code null} when absent, ignored by the existing
     * dictionary validators so dictionary behaviour for form, service
     * and data object consumers does not change. Expressions are kept
     * as opaque source strings here; the dictionary does not parse or
     * type-check them (that is recordmodel/expression territory).
     * {@code @JsonInclude(NON_NULL)} on each new component keeps the
     * serialized shape of pre-GĐ1 definitions byte-identical: a field
     * that never set the new components does not gain new JSON keys.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FieldDef(String name, String typeRef, boolean required, String pattern,
                           Map<String, String> labels, Integer order,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String referenceType,
                           @JsonInclude(JsonInclude.Include.NON_NULL) Boolean unique,
                           @JsonInclude(JsonInclude.Include.NON_NULL) Boolean indexed,
                           @JsonInclude(JsonInclude.Include.NON_NULL) Boolean searchable,
                           @JsonInclude(JsonInclude.Include.NON_NULL) Boolean aggregatable,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String defaultExpression,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String computedExpression,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String minValue,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String maxValue,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String onDeleteBehavior) {

        /** Pre-GĐ1 constructor, kept so every existing caller compiles unchanged. */
        public FieldDef(String name, String typeRef, boolean required, String pattern,
                        Map<String, String> labels, Integer order) {
            this(name, typeRef, required, pattern, labels, order,
                    null, null, null, null, null, null, null, null, null, null);
        }

        public boolean uniqueOrFalse() {
            return Boolean.TRUE.equals(unique);
        }

        public boolean indexedOrFalse() {
            return Boolean.TRUE.equals(indexed);
        }

        public boolean searchableOrFalse() {
            return Boolean.TRUE.equals(searchable);
        }

        public boolean aggregatableOrFalse() {
            return Boolean.TRUE.equals(aggregatable);
        }
    }
}
