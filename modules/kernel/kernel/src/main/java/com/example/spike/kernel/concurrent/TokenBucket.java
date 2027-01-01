package com.example.spike.kernel.concurrent;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Per-key token bucket for rate limiting with fairness (Robert L75):
 * each tenant gets its own bucket, so one abusive tenant exhausts
 * only itself and never starves the others. Refill is continuous
 * (greedy), burst is the bucket capacity.
 *
 * <p>Adopt-vs-build: bucket4j (Apache-2.0, maintained, token bucket
 * with distributed backends) was evaluated. The current need is a
 * single-JVM fairness bound in front of a pilot deployment; adding
 * the dependency before the supply-chain pinning work lands costs
 * more than this ~80-line primitive. The key/tryAcquire shape is
 * deliberately bucket4j-like so swapping in bucket4j (e.g. for a
 * clustered limit) is a local change. Single-JVM limit: with N
 * tasks the effective tenant limit is N times the configured one;
 * documented in docs/reliability-capacity-runbook.md.
 *
 * <p>Memory bound: at most {@code maxKeys} buckets are kept; when
 * full, idle full buckets are evicted first, and a brand-new key is
 * admitted only after an eviction (otherwise it shares the
 * overflow decision: rejected with retry-after, fail-closed for
 * heap, never unbounded growth).
 */
public final class TokenBucket {

    /** Outcome of one acquire attempt. */
    public record Decision(boolean allowed, Duration retryAfter) {
    }

    private static final class Bucket {
        private double tokens;
        private long lastRefillNanos;

        Bucket(double tokens, long nowNanos) {
            this.tokens = tokens;
            this.lastRefillNanos = nowNanos;
        }
    }

    private final double capacity;
    private final double refillPerSecond;
    private final int maxKeys;
    private final LongSupplier nanoClock;
    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

    public TokenBucket(double capacity, double refillPerSecond,
                       int maxKeys) {
        this(capacity, refillPerSecond, maxKeys, System::nanoTime);
    }

    public TokenBucket(double capacity, double refillPerSecond,
                       int maxKeys, LongSupplier nanoClock) {
        if (capacity < 1 || refillPerSecond <= 0 || maxKeys < 1) {
            throw new IllegalArgumentException(
                    "capacity>=1, refill>0, maxKeys>=1 required");
        }
        this.capacity = capacity;
        this.refillPerSecond = refillPerSecond;
        this.maxKeys = maxKeys;
        this.nanoClock = nanoClock;
    }

    /** Try to take one token for {@code key}. */
    public Decision tryAcquire(String key) {
        long now = nanoClock.getAsLong();
        Bucket bucket = buckets.get(key);
        if (bucket == null) {
            if (buckets.size() >= maxKeys && !evictIdle(now)) {
                return new Decision(false, Duration.ofSeconds(1));
            }
            bucket = buckets.computeIfAbsent(key,
                    k -> new Bucket(capacity, now));
        }
        synchronized (bucket) {
            double elapsedSeconds =
                    (now - bucket.lastRefillNanos) / 1_000_000_000.0;
            if (elapsedSeconds > 0) {
                bucket.tokens = Math.min(capacity,
                        bucket.tokens + elapsedSeconds * refillPerSecond);
                bucket.lastRefillNanos = now;
            }
            if (bucket.tokens >= 1.0) {
                bucket.tokens -= 1.0;
                return new Decision(true, Duration.ZERO);
            }
            double deficit = 1.0 - bucket.tokens;
            long retryMs = (long) Math.ceil(
                    deficit / refillPerSecond * 1000.0);
            return new Decision(false,
                    Duration.ofMillis(Math.max(1, retryMs)));
        }
    }

    /** Evict buckets that have refilled to full (idle keys). */
    private boolean evictIdle(long now) {
        boolean evicted = false;
        for (Map.Entry<String, Bucket> entry : buckets.entrySet()) {
            Bucket bucket = entry.getValue();
            synchronized (bucket) {
                double elapsedSeconds =
                        (now - bucket.lastRefillNanos) / 1_000_000_000.0;
                double refilled = Math.min(capacity, bucket.tokens
                        + elapsedSeconds * refillPerSecond);
                if (refilled >= capacity) {
                    if (buckets.remove(entry.getKey(), bucket)) {
                        evicted = true;
                    }
                }
            }
        }
        return evicted;
    }

    /** Number of live buckets (metric/test surface). */
    public int keyCount() {
        return buckets.size();
    }
}
