package com.example.spike.dataobject.application;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.TypeKinds;
import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import org.springframework.stereotype.Component;

/**
 * Chuyển đổi một chiều DataObjectDefinition + dictionary TypeDef →
 * RecordTypeDefinition (gd1-design.md §5.2). Không ghi đè định nghĩa
 * cũ; trường mới mặc định đúng hành vi cũ (không indexed/searchable/
 * aggregatable/unique thêm, không computed/default bịa ra).
 *
 * <p>Hai điểm lệch có chủ đích, đều hiện trong cảnh báo chạy khô:
 * <ul>
 *   <li>{@code allowedGroups} rỗng phía cũ nghĩa là mọi người trong
 *   tenant được dùng, phía record rỗng nghĩa là chỉ admin tenant
 *   (fail-closed E4). Chép nguyên rỗng sẽ đổi hành vi API cũ, nên
 *   định nghĩa record nhận nhóm tổng hợp {@link #LEGACY_OPEN_GROUP}
 *   và adapter gắn nhóm đó vào actor sau khi kiểm tra phía cũ đã
 *   qua. API mới gọi thẳng không có nhóm này nên vẫn fail-closed.</li>
 *   <li>Trường trùng tên hệ thống (id/status/tenantId/...) được giữ
 *   nguyên tên — đổi tên là đổi dữ liệu. Validator recordmodel có
 *   thể chặn publish; khi đó cắt chuyển bị chặn tường minh, chờ
 *   quyết định phía recordmodel, không tự ý đổi tên.</li>
 * </ul>
 */
@Component
public class DefinitionConverter {

    public static final String LEGACY_OPEN_GROUP = "__legacy_open__";
    public static final String INITIAL_STATUS = "active";
    private static final Set<String> SYSTEM_FIELD_NAMES = Set.of(
            "id", "status", "tenantId", "typeKey", "typeVersion",
            "parentId", "lineNo", "businessKey", "externalId",
            "rowVersion", "createdAt", "createdBy", "updatedAt",
            "updatedBy", "deletedAt", "deletedBy");

    public record Result(RecordTypeDefinition definition,
                         List<String> warnings,
                         Set<String> numericFields,
                         Set<String> knownFields,
                         Set<String> derivedFields,
                         Set<String> uniqueFields) {
    }

    public Result convert(DataObjectDefinition definition,
                          DataDictionaryDefinition dictionary) {
        List<String> warnings = new ArrayList<>();
        List<FieldDef> fields = new ArrayList<>();
        Set<String> numericFields = new LinkedHashSet<>();
        Set<String> knownFields = new LinkedHashSet<>();
        Set<String> derivedFields = new LinkedHashSet<>();
        Set<String> uniqueFields = new LinkedHashSet<>();

        DataDictionaryDefinition.TypeDef type = null;
        if (definition.dictionaryKey() == null || definition.typeName() == null) {
            warnings.add("NO_DICTIONARY_TYPE: definition has no dictionaryKey/typeName; "
                    + "record fields come from fieldMappings only, data passes through");
        } else if (dictionary == null) {
            warnings.add("DICTIONARY_NOT_FOUND: " + definition.dictionaryKey()
                    + "; record fields come from fieldMappings only");
        } else {
            type = dictionary.type(definition.typeName());
            if (type == null) {
                warnings.add("TYPE_NOT_FOUND: " + definition.typeName()
                        + " in dictionary " + definition.dictionaryKey());
            } else if (!TypeKinds.OBJECT.equals(type.effectiveKind())) {
                warnings.add("TYPE_NOT_OBJECT: " + definition.typeName()
                        + " kind=" + type.effectiveKind()
                        + "; no record fields derived");
                type = null;
            }
        }

        if (type != null) {
            for (DataDictionaryDefinition.FieldDef field : type.safeFields()) {
                fields.add(toRecordField(field));
                knownFields.add(field.name());
                if (RecordDataConverter.NUMERIC_TYPE_REFS.contains(field.typeRef())) {
                    numericFields.add(field.name());
                }
                if (field.computedExpression() != null
                        && !field.computedExpression().isBlank()
                        || field.defaultExpression() != null
                        && !field.defaultExpression().isBlank()) {
                    derivedFields.add(field.name());
                }
                if (field.uniqueOrFalse()) {
                    uniqueFields.add(field.name());
                }
                if (SYSTEM_FIELD_NAMES.contains(field.name())) {
                    warnings.add("SYSTEM_FIELD_NAME: field '" + field.name()
                            + "' collides with a record system field; kept as-is, "
                            + "recordmodel publish may reject it");
                }
            }
        }

        if (definition.fieldMappings() != null) {
            for (DataObjectDefinition.FieldMapping mapping : definition.fieldMappings()) {
                if (mapping.name() != null && knownFields.add(mapping.name())) {
                    fields.add(new FieldDef(mapping.name(), "string", FieldKind.SCALAR,
                            false, false, false, false, false,
                            null, null, null, null, null, null, null, null,
                            Map.of(), null, false, false, null, null));
                    warnings.add("FIELD_FROM_MAPPING_ONLY: '" + mapping.name()
                            + "' not in dictionary type; converted as optional string");
                }
            }
        }

        if (fields.size() > 100) {
            warnings.add("FIELD_LIMIT: " + fields.size()
                    + " fields exceeds the recordmodel cap of 100; publish will reject");
        }
        if (definition.lookupKeyField() != null
                && !knownFields.contains(definition.lookupKeyField())) {
            warnings.add("LOOKUP_FIELD_NOT_IN_TYPE: '" + definition.lookupKeyField()
                    + "' becomes business_key from the legacy column");
        }
        if (definition.externalIdField() != null
                && !knownFields.contains(definition.externalIdField())) {
            warnings.add("EXTERNAL_ID_FIELD_NOT_IN_TYPE: '" + definition.externalIdField()
                    + "' becomes external_id from the legacy column");
        }

        List<String> allowedGroups = definition.safeAllowedGroups();
        if (allowedGroups.isEmpty()) {
            allowedGroups = List.of(LEGACY_OPEN_GROUP);
            warnings.add("ALLOWED_GROUPS_EMPTY: legacy open-to-tenant converted to "
                    + "synthetic group " + LEGACY_OPEN_GROUP
                    + " so the old API keeps its behaviour while the new API "
                    + "stays fail-closed");
        }

        String label = definition.name() == null ? definition.key() : definition.name();
        RecordTypeDefinition converted = new RecordTypeDefinition(
                definition.effectiveTenant(), definition.key(), 0,
                RecordTypeDefinition.DefinitionStatus.DRAFT,
                definition.dictionaryKey(), List.copyOf(fields),
                List.copyOf(allowedGroups), INITIAL_STATUS, null,
                Map.of("en", label));
        return new Result(converted, List.copyOf(warnings),
                Set.copyOf(numericFields), Set.copyOf(knownFields),
                Set.copyOf(derivedFields), Set.copyOf(uniqueFields));
    }

    private FieldDef toRecordField(DataDictionaryDefinition.FieldDef field) {
        // projectable=false: change log phía record không đổ toàn bộ
        // dữ liệu cũ vào payload khi chưa ai phân loại nhạy cảm;
        // sensitive=false vì phía cũ chưa có khái niệm này (GĐ5).
        // Q2: dictionary constraints carry into the record definition
        // instead of being dropped at cutover.
        return new FieldDef(field.name(), field.typeRef(), FieldKind.SCALAR,
                field.required(), field.uniqueOrFalse(), field.indexedOrFalse(),
                field.searchableOrFalse(), field.aggregatableOrFalse(),
                expr(field.defaultExpression()), expr(field.computedExpression()),
                field.pattern(), field.minValue(), field.maxValue(), null,
                null, null,
                field.labels() == null ? Map.of() : field.labels(),
                field.order(), false, field.sensitiveOrFalse(), null, null);
    }

    private com.example.spike.expression.api.ExpressionSource expr(String source) {
        return source == null || source.isBlank() ? null
                : new com.example.spike.expression.api.ExpressionSource(
                        source, null, 1, true);
    }

    /** Nhóm actor phía record cho một definition đã chuyển đổi. */
    public static List<String> recordAllowedGroups(DataObjectDefinition definition) {
        return definition.safeAllowedGroups().isEmpty()
                ? List.of(LEGACY_OPEN_GROUP)
                : definition.safeAllowedGroups();
    }
}
