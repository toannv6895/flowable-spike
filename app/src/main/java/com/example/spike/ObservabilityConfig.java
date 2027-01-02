package com.example.spike;

import com.example.spike.audit.application.AuditFailureMonitor;
import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.eventregistry.relay.EventDeliveryRepository;
import com.example.spike.eventregistry.relay.EventOutboxRelay;
import com.example.spike.eventregistry.relay.RelayConstants;
import io.micrometer.core.instrument.Gauge;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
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

    /** L44: audit write failures as a Prometheus counter. */
    @Bean
    MeterBinder auditFailureMeterBinder(AuditFailureMonitor monitor) {
        return (MeterRegistry registry) -> FunctionCounter
                .builder("audit_write_failures", monitor,
                        AuditFailureMonitor::failures)
                .description("Failed audit writes (fail-open, "
                        + "never silent; alert AuditWriteFailures)")
                .register(registry);
    }

    /** Q1: ABAC no-policy would-deny decisions as a counter. */
    @Bean
    MeterBinder abacNoPolicyMeterBinder(
            SecurityPolicyService securityPolicies) {
        return (MeterRegistry registry) -> FunctionCounter
                .builder("abac_no_policy_would_deny", securityPolicies,
                        SecurityPolicyService::noPolicyWouldDenyCount)
                .description("ABAC no-policy would-deny decisions "
                        + "(warn inventory / enforce denials; list "
                        + "endpoints count once per request)")
                .register(registry);
    }

    /**
     * Q5: event relay queue shape as Prometheus gauges (real DB
     * counts, all tenants) plus instance sent/failed counters and
     * paused-tenant count. A missing relay table (dev H2, relay
     * off) yields NaN gauges instead of breaking the scrape.
     */
    @Bean
    MeterBinder eventRelayMeterBinder(
            EventDeliveryRepository deliveries,
            EventOutboxRelay relay) {
        return (MeterRegistry registry) -> {
            for (String status : java.util.List.of(
                    RelayConstants.PENDING, RelayConstants.SENDING,
                    RelayConstants.SENT, RelayConstants.FAILED,
                    RelayConstants.SKIPPED)) {
                Gauge.builder("event_relay_deliveries", deliveries,
                                repo -> countOrNan(repo, status))
                        .tag("status", status)
                        .description("Event relay deliveries by status")
                        .register(registry);
            }
            Gauge.builder("event_relay_paused_tenants", deliveries,
                            repo -> {
                                try {
                                    return repo.pausedTenantCount();
                                } catch (RuntimeException e) {
                                    return Double.NaN;
                                }
                            })
                    .description("Tenants with relay paused")
                    .register(registry);
            FunctionCounter.builder("event_relay_sent", relay,
                            EventOutboxRelay::sentTotal)
                    .description("Deliveries sent by this instance")
                    .register(registry);
            FunctionCounter.builder("event_relay_failed", relay,
                            EventOutboxRelay::failedTotal)
                    .description("Deliveries failed by this instance")
                    .register(registry);
        };
    }

    private static double countOrNan(EventDeliveryRepository repo,
                                     String status) {
        try {
            return repo.countByStatus().getOrDefault(status, 0L);
        } catch (RuntimeException e) {
            return Double.NaN;
        }
    }

    /**
     * Q5: relay health. Disabled is UP (deliberate off, not an
     * outage); enabled but the delivery table unreachable is DOWN;
     * otherwise UP with pending/failed/paused detail. Not in the
     * readiness group: relay lag must not pull the task from LB.
     */
    @Bean
    HealthIndicator eventRelayHealthIndicator(
            EventDeliveryRepository deliveries,
            EventOutboxRelay relay) {
        return () -> {
            if (!relay.isEnabled()) {
                return Health.up()
                        .withDetail("enabled", false)
                        .build();
            }
            try {
                var byStatus = deliveries.countByStatus();
                return Health.up()
                        .withDetail("enabled", true)
                        .withDetail("pending", byStatus.getOrDefault(
                                RelayConstants.PENDING, 0L))
                        .withDetail("failed", byStatus.getOrDefault(
                                RelayConstants.FAILED, 0L))
                        .withDetail("pausedTenants",
                                deliveries.pausedTenantCount())
                        .withDetail("oldestPendingAgeSeconds",
                                deliveries.oldestPendingAgeSeconds())
                        .build();
            } catch (RuntimeException e) {
                return Health.down(e)
                        .withDetail("enabled", true)
                        .build();
            }
        };
    }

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
