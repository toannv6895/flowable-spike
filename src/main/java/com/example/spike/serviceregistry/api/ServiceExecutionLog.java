package com.example.spike.serviceregistry.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Read contract for the execution log. The tenant passed in is used
 * exactly as given (never defaulted); callers resolve and authorize the
 * tenant before calling.
 */
public interface ServiceExecutionLog {

    /** One execution log row, with the fields the REST API publishes. */
    record Entry(Long id, String tenantId, String serviceKey, String operationKey,
                 int definitionVersion, String status, String errorCode, long durationMs,
                 String summary, Instant createdAt) {
    }

    /** Most recent entries for the tenant, newest first (at most 100). */
    List<Entry> recent(String tenantId);

    /** Entry counts by outcome, keyed {@code "success"} and {@code "error"}. */
    Map<String, Long> metrics(String tenantId);
}
