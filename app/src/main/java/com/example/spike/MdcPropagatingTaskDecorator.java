package com.example.spike;

import java.util.Map;

import org.slf4j.MDC;
import org.springframework.core.task.TaskDecorator;

/**
 * Propagates the submitting thread's MDC snapshot into async work
 * ({@code @Async} / {@code applicationTaskExecutor}) so logs from
 * the worker carry the request's correlation/tenant/trace keys.
 *
 * <p>Pool-boundary rule: the worker thread is cleared in
 * {@code finally} even when the task throws or puts its own values
 * into MDC, so the next task on the same pooled thread starts
 * clean and can never observe a previous request's context.
 */
public class MdcPropagatingTaskDecorator implements TaskDecorator {

    @Override
    public Runnable decorate(Runnable runnable) {
        Map<String, String> captured = ObservabilityMdc.snapshot();
        return () -> {
            ObservabilityMdc.restore(captured);
            try {
                runnable.run();
            } finally {
                MDC.clear();
            }
        };
    }
}
