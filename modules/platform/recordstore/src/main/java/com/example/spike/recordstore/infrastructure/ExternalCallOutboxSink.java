package com.example.spike.recordstore.infrastructure;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;

import com.example.spike.recordstore.api.ExternalCallEventSink;
import com.example.spike.recordstore.domain.RecordIds;
import tools.jackson.databind.ObjectMapper;

/**
 * Nối sink journal → outbox (integrator GĐ4, QA F16): mọi đường
 * đóng journal phát {@code externalCall.confirmed/failed} vào
 * {@code event_outbox} <b>cùng giao dịch</b> chuyển trạng thái
 * (kết nối lấy qua {@link DataSourceUtils} nên tham gia giao
 * dịch journal đang mở trên cùng DataSource), kèm fan-out
 * delivery theo đăng ký. Chứng từ chờ xác nhận nhận sự kiện qua
 * relay như mọi sự kiện chuẩn; rollback chuyển trạng thái ⇔
 * không sự kiện ma.
 *
 * <p>Payload chỉ mang khoá đối soát (journal/đích/thao tác/khoá
 * nghiệp vụ/kết quả) — không thân yêu cầu, không idempotency
 * key, không dữ liệu bản ghi. Actor hệ thống
 * {@code system:external-call-journal}/{@code system}.
 */
@Component
@Profile("postgres")
public class ExternalCallOutboxSink implements ExternalCallEventSink {

    static final String CONFIRMED = "externalCall.confirmed";
    static final String FAILED = "externalCall.failed";
    private static final String ACTOR_ID =
            "system:external-call-journal";

    private final DataSource dataSource;
    private final ObjectMapper mapper = new ObjectMapper();

    public ExternalCallOutboxSink(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void onResolved(ResolutionEvent event) {
        Connection conn = DataSourceUtils.getConnection(dataSource);
        try {
            write(conn, event);
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Không ghi được sự kiện kết quả gọi ngoài", e);
        } finally {
            DataSourceUtils.releaseConnection(conn, dataSource);
        }
    }

    private void write(Connection conn, ResolutionEvent event)
            throws SQLException {
        String eventType = event.outcome() == Outcome.CONFIRMED
                ? CONFIRMED : FAILED;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("journalId", event.journalId().toString());
        payload.put("destinationKey", event.destinationKey());
        payload.put("operationKey", event.operationKey());
        payload.put("businessKey", event.businessKey());
        payload.put("outcome", event.outcome().name());
        if (event.resolution() != null) {
            payload.put("resolution", event.resolution());
        }
        if (event.providerRef() != null) {
            payload.put("providerRef", event.providerRef());
        }
        String payloadJson;
        String payloadHash;
        try {
            payloadJson = mapper.writeValueAsString(payload);
            payloadHash = "sha256:" + HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(
                            EventOutboxWriter.canonical(payload)
                                    .getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Không ghi được sự kiện kết quả gọi ngoài", e);
        }
        UUID eventId = RecordIds.newUuidV7();
        Instant now = Instant.now();
        OffsetDateTime at =
                OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO event_outbox (id, tenant_id, event_type, "
                        + "schema_version, aggregate_type_key, "
                        + "aggregate_id, aggregate_version, "
                        + "execution_id, causation_id, correlation_id, "
                        + "depth, actor_id, actor_source, payload, "
                        + "payload_hash, occurred_at, created_at) "
                        + "VALUES (?, ?, ?, 1, 'externalCall', ?, NULL, "
                        + "?, NULL, ?, 0, ?, 'system', ?::jsonb, ?, "
                        + "?, ?)")) {
            int i = 1;
            ps.setObject(i++, eventId);
            ps.setString(i++, event.tenantId());
            ps.setString(i++, eventType);
            ps.setObject(i++, event.journalId());
            ps.setObject(i++, event.executionId());
            ps.setObject(i++, event.correlationId());
            ps.setString(i++, ACTOR_ID);
            ps.setString(i++, payloadJson);
            ps.setString(i++, payloadHash);
            ps.setObject(i++, at);
            ps.setObject(i, at);
            ps.executeUpdate();
        }
        EventFanOut.fanOut(conn, eventId, event.tenantId(),
                eventType, "externalCall", event.journalId(), now);
    }
}
