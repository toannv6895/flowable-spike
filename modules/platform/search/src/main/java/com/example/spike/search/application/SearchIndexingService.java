package com.example.spike.search.application;

import java.time.Duration;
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

import com.example.spike.content.api.ContentIndexRefreshPort;
import com.example.spike.content.api.ContentQuery;
import com.example.spike.engineshared.api.EngineDefinitionReader;
import com.example.spike.search.api.SearchConstants;
import com.example.spike.search.api.SearchIndexAdmin;
import com.example.spike.search.api.SearchIndexing;
import com.example.spike.search.api.SearchException;
import com.example.spike.search.domain.SearchIndexItem;
import com.example.spike.search.infrastructure.persistence.SearchIndexDirtyEntity;
import com.example.spike.search.infrastructure.persistence.SearchIndexDirtyRepository;
import com.example.spike.search.infrastructure.persistence.SearchRebuildJobEntity;
import com.example.spike.search.infrastructure.persistence.SearchRebuildJobRepository;
import com.example.spike.search.infrastructure.persistence.VariableExtractorDefinitionEntity;
import com.example.spike.search.infrastructure.persistence.VariableExtractorDefinitionRepository;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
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
 *
 * <p>Rebuild (Hub/Inspect-2 cluster B, adversarial S1): no staging
 * generation — the V9 unique keys admit one row per item across
 * item/variable/participant, so a second generation cannot coexist
 * without rewriting every read path. Instead: DB claim per tenant
 * (V30 claim_key, heartbeat + stale reclaim), tenant-scoped paged
 * engine scan, upsert-first into the serving tables, delete-stale
 * afterwards by seen-ids (each candidate re-verified against the
 * engine), and dirty replay of live refreshes that landed during
 * the rebuild. A kill/failure at any point leaves the old index
 * serving (old+new mixed), never empty. The contract stays
 * synchronous: audit SUCCESS still means the rebuild really
 * finished; async is a later, explicit contract change.
 */
@Service
public class SearchIndexingService implements SearchIndexing,
        SearchIndexAdmin, ContentIndexRefreshPort {

    private static final Logger log =
            LoggerFactory.getLogger(SearchIndexingService.class);
    private static final Pattern POLICY_KEY = Pattern.compile(
            "securityPolicyKey\"?\\s*[:=]\\s*\"([^\"]+)\"");
    private static final String DEDUP_RESOURCE =
            SearchIndexingService.class.getName() + ".pending";

    private final SearchIndexPort index;
    private final ContentQuery contentItems;
    private final VariableExtractorService extractor;
    /** Model extractor definitions (B5); null in legacy tests. */
    private final VariableExtractorDefinitionRepository
            extractorDefinitions;
    private final tools.jackson.databind.ObjectMapper
            extractorMapper = new tools.jackson.databind.ObjectMapper();
    /** Transform engine for model extractors; null in legacy tests. */
    private final ExtractorTransform extractorTransform;
    private final AbacAccess abacResources;
    private final EngineDefinitionReader modelingDefinitions;
    private final SearchRebuildJobRepository jobs;
    private final SearchIndexDirtyRepository dirty;
    private final RuntimeService runtimeService;
    private final RepositoryService repositoryService;
    private final HistoryService historyService;
    private final TaskService taskService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final CmmnRepositoryService cmmnRepositoryService;
    private final CmmnHistoryService cmmnHistoryService;
    private final CmmnTaskService cmmnTaskService;
    /** Set while this thread drains dirty rows: replay must not
     *  re-mark the rows it is replaying. */
    private final ThreadLocal<Boolean> drainingDirty =
            ThreadLocal.withInitial(() -> false);

    /**
     * Bounded executor for after-commit work (prod-blocker
     * 2026-12-23): running it synchronously in afterCommit opened a
     * REQUIRES_NEW transaction while the committed caller connection
     * was still checked out (it returns to the pool only after the
     * afterCommit synchronizations run), so at pool-size concurrency
     * every request held one connection and waited for a second.
     * Submitting to this executor releases the caller connection
     * first. The queue is unbounded and submission never runs
     * inline (ADR-0004): a bounded queue with CallerRuns
     * reintroduces the inline second-connection wait once
     * sustained concurrency fills it, because the executor
     * threads are themselves starved of pool connections by the
     * request threads holding theirs in afterCommit. Queued
     * refreshes drain as the pool frees; nothing is dropped.
     */
    private final java.util.concurrent.ThreadPoolExecutor afterCommitExecutor =
            new java.util.concurrent.ThreadPoolExecutor(4, 4, 60,
                    java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>(),
                    runnable -> {
                        Thread thread = new Thread(runnable,
                                "search-after-commit");
                        thread.setDaemon(true);
                        return thread;
                    });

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

    /**
     * Legacy constructor without model extractor definitions
     * (existing tests); production uses the @Autowired one.
     */
    public SearchIndexingService(SearchIndexPort index,
                                 ContentQuery contentItems,
                                 VariableExtractorService extractor,
                                 AbacAccess abacResources,
                                 EngineDefinitionReader modelingDefinitions,
                                 SearchRebuildJobRepository jobs,
                                 SearchIndexDirtyRepository dirty,
                                 RuntimeService runtimeService,
                                 RepositoryService repositoryService,
                                 HistoryService historyService,
                                 TaskService taskService,
                                 CmmnRuntimeService cmmnRuntimeService,
                                 CmmnRepositoryService cmmnRepositoryService,
                                 CmmnHistoryService cmmnHistoryService,
                                 CmmnTaskService cmmnTaskService) {
        this(index, contentItems, extractor, null, null, abacResources,
                modelingDefinitions, jobs, dirty, runtimeService,
                repositoryService, historyService, taskService,
                cmmnRuntimeService, cmmnRepositoryService,
                cmmnHistoryService, cmmnTaskService);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SearchIndexingService(SearchIndexPort index,
                                 ContentQuery contentItems,
                                 VariableExtractorService extractor,
                                 VariableExtractorDefinitionRepository
                                         extractorDefinitions,
                                 ExtractorTransform extractorTransform,
                                 AbacAccess abacResources,
                                 EngineDefinitionReader modelingDefinitions,
                                 SearchRebuildJobRepository jobs,
                                 SearchIndexDirtyRepository dirty,
                                 RuntimeService runtimeService,
                                 RepositoryService repositoryService,
                                 HistoryService historyService,
                                 TaskService taskService,
                                 CmmnRuntimeService cmmnRuntimeService,
                                 CmmnRepositoryService cmmnRepositoryService,
                                 CmmnHistoryService cmmnHistoryService,
                                 CmmnTaskService cmmnTaskService) {
        this.index = index;
        this.contentItems = contentItems;
        this.extractor = extractor;
        this.extractorDefinitions = extractorDefinitions;
        this.extractorTransform = extractorTransform;
        this.abacResources = abacResources;
        this.modelingDefinitions = modelingDefinitions;
        this.jobs = jobs;
        this.dirty = dirty;
        this.runtimeService = runtimeService;
        this.repositoryService = repositoryService;
        this.historyService = historyService;
        this.taskService = taskService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.cmmnHistoryService = cmmnHistoryService;
        this.cmmnTaskService = cmmnTaskService;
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

    /**
     * W2-GEN-5 stale half: content deleted task documents (content
     * or Hub API); refresh each task row after commit so the deleted
     * document names leave the searchable text. Same after-commit
     * contract as every Work hook.
     */
    @Override
    public void taskDocumentsDeleted(String tenantId,
                                     java.util.Collection<String> taskIds) {
        if (taskIds == null) {
            return;
        }
        for (String taskId : taskIds) {
            scheduleRefresh(tenantId, SearchConstants.TYPE_TASK,
                    taskId, null);
        }
    }

    public void scheduleRefresh(String tenantHint, String type,
                                String itemId, String hintStatus) {
        if (itemId == null || itemId.isBlank()) {
            return;
        }
        // No outer transaction around the refresh (integrator
        // 2026-12-24): the index upsert runs each attempt in its
        // own REQUIRES_NEW transaction for the concurrent-insert
        // retry, so wrapping the refresh in a transaction held one
        // pool connection idle while the upsert waited for a
        // second. With the after-commit executor at 4 threads and
        // a 4-connection pool that self-deadlocked until the
        // connection timeout (Wave4RegressionTest, ADR-0004 shape
        // one level down). Engine reads, the upsert and the
        // best-effort dirty mark each run in their own short
        // transaction instead; the executor thread never carries
        // the just-committed caller transaction.
        Runnable refresh = () -> {
            try {
                refresh(type, itemId, hintStatus, tenantHint);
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
            markDirtyIfClaimed(item.tenantId(), type, itemId,
                    hintStatus);
            return;
        }
        if (hintStatus == null) {
            // Gone with no lifecycle hint (e.g. task entity deleted
            // on termination): if a rebuild is running it may have
            // scanned this id already, so record the change for
            // dirty replay instead of leaving a resurrected row.
            for (String tenant : knownTenants(tenantHint)) {
                markDirtyIfClaimed(tenant, type, itemId, null);
            }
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
            markDirtyIfClaimed(tenant, type, itemId, hintStatus);
        }
    }

    /**
     * Record a live change for replay when an index job holds the
     * tenant claim. Without a claim holder the refresh above is
     * already the final state and no dirty row is needed.
     */
    private void markDirtyIfClaimed(String tenant, String type,
                                    String itemId, String hintStatus) {
        try {
            if (Boolean.TRUE.equals(drainingDirty.get())
                    || !jobs.existsByClaimKey(tenant)) {
                return;
            }
            SearchIndexDirtyEntity row = new SearchIndexDirtyEntity();
            row.setTenantId(tenant);
            row.setItemType(type);
            row.setItemId(itemId);
            row.setHintStatus(hintStatus);
            row.setChangedAt(Instant.now());
            dirty.save(row);
        } catch (RuntimeException e) {
            // The live refresh already applied; a lost dirty row
            // (e.g. concurrent mark of the same item) must never
            // break the caller. The claim holder's stale
            // re-verification + indexedAt guard still protect the
            // final state.
            log.warn("Dirty mark failed for {}/{} tenant {}: {}",
                    type, itemId, tenant, e.getMessage());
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
            markDirtyIfClaimed(effectiveTenant(tenantId), type, itemId,
                    status);
        }
    }

    // --- rebuild / purge / extractor reindex / status ---

    /**
     * Full tenant rebuild from runtime + history, safe to kill at
     * any point: claim first (409 when another job holds the
     * tenant), scan tenant-scoped by page, upsert into the serving
     * index, only then delete stale rows the scan did not see, then
     * replay live changes recorded while rebuilding. Synchronous:
     * the returned job is completed/failed, never queued.
     */
    @Override
    public Map<String, Object> rebuild(String tenantId) {
        String tenant = effectiveTenant(tenantId);
        SearchRebuildJobEntity job;
        try {
            job = claim(tenant, SearchConstants.JOB_KIND_FULL, null,
                    null);
        } catch (SearchException conflict) {
            return conflictView(tenant, SearchConstants.JOB_KIND_FULL,
                    conflict);
        }
        Instant startedAt = job.getStartedAt();
        try {
            Map<String, Set<String>> seen = new LinkedHashMap<>();
            long cases = rebuildType(job, tenant,
                    SearchConstants.TYPE_CASE, seen);
            long processes = rebuildType(job, tenant,
                    SearchConstants.TYPE_PROCESS, seen);
            long tasks = rebuildType(job, tenant,
                    SearchConstants.TYPE_TASK, seen);
            job.setCaseCount(cases);
            job.setProcessCount(processes);
            job.setTaskCount(tasks);
            checkpoint(job, SearchConstants.PHASE_PURGE_STALE);
            long purged = purgeStale(job, tenant, seen, startedAt);
            job.setPurgedCount(purged);
            checkpoint(job, SearchConstants.PHASE_DRAIN_DIRTY);
            drainDirty(job, tenant);
            // A full rebuild applied the current extractors to
            // every row it scanned, so deferred extractor
            // reindexes queued BEFORE it started are superseded
            // (QA D2). Jobs queued during the rebuild carry a
            // newer definition change and replay on claim release
            // (see finish/replayQueuedExtractorJobs).
            jobs.completeQueued(tenant,
                    SearchConstants.JOB_KIND_EXTRACTOR,
                    SearchConstants.JOB_QUEUED,
                    SearchConstants.JOB_COMPLETED,
                    "superseded-by-rebuild", Instant.now(),
                    startedAt);
            return finish(job, SearchConstants.JOB_COMPLETED, null);
        } catch (RuntimeException e) {
            log.error("Search index rebuild failed for tenant {}: {}",
                    tenant, e.getMessage(), e);
            return finish(job, SearchConstants.JOB_FAILED,
                    e.getMessage());
        }
    }

    /**
     * Admin purge: replay dirty rows left by a killed rebuild and
     * delete orphan variable/participant rows, under the same
     * claim. Item rows are never purged here (retention policy).
     */
    @Override
    public Map<String, Object> purge(String tenantId) {
        String tenant = effectiveTenant(tenantId);
        SearchRebuildJobEntity job;
        try {
            job = claim(tenant, SearchConstants.JOB_KIND_PURGE, null,
                    null);
        } catch (SearchException conflict) {
            return conflictView(tenant, SearchConstants.JOB_KIND_PURGE,
                    conflict);
        }
        try {
            checkpoint(job, SearchConstants.PHASE_DRAIN_DIRTY);
            long replayed = drainDirty(job, tenant);
            checkpoint(job, SearchConstants.PHASE_PURGE_ORPHANS);
            SearchIndexPort.PurgeResult orphans =
                    index.purgeOrphans(tenant);
            job.setPurgedCount(orphans.variableRows()
                    + orphans.participantRows());
            Map<String, Object> view = finish(job,
                    SearchConstants.JOB_COMPLETED, null);
            Map<String, Object> purged = new LinkedHashMap<>();
            purged.put("variableRows", orphans.variableRows());
            purged.put("participantRows", orphans.participantRows());
            purged.put("dirtyReplayed", replayed);
            view.put("purged", purged);
            return view;
        } catch (RuntimeException e) {
            log.error("Search index purge failed for tenant {}: {}",
                    tenant, e.getMessage(), e);
            return finish(job, SearchConstants.JOB_FAILED,
                    e.getMessage());
        }
    }

    /**
     * Scoped reindex after an extractor change: refresh every row
     * in the extractor scope (own items + inheriting tasks) from
     * the engine so a widened extractor takes effect, and delete
     * scope rows whose item is gone from runtime and history.
     * Narrowing was already scrubbed synchronously by
     * {@link VariableExtractorService}; this runs under the tenant
     * claim, or defers as a queued job (extractorStale in status)
     * when a rebuild already holds it — that rebuild applies the
     * new extractor and supersedes the queued job.
     */
    public Map<String, Object> reindexExtractorScope(String tenantId,
                                                     String type,
                                                     String definitionKey) {
        String tenant = effectiveTenant(tenantId);
        return reindexCandidates(tenant, type, definitionKey,
                () -> extractor.scopeCandidates(tenant, type,
                        definitionKey), REPLAY_LEGACY);
    }

    /**
     * Model-extractor lifecycle scope (B7, D8): what a deploy or
     * delete of one definition touches. {@code scopeDefinitionKeys}
     * are the filter scope keys of the old+new definition (empty =
     * unscoped, every item of the extended type); removed targets
     * are the virtual-variable / custom-field names the new version
     * no longer produces (all of them on delete), computed by the
     * definition service diff.
     *
     * <p>Integration point (BE-A): after deploy/delete commits,
     * call {@link #reindexExtractorScope(String,
     * ExtractorReindexScope)} — it scrubs removed targets
     * synchronously first, then scoped-reindexes under the tenant
     * claim (queued + extractorStale when a rebuild holds it).
     */
    public record ExtractorReindexScope(
            String extendsType, String extractorKey,
            Set<String> scopeDefinitionKeys,
            Set<String> removedVariableTargets,
            Set<String> removedCustomTargets) {

        public ExtractorReindexScope {
            scopeDefinitionKeys = scopeDefinitionKeys == null
                    ? Set.of() : Set.copyOf(scopeDefinitionKeys);
            removedVariableTargets = removedVariableTargets == null
                    ? Set.of() : Set.copyOf(removedVariableTargets);
            removedCustomTargets = removedCustomTargets == null
                    ? Set.of() : Set.copyOf(removedCustomTargets);
        }
    }

    /**
     * Deploy/delete lifecycle (B7): synchronous scrub of removed
     * targets, then scoped reindex so widened/changed extractors
     * take effect. Scrub runs even when the reindex defers behind
     * a rebuild claim — a revoked target must not stay findable.
     */
    public Map<String, Object> reindexExtractorScope(
            String tenantId, ExtractorReindexScope scope) {
        String tenant = effectiveTenant(tenantId);
        SearchIndexPort.ScrubResult scrub =
                scrubExtractorTargets(tenant, scope);
        Map<String, Object> view = reindexCandidates(tenant,
                scope.extendsType(), scope.extractorKey(),
                () -> modelScopeCandidates(tenant, scope),
                REPLAY_MODEL);
        view.put("scrubbedItems", scrub.itemsChanged());
        view.put("scrubbedVariables", scrub.variablesRemoved());
        return view;
    }

    /**
     * Schedule the scoped reindex after a definition deploy/delete
     * (B7, D8): the caller already scrubbed removed targets
     * synchronously inside its transaction, so this runs the
     * reindex after that transaction commits, on the after-commit
     * executor (never synchronously in afterCommit — pool
     * self-deadlock, prod-blocker 2026-12-23). Under a held rebuild
     * claim the reindex defers as a queued job (extractorStale).
     * The removed-target sets are cleared: scrub is done and
     * committed with the definition change.
     */
    public void scheduleExtractorReindex(String tenantId,
                                        ExtractorReindexScope scope) {
        String tenant = effectiveTenant(tenantId);
        ExtractorReindexScope reindexOnly = new ExtractorReindexScope(
                scope.extendsType(), scope.extractorKey(),
                scope.scopeDefinitionKeys(), Set.of(), Set.of());
        Runnable reindex = () -> {
            try {
                reindexExtractorScope(tenant, reindexOnly);
            } catch (RuntimeException e) {
                log.error("Extractor reindex failed for tenant {} "
                        + "{}/{}: {}", tenant, scope.extendsType(),
                        scope.extractorKey(), e.getMessage(), e);
            }
        };
        if (TransactionSynchronizationManager
                .isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            afterCommitExecutor.execute(reindex);
                        }
                    });
        } else {
            afterCommitExecutor.execute(reindex);
        }
    }

    /**
     * Remove the scope's revoked targets from serving rows:
     * variables_json equivalent (item variables), custom fields
     * and search_text together, indexedAt bumped so pre-scrub
     * snapshots lose the upsert guard. Delegates to the adapter's
     * transactional scrubExtractor (B6) when available.
     */
    public SearchIndexPort.ScrubResult scrubExtractorTargets(
            String tenantId, ExtractorReindexScope scope) {
        String tenant = effectiveTenant(tenantId);
        if (scope.removedVariableTargets().isEmpty()
                && scope.removedCustomTargets().isEmpty()) {
            return new SearchIndexPort.ScrubResult(0, 0);
        }
        // Prefer the adapter's transactional scrub (B6, QA D1):
        // separated virtual/custom targets, scope-limited, only
        // rows stamped with this extractor key. Fall back to
        // item-level scrub for adapters without it (test fakes),
        // with the same provenance rule.
        if (scope.extractorKey() != null) {
            try {
                return index.scrubExtractor(tenant,
                        new SearchIndexPort.ScrubScope(
                                scope.extendsType(),
                                scope.scopeDefinitionKeys(),
                                scope.extractorKey(),
                                scope.removedVariableTargets(),
                                scope.removedCustomTargets()),
                        SearchText::of);
            } catch (UnsupportedOperationException unsupported) {
                // Fall through to the item-level scrub below.
            }
        }
        long itemsChanged = 0;
        long removed = 0;
        for (SearchIndexItem item
                : modelScopeCandidates(tenant, scope)) {
            Map<String, Object> variables =
                    new LinkedHashMap<>(item.variables());
            Map<String, SearchIndexItem.Provenance> provenance =
                    new LinkedHashMap<>(item.virtualProvenance());
            long before = variables.size();
            // Only virtual variables this definition produced.
            variables.keySet().removeIf(name ->
                    scope.removedVariableTargets().contains(name)
                            && provenance.get(name) != null
                            && scope.extractorKey() != null
                            && scope.extractorKey().equals(
                                    provenance.get(name)
                                            .extractorKey()));
            provenance.keySet().retainAll(variables.keySet());
            Map<String, SearchIndexItem.CustomField> custom =
                    new LinkedHashMap<>(item.customFields());
            long customBefore = custom.size();
            custom.values().removeIf(field ->
                    scope.removedCustomTargets()
                                    .contains(field.name())
                            && scope.extractorKey() != null
                            && scope.extractorKey().equals(
                                    field.extractorKey()));
            long delta = before - variables.size()
                    + customBefore - custom.size();
            if (delta == 0) {
                continue;
            }
            SearchIndexItem draft = item.withExtracted(variables,
                    custom, provenance, null);
            index.upsert(item.withExtracted(variables, custom,
                    provenance, SearchText.of(draft)));
            itemsChanged++;
            removed += delta;
        }
        return new SearchIndexPort.ScrubResult(itemsChanged, removed);
    }

    /**
     * Rows a model definition touches: items of the extended type
     * (tasks inherit case/process definitions), narrowed by filter
     * scope keys against own/parent definition key. A task whose
     * parent is not indexed cannot be proven unrelated and is
     * included (over-scrub/over-reindex is the safe direction,
     * same rule as the legacy ExtractorScope).
     */
    private List<SearchIndexItem> modelScopeCandidates(
            String tenant, ExtractorReindexScope scope) {
        List<SearchIndexItem> tenantItems = index.query(
                new SearchIndexPort.Criteria(tenant, null, null, null,
                        null, null, null, null, null, true));
        Map<String, SearchIndexItem> byId = new LinkedHashMap<>();
        tenantItems.forEach(item -> byId.put(item.id(), item));
        List<SearchIndexItem> result = new ArrayList<>();
        for (SearchIndexItem item : tenantItems) {
            boolean direct = switch (scope.extendsType()) {
                case ExtractorDefinition.EXTENDS_TASKS ->
                        SearchConstants.TYPE_TASK.equals(item.type());
                case ExtractorDefinition.EXTENDS_CASE_INSTANCES ->
                        SearchConstants.TYPE_CASE.equals(item.type());
                case ExtractorDefinition.EXTENDS_PROCESS_INSTANCES ->
                        SearchConstants.TYPE_PROCESS
                                .equals(item.type());
                case ExtractorDefinition.EXTENDS_WORK -> true;
                default -> false;
            };
            boolean inheritedTask = SearchConstants.TYPE_TASK
                    .equals(item.type())
                    && (ExtractorDefinition.EXTENDS_CASE_INSTANCES
                                    .equals(scope.extendsType())
                            && "cmmn".equals(item.scopeType())
                        || ExtractorDefinition
                                    .EXTENDS_PROCESS_INSTANCES
                                    .equals(scope.extendsType())
                            && "bpmn".equals(item.scopeType()));
            if (!direct && !inheritedTask) {
                continue;
            }
            if (scope.scopeDefinitionKeys().isEmpty()
                    || scope.scopeDefinitionKeys()
                            .contains(item.definitionKey())) {
                result.add(item);
                continue;
            }
            if (SearchConstants.TYPE_TASK.equals(item.type())) {
                SearchIndexItem parent = item.parentId() == null
                        ? null : byId.get(item.parentId());
                if (parent == null || scope.scopeDefinitionKeys()
                        .contains(parent.definitionKey())) {
                    result.add(item);
                }
            }
        }
        return result;
    }

    /** Queued-job replay kinds, encoded in the job phase. */
    private static final String REPLAY_MODEL = "model";
    private static final String REPLAY_LEGACY = "legacy";
    private static final String PHASE_DEFERRED_PREFIX = "deferred:";
    /** Tenants with a replay loop running in this JVM. */
    private final java.util.Set<String> replayingTenants =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    private Map<String, Object> reindexCandidates(
            String tenant, String scopeType, String scopeKey,
            java.util.function.Supplier<List<SearchIndexItem>>
                    candidatesSupplier,
            String replayKind) {
        SearchRebuildJobEntity job;
        try {
            job = claim(tenant, SearchConstants.JOB_KIND_EXTRACTOR,
                    scopeType, scopeKey);
        } catch (SearchException conflict) {
            // QA D2: the queued row carries enough to replay
            // (kind in phase, scope type/key in their columns);
            // finish() of the claim holder replays it. Model
            // replay reindexes unscoped for the extended type —
            // wider than the original scope keys, always correct
            // because rows rewrite from current definitions.
            SearchRebuildJobEntity queued = newJob(tenant,
                    SearchConstants.JOB_KIND_EXTRACTOR, scopeType,
                    scopeKey);
            queued.setStatus(SearchConstants.JOB_QUEUED);
            queued.setPhase(PHASE_DEFERRED_PREFIX + replayKind);
            jobs.save(queued);
            Map<String, Object> view = jobView(queued);
            view.put("deferred", true);
            return view;
        }
        return runReindex(job, tenant, scopeType, scopeKey,
                candidatesSupplier);
    }

    private Map<String, Object> runReindex(
            SearchRebuildJobEntity job, String tenant,
            String scopeType, String scopeKey,
            java.util.function.Supplier<List<SearchIndexItem>>
                    candidatesSupplier) {
        try {
            checkpoint(job, SearchConstants.PHASE_REINDEX);
            List<SearchIndexItem> candidates =
                    candidatesSupplier.get();
            long refreshed = 0;
            long removed = 0;
            int done = 0;
            for (SearchIndexItem candidate : candidates) {
                SearchIndexItem item = buildItem(candidate.type(),
                        candidate.id());
                if (item == null) {
                    index.delete(tenant, candidate.type(),
                            candidate.id());
                    removed++;
                } else if (tenant.equals(item.tenantId())) {
                    index.upsert(item);
                    refreshed++;
                }
                if (++done % SearchConstants.REBUILD_CHECKPOINT_ITEMS
                        == 0) {
                    checkpoint(job, SearchConstants.PHASE_REINDEX);
                }
            }
            job.setPurgedCount(removed);
            checkpoint(job, SearchConstants.PHASE_DRAIN_DIRTY);
            drainDirty(job, tenant);
            Map<String, Object> view = finish(job,
                    SearchConstants.JOB_COMPLETED, null);
            view.put("reindexed", refreshed);
            view.put("removedStale", removed);
            return view;
        } catch (RuntimeException e) {
            log.error("Extractor reindex failed for tenant {} {}/{}: {}",
                    tenant, scopeType, scopeKey, e.getMessage(), e);
            return finish(job, SearchConstants.JOB_FAILED,
                    e.getMessage());
        }
    }

    /**
     * QA D2 replay: when a claim holder finishes, queued
     * extractor reindexes run instead of sitting stale forever.
     * Each queued job is claimed atomically (conditional update:
     * still queued + no claim holder); losing that race means
     * another holder/replay owns the tenant and will replay on
     * its own finish.
     *
     * <p>QA D2a: the drain loops until the queue is empty — no
     * pass cap. A finish trigger landing mid-drain is swallowed
     * by {@link #replayingTenants}, so a capped loop stranded
     * every job past the cap; each pass consumes exactly one
     * queued job (it leaves QUEUED via finish), so the loop
     * only stays alive while real queued work keeps arriving.
     * After releasing the tenant marker the queue is re-checked:
     * a job queued between the empty check and the marker
     * release (its trigger swallowed the same way) re-enters
     * the drain instead of stranding.
     *
     * <p>QA D2b: stale claim holders are reclaimed before
     * claiming, with the same heartbeat cutoff as
     * {@link #claim} — a holder killed mid-job (heartbeat
     * expired, finish never runs) must not block claimQueued
     * forever. A live holder's heartbeat is fresh, so reclaim
     * is a no-op and claimQueued still loses to it.
     */
    void replayQueuedExtractorJobs(String tenant) {
        while (true) {
            if (!replayingTenants.add(tenant)) {
                return; // A drain is running; it re-checks at exit.
            }
            boolean claimHeldElsewhere = false;
            boolean failed = false;
            try {
                reclaimStale(tenant);
                while (true) {
                    List<SearchRebuildJobEntity> queued = jobs
                            .findByTenantIdAndKindAndStatusOrderByStartedAtAsc(
                                    tenant,
                                    SearchConstants.JOB_KIND_EXTRACTOR,
                                    SearchConstants.JOB_QUEUED);
                    if (queued == null || queued.isEmpty()) {
                        break;
                    }
                    SearchRebuildJobEntity next = queued.get(0);
                    // Capture before claimQueued/setPhase overwrite
                    // the deferred phase that encodes the kind.
                    boolean model = isModelReplay(next);
                    int claimed = jobs.claimQueued(next.getId(),
                            tenant, SearchConstants.JOB_QUEUED,
                            SearchConstants.JOB_RUNNING,
                            SearchConstants.PHASE_REINDEX,
                            Instant.now());
                    if (claimed == 0) {
                        // Live claim held elsewhere; its finish
                        // replays. (A stale holder was reclaimed
                        // above, so this is not a dead holder.)
                        claimHeldElsewhere = true;
                        break;
                    }
                    next.setStatus(SearchConstants.JOB_RUNNING);
                    next.setClaimKey(tenant);
                    next.setPhase(SearchConstants.PHASE_REINDEX);
                    String scopeType = next.getScopeType();
                    String scopeKey = next.getScopeDefinitionKey();
                    runReindex(next, tenant, scopeType, scopeKey,
                            () -> model
                                    ? modelScopeCandidates(tenant,
                                            new ExtractorReindexScope(
                                                    scopeType, scopeKey,
                                                    Set.of(), Set.of(),
                                                    Set.of()))
                                    : extractor.scopeCandidates(tenant,
                                            scopeType, scopeKey));
                }
            } catch (RuntimeException e) {
                failed = true;
                log.error("Queued extractor replay failed for"
                        + " tenant {}: {}", tenant, e.getMessage(), e);
            } finally {
                replayingTenants.remove(tenant);
            }
            if (claimHeldElsewhere || failed) {
                return;
            }
            // QA D2a race close: a trigger swallowed while this
            // drain held the marker may have queued work after
            // the empty check. Re-drain if so; if another drain
            // grabbed the marker first, the add at loop top
            // returns and that drain owns the re-check. On a
            // failed drain we return above instead of spinning
            // on a persistent error — the next finish/trigger
            // (or stale reclaim) retries.
            try {
                List<SearchRebuildJobEntity> remaining = jobs
                        .findByTenantIdAndKindAndStatusOrderByStartedAtAsc(
                                tenant,
                                SearchConstants.JOB_KIND_EXTRACTOR,
                                SearchConstants.JOB_QUEUED);
                if (remaining == null || remaining.isEmpty()) {
                    return;
                }
            } catch (RuntimeException e) {
                log.error("Queued extractor replay re-check failed"
                        + " for tenant {}: {}", tenant,
                        e.getMessage(), e);
                return;
            }
        }
    }

    /**
     * Reclaim claim holders whose heartbeat expired (process
     * killed mid-job): mark failed and free the claim, with the
     * one shared cutoff. Used by {@link #claim} and by queued
     * replay (QA D2b).
     */
    private void reclaimStale(String tenant) {
        Instant now = Instant.now();
        jobs.reclaimStale(tenant, SearchConstants.JOB_RUNNING,
                SearchConstants.JOB_FAILED,
                now.minus(Duration.ofMinutes(
                        SearchConstants.REBUILD_STALE_HEARTBEAT_MINUTES)),
                now, "reclaimed: heartbeat expired, rebuild process"
                        + " presumed killed; serving index untouched");
    }

    private boolean isModelReplay(SearchRebuildJobEntity job) {
        String phase = job.getPhase();
        if (phase != null
                && phase.startsWith(PHASE_DEFERRED_PREFIX)) {
            return REPLAY_MODEL.equals(
                    phase.substring(PHASE_DEFERRED_PREFIX.length()));
        }
        // Pre-fix queued rows ("deferred-claim-held"): model jobs
        // carry an extends type, legacy jobs an item type.
        return ExtractorDefinition.EXTENDS_TYPES.contains(
                job.getScopeType());
    }

    /**
     * Acquire the per-tenant index claim as a running job row.
     * Stale holders (heartbeat expired: process killed) are
     * reclaimed first; a live holder means 409 with its job id.
     * The unique claim_key index is the cross-node lock — the old
     * {@code synchronized} only ever locked one JVM.
     */
    private SearchRebuildJobEntity claim(String tenant, String kind,
                                         String scopeType,
                                         String scopeKey) {
        Instant now = Instant.now();
        reclaimStale(tenant);
        SearchRebuildJobEntity job = newJob(tenant, kind, scopeType,
                scopeKey);
        job.setStatus(SearchConstants.JOB_RUNNING);
        job.setPhase(SearchConstants.PHASE_SCAN);
        job.setHeartbeatAt(now);
        job.setClaimKey(tenant);
        try {
            return jobs.saveAndFlush(job);
        } catch (DataIntegrityViolationException race) {
            String holder = jobs.findByClaimKey(tenant)
                    .map(SearchRebuildJobEntity::getId)
                    .orElse("unknown");
            throw SearchException.rebuildInProgress(
                    "Search index job " + holder + " already running"
                            + " for tenant " + tenant);
        }
    }

    private Map<String, Object> conflictView(String tenant,
                                             String kind,
                                             SearchException e) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("tenantId", tenant);
        view.put("kind", kind);
        view.put("status", SearchConstants.JOB_CONFLICT);
        view.put("error", e.getMessage());
        view.put("activeJob", jobs.findByClaimKey(tenant)
                .map(this::jobView).orElse(null));
        return view;
    }

    private SearchRebuildJobEntity newJob(String tenant, String kind,
                                          String scopeType,
                                          String scopeKey) {
        SearchRebuildJobEntity job = new SearchRebuildJobEntity();
        job.setId(UUID.randomUUID().toString());
        job.setTenantId(tenant);
        job.setKind(kind);
        job.setScopeType(scopeType);
        job.setScopeDefinitionKey(scopeKey);
        job.setStartedAt(Instant.now());
        return job;
    }

    private Map<String, Object> finish(SearchRebuildJobEntity job,
                                       String status, String error) {
        boolean heldClaim = job.getClaimKey() != null;
        job.setStatus(status);
        job.setErrorMessage(error);
        job.setFinishedAt(Instant.now());
        job.setHeartbeatAt(Instant.now());
        job.setClaimKey(null);
        jobs.save(job);
        if (heldClaim) {
            // QA D2: claim released — replay queued extractor
            // reindexes on the executor (never inline: finish may
            // run inside a request/rebuild call stack).
            String tenant = job.getTenantId();
            afterCommitExecutor.execute(
                    () -> replayQueuedExtractorJobs(tenant));
        }
        return jobView(job);
    }

    /**
     * Heartbeat + phase checkpoint. Also the fault-injection seam
     * for kill-mid-rebuild tests (subclass and throw): production
     * behaviour is only the job-row update.
     */
    protected void onRebuildCheckpoint(String phase, String tenant) {
    }

    private void checkpoint(SearchRebuildJobEntity job, String phase) {
        job.setPhase(phase);
        job.setHeartbeatAt(Instant.now());
        jobs.save(job);
        onRebuildCheckpoint(phase, job.getTenantId());
    }

    /**
     * Scan + upsert one item type. Ids are collected tenant-scoped
     * by page first (never {@code .list()} over all tenants), then
     * each item is rebuilt from the engine and upserted; an item
     * that vanished between scan and build is dropped from the
     * seen set so the stale phase can purge its row.
     */
    private long rebuildType(SearchRebuildJobEntity job, String tenant,
                             String type,
                             Map<String, Set<String>> seenByType) {
        checkpoint(job, SearchConstants.PHASE_SCAN + ":" + type);
        Set<String> seen = scanIds(tenant, type);
        checkpoint(job, SearchConstants.PHASE_UPSERT + ":" + type);
        long count = 0;
        int done = 0;
        for (String id : new ArrayList<>(seen)) {
            SearchIndexItem item = buildItem(type, id);
            if (item == null || !tenant.equals(item.tenantId())) {
                seen.remove(id);
            } else {
                index.upsert(item);
                count++;
            }
            if (++done % SearchConstants.REBUILD_CHECKPOINT_ITEMS
                    == 0) {
                checkpoint(job,
                        SearchConstants.PHASE_UPSERT + ":" + type);
            }
        }
        seenByType.put(type, seen);
        return count;
    }

    /**
     * Delete rows the scan did not see and that no live refresh
     * touched after the rebuild started. Every candidate is
     * re-verified against the engine first: a scan skip (paging
     * over a mutating set) re-upserts instead of deleting a live
     * item.
     */
    private long purgeStale(SearchRebuildJobEntity job, String tenant,
                            Map<String, Set<String>> seenByType,
                            Instant indexedBefore) {
        long purged = 0;
        for (String type : SearchConstants.ITEM_TYPES) {
            List<String> candidates = index.staleCandidates(tenant,
                    type, seenByType.getOrDefault(type, Set.of()),
                    indexedBefore);
            int done = 0;
            for (String id : candidates) {
                SearchIndexItem item = buildItem(type, id);
                if (item != null && tenant.equals(item.tenantId())) {
                    index.upsert(item);
                } else {
                    index.delete(tenant, type, id);
                    purged++;
                }
                if (++done % SearchConstants.REBUILD_CHECKPOINT_ITEMS
                        == 0) {
                    checkpoint(job,
                            SearchConstants.PHASE_PURGE_STALE);
                }
            }
        }
        return purged;
    }

    /**
     * Replay live changes recorded during the claim, from the
     * engine, until the dirty table drains (bounded rounds; rows
     * left by a continuously-written tenant stay for the next
     * drain and are reported, never silently dropped — the live
     * refresh already applied to the serving index either way).
     */
    private long drainDirty(SearchRebuildJobEntity job, String tenant) {
        long replayed = 0;
        drainingDirty.set(true);
        try {
            for (int round = 0;
                    round < SearchConstants.DIRTY_DRAIN_MAX_ROUNDS;
                    round++) {
                List<SearchIndexDirtyEntity> rows = dirty
                        .findByTenantIdOrderByChangedAtAsc(tenant);
                if (rows.isEmpty()) {
                    return replayed;
                }
                for (SearchIndexDirtyEntity row : rows) {
                    SearchIndexItem item = buildItem(row.getItemType(),
                            row.getItemId());
                    if (item != null
                            && tenant.equals(item.tenantId())) {
                        refresh(row.getItemType(), row.getItemId(),
                                row.getHintStatus(), tenant);
                    } else if (row.getHintStatus() == null) {
                        // Gone from runtime and history with no
                        // lifecycle to keep: purge the row instead
                        // of resurrecting it from the rebuild scan.
                        index.delete(tenant, row.getItemType(),
                                row.getItemId());
                    } else {
                        refresh(row.getItemType(), row.getItemId(),
                                row.getHintStatus(), tenant);
                    }
                    dirty.deleteDirty(tenant, row.getItemType(),
                            row.getItemId());
                    replayed++;
                }
                checkpoint(job, SearchConstants.PHASE_DRAIN_DIRTY);
            }
            log.warn("Dirty drain for tenant {} left {} rows after {}"
                    + " rounds; live refreshes already applied, next"
                    + " rebuild/purge replays the rest", tenant,
                    dirty.countByTenantId(tenant),
                    SearchConstants.DIRTY_DRAIN_MAX_ROUNDS);
            return replayed;
        } finally {
            drainingDirty.set(false);
        }
    }

    private SearchIndexItem buildItem(String type, String id) {
        return switch (type) {
            case SearchConstants.TYPE_CASE -> caseItem(id);
            case SearchConstants.TYPE_PROCESS -> processItem(id);
            case SearchConstants.TYPE_TASK -> taskItem(id);
            default -> null;
        };
    }

    // --- tenant-scoped paged engine scan ---

    private Set<String> scanIds(String tenant, String type) {
        Set<String> seen = new LinkedHashSet<>();
        switch (type) {
            case SearchConstants.TYPE_CASE -> {
                pageIds(first -> {
                    var query = cmmnRuntimeService
                            .createCaseInstanceQuery();
                    if (isDefault(tenant)) {
                        query.caseInstanceWithoutTenantId();
                    } else {
                        query.caseInstanceTenantId(tenant);
                    }
                    return query.orderByStartTime().asc()
                            .listPage(first,
                                    SearchConstants.REBUILD_PAGE_SIZE)
                            .stream().map(CaseInstance::getId)
                            .toList();
                }, seen);
                pageIds(first -> {
                    var query = cmmnHistoryService
                            .createHistoricCaseInstanceQuery()
                            .finished();
                    if (isDefault(tenant)) {
                        query.caseInstanceWithoutTenantId();
                    } else {
                        query.caseInstanceTenantId(tenant);
                    }
                    return query.orderByStartTime().asc()
                            .listPage(first,
                                    SearchConstants.REBUILD_PAGE_SIZE)
                            .stream()
                            .map(HistoricCaseInstance::getId)
                            .toList();
                }, seen);
            }
            case SearchConstants.TYPE_PROCESS -> {
                pageIds(first -> {
                    var query = runtimeService
                            .createProcessInstanceQuery();
                    if (isDefault(tenant)) {
                        query.processInstanceWithoutTenantId();
                    } else {
                        query.processInstanceTenantId(tenant);
                    }
                    return query.orderByStartTime().asc()
                            .listPage(first,
                                    SearchConstants.REBUILD_PAGE_SIZE)
                            .stream().map(ProcessInstance::getId)
                            .toList();
                }, seen);
                pageIds(first -> {
                    var query = historyService
                            .createHistoricProcessInstanceQuery()
                            .finished();
                    if (isDefault(tenant)) {
                        query.processInstanceWithoutTenantId();
                    } else {
                        query.processInstanceTenantId(tenant);
                    }
                    return query.orderByProcessInstanceStartTime()
                            .asc()
                            .listPage(first,
                                    SearchConstants.REBUILD_PAGE_SIZE)
                            .stream()
                            .map(HistoricProcessInstance::getId)
                            .toList();
                }, seen);
            }
            case SearchConstants.TYPE_TASK -> {
                pageIds(first -> tenantTaskIds(tenant, true, first),
                        seen);
                pageIds(first -> tenantTaskIds(tenant, false, first),
                        seen);
                pageIds(first -> historicTaskIds(tenant, true, first),
                        seen);
                pageIds(first -> historicTaskIds(tenant, false, first),
                        seen);
            }
            default -> {
            }
        }
        return seen;
    }

    private List<String> tenantTaskIds(String tenant, boolean bpmn,
                                       int first) {
        var query = bpmn ? taskService.createTaskQuery()
                : cmmnTaskService.createTaskQuery();
        if (isDefault(tenant)) {
            query.taskWithoutTenantId();
        } else {
            query.taskTenantId(tenant);
        }
        return query.orderByTaskCreateTime().asc()
                .listPage(first, SearchConstants.REBUILD_PAGE_SIZE)
                .stream().map(Task::getId).toList();
    }

    private List<String> historicTaskIds(String tenant, boolean bpmn,
                                         int first) {
        var query = bpmn ? historyService
                .createHistoricTaskInstanceQuery()
                : cmmnHistoryService.createHistoricTaskInstanceQuery();
        query.finished();
        if (isDefault(tenant)) {
            query.taskWithoutTenantId();
        } else {
            query.taskTenantId(tenant);
        }
        return query.orderByHistoricTaskInstanceStartTime().asc()
                .listPage(first, SearchConstants.REBUILD_PAGE_SIZE)
                .stream().map(HistoricTaskInstance::getId).toList();
    }

    /**
     * Page through one engine query until a short page. Ascending
     * start order means items created during the scan append at
     * the end instead of shifting earlier pages; duplicates are
     * absorbed by the seen set and any skip is caught by stale
     * candidate re-verification.
     */
    private void pageIds(java.util.function.Function<Integer,
            List<String>> page, Set<String> seen) {
        int first = 0;
        while (true) {
            List<String> ids = page.apply(first);
            seen.addAll(ids);
            if (ids.size() < SearchConstants.REBUILD_PAGE_SIZE) {
                return;
            }
            first += ids.size();
        }
    }

    private boolean isDefault(String tenant) {
        return SearchConstants.DEFAULT_TENANT.equals(tenant);
    }

    /**
     * Index state for read responses, without writing on the read
     * path: READY when the tenant has indexed rows; EMPTY when the
     * index is empty and there is nothing to backfill (no engine
     * data for this tenant, or a completed rebuild already found
     * nothing); STALE when the index is empty but the engine has
     * data, i.e. an explicit admin rebuild is needed. Rebuilding is
     * never triggered synchronously by search/report/query reads.
     */
    public String indexState(String tenantId) {
        String tenant = effectiveTenant(tenantId);
        if (index.count(tenant) > 0) {
            return SearchConstants.INDEX_READY;
        }
        boolean rebuiltEmpty = jobs
                .findFirstByTenantIdAndKindOrderByStartedAtDesc(tenant,
                        SearchConstants.JOB_KIND_FULL)
                .filter(job -> SearchConstants.JOB_COMPLETED
                        .equals(job.getStatus()))
                .filter(job -> job.getCaseCount() + job.getProcessCount()
                        + job.getTaskCount() == 0)
                .isPresent();
        if (rebuiltEmpty || !engineHasData(tenant)) {
            return SearchConstants.INDEX_EMPTY;
        }
        return SearchConstants.INDEX_STALE;
    }

    /**
     * Tenant-scoped engine presence. The old global count reported
     * STALE for an empty tenant whenever any other tenant had data
     * (wrong state + cross-tenant activity leak).
     */
    private boolean engineHasData(String tenant) {
        try {
            var processes = runtimeService
                    .createProcessInstanceQuery();
            var cases = cmmnRuntimeService.createCaseInstanceQuery();
            var bpmnTasks = taskService.createTaskQuery();
            var cmmnTasks = cmmnTaskService.createTaskQuery();
            var historicProcesses = historyService
                    .createHistoricProcessInstanceQuery().finished();
            var historicCases = cmmnHistoryService
                    .createHistoricCaseInstanceQuery().finished();
            if (isDefault(tenant)) {
                processes.processInstanceWithoutTenantId();
                cases.caseInstanceWithoutTenantId();
                bpmnTasks.taskWithoutTenantId();
                cmmnTasks.taskWithoutTenantId();
                historicProcesses.processInstanceWithoutTenantId();
                historicCases.caseInstanceWithoutTenantId();
            } else {
                processes.processInstanceTenantId(tenant);
                cases.caseInstanceTenantId(tenant);
                bpmnTasks.taskTenantId(tenant);
                cmmnTasks.taskTenantId(tenant);
                historicProcesses.processInstanceTenantId(tenant);
                historicCases.caseInstanceTenantId(tenant);
            }
            return processes.count() > 0 || cases.count() > 0
                    || bpmnTasks.count() > 0 || cmmnTasks.count() > 0
                    || historicProcesses.count() > 0
                    || historicCases.count() > 0;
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
                .findFirstByTenantIdAndKindOrderByStartedAtDesc(tenant,
                        SearchConstants.JOB_KIND_FULL)
                .map(this::jobView).orElse(null));
        view.put("activeJob", jobs.findByClaimKey(tenant)
                .map(this::jobView).orElse(null));
        view.put("extractorStale", !jobs
                .findByTenantIdAndKindAndStatusOrderByStartedAtAsc(
                        tenant, SearchConstants.JOB_KIND_EXTRACTOR,
                        SearchConstants.JOB_QUEUED)
                .isEmpty());
        view.put("dirtyPending", dirty.countByTenantId(tenant));
        return view;
    }

    private Map<String, Object> jobView(SearchRebuildJobEntity job) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", job.getId());
        view.put("tenantId", job.getTenantId());
        view.put("kind", job.getKind());
        view.put("status", job.getStatus());
        view.put("phase", job.getPhase());
        if (job.getScopeType() != null) {
            view.put("scopeType", job.getScopeType());
            view.put("scopeDefinitionKey",
                    job.getScopeDefinitionKey());
        }
        Map<String, Object> indexed = new LinkedHashMap<>();
        indexed.put("case", job.getCaseCount());
        indexed.put("process", job.getProcessCount());
        indexed.put("task", job.getTaskCount());
        indexed.put("total", job.getCaseCount() + job.getProcessCount()
                + job.getTaskCount());
        view.put("indexed", indexed);
        view.put("purgedStale", job.getPurgedCount());
        view.put("error", job.getErrorMessage());
        view.put("startedAt", String.valueOf(job.getStartedAt()));
        view.put("heartbeatAt", job.getHeartbeatAt() == null ? null
                : job.getHeartbeatAt().toString());
        view.put("finishedAt", job.getFinishedAt() == null ? null
                : job.getFinishedAt().toString());
        return view;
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
        Map<String, Object> extracted = new LinkedHashMap<>(
                extractorParentType != null
                        || SearchConstants.TYPE_TASK.equals(type)
                        ? extractor.extractForTask(tenant,
                                definitionKey, extractorParentType,
                                extractorParentKey, variables)
                        : extractor.extract(tenant, type,
                                definitionKey, variables));
        // Model extractor overlay (B5, D7): legacy allowlist first,
        // model virtual variables win on the same target; custom
        // fields ride along with analyzer + provenance. Extraction
        // failures are warnings, never indexing failures.
        ExtractorEngine.Result model = modelExtraction(tenant, type,
                definitionKey, extractorParentKey,
                extractorParentType, variables);
        extracted.putAll(model.variables());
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
                model.customFields(), model.variableProvenance(),
                model.analyzers(),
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
                item.customFields(), item.virtualProvenance(),
                item.analyzers(),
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
        return SearchText.of(item);
    }

    /**
     * Latest non-deleted model definitions of the tenant, parsed
     * for the engine. A stored definition that no longer parses is
     * skipped with a warning (deploy-time validation is B0/B2;
     * indexing must not fail on it). No cache: deploy/delete must
     * take effect on the very next reindex (D8); the table is
     * tenant-indexed and small.
     */
    private ExtractorEngine.Result modelExtraction(
            String tenant, String type, String definitionKey,
            String parentDefinitionKey, String parentType,
            Map<String, Object> variables) {
        if (extractorDefinitions == null || variables == null
                || variables.isEmpty()) {
            return ExtractorEngine.Result.empty();
        }
        try {
            Map<String, VariableExtractorDefinitionEntity> latest =
                    new LinkedHashMap<>();
            for (VariableExtractorDefinitionEntity entity
                    : extractorDefinitions
                            .findByTenantIdOrderByNameAsc(tenant)) {
                latest.merge(entity.getExtractorKey(), entity,
                        (a, b) -> a.getVersion() >= b.getVersion()
                                ? a : b);
            }
            List<ExtractorEngine.Applicable> applicable =
                    new ArrayList<>();
            for (VariableExtractorDefinitionEntity entity
                    : latest.values()) {
                if (entity.isDeleted()) {
                    continue;
                }
                try {
                    applicable.add(new ExtractorEngine.Applicable(
                            ExtractorDefinitionParser.parse(
                                    extractorMapper.readTree(
                                            entity.getContentJson()),
                                    entity.getExtractorKey()),
                            entity.getVersion()));
                } catch (RuntimeException e) {
                    log.warn("Variable extractor {} v{} skipped at"
                            + " index time: {}",
                            entity.getExtractorKey(),
                            entity.getVersion(), e.getMessage());
                }
            }
            ExtractorEngine.Result result = ExtractorEngine.extract(
                    applicable, type, definitionKey,
                    parentDefinitionKey, parentType, variables,
                    extractorTransform);
            result.warnings().forEach(warning -> log.debug(
                    "Variable extractor: {}", warning));
            return result;
        } catch (RuntimeException e) {
            // Model extraction must never fail indexing.
            log.warn("Model variable extraction skipped for {}/{}: {}",
                    type, definitionKey, e.getMessage());
            return ExtractorEngine.Result.empty();
        }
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
