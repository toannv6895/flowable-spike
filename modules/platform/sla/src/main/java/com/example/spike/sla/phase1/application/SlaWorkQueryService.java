package com.example.spike.sla.phase1.application;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.example.spike.sla.api.SlaSummaryView;
import com.example.spike.sla.api.SlaWorkQuery;
import com.example.spike.sla.application.SlaDashboardService;
import com.example.spike.sla.application.SlaSummaryService;
import com.example.spike.sla.domain.InstanceStates;
import com.example.spike.sla.domain.ScopeTypes;
import com.example.spike.sla.api.SlaDefaults;
import com.example.spike.sla.infrastructure.persistence.SlaInstanceEntity;
import com.example.spike.sla.phase1.domain.UrgencyRanking;
import com.example.spike.sla.phase1.domain.UrgencyScorer;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Adapter behind {@link SlaWorkQuery} (AG-2): the only place Work's
 * SLA reads touch SLA persistence. Every query is bounded by the
 * caller-supplied ids (chunked IN lists) or a single-row lookup —
 * no whole-tenant loads on the Work path (AG-3).
 */
@Service
@Transactional(readOnly = true)
public class SlaWorkQueryService implements SlaWorkQuery {

    private static final int CHUNK = 200;
    private static final int INSTANCE_SCAN_CAP = 5_000;

    private final SlaSummaryService summaryService;

    @PersistenceContext
    private EntityManager entityManager;

    public SlaWorkQueryService(SlaSummaryService summaryService) {
        this.summaryService = summaryService;
    }

    @Override
    public Optional<SlaSummaryView> summaryForTask(String taskId) {
        SlaInstanceEntity instance = latest(
                "select e from SlaInstanceEntity e where e.taskId = :id "
                        + "order by e.id desc", taskId);
        if (instance == null) {
            instance = entityManager.createQuery(
                            "select e from SlaInstanceEntity e where "
                                    + "e.scopeType = :scopeType and "
                                    + "e.scopeId = :id order by e.id desc",
                            SlaInstanceEntity.class)
                    .setParameter("scopeType", ScopeTypes.TASK)
                    .setParameter("id", taskId)
                    .setMaxResults(1).getResultStream().findFirst()
                    .orElse(null);
        }
        return Optional.ofNullable(instance)
                .map(summaryService::summarize);
    }

    @Override
    public Map<String, SlaSummaryView> summariesForTasks(
            String tenantId, Collection<String> taskIds) {
        // Same resolution as summaryForTask, batched: the latest
        // taskId-linked instance wins; a task-scope instance is
        // only the fallback when no taskId link exists. One query
        // per chunk (Work list page), never one per row.
        Map<String, SlaSummaryView> byTaskId = new HashMap<>();
        Map<String, SlaSummaryView> byTaskScope = new HashMap<>();
        for (List<String> chunk : chunks(taskIds)) {
            entityManager.createQuery(
                            "select e from SlaInstanceEntity e where "
                                    + "e.taskId in :ids or "
                                    + "(e.scopeType = :taskScope and "
                                    + "e.scopeId in :ids) "
                                    + "order by e.id desc",
                            SlaInstanceEntity.class)
                    .setParameter("ids", chunk)
                    .setParameter("taskScope", ScopeTypes.TASK)
                    .getResultList().forEach(instance -> {
                        if (!tenantId.equals(
                                effectiveTenant(instance.getTenantId()))) {
                            return;
                        }
                        if (instance.getTaskId() != null
                                && chunk.contains(instance.getTaskId())) {
                            byTaskId.putIfAbsent(instance.getTaskId(),
                                    summaryService.summarize(instance));
                        }
                        if (ScopeTypes.TASK.equals(
                                instance.getScopeType())
                                && instance.getScopeId() != null
                                && chunk.contains(
                                        instance.getScopeId())) {
                            byTaskScope.putIfAbsent(
                                    instance.getScopeId(),
                                    summaryService.summarize(instance));
                        }
                    });
        }
        byTaskScope.forEach(byTaskId::putIfAbsent);
        return byTaskId;
    }

    @Override
    public Optional<SlaSummaryView> summaryForScope(String tenantId,
                                                    String scopeType,
                                                    String scopeId) {
        return entityManager.createQuery(
                        "select e from SlaInstanceEntity e where "
                                + "e.scopeType = :scopeType and "
                                + "e.scopeId = :scopeId order by e.id desc",
                        SlaInstanceEntity.class)
                .setParameter("scopeType", scopeType)
                .setParameter("scopeId", scopeId)
                .setMaxResults(1).getResultStream().findFirst()
                .filter(instance -> tenantId.equals(
                        effectiveTenant(instance.getTenantId())))
                .map(summaryService::summarize);
    }

    @Override
    public Map<String, Urgency> urgencyForTasks(String tenantId,
                                                List<TaskRef> tasks,
                                                Instant now) {
        Map<String, SlaInstanceEntity> byTaskId = new HashMap<>();
        Map<String, SlaInstanceEntity> byTaskScope = new HashMap<>();
        Map<String, Instant> caseDeadline = new HashMap<>();
        List<String> taskIds = tasks.stream().map(TaskRef::taskId)
                .toList();
        List<String> caseIds = tasks.stream()
                .map(TaskRef::caseScopeId)
                .filter(id -> id != null && !id.isBlank()).distinct()
                .toList();
        // Bounded by the supplied task/case ids, chunked (AG-3).
        for (List<String> chunk : chunks(taskIds)) {
            entityManager.createQuery(
                            "select e from SlaInstanceEntity e where "
                                    + "e.tenantId = :tenant and "
                                    + "(e.taskId in :ids or "
                                    + "(e.scopeType = :taskScope and "
                                    + "e.scopeId in :ids)) "
                                    + "order by e.id desc",
                            SlaInstanceEntity.class)
                    .setParameter("tenant", tenantId)
                    .setParameter("ids", chunk)
                    .setParameter("taskScope", ScopeTypes.TASK)
                    .getResultList().forEach(instance -> {
                        if (instance.getTaskId() != null) {
                            byTaskId.putIfAbsent(instance.getTaskId(),
                                    instance);
                        }
                        if (ScopeTypes.TASK.equals(
                                instance.getScopeType())
                                && instance.getScopeId() != null) {
                            byTaskScope.putIfAbsent(
                                    instance.getScopeId(), instance);
                        }
                    });
        }
        for (List<String> chunk : chunks(caseIds)) {
            entityManager.createQuery(
                            "select e from SlaInstanceEntity e where "
                                    + "e.tenantId = :tenant and "
                                    + "e.scopeType = :caseScope and "
                                    + "e.scopeId in :ids and "
                                    + "e.completionDue is not null "
                                    + "order by e.id desc",
                            SlaInstanceEntity.class)
                    .setParameter("tenant", tenantId)
                    .setParameter("ids", chunk)
                    .setParameter("caseScope", ScopeTypes.CASE)
                    .getResultList().forEach(instance ->
                            caseDeadline.putIfAbsent(
                                    instance.getScopeId(),
                                    instance.getCompletionDue()));
        }
        Duration window = Duration.ofHours(
                SlaDashboardService.DEFAULT_AT_RISK_WITHIN_HOURS);
        Map<String, Integer> mlUrgency = mlUrgencyByTaskId(tenantId,
                taskIds);
        Map<String, Urgency> rankings = new HashMap<>();
        for (TaskRef task : tasks) {
            SlaInstanceEntity instance = byTaskId.get(task.taskId());
            if (instance == null) {
                instance = byTaskScope.get(task.taskId());
            }
            boolean slaCompleted = instance != null
                    && InstanceStates.COMPLETED.equals(
                            instance.getState());
            UrgencyScorer.Score score = instance == null || slaCompleted
                    ? null
                    : UrgencyScorer.score(
                            SlaOverviewService.snapshotOf(instance), now,
                            window,
                            mlUrgency.getOrDefault(task.taskId(), 0));
            boolean suspended = task.suspended() || (instance != null
                    && InstanceStates.SUSPENDED.equals(
                            instance.getState()));
            Instant deadline = task.caseScopeId() == null ? null
                    : caseDeadline.get(task.caseScopeId());
            if (deadline == null && instance != null
                    && instance.getCaseInstanceId() != null) {
                deadline = caseDeadline.get(instance.getCaseInstanceId());
            }
            rankings.put(task.taskId(), toUrgency(new UrgencyRanking(
                    task.taskId(),
                    suspended ? UrgencyRanking.TIER_SUSPENDED
                            : UrgencyRanking.TIER_ACTIVE,
                    score == null ? 0 : score.total(),
                    score == null ? List.of() : score.breakdown(),
                    deadline, score == null ? null : score.nearestDue(),
                    task.priority(), task.createdAt())));
        }
        return rankings;
    }

    @Override
    public Map<String, Urgency> urgencyForInstances(
            String tenantId, List<InstanceRef> instances, Instant now) {
        Map<String, Urgency> out = new LinkedHashMap<>();
        for (InstanceRef ref : instances) {
            out.put(ref.instanceId(), toUrgency(new UrgencyRanking(
                    ref.instanceId(), UrgencyRanking.TIER_ACTIVE, 0,
                    List.of(), null, null, 0, ref.createdAt())));
        }
        if (instances.isEmpty()) {
            return out;
        }
        Duration window = Duration.ofHours(
                SlaDashboardService.DEFAULT_AT_RISK_WITHIN_HOURS);
        List<String> ids = instances.stream()
                .map(InstanceRef::instanceId).toList();
        Map<String, Instant> createdById = new HashMap<>();
        instances.forEach(ref -> createdById.put(ref.instanceId(),
                ref.createdAt()));
        for (List<String> chunk : chunks(ids)) {
            List<SlaInstanceEntity> attached = entityManager.createQuery(
                            "select e from SlaInstanceEntity e where "
                                    + "e.tenantId = :tenant and "
                                    + "e.state <> :completed and "
                                    + "(e.scopeId in :ids or "
                                    + "e.caseInstanceId in :ids or "
                                    + "e.processInstanceId in :ids) "
                                    + "order by e.id desc",
                            SlaInstanceEntity.class)
                    .setParameter("tenant", tenantId)
                    .setParameter("completed", InstanceStates.COMPLETED)
                    .setParameter("ids", chunk)
                    .setMaxResults(INSTANCE_SCAN_CAP)
                    .getResultList();
            Map<String, Integer> mlUrgency = mlUrgencyBySubjectId(
                    tenantId, chunk);
            for (SlaInstanceEntity instance : attached) {
                int floor = ownersOf(instance, chunk).stream()
                        .mapToInt(owner -> mlUrgency.getOrDefault(owner, 0))
                        .max().orElse(0);
                UrgencyScorer.Score score = UrgencyScorer.score(
                        SlaOverviewService.snapshotOf(instance), now,
                        window, floor);
                boolean suspended = InstanceStates.SUSPENDED.equals(
                        instance.getState());
                for (String owner : ownersOf(instance, chunk)) {
                    Urgency candidate = toUrgency(new UrgencyRanking(
                            owner,
                            suspended
                                    ? UrgencyRanking.TIER_SUSPENDED
                                    : UrgencyRanking.TIER_ACTIVE,
                            score.total(), score.breakdown(),
                            instance.getCompletionDue(),
                            score.nearestDue(), 0,
                            createdById.get(owner)));
                    Urgency current = out.get(owner);
                    if (current == null
                            || candidate.score() > current.score()
                            || (candidate.score() == current.score()
                                    && candidate.tier()
                                            < current.tier())) {
                        out.put(owner, candidate);
                    }
                }
            }
        }
        return out;
    }

    /** Instance ids (from the chunk) this SLA instance attaches to. */
    private static List<String> ownersOf(SlaInstanceEntity instance,
                                         List<String> chunk) {
        List<String> owners = new ArrayList<>();
        for (String id : new String[] {instance.getScopeId(),
                instance.getCaseInstanceId(),
                instance.getProcessInstanceId()}) {
            if (id != null && chunk.contains(id)
                    && !owners.contains(id)) {
                owners.add(id);
            }
        }
        return owners;
    }

    /**
     * Stored multilevel urgency per task id (active clocks only),
     * bounded by the supplied ids. Floors the derived classic score
     * so milestone boosts rank in the same Work ordering (slice A).
     */
    private Map<String, Integer> mlUrgencyByTaskId(String tenantId,
                                                   List<String> taskIds) {
        Map<String, Integer> out = new HashMap<>();
        for (List<String> chunk : chunks(taskIds)) {
            entityManager.createQuery(
                            "select e.taskId, max(e.urgency) "
                                    + "from MlClockEntity e where "
                                    + "e.tenantId = :tenant and "
                                    + "e.state in :active and "
                                    + "e.taskId in :ids "
                                    + "group by e.taskId",
                            Object[].class)
                    .setParameter("tenant", tenantId)
                    .setParameter("active", List.of("RUNNING", "PAUSED"))
                    .setParameter("ids", chunk)
                    .getResultList().forEach(row -> out.merge(
                            (String) row[0],
                            ((Number) row[1]).intValue(), Math::max));
        }
        return out;
    }

    /** Stored multilevel urgency per subject (case/process) id. */
    private Map<String, Integer> mlUrgencyBySubjectId(String tenantId,
                                                      List<String> ids) {
        Map<String, Integer> out = new HashMap<>();
        for (List<String> chunk : chunks(ids)) {
            entityManager.createQuery(
                            "select e.subjectId, max(e.urgency) "
                                    + "from MlClockEntity e where "
                                    + "e.tenantId = :tenant and "
                                    + "e.state in :active and "
                                    + "e.subjectId in :ids "
                                    + "group by e.subjectId",
                            Object[].class)
                    .setParameter("tenant", tenantId)
                    .setParameter("active", List.of("RUNNING", "PAUSED"))
                    .setParameter("ids", chunk)
                    .getResultList().forEach(row -> out.merge(
                            (String) row[0],
                            ((Number) row[1]).intValue(), Math::max));
        }
        return out;
    }

    private SlaInstanceEntity latest(String jpql, String id) {
        return entityManager.createQuery(jpql, SlaInstanceEntity.class)
                .setParameter("id", id).setMaxResults(1)
                .getResultStream().findFirst().orElse(null);
    }

    private static Urgency toUrgency(UrgencyRanking ranking) {
        return new Urgency(ranking.taskId(), ranking.tier(),
                ranking.urgency(),
                ranking.breakdown().stream()
                        .map(c -> new Component(c.code(), c.points()))
                        .toList(),
                ranking.caseDeadline(), ranking.nearestDue(),
                ranking.impact(), ranking.createdAt(),
                ranking.tier() == UrgencyRanking.TIER_SUSPENDED,
                ranking.reason());
    }

    private static List<List<String>> chunks(
            Collection<String> ids) {
        List<String> list = ids.stream()
                .filter(id -> id != null && !id.isBlank()).distinct()
                .toList();
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i += CHUNK) {
            out.add(list.subList(i, Math.min(list.size(), i + CHUNK)));
        }
        return out;
    }

    private static String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? SlaDefaults.DEFAULT_TENANT : tenantId;
    }
}
