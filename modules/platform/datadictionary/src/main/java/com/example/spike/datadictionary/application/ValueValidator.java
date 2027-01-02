package com.example.spike.datadictionary.application;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.ErrorCodes;
import com.example.spike.datadictionary.api.DataDictionaryException;
import com.example.spike.datadictionary.api.TypeKinds;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/** Validates a JSON value against a named dictionary type (required, pattern, nested, array, enum, contentItem). */
@Component
public class ValueValidator {

    public List<String> validate(DataDictionaryDefinition definition, String typeName, JsonNode value) {
        List<String> errors = new ArrayList<>();
        validateType(definition, typeName, value, typeName, errors);
        return errors;
    }

    public void validateOrThrow(DataDictionaryDefinition definition, String typeName, JsonNode value) {
        List<String> errors = validate(definition, typeName, value);
        if (!errors.isEmpty()) {
            throw new DataDictionaryException(ErrorCodes.VALUE_INVALID, 400,
                    "Value does not match type " + typeName + ": " + String.join("; ", errors));
        }
    }

    private void validateType(DataDictionaryDefinition def, String typeRef, JsonNode value, String path, List<String> errors) {
        if (typeRef == null || typeRef.isBlank()) {
            errors.add(path + ": missing type reference");
            return;
        }
        if (TypeKinds.PRIMITIVES.contains(typeRef)) {
            validatePrimitive(typeRef, value, path, errors);
            return;
        }
        DataDictionaryDefinition.TypeDef type = def.type(typeRef);
        if (type == null) {
            errors.add(path + ": unknown type " + typeRef);
            return;
        }
        switch (type.effectiveKind()) {
            case TypeKinds.OBJECT -> validateObject(def, type, value, path, errors);
            case TypeKinds.ARRAY -> {
                if (value == null || !value.isArray()) {
                    errors.add(path + ": must be an array");
                } else {
                    for (int i = 0; i < value.size(); i++) {
                        validateType(def, type.itemType(), value.get(i), path + "[" + i + "]", errors);
                    }
                }
            }
            case TypeKinds.ENUM -> {
                if (value == null || !value.isTextual()
                        || (type.enumValues() != null && !type.enumValues().contains(value.asText()))) {
                    errors.add(path + ": must be one of " + type.enumValues());
                }
            }
            case TypeKinds.CONTENT_ITEM -> validatePrimitive(TypeKinds.CONTENT_ITEM, value, path, errors);
            case TypeKinds.PRIMITIVE -> validatePrimitive(type.name(), value, path, errors);
            default -> errors.add(path + ": unsupported type kind " + type.kind());
        }
    }

    private void validateObject(DataDictionaryDefinition def, DataDictionaryDefinition.TypeDef type,
                                JsonNode value, String path, List<String> errors) {
        if (value == null || !value.isObject()) {
            errors.add(path + ": must be an object");
            return;
        }
        for (DataDictionaryDefinition.FieldDef field : type.safeFields()) {
            JsonNode fieldValue = value.get(field.name());
            String fieldPath = path + "." + field.name();
            if (fieldValue == null || fieldValue.isNull()) {
                boolean computed = field.computedExpression() != null
                        && !field.computedExpression().isBlank();
                if (field.required() && !computed) {
                    errors.add(fieldPath + ": is required");
                }
                continue;
            }
            validateType(def, field.typeRef(), fieldValue, fieldPath, errors);
            if (field.pattern() != null && !field.pattern().isBlank() && fieldValue.isTextual()
                    && !Pattern.matches(field.pattern(), fieldValue.asText())) {
                errors.add(fieldPath + ": must match pattern " + field.pattern());
            }
            validateRange(field, fieldValue, fieldPath, errors);
        }
    }

    /** Q2 min/max: numeric bounds compare numerically, others lexically (ISO dates). */
    private void validateRange(DataDictionaryDefinition.FieldDef field, JsonNode value,
                               String path, List<String> errors) {
        if (field.minValue() == null && field.maxValue() == null) {
            return;
        }
        java.math.BigDecimal numeric = null;
        if (value.isNumber()) {
            numeric = value.decimalValue();
        } else if (value.isTextual()) {
            try {
                numeric = new java.math.BigDecimal(value.asText().trim());
            } catch (NumberFormatException ignored) {
                numeric = null;
            }
        }
        if (field.minValue() != null && !field.minValue().isBlank()) {
            if (belowBound(numeric, value, field.minValue())) {
                errors.add(path + ": must be >= " + field.minValue());
            }
        }
        if (field.maxValue() != null && !field.maxValue().isBlank()) {
            if (aboveBound(numeric, value, field.maxValue())) {
                errors.add(path + ": must be <= " + field.maxValue());
            }
        }
    }

    private boolean belowBound(java.math.BigDecimal numeric, JsonNode value, String bound) {
        try {
            java.math.BigDecimal boundValue =
                    new java.math.BigDecimal(bound.trim());
            return numeric != null && numeric.compareTo(boundValue) < 0;
        } catch (NumberFormatException e) {
            return value.isTextual() && value.asText().compareTo(bound) < 0;
        }
    }

    private boolean aboveBound(java.math.BigDecimal numeric, JsonNode value, String bound) {
        try {
            java.math.BigDecimal boundValue =
                    new java.math.BigDecimal(bound.trim());
            return numeric != null && numeric.compareTo(boundValue) > 0;
        } catch (NumberFormatException e) {
            return value.isTextual() && value.asText().compareTo(bound) > 0;
        }
    }

    private void validatePrimitive(String type, JsonNode value, String path, List<String> errors) {
        if (value == null || value.isNull()) {
            errors.add(path + ": must not be null");
            return;
        }
        boolean ok = switch (type) {
            case "string", "date" -> value.isTextual();
            case "integer", "long" -> value.isIntegralNumber();
            case "double", "decimal", "float" -> value.isNumber();
            case "boolean" -> value.isBoolean();
            case TypeKinds.CONTENT_ITEM -> value.isObject()
                    && (value.hasNonNull("id") || value.hasNonNull("name"));
            default -> true;
        };
        if (!ok) {
            errors.add(path + ": must be of type " + type);
        }
    }
}
