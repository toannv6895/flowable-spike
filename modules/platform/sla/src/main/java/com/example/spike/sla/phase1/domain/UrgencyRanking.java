package com.example.spike.sla.phase1.domain;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * Queue ranking rule shared by the Work inbox {@code sort=urgency}
 * and Get Next Work (own-decision; tie-break order from
 * sla-implementation-plan-2026-12-22.md §1.3: saturated urgency is
 * broken by nearest case deadline, then impact, then age).
 *
 * <p>Order: active before suspended before completed; urgency
 * descending; case deadline ascending (no case deadline last);
 * impact descending (the Work task priority, the only impact signal
 * the data carries today — labelled as such, never invented);
 * oldest first (age); then task id for a stable total order.
 *
 * <p>{@link #reason()} is the human/machine explanation shown next
 * to the row: every key that decided the position is present, so a
 * saturated 100/100 queue still explains itself instead of looking
 * arbitrary.
 */
public record UrgencyRanking(String taskId, int tier, int urgency,
                             List<UrgencyScorer.Component> breakdown,
                             Instant caseDeadline, Instant nearestDue,
                             int impact, Instant createdAt) {

    public static final int TIER_ACTIVE = 0;
    public static final int TIER_SUSPENDED = 1;
    public static final int TIER_COMPLETED = 2;

    public static final Comparator<UrgencyRanking> ORDER = Comparator
            .comparingInt(UrgencyRanking::tier)
            .thenComparing(Comparator.comparingInt(
                    UrgencyRanking::urgency).reversed())
            .thenComparing(UrgencyRanking::caseDeadline,
                    Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(Comparator.comparingInt(
                    UrgencyRanking::impact).reversed())
            .thenComparing(UrgencyRanking::createdAt,
                    Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(UrgencyRanking::taskId,
                    Comparator.nullsLast(Comparator.naturalOrder()));

    /** Compact ranking explanation, e.g. for the inbox row. */
    public String reason() {
        StringBuilder out = new StringBuilder("urgency=").append(urgency);
        if (breakdown != null && !breakdown.isEmpty()) {
            out.append(" [");
            for (int i = 0; i < breakdown.size(); i++) {
                if (i > 0) {
                    out.append(", ");
                }
                UrgencyScorer.Component c = breakdown.get(i);
                out.append(c.code()).append(" +").append(c.points());
            }
            out.append(']');
        }
        out.append("; caseDeadline=")
                .append(caseDeadline == null ? "none" : caseDeadline);
        out.append("; impact=").append(impact);
        out.append("; createdAt=")
                .append(createdAt == null ? "unknown" : createdAt);
        if (tier == TIER_SUSPENDED) {
            out.append("; suspended (clock frozen, sorts last)");
        } else if (tier == TIER_COMPLETED) {
            out.append("; completed");
        }
        return out.toString();
    }
}
