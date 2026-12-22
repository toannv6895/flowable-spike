package com.example.spike.sla.multilevel.events;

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
 * <p>Shape (tenant, clock, scope, milestone, occurredAt, version) is
 * outbox-ready; consumers must tolerate unknown future subtypes and
 * must dedupe on (clockId, milestone, action, recipient).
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

    /** One deduped escalation action to execute (post-commit). */
    public record EscalationActionRequested(
            String tenantId, long clockId, String subjectId, String level,
            String scopeKey, String taskId, String milestone, String action,
            String recipient, Instant occurredAt) implements Event {
    }

    /**
     * Assignment-side action (REASSIGN / RESOLVE) for Work to execute
     * against {@code taskId}. Published after commit; until Work adds
     * its listener the request is still written to unified audit by
     * the multilevel listener, so nothing is silently dropped.
     */
    public record AssignmentActionRequested(
            String tenantId, long clockId, String subjectId, String level,
            String scopeKey, String taskId, String milestone, String action,
            String recipient, Instant occurredAt) implements Event {
    }
}
