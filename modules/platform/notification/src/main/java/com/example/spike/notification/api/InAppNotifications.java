package com.example.spike.notification.api;

import java.time.Instant;
import java.util.List;

/**
 * Hộp thư thông báo nội bộ (in-app): kênh mặc định cho sự kiện
 * nghiệp vụ cần người nhận thấy ngay trong ứng dụng, không gửi
 * email thật. Ghi idempotent theo {@code dedupKey} trong tenant —
 * phát lại cùng sự kiện không nhân đôi thông báo.
 */
public interface InAppNotifications {

    record Notice(String id, String tenantId, String recipientUserId,
                  String kind, String title, String body,
                  String linkKind, String linkId,
                  Instant createdAt, Instant readAt) {
    }

    /** Tạo thông báo; trùng dedupKey trả thông báo đã có. */
    Notice notify(String tenantId, String recipientUserId,
                  String kind, String title, String body,
                  String linkKind, String linkId, String dedupKey);

    List<Notice> inbox(String tenantId, String userId, int limit);

    long unreadCount(String tenantId, String userId);

    boolean markRead(String tenantId, String userId, String id);
}
