package com.example.spike.recordstore.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Sổ hạng mục đã cài của một gói trong tenant (marketplace): hash +
 * nội dung revision hiện tại và revision trước của từng hạng mục
 * model/app/persona/màn hình. Đây là bằng chứng phân biệt "chưa tuỳ
 * biến, nâng cấp được" với "đã sửa sau khi cài, giữ nguyên", và là
 * nguồn rollback định nghĩa. Không chứa dữ liệu nghiệp vụ.
 */
public interface TemplateItemLedgerRepository {

    record ItemRecord(String tenantId, String templateKey,
                      String cloneSuffix, String kind, String itemKey,
                      int packageVersion, String contentHash,
                      String contentJson, String previousHash,
                      String previousJson, Integer previousVersion,
                      Instant updatedAt) {
    }

    Optional<ItemRecord> find(String tenantId, String templateKey,
                              String cloneSuffix, String kind,
                              String itemKey);

    List<ItemRecord> list(String tenantId, String templateKey,
                          String cloneSuffix);

    /**
     * Ghi revision mới của một hạng mục: nội dung cũ (nếu khác) trở
     * thành revision trước để rollback. Cài lại đúng nội dung là
     * no-op về nội dung, chỉ cập nhật version gói.
     */
    void record(String tenantId, String templateKey, String cloneSuffix,
                String kind, String itemKey, int packageVersion,
                String contentHash, String contentJson, Instant now);
}
