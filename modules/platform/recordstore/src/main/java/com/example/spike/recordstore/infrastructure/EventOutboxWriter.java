package com.example.spike.recordstore.infrastructure;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import com.example.spike.recordmodel.api.FieldSensitivity;
import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ChangeLogEntry;
import com.example.spike.recordstore.domain.DefinitionSnapshot;
import com.example.spike.recordstore.domain.ExecutionBinding;
import com.example.spike.recordstore.domain.RecordIds;
import tools.jackson.databind.ObjectMapper;

/**
 * Cổng ghi ý định sự kiện chuẩn GĐ4 vào {@code event_outbox},
 * luôn trên {@link Connection} của giao dịch nguồn (cùng giao
 * dịch với thay đổi bản ghi/change log/biến động): commit ⇔ sự
 * kiện tồn tại, rollback ⇔ 0 sự kiện, kể cả dry-run và rollback
 * ngoài của executor canonical. Không có đường ghi sự kiện sau
 * commit trong lát này; relay/delivery là lát sau.
 *
 * <p>Payload allowlist theo phân quyền trường (QA F9): chỉ
 * trường {@link FieldSensitivity#payloadAllowed} (projectable,
 * không sensitive, không taint computed, không movement/rollup)
 * có giá trị trước/sau; {@code changedFields} lọc cùng allowlist
 * (tên trường ẩn cũng vắng). Sự kiện biến động là sự kiện
 * chuyên mang delta/số dư, trừ trường sensitive/taint thì chỉ
 * tên trường + kind. Lý do tự do của biến động không vào
 * payload (có thể chứa dữ liệu nhạy cảm), ở lại bảng biến động.
 *
 * <p>Tenant (QA F12): mọi truy vấn mang {@code tenant_id} của
 * actor; định nghĩa khác tenant bị từ chối ngay tại cổng, không
 * sinh sự kiện chéo. {@code correlationId} = executionId khi
 * chạy trong hành động canonical, ngược lại chính eventId
 * (gốc chuỗi); causation/depth do lát tự động hoá điền qua
 * binding sau, lát này ghi null/0 tường minh.
 */
final class EventOutboxWriter {

    static final String CREATED = "record.created";
    static final String UPDATED = "record.updated";
    static final String DELETED = "record.deleted";
    static final String RESTORED = "record.restored";
    static final String TRANSITIONED = "record.transitioned";
    static final String MOVEMENT_APPENDED = "record.movement.appended";
    static final int SCHEMA_VERSION = 1;

    private final ObjectMapper mapper = new ObjectMapper();

    /** Dữ liệu một dòng biến động cho sự kiện chuyên. */
    record MovementEvent(UUID movementId, long movementSeq,
                         String fieldKey, BigDecimal delta,
                         BigDecimal balanceBefore,
                         BigDecimal balanceAfter, String kind,
                         UUID sourceRecordId, String sourceTypeKey,
                         String actionKey, Integer actionVersion,
                         Integer stepIndex, Integer stepOrdinal,
                         UUID reversalOf, boolean guardOverride,
                         Instant effectiveAt) {
    }

    void writeRecordEvent(Connection conn, ActorContext actor,
                          DefinitionSnapshot def, UUID recordId,
                          ChangeLogEntry.Op op,
                          List<String> changedFields,
                          Map<String, Object> before,
                          Map<String, Object> after, Instant now,
                          String statusFrom, String statusTo,
                          String transitionKey) throws SQLException {
        requireSameTenant(actor, def);
        Set<String> tainted =
                FieldSensitivity.taintedFieldNames(def.fields());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("recordId", recordId.toString());
        payload.put("typeKey", def.typeKey());
        payload.put("typeVersion", def.version());
        List<String> visibleChanged = new ArrayList<>();
        for (String name : changedFields == null
                ? List.<String>of() : changedFields) {
            var field = def.field(name);
            if (field != null
                    && FieldSensitivity.payloadAllowed(field, tainted)
                    && !visibleChanged.contains(name)) {
                visibleChanged.add(name);
            }
        }
        if (op == ChangeLogEntry.Op.TRANSITIONED
                && !visibleChanged.contains("status")) {
            visibleChanged.add("status");
        }
        payload.put("changedFields", visibleChanged);
        payload.put("before", allowlisted(def, tainted, before));
        payload.put("after", allowlisted(def, tainted, after));
        if (statusFrom != null) {
            payload.put("fromStatus", statusFrom);
        }
        if (statusTo != null) {
            payload.put("toStatus", statusTo);
        }
        if (transitionKey != null) {
            payload.put("transitionKey", transitionKey);
        }
        AggregateState state = aggregateState(conn, actor, recordId);
        if (state != null && state.status() != null) {
            payload.put("status", state.status());
        }
        insert(conn, actor, eventType(op), def.typeKey(), recordId,
                state == null ? null : state.rowVersion(), payload, now);
    }

    void writeMovementEvent(Connection conn, ActorContext actor,
                            DefinitionSnapshot def, UUID targetId,
                            MovementEvent movement, Instant now)
            throws SQLException {
        requireSameTenant(actor, def);
        var field = def.field(movement.fieldKey());
        Set<String> tainted =
                FieldSensitivity.taintedFieldNames(def.fields());
        boolean amountsVisible = field != null && !field.sensitive()
                && !tainted.contains(field.name());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("recordId", targetId.toString());
        payload.put("typeKey", def.typeKey());
        payload.put("typeVersion", def.version());
        payload.put("movementId", movement.movementId().toString());
        payload.put("movementSeq", movement.movementSeq());
        payload.put("fieldKey", movement.fieldKey());
        payload.put("kind", movement.kind());
        if (amountsVisible) {
            payload.put("delta", plain(movement.delta()));
            payload.put("balanceBefore",
                    plain(movement.balanceBefore()));
            payload.put("balanceAfter", plain(movement.balanceAfter()));
        }
        if (movement.sourceRecordId() != null) {
            payload.put("sourceRecordId",
                    movement.sourceRecordId().toString());
        }
        if (movement.sourceTypeKey() != null) {
            payload.put("sourceTypeKey", movement.sourceTypeKey());
        }
        if (movement.actionKey() != null) {
            payload.put("actionKey", movement.actionKey());
        }
        if (movement.actionVersion() != null) {
            payload.put("actionVersion", movement.actionVersion());
        }
        if (movement.stepIndex() != null) {
            payload.put("stepIndex", movement.stepIndex());
        }
        if (movement.stepOrdinal() != null) {
            payload.put("stepOrdinal", movement.stepOrdinal());
        }
        if (movement.reversalOf() != null) {
            payload.put("reversalOf",
                    movement.reversalOf().toString());
        }
        payload.put("guardOverride", movement.guardOverride());
        if (movement.effectiveAt() != null) {
            payload.put("effectiveAt",
                    movement.effectiveAt().toString());
        }
        AggregateState state = aggregateState(conn, actor, targetId);
        insert(conn, actor, MOVEMENT_APPENDED,
                def.typeKey(), targetId,
                state == null ? null : state.rowVersion(), payload, now);
    }

    /**
     * Lọc payload đã lưu theo chính sách trường HIỆN TẠI trước
     * khi hiển thị console/replay (QA F10): trường vừa trở
     * thành sensitive/taint hoặc hết projectable bị gỡ cả tên
     * lẫn giá trị, kể cả payload sinh trước khi đổi chính sách.
     * Relay/console lát sau bắt buộc đi qua đây; bản lưu trong
     * outbox được khử hồi tố bằng {@link EventOutboxMaintenance}.
     */
    static Map<String, Object> redactForDisplay(
            DefinitionSnapshot currentDef,
            Map<String, Object> storedPayload) {
        if (storedPayload == null) {
            return Map.of();
        }
        Set<String> tainted = FieldSensitivity.taintedFieldNames(
                currentDef.fields());
        Map<String, Object> out = new LinkedHashMap<>(storedPayload);
        for (String side : List.of("before", "after")) {
            if (out.get(side) instanceof Map<?, ?> values) {
                Map<String, Object> filtered = new LinkedHashMap<>();
                values.forEach((key, value) -> {
                    var field = currentDef.field(
                            String.valueOf(key));
                    if (field != null && FieldSensitivity
                            .payloadAllowed(field, tainted)) {
                        filtered.put(String.valueOf(key), value);
                    }
                });
                out.put(side, filtered);
            }
        }
        if (out.get("changedFields") instanceof List<?> names) {
            List<String> filtered = new ArrayList<>();
            for (Object name : names) {
                String key = String.valueOf(name);
                var field = currentDef.field(key);
                if ("status".equals(key) || (field != null
                        && FieldSensitivity.payloadAllowed(
                                field, tainted))) {
                    filtered.add(key);
                }
            }
            out.put("changedFields", filtered);
        }
        if (out.get("fieldKey") instanceof String fieldKey) {
            var field = currentDef.field(fieldKey);
            if (field == null || field.sensitive()
                    || tainted.contains(fieldKey)) {
                out.remove("delta");
                out.remove("balanceBefore");
                out.remove("balanceAfter");
            }
        }
        return out;
    }

    /** Change log: projectable trừ sensitive/taint (giữ gương). */
    static Map<String, Object> changelogProjectable(
            DefinitionSnapshot def, Map<String, Object> data) {
        Set<String> tainted =
                FieldSensitivity.taintedFieldNames(def.fields());
        Map<String, Object> out = new LinkedHashMap<>();
        if (data == null) {
            return out;
        }
        for (var field : def.fields()) {
            if (field.projectable() && !field.sensitive()
                    && !tainted.contains(field.name())
                    && data.containsKey(field.name())) {
                out.put(field.name(), data.get(field.name()));
            }
        }
        return out;
    }

    private record AggregateState(long rowVersion, String status) {
    }

    private AggregateState aggregateState(Connection conn,
                                          ActorContext actor,
                                          UUID recordId)
            throws SQLException {
        // Tenant trong WHERE (F12): bản ghi tenant khác không lộ
        // row_version/status qua sự kiện của tenant này.
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT row_version, status FROM record_instance "
                        + "WHERE id = ? AND tenant_id = ?")) {
            ps.setObject(1, recordId);
            ps.setString(2, actor.tenantId());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new AggregateState(rs.getLong(1),
                        rs.getString(2)) : null;
            }
        }
    }

    private void insert(Connection conn, ActorContext actor,
                        String eventType, String typeKey,
                        UUID aggregateId, Long aggregateVersion,
                        Map<String, Object> payload, Instant now)
            throws SQLException {
        UUID eventId = RecordIds.newUuidV7();
        UUID executionId = ExecutionBinding.current();
        UUID correlationId = executionId != null
                ? executionId : eventId;
        String payloadJson;
        String payloadHash;
        try {
            payloadJson = mapper.writeValueAsString(payload);
            payloadHash = "sha256:" + HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(
                            canonical(payload).getBytes(
                                    StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Không ghi được sự kiện outbox", e);
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO event_outbox (id, tenant_id, event_type, "
                        + "schema_version, aggregate_type_key, "
                        + "aggregate_id, aggregate_version, "
                        + "execution_id, causation_id, correlation_id, "
                        + "depth, actor_id, actor_source, payload, "
                        + "payload_hash, occurred_at, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, NULL, ?, 0, "
                        + "?, ?, ?::jsonb, ?, ?, ?)")) {
            int i = 1;
            ps.setObject(i++, eventId);
            ps.setString(i++, actor.tenantId());
            ps.setString(i++, eventType);
            ps.setInt(i++, SCHEMA_VERSION);
            ps.setString(i++, typeKey);
            ps.setObject(i++, aggregateId);
            ps.setObject(i++, aggregateVersion);
            ps.setObject(i++, executionId);
            ps.setObject(i++, correlationId);
            ps.setString(i++, actor.userId());
            ps.setString(i++, actor.source().name().toLowerCase());
            ps.setString(i++, payloadJson);
            ps.setString(i++, payloadHash);
            OffsetDateTime at =
                    OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
            ps.setObject(i++, at);
            ps.setObject(i, at);
            ps.executeUpdate();
        }
        // Fan-out đăng ký tối thiểu cùng giao dịch nguồn
        // (integrator GĐ4): delivery sinh cùng lúc với ý định,
        // sửa đăng ký chỉ áp cho sự kiện sau.
        EventFanOut.fanOut(conn, eventId, actor.tenantId(),
                eventType, typeKey, aggregateId, now);
    }

    private static Map<String, Object> allowlisted(
            DefinitionSnapshot def, Set<String> tainted,
            Map<String, Object> data) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (data == null) {
            return out;
        }
        for (var field : def.fields()) {
            if (FieldSensitivity.payloadAllowed(field, tainted)
                    && data.containsKey(field.name())) {
                out.put(field.name(), data.get(field.name()));
            }
        }
        return out;
    }

    private static void requireSameTenant(ActorContext actor,
                                          DefinitionSnapshot def) {
        if (!actor.tenantId().equals(def.tenantId())) {
            throw new IllegalStateException(
                    "Định nghĩa khác tenant không sinh sự kiện");
        }
    }

    private static String eventType(ChangeLogEntry.Op op) {
        return switch (op) {
            case CREATED -> CREATED;
            case UPDATED -> UPDATED;
            case DELETED -> DELETED;
            case RESTORED -> RESTORED;
            case TRANSITIONED -> TRANSITIONED;
        };
    }

    private static String plain(BigDecimal value) {
        return value == null ? null
                : value.stripTrailingZeros().toPlainString();
    }

    /** JSON chuẩn hoá cho hash: khoá sắp xếp đệ quy, decimal chuỗi. */
    static String canonical(Object value) {
        StringBuilder out = new StringBuilder();
        writeCanonical(value, out);
        return out.toString();
    }

    private static void writeCanonical(Object value,
                                       StringBuilder out) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();
            map.forEach((k, v) -> sorted.put(String.valueOf(k), v));
            out.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> entry : sorted.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                writeCanonical(entry.getKey(), out);
                out.append(':');
                writeCanonical(entry.getValue(), out);
            }
            out.append('}');
        } else if (value instanceof List<?> list) {
            out.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    out.append(',');
                }
                writeCanonical(list.get(i), out);
            }
            out.append(']');
        } else if (value instanceof Number || value instanceof Boolean) {
            out.append(value);
        } else {
            out.append('"');
            for (char c : String.valueOf(value).toCharArray()) {
                switch (c) {
                    case '"' -> out.append("\\\"");
                    case '\\' -> out.append("\\\\");
                    case '\n' -> out.append("\\n");
                    case '\r' -> out.append("\\r");
                    case '\t' -> out.append("\\t");
                    default -> {
                        if (c < 0x20) {
                            out.append(String.format("\\u%04x", (int) c));
                        } else {
                            out.append(c);
                        }
                    }
                }
            }
            out.append('"');
        }
    }
}
