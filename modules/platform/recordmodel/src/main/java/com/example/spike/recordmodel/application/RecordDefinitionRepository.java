package com.example.spike.recordmodel.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.example.spike.recordmodel.api.RecordTypeDefinition;

/**
 * Lưu trữ định nghĩa loại bản ghi theo version (bảng
 * {@code record_definition}, Flyway V32). Bản cài thật chạy JDBC trên
 * PostgreSQL; profile khác nhận stub ném 503 rõ ràng để app cũ boot
 * nguyên trạng (gd1-design.md §3).
 */
public interface RecordDefinitionRepository {

    Optional<RecordTypeDefinition> findDraft(String tenantId, String typeKey);

    /** Version published hiện hành (duy nhất một bản ở trạng thái này). */
    Optional<RecordTypeDefinition> findPublished(String tenantId, String typeKey);

    /** Một version bất kỳ đã publish (published hoặc retired). */
    Optional<RecordTypeDefinition> findVersion(String tenantId, String typeKey,
                                               int version);

    /** Mọi version đã publish, tăng dần theo version. */
    List<RecordTypeDefinition> findVersions(String tenantId, String typeKey);

    /** Mọi typeKey của tenant có draft hoặc bản published. */
    List<String> findTypeKeys(String tenantId);

    /** Version lớn nhất đã tồn tại (draft hoặc published), 0 nếu chưa có. */
    int maxVersion(String tenantId, String typeKey);

    /**
     * Ghi draft: tạo mới hoặc cập nhật draft duy nhất của (tenant, loại).
     * Không bao giờ chạm bản published/retired.
     */
    RecordTypeDefinition upsertDraft(RecordTypeDefinition draft, String userId,
                                     Instant now);

    /**
     * Đóng băng draft thành published trong cùng giao dịch của caller:
     * bản published cũ chuyển retired, draft chuyển published kèm
     * content hash. Trả false nếu draft không còn ở trạng thái draft
     * (đã bị publish/xoá bởi thao tác đua).
     */
    boolean markPublished(RecordTypeDefinition published, String userId,
                          Instant now);
}
