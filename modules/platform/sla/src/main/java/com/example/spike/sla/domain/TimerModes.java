package com.example.spike.sla.domain;

/**
 * SLA timer execution modes, selected by {@code sla.timer.mode}:
 * {@code poller} (default, own sla_timer poller, Flowable async executor
 * stays off) or {@code flowable-job} (Flowable async executor on, SLA timers
 * are real Flowable timer jobs handled by a custom job handler). The
 * sla_timer table is the registry in both modes; see docs/archive/sla-status.md for
 * the migration procedure between modes.
 */
public final class TimerModes {
    public static final String POLLER = "poller";
    public static final String FLOWABLE_JOB = "flowable-job";
    /** Flowable job handler type for SLA timers. */
    public static final String JOB_HANDLER_TYPE = "sla-timer";
    public static final String JOB_CATEGORY = "sla";

    private TimerModes() {
    }

    public static boolean isFlowableJob(String mode) {
        return FLOWABLE_JOB.equals(mode);
    }

    public static String requireValid(String mode) {
        if (!POLLER.equals(mode) && !FLOWABLE_JOB.equals(mode)) {
            throw new IllegalStateException(
                    "sla.timer.mode must be '" + POLLER + "' or '" + FLOWABLE_JOB + "', was: " + mode);
        }
        return mode;
    }
}
