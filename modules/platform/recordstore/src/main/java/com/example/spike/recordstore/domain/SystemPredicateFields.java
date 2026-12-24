package com.example.spike.recordstore.domain;

import java.util.Map;
import java.util.Set;

/**
 * Trường hệ thống dùng được trong predicate hàng, khớp rowMap của
 * lát C (id/typeKey/status/tenantId/createdBy/updatedBy): SQL đọc
 * cột thật của {@code record_instance}, evaluator đọc rowMap. Kiểu
 * chuỗi. {@code tenantId} trong predicate là thừa (cổng đã gắn
 * tenant actor) nhưng không hại: so với tenant khác = false.
 */
final class SystemPredicateFields {

    static final Map<String, String> COLUMNS = Map.of(
            "id", "id", "typeKey", "type_key", "status", "status",
            "tenantId", "tenant_id", "createdBy", "created_by",
            "updatedBy", "updated_by");

    private SystemPredicateFields() {
    }

    static boolean isSystem(String field) {
        return field != null && COLUMNS.containsKey(field);
    }

    static Set<String> names() {
        return COLUMNS.keySet();
    }
}
