package com.example.spike.sla.api;

import java.util.Set;


/**
 * Constants for the multilevel SLA core (phase 2 + phase 3 of
 * sla-implementation-plan-2026-12-22). Provenance: independent
 * Case/Stage/Process/Step clocks, Goal/Deadline/Passed-Deadline and
 * child-case anchoring follow the reference behaviour researched in the
 * plan [docs]; pause reason codes, the long-pause approver rule and the
 * CSAT-as-data-field channel are own decisions [quyet dinh rieng] taken
 * as defaults because the plan lists them as open decisions that must
 * not block implementation.
 */
public final class MlConstants {

    public static final String API_BASE = "/api/sla/multilevel";

    // Clock levels. Every level owns an independent clock; no level
    // cancels another. The single override rule: STEP overrides PROCESS
    // for the same task (escalations suppressed, clock keeps running).
    public static final String LEVEL_CASE = "CASE";
    public static final String LEVEL_STAGE = "STAGE";
    public static final String LEVEL_PROCESS = "PROCESS";
    public static final String LEVEL_STEP = "STEP";
    public static final String LEVEL_TASK = "TASK";
    public static final Set<String> LEVELS = Set.of(
            LEVEL_CASE, LEVEL_STAGE, LEVEL_PROCESS, LEVEL_STEP, LEVEL_TASK);
    /** Levels whose escalation is notify + urgency only (never reassign). */
    public static final Set<String> NOTIFY_ONLY_LEVELS = Set.of(
            LEVEL_CASE, LEVEL_STAGE, LEVEL_PROCESS);

    public static final String STATE_RUNNING = "RUNNING";
    public static final String STATE_PAUSED = "PAUSED";
    public static final String STATE_COMPLETED = "COMPLETED";
    public static final String STATE_CANCELLED = "CANCELLED";
    public static final Set<String> ACTIVE_STATES = Set.of(STATE_RUNNING, STATE_PAUSED);
    public static final Set<String> CLOSED_STATES = Set.of(STATE_COMPLETED, STATE_CANCELLED);

    // Child-case clock anchoring.
    public static final String ANCHOR_SELF = "SELF";
    public static final String ANCHOR_PARENT = "PARENT";
    public static final String ANCHOR_ROOT = "ROOT";
    public static final Set<String> ANCHORS = Set.of(ANCHOR_SELF, ANCHOR_PARENT, ANCHOR_ROOT);

    // Closed pause/suspend reason codes [own-decision default list],
    // shared by the multilevel pause and the classic suspend API:
    // one set for both SLA systems (hardening slice A, shared rules
    // documented in docs/sla-two-system-hardening-2026-12-24.md).
    public static final String PAUSE_WAITING_CUSTOMER_INFO =
            "WAITING_CUSTOMER_INFO";
    public static final String PAUSE_WAITING_THIRD_PARTY =
            "WAITING_THIRD_PARTY";
    public static final String PAUSE_WAITING_EXTERNAL_APPROVAL =
            "WAITING_EXTERNAL_APPROVAL";
    public static final String PAUSE_INFRASTRUCTURE_INCIDENT =
            "INFRASTRUCTURE_INCIDENT";
    public static final Set<String> PAUSE_REASONS = Set.of(
            PAUSE_WAITING_CUSTOMER_INFO, PAUSE_WAITING_THIRD_PARTY,
            PAUSE_WAITING_EXTERNAL_APPROVAL,
            PAUSE_INFRASTRUCTURE_INCIDENT);
    /**
     * Reason recorded on the multilevel pause when the classic
     * suspend API was called without a reason code (existing clients
     * send an empty body). Deliberately not part of
     * {@link #PAUSE_REASONS}: the multilevel REST pause still
     * requires a real reason code, and the audit trail shows the
     * pause originated from the classic suspend instead of
     * fabricating a business reason.
     */
    public static final String PAUSE_REASON_CLASSIC_SUSPEND =
            "CLASSIC_SUSPEND";
    /** Business minutes beyond which a pause needs an approver != actor. */
    public static final long LONG_PAUSE_BUSINESS_MINUTES = 24L * 60L;

    public static final String MILESTONE_REGULATOR = "REGULATOR";
    public static final String MILESTONE_GOAL = "GOAL";
    public static final String MILESTONE_DEADLINE = "DEADLINE";
    public static final String MILESTONE_PASSED_PREFIX = "PASSED_";

    public static final String ACTION_NOTIFY = "NOTIFY";
    public static final String ACTION_URGENCY_BOOST = "URGENCY_BOOST";
    public static final String ACTION_REASSIGN = "REASSIGN";
    public static final String ACTION_RESOLVE = "RESOLVE";

    public static final int URGENCY_REGULATOR_BOOST = 20;
    public static final int URGENCY_GOAL_BOOST = 10;
    public static final int URGENCY_DEADLINE_BOOST = 20;
    public static final int URGENCY_PASSED_BOOST = 5;
    public static final int URGENCY_MAX = 100;
    public static final int URGENCY_DEFAULT = 10;
    /** Design warning threshold: starting urgency that saturates early. */
    public static final int URGENCY_HIGH_INITIAL = 70;

    public static final int PASSED_MAX_REPEATS_LIMIT = 100;
    public static final int DEFAULT_DEDUPE_WINDOW_MINUTES = 60;
    /** Caller may widen the dedupe window but never shrink it below the
     *  server floor (anti-spam / anti urgency-farming). */
    public static final int MIN_DEDUPE_WINDOW_MINUTES = 60;
    public static final int MAX_DEDUPE_WINDOW_MINUTES = 7 * 24 * 60;
    public static final int MAX_RECIPIENTS = 20;
    /** DB scan cap for tenant-wide (no-subject) clock list/report
     *  reads (AG-3); fetch cap+1 so {@code scanTruncated} is exact.
     *  Subject-scoped reads stay uncapped (bounded by the subject). */
    public static final int SCAN_CAP = 5_000;
    /** ~5 years of minutes; anything beyond is a caller error (422). */
    public static final long MAX_MINUTES = 5L * 365L * 24L * 60L;
    /** One approved extension may add at most 30 business days. */
    public static final long MAX_EXTENSION_BUSINESS_MINUTES =
            30L * 24L * 60L;
    public static final int MAX_ID_LENGTH = 256;
    public static final int MAX_TENANT_LENGTH = 128;
    public static final int MAX_SHORT_LENGTH = 64;
    public static final int MAX_KEY_LENGTH = 128;
    public static final int MAX_NOTE_LENGTH = 2000;
    /** Per-clock cap for each customer signal kind (anti-gaming). */
    public static final int MAX_CUSTOMER_SIGNALS = 20;
    /** Business instants may be backfilled, never future-dated beyond skew. */
    public static final long FUTURE_SKEW_MINUTES = 5L;

    public static final String OVERRIDE_PENDING = "PENDING";
    public static final String OVERRIDE_APPROVED = "APPROVED";
    public static final String OVERRIDE_REJECTED = "REJECTED";

    public static final String NUDGE = "NUDGE";
    public static final String SUPPLEMENT = "SUPPLEMENT";
    public static final Set<String> NUDGE_KINDS = Set.of(NUDGE, SUPPLEMENT);

    // Append-only history event types. There is deliberately no update
    // or delete API for clocks or history (anti-gaming).
    public static final String EVENT_CREATED = "CLOCK_CREATED";
    public static final String EVENT_PAUSED = "CLOCK_PAUSED";
    public static final String EVENT_PAUSE_PROPAGATED = "CLOCK_PAUSE_PROPAGATED";
    public static final String EVENT_RESUMED = "CLOCK_RESUMED";
    public static final String EVENT_CLOSED = "CLOCK_CLOSED";
    public static final String EVENT_REOPENED = "CLOCK_REOPENED";
    public static final String EVENT_OVERRIDDEN = "CLOCK_OVERRIDDEN_BY_STEP";
    public static final String EVENT_OVERRIDE_CLEARED = "CLOCK_OVERRIDE_CLEARED";
    public static final String EVENT_ESCALATED = "CLOCK_ESCALATED";
    public static final String EVENT_OVERRIDE_REQUESTED = "DEADLINE_OVERRIDE_REQUESTED";
    public static final String EVENT_OVERRIDE_APPROVED = "DEADLINE_OVERRIDE_APPROVED";
    public static final String EVENT_OVERRIDE_REJECTED = "DEADLINE_OVERRIDE_REJECTED";
    public static final String EVENT_NUDGE = "CUSTOMER_NUDGE";
    public static final String EVENT_SUPPLEMENT = "CUSTOMER_SUPPLEMENT";
    public static final String EVENT_CSAT = "CSAT_RECORDED";

    // Design warnings (non-blocking).
    public static final String WARN_SEQ_STAGE_SUM_EXCEEDS_CASE = "SEQUENTIAL_STAGE_SUM_EXCEEDS_CASE";
    public static final String WARN_STAGE_EXCEEDS_REMAINING = "STAGE_EXCEEDS_CASE_REMAINING";
    public static final String WARN_STEP_WITHOUT_SLA = "STEP_WITHOUT_SLA_IN_COMMITTED_CASE";
    public static final String WARN_HIGH_INITIAL_URGENCY = "HIGH_INITIAL_URGENCY";

    // Stable error codes.
    public static final String ERR_NOT_FOUND = "SLA_ML_CLOCK_NOT_FOUND";
    public static final String ERR_INVALID = "SLA_ML_INVALID";
    public static final String ERR_STATE = "SLA_ML_STATE_INVALID";
    public static final String ERR_CONFLICT = "SLA_ML_VERSION_CONFLICT";
    public static final String ERR_SELF_APPROVE = "SLA_ML_SELF_APPROVAL_FORBIDDEN";
    public static final String ERR_ANCHOR_NOT_FOUND = "SLA_ML_ANCHOR_CLOCK_NOT_FOUND";
    public static final String ERR_CALENDAR_NOT_FOUND = "SLA_ML_HOLIDAY_CALENDAR_NOT_FOUND";

    /** Whether the milestone was already crossed at pause start. */
    public static boolean passedBeforePause(java.time.Instant milestoneAt,
                                            java.time.Instant pauseStartedAt) {
        return milestoneAt != null && pauseStartedAt != null
                && !milestoneAt.isAfter(pauseStartedAt);
    }

    /**
     * Business seconds a milestone shifts on resume, shared by both
     * SLA systems. Not yet crossed: the full pause (clock freeze).
     * Already crossed: at most the overdue business amount at pause
     * start, so the shifted milestone never passes the pause start
     * and the breach stands however long the pause lasts.
     */
    public static long resumeShiftSeconds(boolean passedBeforePause,
                                          long overdueBusinessSeconds,
                                          long pauseBusinessSeconds) {
        if (pauseBusinessSeconds <= 0) {
            return 0;
        }
        if (!passedBeforePause) {
            return pauseBusinessSeconds;
        }
        return Math.min(pauseBusinessSeconds,
                Math.max(0, overdueBusinessSeconds));
    }

    /** Clamp an urgency value onto the shared 0..100 scale. */
    public static int clampUrgency(int urgency) {
        return Math.max(0, Math.min(URGENCY_MAX, urgency));
    }

    private MlConstants() {
    }
}
