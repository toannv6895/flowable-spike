package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.example.spike.sla.application.DbSlaTimerScheduler;
import com.example.spike.sla.application.SlaRuntimeService;
import com.example.spike.sla.application.SlaTimerClaimService;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.domain.TimerKinds;
import com.example.spike.sla.domain.TimerModes;
import com.example.spike.sla.engine.FlowableTimerJobGateway;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.sla.infrastructure.persistence.SlaTimerEntity;
import com.example.spike.sla.infrastructure.persistence.SlaTimerRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Poller-mode timer safety: atomic multi-instance claim, restart recovery
 * from a persisted PENDING row, idempotent firing, retry then FAILED.
 */
@SpringBootTest
class SlaTimerPollerTest {

    @Autowired
    private ApplicationContext context;
    @Autowired
    private DbSlaTimerScheduler scheduler;
    @Autowired
    private SlaRuntimeService runtimeService;
    @Autowired
    private SlaTimerRepository timerRepository;
    @Autowired
    private SlaInstanceRepository instanceRepository;
    @Autowired
    private SlaAuditRepository auditRepository;
    @Autowired
    private SlaTimerClaimService claimService;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void concurrentPollersClaimAndFireExactlyOnce() throws Exception {
        SlaInstanceEntity instance = seedInstance("{}");
        SlaTimerEntity timer = timerRepository.save(new SlaTimerEntity(instance.getId(),
                TimerKinds.COMPLETION_BREACH, null, Instant.now().plusSeconds(30)));
        DbSlaTimerScheduler secondNode = newScheduler(3, 0);

        try (var executor = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> results = executor.invokeAll(List.of(
                    (Callable<Integer>) () -> scheduler.fireDueTimers(Instant.now().plusSeconds(60)),
                    (Callable<Integer>) () -> secondNode.fireDueTimers(Instant.now().plusSeconds(60))));
            int claimed = results.get(0).get() + results.get(1).get();
            assertEquals(1, claimed, "exactly one poller may claim the timer");
        }
        assertEquals(SlaTimerEntity.STATUS_FIRED,
                timerRepository.findById(timer.getId()).orElseThrow().getStatus());
        assertTrue(instanceRepository.findById(instance.getId()).orElseThrow()
                .isCompletionBreached());
        assertEquals(1, breachAuditCount(instance.getId()));
    }

    @Test
    void pendingRowSurvivesRestartAndFiresFromNewScheduler() {
        // Row written before a (simulated) restart: a brand-new scheduler
        // instance with no in-memory state must pick it up.
        SlaInstanceEntity instance = seedInstance("{}");
        timerRepository.save(new SlaTimerEntity(instance.getId(),
                TimerKinds.COMPLETION_BREACH, null, Instant.now().plusSeconds(30)));

        int fired = newScheduler(3, 0).fireDueTimers(Instant.now().plusSeconds(60));

        assertTrue(fired >= 1);
        assertTrue(instanceRepository.findById(instance.getId()).orElseThrow()
                .isCompletionBreached());
    }

    @Test
    void firingSameTimerTwiceIsIdempotent() {
        SlaInstanceEntity instance = seedInstance("{}");

        runtimeService.onTimerFired(instance.getId(), TimerKinds.COMPLETION_BREACH, null);
        runtimeService.onTimerFired(instance.getId(), TimerKinds.COMPLETION_BREACH, null);

        assertTrue(instanceRepository.findById(instance.getId()).orElseThrow()
                .isCompletionBreached());
        assertEquals(1, breachAuditCount(instance.getId()),
                "duplicate fire must not duplicate the breach audit");
    }

    @Test
    void failingTimerRetriesWithBackoffThenMarksFailed() {
        // Escalation on a corrupt snapshot makes onTimerFired throw.
        SlaInstanceEntity instance = seedInstance("not-json");
        SlaTimerEntity timer = timerRepository.save(new SlaTimerEntity(instance.getId(),
                TimerKinds.ESCALATION, "esc-1", Instant.now().plusSeconds(30)));
        DbSlaTimerScheduler retrying = newScheduler(2, 0);

        retrying.fireDueTimers(Instant.now().plusSeconds(60));
        SlaTimerEntity afterFirst = timerRepository.findById(timer.getId()).orElseThrow();
        assertEquals(SlaTimerEntity.STATUS_PENDING, afterFirst.getStatus());
        assertEquals(1, afterFirst.getAttempts());
        assertNotNull(afterFirst.getLastError());

        retrying.fireDueTimers(Instant.now().plusSeconds(120));
        SlaTimerEntity afterSecond = timerRepository.findById(timer.getId()).orElseThrow();
        assertEquals(SlaTimerEntity.STATUS_FAILED, afterSecond.getStatus());
        assertEquals(2, afterSecond.getAttempts());
    }

    private DbSlaTimerScheduler newScheduler(int maxAttempts, long backoffMs) {
        return new DbSlaTimerScheduler(timerRepository, instanceRepository, claimService,
                context.getBeanProvider(SlaRuntimeService.class),
                context.getBeanProvider(FlowableTimerJobGateway.class),
                transactionManager, TimerModes.POLLER, maxAttempts, backoffMs);
    }

    private long breachAuditCount(Long instanceId) {
        return auditRepository.findBySlaInstanceIdOrderByIdAsc(instanceId).stream()
                .filter(e -> AuditEventTypes.COMPLETION_BREACHED.equals(e.getEventType()))
                .count();
    }

    private SlaInstanceEntity seedInstance(String snapshot) {
        SlaInstanceEntity instance = new SlaInstanceEntity();
        instance.setTenantId("timer-tenant");
        instance.setDefinitionKey("timerSla");
        instance.setDefinitionVersion(1);
        instance.setDefinitionSnapshot(snapshot);
        instance.setScopeType(ScopeTypes.TASK);
        instance.setScopeId("scope-" + System.nanoTime());
        instance.setState(InstanceStates.ACTIVE);
        instance.setTimezone("Asia/Ho_Chi_Minh");
        instance.setCreatedAt(Instant.now().minusSeconds(3600));
        instance.setCompletionDue(Instant.now().minusSeconds(60));
        return instanceRepository.save(instance);
    }
}
