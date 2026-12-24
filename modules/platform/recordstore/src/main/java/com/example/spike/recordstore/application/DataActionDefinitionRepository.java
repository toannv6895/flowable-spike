package com.example.spike.recordstore.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.example.spike.recordstore.api.DataActionDefinition;

/**
 * Lưu trữ định nghĩa hành động theo version (bảng
 * {@code data_action_definition}, Flyway V37). Bản cài thật chạy
 * JDBC trên PostgreSQL; profile khác nhận stub ném 503 rõ ràng,
 * cùng mẫu {@code record_definition} GĐ1.
 */
public interface DataActionDefinitionRepository {

    Optional<DataActionDefinition> findDraft(String tenantId,
                                             String actionKey);

    /** Version published hiện hành (duy nhất một bản ở trạng thái này). */
    Optional<DataActionDefinition> findPublished(String tenantId,
                                                 String actionKey);

    /** Một version bất kỳ đã publish (published hoặc retired). */
    Optional<DataActionDefinition> findVersion(String tenantId,
                                               String actionKey,
                                               int version);

    /** Mọi version đã publish, tăng dần theo version. */
    List<DataActionDefinition> findVersions(String tenantId,
                                            String actionKey);

    /** Mọi actionKey của tenant có draft hoặc bản published. */
    List<String> findActionKeys(String tenantId);

    /** Version lớn nhất đã tồn tại (draft hoặc published), 0 nếu chưa có. */
    int maxVersion(String tenantId, String actionKey);

    /**
     * Ghi draft: tạo mới hoặc cập nhật draft duy nhất của
     * (tenant, actionKey). Không bao giờ chạm bản published/retired.
     */
    DataActionDefinition upsertDraft(DataActionDefinition draft,
                                     String userId, Instant now);

    /**
     * Đóng băng draft thành published nguyên tử: bản published cũ
     * chuyển retired, draft chuyển published kèm content hash.
     * Trả false nếu draft không còn ở trạng thái draft (đua publish).
     */
    boolean markPublished(DataActionDefinition published, String userId,
                          Instant now);

    /**
     * Gỡ bản published hiện hành thành retired (công tắc tắt thi
     * hành mới). Trả false nếu không còn bản published hiện hành.
     */
    boolean markRetired(String tenantId, String actionKey, String userId,
                        Instant now);
}
