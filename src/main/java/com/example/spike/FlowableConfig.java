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
            configuration.setDisableCmmnXmlValidation(true);
            configuration.setEnableSafeCmmnXml(false);
        };
    }
}
