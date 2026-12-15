package com.example.spike.datadictionary.application;

import java.util.HashSet;
import java.util.Set;

import com.example.spike.datadictionary.domain.DataDictionaryDefinition;
import com.example.spike.datadictionary.domain.DataDictionaryException;
import com.example.spike.datadictionary.domain.ErrorCodes;
import com.example.spike.datadictionary.domain.TypeKinds;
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
            for (DataDictionaryDefinition.FieldDef field : type.safeFields()) {
                if (field.name() == null || field.name().isBlank()) {
                    throw invalid("Every field of " + type.name() + " needs a name");
                }
                requireResolvable(definition, field.typeRef(), "field " + type.name() + "." + field.name());
            }
        }
    }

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
