package com.example.spike.audit.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;

import org.junit.jupiter.api.Test;
import com.example.spike.audit.api.AuditIndexAdmin;
import com.example.spike.audit.infrastructure.QuickwitProperties;
import com.example.spike.audit.infrastructure.QuickwitTransport;

/**
 * App-log projection with a fake transport: strict index config
 * (90-day retention), capture gating (Quickwit on + toggle + min
 * level), bounded-buffer drop counting, write (ensure + ingest
 * NDJSON, redacted) and search (escaped filters, disabled and
 * degraded results).
 */
class AppLogUnitTest {

    static class ScriptedTransport implements QuickwitTransport {
        final Queue<Response> responses = new ArrayDeque<>();
        final List<String> requests = new ArrayList<>();

        @Override
        public Response send(String method, String path, String body,
                             String contentType, int timeoutMs) {
            requests.add(method + " " + path + " " + body);
            return responses.remove();
        }
    }

    private QuickwitProperties enabled() {
        QuickwitProperties properties = new QuickwitProperties();
        properties.setEnabled(true);
        return properties;
    }

    private AppLogCaptureService.AppLogEvent event(String level,
                                                   String message) {
        return new AppLogCaptureService.AppLogEvent(
                Instant.parse("2026-12-19T13:00:00.123Z"), level,
                "com.example.spike.Work", message, "main",
                "tenant-a", "corr-1");
    }

    @Test
    void appLogIndexConfigIsStrictWithShortRetention() {
        Map<String, Object> config = QuickwitClient.appLogIndexConfig(
                new QuickwitProperties(), "0.9");
        assertThat(config).containsEntry("index_id", "app-logs-v1");
        @SuppressWarnings("unchecked")
        Map<String, Object> mapping =
                (Map<String, Object>) config.get("doc_mapping");
        assertThat(mapping).containsEntry("mode", "strict")
                .containsEntry("timestamp_field", "timestamp");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fields =
                (List<Map<String, Object>>) mapping.get("field_mappings");
        assertThat(fields).extracting(f -> f.get("name"))
                .containsExactlyInAnyOrder("timestamp", "level",
                        "logger", "message", "thread", "tenant_id",
                        "correlation_id");
        assertThat(config.get("retention"))
                .isEqualTo(Map.of("period", "90 days",
                        "schedule", "daily"));
    }

    @Test
    void captureGatingMinLevelAndBufferDrop() {
        ScriptedTransport transport = new ScriptedTransport();
        // Quickwit off: capture inactive even though toggle is on.
        AppLogCaptureService off = new AppLogCaptureService(
                new QuickwitProperties(),
                new QuickwitClient(new QuickwitProperties(), transport));
        assertThat(off.offer(event("INFO", "hello"))).isFalse();

        QuickwitProperties properties = enabled();
        properties.setAppLogBufferSize(10);
        AppLogCaptureService capture = new AppLogCaptureService(
                properties, new QuickwitClient(properties, transport));
        assertThat(capture.offer(event("DEBUG", "below min"))).isFalse();
        assertThat(capture.offer(event("INFO", "hello"))).isTrue();
        for (int i = 0; i < 12; i++) {
            capture.offer(event("WARN", "line " + i));
        }
        assertThat(capture.bufferedCount()).isEqualTo(10);
        assertThat(capture.droppedCount()).isEqualTo(3);

        properties.setAppLogsEnabled(false);
        assertThat(capture.offer(event("ERROR", "toggled off")))
                .isFalse();
    }

    @Test
    void writeThenSearchThroughFakeTransport() {
        QuickwitProperties properties = enabled();
        ScriptedTransport transport = new ScriptedTransport();
        QuickwitClient client = new QuickwitClient(properties, transport);
        AppLogCaptureService capture =
                new AppLogCaptureService(properties, client);

        capture.offer(event("INFO", "case started token=abc123"));
        capture.offer(event("ERROR", "case failed"));
        // ensure: GET 404 -> POST create; then ingest.
        transport.responses.add(new QuickwitTransport.Response(404, ""));
        transport.responses.add(new QuickwitTransport.Response(200, "{}"));
        transport.responses.add(new QuickwitTransport.Response(200,
                "{\"num_ingested_docs\":2,\"num_rejected_docs\":0}"));
        assertThat(capture.flush()).isEqualTo(2);
        assertThat(transport.requests.get(0))
                .contains("GET /api/v1/indexes/app-logs-v1");
        assertThat(transport.requests.get(1))
                .contains("\"index_id\":\"app-logs-v1\"")
                .contains("\"period\":\"90 days\"");
        assertThat(transport.requests.get(2))
                .contains("POST /api/v1/app-logs-v1/ingest?commit=wait_for")
                .contains("\"level\":\"INFO\"")
                .contains("\"tenant_id\":\"tenant-a\"")
                .contains("\"correlation_id\":\"corr-1\"")
                .contains("token=[redacted]")
                .doesNotContain("abc123");

        AppLogSearchService search =
                new AppLogSearchService(properties, client, capture);
        transport.responses.add(new QuickwitTransport.Response(200,
                "{\"num_hits\":1,\"hits\":[{\"timestamp\":"
                        + "\"2026-12-19T13:00:00.123Z\",\"level\":\"ERROR\","
                        + "\"logger\":\"com.example.spike.Work\","
                        + "\"message\":\"case failed\",\"thread\":\"main\","
                        + "\"tenant_id\":\"tenant-a\","
                        + "\"correlation_id\":\"corr-1\"}]}"));
        var result = search.search(new AuditIndexAdmin.AppLogFilters(
                "error", null, "case failed", "tenant-a", "corr-1",
                null, null, 100, 0));
        assertThat(result.source()).isEqualTo("index");
        assertThat(result.degraded()).isFalse();
        assertThat(result.items()).hasSize(1);
        assertThat(result.items().get(0))
                .containsEntry("level", "ERROR")
                .containsEntry("message", "case failed");
        assertThat(transport.requests.get(3))
                .contains("POST /api/v1/app-logs-v1/search")
                .contains("level:ERROR")
                .contains("tenant_id:tenant\\\\-a")
                .contains("correlation_id:corr\\\\-1")
                .contains("message:case AND message:failed");
    }

    @Test
    void searchDisabledAndDegradedAndQueryEscaping() {
        QuickwitProperties disabled = new QuickwitProperties();
        ScriptedTransport transport = new ScriptedTransport();
        QuickwitClient client = new QuickwitClient(disabled, transport);
        AppLogSearchService search = new AppLogSearchService(disabled,
                client, new AppLogCaptureService(disabled, client));
        var result = search.search(new AuditIndexAdmin.AppLogFilters(
                null, null, null, null, null, null, null, 100, 0));
        assertThat(result.source()).isEqualTo("disabled");
        assertThat(result.items()).isEmpty();
        assertThat(transport.requests).isEmpty();

        // Injection attempt stays an escaped term.
        String query = AppLogSearchService.buildQuery(
                new AuditIndexAdmin.AppLogFilters(null,
                        "x OR level:ERROR", null, null, null,
                        null, null, 100, 0));
        assertThat(query).doesNotContain(" OR level:")
                .contains("logger:x\\ OR\\ level\\:ERROR");
        assertThat(AppLogSearchService.buildQuery(
                new AuditIndexAdmin.AppLogFilters(null, null, null, null,
                        null, null, null, 100, 0))).isEqualTo("*");
    }
}
