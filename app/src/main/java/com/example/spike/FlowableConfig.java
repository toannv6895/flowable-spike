package com.example.spike;

import org.flowable.cmmn.engine.CmmnEngineConfiguration;
import org.flowable.spring.boot.EngineConfigurationConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class FlowableConfig {

    /**
     * The CMMN 1.1 XSD has no serviceTask element (Flowable extension),
     * so schema validation must be disabled to deploy service tasks in cases.
     * This mirrors how custom tasks extend the standard in the platform.
     */
    @Bean
    public EngineConfigurationConfigurer<CmmnEngineConfiguration> cmmnConfigurer() {
        return configuration -> {
            // CMMN async continuations/timer listeners fire on
            // their own, same as BPMN (wave1b inspect runtime-2);
            // never gated on sla.timer.mode.
            configuration.setAsyncExecutorActivate(true);
            // Acquire cadence: application.properties
            // (flowable.cmmn.async.executor.*), bound after this
            // configurer -- see SlaEngineConfig. Failed-job wait
            // (seconds, default 10) is set here like BPMN.
            configuration.setAsyncFailedJobWaitTime(1);
            configuration.setDefaultFailedJobWaitTime(1);
            configuration.setDisableCmmnXmlValidation(true);
            configuration.setEnableSafeCmmnXml(false);
        };
    }
}
