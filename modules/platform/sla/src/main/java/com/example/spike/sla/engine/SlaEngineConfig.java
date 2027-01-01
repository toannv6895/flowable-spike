package com.example.spike.sla.engine;

import com.example.spike.sla.domain.TimerModes;
import org.flowable.spring.boot.ProcessEngineConfigurationConfigurer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * SLA engine wiring: enables the timer poller scheduling and registers the
 * SLA job handler on the process engine. The Flowable async executor is
 * ALWAYS activated: it runs ordinary BPMN/CMMN async continuations and
 * timer events, which must fire on their own in every deployment shape
 * (wave1b inspect runtime-2: coupling it to sla.timer.mode left timers
 * and async jobs stuck forever in the default poller mode, and failed
 * jobs never reached dead-letter). {@code sla.timer.mode} now only
 * selects how SLA timers themselves fire — DB poller rows (no Flowable
 * job exists, so the executor cannot double-fire them) or Flowable
 * timer jobs through {@code SlaTimerJobHandler}.
 */
@Configuration
@EnableScheduling
public class SlaEngineConfig {

    @Bean
    public ProcessEngineConfigurationConfigurer slaTimerConfigurer(
            SlaTimerJobHandler slaTimerJobHandler,
            @Value("${sla.timer.mode:" + TimerModes.POLLER + "}") String timerMode) {
        String mode = TimerModes.requireValid(timerMode);
        return configuration -> {
            // addJobHandler NPEs before the jobHandlers map is initialised;
            // customJobHandlers is the pre-init registration list.
            configuration.setCustomJobHandlers(java.util.List.of(slaTimerJobHandler));
            // Validate the mode value, but never gate the executor on it.
            TimerModes.requireValid(mode);
            configuration.setAsyncExecutorActivate(true);
            // Acquire cadence is tuned in application.properties
            // (flowable.process.async.executor.*): Spring Boot binds
            // those after this configurer, overwriting direct
            // executor-config mutations here. The failed-job wait
            // (seconds, default 10) is an engine-config value, so
            // it is set here: a PT1S retry cycle must retry in ~1s,
            // not after the 10s default wait.
            // L76: see FlowableConfig; 5s own-decision default
            // instead of the 1s retry hammer, env-tunable via
            // system property spike.reliability.failed-job-wait-seconds.
            int wait = Integer.getInteger(
                    "spike.reliability.failed-job-wait-seconds", 5);
            configuration.setAsyncFailedJobWaitTime(wait);
            configuration.setDefaultFailedJobWaitTime(wait);
        };
    }
}
