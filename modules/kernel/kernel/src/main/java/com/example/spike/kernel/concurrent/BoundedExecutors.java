package com.example.spike.kernel.concurrent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bounded executors with a rejection metric (Robert L74).
 *
 * <p>After-commit side effects (SLA clock closure, notification
 * trigger, search refresh) must never run inline in the caller's
 * afterCommit: the action opens a REQUIRES_NEW transaction and
 * inline execution self-deadlocks the connection pool (ADR-0004).
 * The previous shape was an unbounded queue, which trades that
 * deadlock for unbounded heap growth when the drain stalls.
 * {@link #afterCommit} keeps the never-inline invariant with a
 * large bounded queue: on overflow the task is dropped, counted
 * in {@link #rejectedCount(String)} and logged at WARN; recovery
 * is the existing sweeper/rebuild/poll path of each subsystem,
 * never the submitting thread.
 */
public final class BoundedExecutors {

    /** Default after-commit queue capacity per executor. */
    public static final int AFTER_COMMIT_CAPACITY = 10_000;

    private static final System.Logger LOG =
            System.getLogger(BoundedExecutors.class.getName());
    private static final Map<String, AtomicLong> REJECTED =
            new ConcurrentHashMap<>();
    private static final Map<String, ThreadPoolExecutor> REGISTRY =
            new ConcurrentHashMap<>();

    private BoundedExecutors() {
    }

    /** Bounded pool whose overflow is dropped + counted, never inline. */
    public static ThreadPoolExecutor afterCommit(String name, int threads) {
        return afterCommit(name, threads, AFTER_COMMIT_CAPACITY);
    }

    public static ThreadPoolExecutor afterCommit(
            String name, int threads, int capacity) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                threads, threads, 60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(capacity),
                runnable -> daemon(name, runnable),
                (task, pool) -> {
                    long count = REJECTED
                            .computeIfAbsent(name, k -> new AtomicLong())
                            .incrementAndGet();
                    LOG.log(System.Logger.Level.WARNING,
                            "bounded executor {0} saturated "
                                    + "(queue={1}, rejected={2}); "
                                    + "task dropped, recovery via "
                                    + "sweeper/rebuild",
                            name, pool.getQueue().size(), count);
                });
        REGISTRY.put(name, executor);
        return executor;
    }

    /**
     * Bounded pool whose overflow rejects to the caller
     * ({@link RejectedExecutionException}); for request-scoped work
     * where saturation must surface as an error, not a silent drop.
     */
    public static ThreadPoolExecutor boundedPool(
            String name, int threads, int capacity) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                threads, threads, 60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(capacity),
                runnable -> daemon(name, runnable),
                new ThreadPoolExecutor.AbortPolicy());
        REGISTRY.put(name, executor);
        return executor;
    }

    /**
     * Single worker with a bounded queue (Robert L74 residual:
     * the JDK single-thread factory hides an unbounded
     * queue). Overflow drops + counts, never inline; for poll/drain
     * triggers whose next scheduled pass recovers the work.
     */
    public static ThreadPoolExecutor single(String name, int capacity) {
        return afterCommit(name, 1, capacity);
    }

    /**
     * Single worker, bounded queue, overflow rejects to the caller;
     * for submitted runs that must not vanish silently.
     */
    public static ThreadPoolExecutor singleRejecting(String name, int capacity) {
        return boundedPool(name, 1, capacity);
    }

    /** Overflow drops counted for {@code name} (metric surface). */
    public static long rejectedCount(String name) {
        AtomicLong count = REJECTED.get(name);
        return count == null ? 0 : count.get();
    }

    /** Current queue depth for {@code name}, -1 when unknown. */
    public static int queueDepth(String name) {
        ThreadPoolExecutor executor = REGISTRY.get(name);
        return executor == null ? -1 : executor.getQueue().size();
    }

    private static Thread daemon(String name, Runnable runnable) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
    }
}
