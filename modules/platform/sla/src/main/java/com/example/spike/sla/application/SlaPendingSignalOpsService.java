package com.example.spike.sla.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.springframework.data.domain.PageRequest;

import com.example.spike.sla.api.SlaDefaults;
import com.example.spike.sla.api.SlaException;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.domain.ErrorCodes;
import com.example.spike.sla.infrastructure.persistence.SlaAuditEntity;
import com.example.spike.sla.infrastructure.persistence.SlaPendingSignalEntity;
import com.example.spike.sla.infrastructure.persistence.SlaPendingSignalRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * Minimal operator surface for FAILED pending signals (F-QA-5):
 * until this existed a signal that exhausted its replay budget
 * could only be retried by editing the database by hand, and the
 * row stayed FAILED forever.
 *
 * <p>Requeue is tenant-scoped and conditional (FAILED → PENDING,
 * fresh attempt budget, due immediately) so it cannot disturb a
 * live PENDING row, another tenant's row, or race a second
 * requeue. Every requeue is written to audit (silo + unified
 * mirror via {@link SlaAuditWriter}) with the operator as actor;
 * if the audit write fails the requeue itself still stands — the
 * signal is replayable again — but the failure is logged ERROR,
 * never silent. Retention of FAILED rows lives in
 * {@link SlaPendingSignalSweeper}.
 */
@Service
public class SlaPendingSignalOpsService {

    private static final Logger LOG =
            LoggerFactory.getLogger(SlaPendingSignalOpsService.class);

    private final SlaPendingSignalRepository signals;
    private final SlaAuditWriter auditWriter;
    private final Clock wallClock;

    public SlaPendingSignalOpsService(SlaPendingSignalRepository signals,
                                      SlaAuditWriter auditWriter,
                                      @Qualifier(SlaClockConfig.BEAN_NAME)
                                      Clock wallClock) {
        this.signals = signals;
        this.auditWriter = auditWriter;
        this.wallClock = wallClock;
    }

    /** Hard cap for the operator FAILED list. */
    static final int MAX_LIST = 100;
    /** Last-error excerpt cap: enough to recognise, never a dump. */
    static final int MAX_ERROR_CHARS = 200;

    /**
     * One FAILED row for the operator list. Deliberately narrow:
     * no dedupe key / payload ids, last error flattened + capped.
     */
    public record FailedView(long id, String kind, int attempts,
                             String lastError, Instant updatedAt) {
    }

    /** FAILED rows of the caller's tenant, newest first. */
    public List<FailedView> listFailed(String tenantId, int limit) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? SlaDefaults.DEFAULT_TENANT : tenantId;
        int capped = Math.max(1, Math.min(limit, MAX_LIST));
        return signals
                .findByTenantIdAndStateOrderByUpdatedAtDescIdDesc(
                        tenant, SlaPendingSignalEntity.STATE_FAILED,
                        PageRequest.of(0, capped))
                .stream()
                .map(row -> new FailedView(row.getId(), row.getKind(),
                        row.getAttempts(),
                        flattenError(row.getLastError()),
                        row.getUpdatedAt()))
                .toList();
    }

    private static String flattenError(String lastError) {
        if (lastError == null || lastError.isBlank()) {
            return null;
        }
        String flat = lastError.replaceAll("\\s+", " ").strip();
        return flat.length() <= MAX_ERROR_CHARS
                ? flat : flat.substring(0, MAX_ERROR_CHARS) + "…";
    }

    /** Outcome of a successful requeue, for the API response. */
    public record RequeueView(long id, String tenantId, String kind,
                              String state, Instant nextAttemptAt) {
    }

    /**
     * Requeue one FAILED signal for replay.
     *
     * @throws SlaException 404 when the id does not exist in the
     *         caller's tenant (another tenant's row is
     *         indistinguishable from absent), 409 when the row is
     *         not FAILED or a concurrent transition won the race
     */
    public RequeueView requeueFailed(String tenantId, Long id,
                                     String actor) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? SlaDefaults.DEFAULT_TENANT : tenantId;
        SlaPendingSignalEntity signal = signals.findById(id)
                .filter(row -> tenant.equals(row.getTenantId()))
                .orElseThrow(() -> new SlaException(
                        ErrorCodes.PENDING_SIGNAL_NOT_FOUND, 404,
                        "Pending signal not found: " + id));
        if (!SlaPendingSignalEntity.STATE_FAILED.equals(signal.getState())) {
            throw new SlaException(
                    ErrorCodes.PENDING_SIGNAL_STATE_INVALID, 409,
                    "Pending signal " + id + " is " + signal.getState()
                            + ", only FAILED signals can be requeued");
        }
        Instant now = wallClock.instant();
        int updated = signals.requeueFailed(id, tenant,
                SlaPendingSignalEntity.STATE_FAILED,
                SlaPendingSignalEntity.STATE_PENDING, now);
        if (updated != 1) {
            throw new SlaException(
                    ErrorCodes.PENDING_SIGNAL_STATE_INVALID, 409,
                    "Pending signal " + id
                            + " changed state concurrently, not requeued");
        }
        auditRequeued(signal, tenant, actor);
        LOG.info("Pending signal requeued id={} kind={} tenant={} actor={}",
                id, signal.getKind(), tenant, actor);
        return new RequeueView(id, tenant, signal.getKind(),
                SlaPendingSignalEntity.STATE_PENDING, now);
    }

    private void auditRequeued(SlaPendingSignalEntity signal, String tenant,
                               String actor) {
        try {
            auditWriter.record(new SlaAuditEntity(tenant, null,
                    AuditEventTypes.PENDING_SIGNAL_REQUEUED,
                    actor == null || actor.isBlank() ? "system" : actor,
                    "pendingSignalId=" + signal.getId()
                            + " kind=" + signal.getKind()
                            + " dedupeKey=" + signal.getDedupeKey()
                            + " previousAttempts=" + signal.getAttempts()
                            + " lastError=" + signal.getLastError()));
        } catch (RuntimeException e) {
            LOG.error("Pending signal requeue audit write failed id={}: {}",
                    signal.getId(), e.getMessage());
        }
    }
}
