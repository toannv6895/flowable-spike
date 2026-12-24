package com.example.spike;

import java.util.HashMap;
import java.util.Map;

import org.slf4j.MDC;

/**
 * Shared MDC contract for log correlation (observability cluster).
 *
 * <p>Keys {@code tenantId} and {@code correlationId} are the ones the
 * audit app-log projection already reads
 * ({@code QuickwitConstants.MDC_TENANT/MDC_CORRELATION}); until now
 * nobody set them, so captured app logs always had null
 * tenant/correlation. {@code traceId}/{@code spanId} are owned by
 * Micrometer Tracing and are never written here.
 *
 * <p>Ownership rules, so context cannot leak between units of work
 * sharing a pooled thread:
 * <ul>
 *   <li>request filter and SLA entry points save the previous map
 *       and restore it in {@code finally} (compositional nesting);</li>
 *   <li>executor/scheduler decorators are pool boundaries: the
 *       worker thread is cleared in {@code finally}, so a pooled
 *       thread always returns clean even if the task itself put
 *       values into MDC and forgot to remove them.</li>
 * </ul>
 */
public final class ObservabilityMdc {

    public static final String CORRELATION_ID = "correlationId";
    public static final String TENANT_ID = "tenantId";
    public static final String TRACE_ID = "traceId";
    public static final String SPAN_ID = "spanId";
    public static final String JOB = "job";
    public static final String SLA_TIMER_ID = "slaTimerId";

    public static final String REQUEST_ID_HEADER = "X-Request-Id";

    private static final int MAX_VALUE_LENGTH = 128;

    private ObservabilityMdc() {
    }

    /** Copy of the current MDC map; empty map when unset. */
    public static Map<String, String> snapshot() {
        Map<String, String> current = MDC.getCopyOfContextMap();
        return current == null ? Map.of() : new HashMap<>(current);
    }

    /** Restore a map taken by {@link #snapshot()}; empty clears. */
    public static void restore(Map<String, String> previous) {
        if (previous == null || previous.isEmpty()) {
            MDC.clear();
        } else {
            MDC.setContextMap(new HashMap<>(previous));
        }
    }

    /**
     * Accept an externally supplied correlation/tenant value only if
     * it is safe to put in a log line: bounded length and a narrow
     * charset (no whitespace or control characters, so no log
     * forging through a crafted header). Returns {@code null} for
     * anything else; callers then generate or omit the value.
     */
    public static String sanitize(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_VALUE_LENGTH) {
            return null;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '.' || c == '_' || c == '-' || c == ':';
            if (!ok) {
                return null;
            }
        }
        return trimmed;
    }

    /** Put an internally generated value; blank removes the key. */
    public static void put(String key, String value) {
        if (value == null || value.isBlank()) {
            MDC.remove(key);
        } else {
            MDC.put(key, value);
        }
    }
}
