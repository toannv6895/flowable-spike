package com.example.spike.recordstore.api;

import java.util.Set;

/**
 * Chủ thể tường minh của mọi lệnh/truy vấn bản ghi — store không đọc
 * ThreadLocal. Lớp http dựng từ danh tính đã xác thực; principal rỗng
 * bị từ chối 403, không thành hệ thống (cổng E4). Gọi nội bộ truyền
 * actor hệ thống có tên + tenant rõ ràng; không có actor toàn năng
 * không tenant.
 */
public record ActorContext(String tenantId, String userId,
                           Set<String> groups, Source source) {

    public enum Source { UI, API, PROCESS, AGENT, IMPORT, MIGRATION }

    public ActorContext {
        if (tenantId == null || tenantId.isBlank()
                || userId == null || userId.isBlank()) {
            throw new IllegalArgumentException(
                    "ActorContext cần tenantId và userId tường minh");
        }
        groups = groups == null ? Set.of() : Set.copyOf(groups);
        source = source == null ? Source.API : source;
    }
}
