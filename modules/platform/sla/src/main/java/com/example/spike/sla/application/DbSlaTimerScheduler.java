package com.example.spike.sla.application;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import com.example.spike.sla.domain.TimerModes;
import com.example.spike.sla.engine.FlowableTimerJobGateway;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.sla.infrastructure.persistence.SlaTimerEntity;
import com.example.spike.sla.infrastructure.persistence.SlaTimerRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * SLA timer scheduler backed by the sla_timer registry table, with two
 * execution modes selected by {@code sla.timer.mode}:
 *
 * <ul>
 *   <li>{@code poller} (default): this component polls due PENDING rows.
 *       The Flowable async executor stays off.</li>
 *   <li>{@code flowable-job}: scheduling also creates a real Flowable timer
 *       job (see {@link FlowableTimerJobGateway}); the async executor fires
 *       it through {@code SlaTimerJobHandler} and the poller is disabled.
 *       The registry row id is stored on the job and the Flowable job id on
 *       the row, so cancellation deletes both.</li>
 * </ul>
 *
 * <p>Safety properties in both modes: timers are persistent rows (restart
 * recovery — PENDING rows / timer jobs are picked up after restart), firing
 * requires winning the atomic claim in {@link SlaTimerClaimService}
 * (multi-instance safe, no double fire), and
 * {@code SlaRuntimeService.onTimerFired} is idempotent. In poller mode a
 * firing failure resets the timer to PENDING with backoff up to
 * {@code sla.timer.max-attempts}, then marks it FAILED with the last error
 * instead of losing it silently; in flowable-job mode Flowable job retries
 * provide the same guarantee (the claim rolls back with the job
 * transaction).
 */
@Component
public class DbSlaTimerScheduler implements SlaTimerScheduler {

    private static final Logger log = LoggerFactory.getLogger(DbSlaTimerScheduler.class);

    private final SlaTimerRepository timerRepository;
    private final SlaInstanceRepository instanceRepository;
    private final SlaTimerClaimService claimService;
    private final ObjectProvider<SlaRuntimeService> runtimeServiceProvider;
    private final ObjectProvider<FlowableTimerJobGateway> gatewayProvider;
    private final TransactionTemplate transactionTemplate;
    private final String mode;
    private final int maxAttempts;
    private final long retryBackoffMs;

    public DbSlaTimerScheduler(SlaTimerRepository timerRepository,
                               SlaInstanceRepository instanceRepository,
                               SlaTimerClaimService claimService,
                               ObjectProvider<SlaRuntimeService> runtimeServiceProvider,
                               ObjectProvider<FlowableTimerJobGateway> gatewayProvider,
                               PlatformTransactionManager transactionManager,
                               @Value("${sla.timer.mode:" + TimerModes.POLLER + "}") String mode,
                               @Value("${sla.timer.max-attempts:3}") int maxAttempts,
                               @Value("${sla.timer.retry-backoff-ms:30000}") long retryBackoffMs) {
        this.timerRepository = timerRepository;
        this.instanceRepository = instanceRepository;
        this.claimService = claimService;
        this.runtimeServiceProvider = runtimeServiceProvider;
        this.gatewayProvider = gatewayProvider;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.mode = TimerModes.requireValid(mode);
        this.maxAttempts = Math.max(1, maxAttempts);
        this.retryBackoffMs = Math.max(0, retryBackoffMs);
    }

    public String mode() {
        return mode;
    }

    @Override
    @Transactional
    public void schedule(Long slaInstanceId, String kind, String stepId, Instant fireAt) {
        SlaTimerEntity timer = timerRepository.save(
                new SlaTimerEntity(slaInstanceId, kind, stepId, fireAt));
        if (TimerModes.isFlowableJob(mode)) {
            String tenantId = instanceRepository.findById(slaInstanceId)
                    .map(instance -> instance.getTenantId()).orElse(null);
            String jobId = gatewayProvider.getObject()
                    .createTimerJob(timer.getId(), fireAt, tenantId);
            timer.setFlowableJobId(jobId);
            timerRepository.save(timer);
        }
    }

    @Override
    @Transactional
    public void cancel(Long slaInstanceId, Set<String> kinds) {
        timerRepository.findBySlaInstanceIdAndStatus(slaInstanceId, SlaTimerEntity.STATUS_PENDING)
                .stream()
                .filter(timer -> kinds.contains(timer.getKind()))
                .toList()
                .forEach(this::deleteTimer);
    }

    @Override
    @Transactional
    public void cancelAll(Long slaInstanceId) {
        timerRepository.findBySlaInstanceIdAndStatus(slaInstanceId, SlaTimerEntity.STATUS_PENDING)
                .forEach(this::deleteTimer);
    }

    private void deleteTimer(SlaTimerEntity timer) {
        if (timer.getFlowableJobId() != null) {
            gatewayProvider.getObject().deleteTimerJob(timer.getFlowableJobId());
        }
        timerRepository.delete(timer);
    }

    /**
     * Mode migration on startup. poller → flowable-job: PENDING registry
     * rows created under the poller have no Flowable job yet, so one is
     * created for each. flowable-job → poller: leftover Flowable jobs are
     * deleted and the poller takes over the PENDING rows. Either way the
     * atomic claim prevents a double fire if a job and the poller race
     * during the switch. Procedure: stop the app, flip sla.timer.mode,
     * start — no manual SQL needed.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void migratePendingTimers() {
        // All PENDING rows regardless of fire time. (Instant.MAX as a
        // query bound overflows PostgreSQL timestamptz, so query by
        // status only.)
        List<SlaTimerEntity> pending = timerRepository
                .findByStatusOrderByFireAtAsc(SlaTimerEntity.STATUS_PENDING);
        for (SlaTimerEntity timer : pending) {
            try {
                if (TimerModes.isFlowableJob(mode) && timer.getFlowableJobId() == null) {
                    transactionTemplate.executeWithoutResult(status -> {
                        String tenantId = instanceRepository.findById(timer.getSlaInstanceId())
                                .map(instance -> instance.getTenantId()).orElse(null);
                        String jobId = gatewayProvider.getObject().createTimerJob(
                                timer.getId(), timer.getFireAt(), tenantId);
                        timer.setFlowableJobId(jobId);
                        timerRepository.save(timer);
                    });
                } else if (!TimerModes.isFlowableJob(mode) && timer.getFlowableJobId() != null) {
                    gatewayProvider.getObject().deleteTimerJob(timer.getFlowableJobId());
                    transactionTemplate.executeWithoutResult(status -> {
                        timer.setFlowableJobId(null);
                        timerRepository.save(timer);
                    });
                }
            } catch (Exception e) {
                log.error("SLA timer {} mode migration failed: {}",
                        timer.getId(), e.getMessage(), e);
            }
        }
    }

    @Scheduled(fixedDelayString = "${sla.timer.poll-ms:1000}")
    public void poll() {
        if (TimerModes.isFlowableJob(mode)) {
            return;
        }
        fireDueTimers(Instant.now());
    }

    /**
     * Fires all due timers (poller mode); also called directly by tests for
     * determinism. Returns how many timers were claimed and fired (a firing
     * failure rescheduled for retry still counts as an attempt — see the
     * timer row status for the outcome).
     */
    public int fireDueTimers(Instant now) {
        List<SlaTimerEntity> due = timerRepository
                .findByStatusAndFireAtLessThanEqualOrderByFireAtAsc(SlaTimerEntity.STATUS_PENDING, now);
        int fired = 0;
        for (SlaTimerEntity timer : due) {
            // MDC scope per timer (observability): logs for this
            // firing carry job + timer id; the previous map (the
            // scheduled-run context) is restored afterwards so one
            // timer's context never leaks into the next.
            java.util.Map<String, String> previousMdc =
                    MDC.getCopyOfContextMap();
            MDC.put("job", "sla-timer-poll");
            MDC.put("slaTimerId", String.valueOf(timer.getId()));
            try {
                if (!claimService.claim(timer.getId())) {
                    continue;
                }
                fired++;
                try {
                    runtimeServiceProvider.getObject()
                            .onTimerFired(timer.getSlaInstanceId(), timer.getKind(), timer.getStepId());
                } catch (Exception e) {
                    handleFireFailure(timer, now, e);
                }
            } finally {
                if (previousMdc == null || previousMdc.isEmpty()) {
                    MDC.clear();
                } else {
                    MDC.setContextMap(previousMdc);
                }
            }
        }
        return fired;
    }

    private void handleFireFailure(SlaTimerEntity timer, Instant now, Exception failure) {
        int attempts = timer.getAttempts() + 1;
        String error = failure.getClass().getSimpleName() + ": " + failure.getMessage();
        if (error.length() > 1000) {
            error = error.substring(0, 1000);
        }
        String lastError = error;
        if (attempts >= maxAttempts) {
            log.error("SLA timer {} ({}) failed {} times, marking FAILED: {}",
                    timer.getId(), timer.getKind(), attempts, error, failure);
            transactionTemplate.executeWithoutResult(status -> timerRepository.markFailed(
                    timer.getId(), SlaTimerEntity.STATUS_FAILED, SlaTimerEntity.STATUS_FIRED,
                    attempts, lastError));
        } else {
            Instant retryAt = now.plusMillis(retryBackoffMs * attempts);
            log.warn("SLA timer {} ({}) failed (attempt {}), retry at {}: {}",
                    timer.getId(), timer.getKind(), attempts, retryAt, error);
            transactionTemplate.executeWithoutResult(status -> timerRepository.resetForRetry(
                    timer.getId(), SlaTimerEntity.STATUS_PENDING, SlaTimerEntity.STATUS_FIRED,
                    retryAt, attempts, lastError));
        }
    }

    boolean claim(Long timerId) {
        return claimService.claim(timerId);
    }
}
