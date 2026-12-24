package com.example.spike.sla.engine;

import com.example.spike.sla.application.SlaRuntimeService;
import com.example.spike.sla.application.SlaTimerClaimService;
import com.example.spike.sla.domain.TimerModes;
import com.example.spike.sla.infrastructure.persistence.SlaTimerEntity;
import com.example.spike.sla.infrastructure.persistence.SlaTimerRepository;
import org.flowable.common.engine.impl.interceptor.CommandContext;
import org.flowable.job.service.JobHandler;
import org.flowable.job.service.impl.persistence.entity.JobEntity;
import org.flowable.variable.api.delegate.VariableScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Flowable job handler for SLA timers (sla.timer.mode=flowable-job),
 * registered on the process engine configuration by {@link SlaEngineConfig}.
 *
 * <p>The handler configuration is the sla_timer registry id. The registry
 * row is claimed atomically (PENDING → FIRED) inside the job transaction
 * before firing: if the claim loses (timer cancelled, already fired by the
 * poller during a mode migration, or a duplicate job) the handler returns
 * without firing. If firing throws, the job transaction — including the
 * claim — rolls back and Flowable's job retry fires it again.
 */
@Component
public class SlaTimerJobHandler implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(SlaTimerJobHandler.class);

    private final SlaTimerRepository timerRepository;
    private final SlaTimerClaimService claimService;
    private final ObjectProvider<SlaRuntimeService> runtimeServiceProvider;

    public SlaTimerJobHandler(SlaTimerRepository timerRepository,
                              SlaTimerClaimService claimService,
                              ObjectProvider<SlaRuntimeService> runtimeServiceProvider) {
        this.timerRepository = timerRepository;
        this.claimService = claimService;
        this.runtimeServiceProvider = runtimeServiceProvider;
    }

    @Override
    public String getType() {
        return TimerModes.JOB_HANDLER_TYPE;
    }

    @Override
    public void execute(JobEntity job, String configuration, VariableScope variableScope,
                        CommandContext commandContext) {
        // MDC scope for the Flowable async-executor thread
        // (observability): job + timer id on every log line of this
        // firing, previous map restored in finally so the pooled
        // executor thread returns without this timer's context.
        java.util.Map<String, String> previousMdc =
                MDC.getCopyOfContextMap();
        MDC.put("job", "sla-timer-job");
        if (configuration != null && !configuration.isBlank()) {
            MDC.put("slaTimerId", configuration.trim());
        }
        try {
            executeInternal(job, configuration, variableScope,
                    commandContext);
        } finally {
            if (previousMdc == null || previousMdc.isEmpty()) {
                MDC.clear();
            } else {
                MDC.setContextMap(previousMdc);
            }
        }
    }

    private void executeInternal(JobEntity job, String configuration,
                                 VariableScope variableScope,
                                 CommandContext commandContext) {
        Long timerId;
        try {
            timerId = Long.valueOf(configuration);
        } catch (NumberFormatException e) {
            log.warn("SLA timer job {} has invalid configuration, ignoring", job.getId());
            return;
        }
        SlaTimerEntity timer = timerRepository.findById(timerId).orElse(null);
        if (timer == null) {
            log.debug("SLA timer {} no longer exists, job {} ignored", timerId, job.getId());
            return;
        }
        if (!claimService.claim(timerId)) {
            log.debug("SLA timer {} already claimed/cancelled, job {} ignored", timerId, job.getId());
            return;
        }
        runtimeServiceProvider.getObject()
                .onTimerFired(timer.getSlaInstanceId(), timer.getKind(), timer.getStepId());
    }
}
