package com.example.spike.sla.operationaltimeout.domain;


/**
 * Operational timeout for machine/service tasks (SLA phase 3,
 * plan §5.5): schedule-to-start, start-to-close and heartbeat
 * deadlines, deliberately separate from human SLA clocks and never
 * called SLA. Mechanism learned from Temporal activity timeouts
 * (research), contract and state machine are own-decision.
 */
public final class OperationalTimeoutConstants {

    public static final String API_BASE = "/api/sla/operational-timeouts";
    public static final String PATH_SCAN = "/scan";
    public static final String PATH_HEARTBEAT = "/{id}/heartbeat";
    public static final String PATH_COMPLETE = "/{id}/complete";
    public static final String PATH_FAIL = "/{id}/fail";
    public static final String PATH_BY_ID = "/{id}";

    /** Internal event contract version. v2 adds RetryPromoted. */
    public static final int EVENT_VERSION = 2;

    // States. Terminal: COMPLETED, FAILED, DEAD_LETTER.
    public static final String STATE_SCHEDULED = "SCHEDULED";
    public static final String STATE_RUNNING = "RUNNING";
    public static final String STATE_RETRY_WAIT = "RETRY_WAIT";
    public static final String STATE_COMPLETED = "COMPLETED";
    public static final String STATE_FAILED = "FAILED";
    public static final String STATE_DEAD_LETTER = "DEAD_LETTER";

    // Timeout/failure reasons (lastErrorReason).
    public static final String REASON_SCHEDULE_TO_START =
            "SCHEDULE_TO_START_TIMEOUT";
    public static final String REASON_START_TO_CLOSE =
            "START_TO_CLOSE_TIMEOUT";
    public static final String REASON_HEARTBEAT = "HEARTBEAT_TIMEOUT";
    public static final String REASON_WORKER_FAILED = "WORKER_FAILED";

    // Stable error codes (SlaException handler renders them).
    public static final String ERR_INVALID =
            "OPERATIONAL_TIMEOUT_INVALID";
    public static final String ERR_NOT_FOUND =
            "OPERATIONAL_TIMEOUT_NOT_FOUND";
    public static final String ERR_STATE =
            "OPERATIONAL_TIMEOUT_STATE_INVALID";
    public static final String ERR_CONFLICT =
            "OPERATIONAL_TIMEOUT_CONFLICT";

    // Validation caps: fail-closed, never silently clamped.
    public static final long MAX_SCHEDULE_TO_START_SECONDS = 7L * 86_400;
    public static final long MAX_START_TO_CLOSE_SECONDS = 30L * 86_400;
    public static final long MAX_HEARTBEAT_SECONDS = 86_400;
    public static final int MAX_ATTEMPTS_LIMIT = 10;
    public static final long MAX_BACKOFF_SECONDS = 3_600;
    /** Exponential backoff ceiling regardless of base/attempt. */
    public static final long BACKOFF_CEILING_SECONDS = 3_600;
    public static final int MAX_JOB_KEY_LENGTH = 128;
    public static final String JOB_KEY_PATTERN =
            "[A-Za-z0-9][A-Za-z0-9._:/-]{0,"
                    + (MAX_JOB_KEY_LENGTH - 1) + "}";
    public static final int MAX_LIST_LIMIT = 200;
    public static final int DEFAULT_LIST_LIMIT = 50;
    // Column-length bounds validated up front (422, never a 500
    // from the database on over-long input; QA2-07).
    public static final int MAX_SERVICE_KEY_LENGTH = 128;
    public static final int MAX_OPERATION_KEY_LENGTH = 128;
    public static final int MAX_SCOPE_TYPE_LENGTH = 32;
    public static final int MAX_SCOPE_ID_LENGTH = 128;
    public static final int MAX_WORKER_ID_LENGTH = 128;
    /** Explicit DB-side cap for one scan pass (AG-3): due rows
     *  beyond the cap stay for the next pass, oldest first. */
    public static final int SCAN_BATCH_CAP = 500;

    // Unified-audit actions (category CONFIG, resource below).
    // Heartbeats are deliberately not audited (would flood the
    // trail); every state transition is.
    public static final String AUDIT_RESOURCE = "operationalTimeout";
    public static final String AUDIT_REGISTERED =
            "operational_timeout.registered";
    public static final String AUDIT_STARTED =
            "operational_timeout.started";
    public static final String AUDIT_COMPLETED =
            "operational_timeout.completed";
    public static final String AUDIT_FAILED =
            "operational_timeout.failed";
    public static final String AUDIT_TIMED_OUT =
            "operational_timeout.timed_out";
    public static final String AUDIT_RETRY_SCHEDULED =
            "operational_timeout.retry_scheduled";
    public static final String AUDIT_DEAD_LETTER =
            "operational_timeout.dead_letter";
    public static final String AUDIT_RETRY_PROMOTED =
            "operational_timeout.retry_promoted";
    /** Written by the dead-letter consumer listener (AG-1). */
    public static final String AUDIT_DEAD_LETTER_NOTIFIED =
            "operational_timeout.dead_letter_notified";

    private OperationalTimeoutConstants() {
    }

    public static boolean isTerminal(String state) {
        return STATE_COMPLETED.equals(state) || STATE_FAILED.equals(state)
                || STATE_DEAD_LETTER.equals(state);
    }
}
