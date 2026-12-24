package com.example.spike.recordstore.infrastructure;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.example.spike.recordstore.domain.RecordIds;

/**
 * Fan-out đăng ký người tiêu thụ tối thiểu (thiết kế 01 §4,
 * integrator GĐ4): ngay trong giao dịch nguồn, sau khi ghi ý
 * định vào {@code event_outbox}, sinh một {@code event_delivery}
 * PENDING cho mỗi đăng ký đang bật của tenant khớp
 * {@code event_type} (và {@code aggregate_type_key} nếu đăng ký
 * khai). Commit nguồn ⇔ ý định + delivery tồn tại; rollback ⇔
 * không gì tồn tại. Sửa đăng ký chỉ áp cho sự kiện sinh sau.
 *
 * <p>Thứ tự: đăng ký {@code perAggregate} nhận
 * {@code ordering_key = aggregate_id} để relay chặn thứ tự theo
 * bản ghi (F1); {@code none} để null. Trần governor 32 đăng ký
 * bật/loại sự kiện/tenant ép ở dịch vụ đăng ký; fan-out kiểm lại
 * và ném lỗi rõ thay vì âm thầm bỏ delivery khi dữ liệu đăng ký
 * vượt trần (lỗi cấu hình không được nuốt sự kiện).
 *
 * <p>Chưa có filter biểu thức/maxAttempts theo đăng ký — carry-
 * over tuyên bố trong tài liệu integrator GĐ4.
 */
final class EventFanOut {

    static final int MAX_CONSUMERS_PER_EVENT_TYPE = 32;

    private EventFanOut() {
    }

    static int fanOut(Connection conn, UUID eventId, String tenantId,
                      String eventType, String aggregateTypeKey,
                      UUID aggregateId, Instant now)
            throws SQLException {
        int created = 0;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT consumer_key, consumer_kind, ordering "
                        + "FROM event_consumer_registration "
                        + "WHERE tenant_id = ? AND enabled "
                        + "AND event_types @> jsonb_build_array(?) "
                        + "AND (aggregate_type_key IS NULL "
                        + "OR aggregate_type_key = ?) "
                        + "ORDER BY consumer_key")) {
            ps.setString(1, tenantId);
            ps.setString(2, eventType);
            ps.setString(3, aggregateTypeKey);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    created++;
                    if (created > MAX_CONSUMERS_PER_EVENT_TYPE) {
                        throw new SQLException(
                                "CONSUMER_LIMIT_EXCEEDED: hơn "
                                        + MAX_CONSUMERS_PER_EVENT_TYPE
                                        + " đăng ký bật cho "
                                        + eventType);
                    }
                    insertDelivery(conn, eventId, tenantId,
                            rs.getString(1), rs.getString(2),
                            "perAggregate".equals(rs.getString(3))
                                    && aggregateId != null
                                    ? aggregateId.toString() : null,
                            now);
                }
            }
        }
        return created;
    }

    private static void insertDelivery(Connection conn, UUID eventId,
                                       String tenantId,
                                       String consumerKey,
                                       String consumerKind,
                                       String orderingKey,
                                       Instant now)
            throws SQLException {
        OffsetDateTime at =
                OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO event_delivery (id, event_id, "
                        + "tenant_id, consumer_key, consumer_kind, "
                        + "ordering_key, status, next_attempt_at, "
                        + "created_at, updated_at) VALUES "
                        + "(?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?) "
                        + "ON CONFLICT (tenant_id, event_id, "
                        + "consumer_key) DO NOTHING")) {
            int i = 1;
            ps.setObject(i++, RecordIds.newUuidV7());
            ps.setObject(i++, eventId);
            ps.setString(i++, tenantId);
            ps.setString(i++, consumerKey);
            ps.setString(i++, consumerKind);
            ps.setString(i++, orderingKey);
            ps.setObject(i++, at);
            ps.setObject(i++, at);
            ps.setObject(i, at);
            ps.executeUpdate();
        }
    }
}
