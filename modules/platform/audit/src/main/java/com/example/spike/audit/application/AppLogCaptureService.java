package com.example.spike.audit.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import com.example.spike.audit.infrastructure.QuickwitConstants;
import com.example.spike.audit.infrastructure.QuickwitProperties;

/**
 * Application-log projection into the {@code app-logs-v1} index.
 *
 * <p>Least-risk write path: the logback appender only {@link #offer}s
 * into a bounded in-memory queue (never blocks the request thread,
 * overflow is dropped and counted); a scheduled flush drains the
 * queue and ingests NDJSON. App logs are operational data, not
 * audit: there is no PostgreSQL source of truth and no outbox, so a
 * crash loses at most one flush interval of logs — acceptable, and
 * the reason this does not reuse the audit outbox. Capture is on by
 * default while Quickwit is enabled and can be turned off with
 * {@code spike.audit.quickwit.app-logs-enabled=false}. Messages go
 * through the same credential-assignment redactor as audit detail.
 */
@Service
public class AppLogCaptureService {

    private static final Logger LOG =
            LoggerFactory.getLogger(AppLogCaptureService.class);
    static final int MAX_MESSAGE = 4000;
    static final int FLUSH_BATCH = 500;
    /** Level severity order for the min-level filter. */
    static final List<String> LEVELS =
            List.of("TRACE", "DEBUG", "INFO", "WARN", "ERROR");

    /** One captured log line (tenant/correlation from MDC, if set). */
    public record AppLogEvent(Instant timestamp, String level,
                              String logger, String message,
                              String thread, String tenantId,
                              String correlationId) {
    }

    private final QuickwitProperties properties;
    private final QuickwitClient client;
    private final ObjectMapper mapper = new ObjectMapper();
    private final ArrayBlockingQueue<AppLogEvent> queue;
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicLong ingested = new AtomicLong();
    private volatile boolean indexEnsured;

    public AppLogCaptureService(QuickwitProperties properties,
                                QuickwitClient client) {
        this.properties = properties;
        this.client = client;
        this.queue = new ArrayBlockingQueue<>(
                Math.max(10, properties.getAppLogBufferSize()));
    }

    public boolean captureActive() {
        return properties.appLogCaptureActive();
    }

    /**
     * Non-blocking capture. Returns false when capture is inactive,
     * below min level, or the buffer is full (dropped, counted).
     */
    public boolean offer(AppLogEvent event) {
        if (event == null || !captureActive()
                || !atLeastMinLevel(event.level())) {
            return false;
        }
        if (!queue.offer(event)) {
            dropped.incrementAndGet();
            return false;
        }
        return true;
    }

    boolean atLeastMinLevel(String level) {
        int min = LEVELS.indexOf(upper(properties.getAppLogMinLevel()));
        int actual = LEVELS.indexOf(upper(level));
        return actual >= 0 && actual >= Math.max(0, min);
    }

    @Scheduled(fixedDelayString =
            "${spike.audit.quickwit.app-log-flush-ms:2000}")
    public void scheduledFlush() {
        if (captureActive()) {
            flush();
        }
    }

    /**
     * Drain up to one batch and ingest it. Failures drop the batch
     * (counted) instead of retrying forever: app logs must never
     * back-pressure the application. Returns docs ingested.
     */
    public synchronized long flush() {
        if (queue.isEmpty()) {
            return 0;
        }
        List<AppLogEvent> batch = new ArrayList<>();
        queue.drainTo(batch, FLUSH_BATCH);
        try {
            if (!indexEnsured) {
                client.ensureAppLogIndex();
                indexEnsured = true;
            }
            StringBuilder ndjson = new StringBuilder();
            for (AppLogEvent event : batch) {
                ndjson.append(mapper.writeValueAsString(toDocument(event)))
                        .append('\n');
            }
            long count = client.ingest(properties.getAppLogIndex(),
                    ndjson.toString());
            ingested.addAndGet(count);
            return count;
        } catch (RuntimeException e) {
            indexEnsured = false;
            dropped.addAndGet(batch.size());
            LOG.warn("App-log ingest failed, dropped {} line(s): {}",
                    batch.size(), e.getMessage());
            return 0;
        }
    }

    /** Strict-mapping document; null fields omitted. */
    static Map<String, Object> toDocument(AppLogEvent event) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put(QuickwitConstants.F_TIMESTAMP,
                (event.timestamp() == null ? Instant.now()
                        : event.timestamp()).toString());
        doc.put(QuickwitConstants.F_LEVEL, upper(event.level()));
        put(doc, QuickwitConstants.F_LOGGER, event.logger());
        String message = UnifiedAuditService.redact(event.message());
        if (message != null && message.length() > MAX_MESSAGE) {
            message = message.substring(0, MAX_MESSAGE);
        }
        put(doc, QuickwitConstants.F_MESSAGE, message);
        put(doc, QuickwitConstants.F_THREAD, event.thread());
        put(doc, QuickwitConstants.F_TENANT_ID, event.tenantId());
        put(doc, QuickwitConstants.F_CORRELATION_ID,
                event.correlationId());
        return doc;
    }

    public Map<String, Object> status() {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("enabled", properties.isEnabled());
        status.put("captureEnabled", properties.isAppLogsEnabled());
        status.put("captureActive", captureActive());
        status.put("retentionDays", properties.getAppLogRetentionDays());
        status.put("buffered", queue.size());
        status.put("dropped", dropped.get());
        status.put("ingested", ingested.get());
        return status;
    }

    long droppedCount() {
        return dropped.get();
    }

    int bufferedCount() {
        return queue.size();
    }

    private static void put(Map<String, Object> doc, String field,
                            String value) {
        if (value != null && !value.isBlank()) {
            doc.put(field, value.trim());
        }
    }

    private static String upper(String value) {
        return value == null ? null : value.trim().toUpperCase();
    }
}
