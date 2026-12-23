package com.example.spike.history.application;

import org.flowable.cmmn.engine.CmmnEngineConfiguration;
import org.flowable.dmn.engine.DmnEngineConfiguration;
import org.flowable.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.flowable.spring.boot.EngineConfigurationConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Engine history wiring for batch D. The OSS engines already support
 * a per-definition history level: BPMN reads the {@code historyLevel}
 * extension element on the process, CMMN on the plan-model stage,
 * but only when the enable*DefinitionHistoryLevel flags are on
 * (default off, global level otherwise). Turning them on makes the
 * per-model config stored by {@link HistoryLevelConfigService} real
 * at deploy time instead of a stored-but-ignored value. DMN history
 * is explicitly kept on so native decision tasks produce historic
 * decision executions (auditdata). Global levels are left at the
 * engine default (audit).
 */
@Configuration
public class HistoryEngineConfig {

    @Bean
    public EngineConfigurationConfigurer<ProcessEngineConfigurationImpl>
            historyLevelProcessConfigurer() {
        return configuration ->
                configuration.setEnableProcessDefinitionHistoryLevel(true);
    }

    @Bean
    public EngineConfigurationConfigurer<CmmnEngineConfiguration>
            historyLevelCaseConfigurer() {
        return configuration ->
                configuration.setEnableCaseDefinitionHistoryLevel(true);
    }

    @Bean
    public EngineConfigurationConfigurer<DmnEngineConfiguration>
            historyLevelDmnConfigurer() {
        return configuration -> configuration.setHistoryEnabled(true);
    }
}
