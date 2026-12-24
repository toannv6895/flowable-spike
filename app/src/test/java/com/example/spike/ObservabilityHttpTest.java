package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;

/**
 * Real-HTTP observability contract: Prometheus scrape on the app
 * port (loopback here; token rule unit-tested separately), health
 * unchanged, no other actuator endpoint exposed, OTLP export off
 * by default, request correlation echoed, and MDC propagation
 * through the real {@code applicationTaskExecutor}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ObservabilityHttpTest {

    @org.springframework.boot.test.web.server.LocalServerPort
    private int port;

    @Autowired
    private Environment environment;

    @Autowired
    @Qualifier("applicationTaskExecutor")
    private Executor applicationTaskExecutor;

    private final HttpClient client = HttpClient.newHttpClient();

    private HttpResponse<String> get(String path, String... headers)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + path)).GET();
        for (int i = 0; i + 1 < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
        return client.send(builder.build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void prometheusScrapeServesJvmAndHttpMetrics() throws Exception {
        // One ordinary request first so http_server_requests exists.
        assertEquals(200, get("/actuator/health").statusCode());
        HttpResponse<String> scrape = get("/actuator/prometheus");
        assertEquals(200, scrape.statusCode());
        String body = scrape.body();
        assertTrue(body.contains("jvm_memory_used_bytes"),
                "jvm metrics missing from scrape");
        assertTrue(body.contains("http_server_requests_seconds"),
                "http metrics missing from scrape");
        assertTrue(body.contains("application=\"flowable-spike\""),
                "application tag missing from scrape");
    }

    @Test
    void healthAndInfoStayAndNothingElseIsExposed() throws Exception {
        assertEquals(200, get("/actuator/health").statusCode());
        assertEquals(200, get("/actuator/info").statusCode());
        assertEquals(404, get("/actuator/metrics").statusCode());
        assertEquals(404, get("/actuator/env").statusCode());
        assertEquals(404, get("/actuator/beans").statusCode());
        assertEquals(404, get("/actuator/loggers").statusCode());
    }

    @Test
    void otlpExportIsOffByDefault() {
        assertEquals("false", environment.getProperty(
                "management.tracing.export.otlp.enabled"));
        assertEquals("false", environment.getProperty(
                "management.otlp.metrics.export.enabled"));
        assertEquals("false", environment.getProperty(
                "management.logging.export.otlp.enabled"));
    }

    @Test
    void requestCorrelationIsEchoedAndSanitized() throws Exception {
        HttpResponse<String> ok = get("/actuator/health",
                "X-Request-Id", "req-obs-1");
        assertEquals("req-obs-1",
                ok.headers().firstValue("X-Request-Id").orElse(null));
        HttpResponse<String> bad = get("/actuator/health",
                "X-Request-Id", "bad id with spaces");
        String generated =
                bad.headers().firstValue("X-Request-Id").orElse("");
        assertFalse(generated.isBlank());
        assertFalse(generated.contains(" "));
    }

    @Test
    void applicationTaskExecutorPropagatesMdcAndReturnsClean()
            throws Exception {
        AtomicReference<Map<String, String>> seen =
                new AtomicReference<>();
        MDC.put(ObservabilityMdc.CORRELATION_ID, "req-async-1");
        MDC.put(ObservabilityMdc.TENANT_ID, "tenant-a");
        try {
            applicationTaskExecutor.execute(
                    () -> seen.set(ObservabilityMdc.snapshot()));
        } finally {
            MDC.clear();
        }
        long deadline = System.currentTimeMillis() + 10_000;
        while (seen.get() == null
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(25);
        }
        assertTrue(seen.get() != null, "async task did not run");
        assertEquals("req-async-1",
                seen.get().get(ObservabilityMdc.CORRELATION_ID));
        assertEquals("tenant-a",
                seen.get().get(ObservabilityMdc.TENANT_ID));
    }
}
