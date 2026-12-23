package com.example.spike.eventregistry.application;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.example.spike.audit.api.AuditMirror;
import com.example.spike.eventregistry.infrastructure.persistence.EventAuditEntity;
import com.example.spike.eventregistry.infrastructure.persistence.EventAuditRepository;
import com.example.spike.audit.api.AuditDefaults;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import com.example.spike.audit.api.AuditTrail;

/**
 * Single write point for event-registry audit rows: saves the silo row
 * ({@code event_instance_audit}, kept as-is) and mirrors it into the
 * unified audit trail in the same call, so the Quickwit projection
 * (transactional outbox inside {@link AuditTrail#record})
 * sees every event instance. The payload is never mirrored — only
 * keys, status, correlation and a truncated error.
 *
 * <p>Mapping: category SYNC, action {@code event.<direction>.<status>}
 * (lower-case), actor ASYNC (broker/webhook/pipeline, no user),
 * resource {@code event/<eventKey>}, outcome SUCCESS for
 * RECEIVED/SENT/DUPLICATE, FAILURE for FAILED, DENY for REJECTED.
 * Correlation comes from the correlation values: an explicit
 * correlationId-like key wins, otherwise the sorted
 * {@code key:value} pairs form the correlation token.
 */
@Service
public class EventAuditWriter {

    /** Correlation-map keys that carry the correlation id itself. */
    private static final List<String> CORRELATION_ID_KEYS = List.of(
            "correlationId", "correlation_id", "correlation");

    private final EventAuditRepository auditRepository;
    private final AuditTrail unifiedAudit;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public EventAuditWriter(EventAuditRepository auditRepository,
                            AuditTrail unifiedAudit) {
        this.auditRepository = auditRepository;
        this.unifiedAudit = unifiedAudit;
    }

    /** Saves the silo row and mirrors it; returns the saved row. */
    public EventAuditEntity record(EventAuditEntity row) {
        EventAuditEntity saved = auditRepository.save(row);
        mirror(saved, false);
        return saved;
    }

    /**
     * Mirrors an already-saved silo row into unified audit. Used by
     * {@link #record} (live) and by the Hub backfill for rows written
     * before dual-write existed.
     *
     * @return unified audit row id, or null if the unified write failed
     *         (already logged by AuditTrail)
     */
    public Long mirror(EventAuditEntity row, boolean backfill) {
        String correlation = correlationOf(row.getCorrelationValuesJson());
        String detail = AuditMirror.detail(
                AuditMirror.sourceMarker(AuditMirror.SOURCE_EVENT,
                        row.getId()),
                AuditMirror.correlationToken(correlation),
                backfill ? "backfill=true;" : null,
                backfill ? AuditMirror.kv("originalAt",
                        row.getCreatedAt()) : null,
                AuditMirror.kv("channel", row.getChannelKey()),
                AuditMirror.kv("direction", row.getDirection()),
                AuditMirror.kv("status", row.getStatus()),
                AuditMirror.kv("origin", row.getSource()),
                AuditMirror.kv("dedup", row.getDedupKey()),
                row.getErrorMessage() == null ? null
                        : "error=" + AuditMirror.truncate(
                                row.getErrorMessage(), 500));
        // Mirror joins the caller's transaction (see AuditTrail):
        // a rejected/failed mirror must not survive a silo rollback
        // as a phantom, nor open a second pool connection.
        return unifiedAudit.recordInCallerTransaction(
                AuditTrail.AuditEvent.async(
                row.getTenantId(), AuditMirror.CATEGORY_EVENT,
                action(row), "event",
                row.getEventKey() != null ? row.getEventKey()
                        : row.getChannelKey(),
                outcome(row.getStatus()), detail)
                .withCorrelationId(
                        AuditMirror.correlationValue(correlation)));
    }

    static String action(EventAuditEntity row) {
        return "event." + lower(row.getDirection(), "unknown") + "."
                + lower(row.getStatus(), "unknown");
    }

    static String outcome(String status) {
        if (EventAuditEntity.STATUS_FAILED.equals(status)) {
            return AuditDefaults.FAILURE;
        }
        if (EventAuditEntity.STATUS_REJECTED.equals(status)) {
            return AuditDefaults.DENY;
        }
        return AuditDefaults.SUCCESS;
    }

    /**
     * Normalised correlation for one event audit row: explicit
     * correlation-id key if present, else sorted {@code key:value}
     * correlation pairs, else null. Values only — the payload is
     * never consulted.
     */
    String correlationOf(String correlationValuesJson) {
        if (correlationValuesJson == null
                || correlationValuesJson.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(correlationValuesJson);
            if (node == null || !node.isObject() || node.isEmpty()) {
                return null;
            }
            for (String key : CORRELATION_ID_KEYS) {
                JsonNode value = node.get(key);
                if (value != null && !value.isNull()
                        && !value.asText().isBlank()) {
                    return value.asText();
                }
            }
            List<String> pairs = new ArrayList<>();
            Iterator<Map.Entry<String, JsonNode>> fields = node.properties()
                    .iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (field.getValue() != null
                        && !field.getValue().isNull()) {
                    pairs.add(field.getKey() + ":"
                            + field.getValue().asText());
                }
            }
            pairs.sort(String::compareTo);
            return pairs.isEmpty() ? null : String.join(",", pairs);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String lower(String value, String fallback) {
        return value == null || value.isBlank() ? fallback
                : value.trim().toLowerCase(Locale.ROOT);
    }
}
