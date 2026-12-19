package com.example.spike.platform.audit.quickwit;

import java.util.List;

/**
 * Quickwit audit vocabulary: index/field names, outbox statuses, REST
 * paths. The index mapping is strict, so the field list here is the
 * whole document contract — anything not listed is rejected at ingest.
 */
public final class QuickwitConstants {

    public static final String DEFAULT_INDEX = "audit-events-v1";
    public static final String DEFAULT_BASE_URL = "http://localhost:7280";
    /** Index config version for Quickwit 0.9.x; 0.7 is the fallback. */
    public static final String CONFIG_VERSION = "0.9";
    public static final String CONFIG_VERSION_FALLBACK = "0.7";

    public static final String EVENT_ID_PREFIX = "unified-audit-";

    // Document fields (strict mapping, see QuickwitClient#indexConfig).
    public static final String F_EVENT_ID = "event_id";
    public static final String F_AUDIT_ID = "audit_id";
    public static final String F_OCCURRED_AT = "occurred_at";
    public static final String F_TENANT_ID = "tenant_id";
    public static final String F_CATEGORY = "category";
    public static final String F_ACTION = "action";
    public static final String F_ACTOR_TYPE = "actor_type";
    public static final String F_ACTOR_ID = "actor_id";
    public static final String F_RESOURCE_TYPE = "resource_type";
    public static final String F_RESOURCE_ID = "resource_id";
    public static final String F_OUTCOME = "outcome";
    public static final String F_DETAIL = "detail";
    public static final String F_CORRELATION_ID = "correlation_id";
    public static final String F_ATTRIBUTES = "attributes";

    /** Raw-tokenizer fields that are also fast (exact filter + terms agg). */
    public static final List<String> RAW_FAST_FIELDS = List.of(
            F_EVENT_ID, F_TENANT_ID, F_CATEGORY, F_ACTION, F_ACTOR_TYPE,
            F_ACTOR_ID, F_RESOURCE_TYPE, F_RESOURCE_ID, F_OUTCOME);
    public static final List<String> TAG_FIELDS =
            List.of(F_TENANT_ID, F_CATEGORY, F_OUTCOME);

    // Outbox statuses.
    public static final String PENDING = "PENDING";
    public static final String SENDING = "SENDING";
    public static final String SENT = "SENT";
    public static final String FAILED = "FAILED";

    // Quickwit REST paths (relative to baseUrl).
    public static final String PATH_INDEXES = "/api/v1/indexes";
    public static final String PATH_HEALTH_READY = "/health/readyz";
    public static final String PATH_HEALTH_LIVE = "/health/livez";

    public static String indexPath(String index) {
        return PATH_INDEXES + "/" + index;
    }

    public static String describePath(String index) {
        return indexPath(index) + "/describe";
    }

    public static String ingestPath(String index) {
        return "/api/v1/" + index + "/ingest?commit=wait_for";
    }

    public static String searchPath(String index) {
        return "/api/v1/" + index + "/search";
    }

    public static String eventId(long auditId) {
        return EVENT_ID_PREFIX + auditId;
    }

    private QuickwitConstants() {
    }
}
