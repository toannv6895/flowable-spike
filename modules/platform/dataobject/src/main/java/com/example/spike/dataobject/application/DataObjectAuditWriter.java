package com.example.spike.dataobject.application;

import java.util.Locale;

import com.example.spike.audit.api.AuditMirror;
import com.example.spike.dataobject.infrastructure.persistence.AuditLogEntity;
import com.example.spike.dataobject.infrastructure.persistence.AuditLogRepository;
import com.example.spike.audit.api.AuditDefaults;
import org.springframework.stereotype.Service;
import com.example.spike.audit.api.AuditTrail;

/**
 * Single write point for data-object audit rows: saves the silo row
 * ({@code do_audit_log}, kept as-is) and mirrors it into the unified
 * audit trail in the same call, so the Quickwit projection sees data
 * object create/update/delete too. Only the silo summary is mirrored,
 * never instance data.
 *
 * <p>Mapping: category CONTENT, action {@code dataobject.<action>}
 * lower-case, actor = silo actor, resource
 * {@code dataObject/<definitionKey>:<instanceId>} (definition key only
 * for service-backed rows without a local instance), outcome SUCCESS
 * (the silo only records completed operations), correlation
 * {@code dataObject:<definitionKey>:<instanceId>} when an instance id
 * exists so all changes to one instance group together.
 */
@Service
public class DataObjectAuditWriter {

    private final AuditLogRepository auditRepository;
    private final AuditTrail unifiedAudit;

    public DataObjectAuditWriter(AuditLogRepository auditRepository,
                                 AuditTrail unifiedAudit) {
        this.auditRepository = auditRepository;
        this.unifiedAudit = unifiedAudit;
    }

    /** Saves the silo row and mirrors it; returns the saved row. */
    public AuditLogEntity record(AuditLogEntity row) {
        AuditLogEntity saved = auditRepository.save(row);
        mirror(saved, false);
        return saved;
    }

    /**
     * Mirrors an already-saved silo row into unified audit (live via
     * {@link #record}, historical via the Hub backfill).
     *
     * @return unified audit row id, or null if the unified write failed
     */
    public Long mirror(AuditLogEntity row, boolean backfill) {
        String correlation = row.getInstanceId() == null ? null
                : "dataObject:" + row.getDefinitionKey() + ":"
                        + row.getInstanceId();
        String detail = AuditMirror.detail(
                AuditMirror.sourceMarker(AuditMirror.SOURCE_DATA_OBJECT,
                        row.getId()),
                AuditMirror.correlationToken(correlation),
                backfill ? "backfill=true;" : null,
                backfill ? AuditMirror.kv("originalAt",
                        row.getCreatedAt()) : null,
                AuditMirror.kv("definition", row.getDefinitionKey()),
                AuditMirror.kv("instanceId", row.getInstanceId()),
                row.getSummary() == null ? null
                        : AuditMirror.truncate(row.getSummary(), 1000));
        // Mirror joins the caller's transaction (see AuditTrail).
        return unifiedAudit.recordInCallerTransaction(
                AuditTrail.AuditEvent.user(
                row.getTenantId(), AuditMirror.CATEGORY_DATA_OBJECT,
                action(row), row.getActor(), "dataObject",
                row.getInstanceId() == null ? row.getDefinitionKey()
                        : row.getDefinitionKey() + ":" + row.getInstanceId(),
                AuditDefaults.SUCCESS, detail)
                .withCorrelationId(
                        AuditMirror.correlationValue(correlation)));
    }

    static String action(AuditLogEntity row) {
        String action = row.getAction() == null ? "unknown"
                : row.getAction().trim().toLowerCase(Locale.ROOT);
        return "dataobject." + action;
    }
}
