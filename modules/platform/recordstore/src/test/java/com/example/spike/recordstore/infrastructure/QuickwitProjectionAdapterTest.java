package com.example.spike.recordstore.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** Adapter chỉ mục ngoài qua transport giả lập (không cần máy thật). */
class QuickwitProjectionAdapterTest {

    static class FakeTransport implements ProjectionIndexTransport {
        final List<String> calls = new ArrayList<>();
        String lastBody;

        @Override
        public Response send(String method, String path, String body,
                             String contentType, int timeoutMs) {
            calls.add(method + " " + path);
            lastBody = body;
            if (path.contains("/search")) {
                return new Response(200, "{\"hits\":[{\"event_id\":"
                        + "\"change:1\",\"tenant_id\":\"tenant-a\","
                        + "\"type_key\":\"asset\",\"record_id\":\""
                        + "00000000-0000-0000-0000-000000000001\","
                        + "\"status\":\"active\",\"deleted\":false,"
                        + "\"row_version\":1,\"updated_at\":"
                        + "\"2026-12-24T00:00:00Z\",\"search_text\":"
                        + "\"may bom\",\"fields\":{\"name\":\"Máy bơm\"}}]}");
            }
            if (method.equals("GET")) {
                return new Response(404, "{}");
            }
            return new Response(200, "{\"num_ingested_docs\":1,"
                    + "\"num_rejected_docs\":0}");
        }
    }

    @Test
    void ingestAndSearchCarryTenantPredicateAndEventId() {
        ProjectionProperties properties = new ProjectionProperties();
        properties.setExternalEnabled(true);
        FakeTransport transport = new FakeTransport();
        QuickwitProjectionAdapter adapter =
                new QuickwitProjectionAdapter(properties, transport);
        adapter.ingest(List.of(Map.of(
                "event_id", "change:1", "tenant_id", "tenant-a",
                "type_key", "asset", "record_id", "r1",
                "status", "active", "deleted", false, "row_version", 1,
                "updated_at", "2026-12-24T00:00:00Z",
                "search_text", "may bom",
                "fields", Map.of("name", "Máy bơm"))));
        assertTrue(transport.lastBody.contains("change:1"));
        assertFalse(transport.lastBody.contains("salary"));

        List<Map<String, Object>> hits = adapter.search("tenant-a",
                List.of("asset"), "may bom", null, false, 10);
        assertEquals(1, hits.size());
        assertTrue(transport.lastBody.contains("tenant_id:tenant\\\\-a"));
        assertTrue(transport.lastBody.contains("type_key:(asset)"));
        assertTrue(transport.lastBody.contains("deleted:false"));
    }
}
