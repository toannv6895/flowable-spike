package com.example.spike.audit.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import com.example.spike.audit.infrastructure.QuickwitConstants;
import com.example.spike.audit.infrastructure.QuickwitProperties;
import com.example.spike.audit.infrastructure.QuickwitTransport;

/**
 * Thin Quickwit 0.9 REST client for the audit index. All failures
 * surface as {@link QuickwitException} so callers can fall back to
 * PostgreSQL (search) or back off (relay) without parsing HTTP.
 */
@Component
public class QuickwitClient {

    private static final Logger LOG =
            LoggerFactory.getLogger(QuickwitClient.class);
    private static final String JSON = "application/json";
    private static final String NDJSON = "application/x-ndjson";

    public static class QuickwitException extends RuntimeException {
        public QuickwitException(String message) {
            super(message);
        }

        public QuickwitException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** How long a transport failure short-circuits further calls. */
    static final long CIRCUIT_OPEN_MS = 5_000;

    private final QuickwitProperties properties;
    private final QuickwitTransport transport;
    private final ObjectMapper mapper = new ObjectMapper();
    private volatile long unreachableUntilMs;

    public QuickwitClient(QuickwitProperties properties,
                          QuickwitTransport transport) {
        this.properties = properties;
        this.transport = transport;
    }

    /**
     * Idempotent index creation: GET the index, create it on 404.
     * An existing index is left as-is (mapping drift is an operator
     * decision: bump the index name and rebuild). If create rejects
     * config version 0.9, retry once with 0.7 (older Quickwit).
     */
    public void ensureIndex() {
        ensureIndex(properties.getIndex(),
                version -> indexConfig(properties, version));
    }

    /** Idempotent ensure for a second index (app-logs). */
    public void ensureAppLogIndex() {
        ensureIndex(properties.getAppLogIndex(),
                version -> appLogIndexConfig(properties, version));
    }

    private void ensureIndex(String index,
            java.util.function.Function<String, Map<String, Object>>
                    config) {
        QuickwitTransport.Response existing = send("GET",
                QuickwitConstants.indexPath(index), null, null,
                properties.getSearchTimeoutMs());
        if (existing.is2xx()) {
            return;
        }
        if (existing.status() != 404) {
            throw new QuickwitException("Quickwit index lookup failed: HTTP "
                    + existing.status());
        }
        QuickwitTransport.Response created = send("POST",
                QuickwitConstants.PATH_INDEXES,
                mapper.writeValueAsString(config.apply(
                        QuickwitConstants.CONFIG_VERSION)),
                JSON, properties.getIngestTimeoutMs());
        if (created.is2xx()) {
            LOG.info("Created Quickwit index {}", index);
            return;
        }
        LOG.warn("Quickwit index create with config version {} failed"
                        + " (HTTP {}), retrying with {}",
                QuickwitConstants.CONFIG_VERSION, created.status(),
                QuickwitConstants.CONFIG_VERSION_FALLBACK);
        QuickwitTransport.Response fallback = send("POST",
                QuickwitConstants.PATH_INDEXES,
                mapper.writeValueAsString(config.apply(
                        QuickwitConstants.CONFIG_VERSION_FALLBACK)),
                JSON, properties.getIngestTimeoutMs());
        if (!fallback.is2xx()) {
            throw new QuickwitException("Quickwit index create failed: HTTP "
                    + fallback.status() + " " + truncate(fallback.body()));
        }
        LOG.info("Created Quickwit index {} (config version {})",
                index, QuickwitConstants.CONFIG_VERSION_FALLBACK);
    }

    /**
     * Ingest NDJSON with commit=wait_for: success means the documents
     * are searchable, which is what lets the relay mark rows SENT.
     * Any rejected document fails the whole batch (rows retry; the
     * duplicates this creates are deduped on event_id at read time).
     *
     * @return number of ingested documents
     */
    public long ingest(String ndjson) {
        return ingest(properties.getIndex(), ndjson);
    }

    public long ingest(String index, String ndjson) {
        QuickwitTransport.Response response = send("POST",
                QuickwitConstants.ingestPath(index),
                ndjson, NDJSON, properties.getIngestTimeoutMs());
        if (!response.is2xx()) {
            throw new QuickwitException("Quickwit ingest failed: HTTP "
                    + response.status() + " " + truncate(response.body()));
        }
        JsonNode body = parse(response.body());
        long rejected = body.path("num_rejected_docs").asLong(0);
        if (rejected > 0) {
            throw new QuickwitException("Quickwit rejected " + rejected
                    + " document(s) for index " + index);
        }
        return body.path("num_ingested_docs").asLong(0);
    }

    public JsonNode search(Map<String, Object> body) {
        return search(properties.getIndex(), body);
    }

    public JsonNode search(String index, Map<String, Object> body) {
        QuickwitTransport.Response response = send("POST",
                QuickwitConstants.searchPath(index),
                mapper.writeValueAsString(body), JSON,
                properties.getSearchTimeoutMs());
        if (!response.is2xx()) {
            throw new QuickwitException("Quickwit search failed: HTTP "
                    + response.status() + " " + truncate(response.body()));
        }
        return parse(response.body());
    }

    /** Published document count, or -1 when the index does not exist. */
    public long describeDocCount() {
        QuickwitTransport.Response response = send("GET",
                QuickwitConstants.describePath(properties.getIndex()),
                null, null, properties.getSearchTimeoutMs());
        if (response.status() == 404) {
            return -1;
        }
        if (!response.is2xx()) {
            throw new QuickwitException("Quickwit describe failed: HTTP "
                    + response.status());
        }
        JsonNode body = parse(response.body());
        if (body.has("num_published_docs")) {
            return body.path("num_published_docs").asLong(0);
        }
        // Older describe shape: sum per-split doc counts.
        long total = 0;
        for (JsonNode split : body.path("splits")) {
            total += split.path("num_docs").asLong(0);
        }
        return total;
    }

    public boolean health() {
        // Health is the recovery probe: it must reach the transport
        // even while the circuit is open, otherwise status keeps
        // reporting unreachable for the whole open window after
        // Quickwit has already recovered (and the circuit can never
        // close early). A successful probe closes the circuit.
        try {
            boolean ok = transport.send("GET",
                    QuickwitConstants.PATH_HEALTH_READY, null, null,
                    properties.getSearchTimeoutMs()).is2xx();
            if (ok) {
                unreachableUntilMs = 0;
            }
            return ok;
        } catch (Exception e) {
            openCircuit();
            return false;
        }
    }

    private boolean circuitOpen() {
        return System.currentTimeMillis() < unreachableUntilMs;
    }

    private void openCircuit() {
        unreachableUntilMs = System.currentTimeMillis()
                + CIRCUIT_OPEN_MS;
    }

    private QuickwitTransport.Response send(String method, String path,
                                            String body, String contentType,
                                            int timeoutMs) {
        // Degraded mode must answer immediately (fallback), not wait
        // out the full timeout on every call.
        if (circuitOpen()) {
            throw new QuickwitException(
                    "Quickwit unreachable (circuit open)");
        }
        try {
            QuickwitTransport.Response response = transport.send(
                    method, path, body, contentType, timeoutMs);
            unreachableUntilMs = 0;
            return response;
        } catch (Exception e) {
            openCircuit();
            throw new QuickwitException("Quickwit " + method + " " + path
                    + " failed: " + e.getMessage(), e);
        }
    }

    private JsonNode parse(String body) {
        try {
            return mapper.readTree(body == null ? "{}" : body);
        } catch (RuntimeException e) {
            throw new QuickwitException("Quickwit returned invalid JSON", e);
        }
    }

    private static String truncate(String body) {
        if (body == null) {
            return "";
        }
        return body.length() <= 300 ? body : body.substring(0, 300);
    }

    /**
     * Strict index config. Raw+fast fields serve exact filters and
     * terms aggregations; detail is the only tokenized text field;
     * occurred_at is the timestamp field (retention + date histogram).
     */
    static Map<String, Object> indexConfig(QuickwitProperties properties,
                                           String version) {
        List<Map<String, Object>> fields = new ArrayList<>();
        for (String raw : QuickwitConstants.RAW_FAST_FIELDS) {
            fields.add(rawField(raw, true));
        }
        fields.add(Map.of("name", QuickwitConstants.F_AUDIT_ID,
                "type", "u64", "fast", true, "stored", true));
        fields.add(Map.of("name", QuickwitConstants.F_OCCURRED_AT,
                "type", "datetime",
                "input_formats", List.of("rfc3339"),
                "output_format", "rfc3339",
                "precision", "milliseconds",
                "fast", true, "stored", true));
        fields.add(Map.of("name", QuickwitConstants.F_DETAIL,
                "type", "text", "tokenizer", "default",
                "record", "position", "stored", true));
        fields.add(rawField(QuickwitConstants.F_CORRELATION_ID, false));
        fields.add(Map.of("name", QuickwitConstants.F_ATTRIBUTES,
                "type", "json", "tokenizer", "raw", "stored", true));

        Map<String, Object> docMapping = new LinkedHashMap<>();
        docMapping.put("mode", "strict");
        docMapping.put("timestamp_field", QuickwitConstants.F_OCCURRED_AT);
        docMapping.put("tag_fields", QuickwitConstants.TAG_FIELDS);
        docMapping.put("field_mappings", fields);

        Map<String, Object> config = new LinkedHashMap<>();
        config.put("version", version);
        config.put("index_id", properties.getIndex());
        config.put("doc_mapping", docMapping);
        // heap_size caps the indexer heap (default 2 GiB) so the
        // single dev task fits 512 CPU / 2048 MiB on Fargate.
        config.put("indexing_settings", Map.of(
                "commit_timeout_secs", 10,
                "resources", Map.of("heap_size", 268435456)));
        config.put("retention", Map.of(
                "period", properties.getRetentionDays() + " days",
                "schedule", "daily"));
        return config;
    }

    /**
     * Strict app-log config: timestamp is the timestamp field
     * (retention, shorter than audit), level/logger/tenant/
     * correlation are raw+fast exact filters, message is the only
     * tokenized text field.
     */
    static Map<String, Object> appLogIndexConfig(
            QuickwitProperties properties, String version) {
        List<Map<String, Object>> fields = new ArrayList<>();
        fields.add(Map.of("name", QuickwitConstants.F_TIMESTAMP,
                "type", "datetime",
                "input_formats", List.of("rfc3339"),
                "output_format", "rfc3339",
                "precision", "milliseconds",
                "fast", true, "stored", true));
        for (String raw : QuickwitConstants.APP_LOG_RAW_FAST_FIELDS) {
            fields.add(rawField(raw, true));
        }
        fields.add(Map.of("name", QuickwitConstants.F_MESSAGE,
                "type", "text", "tokenizer", "default",
                "record", "position", "stored", true));
        fields.add(rawField(QuickwitConstants.F_THREAD, false));

        Map<String, Object> docMapping = new LinkedHashMap<>();
        docMapping.put("mode", "strict");
        docMapping.put("timestamp_field",
                QuickwitConstants.F_TIMESTAMP);
        docMapping.put("tag_fields",
                QuickwitConstants.APP_LOG_TAG_FIELDS);
        docMapping.put("field_mappings", fields);

        Map<String, Object> config = new LinkedHashMap<>();
        config.put("version", version);
        config.put("index_id", properties.getAppLogIndex());
        config.put("doc_mapping", docMapping);
        config.put("indexing_settings", Map.of(
                "commit_timeout_secs", 10,
                "resources", Map.of("heap_size", 268435456)));
        config.put("retention", Map.of(
                "period", properties.getAppLogRetentionDays() + " days",
                "schedule", "daily"));
        return config;
    }

    private static Map<String, Object> rawField(String name, boolean fast) {
        Map<String, Object> field = new LinkedHashMap<>();
        field.put("name", name);
        field.put("type", "text");
        field.put("tokenizer", "raw");
        if (fast) {
            field.put("fast", true);
        }
        field.put("stored", true);
        return field;
    }
}
