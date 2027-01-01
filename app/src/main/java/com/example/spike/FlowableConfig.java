package com.example.spike;

import com.example.spike.dmn.api.RecordFieldRuleEngine;
import org.flowable.cmmn.engine.CmmnEngineConfiguration;
import org.flowable.dmn.engine.DmnEngineConfiguration;
import org.flowable.spring.boot.EngineConfigurationConfigurer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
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
            // L76: 1s failed-job wait hammered a failing dependency;
            // 5s own-decision default, env-tunable. Timer acquire
            // cadence stays 1s (application.properties).
            int wait = Integer.getInteger(
                    "spike.reliability.failed-job-wait-seconds", 5);
            configuration.setAsyncFailedJobWaitTime(wait);
            configuration.setDefaultFailedJobWaitTime(wait);
            configuration.setDisableCmmnXmlValidation(true);
            configuration.setEnableSafeCmmnXml(false);
        };
    }

    /**
     * DMN native (businessRuleTask/decisionTask) nạp binding
     * sr:recordField qua executor bọc mặc định của engine
     * (ADR-0010); không gắn thì binding chỉ chạy ở đường
     * DmnEvaluation và task native lặng lẽ dùng biến caller.
     *
     * <p>BeanPostProcessor chứ không phải
     * EngineConfigurationConfigurer: autoconfigure DMN của
     * Flowable không thu thập configurer cho
     * DmnEngineConfiguration (kiểm chứng 2026-12-24, configurer
     * DMN khai báo lặng lẽ không chạy). Post-processor chạy
     * ngay sau khi configuration bean khởi tạo, trước khi
     * DmnEngine bean phụ thuộc nó được build.
     */
    @Bean
    public static BeanPostProcessor dmnRecordFieldPostProcessor(
            ObjectProvider<RecordFieldRuleEngine> ruleEngine) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(
                    Object bean, String beanName) {
                if (bean instanceof DmnEngineConfiguration
                        configuration
                        && !(configuration.getRuleEngineExecutor()
                                instanceof RecordFieldRuleEngine)) {
                    RecordFieldRuleEngine executor =
                            ruleEngine.getObject();
                    executor.bindConfiguration(configuration);
                    configuration.setRuleEngineExecutor(executor);
                }
                return bean;
            }
        };
    }
}
