package com.example.spike.recordstore.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Một dòng change log: audit GĐ1 và nguồn rebuild projection sau này.
 * Payload chỉ chứa trường projectable trước/sau, không đổ toàn bộ
 * JSONB; ghi cùng giao dịch với thay đổi bản ghi.
 */
public record ChangeLogEntry(long seq, UUID recordId, String typeKey,
                             int typeVersion, Op op,
                             List<String> changedFields, String actorId,
                             ActorContext.Source source, Instant at) {

    public enum Op { CREATED, UPDATED, DELETED, RESTORED, TRANSITIONED }
}
