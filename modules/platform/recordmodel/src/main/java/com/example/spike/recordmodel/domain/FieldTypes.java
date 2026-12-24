package com.example.spike.recordmodel.domain;

import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.TypeKinds;
import com.example.spike.expression.api.ExprType;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;

/**
 * Phân loại kiểu của một trường để validator, promotion slot và đếm
 * bẩn dùng chung một cách hiểu: {@code typeRef} primitive của
 * dictionary, kiểu dictionary (enum/object/array/contentItem) hoặc
 * loại trường recordmodel (reference/child/relation).
 */
public final class FieldTypes {

    public enum Category {
        TEXT, NUMERIC, BOOLEAN, DATE, ENUM, CONTENT, OBJECT, ARRAY,
        REFERENCE, CHILD_COLLECTION, RELATION, UNKNOWN
    }

    /** Nhóm slot promotion trên {@code record_instance} (Flyway V32). */
    public enum SlotKind { TEXT, NUMERIC, TIMESTAMP, BOOLEAN }

    private FieldTypes() {
    }

    public static Category category(FieldDef field,
                                    DataDictionaryDefinition dictionary) {
        if (field == null) {
            return Category.UNKNOWN;
        }
        return switch (field.effectiveKind()) {
            case REFERENCE -> Category.REFERENCE;
            case CHILD_COLLECTION -> Category.CHILD_COLLECTION;
            case RELATION -> Category.RELATION;
            case SCALAR -> scalarCategory(field.typeRef(), dictionary);
        };
    }

    public static Category scalarCategory(String typeRef,
                                          DataDictionaryDefinition dictionary) {
        if (typeRef == null || typeRef.isBlank()) {
            return Category.UNKNOWN;
        }
        switch (typeRef) {
            case "string":
                return Category.TEXT;
            case "integer", "long", "decimal", "double", "float":
                return Category.NUMERIC;
            case "boolean":
                return Category.BOOLEAN;
            case "date":
                return Category.DATE;
            case TypeKinds.CONTENT_ITEM:
                return Category.CONTENT;
            default:
                break;
        }
        if (dictionary == null) {
            return Category.UNKNOWN;
        }
        DataDictionaryDefinition.TypeDef type = dictionary.type(typeRef);
        if (type == null) {
            return Category.UNKNOWN;
        }
        return switch (type.effectiveKind()) {
            case TypeKinds.ENUM -> Category.ENUM;
            case TypeKinds.OBJECT -> Category.OBJECT;
            case TypeKinds.ARRAY -> Category.ARRAY;
            case TypeKinds.CONTENT_ITEM -> Category.CONTENT;
            case TypeKinds.PRIMITIVE -> scalarCategory(type.name(), null);
            default -> Category.UNKNOWN;
        };
    }

    /** Kiểu tĩnh phía biểu thức; OBJECT/ARRAY không địa chỉ hoá được. */
    public static ExprType exprType(Category category) {
        return switch (category) {
            case TEXT -> ExprType.STRING;
            case NUMERIC -> ExprType.DECIMAL;
            case BOOLEAN -> ExprType.BOOLEAN;
            case DATE -> ExprType.DATE;
            case ENUM -> ExprType.ENUM;
            case REFERENCE -> ExprType.REFERENCE;
            case CHILD_COLLECTION -> ExprType.CHILD_COLLECTION;
            case CONTENT, OBJECT, ARRAY, RELATION, UNKNOWN -> ExprType.UNKNOWN;
        };
    }

    /**
     * Slot promotion của trường, null nếu kiểu không promotion được
     * (object/array/child/relation). Reference promotion lên slot text
     * (UUID dạng chuỗi), date lên slot timestamp.
     */
    public static SlotKind slotKind(FieldDef field,
                                    DataDictionaryDefinition dictionary) {
        return switch (category(field, dictionary)) {
            case TEXT, ENUM, REFERENCE -> SlotKind.TEXT;
            case NUMERIC -> SlotKind.NUMERIC;
            case DATE -> SlotKind.TIMESTAMP;
            case BOOLEAN -> SlotKind.BOOLEAN;
            case CONTENT, OBJECT, ARRAY, CHILD_COLLECTION, RELATION, UNKNOWN -> null;
        };
    }

    /** Trần slot promotion mỗi loại bản ghi (gd1-design.md §4.3). */
    public static int slotLimit(SlotKind kind) {
        return switch (kind) {
            case TEXT, NUMERIC -> 4;
            case TIMESTAMP, BOOLEAN -> 2;
        };
    }

    public static boolean isIntegralType(String typeRef) {
        return "integer".equals(typeRef) || "long".equals(typeRef);
    }

    public static boolean isScalarKind(FieldDef field) {
        return field != null && field.effectiveKind() == FieldKind.SCALAR;
    }
}
