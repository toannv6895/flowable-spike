package com.example.spike.inspect.domain;

import java.util.Set;

/**
 * Inspect vocabulary. Provenance: concepts (execution tree, variables,
 * trigger timer/signal/message, breakpoints, test runs with
 * expected/actual) follow the public Flowable Inspect user guide
 * [docs]; demo Inspect was 403 on the demo tenant (probed
 * 2026-12-19), so nothing here is labelled observed-demo. Local
 * permission names reuse access-design plus access-inspect
 * [own-decision]. OSS engine has no breakpoint hook: breakpoints
 * pause async jobs / wait states only, never synchronous execution
 * (see docs/inspect-status.md).
 */
public final class InspectConstants {

    public static final String DEFAULT_TENANT = "default";
    public static final String PERMISSION_INSPECT = "access-inspect";
    public static final String PERMISSION_DESIGN = "access-design";
    public static final String PERMISSION_ADMIN = "admin";
    public static final Set<String> PERMISSIONS = Set.of(
            PERMISSION_INSPECT, PERMISSION_DESIGN, PERMISSION_ADMIN);
    /**
     * Write gate (INS-06 safety, architect 2026-12-23 lat 4):
     * access-design alone is read-only; mutating Inspect verbs need
     * access-inspect or admin AND {@link #WRITE_ENABLED_PROPERTY}.
     */
    public static final Set<String> WRITE_PERMISSIONS = Set.of(
            PERMISSION_INSPECT, PERMISSION_ADMIN);
    /**
     * Fail-closed switch for every mutating Inspect verb (variable
     * set/delete, trigger, step, breakpoint, test run, test-instance
     * delete). Code default is {@code false}; the app enables it only
     * in the dev profile (default profile, H2 dev/test) and keeps it
     * off under the postgres/production profile unless the operator
     * explicitly opts in via INSPECT_WRITE_ENABLED=true. Inspect is
     * a debug surface, not a production operations surface [docs].
     */
    public static final String WRITE_ENABLED_PROPERTY =
            "spike.inspect.write-enabled";
    /** Masked rendering of a sensitive variable value in detail. */
    public static final String MASKED_VALUE = "[redacted]";

    public static final String TYPE_CASE = "case";
    public static final String TYPE_PROCESS = "process";
    public static final Set<String> TYPES = Set.of(TYPE_CASE, TYPE_PROCESS);

    public static final String STATUS_RUNNING = "running";
    public static final String STATUS_SUSPENDED = "suspended";
    public static final String STATUS_COMPLETED = "completed";
    public static final String STATUS_TERMINATED = "terminated";

    public static final String TRIGGER_SIGNAL = "signal";
    public static final String TRIGGER_MESSAGE = "message";
    public static final String TRIGGER_TIMER = "timer";
    public static final String TRIGGER_WAIT = "trigger";
    public static final Set<String> TRIGGER_KINDS = Set.of(
            TRIGGER_SIGNAL, TRIGGER_MESSAGE, TRIGGER_TIMER, TRIGGER_WAIT);

    public static final String STEP_PAUSE = "pause";
    public static final String STEP_RESUME = "resume";
    public static final String STEP_JOB = "step-job";
    /** Move a dead-letter job back to executable (Hub Jobs Move). */
    public static final String STEP_RETRY_DEADLETTER = "retry-deadletter";
    /** Execute async jobs until breakpoint/end/cap [own-decision]. */
    public static final String STEP_FAST_FORWARD = "fast-forward";
    public static final Set<String> STEP_ACTIONS = Set.of(
            STEP_PAUSE, STEP_RESUME, STEP_JOB, STEP_RETRY_DEADLETTER,
            STEP_FAST_FORWARD);

    /** Breakpoint positions [docs concept, own-decision semantics]:
     * before = pause on arrival at an async/wait activity (legacy),
     * after = pause once the activity has completed and execution
     * has left it. Neither stops synchronous execution (OSS has no
     * breakpoint hook). */
    public static final String POSITION_BEFORE = "before";
    public static final String POSITION_AFTER = "after";
    public static final Set<String> BREAKPOINT_POSITIONS = Set.of(
            POSITION_BEFORE, POSITION_AFTER);
    public static final String BREAKPOINT_LIMITATION =
            "Breakpoints pause at async jobs / wait states only; "
            + "synchronous execution cannot be stopped";

    /** Recording lifecycle [docs record-test, own-decision states]. */
    public static final String RECORDING_RUNNING = "RUNNING";
    public static final String RECORDING_FINISHED = "FINISHED";
    public static final String RECORDING_CANCELLED = "CANCELLED";
    public static final String RES_RECORDING = "inspectRecording";

    /** Variable scopes for the variables verb [own-decision]. */
    public static final String SCOPE_INSTANCE = "instance";
    public static final String SCOPE_LOCAL = "local";
    public static final Set<String> VARIABLE_SCOPES = Set.of(
            SCOPE_INSTANCE, SCOPE_LOCAL);

    /** Variable marking an ad-hoc Inspect test-run instance. */
    public static final String TEST_MARKER_VARIABLE = "_inspectTestRun";

    /** System variables (marker/internal) never shown in the UI. */
    public static final String SYSTEM_VARIABLE_PREFIX = "_";

    /** Diagram element kinds: container, executable step, sentry. */
    public static final String KIND_STAGE = "stage";
    public static final String KIND_STEP = "step";
    public static final String KIND_SENTRY = "sentry";

    /** Diagram connector kinds. */
    public static final String CONNECTOR_SEQUENCE = "sequence";
    public static final String CONNECTOR_SENTRY_ENTRY = "sentry-entry";
    public static final String CONNECTOR_SENTRY_EXIT = "sentry-exit";

    public static final String RES_INSTANCE = "inspectInstance";
    public static final String RES_TEST = "inspectTest";

    public static final int MAX_ROWS = 500;
    /** Rows scanned per source so total/search stay true. */
    public static final int MAX_SCAN_ROWS = 5000;
    public static final int MAX_VARIABLES = 200;
    /** Detail timeline rows returned (most recent); see
     * timelineTruncated/timelineLimit in the detail body. */
    public static final int MAX_TIMELINE = 500;
    public static final int MAX_VARIABLE_TEXT = 2000;
    /** Variable names stay EL-addressable and within engine limits. */
    public static final int MAX_VARIABLE_NAME = 100;
    /** Retries granted when a dead-letter job is moved back. */
    public static final int DEADLETTER_RETRIES = 3;
    /** Fast-forward job ceiling per call (architect contract). */
    public static final int FAST_FORWARD_CAP = 50;
    /** Bulk test-model run ceiling (architect contract). */
    public static final int BULK_RUN_CAP = 20;
    /** Import document ceiling, bytes of serialised JSON. */
    public static final int IMPORT_MAX_BYTES = 256 * 1024;
    /** Import assertion ceiling (assertions + assert actions). */
    public static final int IMPORT_MAX_ASSERTIONS = 200;
    /** Export/import document schema version [own-decision]. */
    public static final int TEST_MODEL_SCHEMA_VERSION = 1;
    /** Recording steps ceiling; appends beyond it are refused. */
    public static final int MAX_RECORDING_STEPS = 500;

    public static final String ERR_FORBIDDEN = "INSPECT_FORBIDDEN";
    public static final String ERR_NOT_FOUND = "INSPECT_NOT_FOUND";
    public static final String ERR_INVALID = "INSPECT_INVALID";
    public static final String ERR_CONFLICT = "INSPECT_CONFLICT";
    public static final String ERR_UNSUPPORTED = "INSPECT_UNSUPPORTED";

    private InspectConstants() {
    }
}
