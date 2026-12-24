package com.example.spike.sla.phase1.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.example.spike.sla.domain.InstanceStates;

/**
 * Cumulative urgency score 0..100 (own-decision; mechanism learned
 * from Pega urgency in sla-comparison-research-2026-12-22.md, formula
 * is ours, not copied). Derived read-only from instance state — the
 * core runtime and task priority are untouched; the score only orders
 * the inbox/overview so the most urgent work surfaces first.
 *
 * <p>Components accumulate and every point is explained in the
 * breakdown: completion overdue/breached, reaction overdue/breached,
 * proximity to the nearest pending due inside the at-risk window, and
 * escalation steps already fired. Suspended instances keep their
 * score but sort after active ones (their clock is frozen);
 * completed instances are excluded from the inbox by the caller.
 */
public final class UrgencyScorer {

    public static final int POINTS_COMPLETION_OVERDUE = 40;
    public static final int POINTS_REACTION_OVERDUE = 25;
    public static final int POINTS_PROXIMITY_MAX = 30;
    public static final int POINTS_PER_FIRED_ESCALATION = 5;
    public static final int POINTS_FIRED_ESCALATION_MAX = 20;

    public static final String CODE_COMPLETION_OVERDUE =
            "COMPLETION_OVERDUE";
    public static final String CODE_REACTION_OVERDUE = "REACTION_OVERDUE";
    public static final String CODE_DUE_PROXIMITY = "DUE_PROXIMITY";
    public static final String CODE_ESCALATIONS_FIRED =
            "ESCALATIONS_FIRED";
    /** Paired multilevel clock urgency floor (slice A unify). */
    public static final String CODE_ML_CLOCK_URGENCY =
            "ML_CLOCK_URGENCY";

    /** Immutable scoring input; decoupled from the JPA entity. */
    public record Snapshot(String state, Instant reactionDue,
                           Instant reactionActual, boolean reactionBreached,
                           Instant completionDue, Instant completionActual,
                           boolean completionBreached,
                           int firedEscalationCount) {
    }

    public record Component(String code, int points) {
    }

    public record Score(int total, List<Component> breakdown,
                        Instant nearestDue, Long minutesRemaining,
                        boolean overdue) {
    }

    private UrgencyScorer() {
    }

    public static Score score(Snapshot snapshot, Instant now,
                              Duration atRiskWindow) {
        return score(snapshot, now, atRiskWindow, 0);
    }

    /**
     * Score floored at the paired multilevel clock's stored urgency
     * (milestone boosts): one ranking number for both systems. The
     * floor only ever raises the score and is explained as its own
     * breakdown component; the derived components stay visible.
     */
    public static Score score(Snapshot snapshot, Instant now,
                              Duration atRiskWindow, int mlUrgency) {
        List<Component> breakdown = new ArrayList<>();
        boolean completionOverdue = snapshot.completionBreached()
                || (snapshot.completionDue() != null
                        && snapshot.completionActual() == null
                        && snapshot.completionDue().isBefore(now));
        boolean reactionOverdue = snapshot.reactionBreached()
                || (snapshot.reactionDue() != null
                        && snapshot.reactionActual() == null
                        && snapshot.reactionDue().isBefore(now));
        if (completionOverdue) {
            breakdown.add(new Component(CODE_COMPLETION_OVERDUE,
                    POINTS_COMPLETION_OVERDUE));
        }
        if (reactionOverdue) {
            breakdown.add(new Component(CODE_REACTION_OVERDUE,
                    POINTS_REACTION_OVERDUE));
        }

        Instant nearestDue = nearestPendingDue(snapshot);
        Long minutesRemaining = nearestDue == null ? null
                : Duration.between(now, nearestDue).toMinutes();
        if (!completionOverdue && !reactionOverdue
                && nearestDue != null && atRiskWindow != null
                && !atRiskWindow.isNegative()
                && !atRiskWindow.isZero()) {
            long windowMinutes = Math.max(1, atRiskWindow.toMinutes());
            long remaining = Math.max(0, minutesRemaining);
            if (remaining <= windowMinutes) {
                // At least 1 point inside the window so an at-risk
                // row never reads as zero urgency.
                int proximity = 1 + (int) Math.round(
                        (POINTS_PROXIMITY_MAX - 1)
                                * (1.0 - (double) remaining
                                        / windowMinutes));
                if (proximity > 0) {
                    breakdown.add(new Component(CODE_DUE_PROXIMITY,
                            proximity));
                }
            }
        }

        int firedPoints = Math.min(POINTS_FIRED_ESCALATION_MAX,
                Math.max(0, snapshot.firedEscalationCount())
                        * POINTS_PER_FIRED_ESCALATION);
        if (firedPoints > 0) {
            breakdown.add(new Component(CODE_ESCALATIONS_FIRED,
                    firedPoints));
        }

        int derived = Math.min(Phase1Constants.URGENCY_CAP,
                breakdown.stream().mapToInt(Component::points).sum());
        int floor = com.example.spike.sla.api.MlConstants.clampUrgency(mlUrgency);
        int total = Math.max(derived, floor);
        if (floor > derived) {
            breakdown.add(new Component(CODE_ML_CLOCK_URGENCY, floor));
        }
        return new Score(total, List.copyOf(breakdown), nearestDue,
                minutesRemaining, completionOverdue || reactionOverdue);
    }

    /** Inbox order: active before suspended, urgency desc, due asc. */
    public static Comparator<InboxEntry> inboxOrder() {
        return Comparator
                .comparingInt((InboxEntry e) ->
                        InstanceStates.SUSPENDED.equals(e.state()) ? 1 : 0)
                .thenComparing(Comparator.comparingInt(
                        (InboxEntry e) -> e.score().total()).reversed())
                .thenComparing(e -> e.score().nearestDue(),
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparingLong(InboxEntry::instanceId);
    }

    /** One scored inbox row (identity + score), pre-view mapping. */
    public record InboxEntry(long instanceId, String definitionKey,
                             String scopeType, String scopeId,
                             String taskId, String state, Score score) {
    }

    private static Instant nearestPendingDue(Snapshot snapshot) {
        Instant nearest = null;
        if (snapshot.reactionDue() != null
                && snapshot.reactionActual() == null) {
            nearest = snapshot.reactionDue();
        }
        if (snapshot.completionDue() != null
                && snapshot.completionActual() == null
                && (nearest == null
                        || snapshot.completionDue().isBefore(nearest))) {
            nearest = snapshot.completionDue();
        }
        return nearest;
    }
}
