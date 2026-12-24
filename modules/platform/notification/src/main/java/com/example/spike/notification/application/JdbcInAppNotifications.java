package com.example.spike.notification.application;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.example.spike.notification.api.InAppNotifications;

/**
 * Lưu hộp thư nội bộ (bảng {@code in_app_notification}, migration
 * V63; tạo-if-not-exists cho profile dev không Flyway).
 */
@Component
public class JdbcInAppNotifications
        implements InAppNotifications, InitializingBean {

    private final JdbcTemplate jdbc;

    public JdbcInAppNotifications(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void afterPropertiesSet() {
        try {
            jdbc.execute("CREATE TABLE IF NOT EXISTS "
                    + "in_app_notification ("
                    + "id text PRIMARY KEY, tenant_id text NOT NULL, "
                    + "recipient_user_id text NOT NULL, "
                    + "kind text NOT NULL, title text NOT NULL, "
                    + "body text, link_kind text, link_id text, "
                    + "dedup_key text, created_at timestamp NOT NULL, "
                    + "read_at timestamp)");
            jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS "
                    + "uq_in_app_notification_dedup "
                    + "ON in_app_notification (tenant_id, dedup_key)");
        } catch (RuntimeException ignored) {
            // Flyway quản bảng ở postgres; lỗi tạo không chặn boot.
        }
    }

    @Override
    public Notice notify(String tenantId, String recipientUserId,
                         String kind, String title, String body,
                         String linkKind, String linkId,
                         String dedupKey) {
        if (recipientUserId == null || recipientUserId.isBlank()) {
            return null;
        }
        if (dedupKey != null) {
            List<Notice> existing = query(
                    "WHERE tenant_id = ? AND dedup_key = ?",
                    tenantId, dedupKey);
            if (!existing.isEmpty()) {
                return existing.get(0);
            }
        }
        Notice notice = new Notice(UUID.randomUUID().toString(),
                tenantId, recipientUserId, kind, title, body,
                linkKind, linkId, Instant.now(), null);
        try {
            jdbc.update("INSERT INTO in_app_notification (id, "
                    + "tenant_id, recipient_user_id, kind, title, "
                    + "body, link_kind, link_id, dedup_key, "
                    + "created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, "
                    + "?, ?)",
                    notice.id(), tenantId, recipientUserId, kind,
                    title, body, linkKind, linkId, dedupKey,
                    Timestamp.from(notice.createdAt()));
        } catch (RuntimeException race) {
            if (dedupKey != null) {
                List<Notice> existing = query(
                        "WHERE tenant_id = ? AND dedup_key = ?",
                        tenantId, dedupKey);
                if (!existing.isEmpty()) {
                    return existing.get(0);
                }
            }
            throw race;
        }
        return notice;
    }

    @Override
    public List<Notice> inbox(String tenantId, String userId,
                              int limit) {
        int capped = Math.min(Math.max(limit, 1), 200);
        return query("WHERE tenant_id = ? "
                + "AND recipient_user_id = ? "
                + "ORDER BY created_at DESC LIMIT " + capped,
                tenantId, userId);
    }

    @Override
    public long unreadCount(String tenantId, String userId) {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM "
                + "in_app_notification WHERE tenant_id = ? "
                + "AND recipient_user_id = ? AND read_at IS NULL",
                Long.class, tenantId, userId);
        return count == null ? 0 : count;
    }

    @Override
    public boolean markRead(String tenantId, String userId,
                            String id) {
        return jdbc.update("UPDATE in_app_notification "
                + "SET read_at = ? WHERE tenant_id = ? "
                + "AND recipient_user_id = ? AND id = ? "
                + "AND read_at IS NULL",
                Timestamp.from(Instant.now()), tenantId, userId,
                id) > 0;
    }

    private List<Notice> query(String where, Object... args) {
        return jdbc.query("SELECT id, tenant_id, "
                + "recipient_user_id, kind, title, body, link_kind, "
                + "link_id, created_at, read_at FROM "
                + "in_app_notification " + where,
                (rs, i) -> new Notice(rs.getString(1),
                        rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getString(7),
                        rs.getString(8),
                        rs.getTimestamp(9).toInstant(),
                        rs.getTimestamp(10) == null ? null
                                : rs.getTimestamp(10).toInstant()),
                args);
    }
}
