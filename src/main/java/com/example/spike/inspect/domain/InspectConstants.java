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
    public static final Set<String> STEP_ACTIONS = Set.of(
            STEP_PAUSE, STEP_RESUME, STEP_JOB);

    /** Variable marking an ad-hoc Inspect test-run instance. */
    public static final String TEST_MARKER_VARIABLE = "_inspectTestRun";

    public static final String RES_INSTANCE = "inspectInstance";
    public static final String RES_TEST = "inspectTest";

    public static final int MAX_ROWS = 500;
    public static final int MAX_VARIABLES = 200;
    public static final int MAX_VARIABLE_TEXT = 2000;

    public static final String ERR_FORBIDDEN = "INSPECT_FORBIDDEN";
    public static final String ERR_NOT_FOUND = "INSPECT_NOT_FOUND";
    public static final String ERR_INVALID = "INSPECT_INVALID";
    public static final String ERR_CONFLICT = "INSPECT_CONFLICT";
    public static final String ERR_UNSUPPORTED = "INSPECT_UNSUPPORTED";

    private InspectConstants() {
    }
}
