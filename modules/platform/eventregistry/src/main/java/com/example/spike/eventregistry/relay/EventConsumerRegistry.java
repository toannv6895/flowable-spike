package com.example.spike.eventregistry.relay;

import java.util.List;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.spike.kernel.error.ApiException;

/**
 * Đăng ký người tiêu thụ tối thiểu (thiết kế 01 §4, integrator
 * GĐ4): dữ liệu cấu hình theo tenant, có version + actor sửa;
 * fan-out ở cổng ghi outbox sinh delivery theo đăng ký đang bật
 * cùng giao dịch nguồn. Sửa/tắt đăng ký chỉ áp cho sự kiện sinh
 * sau — delivery đã sinh giữ nguyên đích.
 *
 * <p>Trần governor: tối đa 32 đăng ký bật cho một loại sự kiện
 * trong một tenant; vượt trần là lỗi cấu hình rõ
 * ({@code CONSUMER_LIMIT_EXCEEDED} 422), không âm thầm bỏ
 * delivery. Filter biểu thức, maxAttempts theo đăng ký và bề
 * mặt HTTP/UI đăng ký là carry-over tuyên bố.
 */
@Service
public class EventConsumerRegistry {

    public static final String CONSUMER_LIMIT_EXCEEDED =
            "CONSUMER_LIMIT_EXCEEDED";
    public static final String CONSUMER_REGISTRATION_INVALID =
            "CONSUMER_REGISTRATION_INVALID";
    public static final String CONSUMER_NOT_FOUND =
            "CONSUMER_NOT_FOUND";
    public static final int MAX_PER_EVENT_TYPE = 32;

    private static final Set<String> KINDS = Set.of(
            RelayConstants.KIND_EVENT_REGISTRY,
            RelayConstants.KIND_AUTOMATION,
            RelayConstants.KIND_PROJECTION,
            RelayConstants.KIND_EXTERNAL_CALL,
            RelayConstants.KIND_PROCESS_SIGNAL);
    private static final Set<String> EVENT_TYPES = Set.of(
            "record.created", "record.updated", "record.deleted",
            "record.restored", "record.transitioned",
            "record.movement.appended", "record.rollup.changed",
            "externalCall.confirmed", "externalCall.failed");

    public record Registration(String tenantId, String consumerKey,
                               String consumerKind,
                               List<String> eventTypes,
                               String aggregateTypeKey,
                               String ordering, boolean enabled,
                               long version) {
    }

    private final JdbcTemplate jdbc;

    public EventConsumerRegistry(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Registration register(String tenantId, String consumerKey,
                                 String consumerKind,
                                 List<String> eventTypes,
                                 String aggregateTypeKey,
                                 String ordering, String actorId) {
        validate(consumerKey, consumerKind, eventTypes, ordering);
        for (String eventType : eventTypes) {
            Integer count = jdbc.queryForObject("""
                    select count(*) from event_consumer_registration
                     where tenant_id = ? and enabled
                       and consumer_key <> ?
                       and event_types @> jsonb_build_array(?)
                    """, Integer.class, tenantId, consumerKey,
                    eventType);
            if (count != null && count >= MAX_PER_EVENT_TYPE) {
                throw new ApiException(CONSUMER_LIMIT_EXCEEDED, 422,
                        "Vượt trần đăng ký người tiêu thụ cho "
                                + eventType);
            }
        }
        String eventTypesJson = toJsonArray(eventTypes);
        jdbc.update("""
                insert into event_consumer_registration
                    (tenant_id, consumer_key, consumer_kind,
                     event_types, aggregate_type_key, ordering,
                     enabled, version, created_by, updated_by)
                values (?, ?, ?, ?::jsonb, ?, ?, true, 1, ?, ?)
                on conflict (tenant_id, consumer_key) do update
                   set consumer_kind = excluded.consumer_kind,
                       event_types = excluded.event_types,
                       aggregate_type_key =
                           excluded.aggregate_type_key,
                       ordering = excluded.ordering,
                       enabled = true,
                       version =
                           event_consumer_registration.version + 1,
                       updated_by = excluded.updated_by,
                       updated_at = now()
                """, tenantId, consumerKey, consumerKind,
                eventTypesJson, aggregateTypeKey,
                ordering == null ? "perAggregate" : ordering,
                actorId, actorId);
        return find(tenantId, consumerKey);
    }

    @Transactional
    public void disable(String tenantId, String consumerKey,
                        String actorId) {
        int updated = jdbc.update("""
                update event_consumer_registration
                   set enabled = false, version = version + 1,
                       updated_by = ?, updated_at = now()
                 where tenant_id = ? and consumer_key = ?
                """, actorId, tenantId, consumerKey);
        if (updated == 0) {
            throw new ApiException(CONSUMER_NOT_FOUND, 404,
                    "Không tìm thấy đăng ký người tiêu thụ");
        }
    }

    public List<Registration> list(String tenantId) {
        return jdbc.query("""
                select tenant_id, consumer_key, consumer_kind,
                       event_types::text, aggregate_type_key,
                       ordering, enabled, version
                  from event_consumer_registration
                 where tenant_id = ? order by consumer_key
                """, (rs, row) -> new Registration(
                        rs.getString(1), rs.getString(2),
                        rs.getString(3),
                        parseJsonArray(rs.getString(4)),
                        rs.getString(5), rs.getString(6),
                        rs.getBoolean(7), rs.getLong(8)),
                tenantId);
    }

    private Registration find(String tenantId, String consumerKey) {
        return list(tenantId).stream()
                .filter(r -> r.consumerKey().equals(consumerKey))
                .findFirst()
                .orElseThrow(() -> new ApiException(
                        CONSUMER_NOT_FOUND, 404,
                        "Không tìm thấy đăng ký người tiêu thụ"));
    }

    private static void validate(String consumerKey,
                                 String consumerKind,
                                 List<String> eventTypes,
                                 String ordering) {
        if (consumerKey == null || consumerKey.isBlank()
                || consumerKey.length() > 200
                || !KINDS.contains(consumerKind)
                || eventTypes == null || eventTypes.isEmpty()
                || !EVENT_TYPES.containsAll(eventTypes)
                || (ordering != null
                        && !ordering.equals("perAggregate")
                        && !ordering.equals("none"))) {
            throw new ApiException(
                    CONSUMER_REGISTRATION_INVALID, 422,
                    "Đăng ký người tiêu thụ không hợp lệ");
        }
    }

    private static String toJsonArray(List<String> values) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append('"').append(values.get(i)).append('"');
        }
        return out.append(']').toString();
    }

    private static List<String> parseJsonArray(String json) {
        String body = json.trim();
        if (body.length() <= 2) {
            return List.of();
        }
        return java.util.Arrays.stream(
                        body.substring(1, body.length() - 1)
                                .split(","))
                .map(v -> v.trim().replaceAll("^\"|\"$", ""))
                .toList();
    }
}
