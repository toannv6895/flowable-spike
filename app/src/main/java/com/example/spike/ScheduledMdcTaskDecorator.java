package com.example.spike;

import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.core.task.TaskDecorator;

/**
 * MDC for {@code @Scheduled} work (SLA poller, audit relay,
 * housekeeping, identity sync, ...).
 *
 * <p>Scheduled jobs are system work spanning tenants: they must
 * never inherit a request's tenant/correlation, and one job's
 * context must not leak into the next job sharing the scheduler
 * thread (the default scheduling pool is a single thread). Each
 * run therefore starts from a cleared map with a fresh
 * correlation id and {@code job=scheduled}; entry points that
 * know more (for example the SLA timer poller) refine
 * {@code job}/{@code tenantId} for their own scope and restore
 * afterwards. The thread is cleared in {@code finally}.
 *
 * <p>The fresh id is generated inside the decorated runnable, not
 * at decoration time: a periodic task is decorated once at
 * registration but runs repeatedly, and each run is its own unit
 * of work.
 */
public class ScheduledMdcTaskDecorator implements TaskDecorator {

    @Override
    public Runnable decorate(Runnable runnable) {
        return () -> {
            MDC.clear();
            MDC.put(ObservabilityMdc.CORRELATION_ID,
                    UUID.randomUUID().toString());
            MDC.put(ObservabilityMdc.JOB, "scheduled");
            try {
                runnable.run();
            } finally {
                MDC.clear();
            }
        };
    }
}
