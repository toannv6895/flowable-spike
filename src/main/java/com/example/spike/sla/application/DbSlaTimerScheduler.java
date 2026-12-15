package com.example.spike.sla.application;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import com.example.spike.sla.infrastructure.persistence.SlaTimerEntity;
import com.example.spike.sla.infrastructure.persistence.SlaTimerRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Persistent SLA timer scheduler backed by the sla_timer table.
 *
 * The Flowable async executor is disabled in this application
 * (flowable.async-executor-activate=false) and Flowable exposes no public
 * API to create custom timer jobs, so SLA timers live in their own table
 * behind the SlaTimerScheduler interface: they survive restart, are claimed
 * atomically before firing (no double fire across nodes), and can be swapped
 * for a job-executor implementation later without touching the runtime.
 */
@Component
public class DbSlaTimerScheduler implements SlaTimerScheduler {

    private static final Logger log = LoggerFactory.getLogger(DbSlaTimerScheduler.class);

    private final SlaTimerRepository timerRepository;
    private final ObjectProvider<SlaRuntimeService> runtimeServiceProvider;
    private final TransactionTemplate transactionTemplate;

    public DbSlaTimerScheduler(SlaTimerRepository timerRepository,
                               ObjectProvider<SlaRuntimeService> runtimeServiceProvider,
                               PlatformTransactionManager transactionManager) {
        this.timerRepository = timerRepository;
        this.runtimeServiceProvider = runtimeServiceProvider;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    @Transactional
    public void schedule(Long slaInstanceId, String kind, String stepId, Instant fireAt) {
        timerRepository.save(new SlaTimerEntity(slaInstanceId, kind, stepId, fireAt));
    }

    @Override
    @Transactional
    public void cancel(Long slaInstanceId, Set<String> kinds) {
        timerRepository.findBySlaInstanceIdAndStatus(slaInstanceId, SlaTimerEntity.STATUS_PENDING)
                .stream()
                .filter(timer -> kinds.contains(timer.getKind()))
                .forEach(timerRepository::delete);
    }

    @Override
    @Transactional
    public void cancelAll(Long slaInstanceId) {
        timerRepository.deleteBySlaInstanceIdAndStatus(slaInstanceId, SlaTimerEntity.STATUS_PENDING);
    }

    @Scheduled(fixedDelayString = "${sla.timer.poll-ms:1000}")
    public void poll() {
        fireDueTimers(Instant.now());
    }

    /** Fires all due timers; also called directly by tests for determinism. */
    public int fireDueTimers(Instant now) {
        List<SlaTimerEntity> due = timerRepository
                .findByStatusAndFireAtLessThanEqualOrderByFireAtAsc(SlaTimerEntity.STATUS_PENDING, now);
        int fired = 0;
        for (SlaTimerEntity timer : due) {
            if (!claim(timer.getId())) {
                continue;
            }
            fired++;
            try {
                runtimeServiceProvider.getObject()
                        .onTimerFired(timer.getSlaInstanceId(), timer.getKind(), timer.getStepId());
            } catch (Exception e) {
                log.error("SLA timer {} ({}) failed: {}", timer.getId(), timer.getKind(), e.getMessage(), e);
            }
        }
        return fired;
    }

    boolean claim(Long timerId) {
        Integer updated = transactionTemplate.execute(status -> timerRepository.claim(timerId,
                SlaTimerEntity.STATUS_PENDING, SlaTimerEntity.STATUS_FIRED));
        return updated != null && updated == 1;
    }
}
