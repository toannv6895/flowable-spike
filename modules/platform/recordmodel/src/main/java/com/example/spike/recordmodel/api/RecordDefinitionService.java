package com.example.spike.recordmodel.api;

import java.util.List;
import java.util.Optional;

/**
 * Vòng đời định nghĩa: draft → validate → publish đóng băng.
 * Soạn qua API JSON ở GĐ1; đăng ký model type/builder là GĐ6.
 * Mọi lệnh nhận tenant + user tường minh; principal rỗng bị từ chối
 * ở lớp http, không kế thừa "unset = system bypass" (cổng E4).
 */
public interface RecordDefinitionService {

    RecordTypeDefinition saveDraft(String tenantId, String userId,
                                   RecordTypeDefinition draft);

    Optional<RecordTypeDefinition> draft(String tenantId, String typeKey);

    Optional<RecordTypeDefinition> published(String tenantId, String typeKey);

    Optional<RecordTypeDefinition> publishedVersion(String tenantId,
                                                    String typeKey, int version);

    List<RecordTypeDefinition> versions(String tenantId, String typeKey);

    /** Định nghĩa hiện hành từng loại (draft ưu tiên) cho catalog. */
    default List<RecordTypeDefinition> listCurrent(String tenantId) {
        return List.of();
    }

    /** Validate + báo cáo tương thích + cảnh báo biểu thức legacy. */
    CompatibilityReport validate(String tenantId, String typeKey);

    RecordTypeDefinition publish(String tenantId, String userId, String typeKey);
}
