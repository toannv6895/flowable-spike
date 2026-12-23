package com.example.spike.sla.api;

import java.time.Instant;

/**
 * Public event contract of the multilevel SLA core (AG-1 wiring).
 *
 * <p>{@link EscalationActionRequested} is published inside the
 * evaluate transaction and consumed after commit by
 * {@code MlEscalationActionListener}: NOTIFY is executed through the
 * platform notification module (email queue) plus unified audit;
 * REASSIGN/RESOLVE are re-published as
 * {@link AssignmentActionRequested} for the Work/assignment side to
 * consume — that consumer lives outside the multilevel ownership and
 * is the one remaining seam (see the listener javadoc).
 *
 * <p>Reliability (S6, design §4.4): execution is at-least-once. The
 * evaluate transaction also records a pending-signal row (keyed by
 * the dedupe tuple tenant/subject/level/scope/milestone/recipient/
 * {@code windowKey}); if the after-commit execution is lost, the
 * pending sweeper replays it. Consumers must therefore dedupe on
 * {@code dedupeKey} where present (falling back to clockId +
 * milestone + action + recipient + windowKey) and tolerate the
 * same action arriving twice after a crash between execute and
 * mark-done. {@code windowKey}/{@code dedupeKey} are null only on
 * manually published events; those are not pending-tracked.
 *
 * <p>Shape (tenant, clock, scope, milestone, occurredAt, version) is
 * outbox-ready; consumers must tolerate unknown future subtypes.
 */
public final class MlEscalationEvents {

    public static final int EVENT_VERSION = 1;

    private MlEscalationEvents() {
    }

    public sealed interface Event permits EscalationActionRequested,
            AssignmentActionRequested {
        String tenantId();

        long clockId();

        Instant occurredAt();

        default int version() {
            return EVENT_VERSION;
        }
    }

    /**
     * One deduped escalation action to execute (post-commit).
     * {@code windowKey} is the dedupe-window bucket of the evaluate
     * that created the action; {@code dedupeKey} is the
     * pending-signal key for the same tuple (null when the event
     * was not produced by evaluate).
     */
    public record EscalationActionRequested(
            String tenantId, long clockId, String subjectId, String level,
            String scopeKey, String taskId, String milestone, String action,
            String recipient, Instant occurredAt, String windowKey,
            String dedupeKey) implements Event {

    }

    /**
     * Assignment-side action (REASSIGN / RESOLVE) for Work to execute
     * against {@code taskId}. Published after commit and audited by
     * the multilevel listener. Replay is at-least-once (S6): the
     * consumer must be idempotent — reassigning to the current
     * assignee and resolving an already-gone task are no-ops — and
     * may dedupe on {@code dedupeKey} when present. Execution
     * failures propagate to the publisher (F-QA-1) so the pending
     * signal stays PENDING for replay instead of being marked DONE
     * on a failed assignment action.
     */
    public record AssignmentActionRequested(
            String tenantId, long clockId, String subjectId, String level,
            String scopeKey, String taskId, String milestone, String action,
            String recipient, Instant occurredAt, String dedupeKey)
            implements Event {

        /** Legacy constructor; no pending-signal dedupe key. */
        public AssignmentActionRequested(
                String tenantId, long clockId, String subjectId, String level,
                String scopeKey, String taskId, String milestone, String action,
                String recipient, Instant occurredAt) {
            this(tenantId, clockId, subjectId, level, scopeKey, taskId,
                    milestone, action, recipient, occurredAt, null);
        }
    }
}
