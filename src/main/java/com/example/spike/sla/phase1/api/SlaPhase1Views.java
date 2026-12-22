package com.example.spike.sla.phase1.api;

import java.time.Instant;
import java.util.List;

import com.example.spike.sla.api.SlaDashboardView;
import com.example.spike.sla.domain.SlaDefinition;
import com.example.spike.sla.phase1.domain.RepeatingEscalationTemplate;

/**
 * Public contract views for SLA phase 1. Additive endpoints only; the
 * existing {@code /api/sla/dashboard} contract is unchanged and is
 * embedded in the overview so clients keep one shape for KPIs.
 */
public final class SlaPhase1Views {

    private SlaPhase1Views() {
    }

    /**
     * Expanded repeating-escalation template (core step shape).
     * {@code deployable} is true only when every step payload already
     * satisfies the core validator; otherwise {@code missingFields}
     * lists, per step, what an editor still has to fill (review M1).
     */
    public record ExpandedTemplate(String templateKey, String dueKind,
                                   int repeatCount, boolean deployable,
                                   List<RepeatingEscalationTemplate
                                           .MissingFields> missingFields,
                                   List<SlaDefinition.EscalationStep> steps) {
    }

    public record UrgencyComponent(String code, int points) {
    }

    /**
     * One inbox row ordered by cumulative urgency. {@code definitionName}
     * is the human name from the definition snapshot (null when the
     * snapshot carries none) so clients never render the raw
     * {@code definitionKey}; {@code assignee} is the last known handler.
     */
    public record InboxItem(long instanceId, String definitionKey,
                            String definitionName, String assignee,
                            String scopeType, String scopeId, String taskId,
                            String state, int urgency,
                            List<UrgencyComponent> breakdown,
                            Instant nearestDue, Long minutesRemaining,
                            boolean overdue) {
    }

    public record UrgencyInbox(String tenantId, Instant generatedAt,
                               int atRiskWithinHours, int limit,
                               boolean hasMore,
                               List<InboxItem> items) {
    }

    /** Reaction/completion duration percentiles (minutes). */
    public record DurationPercentiles(long sampleCount, Long p50Minutes,
                                      Long p95Minutes) {
    }

    /** Recent SLA audit row via unified audit / Quickwit projection. */
    public record AuditEvent(String action, String outcome,
                             String resourceId, String detail,
                             String occurredAt) {
    }

    /**
     * Overview ("Tổng quan SLA"): dashboard KPIs/at-risk (same shape as
     * {@code /api/sla/dashboard}, computed from the same single instance
     * load as the inbox/percentiles), urgency-ordered inbox, duration
     * percentiles, and recent audit events. Audit is a secondary part:
     * when it fails the overview still returns KPIs/inbox with
     * {@code auditDegraded=true}, {@code auditSource="unavailable"} and
     * no events (review M4). {@code auditFreshness} is "live" for the
     * PostgreSQL source, "projection" for Quickwit (lag unknown, never
     * claimed live) and "unavailable" on audit failure;
     * {@code auditHasMore} passes the audit search paging through.
     */
    public record Overview(String tenantId, Instant generatedAt,
                           SlaDashboardView dashboard,
                           List<InboxItem> urgencyInbox,
                           boolean urgencyInboxHasMore,
                           DurationPercentiles reactionDuration,
                           DurationPercentiles completionDuration,
                           String auditSource, boolean auditDegraded,
                           boolean auditHasMore, String auditFreshness,
                           List<AuditEvent> recentAuditEvents) {
    }
}
