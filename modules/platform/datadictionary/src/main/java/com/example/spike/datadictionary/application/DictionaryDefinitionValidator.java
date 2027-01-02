package com.example.spike.datadictionary.application;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.DataDictionaryException;
import com.example.spike.datadictionary.api.DictionaryFieldTaint;
import com.example.spike.datadictionary.api.ErrorCodes;
import com.example.spike.datadictionary.api.TypeKinds;
import org.springframework.stereotype.Component;

/** Validates dictionary definitions at deploy time: keys, unique types, resolvable type references. */
@Component
public class DictionaryDefinitionValidator {

    public void validate(DataDictionaryDefinition definition) {
        if (definition == null || definition.key() == null || definition.key().isBlank()) {
            throw invalid("Dictionary key is required");
        }
        if (definition.safeTypes().isEmpty()) {
            throw invalid("Dictionary must declare at least one type");
        }
        Set<String> names = new HashSet<>();
        for (DataDictionaryDefinition.TypeDef type : definition.safeTypes()) {
            if (type.name() == null || type.name().isBlank()) {
                throw invalid("Every type needs a name");
            }
            if (!names.add(type.name())) {
                throw invalid("Duplicate type " + type.name());
            }
        }
        for (DataDictionaryDefinition.TypeDef type : definition.safeTypes()) {
            if (TypeKinds.ARRAY.equals(type.effectiveKind())) {
                requireResolvable(definition, type.itemType(), "itemType of " + type.name());
            }
            Set<String> fieldNames = new HashSet<>();
            for (DataDictionaryDefinition.FieldDef field : type.safeFields()) {
                if (field.name() == null || field.name().isBlank()) {
                    throw invalid("Every field of " + type.name() + " needs a name");
                }
                if (!fieldNames.add(field.name())) {
                    throw invalid("Duplicate field " + type.name() + "." + field.name());
                }
                requireResolvable(definition, field.typeRef(), "field " + type.name() + "." + field.name());
                validateConstraints(definition, type, field);
                // QA Q2 vong 2 deploy-gate: computed/default suy duoc
                // taint thi runtime mask (pay2=salary*2 deploy duoc,
                // bi mask); khong suy duoc (parse fail/dinh danh la)
                // trong type co sensitive thi chan deploy, khong de
                // lot thanh oracle. Dinh nghia cu da deploy duoc
                // runtime mask fail-closed.
                String unprovable = DictionaryFieldTaint
                        .unprovableReason(definition, type, field);
                if (unprovable != null) {
                    throw invalid("Computed/default field "
                            + type.name() + "." + field.name()
                            + " cannot be proven free of sensitive "
                            + "fields (" + unprovable + "); fix the "
                            + "expression or mark the field sensitive");
                }
            }
        }
    }

    /** Q2: constraint declarations are enforced, not ignored. */
    private boolean isSearchable(DataDictionaryDefinition definition, String typeRef) {
        if ("string".equals(typeRef)) {
            return true;
        }
        var referenced = definition.type(typeRef);
        return referenced != null
                && TypeKinds.ENUM.equals(referenced.effectiveKind());
    }

    private boolean isScalar(DataDictionaryDefinition definition, String typeRef) {
        if (TypeKinds.PRIMITIVES.contains(typeRef)) {
            return true;
        }
        var referenced = definition.type(typeRef);
        return referenced != null && (TypeKinds.ENUM.equals(referenced.effectiveKind())
                || TypeKinds.PRIMITIVE.equals(referenced.effectiveKind()));
    }

    private void validateConstraints(DataDictionaryDefinition definition,
                                     DataDictionaryDefinition.TypeDef type,
                                     DataDictionaryDefinition.FieldDef field) {
        String where = type.name() + "." + field.name();
        if (field.pattern() != null && !field.pattern().isBlank()) {
            try {
                Pattern.compile(field.pattern());
            } catch (PatternSyntaxException e) {
                throw invalid("Invalid pattern for " + where + ": " + e.getDescription());
            }
        }
        BigDecimal min = parseBound(field.minValue(), where, "minValue");
        BigDecimal max = parseBound(field.maxValue(), where, "maxValue");
        if (min != null && max != null && min.compareTo(max) > 0) {
            throw invalid("minValue exceeds maxValue for " + where);
        }
        if (field.minValue() != null && field.maxValue() != null
                && (min == null || max == null)
                && field.minValue().compareTo(field.maxValue()) > 0) {
            throw invalid("minValue exceeds maxValue for " + where);
        }
        if (field.onDeleteBehavior() != null && !field.onDeleteBehavior().isBlank()
                && !ON_DELETE.contains(field.onDeleteBehavior().trim().toUpperCase(java.util.Locale.ROOT))) {
            throw invalid("onDeleteBehavior for " + where
                    + " must be one of RESTRICT, CASCADE, SET_NULL, NO_ACTION");
        }
        boolean computed = field.computedExpression() != null
                && !field.computedExpression().isBlank();
        if (computed && field.required()) {
            throw invalid("Computed field " + where + " cannot be required (server-derived)");
        }
        if (computed && field.uniqueOrFalse()) {
            throw invalid("Computed field " + where + " cannot be unique");
        }
        if (field.searchableOrFalse() && !isSearchable(definition, field.typeRef())) {
            throw invalid("searchable (substring search) requires a string/enum field: "
                    + type.name() + "." + field.name());
        }
        if ((field.uniqueOrFalse() || field.indexedOrFalse() || field.searchableOrFalse())
                && !isScalar(definition, field.typeRef())) {
            throw invalid("unique/indexed/searchable require a primitive field: " + where);
        }
        if (field.referenceType() != null && !field.referenceType().isBlank()
                && field.onDeleteBehavior() == null) {
            // Reference without explicit onDelete defaults to RESTRICT at
            // runtime; declaration stays valid for compatibility.
        }
    }

    private BigDecimal parseBound(String bound, String where, String name) {
        if (bound == null || bound.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(bound.trim());
        } catch (NumberFormatException e) {
            return null; // date/string bound, compared lexically at runtime
        }
    }

    static final java.util.Set<String> ON_DELETE =
            java.util.Set.of("RESTRICT", "CASCADE", "SET_NULL", "NO_ACTION");

    private void requireResolvable(DataDictionaryDefinition definition, String typeRef, String where) {
        if (typeRef == null || typeRef.isBlank()) {
            throw invalid("Missing type reference for " + where);
        }
        if (!TypeKinds.PRIMITIVES.contains(typeRef) && definition.type(typeRef) == null) {
            throw invalid("Unknown type " + typeRef + " referenced by " + where);
        }
    }

    private DataDictionaryException invalid(String message) {
        return new DataDictionaryException(ErrorCodes.DEFINITION_INVALID, 400, message);
    }
}
