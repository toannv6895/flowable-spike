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
                                   Map<String, String> labels) {

    public enum DefinitionStatus { DRAFT, PUBLISHED, RETIRED }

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

    @JsonIgnore
    public Map<String, String> safeLabels() {
        return labels == null ? Map.of() : labels;
    }
}
