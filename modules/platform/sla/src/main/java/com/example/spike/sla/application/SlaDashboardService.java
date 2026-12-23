package com.example.spike.sla.application;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.spike.sla.api.SlaDashboardView;
import com.example.spike.sla.domain.AuditEventTypes;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.infrastructure.persistence.SlaAuditRepository;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * SLA-06 dashboard aggregation over the tenant's SLA instances.
 *
 * <p>Definitions: breached = reaction or completion breach flag set (any
 * state); at-risk = ACTIVE, not yet breached, whose nearest pending due
 * (reaction while unreacted, otherwise completion) is overdue or falls
 * within the at-risk window. Suspended instances are not at-risk (their
 * clock is frozen). Aggregation is in-memory over a DB-capped scan
 * (AG-3, same cap as the overview): fetch cap+1 rows so truncation is
 * detected exactly and flagged via {@code scanTruncated} instead of
 * presenting partial KPIs as exact; a reporting store is the
 * scale-out path.
 */
@Service
public class SlaDashboardService {

    public static final int DEFAULT_AT_RISK_WITHIN_HOURS = 4;
    public static final int MAX_AT_RISK_WITHIN_HOURS = 24 * 30;
    /** DB scan cap, aligned with the overview scan cap (AG-3). */
    public static final int SCAN_CAP = 10_000;
    static final int AT_RISK_LIMIT = 50;
    static final int RECENT_BREACH_LIMIT = 20;
    static final String DUE_REACTION = "REACTION";
    static final String DUE_COMPLETION = "COMPLETION";

    private final SlaInstanceRepository instanceRepository;
    private final SlaAuditRepository auditRepository;

    public SlaDashboardService(SlaInstanceRepository instanceRepository,
                               SlaAuditRepository auditRepository) {
        this.instanceRepository = instanceRepository;
        this.auditRepository = auditRepository;
    }

    @Transactional(readOnly = true)
    public SlaDashboardView dashboard(String tenantId, Integer atRiskWithinHours) {
        return dashboard(tenantId, atRiskWithinHours, Instant.now());
    }

    @Transactional(readOnly = true)
    public SlaDashboardView dashboard(String tenantId, Integer atRiskWithinHours, Instant now) {
        int windowHours = atRiskWithinHours == null
                ? DEFAULT_AT_RISK_WITHIN_HOURS
                : Math.max(0, Math.min(MAX_AT_RISK_WITHIN_HOURS, atRiskWithinHours));
        Instant riskHorizon = now.plus(Duration.ofHours(windowHours));
        List<SlaInstanceEntity> scanned = instanceRepository
                .findByTenantIdOrderByIdDesc(tenantId,
                        PageRequest.of(0, SCAN_CAP + 1));
        boolean scanTruncated = scanned.size() > SCAN_CAP;
        List<SlaInstanceEntity> instances = scanTruncated
                ? scanned.subList(0, SCAN_CAP) : scanned;

        Counts total = new Counts();
        Map<String, Counts> byDefinition = new LinkedHashMap<>();
        Map<String, Counts> byScope = new LinkedHashMap<>();
        List<SlaDashboardView.AtRisk> atRisk = new ArrayList<>();
        Map<Long, String> definitionKeyByInstance = new LinkedHashMap<>();

        for (SlaInstanceEntity instance : instances) {
            definitionKeyByInstance.put(instance.getId(), instance.getDefinitionKey());
            boolean breached = instance.isReactionBreached() || instance.isCompletionBreached();
            SlaDashboardView.AtRisk risk = atRiskOf(instance, breached, now, riskHorizon);
            total.add(instance, breached, risk != null);
            byDefinition.computeIfAbsent(instance.getDefinitionKey(), k -> new Counts())
                    .add(instance, breached, risk != null);
            byScope.computeIfAbsent(instance.getScopeType(), k -> new Counts())
                    .add(instance, breached, risk != null);
            if (risk != null) {
                atRisk.add(risk);
            }
        }
        atRisk.sort(Comparator.comparing(SlaDashboardView.AtRisk::dueAt));

        List<SlaDashboardView.RecentBreach> recentBreaches = auditRepository
                .findByTenantIdAndEventTypeInOrderByIdDesc(tenantId,
                        List.of(AuditEventTypes.REACTION_BREACHED, AuditEventTypes.COMPLETION_BREACHED),
                        PageRequest.of(0, RECENT_BREACH_LIMIT))
                .stream()
                .map(e -> new SlaDashboardView.RecentBreach(e.getId(), e.getSlaInstanceId(),
                        definitionKeyByInstance.get(e.getSlaInstanceId()), e.getEventType(),
                        e.getDetail(), e.getCreatedAt()))
                .toList();

        double breachRate = total.total == 0 ? 0.0
                : Math.round(total.breached * 1000.0 / total.total) / 10.0;
        return new SlaDashboardView(tenantId, now, windowHours,
                new SlaDashboardView.Kpis(total.total, total.active, total.suspended,
                        total.completed, total.breached, total.atRisk, breachRate),
                byDefinition.entrySet().stream()
                        .map(e -> new SlaDashboardView.ByDefinition(e.getKey(), e.getValue().total,
                                e.getValue().active, e.getValue().suspended, e.getValue().completed,
                                e.getValue().breached, e.getValue().atRisk))
                        .sorted(Comparator.comparingLong(SlaDashboardView.ByDefinition::breached)
                                .reversed()
                                .thenComparing(SlaDashboardView.ByDefinition::definitionKey))
                        .toList(),
                byScope.entrySet().stream()
                        .map(e -> new SlaDashboardView.ByScope(e.getKey(), e.getValue().total,
                                e.getValue().active, e.getValue().suspended, e.getValue().completed,
                                e.getValue().breached, e.getValue().atRisk))
                        .sorted(Comparator.comparing(SlaDashboardView.ByScope::scopeType))
                        .toList(),
                atRisk.stream().limit(AT_RISK_LIMIT).toList(),
                recentBreaches, scanTruncated);
    }

    private SlaDashboardView.AtRisk atRiskOf(SlaInstanceEntity instance, boolean breached,
                                             Instant now, Instant riskHorizon) {
        if (breached || !InstanceStates.ACTIVE.equals(instance.getState())) {
            return null;
        }
        Instant dueAt = null;
        String dueKind = null;
        if (instance.getReactionDue() != null && instance.getReactionActual() == null) {
            dueAt = instance.getReactionDue();
            dueKind = DUE_REACTION;
        }
        if (instance.getCompletionDue() != null
                && (dueAt == null || instance.getCompletionDue().isBefore(dueAt))) {
            dueAt = instance.getCompletionDue();
            dueKind = DUE_COMPLETION;
        }
        if (dueAt == null || dueAt.isAfter(riskHorizon)) {
            return null;
        }
        return new SlaDashboardView.AtRisk(instance.getId(), instance.getDefinitionKey(),
                instance.getScopeType(), instance.getScopeId(), instance.getState(), dueKind,
                dueAt, Duration.between(now, dueAt).toMinutes());
    }

    private static final class Counts {
        long total;
        long active;
        long suspended;
        long completed;
        long breached;
        long atRisk;

        void add(SlaInstanceEntity instance, boolean isBreached, boolean isAtRisk) {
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
}
