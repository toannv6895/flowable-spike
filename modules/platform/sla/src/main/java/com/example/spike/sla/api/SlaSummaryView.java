package com.example.spike.sla.api;

/**
 * SLA indicator summary attached to Work task / case / process rows as
 * {@code sla} (null when the row has no SLA instance). All instants are
 * ISO-8601 UTC strings or null. {@code state} is the raw instance state
 * (ACTIVE|SUSPENDED|COMPLETED); {@code status} is the derived indicator
 * (onTrack|atRisk|breached|suspended|completed, see SlaSummaryService).
 * {@code dueAt} is the nearest pending due: reaction while unreacted,
 * otherwise completion. {@code minutesRemaining} counts to {@code dueAt}
 * (negative when overdue, frozen at suspend time while suspended, null
 * when there is no pending due). {@code suspendedTotalSeconds} includes
 * the current suspension when suspended.
 */
public record SlaSummaryView(String state, String status, String definitionKey,
                             int definitionVersion, String completionDue, String reactionDue,
                             String dueAt, Long minutesRemaining, boolean breached,
                             String timezone, String suspendedAt, long suspendedTotalSeconds) {
}
