package com.example.spike.sla.api;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Public SLA contract for the Work surface (AG-2): Work reads SLA
 * summaries and urgency rankings through these DTOs only — never
 * SLA entities, repositories or scoring internals. All queries are
 * bounded by the ids the caller supplies (batch IN queries, chunked
 * internally), never a whole-tenant load (AG-3).
 *
 * <p>Urgency is the phase-1 derived score (0..100) with its
 * per-point breakdown and ranking reason; ordering is the shared
 * queue rule: active before suspended before completed, urgency
 * descending, case deadline ascending (none last), impact
 * descending, oldest first, then id.
 */
public interface SlaWorkQuery {

    /** Scope types accepted by {@link #summaryForScope}. */
    String SCOPE_CASE = "CASE";
    String SCOPE_PROCESS = "BPMN";

    /** Work-side task facts the ranking needs (no engine types). */
    record TaskRef(String taskId, String caseScopeId, int priority,
                   Instant createdAt, boolean suspended) {
    }

    /** Work-side case/process facts for instance urgency. */
    record InstanceRef(String instanceId, Instant createdAt) {
    }

    record Component(String code, int points) {
    }

    record Urgency(String id, int tier, int score,
                   List<Component> breakdown, Instant caseDeadline,
                   Instant nearestDue, int impact, Instant createdAt,
                   boolean suspended, String rankingReason) {

        public static final int TIER_ACTIVE = 0;
        public static final int TIER_SUSPENDED = 1;
        public static final int TIER_COMPLETED = 2;

        public static final Comparator<Urgency> ORDER = Comparator
                .comparingInt(Urgency::tier)
                .thenComparing(Comparator.comparingInt(Urgency::score)
                        .reversed())
                .thenComparing(Urgency::caseDeadline,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Comparator.comparingInt(Urgency::impact)
                        .reversed())
                .thenComparing(Urgency::createdAt,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Urgency::id,
                        Comparator.nullsLast(Comparator.naturalOrder()));

        /** Ranking placeholder for a completed row (score null-ish). */
        public static Urgency completed(String id, int impact,
                                        Instant createdAt) {
            return new Urgency(id, TIER_COMPLETED, -1, List.of(), null,
                    null, impact, createdAt, false, "completed");
        }
    }

    /** Latest task-scope SLA summary for a task, if any. */
    Optional<SlaSummaryView> summaryForTask(String taskId);

    /**
     * Latest SLA summary per task id (batch; tenant-filtered, a
     * blank SLA tenant reads as {@code default}).
     */
    Map<String, SlaSummaryView> summariesForTasks(String tenantId,
                                                  Collection<String> taskIds);

    /** Latest scope SLA summary; another tenant's SLA reads empty. */
    Optional<SlaSummaryView> summaryForScope(String tenantId,
                                             String scopeType,
                                             String scopeId);

    /**
     * Urgency ranking per task ref. Tasks without SLA score 0; a
     * completed SLA on a still-open task scores 0; suspended
     * task/SLA sorts in the suspended tier.
     */
    Map<String, Urgency> urgencyForTasks(String tenantId,
                                         List<TaskRef> tasks,
                                         Instant now);

    /**
     * Urgency per case/process instance: the highest-scoring open
     * SLA attached to the instance (scope, case or process link),
     * 0 when none. Bounded by the supplied refs.
     */
    Map<String, Urgency> urgencyForInstances(String tenantId,
                                             List<InstanceRef> instances,
                                             Instant now);
}
