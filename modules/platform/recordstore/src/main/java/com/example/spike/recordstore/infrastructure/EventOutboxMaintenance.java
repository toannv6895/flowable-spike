package com.example.spike.recordstore.infrastructure;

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
import java.util.UUID;

import javax.sql.DataSource;

import com.example.spike.recordstore.api.ActorContext;
import com.example.spike.recordstore.api.ErrorCodes;
import com.example.spike.recordstore.api.RecordStoreException;
import com.example.spike.recordstore.domain.DefinitionSnapshot;
import com.example.spike.recordstore.domain.RecordIds;
import tools.jackson.databind.ObjectMapper;

/**
 * Khử nhạy cảm hồi tố trên {@code event_outbox} (QA GĐ4 F10):
 * trường trở thành sensitive sau khi sự kiện đã phát, hoặc yêu
 * cầu xoá dữ liệu một bản ghi, không được để payload cũ sống
 * hết thời hạn giữ liệu. Đây là ngoại lệ append-only tuyên bố
 * rõ: chỉ admin tenant, chỉ trong tenant của actor (tenant khác
 * = 0 hàng, không oracle tồn tại — F12), UPDATE payload qua
 * GUC {@code app.event_outbox_desensitize} mà trigger kiểm,
 * hash tính lại trên payload đã khử, audit số lượng vào
 * {@code event_outbox_redaction} cùng giao dịch. Không xoá
 * hàng sự kiện: phong bì giữ để đối soát số lượng/thứ tự.
 *
 * <p>GĐ5 lát C: nối vào endpoint admin khử nhạy cảm của lớp
 * chiếu ({@code JdbcProjectionService.desensitize}) — trước đó
 * không có caller nào (QA GĐ5 #24).
 *
 * <p>Phạm vi lát này là outbox; tài liệu chiếu/search và kho
 * bằng chứng journal phải chạy khử tương ứng ở lát của chúng
 * trước khi tuyên bố đóng F10 toàn hệ.
 */
public final class EventOutboxMaintenance {

    private final DataSource dataSource;
    private final ObjectMapper mapper = new ObjectMapper();

    public EventOutboxMaintenance(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public record RedactionResult(long scanned, long redacted) {
    }

    /** Gỡ một trường khỏi mọi payload sự kiện của loại trong tenant. */
    public RedactionResult desensitizeField(ActorContext actor, String typeKey,
                                     String fieldKey, String reason) {
        return run(actor, reason, "field", typeKey, fieldKey, null,
                payload -> redactField(payload, fieldKey));
    }

    /** Khử mọi giá trị trường của một bản ghi, giữ phong bì. */
    public RedactionResult desensitizeRecord(ActorContext actor,
                                      UUID aggregateId, String reason) {
        return run(actor, reason, "record", null, null, aggregateId,
                EventOutboxMaintenance::redactRecord);
    }

    private interface Redactor {
        boolean redact(Map<String, Object> payload);
    }

    private RedactionResult run(ActorContext actor, String reason,
                                String scopeKind, String typeKey,
                                String fieldKey, UUID aggregateId,
                                Redactor redactor) {
        if (!actor.groups().contains(DefinitionSnapshot.ADMIN_GROUP)) {
            throw new RecordStoreException(ErrorCodes.NOT_FOUND,
                    "Không tìm thấy dữ liệu");
        }
        if (reason == null || reason.isBlank()) {
            throw new RecordStoreException(
                    ErrorCodes.VALIDATION_FAILED,
                    "Khử nhạy cảm bắt buộc có lý do");
        }
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT set_config("
                                + "'app.event_outbox_desensitize', "
                                + "'on', true)")) {
                    ps.execute();
                }
                List<Object[]> rows = new ArrayList<>();
                String sql = "SELECT id, payload::text FROM event_outbox "
                        + "WHERE tenant_id = ?"
                        + (typeKey != null
                                ? " AND aggregate_type_key = ?" : "")
                        + (aggregateId != null
                                ? " AND aggregate_id = ?" : "")
                        + " ORDER BY seq FOR UPDATE";
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    int i = 1;
                    ps.setString(i++, actor.tenantId());
                    if (typeKey != null) {
                        ps.setString(i++, typeKey);
                    }
                    if (aggregateId != null) {
                        ps.setObject(i, aggregateId);
                    }
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            rows.add(new Object[]{rs.getObject(1,
                                    UUID.class), rs.getString(2)});
                        }
                    }
                }
                long redacted = 0;
                for (Object[] row : rows) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> payload = mapper.readValue(
                            (String) row[1], LinkedHashMap.class);
                    if (!redactor.redact(payload)) {
                        continue;
                    }
                    payload.put("redacted", true);
                    String json = mapper.writeValueAsString(payload);
                    String hash = "sha256:" + HexFormat.of()
                            .formatHex(MessageDigest
                                    .getInstance("SHA-256").digest(
                                            EventOutboxWriter
                                                    .canonical(payload)
                                                    .getBytes(
                                                            StandardCharsets.UTF_8)));
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE event_outbox SET payload = "
                                    + "?::jsonb, payload_hash = ? "
                                    + "WHERE id = ? AND tenant_id = ?")) {
                        ps.setString(1, json);
                        ps.setString(2, hash);
                        ps.setObject(3, row[0]);
                        ps.setString(4, actor.tenantId());
                        redacted += ps.executeUpdate();
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO event_outbox_redaction (id, "
                                + "tenant_id, scope_kind, type_key, "
                                + "field_key, aggregate_id, "
                                + "events_scanned, events_redacted, "
                                + "actor_id, reason, created_at) VALUES "
                                + "(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                    int i = 1;
                    ps.setObject(i++, RecordIds.newUuidV7());
                    ps.setString(i++, actor.tenantId());
                    ps.setString(i++, scopeKind);
                    ps.setString(i++, typeKey);
                    ps.setString(i++, fieldKey);
                    ps.setObject(i++, aggregateId);
                    ps.setLong(i++, rows.size());
                    ps.setLong(i++, redacted);
                    ps.setString(i++, actor.userId());
                    ps.setString(i++, reason);
                    ps.setObject(i, OffsetDateTime.ofInstant(
                            Instant.now(), ZoneOffset.UTC));
                    ps.executeUpdate();
                }
                conn.commit();
                return new RedactionResult(rows.size(), redacted);
            } catch (Exception e) {
                conn.rollback();
                if (e instanceof RecordStoreException store) {
                    throw store;
                }
                throw new IllegalStateException(
                        "Khử nhạy cảm outbox thất bại", e);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Khử nhạy cảm outbox thất bại", e);
        }
    }

    private static boolean redactField(Map<String, Object> payload,
                                       String fieldKey) {
        boolean changed = false;
        for (String side : List.of("before", "after")) {
            if (payload.get(side) instanceof Map<?, ?> values
                    && values.containsKey(fieldKey)) {
                @SuppressWarnings("unchecked")
                Map<String, Object> mutable =
                        (Map<String, Object>) values;
                mutable.remove(fieldKey);
                changed = true;
            }
        }
        if (payload.get("changedFields") instanceof List<?> names
                && names.contains(fieldKey)) {
            List<Object> kept = new ArrayList<>(names);
            kept.remove(fieldKey);
            payload.put("changedFields", kept);
            changed = true;
        }
        if (fieldKey.equals(payload.get("fieldKey"))) {
            changed |= payload.remove("delta") != null;
            changed |= payload.remove("balanceBefore") != null;
            changed |= payload.remove("balanceAfter") != null;
        }
        return changed;
    }

    private static boolean redactRecord(Map<String, Object> payload) {
        boolean changed = false;
        for (String side : List.of("before", "after")) {
            if (payload.get(side) instanceof Map<?, ?> values
                    && !values.isEmpty()) {
                payload.put(side, Map.of());
                changed = true;
            }
        }
        if (payload.get("changedFields") instanceof List<?> names
                && !names.isEmpty()) {
            payload.put("changedFields", List.of());
            changed = true;
        }
        for (String key : List.of("delta", "balanceBefore",
                "balanceAfter", "fromStatus", "toStatus",
                "transitionKey", "status")) {
            changed |= payload.remove(key) != null;
        }
        return changed;
    }
}
