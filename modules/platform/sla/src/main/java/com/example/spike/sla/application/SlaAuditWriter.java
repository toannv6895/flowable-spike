package com.example.spike.sla.application;

import java.util.Locale;
import java.util.regex.Pattern;

import com.example.spike.audit.api.AuditMirror;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import org.springframework.stereotype.Service;
import com.example.spike.audit.api.AuditTrail;

/**
 * Single write point for SLA audit rows: saves the silo row
 * ({@code sla_audit_event}, kept as-is) and mirrors it into the
 * unified audit trail in the same call, so the Quickwit projection
 * sees SLA lifecycle/breach/escalation events too.
 *
 * <p>Mapping: category CONFIG (existing unified set; see
 * {@link AuditMirror}), action {@code sla.<event_type>} lower-case,
 * actor = silo actor (blank -&gt; SYSTEM, e.g. timer breaches),
 * resource {@code slaInstance/<id>} (definition/holiday events use
 * {@code slaDefinition}/{@code holidayCalendar} with no id — the key
 * stays in the detail), outcome FAILURE for {@code *_FAILED} and
 * {@code *_BREACHED}, SUCCESS otherwise. Correlation is derived from
 * the SLA instance scope when known: {@code case:<caseInstanceId>},
 * else {@code process:<processInstanceId>}, else
 * {@code <scopeType>:<scopeId>}, else {@code sla:<instanceId>}.
 * E-mail addresses in the silo detail are redacted before mirroring;
 * credential-looking assignments are redacted again by the unified
 * writer.
 */
@Service
public class SlaAuditWriter {

    private static final Pattern EMAIL = Pattern.compile(
            "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

    private final SlaAuditRepository auditRepository;
    private final SlaInstanceRepository instanceRepository;
    private final AuditTrail unifiedAudit;

    public SlaAuditWriter(SlaAuditRepository auditRepository,
                          SlaInstanceRepository instanceRepository,
                          AuditTrail unifiedAudit) {
        this.auditRepository = auditRepository;
        this.instanceRepository = instanceRepository;
        this.unifiedAudit = unifiedAudit;
    }

    /** Saves the silo row and mirrors it; returns the saved row. */
    public SlaAuditEntity record(SlaAuditEntity row) {
        SlaAuditEntity saved = auditRepository.save(row);
        mirror(saved, false);
        return saved;
    }

    /**
     * Mirrors an already-saved silo row into unified audit (live via
     * {@link #record}, historical via the Hub backfill).
     *
     * @return unified audit row id, or null if the unified write failed
     */
    public Long mirror(SlaAuditEntity row, boolean backfill) {
        String correlation = correlationOf(row);
        String detail = AuditMirror.detail(
                AuditMirror.sourceMarker(AuditMirror.SOURCE_SLA,
                        row.getId()),
                AuditMirror.correlationToken(correlation),
                backfill ? "backfill=true;" : null,
                backfill ? AuditMirror.kv("originalAt",
                        row.getCreatedAt()) : null,
                AuditMirror.kv("eventType", row.getEventType()),
                AuditMirror.kv("slaInstanceId", row.getSlaInstanceId()),
                row.getDetail() == null ? null
                        : AuditMirror.truncate(redactEmails(row.getDetail()),
                                1000));
        // Mirror joins the caller's transaction (see AuditTrail):
        // it must commit/roll back with the silo row and must not
        // open a second pool connection next to the caller's.
        return unifiedAudit.recordInCallerTransaction(
                AuditTrail.AuditEvent.user(
                row.getTenantId(), AuditMirror.CATEGORY_SLA, action(row),
                row.getActor(), resourceType(row),
                row.getSlaInstanceId() == null ? null
                        : String.valueOf(row.getSlaInstanceId()),
                outcome(row.getEventType()), detail)
                .withCorrelationId(
                        AuditMirror.correlationValue(correlation)));
    }

    static String action(SlaAuditEntity row) {
        String type = row.getEventType() == null ? "unknown"
                : row.getEventType().trim().toLowerCase(Locale.ROOT);
        return "sla." + type;
    }

    static String outcome(String eventType) {
        if (eventType != null && (eventType.endsWith("_FAILED")
                || eventType.endsWith("_BREACHED"))) {
            return AuditDefaults.FAILURE;
        }
        return AuditDefaults.SUCCESS;
    }

    private static String resourceType(SlaAuditEntity row) {
        if (AuditEventTypes.DEFINITION_DEPLOYED.equals(row.getEventType())
                || AuditEventTypes.DEFINITION_DELETED
                        .equals(row.getEventType())) {
            return "slaDefinition";
        }
        if (AuditEventTypes.HOLIDAY_CALENDAR_CHANGED
                .equals(row.getEventType())) {
            return "holidayCalendar";
        }
        return "slaInstance";
    }

    /**
     * Correlation from the SLA instance's case/process scope. The
     * instance lookup is best-effort: a deleted instance (backfill of
     * old rows) falls back to {@code sla:<instanceId>}.
     */
    String correlationOf(SlaAuditEntity row) {
        if (row.getSlaInstanceId() == null) {
            return null;
        }
        try {
            SlaInstanceEntity instance = instanceRepository
                    .findById(row.getSlaInstanceId()).orElse(null);
            if (instance != null) {
                if (notBlank(instance.getCaseInstanceId())) {
                    return "case:" + instance.getCaseInstanceId();
                }
                if (notBlank(instance.getProcessInstanceId())) {
                    return "process:" + instance.getProcessInstanceId();
                }
                if (notBlank(instance.getScopeId())) {
                    String scope = notBlank(instance.getScopeType())
                            ? instance.getScopeType()
                                    .toLowerCase(Locale.ROOT)
                            : "scope";
                    return scope + ":" + instance.getScopeId();
                }
            }
        } catch (RuntimeException ignored) {
            // correlation is best-effort; never break the audit write
        }
        return "sla:" + row.getSlaInstanceId();
    }

    static String redactEmails(String detail) {
        return detail == null ? null
                : EMAIL.matcher(detail).replaceAll("[email]");
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
