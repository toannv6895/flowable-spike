package com.example.spike.sla.phase1.application;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.platform.audit.quickwit.AuditSearchService;
import com.example.spike.sla.api.SlaDashboardView;
import com.example.spike.sla.application.SlaDashboardService;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.domain.ErrorCodes;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.domain.SlaException;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import com.example.spike.sla.phase1.api.SlaPhase1Views;
import com.example.spike.sla.phase1.domain.Phase1Constants;
import com.example.spike.sla.phase1.domain.UrgencyScorer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Phase-1 read model: urgency inbox + overview over existing data.
 * The tenant's instances are loaded exactly once per call and the
 * dashboard KPIs/at-risk, urgency inbox and percentiles are all
 * computed from that single load (review M4; the previous version
 * loaded them twice, once inside {@code SlaDashboardService}).
 * Dashboard semantics mirror {@code SlaDashboardService} — a
 * regression test asserts both produce the same view on the same
 * data, so the two cannot silently drift.
 *
 * <p>Recent events read the unified audit through
 * {@link AuditSearchService} (Quickwit projection with PostgreSQL
 * fallback, tenant enforced there). Audit is secondary: if it throws,
 * the overview still returns KPIs/inbox with the audit part degraded
 * instead of failing the whole panel. Nothing is written; the SLA
 * core runtime is not touched.
 *
 * <p>Architect note: {@code AuditSearchService} currently lives in
 * {@code platform.audit.quickwit}; when the platform audit module
 * gains a public {@code api} package this import moves there without
 * contract change.
 */
@Service
public class SlaOverviewService {

    private static final Logger LOG =
            LoggerFactory.getLogger(SlaOverviewService.class);

    static final String AUDIT_RESOURCE_TYPE = "slaInstance";
    private static final String DUE_REACTION = "REACTION";
    private static final String DUE_COMPLETION = "COMPLETION";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final SlaInstanceRepository instanceRepository;
    private final SlaAuditRepository auditRepository;
    private final AuditSearchService auditSearchService;

    public SlaOverviewService(SlaInstanceRepository instanceRepository,
                              SlaAuditRepository auditRepository,
                              AuditSearchService auditSearchService) {
        this.instanceRepository = instanceRepository;
        this.auditRepository = auditRepository;
        this.auditSearchService = auditSearchService;
    }

    @Transactional(readOnly = true)
    public SlaPhase1Views.UrgencyInbox urgencyInbox(String tenantId,
                                                    Integer atRiskWithinHours,
                                                    Integer limit) {
        return urgencyInbox(tenantId, atRiskWithinHours, limit,
                Instant.now());
    }

    @Transactional(readOnly = true)
    public SlaPhase1Views.UrgencyInbox urgencyInbox(String tenantId,
                                                    Integer atRiskWithinHours,
                                                    Integer limit,
                                                    Instant now) {
        int windowHours = validateWindow(atRiskWithinHours);
        int cappedLimit = validateLimit(limit);
        List<Scored> scored = scoredInbox(
                instanceRepository.findByTenantIdOrderByIdDesc(tenantId),
                windowHours, now);
        List<SlaPhase1Views.InboxItem> items = scored.stream()
                .limit(cappedLimit).map(SlaOverviewService::toInboxItem)
                .toList();
        return new SlaPhase1Views.UrgencyInbox(tenantId, now, windowHours,
                cappedLimit, scored.size() > cappedLimit, items);
    }

    @Transactional(readOnly = true)
    public SlaPhase1Views.Overview overview(String tenantId,
                                            Integer atRiskWithinHours) {
        return overview(tenantId, atRiskWithinHours, Instant.now());
    }

    @Transactional(readOnly = true)
    public SlaPhase1Views.Overview overview(String tenantId,
                                            Integer atRiskWithinHours,
                                            Instant now) {
        int windowHours = validateWindow(atRiskWithinHours);
        // Single instance load for dashboard + inbox + percentiles.
        List<SlaInstanceEntity> instances =
                instanceRepository.findByTenantIdOrderByIdDesc(tenantId);
        SlaDashboardView dashboard = dashboardOf(tenantId, instances,
                windowHours, now);
        List<Scored> scored = scoredInbox(instances, windowHours, now);

        AuditPart audit = auditPart(tenantId);

        return new SlaPhase1Views.Overview(tenantId, now, dashboard,
                scored.stream()
                        .limit(Phase1Constants.DEFAULT_INBOX_LIMIT)
                        .map(SlaOverviewService::toInboxItem).toList(),
                scored.size() > Phase1Constants.DEFAULT_INBOX_LIMIT,
                percentiles(instances, true),
                percentiles(instances, false),
                audit.source(), audit.degraded(), audit.hasMore(),
                audit.freshness(), audit.events());
    }

    /** Audit slice of the overview; failure degrades, never sinks KPIs. */
    private record AuditPart(String source, boolean degraded,
                             boolean hasMore, String freshness,
                             List<SlaPhase1Views.AuditEvent> events) {
    }

    private AuditPart auditPart(String tenantId) {
        try {
            AuditSearchService.SearchResult audit =
                    auditSearchService.search(tenantId,
                            new AuditSearchService.Filters(null, null, null,
                                    AUDIT_RESOURCE_TYPE, null, null, null,
                                    null, null,
                                    Phase1Constants.RECENT_AUDIT_LIMIT, 0));
            String freshness = Phase1Constants.AUDIT_SOURCE_QUICKWIT
                    .equals(audit.source())
                    ? Phase1Constants.AUDIT_FRESHNESS_PROJECTION
                    : Phase1Constants.AUDIT_FRESHNESS_LIVE;
            return new AuditPart(audit.source(), audit.degraded(),
                    audit.hasMore(), freshness,
                    audit.items().stream()
                            .map(SlaOverviewService::toAuditEvent)
                            .toList());
        } catch (RuntimeException e) {
            LOG.warn("SLA overview audit part degraded for tenant {}: {}",
                    tenantId, e.getMessage());
            return new AuditPart(
                    Phase1Constants.AUDIT_SOURCE_UNAVAILABLE, true, false,
                    Phase1Constants.AUDIT_FRESHNESS_UNAVAILABLE, List.of());
        }
    }

    /**
     * Dashboard view with {@code SlaDashboardService} semantics,
     * computed from the already-loaded instances.
     */
    private SlaDashboardView dashboardOf(String tenantId,
                                         List<SlaInstanceEntity> instances,
                                         int windowHours, Instant now) {
        Instant riskHorizon = now.plus(Duration.ofHours(windowHours));
        Counts total = new Counts();
        Map<String, Counts> byDefinition = new LinkedHashMap<>();
        Map<String, Counts> byScope = new LinkedHashMap<>();
        List<SlaDashboardView.AtRisk> atRisk = new ArrayList<>();
        Map<Long, String> definitionKeyByInstance = new LinkedHashMap<>();

        for (SlaInstanceEntity instance : instances) {
            definitionKeyByInstance.put(instance.getId(),
                    instance.getDefinitionKey());
            boolean breached = instance.isReactionBreached()
                    || instance.isCompletionBreached();
            SlaDashboardView.AtRisk risk = atRiskOf(instance, breached,
                    now, riskHorizon);
            total.add(instance, breached, risk != null);
            byDefinition.computeIfAbsent(instance.getDefinitionKey(),
                    k -> new Counts())
                    .add(instance, breached, risk != null);
            byScope.computeIfAbsent(instance.getScopeType(),
                    k -> new Counts())
                    .add(instance, breached, risk != null);
            if (risk != null) {
                atRisk.add(risk);
            }
        }
        atRisk.sort(Comparator.comparing(SlaDashboardView.AtRisk::dueAt));

        List<SlaDashboardView.RecentBreach> recentBreaches = auditRepository
                .findByTenantIdAndEventTypeInOrderByIdDesc(tenantId,
                        List.of(AuditEventTypes.REACTION_BREACHED,
                                AuditEventTypes.COMPLETION_BREACHED))
                .stream()
                .limit(Phase1Constants.RECENT_BREACH_LIMIT)
                .map(e -> new SlaDashboardView.RecentBreach(e.getId(),
                        e.getSlaInstanceId(),
                        definitionKeyByInstance.get(e.getSlaInstanceId()),
                        e.getEventType(), e.getDetail(), e.getCreatedAt()))
                .toList();

        double breachRate = total.total == 0 ? 0.0
                : Math.round(total.breached * 1000.0 / total.total) / 10.0;
        return new SlaDashboardView(tenantId, now, windowHours,
                new SlaDashboardView.Kpis(total.total, total.active,
                        total.suspended, total.completed, total.breached,
                        total.atRisk, breachRate),
                byDefinition.entrySet().stream()
                        .map(e -> new SlaDashboardView.ByDefinition(
                                e.getKey(), e.getValue().total,
                                e.getValue().active, e.getValue().suspended,
                                e.getValue().completed, e.getValue().breached,
                                e.getValue().atRisk))
                        .sorted(Comparator
                                .comparingLong(
                                        SlaDashboardView.ByDefinition::breached)
                                .reversed()
                                .thenComparing(
                                        SlaDashboardView.ByDefinition::definitionKey))
                        .toList(),
                byScope.entrySet().stream()
                        .map(e -> new SlaDashboardView.ByScope(e.getKey(),
                                e.getValue().total, e.getValue().active,
                                e.getValue().suspended, e.getValue().completed,
                                e.getValue().breached, e.getValue().atRisk))
                        .sorted(Comparator.comparing(
                                SlaDashboardView.ByScope::scopeType))
                        .toList(),
                atRisk.stream().limit(Phase1Constants.AT_RISK_LIMIT)
                        .toList(),
                recentBreaches);
    }

    private static SlaDashboardView.AtRisk atRiskOf(
            SlaInstanceEntity instance, boolean breached, Instant now,
            Instant riskHorizon) {
        if (breached || !InstanceStates.ACTIVE.equals(instance.getState())) {
            return null;
        }
        Instant dueAt = null;
        String dueKind = null;
        if (instance.getReactionDue() != null
                && instance.getReactionActual() == null) {
            dueAt = instance.getReactionDue();
            dueKind = DUE_REACTION;
        }
        if (instance.getCompletionDue() != null
                && (dueAt == null
                        || instance.getCompletionDue().isBefore(dueAt))) {
            dueAt = instance.getCompletionDue();
            dueKind = DUE_COMPLETION;
        }
        if (dueAt == null || dueAt.isAfter(riskHorizon)) {
            return null;
        }
        return new SlaDashboardView.AtRisk(instance.getId(),
                instance.getDefinitionKey(), instance.getScopeType(),
                instance.getScopeId(), instance.getState(), dueKind,
                dueAt, Duration.between(now, dueAt).toMinutes());
    }

    private static final class Counts {
        long total;
        long active;
        long suspended;
        long completed;
        long breached;
        long atRisk;

        void add(SlaInstanceEntity instance, boolean isBreached,
                 boolean isAtRisk) {
            total++;
            switch (instance.getState()) {
                case InstanceStates.ACTIVE -> active++;
                case InstanceStates.SUSPENDED -> suspended++;
                case InstanceStates.COMPLETED -> completed++;
                default -> { /* unknown state counts toward total only */ }
            }
            if (isBreached) {
                breached++;
            }
            if (isAtRisk) {
                atRisk++;
            }
        }
    }

    /** Scored inbox row keeping the entity for display fields. */
    private record Scored(SlaInstanceEntity instance,
                          UrgencyScorer.Score score) {
    }

    private List<Scored> scoredInbox(List<SlaInstanceEntity> instances,
                                     int windowHours, Instant now) {
        Duration window = Duration.ofHours(windowHours);
        List<Scored> scored = new ArrayList<>();
        for (SlaInstanceEntity instance : instances) {
            if (InstanceStates.COMPLETED.equals(instance.getState())) {
                continue;
            }
            scored.add(new Scored(instance, UrgencyScorer.score(
                    snapshotOf(instance), now, window)));
        }
        scored.sort(Comparator
                .comparing((Scored s) -> InstanceStates.SUSPENDED
                        .equals(s.instance().getState()))
                .thenComparing(Comparator.comparingInt(
                        (Scored s) -> s.score().total()).reversed())
                .thenComparing(s -> s.score().nearestDue(),
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparingLong(s -> s.instance().getId()));
        return scored;
    }

    static UrgencyScorer.Snapshot snapshotOf(SlaInstanceEntity instance) {
        return new UrgencyScorer.Snapshot(instance.getState(),
                instance.getReactionDue(), instance.getReactionActual(),
                instance.isReactionBreached(), instance.getCompletionDue(),
                instance.getCompletionActual(),
                instance.isCompletionBreached(),
                firedEscalationCount(instance.getFiredEscalationStepIds()));
    }

    /** Fired step ids are stored comma-separated by the core runtime. */
    static int firedEscalationCount(String firedStepIds) {
        if (firedStepIds == null || firedStepIds.isBlank()) {
            return 0;
        }
        int count = 0;
        for (String id : firedStepIds.split(",")) {
            if (!id.isBlank()) {
                count++;
            }
        }
        return count;
    }

    private static SlaPhase1Views.InboxItem toInboxItem(Scored scored) {
        SlaInstanceEntity instance = scored.instance();
        UrgencyScorer.Score score = scored.score();
        String assignee = instance.getLastAssignee() != null
                && !instance.getLastAssignee().isBlank()
                ? instance.getLastAssignee()
                : instance.getInitialAssignee();
        return new SlaPhase1Views.InboxItem(instance.getId(),
                instance.getDefinitionKey(),
                definitionNameOf(instance), assignee,
                instance.getScopeType(), instance.getScopeId(),
                instance.getTaskId(), instance.getState(), score.total(),
                score.breakdown().stream()
                        .map(c -> new SlaPhase1Views.UrgencyComponent(
                                c.code(), c.points()))
                        .toList(),
                score.nearestDue(), score.minutesRemaining(),
                score.overdue());
    }

    /**
     * Human definition name from the instance snapshot, so the UI never
     * has to render the raw definition key (review M3). Null when the
     * snapshot carries no name; the client then shows the scope label.
     */
    static String definitionNameOf(SlaInstanceEntity instance) {
        String snapshot = instance.getDefinitionSnapshot();
        if (snapshot == null || snapshot.isBlank()) {
            return null;
        }
        try {
            JsonNode name = MAPPER.readTree(snapshot).get("name");
            if (name != null && name.isString()
                    && !name.asString().isBlank()) {
                return name.asString().trim();
            }
        } catch (RuntimeException e) {
            LOG.debug("Unparseable SLA definition snapshot for instance {}",
                    instance.getId());
        }
        return null;
    }

    private static SlaPhase1Views.DurationPercentiles percentiles(
            List<SlaInstanceEntity> instances, boolean reaction) {
        List<Long> minutes = new ArrayList<>();
        for (SlaInstanceEntity instance : instances) {
            Instant actual = reaction ? instance.getReactionActual()
                    : instance.getCompletionActual();
            if (actual != null && instance.getCreatedAt() != null
                    && !actual.isBefore(instance.getCreatedAt())) {
                minutes.add(Duration.between(instance.getCreatedAt(),
                        actual).toMinutes());
            }
        }
        minutes.sort(Long::compareTo);
        return new SlaPhase1Views.DurationPercentiles(minutes.size(),
                percentile(minutes, 50), percentile(minutes, 95));
    }

    private static Long percentile(List<Long> sorted, int percent) {
        if (sorted.isEmpty()) {
            return null;
        }
        int index = (int) Math.ceil(percent / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index)));
    }

    private static SlaPhase1Views.AuditEvent toAuditEvent(
            Map<String, Object> item) {
        return new SlaPhase1Views.AuditEvent(text(item.get("action")),
                text(item.get("outcome")), text(item.get("resourceId")),
                text(item.get("detail")), text(item.get("occurredAt")));
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /**
     * Fail-closed parameter contract (review minor / CLOSE 5): values
     * outside the documented range are 422, never silently clamped.
     */
    private static int validateWindow(Integer atRiskWithinHours) {
        if (atRiskWithinHours == null) {
            return SlaDashboardService.DEFAULT_AT_RISK_WITHIN_HOURS;
        }
        if (atRiskWithinHours < 0 || atRiskWithinHours
                > SlaDashboardService.MAX_AT_RISK_WITHIN_HOURS) {
            throw new SlaException(ErrorCodes.DEFINITION_INVALID, 422,
                    "atRiskWithinHours must be 0.."
                            + SlaDashboardService.MAX_AT_RISK_WITHIN_HOURS);
        }
        return atRiskWithinHours;
    }

    private static int validateLimit(Integer limit) {
        if (limit == null) {
            return Phase1Constants.DEFAULT_INBOX_LIMIT;
        }
        if (limit < 1 || limit > Phase1Constants.MAX_INBOX_LIMIT) {
            throw new SlaException(ErrorCodes.DEFINITION_INVALID, 422,
                    "limit must be 1.." + Phase1Constants.MAX_INBOX_LIMIT);
        }
        return limit;
    }
}
