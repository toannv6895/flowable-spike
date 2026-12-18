package com.example.spike.sla.application;

import java.time.Duration;
import java.time.Instant;

import com.example.spike.sla.api.SlaSummaryView;
import com.example.spike.sla.domain.IndicatorStatuses;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import org.springframework.stereotype.Component;

/**
 * Derives the Work-list SLA indicator from an SLA instance.
 *
 * <p>Status rule (first match wins):
 * <ol>
 *   <li>{@code breached} — a breach flag is recorded, or an ACTIVE instance
 *       is already past its pending due (timer may not have fired yet);</li>
 *   <li>{@code completed} — instance state COMPLETED;</li>
 *   <li>{@code suspended} — instance state SUSPENDED (clock frozen);</li>
 *   <li>{@code atRisk} — ACTIVE and the pending due is within 4 hours
 *       <em>or</em> at most 25% of the createdAt→dueAt window remains;</li>
 *   <li>{@code onTrack} — everything else, including no pending due.</li>
 * </ol>
 * Pending due is the reaction due while unreacted, otherwise the
 * completion due. {@code minutesRemaining} is measured from now, except
 * while suspended where it is frozen at {@code suspendedAt} because the
 * due shifts by the suspended duration on resume.
 */
@Component
public class SlaSummaryService {

    static final Duration AT_RISK_WINDOW = Duration.ofHours(4);
    static final double AT_RISK_REMAINING_FRACTION = 0.25;

    public SlaSummaryView summarize(SlaInstanceEntity instance) {
        return summarize(instance, Instant.now());
    }

    public SlaSummaryView summarize(SlaInstanceEntity instance, Instant now) {
        Instant dueAt = pendingDue(instance);
        boolean suspended = InstanceStates.SUSPENDED.equals(instance.getState());
        Instant measuredFrom = suspended && instance.getSuspendedAt() != null
                ? instance.getSuspendedAt() : now;
        Long minutesRemaining = dueAt == null ? null
                : Math.floorDiv(Duration.between(measuredFrom, dueAt).getSeconds(), 60);
        boolean breached = instance.isCompletionBreached() || instance.isReactionBreached()
                || InstanceStates.ACTIVE.equals(instance.getState())
                        && dueAt != null && now.isAfter(dueAt);
        long suspendedTotal = instance.getSuspendedTotalSeconds()
                + (suspended && instance.getSuspendedAt() != null
                        ? Math.max(0, Duration.between(instance.getSuspendedAt(), now).getSeconds())
                        : 0);
        return new SlaSummaryView(instance.getState(),
                status(instance, breached, dueAt, now),
                instance.getDefinitionKey(), instance.getDefinitionVersion(),
                iso(instance.getCompletionDue()), iso(instance.getReactionDue()),
                iso(dueAt), minutesRemaining, breached, instance.getTimezone(),
                iso(instance.getSuspendedAt()), suspendedTotal);
    }

    private String status(SlaInstanceEntity instance, boolean breached, Instant dueAt, Instant now) {
        if (breached) {
            return IndicatorStatuses.BREACHED;
        }
        if (InstanceStates.COMPLETED.equals(instance.getState())) {
            return IndicatorStatuses.COMPLETED;
        }
        if (InstanceStates.SUSPENDED.equals(instance.getState())) {
            return IndicatorStatuses.SUSPENDED;
        }
        if (dueAt != null && isAtRisk(instance, dueAt, now)) {
            return IndicatorStatuses.AT_RISK;
        }
        return IndicatorStatuses.ON_TRACK;
    }

    private boolean isAtRisk(SlaInstanceEntity instance, Instant dueAt, Instant now) {
        Duration remaining = Duration.between(now, dueAt);
        if (remaining.compareTo(AT_RISK_WINDOW) <= 0) {
            return true;
        }
        if (instance.getCreatedAt() == null) {
            return false;
        }
        Duration window = Duration.between(instance.getCreatedAt(), dueAt);
        return !window.isZero() && !window.isNegative()
                && remaining.getSeconds() <= window.getSeconds() * AT_RISK_REMAINING_FRACTION;
    }

    private Instant pendingDue(SlaInstanceEntity instance) {
        return instance.getReactionDue() != null && instance.getReactionActual() == null
                ? instance.getReactionDue() : instance.getCompletionDue();
    }

    private String iso(Instant instant) {
        return instant == null ? null : instant.toString();
    }
}
