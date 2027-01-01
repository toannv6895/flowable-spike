package com.example.spike.engineshared.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.spike.kernel.concurrent.BoundedExecutors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** Robert L74 seeded regression: bounded queues + rejection metric. */
class BoundedExecutorsRobertL74Test {

    @Test
    void afterCommitOverflowDropsCountsAndNeverRunsInline()
            throws Exception {
        String name = "test-after-commit-l74";
        ThreadPoolExecutor executor =
                BoundedExecutors.afterCommit(name, 1, 2);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        try {
            executor.execute(() -> {
                started.countDown();
                await(release);
            });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            executor.execute(() -> { });
            executor.execute(() -> { });
            AtomicBoolean ranInline = new AtomicBoolean();
            long before = BoundedExecutors.rejectedCount(name);
            // Queue full (2/2): must drop + count, not run here.
            executor.execute(() -> ranInline.set(true));
            assertFalse(ranInline.get());
            assertEquals(before + 1,
                    BoundedExecutors.rejectedCount(name));
            assertEquals(2, BoundedExecutors.queueDepth(name));
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void boundedPoolOverflowRejectsToCaller() throws Exception {
        ThreadPoolExecutor executor =
                BoundedExecutors.boundedPool("test-bounded-l74", 1, 1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        try {
            executor.execute(() -> {
                started.countDown();
                await(release);
            });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            executor.execute(() -> { });
            assertThrows(RejectedExecutionException.class,
                    () -> executor.execute(() -> { }));
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void singleRejectingOverflowSurfacesToCaller() throws Exception {
        ThreadPoolExecutor executor =
                BoundedExecutors.singleRejecting("test-single-l74", 1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        try {
            executor.execute(() -> {
                started.countDown();
                await(release);
            });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            executor.execute(() -> { });
            assertThrows(RejectedExecutionException.class,
                    () -> executor.execute(() -> { }));
            assertEquals(1, BoundedExecutors.queueDepth("test-single-l74"));
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }
}
