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
 * Pool-deadlock regression (ADR-0004): after-commit submission
 * must never run inline on the request thread still holding the
 * committed caller connection. A bounded queue with CallerRuns
 * does exactly that once sustained concurrency fills it, so the
 * notification/search after-commit executors must keep an
 * unbounded queue and a non-CallerRuns rejection policy.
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
        assertThat(executor.getQueue().remainingCapacity())
                .as("%s after-commit queue must be unbounded",
                        service.getClass().getSimpleName())
                .isEqualTo(Integer.MAX_VALUE);
        assertThat(executor.getRejectedExecutionHandler())
                .isNotInstanceOf(
                        ThreadPoolExecutor.CallerRunsPolicy.class);
    }
}
