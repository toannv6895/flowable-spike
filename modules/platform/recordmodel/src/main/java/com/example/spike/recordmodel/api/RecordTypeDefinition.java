package com.example.spike.recordmodel.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Định nghĩa loại bản ghi một version. Publish đóng băng bất biến +
 * {@code contentHash} SHA-256 trên JSON chuẩn hoá; sửa draft không
 * đổi bản published. {@code allowedGroups} rỗng = chỉ admin tenant
 * (fail-closed cho loại mới, cổng E4); loại chuyển đổi từ cũ chép
 * nguyên allowedGroups cũ tường minh.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RecordTypeDefinition(String tenantId, String typeKey,
                                   int version, DefinitionStatus status,
                                   String dictionaryKey,
                                   List<FieldDef> fields,
                                   List<String> allowedGroups,
                                   String initialStatus,
                                   String contentHash,
                                   Map<String, String> labels,
                                   List<StateTransition> transitions,
                                   List<RecordConstraint> constraints,
                                   List<String> lockedStatuses) {

    /** Tương thích GĐ1: định nghĩa chưa khai máy trạng thái. */
    public RecordTypeDefinition(String tenantId, String typeKey,
                                int version, DefinitionStatus status,
                                String dictionaryKey,
                                List<FieldDef> fields,
                                List<String> allowedGroups,
                                String initialStatus,
                                String contentHash,
                                Map<String, String> labels) {
        this(tenantId, typeKey, version, status, dictionaryKey, fields,
                allowedGroups, initialStatus, contentHash, labels,
                List.of(), List.of(), List.of());
    }

    /** Tương thích: chưa khai ràng buộc/trạng thái khoá. */
    public RecordTypeDefinition(String tenantId, String typeKey,
                                int version, DefinitionStatus status,
                                String dictionaryKey,
                                List<FieldDef> fields,
                                List<String> allowedGroups,
                                String initialStatus,
                                String contentHash,
                                Map<String, String> labels,
                                List<StateTransition> transitions) {
        this(tenantId, typeKey, version, status, dictionaryKey, fields,
                allowedGroups, initialStatus, contentHash, labels,
                transitions, List.of(), List.of());
    }

    /** Tương thích: chưa khai trạng thái khoá. */
    public RecordTypeDefinition(String tenantId, String typeKey,
                                int version, DefinitionStatus status,
                                String dictionaryKey,
                                List<FieldDef> fields,
                                List<String> allowedGroups,
                                String initialStatus,
                                String contentHash,
                                Map<String, String> labels,
                                List<StateTransition> transitions,
                                List<RecordConstraint> constraints) {
        this(tenantId, typeKey, version, status, dictionaryKey, fields,
                allowedGroups, initialStatus, contentHash, labels,
                transitions, constraints, List.of());
    }

    /** Trạng thái khoá sửa/xoá/thêm dòng con tường minh. */
    @JsonIgnore
    public List<String> safeLockedStatuses() {
        return lockedStatuses == null ? List.of() : lockedStatuses;
    }

    public enum DefinitionStatus { DRAFT, PUBLISHED, RETIRED }

    /** Truong sensitive + computed/default suy dien tu sensitive. */
    @JsonIgnore
    public java.util.Set<String> taintedFieldNames() {
        return FieldSensitivity.taintedFieldNames(safeFields());
    }

    @JsonIgnore
    public List<FieldDef> safeFields() {
        return fields == null ? List.of() : fields;
    }

    @JsonIgnore
    public FieldDef field(String name) {
        return safeFields().stream()
                .filter(f -> f != null && name != null && name.equals(f.name())).findFirst().orElse(null);
    }

    /** Rỗng = chỉ admin tenant (fail-closed, cổng E4). */
    @JsonIgnore
    public List<String> safeAllowedGroups() {
        return allowedGroups == null ? List.of() : allowedGroups;
    }

    /** Rỗng = chưa khai máy trạng thái, mọi transition bị từ chối. */
    @JsonIgnore
    public List<StateTransition> safeTransitions() {
        return transitions == null ? List.of() : transitions;
    }

    @JsonIgnore
    public StateTransition transition(String name) {
        return safeTransitions().stream()
                .filter(t -> t != null && name != null
                        && name.equals(t.name()))
                .findFirst().orElse(null);
    }

    /** Rỗng = không ràng buộc khai báo nào ngoài trường/unique. */
    @JsonIgnore
    public List<RecordConstraint> safeConstraints() {
        return constraints == null ? List.of() : constraints;
    }

    @JsonIgnore
    public Map<String, String> safeLabels() {
        return labels == null ? Map.of() : labels;
    }
}
