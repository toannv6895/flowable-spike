package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * MDC contract: request scope, async propagation, scheduled
 * isolation and the Prometheus scrape guard. The leak cases run
 * two units of work on one pooled thread and assert the second
 * observes none of the first one's context.
 */
class ObservabilityMdcTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void sanitizeRejectsLogForgingAndOversizedValues() {
        assertEquals("req-1.2:abc", ObservabilityMdc.sanitize(" req-1.2:abc "));
        assertNull(ObservabilityMdc.sanitize("a b"));
        assertNull(ObservabilityMdc.sanitize("a\nb"));
        assertNull(ObservabilityMdc.sanitize("a/b"));
        assertNull(ObservabilityMdc.sanitize(""));
        assertNull(ObservabilityMdc.sanitize(null));
        assertNull(ObservabilityMdc.sanitize("x".repeat(129)));
    }

    @Test
    void requestFilterSetsAndRestoresMdc() throws Exception {
        MDC.put(ObservabilityMdc.TENANT_ID, "outer");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Request-Id", "req-42");
        request.addHeader("X-Tenant", "tenant-a");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Map<String, String>> inside =
                new AtomicReference<>();
        FilterChain chain = (req, res) ->
                inside.set(ObservabilityMdc.snapshot());

        new RequestMdcFilter().doFilter(request, response, chain);

        assertEquals("req-42",
                inside.get().get(ObservabilityMdc.CORRELATION_ID));
        assertEquals("tenant-a",
                inside.get().get(ObservabilityMdc.TENANT_ID));
        assertEquals("req-42", response.getHeader("X-Request-Id"));
        // Previous map restored, correlation does not leak out.
        assertEquals("outer", MDC.get(ObservabilityMdc.TENANT_ID));
        assertNull(MDC.get(ObservabilityMdc.CORRELATION_ID));
    }

    @Test
    void requestFilterGeneratesCorrelationAndDropsUnsafeTenant()
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Request-Id", "bad id\nforged");
        request.addHeader("X-Tenant", "bad tenant");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Map<String, String>> inside =
                new AtomicReference<>();

        new RequestMdcFilter().doFilter(request, response,
                (req, res) -> inside.set(ObservabilityMdc.snapshot()));

        String generated =
                inside.get().get(ObservabilityMdc.CORRELATION_ID);
        assertTrue(generated != null && generated.length() == 36,
                "expected generated UUID, got " + generated);
        assertEquals(generated, response.getHeader("X-Request-Id"));
        assertNull(inside.get().get(ObservabilityMdc.TENANT_ID));
        assertTrue(ObservabilityMdc.snapshot().isEmpty());
    }

    @Test
    void asyncDecoratorPropagatesAndNextTaskSeesNoLeak()
            throws Exception {
        MdcPropagatingTaskDecorator decorator =
                new MdcPropagatingTaskDecorator();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            MDC.put(ObservabilityMdc.CORRELATION_ID, "req-1");
            MDC.put(ObservabilityMdc.TENANT_ID, "tenant-a");
            AtomicReference<Map<String, String>> seenFirst =
                    new AtomicReference<>();
            pool.submit(decorator.decorate(() -> {
                seenFirst.set(ObservabilityMdc.snapshot());
                MDC.put(ObservabilityMdc.TENANT_ID, "tenant-b");
            })).get();
            assertEquals("req-1",
                    seenFirst.get().get(ObservabilityMdc.CORRELATION_ID));
            assertEquals("tenant-a",
                    seenFirst.get().get(ObservabilityMdc.TENANT_ID));

            MDC.clear();
            AtomicReference<Map<String, String>> seenSecond =
                    new AtomicReference<>();
            pool.submit(decorator.decorate(
                    () -> seenSecond.set(ObservabilityMdc.snapshot())))
                    .get();
            assertTrue(seenSecond.get().isEmpty(),
                    "second task leaked MDC: " + seenSecond.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void asyncDecoratorClearsWorkerOnException() throws Exception {
        MdcPropagatingTaskDecorator decorator =
                new MdcPropagatingTaskDecorator();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            MDC.put(ObservabilityMdc.TENANT_ID, "tenant-a");
            Future<?> failing = pool.submit(decorator.decorate(() -> {
                throw new IllegalStateException("boom");
            }));
            assertThrows(Exception.class, failing::get);
            MDC.clear();
            AtomicReference<Map<String, String>> seen =
                    new AtomicReference<>();
            pool.submit(decorator.decorate(
                    () -> seen.set(ObservabilityMdc.snapshot()))).get();
            assertTrue(seen.get().isEmpty(),
                    "exception path leaked MDC: " + seen.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void scheduledDecoratorStripsStaleContextAndFreshensEachRun()
            throws Exception {
        ScheduledMdcTaskDecorator decorator =
                new ScheduledMdcTaskDecorator();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            // Simulate a scheduler thread carrying stale request
            // context from earlier work.
            pool.submit(() -> {
                MDC.put(ObservabilityMdc.TENANT_ID, "stale-tenant");
                MDC.put(ObservabilityMdc.CORRELATION_ID, "stale-req");
            }).get();

            AtomicReference<Map<String, String>> run1 =
                    new AtomicReference<>();
            AtomicReference<Map<String, String>> run2 =
                    new AtomicReference<>();
            Runnable job = decorator.decorate(
                    () -> run1.set(ObservabilityMdc.snapshot()));
            pool.submit(job).get();
            pool.submit(decorator.decorate(
                    () -> run2.set(ObservabilityMdc.snapshot()))).get();

            assertEquals("scheduled",
                    run1.get().get(ObservabilityMdc.JOB));
            assertNull(run1.get().get(ObservabilityMdc.TENANT_ID));
            assertNotEquals("stale-req",
                    run1.get().get(ObservabilityMdc.CORRELATION_ID));
            assertNotEquals(
                    run1.get().get(ObservabilityMdc.CORRELATION_ID),
                    run2.get().get(ObservabilityMdc.CORRELATION_ID));

            AtomicReference<Map<String, String>> after =
                    new AtomicReference<>();
            pool.submit(() -> after.set(ObservabilityMdc.snapshot()))
                    .get();
            assertTrue(after.get().isEmpty(),
                    "scheduled run leaked MDC: " + after.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void prometheusGuardLoopbackOnlyWithoutToken() throws Exception {
        PrometheusAccessFilter filter = new PrometheusAccessFilter("");
        assertEquals(200, scrape(filter, "127.0.0.1", null));
        assertEquals(200, scrape(filter, "::1", null));
        // Private VPC peer (e.g. ALB) is not trusted without token.
        assertEquals(404, scrape(filter, "10.0.1.23", null));
        assertEquals(404, scrape(filter, "203.0.113.9", null));
    }

    @Test
    void prometheusGuardTokenRequiredForEveryoneWhenSet()
            throws Exception {
        PrometheusAccessFilter filter =
                new PrometheusAccessFilter("s3cret-token");
        assertEquals(404, scrape(filter, "127.0.0.1", null));
        assertEquals(404, scrape(filter, "10.0.1.23", "Bearer wrong"));
        assertEquals(200,
                scrape(filter, "10.0.1.23", "Bearer s3cret-token"));
        assertEquals(200,
                scrape(filter, "127.0.0.1", "Bearer s3cret-token"));
    }

    @Test
    void prometheusGuardIgnoresOtherPaths() throws Exception {
        PrometheusAccessFilter filter =
                new PrometheusAccessFilter("s3cret-token");
        MockHttpServletRequest request = new MockHttpServletRequest(
                "GET", "/actuator/health");
        request.setRemoteAddr("203.0.113.9");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Boolean> chained = new AtomicReference<>(false);
        filter.doFilter(request, response,
                (req, res) -> chained.set(true));
        assertTrue(chained.get());
        assertEquals(200, response.getStatus());
    }

    private int scrape(PrometheusAccessFilter filter, String remoteAddr,
                       String authorization) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(
                "GET", "/actuator/prometheus");
        request.setRemoteAddr(remoteAddr);
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> {
        });
        return response.getStatus();
    }
}
