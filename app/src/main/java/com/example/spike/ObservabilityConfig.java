package com.example.spike;

import org.springframework.boot.task.SimpleAsyncTaskExecutorCustomizer;
import org.springframework.boot.task.SimpleAsyncTaskSchedulerCustomizer;
import org.springframework.boot.task.ThreadPoolTaskExecutorCustomizer;
import org.springframework.boot.task.ThreadPoolTaskSchedulerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Observability wiring owned by the assembly module: MDC
 * propagation into async work and MDC isolation for scheduled
 * work. Tracing/metrics themselves are auto-configured from
 * {@code spring-boot-starter-opentelemetry} +
 * {@code micrometer-registry-prometheus} and the
 * {@code management.*} properties (OTLP export off by default,
 * Prometheus scrape internal-only behind
 * {@link PrometheusAccessFilter}).
 *
 * <p>Customizers are used instead of replacing the executor or
 * scheduler beans, so Boot's pool sizing/thread naming properties
 * keep applying unchanged (in particular the scheduling pool
 * stays at its configured size; this change does not alter job
 * concurrency). Both executor/scheduler flavours are covered
 * because {@code spring.task.*.mode=auto} may select either.
 */
@Configuration
@EnableAsync
public class ObservabilityConfig {

    @Bean
    ThreadPoolTaskExecutorCustomizer mdcTaskExecutorCustomizer() {
        MdcPropagatingTaskDecorator decorator =
                new MdcPropagatingTaskDecorator();
        return executor -> executor.setTaskDecorator(decorator);
    }

    @Bean
    SimpleAsyncTaskExecutorCustomizer mdcSimpleTaskExecutorCustomizer() {
        MdcPropagatingTaskDecorator decorator =
                new MdcPropagatingTaskDecorator();
        return executor -> executor.setTaskDecorator(decorator);
    }

    @Bean
    ThreadPoolTaskSchedulerCustomizer mdcTaskSchedulerCustomizer() {
        ScheduledMdcTaskDecorator decorator =
                new ScheduledMdcTaskDecorator();
        return scheduler -> scheduler.setTaskDecorator(decorator);
    }

    @Bean
    SimpleAsyncTaskSchedulerCustomizer mdcSimpleTaskSchedulerCustomizer() {
        ScheduledMdcTaskDecorator decorator =
                new ScheduledMdcTaskDecorator();
        return scheduler -> scheduler.setTaskDecorator(decorator);
    }
}
