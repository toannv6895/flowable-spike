package com.example.spike.recordmodel.domain;

import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.expression.api.ExprType;
import com.example.spike.expression.api.SchemaView;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;

/**
 * {@link SchemaView} của một loại bản ghi cho type-checker biểu thức:
 * trường cấp một, trường dòng con ({@code lines.amount}) và trường qua
 * reference một cấp ({@code customer.name}). Loại đích/dòng con tra
 * qua {@code lookup} (định nghĩa cùng tenant); không tra được thì trả
 * {@link ExprType#UNKNOWN} để type-checker không kết luận sai, còn
 * validator chịu trách nhiệm báo loại đích không tồn tại.
 */
public final class RecordSchemaView implements SchemaView {

    /**
     * Trường hệ thống chỉ-đọc mà guard transition được đọc (F-04:
     * SoD {@code $record.createdBy != $currentUser}, trạng thái).
     * Chỉ bật cho guard; computed/default giữ schema trường khai
     * báo như GĐ1.
     */
    private static final Map<String, ExprType> SYSTEM_FIELDS = Map.of(
            "status", ExprType.STRING,
            "createdBy", ExprType.STRING,
            "updatedBy", ExprType.STRING,
            "id", ExprType.STRING,
            "createdAt", ExprType.DATETIME,
            "updatedAt", ExprType.DATETIME,
            "rowVersion", ExprType.DECIMAL);

    private final RecordTypeDefinition definition;
    private final DataDictionaryDefinition dictionary;
    private final Function<String, Optional<RecordTypeDefinition>> lookup;
    private final boolean includeSystemFields;

    public RecordSchemaView(RecordTypeDefinition definition,
                            DataDictionaryDefinition dictionary,
                            Function<String, Optional<RecordTypeDefinition>> lookup) {
        this(definition, dictionary, lookup, false);
    }

    public RecordSchemaView(RecordTypeDefinition definition,
                            DataDictionaryDefinition dictionary,
                            Function<String, Optional<RecordTypeDefinition>> lookup,
                            boolean includeSystemFields) {
        this.definition = definition;
        this.dictionary = dictionary;
        this.lookup = lookup == null ? key -> Optional.empty() : lookup;
        this.includeSystemFields = includeSystemFields;
    }

    @Override
    public Optional<ExprType> fieldType(String field) {
        if (includeSystemFields && SYSTEM_FIELDS.containsKey(field)) {
            return Optional.of(SYSTEM_FIELDS.get(field));
        }
        FieldDef def = definition.field(field);
        if (def == null) {
            return Optional.empty();
        }
        return Optional.of(FieldTypes.exprType(FieldTypes.category(def, dictionary)));
    }

    @Override
    public Optional<ExprType> childFieldType(String collection, String field) {
        FieldDef def = definition.field(collection);
        if (def == null || def.effectiveKind() != FieldKind.CHILD_COLLECTION) {
            return Optional.empty();
        }
        if (def.child() == null || def.child().childTypeKey() == null) {
            return Optional.of(ExprType.UNKNOWN);
        }
        return lookup.apply(def.child().childTypeKey())
                .map(childDef -> childDef.field(field))
                .map(childField -> FieldTypes.exprType(
                        FieldTypes.category(childField, dictionary)))
                .or(() -> Optional.of(ExprType.UNKNOWN));
    }

    @Override
    public Optional<ExprType> referenceFieldType(String field, String targetField) {
        FieldDef def = definition.field(field);
        if (def == null || def.effectiveKind() != FieldKind.REFERENCE) {
            return Optional.empty();
        }
        if (def.reference() == null || def.reference().targetTypeKey() == null) {
            return Optional.of(ExprType.UNKNOWN);
        }
        return lookup.apply(def.reference().targetTypeKey())
                .map(targetDef -> targetDef.field(targetField))
                .map(target -> FieldTypes.exprType(
                        FieldTypes.category(target, dictionary)))
                .or(() -> Optional.of(ExprType.UNKNOWN));
    }
}
