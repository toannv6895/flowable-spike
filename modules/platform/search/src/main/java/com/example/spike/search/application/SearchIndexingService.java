package com.example.spike.search.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.example.spike.content.api.ContentQuery;
import com.example.spike.engineshared.api.EngineDefinitionReader;
import com.example.spike.search.api.SearchConstants;
import com.example.spike.search.api.SearchIndexAdmin;
import com.example.spike.search.api.SearchIndexing;
import com.example.spike.search.api.SearchException;
import com.example.spike.search.domain.SearchIndexItem;
import com.example.spike.search.infrastructure.persistence.SearchRebuildJobEntity;
import com.example.spike.search.infrastructure.persistence.SearchRebuildJobRepository;
import com.example.spike.security.api.AbacModels.ResourceContext;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.api.history.HistoricCaseInstance;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.identitylink.api.IdentityLinkType;
import org.flowable.identitylink.api.history.HistoricIdentityLink;
import org.flowable.task.api.Task;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.example.spike.security.api.AbacAccess;

/**
 * Builds index items from the engines and keeps them current.
 * Engine event listeners call {@link #scheduleRefresh}: the refresh
 * runs after the engine transaction commits (deduplicated per item),
 * so variables/identity links are final and an indexing failure can
 * never roll back process execution. The refresh runs on a bounded
 * executor submitted from afterCommit, not synchronously in
 * afterCommit: synchronous REQUIRES_NEW there held a second pool
 * connection next to the committed caller connection and
 * self-deadlocked the pool at pool-size concurrency (prod-blocker
 * 2026-12-23). The index therefore lags the originating request by
 * the executor queue time, normally milliseconds.
 */
@Service
public class SearchIndexingService implements SearchIndexing,
        SearchIndexAdmin {

    private static final Logger log =
            LoggerFactory.getLogger(SearchIndexingService.class);
    private static final Pattern POLICY_KEY = Pattern.compile(
            "securityPolicyKey\"?\\s*[:=]\\s*\"([^\"]+)\"");
    private static final String DEDUP_RESOURCE =
            SearchIndexingService.class.getName() + ".pending";

    private final SearchIndexPort index;
    private final ContentQuery contentItems;
    private final VariableExtractorService extractor;
    private final AbacAccess abacResources;
    private final EngineDefinitionReader modelingDefinitions;
    private final SearchRebuildJobRepository jobs;
    private final RuntimeService runtimeService;
    private final RepositoryService repositoryService;
    private final HistoryService historyService;
    private final TaskService taskService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final CmmnRepositoryService cmmnRepositoryService;
    private final CmmnHistoryService cmmnHistoryService;
    private final CmmnTaskService cmmnTaskService;
    private final TransactionTemplate refreshTx;

    /**
     * Bounded executor for after-commit work (prod-blocker
     * 2026-12-23): running it synchronously in afterCommit opened a
     * REQUIRES_NEW transaction while the committed caller connection
     * was still checked out (it returns to the pool only after the
     * afterCommit synchronizations run), so at pool-size concurrency
     * every request held one connection and waited for a second.
     * Submitting to this executor releases the caller connection
     * first. CallerRuns is the backpressure last resort when the
     * queue is full: the work then runs inline again (and may wait
     * for a connection, bounded by the pool connection-timeout)
     * rather than being silently dropped.
     */
    private final java.util.concurrent.ThreadPoolExecutor afterCommitExecutor =
            new java.util.concurrent.ThreadPoolExecutor(2, 4, 60,
                    java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>(512),
                    runnable -> {
                        Thread thread = new Thread(runnable,
                                "search-after-commit");
                        thread.setDaemon(true);
                        return thread;
                    },
                    new java.util.concurrent.ThreadPoolExecutor
                            .CallerRunsPolicy());

    @jakarta.annotation.PreDestroy
    void shutdownAfterCommitExecutor() {
        // Drain queued refreshes on graceful shutdown; a dropped
        // refresh would leave the index stale until a rebuild.
        afterCommitExecutor.shutdown();
        try {
            afterCommitExecutor.awaitTermination(10,
                    java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public SearchIndexingService(SearchIndexPort index,
                                 ContentQuery contentItems,
                                 VariableExtractorService extractor,
                                 AbacAccess abacResources,
                                 EngineDefinitionReader modelingDefinitions,
                                 SearchRebuildJobRepository jobs,
                                 RuntimeService runtimeService,
                                 RepositoryService repositoryService,
                                 HistoryService historyService,
                                 TaskService taskService,
                                 CmmnRuntimeService cmmnRuntimeService,
                                 CmmnRepositoryService cmmnRepositoryService,
                                 CmmnHistoryService cmmnHistoryService,
                                 CmmnTaskService cmmnTaskService,
                                 PlatformTransactionManager transactionManager) {
        this.index = index;
        this.contentItems = contentItems;
        this.extractor = extractor;
        this.abacResources = abacResources;
        this.modelingDefinitions = modelingDefinitions;
        this.jobs = jobs;
        this.runtimeService = runtimeService;
        this.repositoryService = repositoryService;
        this.historyService = historyService;
        this.taskService = taskService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.cmmnHistoryService = cmmnHistoryService;
        this.cmmnTaskService = cmmnTaskService;
        // After-commit refresh must not join the just-committed
        // engine transaction (its resources are still bound and
        // writes would be lost on cleanup): always a fresh tx.
        this.refreshTx = new TransactionTemplate(transactionManager);
        this.refreshTx.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // --- scheduling / refresh ---

    /**
     * Refresh one item after the current transaction commits (or now
     * when no transaction is active). {@code hintStatus} is the
     * lifecycle the event implies (completed/terminated/deleted) and
     * is only used when the item no longer exists in runtime/history.
     */
    @Override
    public void scheduleRefresh(String type, String itemId,
                                String hintStatus) {
        scheduleRefresh(null, type, itemId, hintStatus);
    }

    public void scheduleRefresh(String tenantHint, String type,
                                String itemId, String hintStatus) {
        if (itemId == null || itemId.isBlank()) {
            return;
        }
        Runnable refresh = () -> {
            try {
                refreshTx.executeWithoutResult(status ->
                        refresh(type, itemId, hintStatus, tenantHint));
            } catch (RuntimeException e) {
                log.error("Search index refresh failed for {}/{}: {}",
                        type, itemId, e.getMessage(), e);
            }
        };
        if (!TransactionSynchronizationManager
                .isSynchronizationActive()) {
            refresh.run();
            return;
        }
        @SuppressWarnings("unchecked")
        Set<String> pending = (Set<String>) TransactionSynchronizationManager
                .getResource(DEDUP_RESOURCE);
        if (pending == null) {
            pending = new LinkedHashSet<>();
            TransactionSynchronizationManager.bindResource(
                    DEDUP_RESOURCE, pending);
        }
        String key = type + ":" + itemId + ":" + hintStatus;
        // A lifecycle hint supersedes a plain refresh of the same item.
        pending.removeIf(k -> k.startsWith(type + ":" + itemId + ":")
                && hintStatus != null);
        if (!pending.add(key)) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        afterCommitExecutor.execute(refresh);
                    }

                    @Override
                    public void afterCompletion(int status) {
                        TransactionSynchronizationManager
                                .unbindResourceIfPossible(DEDUP_RESOURCE);
                    }
                });
    }

    /** Re-index one item from runtime, else history, else lifecycle. */
    public void refresh(String type, String itemId, String hintStatus) {
        refresh(type, itemId, hintStatus, null);
    }

    public void refresh(String type, String itemId, String hintStatus,
                        String tenantHint) {
        SearchIndexItem item = switch (type) {
            case SearchConstants.TYPE_CASE -> caseItem(itemId);
            case SearchConstants.TYPE_PROCESS -> processItem(itemId);
            case SearchConstants.TYPE_TASK -> taskItem(itemId);
            default -> null;
        };
        if (item != null) {
            // A case/process end event is definitive even when the
            // historic row has no end time yet (terminate).
            if (hintStatus != null && !item.deleted()
                    && (SearchConstants.STATUS_DELETED.equals(hintStatus)
                            || !SearchConstants.TYPE_TASK.equals(type)
                                    && !item.completed())) {
                item = item.withLifecycle(hintStatus.toUpperCase(),
                        hintStatus, Instant.now(),
                        !SearchConstants.STATUS_DELETED.equals(
                                hintStatus),
                        SearchConstants.STATUS_DELETED.equals(
                                hintStatus));
            }
            index.upsert(item);
            return;
        }
        if (hintStatus == null) {
            return;
        }
        // Gone from runtime and history (deleted) or history is off:
        // keep the row with its final lifecycle instead of dropping
        // report history, unless it was deleted outright.
        for (String tenant : knownTenants(tenantHint)) {
            index.find(tenant, type, itemId).ifPresent(existing ->
                    index.upsert(existing.withLifecycle(
                            hintStatus.toUpperCase(), hintStatus,
                            Instant.now(),
                            !SearchConstants.STATUS_DELETED
                                    .equals(hintStatus),
                            SearchConstants.STATUS_DELETED
                                    .equals(hintStatus))));
        }
    }

    private List<String> knownTenants(String tenantHint) {
        // The row was indexed under its effective tenant; listeners
        // and Work hooks pass it when known, otherwise the default
        // tenant covers blank-tenant engine items. Rebuild repairs
        // any row whose tenant was unknown at delete time.
        return tenantHint == null || tenantHint.isBlank()
                ? List.of(SearchConstants.DEFAULT_TENANT)
                : List.of(effectiveTenant(tenantHint));
    }

    /** Direct lifecycle mark (Work abandon/complete hooks). */
    @Override
    public void markLifecycle(String tenantId, String type,
                              String itemId, String status) {
        scheduleRefresh(tenantId, type, itemId, status);
        // scheduleRefresh deduplicates by hint; tenant is resolved
        // from the engine item on refresh. When the item is already
        // gone, fall back to the caller's tenant row.
        if (!TransactionSynchronizationManager
                .isSynchronizationActive()) {
            index.find(effectiveTenant(tenantId), type, itemId)
                    .filter(existing -> !status.equals(existing.status()))
                    .ifPresent(existing -> index.upsert(
                            existing.withLifecycle(
                                    status.toUpperCase(), status,
                                    Instant.now(),
                                    !SearchConstants.STATUS_DELETED
                                            .equals(status),
                                    SearchConstants.STATUS_DELETED
                                            .equals(status))));
        }
    }

    // --- rebuild / status ---

    /**
     * Full tenant rebuild from runtime + history. Idempotent: the
     * tenant's rows are replaced wholesale. Synchronous for now; the
     * job row records progress/result and is queryable afterwards.
     */
    @Override
    public synchronized Map<String, Object> rebuild(String tenantId) {
        String tenant = effectiveTenant(tenantId);
        SearchRebuildJobEntity job = new SearchRebuildJobEntity();
        job.setId(UUID.randomUUID().toString());
        job.setTenantId(tenant);
        job.setStatus(SearchConstants.JOB_RUNNING);
        job.setStartedAt(Instant.now());
        jobs.save(job);
        try {
            index.deleteTenant(tenant);
            long cases = rebuildCases(tenant);
            long processes = rebuildProcesses(tenant);
            long tasks = rebuildTasks(tenant);
            job.setCaseCount(cases);
            job.setProcessCount(processes);
            job.setTaskCount(tasks);
            job.setStatus(SearchConstants.JOB_COMPLETED);
            job.setFinishedAt(Instant.now());
            jobs.save(job);
        } catch (RuntimeException e) {
            job.setStatus(SearchConstants.JOB_FAILED);
            job.setErrorMessage(e.getMessage());
            job.setFinishedAt(Instant.now());
            jobs.save(job);
            log.error("Search index rebuild failed for tenant {}: {}",
                    tenant, e.getMessage(), e);
        }
        return jobView(job);
    }

    /**
     * Index state for read responses, without writing on the read
     * path: READY when the tenant has indexed rows; EMPTY when the
     * index is empty and there is nothing to backfill (no engine
     * data, or a completed rebuild already found nothing); STALE
     * when the index is empty but the engine has data, i.e. an
     * explicit admin rebuild is needed. Rebuilding is never
     * triggered synchronously by search/report/query reads.
     */
    public String indexState(String tenantId) {
        String tenant = effectiveTenant(tenantId);
        if (index.count(tenant) > 0) {
            return SearchConstants.INDEX_READY;
        }
        boolean rebuiltEmpty = jobs
                .findFirstByTenantIdOrderByStartedAtDesc(tenant)
                .filter(job -> SearchConstants.JOB_COMPLETED
                        .equals(job.getStatus()))
                .filter(job -> job.getCaseCount() + job.getProcessCount()
                        + job.getTaskCount() == 0)
                .isPresent();
        if (rebuiltEmpty || !engineHasData()) {
            return SearchConstants.INDEX_EMPTY;
        }
        return SearchConstants.INDEX_STALE;
    }

    private boolean engineHasData() {
        try {
            return runtimeService.createProcessInstanceQuery().count() > 0
                    || cmmnRuntimeService.createCaseInstanceQuery()
                            .count() > 0
                    || taskService.createTaskQuery().count() > 0
                    || historyService.createHistoricProcessInstanceQuery()
                            .count() > 0
                    || cmmnHistoryService.createHistoricCaseInstanceQuery()
                            .count() > 0;
        } catch (RuntimeException e) {
            return false;
        }
    }

    public Map<String, Object> job(String tenantId, String jobId) {
        return jobs.findByIdAndTenantId(jobId, effectiveTenant(tenantId))
                .map(this::jobView)
                .orElseThrow(() -> SearchException.notFound(
                        "Rebuild job " + jobId + " not found"));
    }

    @Override
    public Map<String, Object> status(String tenantId) {
        String tenant = effectiveTenant(tenantId);
        List<SearchIndexItem> items = index.query(
                SearchIndexPort.Criteria.tenant(tenant));
        Map<String, Long> byType = new LinkedHashMap<>();
        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (SearchIndexItem item : items) {
            byType.merge(item.type(), 1L, Long::sum);
            byStatus.merge(item.status(), 1L, Long::sum);
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("tenantId", tenant);
        view.put("indexState", items.isEmpty() ? indexState(tenant)
                : SearchConstants.INDEX_READY);
        view.put("total", items.size());
        view.put("byType", byType);
        view.put("byStatus", byStatus);
        view.put("lastRebuild", jobs
                .findFirstByTenantIdOrderByStartedAtDesc(tenant)
                .map(this::jobView).orElse(null));
        return view;
    }

    private Map<String, Object> jobView(SearchRebuildJobEntity job) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", job.getId());
        view.put("tenantId", job.getTenantId());
        view.put("status", job.getStatus());
        Map<String, Object> indexed = new LinkedHashMap<>();
        indexed.put("case", job.getCaseCount());
        indexed.put("process", job.getProcessCount());
        indexed.put("task", job.getTaskCount());
        indexed.put("total", job.getCaseCount() + job.getProcessCount()
                + job.getTaskCount());
        view.put("indexed", indexed);
        view.put("error", job.getErrorMessage());
        view.put("startedAt", String.valueOf(job.getStartedAt()));
        view.put("finishedAt", job.getFinishedAt() == null ? null
                : job.getFinishedAt().toString());
        return view;
    }

    private long rebuildCases(String tenant) {
        Set<String> seen = new LinkedHashSet<>();
        for (CaseInstance instance : cmmnRuntimeService
                .createCaseInstanceQuery().list()) {
            if (tenant.equals(effectiveTenant(instance.getTenantId()))) {
                seen.add(instance.getId());
            }
        }
        for (HistoricCaseInstance instance : cmmnHistoryService
                .createHistoricCaseInstanceQuery().list()) {
            if (instance.getEndTime() != null
                    && tenant.equals(
                            effectiveTenant(instance.getTenantId()))) {
                seen.add(instance.getId());
            }
        }
        long count = 0;
        for (String id : seen) {
            SearchIndexItem item = caseItem(id);
            if (item != null) {
                index.upsert(item);
                count++;
            }
        }
        return count;
    }

    private long rebuildProcesses(String tenant) {
        Set<String> seen = new LinkedHashSet<>();
        for (ProcessInstance instance : runtimeService
                .createProcessInstanceQuery().list()) {
            if (tenant.equals(effectiveTenant(instance.getTenantId()))) {
                seen.add(instance.getId());
            }
        }
        for (HistoricProcessInstance instance : historyService
                .createHistoricProcessInstanceQuery().list()) {
            if (instance.getEndTime() != null
                    && tenant.equals(
                            effectiveTenant(instance.getTenantId()))) {
                seen.add(instance.getId());
            }
        }
        long count = 0;
        for (String id : seen) {
            SearchIndexItem item = processItem(id);
            if (item != null) {
                index.upsert(item);
                count++;
            }
        }
        return count;
    }

    private long rebuildTasks(String tenant) {
        Set<String> seen = new LinkedHashSet<>();
        taskService.createTaskQuery().list().forEach(task -> {
            if (tenant.equals(effectiveTenant(task.getTenantId()))) {
                seen.add(task.getId());
            }
        });
        cmmnTaskService.createTaskQuery().list().forEach(task -> {
            if (tenant.equals(effectiveTenant(task.getTenantId()))) {
                seen.add(task.getId());
            }
        });
        historyService.createHistoricTaskInstanceQuery().list()
                .forEach(task -> {
                    if (task.getEndTime() != null && tenant.equals(
                            effectiveTenant(task.getTenantId()))) {
                        seen.add(task.getId());
                    }
                });
        cmmnHistoryService.createHistoricTaskInstanceQuery().list()
                .forEach(task -> {
                    if (task.getEndTime() != null && tenant.equals(
                            effectiveTenant(task.getTenantId()))) {
                        seen.add(task.getId());
                    }
                });
        long count = 0;
        for (String id : seen) {
            SearchIndexItem item = taskItem(id);
            if (item != null) {
                index.upsert(item);
                count++;
            }
        }
        return count;
    }

    // --- item builders ---

    private SearchIndexItem caseItem(String id) {
        CaseInstance instance = cmmnRuntimeService
                .createCaseInstanceQuery().caseInstanceId(id)
                .singleResult();
        if (instance != null) {
            String tenant = effectiveTenant(instance.getTenantId());
            Map<String, Object> variables = safeVariables(
                    () -> cmmnRuntimeService.getVariables(id));
            ResourceContext resource =
                    abacResources.forCase(tenant, instance);
            String definitionName = caseDefinitionName(
                    instance.getCaseDefinitionId());
            String status = instance.getState() != null
                    && instance.getState().toLowerCase()
                            .contains("suspend")
                    ? SearchConstants.STATUS_SUSPENDED
                    : SearchConstants.STATUS_RUNNING;
            return build(tenant, SearchConstants.TYPE_CASE, id,
                    instance.getCaseDefinitionKey(), definitionName,
                    name(instance.getName(), definitionName),
                    instance.getBusinessKey(),
                    businessStatus(instance.getBusinessStatus(), variables),
                    instance.getState(), status, resource,
                    instance.getParentId(), "cmmn",
                    instance.getStartUserId(), variables,
                    instant(instance.getStartTime()), null, null,
                    false, false);
        }
        HistoricCaseInstance historic = cmmnHistoryService
                .createHistoricCaseInstanceQuery().caseInstanceId(id)
                .singleResult();
        if (historic == null || historic.getEndTime() == null) {
            return null;
        }
        String tenant = effectiveTenant(historic.getTenantId());
        Map<String, Object> variables = historicCaseVariables(historic);
        ResourceContext resource = historicResource(tenant,
                SearchConstants.TYPE_CASE, id,
                historic.getCaseDefinitionKey(), "cmmn", variables,
                historic.getStartUserId(),
                safeHistoricLinks(() -> cmmnHistoryService
                        .getHistoricIdentityLinksForCaseInstance(id)));
        boolean terminated = historic.getState() != null
                && historic.getState().toLowerCase().contains("terminat");
        return build(tenant, SearchConstants.TYPE_CASE, id,
                historic.getCaseDefinitionKey(),
                historic.getCaseDefinitionName(),
                name(historic.getName(),
                        historic.getCaseDefinitionName()),
                historic.getBusinessKey(),
                businessStatus(historic.getBusinessStatus(), variables),
                historic.getState() == null ? "COMPLETED"
                        : historic.getState(),
                terminated ? SearchConstants.STATUS_TERMINATED
                        : SearchConstants.STATUS_COMPLETED,
                resource, historic.getParentId(), "cmmn",
                historic.getStartUserId(), variables,
                instant(historic.getStartTime()),
                instant(historic.getEndTime()), null, true, false);
    }

    private SearchIndexItem processItem(String id) {
        ProcessInstance instance = runtimeService
                .createProcessInstanceQuery().processInstanceId(id)
                .singleResult();
        if (instance != null) {
            String tenant = effectiveTenant(instance.getTenantId());
            Map<String, Object> variables = safeVariables(
                    () -> runtimeService.getVariables(id));
            ResourceContext resource =
                    abacResources.forProcess(tenant, instance);
            String definitionName = processDefinitionName(
                    instance.getProcessDefinitionId());
            return build(tenant, SearchConstants.TYPE_PROCESS, id,
                    instance.getProcessDefinitionKey(), definitionName,
                    name(instance.getName(), definitionName),
                    instance.getBusinessKey(),
                    businessStatus(instance.getBusinessStatus(), variables),
                    instance.isSuspended() ? "SUSPENDED" : "ACTIVE",
                    instance.isSuspended()
                            ? SearchConstants.STATUS_SUSPENDED
                            : SearchConstants.STATUS_RUNNING,
                    resource, null, "bpmn", instance.getStartUserId(),
                    variables, instant(instance.getStartTime()), null,
                    null, false, false);
        }
        HistoricProcessInstance historic = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceId(id).singleResult();
        if (historic == null || historic.getEndTime() == null) {
            return null;
        }
        String tenant = effectiveTenant(historic.getTenantId());
        Map<String, Object> variables =
                historicProcessVariables(historic);
        ResourceContext resource = historicResource(tenant,
                SearchConstants.TYPE_PROCESS, id,
                historic.getProcessDefinitionKey(), "bpmn", variables,
                historic.getStartUserId(),
                safeHistoricLinks(() -> historyService
                        .getHistoricIdentityLinksForProcessInstance(id)));
        boolean deleted = historic.getDeleteReason() != null
                && historic.getDeleteReason().toLowerCase()
                        .contains("delet");
        boolean terminated = historic.getDeleteReason() != null
                && !deleted;
        return build(tenant, SearchConstants.TYPE_PROCESS, id,
                historic.getProcessDefinitionKey(),
                historic.getProcessDefinitionName(),
                name(historic.getName(),
                        historic.getProcessDefinitionName()),
                historic.getBusinessKey(),
                businessStatus(historic.getBusinessStatus(), variables),
                historic.getState() == null ? "COMPLETED"
                        : historic.getState(),
                deleted ? SearchConstants.STATUS_DELETED
                        : terminated
                                ? SearchConstants.STATUS_TERMINATED
                                : SearchConstants.STATUS_COMPLETED,
                resource, historic.getSuperProcessInstanceId(), "bpmn",
                historic.getStartUserId(), variables,
                instant(historic.getStartTime()),
                instant(historic.getEndTime()), null, !deleted,
                deleted);
    }

    private SearchIndexItem taskItem(String id) {
        Task task = taskService.createTaskQuery().taskId(id)
                .singleResult();
        boolean cmmn = false;
        if (task == null) {
            task = cmmnTaskService.createTaskQuery().taskId(id)
                    .singleResult();
            cmmn = task != null;
        }
        if (task != null) {
            if (task.getScopeDefinitionId() != null
                    && task.getProcessDefinitionId() == null) {
                cmmn = true;
            }
            String tenant = effectiveTenant(task.getTenantId());
            boolean isCmmn = cmmn;
            Map<String, Object> variables = safeVariables(() -> isCmmn
                    ? cmmnTaskService.getVariables(id)
                    : taskService.getVariables(id));
            ResourceContext resource =
                    abacResources.forTask(tenant, task, cmmn);
            String status = task.getSuspendedTime() != null
                    ? SearchConstants.STATUS_SUSPENDED
                    : task.getAssignee() == null
                            || task.getAssignee().isBlank()
                            ? SearchConstants.STATUS_UNASSIGNED
                            : SearchConstants.STATUS_ASSIGNED;
            return buildTask(tenant, task, resource, variables, status,
                    instant(task.getCreateTime()), null, false, false);
        }
        HistoricTaskInstance historic = historyService
                .createHistoricTaskInstanceQuery().taskId(id)
                .singleResult();
        if (historic == null) {
            historic = cmmnHistoryService
                    .createHistoricTaskInstanceQuery().taskId(id)
                    .singleResult();
        }
        if (historic == null || historic.getEndTime() == null) {
            return null;
        }
        String tenant = effectiveTenant(historic.getTenantId());
        boolean isCmmn = historic.getScopeDefinitionId() != null
                && historic.getProcessDefinitionId() == null;
        Map<String, Object> variables = historicTaskVariables(historic,
                isCmmn);
        ResourceContext resource = historicResource(tenant,
                SearchConstants.TYPE_TASK, id,
                historic.getTaskDefinitionKey(),
                isCmmn ? "cmmn" : "bpmn", variables, historic.getOwner(),
                safeHistoricLinks(() -> isCmmn
                        ? cmmnHistoryService
                                .getHistoricIdentityLinksForTask(id)
                        : historyService
                                .getHistoricIdentityLinksForTask(id)));
        String reason = historic.getDeleteReason() == null ? ""
                : historic.getDeleteReason().toLowerCase();
        // Historic deleteReason is the caller-supplied reason for
        // deleted/abandoned standalone tasks; engine-terminated
        // case/process tasks carry their own reasons and stay
        // countable as terminated/completed, not deleted.
        boolean terminated = reason.contains("terminat");
        boolean standalone = historic.getProcessInstanceId() == null
                && historic.getScopeId() == null;
        boolean deleted = !terminated
                && (reason.contains("abandon")
                        || reason.contains("delet")
                        || standalone && !reason.isBlank()
                                && !"completed".equals(reason));
        String status = deleted ? SearchConstants.STATUS_DELETED
                : terminated ? SearchConstants.STATUS_TERMINATED
                : SearchConstants.STATUS_COMPLETED;
        return build(tenant, SearchConstants.TYPE_TASK, id,
                historic.getTaskDefinitionKey(), historic.getName(),
                historic.getName(), null,
                businessStatus(null, variables),
                status.toUpperCase(), status,
                withAssigneeOwner(resource, historic.getAssignee(),
                        historic.getOwner()),
                historic.getProcessInstanceId() != null
                        ? historic.getProcessInstanceId()
                        : historic.getScopeId(),
                isCmmn ? "cmmn" : "bpmn",
                historic.getOwner(), variables,
                instant(historic.getStartTime() != null
                        ? historic.getStartTime()
                        : historic.getCreateTime()),
                instant(historic.getEndTime()),
                instant(historic.getDueDate()), !deleted, deleted,
                isCmmn ? SearchConstants.TYPE_CASE
                        : SearchConstants.TYPE_PROCESS,
                null);
    }

    private SearchIndexItem buildTask(String tenant, Task task,
                                      ResourceContext resource,
                                      Map<String, Object> variables,
                                      String status, Instant start,
                                      Instant end, boolean completed,
                                      boolean deleted) {
        boolean cmmn = task.getScopeDefinitionId() != null
                && task.getProcessDefinitionId() == null;
        return build(tenant, SearchConstants.TYPE_TASK, task.getId(),
                task.getTaskDefinitionKey(), task.getName(),
                task.getName(), null, businessStatus(null, variables),
                task.getState(), status,
                withAssigneeOwner(resource, task.getAssignee(),
                        task.getOwner()),
                task.getProcessInstanceId() != null
                        ? task.getProcessInstanceId() : task.getScopeId(),
                cmmn ? "cmmn" : "bpmn",
                task.getOwner() != null ? task.getOwner()
                        : text(variables, "createdBy", "initiator"),
                variables, start, end, instant(task.getDueDate()),
                completed, deleted, cmmn
                        ? SearchConstants.TYPE_CASE
                        : SearchConstants.TYPE_PROCESS,
                resource.definitionKey());
    }

    private ResourceContext withAssigneeOwner(ResourceContext resource,
                                              String assignee,
                                              String owner) {
        return new ResourceContext(resource.resourceType(),
                resource.resourceId(), resource.definitionKey(),
                owner != null ? owner : resource.owner(),
                assignee, resource.candidateUsers(),
                resource.candidateGroups(), resource.participants(),
                resource.watchers(), resource.initiator(),
                resource.variables(), resource.policyKeys(),
                resource.parent());
    }

    private SearchIndexItem build(String tenant, String type, String id,
                                  String definitionKey,
                                  String definitionName, String name,
                                  String businessKey,
                                  String businessStatus, String state,
                                  String status,
                                  ResourceContext resource,
                                  String parentId, String scopeType,
                                  String startedBy,
                                  Map<String, Object> variables,
                                  Instant start, Instant end,
                                  Instant due, boolean completed,
                                  boolean deleted) {
        return build(tenant, type, id, definitionKey, definitionName,
                name, businessKey, businessStatus, state, status,
                resource, parentId, scopeType, startedBy, variables,
                start, end, due, completed, deleted, null, null);
    }

    private SearchIndexItem build(String tenant, String type, String id,
                                  String definitionKey,
                                  String definitionName, String name,
                                  String businessKey,
                                  String businessStatus, String state,
                                  String status,
                                  ResourceContext resource,
                                  String parentId, String scopeType,
                                  String startedBy,
                                  Map<String, Object> variables,
                                  Instant start, Instant end,
                                  Instant due, boolean completed,
                                  boolean deleted,
                                  String extractorParentType,
                                  String extractorParentKey) {
        Map<String, Object> extracted = extractorParentType != null
                || SearchConstants.TYPE_TASK.equals(type)
                ? extractor.extractForTask(tenant, definitionKey,
                        extractorParentType, extractorParentKey,
                        variables)
                : extractor.extract(tenant, type, definitionKey,
                        variables);
        String assignee = resource.assignee() != null
                ? resource.assignee()
                : text(variables, "assignee", "caseAssignee");
        String owner = resource.owner() != null ? resource.owner()
                : text(variables, "owner", "caseOwner");
        SearchIndexItem item = new SearchIndexItem(tenant, type, id,
                definitionKey, definitionName, name, businessKey,
                businessStatus, state, status, assignee, owner,
                startedBy != null ? startedBy : resource.initiator(),
                parentId, scopeType, resource.candidateUsers(),
                resource.candidateGroups(), resource.participants(),
                resource.watchers(), resource.policyKeys(), extracted,
                null, start, end, due, completed, deleted,
                Instant.now());
        return new SearchIndexItem(item.tenantId(), item.type(),
                item.id(), item.definitionKey(), item.definitionName(),
                item.name(), item.businessKey(), item.businessStatus(),
                item.state(), item.status(), item.assignee(),
                item.owner(), item.startedBy(), item.parentId(),
                item.scopeType(), item.candidateUsers(),
                item.candidateGroups(), item.participants(),
                item.watchers(), item.policyKeys(), item.variables(),
                searchText(item) + taskDocumentNames(item),
                item.startTime(), item.endTime(),
                item.dueDate(), item.completed(), item.deleted(),
                item.indexedAt());
    }


    /**
     * GEN-5 (wave4): attached document names are part of the task's
     * searchable text, so Work search finds a task by its document.
     * Visibility stays the task item's (SearchVisibilityService), the
     * same unrestricted-in-tenant / policy rule as the task itself.
     */
    private String taskDocumentNames(SearchIndexItem item) {
        if (!SearchConstants.TYPE_TASK.equals(item.type())) {
            return "";
        }
        try {
            StringBuilder names = new StringBuilder();
            contentItems.byTenantAndTaskId(item.tenantId(), item.id())
                    .stream().filter(c -> !c.folder())
                    .forEach(c -> names.append(' ').append(c.name()));
            return names.toString().toLowerCase();
        } catch (RuntimeException e) {
            log.warn("Document names not indexed for task {}: {}",
                    item.id(), e.getMessage());
            return "";
        }
    }

    static String searchText(SearchIndexItem item) {
        List<String> parts = new ArrayList<>();
        for (Object part : new Object[] {item.id(), item.type(),
                item.definitionKey(), item.definitionName(), item.name(),
                item.businessKey(), item.businessStatus(), item.state(),
                item.status(), item.assignee(), item.owner(),
                item.startedBy()}) {
            if (part != null) {
                parts.add(String.valueOf(part));
            }
        }
        parts.addAll(item.candidateUsers());
        parts.addAll(item.candidateGroups());
        parts.addAll(item.participants());
        item.variables().forEach((key, value) -> {
            parts.add(key);
            if (value != null) {
                parts.add(String.valueOf(value));
            }
        });
        String text = String.join(" ", parts).toLowerCase();
        return text.length() > SearchConstants.MAX_SEARCH_TEXT_LENGTH
                ? text.substring(0,
                        SearchConstants.MAX_SEARCH_TEXT_LENGTH)
                : text;
    }

    // --- historic helpers ---

    private ResourceContext historicResource(
            String tenant, String type, String id,
            String definitionKey, String modelType,
            Map<String, Object> variables, String initiator,
            List<HistoricIdentityLink> links) {
        List<String> candidateUsers = new ArrayList<>();
        List<String> candidateGroups = new ArrayList<>();
        List<String> participants = new ArrayList<>();
        List<String> watchers = new ArrayList<>();
        for (HistoricIdentityLink link : links) {
            switch (link.getType() == null ? "" : link.getType()) {
                case IdentityLinkType.CANDIDATE -> {
                    add(candidateUsers, link.getUserId());
                    add(candidateGroups, link.getGroupId());
                }
                case IdentityLinkType.PARTICIPANT -> {
                    add(participants, link.getUserId());
                    add(participants, link.getGroupId() == null ? null
                            : "group:" + link.getGroupId());
                }
                case "watcher" -> {
                    add(watchers, link.getUserId());
                    add(watchers, link.getGroupId() == null ? null
                            : "group:" + link.getGroupId());
                }
                default -> {
                }
            }
        }
        addAll(participants, variables.get("participantUsers"));
        addAll(participants, variables.get("participants"));
        addAll(watchers, variables.get("watcherUsers"));
        addAll(watchers, variables.get("watchers"));
        Set<String> policyKeys = new LinkedHashSet<>();
        addAll(policyKeys, variables.get("securityPolicyKey"));
        addAll(policyKeys, variables.get("securityPolicyKeys"));
        if (definitionKey != null) {
            // Raw stored snapshot (step 7b): no seed materialisation
            // and no content parse, exactly the repository read this
            // replaces, so policy-key extraction cannot change.
            modelingDefinitions
                    .latestReferenceRow(tenant, modelType, definitionKey)
                    .ifPresent(row -> {
                        collectPolicyKeys(policyKeys, row.contentJson());
                        collectPolicyKeys(policyKeys, row.xml());
                    });
        }
        return new ResourceContext(type, id, definitionKey,
                text(variables, "owner", "caseOwner"),
                text(variables, "assignee", "caseAssignee"),
                List.copyOf(candidateUsers), List.copyOf(candidateGroups),
                List.copyOf(participants), List.copyOf(watchers),
                initiator, variables, policyKeys);
    }

    private Map<String, Object> historicCaseVariables(
            HistoricCaseInstance historic) {
        Map<String, Object> variables = historic.getCaseVariables();
        if (variables != null && !variables.isEmpty()) {
            return new LinkedHashMap<>(variables);
        }
        Map<String, Object> collected = new LinkedHashMap<>();
        try {
            cmmnHistoryService.createHistoricVariableInstanceQuery()
                    .caseInstanceId(historic.getId()).list()
                    .forEach(v -> collected.put(v.getVariableName(),
                            v.getValue()));
        } catch (RuntimeException ignored) {
            // History variables unavailable; item still indexes.
        }
        return collected;
    }

    private Map<String, Object> historicProcessVariables(
            HistoricProcessInstance historic) {
        Map<String, Object> variables = historic.getProcessVariables();
        if (variables != null && !variables.isEmpty()) {
            return new LinkedHashMap<>(variables);
        }
        Map<String, Object> collected = new LinkedHashMap<>();
        try {
            historyService.createHistoricVariableInstanceQuery()
                    .processInstanceId(historic.getId()).list()
                    .forEach(v -> collected.put(v.getVariableName(),
                            v.getValue()));
        } catch (RuntimeException ignored) {
            // History variables unavailable; item still indexes.
        }
        return collected;
    }

    private Map<String, Object> historicTaskVariables(
            HistoricTaskInstance historic, boolean cmmn) {
        Map<String, Object> collected = new LinkedHashMap<>();
        try {
            if (cmmn) {
                cmmnHistoryService.createHistoricVariableInstanceQuery()
                        .taskId(historic.getId()).list()
                        .forEach(v -> collected.put(v.getVariableName(),
                                v.getValue()));
            } else {
                historyService.createHistoricVariableInstanceQuery()
                        .taskId(historic.getId()).list()
                        .forEach(v -> collected.put(v.getVariableName(),
                                v.getValue()));
            }
        } catch (RuntimeException ignored) {
            // Task-local history unavailable; parent variables are on
            // the parent item.
        }
        return collected;
    }

    private List<HistoricIdentityLink> safeHistoricLinks(
            java.util.function.Supplier<List<HistoricIdentityLink>> supplier) {
        try {
            List<HistoricIdentityLink> links = supplier.get();
            return links == null ? List.of() : links;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private void collectPolicyKeys(Set<String> keys, String text) {
        if (text == null) {
            return;
        }
        Matcher matcher = POLICY_KEY.matcher(text);
        while (matcher.find()) {
            keys.add(matcher.group(1).trim());
        }
    }

    // --- small helpers ---

    private String processDefinitionName(String definitionId) {
        if (definitionId == null) {
            return null;
        }
        var definition = repositoryService
                .createProcessDefinitionQuery()
                .processDefinitionId(definitionId).singleResult();
        return definition == null ? null : definition.getName();
    }

    private String caseDefinitionName(String definitionId) {
        if (definitionId == null) {
            return null;
        }
        var definition = cmmnRepositoryService
                .createCaseDefinitionQuery()
                .caseDefinitionId(definitionId).singleResult();
        return definition == null ? null : definition.getName();
    }

    private Map<String, Object> safeVariables(
            java.util.function.Supplier<Map<String, Object>> supplier) {
        try {
            Map<String, Object> variables = supplier.get();
            return variables == null ? Map.of()
                    : new LinkedHashMap<>(variables);
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    private String name(String instanceName, String definitionName) {
        return instanceName != null && !instanceName.isBlank()
                ? instanceName : definitionName;
    }

    private String businessStatus(String status,
                                  Map<String, Object> variables) {
        if (status != null && !status.isBlank()) {
            return status;
        }
        Object value = variables.get("businessStatus");
        return value == null ? null : String.valueOf(value);
    }

    private String text(Map<String, Object> variables, String... names) {
        for (String name : names) {
            Object value = variables.get(name);
            if (value instanceof String text && !text.isBlank()) {
                return text.trim();
            }
        }
        return null;
    }

    private void add(List<String> list, String value) {
        if (value != null && !value.isBlank() && !list.contains(value)) {
            list.add(value);
        }
    }

    private void addAll(java.util.Collection<String> target,
                        Object value) {
        if (value instanceof Iterable<?> iterable) {
            iterable.forEach(item -> {
                String text = String.valueOf(item).trim();
                if (!text.isBlank()) {
                    target.add(text);
                }
            });
        } else if (value instanceof String text && !text.isBlank()) {
            for (String part : text.split(",")) {
                if (!part.isBlank()) {
                    target.add(part.trim());
                }
            }
        }
    }

    private Instant instant(Date date) {
        return date == null ? null : date.toInstant();
    }

    static String effectiveTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
                ? SearchConstants.DEFAULT_TENANT : tenantId;
    }
}
