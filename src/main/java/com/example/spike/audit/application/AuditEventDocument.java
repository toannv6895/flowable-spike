package com.example.spike.audit.application;

import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.audit.infrastructure.UnifiedAuditEntity;
import tools.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import com.example.spike.audit.infrastructure.AuditOutboxEntity;
import com.example.spike.audit.infrastructure.QuickwitConstants;

/**
 * Maps a {@code unified_audit} row to the strict Quickwit document.
 * Only fields in {@link QuickwitConstants} are emitted; nulls are
 * omitted (strict mapping rejects unknown fields, and absent fields
 * are simply not indexed). Detail arrives already redacted by
 * UnifiedAuditService — this mapper never sees raw secrets.
 * Scoped business audit rows also emit scope/type/correlation fields
 * (index v2 mapping); the structured payload itself is not projected
 * ({@code attributes} stays {@code {}}), it lives in PostgreSQL.
 */
@Component
public class AuditEventDocument {

    private final ObjectMapper mapper = new ObjectMapper();

    public Map<String, Object> toMap(UnifiedAuditEntity row) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put(QuickwitConstants.F_EVENT_ID,
                QuickwitConstants.eventId(row.getId()));
        doc.put(QuickwitConstants.F_AUDIT_ID, row.getId());
        doc.put(QuickwitConstants.F_OCCURRED_AT,
                DateTimeFormatter.ISO_INSTANT.format(row.getCreatedAt()));
        doc.put(QuickwitConstants.F_TENANT_ID, row.getTenantId());
        doc.put(QuickwitConstants.F_CATEGORY, row.getCategory());
        doc.put(QuickwitConstants.F_ACTION, row.getAction());
        doc.put(QuickwitConstants.F_ACTOR_TYPE, row.getActorType());
        putIfPresent(doc, QuickwitConstants.F_ACTOR_ID, row.getActor());
        putIfPresent(doc, QuickwitConstants.F_RESOURCE_TYPE,
                row.getResourceType());
        putIfPresent(doc, QuickwitConstants.F_RESOURCE_ID,
                row.getResourceId());
        doc.put(QuickwitConstants.F_OUTCOME, row.getOutcome());
        putIfPresent(doc, QuickwitConstants.F_DETAIL, row.getDetail());
        putIfPresent(doc, QuickwitConstants.F_SCOPE_TYPE,
                row.getScopeType());
        putIfPresent(doc, QuickwitConstants.F_SCOPE_ID, row.getScopeId());
        putIfPresent(doc, QuickwitConstants.F_SUB_SCOPE_ID,
                row.getSubScopeId());
        putIfPresent(doc, QuickwitConstants.F_AUDIT_TYPE,
                row.getAuditType());
        putIfPresent(doc, QuickwitConstants.F_SUB_TYPE, row.getSubType());
        putIfPresent(doc, QuickwitConstants.F_CORRELATION_ID,
                row.getCorrelationId());
        doc.put(QuickwitConstants.F_ATTRIBUTES, Map.of());
        return doc;
    }

    public String toJson(UnifiedAuditEntity row) {
        return mapper.writeValueAsString(toMap(row));
    }

    /** New PENDING outbox row carrying the document payload. */
    public AuditOutboxEntity newOutboxRow(UnifiedAuditEntity row) {
        AuditOutboxEntity outbox = new AuditOutboxEntity();
        outbox.setAuditId(row.getId());
        outbox.setEventId(QuickwitConstants.eventId(row.getId()));
        outbox.setTenantId(row.getTenantId());
        outbox.setPayloadJson(toJson(row));
        outbox.setStatus(QuickwitConstants.PENDING);
        return outbox;
    }

    private static void putIfPresent(Map<String, Object> doc, String field,
                                     String value) {
        if (value != null && !value.isBlank()) {
            doc.put(field, value);
        }
    }
}
