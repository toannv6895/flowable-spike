package com.example.spike.sla.engine;

import java.time.Instant;
import java.util.Date;

import com.example.spike.sla.domain.TimerModes;
import org.flowable.common.engine.api.FlowableObjectNotFoundException;
import org.flowable.engine.ManagementService;
import org.flowable.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.flowable.job.service.impl.persistence.entity.TimerJobEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Creates/deletes real Flowable timer jobs for SLA timers
 * (sla.timer.mode=flowable-job).
 *
 * <p>Flowable has no public API to create a custom timer job, so creation
 * goes through the engine's internal job service
 * ({@code TimerJobEntityManager}) inside a Flowable command. When called
 * from the SLA scheduler's Spring transaction the command joins that
 * transaction, so the sla_timer registry row and the Flowable job commit
 * atomically. The job handler type is {@link TimerModes#JOB_HANDLER_TYPE}
 * and the handler configuration is the sla_timer registry id, which the
 * handler claims atomically before firing — a retried or duplicated job
 * therefore cannot fire an SLA timer twice.
 */
@Component
public class FlowableTimerJobGateway {

    private static final Logger log = LoggerFactory.getLogger(FlowableTimerJobGateway.class);
    static final int JOB_RETRIES = 3;

    private final ProcessEngineConfigurationImpl processEngineConfiguration;
    private final ManagementService managementService;

    public FlowableTimerJobGateway(ProcessEngineConfigurationImpl processEngineConfiguration,
                                   ManagementService managementService) {
        this.processEngineConfiguration = processEngineConfiguration;
        this.managementService = managementService;
    }

    /** Creates a timer job firing at {@code fireAt}; returns the Flowable job id. */
    public String createTimerJob(Long slaTimerId, Instant fireAt, String tenantId) {
        return processEngineConfiguration.getCommandExecutor().execute(commandContext -> {
            TimerJobEntity timerJob = processEngineConfiguration.getJobServiceConfiguration()
                    .getTimerJobEntityManager().create();
            timerJob.setJobType("timer");
            timerJob.setJobHandlerType(TimerModes.JOB_HANDLER_TYPE);
            timerJob.setJobHandlerConfiguration(String.valueOf(slaTimerId));
            timerJob.setDuedate(Date.from(fireAt));
            timerJob.setRetries(JOB_RETRIES);
            timerJob.setCategory(TimerModes.JOB_CATEGORY);
            timerJob.setExclusive(false);
            timerJob.setCreateTime(new Date());
            if (tenantId != null && !tenantId.isBlank()) {
                timerJob.setTenantId(tenantId);
            }
            processEngineConfiguration.getJobServiceConfiguration()
                    .getTimerJobEntityManager().insertTimerJobEntity(timerJob);
            return timerJob.getId();
        });
    }

    /**
     * Deletes a timer job that has not fired yet. A job whose due date had
     * already passed may have been moved to the executable job table by the
     * engine, so both tables are tried; a missing job (already fired) is
     * not an error because the registry claim is the firing guard.
     */
    public void deleteTimerJob(String flowableJobId) {
        if (flowableJobId == null || flowableJobId.isBlank()) {
            return;
        }
        try {
            managementService.deleteTimerJob(flowableJobId);
            return;
        } catch (FlowableObjectNotFoundException e) {
            // fall through to the executable job table
        }
        try {
            managementService.deleteJob(flowableJobId);
        } catch (FlowableObjectNotFoundException e) {
            log.debug("SLA timer job {} already gone", flowableJobId);
        }
    }
}
