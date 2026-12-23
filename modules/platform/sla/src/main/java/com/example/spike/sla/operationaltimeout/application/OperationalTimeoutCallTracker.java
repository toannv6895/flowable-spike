package com.example.spike.sla.operationaltimeout.application;

import com.example.spike.sla.api.ServiceCallTracking;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;

import com.example.spike.sla.operationaltimeout.api.OperationalTimeoutViews;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * AG-1 producer wiring for operational timeouts: wraps one
 * synchronous machine/service call in register → heartbeat(start)
 * → complete/fail, so a hung call is detected by the timeout scan
 * (start-to-close / heartbeat deadline) and dead-lettered instead
 * of hanging invisibly. Wired at the Service Registry execution
 * contract ({@code ServiceExecutionService.execute}, the engine
 * service-task path); interactive preview/form lookups
 * ({@code executeRaw}) are deliberately not tracked.
 *
 * <p>There is no per-operation timeout configuration on service
 * definitions yet, so the deadlines are deployment defaults
 * ({@code sla.operational-timeout.service-call.*}); maxAttempts
 * defaults to 1 because a synchronous call cannot be retried by
 * the scan — a timeout dead-letters for an operator instead of
 * pretending a retry will re-execute the call. A heartbeat beyond
 * the start signal is impossible while the calling thread itself
 * is blocked in the call, which is exactly what the heartbeat
 * deadline detects.
 *
 * <p>Tracking is fail-open with a loud log: if registration itself
 * fails, the business call still runs (untracked) rather than a
 * monitoring outage breaking every service task; a failed
 * complete/fail leaves the row RUNNING for the scan to time out.
 */
@Component
public class OperationalTimeoutCallTracker
        implements ServiceCallTracking {

    private static final Logger LOG =
            LoggerFactory.getLogger(OperationalTimeoutCallTracker.class);
    private static final int MAX_JOB_KEY_LENGTH = 128;

    private final OperationalTimeoutService timeoutService;
    private final boolean enabled;
    private final long scheduleToStartSeconds;
    private final long startToCloseSeconds;
    private final long heartbeatTimeoutSeconds;
    private final int maxAttempts;
    private final long retryBackoffSeconds;

    public OperationalTimeoutCallTracker(
            OperationalTimeoutService timeoutService,
            @Value("${sla.operational-timeout.service-call.enabled:true}")
            boolean enabled,
            @Value("${sla.operational-timeout.service-call.schedule-to-start-seconds:60}")
            long scheduleToStartSeconds,
            @Value("${sla.operational-timeout.service-call.start-to-close-seconds:300}")
            long startToCloseSeconds,
            @Value("${sla.operational-timeout.service-call.heartbeat-timeout-seconds:60}")
            long heartbeatTimeoutSeconds,
            @Value("${sla.operational-timeout.service-call.max-attempts:1}")
            int maxAttempts,
            @Value("${sla.operational-timeout.service-call.retry-backoff-seconds:30}")
            long retryBackoffSeconds) {
        this.timeoutService = timeoutService;
        this.enabled = enabled;
        this.scheduleToStartSeconds = scheduleToStartSeconds;
        this.startToCloseSeconds = startToCloseSeconds;
        this.heartbeatTimeoutSeconds = heartbeatTimeoutSeconds;
        this.maxAttempts = maxAttempts;
        this.retryBackoffSeconds = retryBackoffSeconds;
    }

    /** Run {@code call} tracked; the call's result/exception is unchanged. */
    @Override
    public <T> T track(String tenantId, String actor, String serviceKey,
                       String operationKey, String scopeType, String scopeId,
                       Supplier<T> call) {
        if (!enabled) {
            return call.get();
        }
        String jobKey = jobKey(serviceKey, operationKey);
        String workerId = "service-call:" + UUID.randomUUID();
        Long timeoutId = start(tenantId, actor, serviceKey, operationKey,
                scopeType, scopeId, jobKey, workerId);
        try {
            T result = call.get();
            finish(tenantId, actor, timeoutId, workerId, null);
            return result;
        } catch (RuntimeException e) {
            finish(tenantId, actor, timeoutId, workerId, e);
            throw e;
        }
    }

    private Long start(String tenantId, String actor, String serviceKey,
                       String operationKey, String scopeType, String scopeId,
                       String jobKey, String workerId) {
        try {
            var registered = timeoutService.register(tenantId, actor,
                    new OperationalTimeoutViews.RegisterRequest(jobKey,
                            serviceKey, operationKey, scopeType, scopeId,
                            scheduleToStartSeconds, startToCloseSeconds,
                            heartbeatTimeoutSeconds, maxAttempts,
                            retryBackoffSeconds),
                    Instant.now());
            timeoutService.heartbeat(tenantId, actor, registered.id(),
                    new OperationalTimeoutViews.HeartbeatRequest(workerId, null),
                    Instant.now());
            return registered.id();
        } catch (RuntimeException e) {
            LOG.warn("Operational timeout registration failed for {}/{} "
                    + "jobKey={} (call runs untracked): {}",
                    serviceKey, operationKey, jobKey, e.getMessage());
            return null;
        }
    }

    private void finish(String tenantId, String actor, Long timeoutId,
                        String workerId, RuntimeException failure) {
        if (timeoutId == null) {
            return;
        }
        try {
            if (failure == null) {
                timeoutService.complete(tenantId, actor, timeoutId,
                        new OperationalTimeoutViews.CompleteRequest(workerId,
                                null),
                        Instant.now());
            } else {
                timeoutService.fail(tenantId, actor, timeoutId,
                        new OperationalTimeoutViews.FailRequest(workerId, false,
                                failure.getClass().getSimpleName() + ": "
                                        + failure.getMessage(), null),
                        Instant.now());
            }
        } catch (RuntimeException e) {
            LOG.warn("Operational timeout {} failed for id={} "
                    + "(scan will time the row out): {}",
                    failure == null ? "complete" : "fail", timeoutId,
                    e.getMessage());
        }
    }

    private static String jobKey(String serviceKey, String operationKey) {
        String key = sanitize(serviceKey) + ":" + sanitize(operationKey)
                + ":" + UUID.randomUUID();
        return key.length() <= MAX_JOB_KEY_LENGTH ? key
                : key.substring(key.length() - MAX_JOB_KEY_LENGTH);
    }

    private static String sanitize(String value) {
        return value == null ? "unknown"
                : value.replaceAll("[^A-Za-z0-9._:/-]", "-");
    }
}
