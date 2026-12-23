package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.time.Instant;
import java.util.Set;

import com.example.spike.sla.application.DbSlaTimerScheduler;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.domain.TimerKinds;
import com.example.spike.sla.domain.TimerModes;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.sla.infrastructure.persistence.SlaTimerEntity;
import com.example.spike.sla.infrastructure.persistence.SlaTimerRepository;
import org.flowable.engine.ManagementService;
import org.flowable.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.flowable.job.api.Job;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * flowable-job timer mode: async executor activated by sla.timer.mode,
 * custom job handler registered, scheduling creates a real Flowable timer
 * job, the executor (not the poller) fires it, cancellation deletes the job.
 * Own H2 database so poller-mode test contexts cannot claim these timers.
 */
@SpringBootTest(properties = {
        "sla.timer.mode=flowable-job",
        "spring.datasource.url=jdbc:h2:mem:flowable-sla-job;DB_CLOSE_DELAY=-1"
})
class SlaTimerFlowableJobTest {

    @Autowired
    private DbSlaTimerScheduler scheduler;
    @Autowired
    private ManagementService managementService;
    @Autowired
    private ProcessEngineConfigurationImpl processEngineConfiguration;
    @Autowired
    private SlaTimerRepository timerRepository;
    @Autowired
    private SlaInstanceRepository instanceRepository;

    @Test
    void asyncExecutorAndHandlerAreRegistered() {
        assertEquals(TimerModes.FLOWABLE_JOB, scheduler.mode());
        assertTrue(processEngineConfiguration.isAsyncExecutorActivate());
        assertTrue(processEngineConfiguration.getJobServiceConfiguration().getJobHandlers()
                .containsKey(TimerModes.JOB_HANDLER_TYPE));
    }

    @Test
    void executorFiresSlaTimerJob() throws Exception {
        SlaInstanceEntity instance = seedInstance();
        scheduler.schedule(instance.getId(), TimerKinds.COMPLETION_BREACH, null,
                Instant.now().plusSeconds(2));

        SlaTimerEntity timer = timerRepository
                .findBySlaInstanceIdAndStatus(instance.getId(), SlaTimerEntity.STATUS_PENDING)
                .get(0);
        assertNotNull(timer.getFlowableJobId(), "registry row must carry the Flowable job id");
        Job job = managementService.createTimerJobQuery()
                .jobId(timer.getFlowableJobId()).singleResult();
        assertNotNull(job, "real Flowable timer job must exist");
        assertEquals(TimerModes.JOB_HANDLER_TYPE, job.getJobHandlerType());
        assertEquals(String.valueOf(timer.getId()), job.getJobHandlerConfiguration());

        // Poller is disabled in this mode; only the async executor may fire it.
        scheduler.poll();
        assertEquals(SlaTimerEntity.STATUS_PENDING,
                timerRepository.findById(timer.getId()).orElseThrow().getStatus());

        Instant deadline = Instant.now().plusSeconds(45);
        while (Instant.now().isBefore(deadline)) {
            if (instanceRepository.findById(instance.getId()).orElseThrow()
                    .isCompletionBreached()) {
                break;
            }
            Thread.sleep(500);
        }
        assertTrue(instanceRepository.findById(instance.getId()).orElseThrow()
                .isCompletionBreached(), "async executor did not fire the SLA timer job");
        assertEquals(SlaTimerEntity.STATUS_FIRED,
                timerRepository.findById(timer.getId()).orElseThrow().getStatus());
    }

    @Test
    void cancelDeletesFlowableTimerJobAndRegistryRow() {
        SlaInstanceEntity instance = seedInstance();
        scheduler.schedule(instance.getId(), TimerKinds.COMPLETION_BREACH, null,
                Instant.now().plusSeconds(3600));
        SlaTimerEntity timer = timerRepository
                .findBySlaInstanceIdAndStatus(instance.getId(), SlaTimerEntity.STATUS_PENDING)
                .get(0);
        assertNotNull(managementService.createTimerJobQuery()
                .jobId(timer.getFlowableJobId()).singleResult());

        scheduler.cancel(instance.getId(), Set.of(TimerKinds.COMPLETION_BREACH));

        assertTrue(timerRepository.findById(timer.getId()).isEmpty());
        if (managementService.createTimerJobQuery()
                .jobId(timer.getFlowableJobId()).singleResult() != null) {
            fail("Flowable timer job must be deleted on cancel");
        }
    }

    @Test
    void migrationBackfillsFlowableJobForPollerEraRow() {
        SlaInstanceEntity instance = seedInstance();
        SlaTimerEntity timer = timerRepository.save(new SlaTimerEntity(instance.getId(),
                TimerKinds.COMPLETION_BREACH, null, Instant.now().plusSeconds(3600)));
        org.junit.jupiter.api.Assertions.assertNull(timer.getFlowableJobId());

        scheduler.migratePendingTimers();

        SlaTimerEntity migrated = timerRepository.findById(timer.getId()).orElseThrow();
        assertNotNull(migrated.getFlowableJobId());
        assertNotNull(managementService.createTimerJobQuery()
                .jobId(migrated.getFlowableJobId()).singleResult());
        scheduler.cancelAll(instance.getId());
    }

    private SlaInstanceEntity seedInstance() {
        SlaInstanceEntity instance = new SlaInstanceEntity();
        instance.setTenantId("job-tenant");
        instance.setDefinitionKey("jobSla");
        instance.setDefinitionVersion(1);
        instance.setDefinitionSnapshot("{}");
        instance.setScopeType(ScopeTypes.TASK);
        instance.setScopeId("scope-" + System.nanoTime());
        instance.setState(InstanceStates.ACTIVE);
        instance.setTimezone("Asia/Ho_Chi_Minh");
        instance.setCreatedAt(Instant.now().minusSeconds(3600));
        instance.setCompletionDue(Instant.now().plusSeconds(2));
        return instanceRepository.save(instance);
    }
}
