package com.example.spike.recordstore.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.recordmodel.api.FieldDef;
import com.example.spike.recordmodel.api.FieldKind;
import com.example.spike.recordmodel.api.RecordTypeDefinition;
import com.example.spike.recordmodel.api.StateTransition;
import com.example.spike.recordstore.api.ActorContext;

/**
 * Ảnh chụp một version định nghĩa đã publish mà recordstore đang
 * thi hành, kèm sàn phân quyền mức loại (cổng E4): {@code
 * allowedGroups} rỗng = chỉ admin tenant (fail-closed cho loại
 * mới); có nhóm = actor thuộc một trong các nhóm đó hoặc admin.
 * Không có đường nào bỏ qua kiểm này trong store.
 */
public record DefinitionSnapshot(RecordTypeDefinition definition) {

    public static final String ADMIN_GROUP = "admin";

    /** Tên hệ thống client không được ghi qua data. */
    public static final Set<String> SYSTEM_FIELDS = Set.of(
            "id", "tenantId", "typeKey", "typeVersion", "parentId",
            "lineNo", "businessKey", "externalId", "rowVersion",
            "createdAt", "createdBy", "updatedAt", "updatedBy",
            "deletedAt", "deletedBy", "source");

    public String tenantId() {
        return definition.tenantId();
    }

    public String typeKey() {
        return definition.typeKey();
    }

    public int version() {
        return definition.version();
    }

    public List<FieldDef> fields() {
        return definition.safeFields();
    }

    public FieldDef field(String name) {
        return definition.field(name);
    }

    public Map<String, FieldDef> fieldMap() {
        Map<String, FieldDef> map = new LinkedHashMap<>();
        for (FieldDef field : fields()) {
            map.put(field.name(), field);
        }
        return map;
    }

    public List<FieldDef> promotedFields() {
        return fields().stream().filter(FieldTypes::isPromoted).toList();
    }

    public List<FieldDef> childCollections() {
        return fields().stream()
                .filter(f -> f.effectiveKind() == FieldKind.CHILD_COLLECTION)
                .toList();
    }

    public String initialStatus() {
        String status = definition.initialStatus();
        return status == null || status.isBlank() ? "active" : status;
    }

    /**
     * Trạng thái vòng đời đã khoá (ADR-0003): là đích của một cạnh
     * và không là nguồn của cạnh nào (trạng thái cuối). Bản ghi ở
     * trạng thái này không sửa/xoá/thêm dòng con được qua mọi đường
     * ghi. Loại chưa khai transition không khoá trạng thái nào.
     */
    public boolean isLockedStatus(String status) {
        if (status == null) {
            return false;
        }
        if (definition.safeLockedStatuses().contains(status)) {
            return true;
        }
        if (definition.safeTransitions().isEmpty()) {
            return false;
        }
        boolean isTarget = false;
        for (StateTransition t : definition.safeTransitions()) {
            if (t == null) {
                continue;
            }
            if (t.safeFromStatuses().contains(status)) {
                return false;
            }
            if (status.equals(t.toStatus())) {
                isTarget = true;
            }
        }
        return isTarget;
    }

    /**
     * Quyền gọi một cạnh (ADR-0003, giao với sàn loại đã kiểm ở
     * {@link #actorAllowed}): callerGroups rỗng = thừa hưởng sàn
     * loại; có khai = admin hoặc thuộc một nhóm khai.
     */
    public boolean callerAllowed(ActorContext actor, StateTransition t) {
        if (actor.groups().contains(ADMIN_GROUP)
                || t.safeCallerGroups().isEmpty()) {
            return true;
        }
        return t.safeCallerGroups().stream()
                .anyMatch(actor.groups()::contains);
    }

    /** Sàn fail-closed tenant + loại; tenant đã lọc ở truy vấn DB. */
    public boolean actorAllowed(ActorContext actor) {
        if (actor.groups().contains(ADMIN_GROUP)) {
            return true;
        }
        List<String> allowed = definition.allowedGroups() == null
                ? List.of() : definition.allowedGroups();
        return allowed.stream().anyMatch(actor.groups()::contains);
    }
}
