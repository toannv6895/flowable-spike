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
 * activated only in {@code sla.timer.mode=flowable-job} — this configurer is
 * the single source of truth for that flag (application.properties no longer
 * sets flowable.async-executor-activate), so poller mode keeps the executor
 * off exactly as before. Note that in flowable-job mode the executor also
 * runs ordinary BPMN async continuations/timer events, which is the normal
 * Flowable deployment shape.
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
            configuration.setAsyncExecutorActivate(TimerModes.isFlowableJob(mode));
        };
    }
}
