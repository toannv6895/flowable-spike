package com.example.spike.kernel.concurrent;

import java.time.Duration;
import java.util.Random;

/**
 * Exponential backoff with full jitter (Robert L76).
 *
 * <p>Fixed-interval retries synchronise every failing caller into a
 * retry hammer against a recovering dependency. This policy doubles
 * the ceiling per attempt, caps it, and picks the actual delay
 * uniformly in {@code [0, ceiling]} (full jitter, AWS Architecture
 * Blog pattern) so concurrent retryers spread out. Adopt-vs-build:
 * resilience4j Retry (Apache-2.0, maintained) was evaluated; the
 * platform needs only this delay computation inside existing
 * outbox/queue workers, not a decorator framework, and a new
 * dependency would need supply-chain pinning first. This class is
 * the seam to swap if circuit-breaker composition is ever needed.
 */
public final class BackoffPolicy {

    private final Duration base;
    private final Duration cap;
    private final Random random;

    public BackoffPolicy(Duration base, Duration cap) {
        this(base, cap, new Random());
    }

    public BackoffPolicy(Duration base, Duration cap, Random random) {
        if (base.isNegative() || base.isZero() || cap.compareTo(base) < 0) {
            throw new IllegalArgumentException(
                    "backoff base must be positive and <= cap");
        }
        this.base = base;
        this.cap = cap;
        this.random = random;
    }

    /** Ceiling for {@code attempt} (1-based): base, 2*base, ... cap. */
    public Duration ceiling(int attempt) {
        int shift = Math.min(Math.max(attempt - 1, 0), 30);
        long millis = base.toMillis() << shift;
        if (millis < 0 || millis > cap.toMillis()) {
            return cap;
        }
        return Duration.ofMillis(millis);
    }

    /** Full-jitter delay in {@code [0, ceiling(attempt)]}. */
    public Duration delay(int attempt) {
        long ceilingMs = ceiling(attempt).toMillis();
        if (ceilingMs <= 0) {
            return Duration.ZERO;
        }
        return Duration.ofMillis(
                (long) (random.nextDouble() * (ceilingMs + 1)));
    }
}
