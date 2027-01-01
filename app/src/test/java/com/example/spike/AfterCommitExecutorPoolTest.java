package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.util.concurrent.ThreadPoolExecutor;

import com.example.spike.notification.application.NotificationTriggerService;
import com.example.spike.search.application.SearchIndexingService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Pool-deadlock regression (ADR-0004 + L74): after-commit
 * submission must never run inline on the request thread still
 * holding the committed caller connection. The queue is bounded
 * (BoundedExecutors.AFTER_COMMIT_CAPACITY) with drop+count
 * overflow, never CallerRuns.
 */
@SpringBootTest
class AfterCommitExecutorPoolTest {

    @Autowired
    private NotificationTriggerService notification;

    @Autowired
    private SearchIndexingService search;

    @Test
    void afterCommitExecutorsNeverRunInline() throws Exception {
        assertNeverInline(notification);
        assertNeverInline(search);
    }

    private void assertNeverInline(Object service) throws Exception {
        Field field = service.getClass()
                .getDeclaredField("afterCommitExecutor");
        field.setAccessible(true);
        ThreadPoolExecutor executor =
                (ThreadPoolExecutor) field.get(service);
        assertThat(executor.getQueue().remainingCapacity()
                        + executor.getQueue().size())
                .as("%s after-commit queue capacity (L74)",
                        service.getClass().getSimpleName())
                .isEqualTo(com.example.spike.kernel.concurrent
                        .BoundedExecutors.AFTER_COMMIT_CAPACITY);
        assertThat(executor.getRejectedExecutionHandler())
                .isNotInstanceOf(
                        ThreadPoolExecutor.CallerRunsPolicy.class);
    }
}
