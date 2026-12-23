package com.example.spike.sla.api;

import java.time.Instant;
import java.util.List;

/** SLA dashboard aggregation (SLA-06), tenant-scoped.
 *  {@code scanTruncated}: the DB scan cap was hit, so KPIs cover the
 *  capped (newest-first) subset only and must not read as exact (AG-3). */
public record SlaDashboardView(String tenantId, Instant generatedAt, int atRiskWithinHours,
                               Kpis kpis, List<ByDefinition> byDefinition,
                               List<ByScope> byScope, List<AtRisk> atRisk,
                               List<RecentBreach> recentBreaches,
                               boolean scanTruncated) {

    public record Kpis(long total, long active, long suspended, long completed,
                       long breached, long atRisk, double breachRatePercent) {
    }

    public record ByDefinition(String definitionKey, long total, long active, long suspended,
                               long completed, long breached, long atRisk) {
    }

    public record ByScope(String scopeType, long total, long active, long suspended,
                          long completed, long breached, long atRisk) {
    }

    /** dueKind is REACTION or COMPLETION; minutesRemaining is negative when overdue. */
    public record AtRisk(Long instanceId, String definitionKey, String scopeType, String scopeId,
                         String state, String dueKind, Instant dueAt, long minutesRemaining) {
    }

    public record RecentBreach(Long auditId, Long instanceId, String definitionKey,
                               String eventType, String detail, Instant createdAt) {
    }
}
