package com.example.spike.sla.phase1.domain;

/**
 * SLA phase-1 (repeating escalation, urgency, overview) constants.
 * Additive layer over the existing SLA core: nothing here changes core
 * runtime semantics; templates expand into the existing escalation
 * step shape and urgency is a derived, read-only score.
 */
public final class Phase1Constants {

    /** Public REST base for the phase-1 contract (same base as core). */
    public static final String API_BASE = "/api/sla";
    public static final String PATH_EXPAND_TEMPLATE =
            "/escalation-templates/expand";
    public static final String PATH_URGENCY_INBOX = "/urgency/inbox";
    public static final String PATH_OVERVIEW = "/dashboard/overview";

    /** Internal event contract version (see events package). */
    public static final int EVENT_VERSION = 1;

    public static final String DEFAULT_TEMPLATE_KEY = "passed-deadline";
    /**
     * Template keys become stepId prefixes ({@code <key>-r<n>}) and fired
     * step ids are stored comma-separated by the core runtime, so the key
     * is whitelisted: no comma/space (would corrupt the fired-id list),
     * bounded length (step_id / fired-ids columns).
     */
    public static final int MAX_TEMPLATE_KEY_LENGTH = 64;
    public static final String TEMPLATE_KEY_PATTERN =
            "[A-Za-z0-9_-]{1," + MAX_TEMPLATE_KEY_LENGTH + "}";

    public static final int MAX_REPEATS = 20;
    /** Per-unit interval caps (review M2): no absurd timer horizons. */
    public static final int MAX_INTERVAL_SECONDS = 86_400;
    public static final int MAX_INTERVAL_MINUTES = 10_080;
    public static final int MAX_INTERVAL_HOURS = 720;
    public static final int MAX_INTERVAL_DAYS = 90;
    /** Whole ladder span cap: interval x repeats, in days. */
    public static final int MAX_TOTAL_SPAN_DAYS = 365;

    public static final int MAX_URGENCY_INCREMENT = 50;
    public static final int URGENCY_CAP = 100;
    public static final int DEFAULT_INBOX_LIMIT = 50;
    public static final int MAX_INBOX_LIMIT = 200;
    public static final int RECENT_AUDIT_LIMIT = 20;
    public static final int RECENT_BREACH_LIMIT = 20;
    public static final int AT_RISK_LIMIT = 50;

    /** Audit freshness labels: never claim a projection is live. */
    public static final String AUDIT_FRESHNESS_LIVE = "live";
    public static final String AUDIT_FRESHNESS_PROJECTION = "projection";
    public static final String AUDIT_FRESHNESS_UNAVAILABLE = "unavailable";
    public static final String AUDIT_SOURCE_UNAVAILABLE = "unavailable";
    public static final String AUDIT_SOURCE_QUICKWIT = "quickwit";

    private Phase1Constants() {
    }
}
