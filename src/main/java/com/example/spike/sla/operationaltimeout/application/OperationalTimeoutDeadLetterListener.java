package com.example.spike.sla.operationaltimeout.application;

import com.example.spike.auditmirror.AuditMirror;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
import com.example.spike.sla.operationaltimeout.domain.OperationalTimeoutConstants;
import com.example.spike.sla.operationaltimeout.events.OperationalTimeoutEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Consumer of the operational-timeout event contract (AG-1): a
 * dead-lettered job needs an operator, so the listener records an
 * operator-attention entry in the unified audit trail (visible in
 * Hub/Audit and the Quickwit projection) in addition to the
 * service's own dead-letter audit row. This is the execution the
 * platform can do itself; re-running the job stays with the worker
 * that owns the inputs — Service Registry / Channel have no public
 * re-execution contract this module may call, and inventing one
 * here would couple SLA to their application internals.
 */
@Component
public class OperationalTimeoutDeadLetterListener {

    private static final Logger LOG = LoggerFactory.getLogger(
            OperationalTimeoutDeadLetterListener.class);
    private static final String ACTOR_SYSTEM = "system";

    private final UnifiedAuditService auditService;

    public OperationalTimeoutDeadLetterListener(
            UnifiedAuditService auditService) {
        this.auditService = auditService;
    }

    @EventListener
    public void onDeadLettered(
            OperationalTimeoutEvents.DeadLettered event) {
        LOG.warn("Operational timeout dead-lettered tenant={} id={} "
                        + "jobKey={} attempts={} reason={}",
                event.tenantId(), event.timeoutId(), event.jobKey(),
                event.attempts(), event.reason());
        try {
            auditService.record(UnifiedAuditService.AuditEvent.user(
                    event.tenantId(), AuditMirror.CATEGORY_SLA,
                    OperationalTimeoutConstants
                            .AUDIT_DEAD_LETTER_NOTIFIED,
                    ACTOR_SYSTEM,
                    OperationalTimeoutConstants.AUDIT_RESOURCE,
                    String.valueOf(event.timeoutId()),
                    AuditDefaults.FAILURE,
                    "jobKey=" + event.jobKey() + "; attempts="
                            + event.attempts() + "; reason="
                            + event.reason()
                            + "; operator attention required"));
        } catch (RuntimeException e) {
            LOG.warn("Dead-letter notification audit failed id={}: {}",
                    event.timeoutId(), e.getMessage());
        }
    }
}
