package com.example.spike.serviceregistry.execution;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

import org.springframework.stereotype.Component;

/**
 * Small in-module circuit breaker (Q4). Reference check
 * (2027-01-02): Resilience4j is Apache-2.0 and maintained, but its
 * configuration model is code/annotation-centric while ours is
 * tenant-authored definition JSON with a per-tenant breaker key,
 * idempotency-aware retry and an egress re-guard per attempt; the
 * adapter would be as large as this class, so no new dependency.
 * Revisit adopting it if bulkhead / rate-limit / sliding-window
 * metrics are ever needed.
 *
 * <p>Semantics: consecutive execution failures open the breaker at
 * the configured threshold; while open, calls fail fast without
 * touching the network; after {@code openDurationMs} a bounded
 * number of half-open probes run — a probe success closes the
 * breaker and resets the counter, a probe failure re-opens it.
 * State is keyed by tenant + service + operation, so one tenant's
 * failing backend never blocks another tenant.
 */
@Component
public class CircuitBreakerRegistry {

    public enum State {
        CLOSED, OPEN, HALF_OPEN
    }

    /** Outcome of asking the breaker for permission to call. */
    public enum Permit {
        NORMAL, PROBE, REJECTED
    }

    private static final class Breaker {
        private final AtomicInteger consecutiveFailures = new AtomicInteger();
        private final AtomicInteger probesInFlight = new AtomicInteger();
        private volatile State state = State.CLOSED;
        private volatile long openedAtMs;
    }

    private final ConcurrentHashMap<String, Breaker> breakers = new ConcurrentHashMap<>();
    private final LongSupplier clockMs;

    public CircuitBreakerRegistry() {
        this(System::currentTimeMillis);
    }

    CircuitBreakerRegistry(LongSupplier clockMs) {
        this.clockMs = clockMs;
    }

    public static String key(String tenantId, String serviceKey, String operationKey) {
        return tenantId + "|" + serviceKey + "|" + operationKey;
    }

    /**
     * Ask permission before an execution. {@code REJECTED} means
     * fail fast; {@code PROBE} is a half-open trial call whose
     * outcome decides close vs re-open.
     */
    public Permit acquire(String key, long openDurationMs, int halfOpenPermittedCalls) {
        Breaker breaker = breakers.computeIfAbsent(key, k -> new Breaker());
        synchronized (breaker) {
            if (breaker.state == State.OPEN) {
                if (clockMs.getAsLong() - breaker.openedAtMs < openDurationMs) {
                    return Permit.REJECTED;
                }
                breaker.state = State.HALF_OPEN;
                breaker.probesInFlight.set(0);
            }
            if (breaker.state == State.HALF_OPEN) {
                if (breaker.probesInFlight.get() >= Math.max(1, halfOpenPermittedCalls)) {
                    return Permit.REJECTED;
                }
                breaker.probesInFlight.incrementAndGet();
                return Permit.PROBE;
            }
            return Permit.NORMAL;
        }
    }

    public void onSuccess(String key, Permit permit) {
        Breaker breaker = breakers.get(key);
        if (breaker == null) {
            return;
        }
        synchronized (breaker) {
            breaker.consecutiveFailures.set(0);
            if (permit == Permit.PROBE) {
                breaker.probesInFlight.decrementAndGet();
                breaker.state = State.CLOSED;
            }
        }
    }

    public void onFailure(String key, Permit permit, int failureThreshold) {
        Breaker breaker = breakers.computeIfAbsent(key, k -> new Breaker());
        synchronized (breaker) {
            if (permit == Permit.PROBE) {
                breaker.probesInFlight.decrementAndGet();
                breaker.state = State.OPEN;
                breaker.openedAtMs = clockMs.getAsLong();
                breaker.consecutiveFailures.set(Math.max(1, failureThreshold));
                return;
            }
            int failures = breaker.consecutiveFailures.incrementAndGet();
            if (failures >= Math.max(1, failureThreshold)
                    && breaker.state == State.CLOSED) {
                breaker.state = State.OPEN;
                breaker.openedAtMs = clockMs.getAsLong();
            }
        }
    }

    /** Current state, for tests and diagnostics. Never leaks config. */
    public State stateOf(String key) {
        Breaker breaker = breakers.get(key);
        return breaker == null ? State.CLOSED : breaker.state;
    }
}
