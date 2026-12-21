package com.example.spike.history.application;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.example.spike.content.application.ContentService;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.content.infrastructure.persistence.ContentItemRepository;
import com.example.spike.history.domain.HistoryConstants;
import com.example.spike.history.domain.HistoryException;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
import com.example.spike.history.infrastructure.persistence.DecisionAuditRepository;
import com.example.spike.history.infrastructure.persistence.HousekeepingConfigEntity;
import com.example.spike.history.infrastructure.persistence.HousekeepingConfigRepository;
import com.example.spike.history.infrastructure.persistence.HousekeepingRunEntity;
import com.example.spike.history.infrastructure.persistence.HousekeepingRunRepository;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.dmn.api.DmnHistoryService;
import org.flowable.engine.HistoryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Housekeeping / history cleaning [docs: Hub deletes completed
 * instances together with audit/document/comment/index; manual run
 * wizard + monitor; history cleaning cron default 365 days].
 *
 * <p>Policy guard: only instances finished before the retention
 * cutoff are eligible, always tenant-scoped, and audit rows are
 * deleted only as part of deleting their (eligible) instance — the
 * unified audit trail is never purged on its own here. Quickwit is a
 * rebuildable projection: deleted audit rows drop out on the next
 * index rebuild, and index retention (whole splits) stays the
 * Quickwit-side setting reported in {@link #status}.
 *
 * <p>Scheduled cleaning is off by default: it needs both the global
 * {@code spike.housekeeping.schedule-enabled} flag and the per-tenant
 * {@code scheduleEnabled} config.
 */
@Service
public class HousekeepingService {

    private static final Logger LOG =
            LoggerFactory.getLogger(HousekeepingService.class);

    /** Manual real runs execute off-thread so the monitor can show
     * progress and Stop Run can land mid-run [docs]. One run per
     * tenant is already enforced, so a single worker is enough. */
    private final ExecutorService runExecutor =
            Executors.newSingleThreadExecutor(task -> {
                Thread thread = new Thread(task, "housekeeping-run");
                thread.setDaemon(true);
                return thread;
            });

    /** Cooperative stop flags, checked between instances. */
    private final Set<String> stopRequests =
            ConcurrentHashMap.newKeySet();

    /** Manual-run wizard filter [docs: scope type, definition,
     * retention cutoff; name + batch size at confirm]. */
    public record RunFilter(String scopeType, String definitionKey,
                            Integer batchSize, String name) {
        public static final RunFilter ALL =
                new RunFilter(HistoryConstants.SCOPE_ALL, null, null,
                        null);

        public RunFilter normalized() {
            String scope = scopeType == null || scopeType.isBlank()
                    ? HistoryConstants.SCOPE_ALL
                    : scopeType.trim().toLowerCase();
            if (!HistoryConstants.HOUSEKEEPING_SCOPES.contains(scope)) {
                throw HistoryException.invalid(
                        "scopeType must be process, case or all");
            }
            String key = definitionKey == null
                    || definitionKey.isBlank()
                    ? null : definitionKey.trim();
            if (batchSize != null && (batchSize < 1 || batchSize
                    > HistoryConstants.MAX_INSTANCES_PER_RUN)) {
                throw HistoryException.invalid("batchSize must be"
                        + " between 1 and "
                        + HistoryConstants.MAX_INSTANCES_PER_RUN);
            }
            String runName = name == null || name.isBlank() ? null
                    : name.trim();
            if (runName != null && runName.length() > 255) {
                throw HistoryException.invalid(
                        "name must be at most 255 characters");
            }
            return new RunFilter(scope, key, batchSize, runName);
        }

        /** Narrowing beyond "everything": one engine scope or a
         * definition. Required before a real manual deletion
         * [docs: at least one filter, never delete blindly]. */
        boolean hasNarrowingFilter() {
            String scope = scopeType == null ? ""
                    : scopeType.trim().toLowerCase();
            return HistoryConstants.SCOPE_PROCESS.equals(scope)
                    || HistoryConstants.SCOPE_CASE.equals(scope)
                    || (definitionKey != null
                            && !definitionKey.isBlank());
        }

        int cap() {
            return batchSize == null
                    ? HistoryConstants.MAX_INSTANCES_PER_RUN
                    : batchSize;
        }
    }

    private final HistoryService historyService;
    private final CmmnHistoryService cmmnHistoryService;
    private final DmnHistoryService dmnHistoryService;
    private final HousekeepingConfigRepository configs;
    private final HousekeepingRunRepository runs;
    private final DecisionAuditRepository decisionAudits;
    private final ContentItemRepository contentItems;
    private final ContentService contentService;
    private final JdbcTemplate jdbc;
    private final UnifiedAuditService audit;
    private final TransactionTemplate transactions;
    private final int defaultRetentionDays;
    private final boolean scheduleGloballyEnabled;
    private final boolean quickwitEnabled;
    private final int quickwitRetentionDays;
    private final String quickwitIndex;

    public HousekeepingService(
            HistoryService historyService,
            CmmnHistoryService cmmnHistoryService,
            DmnHistoryService dmnHistoryService,
            HousekeepingConfigRepository configs,
            HousekeepingRunRepository runs,
            DecisionAuditRepository decisionAudits,
            ContentItemRepository contentItems,
            ContentService contentService,
            JdbcTemplate jdbc,
            UnifiedAuditService audit,
            TransactionTemplate transactions,
            @Value("${spike.housekeeping.retention-days:365}")
            int defaultRetentionDays,
            @Value("${spike.housekeeping.schedule-enabled:false}")
            boolean scheduleGloballyEnabled,
            @Value("${spike.audit.quickwit.enabled:false}")
            boolean quickwitEnabled,
            @Value("${spike.audit.quickwit.retention-days:365}")
            int quickwitRetentionDays,
            @Value("${spike.audit.quickwit.index:audit-events-v2}")
            String quickwitIndex) {
        this.historyService = historyService;
        this.cmmnHistoryService = cmmnHistoryService;
        this.dmnHistoryService = dmnHistoryService;
        this.configs = configs;
        this.runs = runs;
        this.decisionAudits = decisionAudits;
        this.contentItems = contentItems;
        this.contentService = contentService;
        this.jdbc = jdbc;
        this.audit = audit;
        this.transactions = transactions;
        this.defaultRetentionDays = defaultRetentionDays;
        this.scheduleGloballyEnabled = scheduleGloballyEnabled;
        this.quickwitEnabled = quickwitEnabled;
        this.quickwitRetentionDays = quickwitRetentionDays;
        this.quickwitIndex = quickwitIndex;
    }

    // --- config / status -------------------------------------------------

    public Map<String, Object> config(String tenant) {
        HousekeepingConfigEntity row = configRow(tenant);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("tenantId", row.getTenantId());
        view.put("retentionDays", row.getRetentionDays());
        view.put("scheduleEnabled", row.isScheduleEnabled());
        view.put("scheduleGloballyEnabled", scheduleGloballyEnabled);
        view.put("updatedBy", row.getUpdatedBy());
        view.put("updatedAt", row.getUpdatedAt() == null ? null
                : String.valueOf(row.getUpdatedAt()));
        return view;
    }

    public Map<String, Object> putConfig(String tenant, Integer retentionDays,
                                         Boolean scheduleEnabled,
                                         String actor) {
        // An empty update is a caller error, not a SUCCESS audit
        // row with a bumped updatedBy (wave1 adv-4).
        if (retentionDays == null && scheduleEnabled == null) {
            throw HistoryException.invalid(
                    "retentionDays or scheduleEnabled is required");
        }
        HousekeepingConfigEntity row = configRow(tenant);
        if (retentionDays != null) {
            if (retentionDays < HistoryConstants.MIN_RETENTION_DAYS
                    || retentionDays
                            > HistoryConstants.MAX_RETENTION_DAYS) {
                throw HistoryException.invalid(
                        "retentionDays must be between "
                                + HistoryConstants.MIN_RETENTION_DAYS
                                + " and "
                                + HistoryConstants.MAX_RETENTION_DAYS);
            }
            row.setRetentionDays(retentionDays);
        }
        if (scheduleEnabled != null) {
            row.setScheduleEnabled(scheduleEnabled);
        }
        row.setUpdatedBy(actor);
        row.setUpdatedAt(Instant.now());
        configs.save(row);
        audit.record(tenant, AuditDefaults.HUB,
                "housekeeping.config", actor, "housekeeping", null,
                AuditDefaults.SUCCESS,
                "retentionDays=" + row.getRetentionDays()
                        + " scheduleEnabled=" + row.isScheduleEnabled());
        return config(tenant);
    }

    /** Config + Quickwit retention + last run + eligible preview. */
    public Map<String, Object> status(String tenant) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("config", config(tenant));
        Map<String, Object> projection = new LinkedHashMap<>();
        projection.put("enabled", quickwitEnabled);
        projection.put("retentionDays", quickwitRetentionDays);
        view.put("projectionRetention", projection);
        List<HousekeepingRunEntity> last = runs
                .findByTenantIdOrderByStartedAtDesc(
                        HistoryConstants.effectiveTenant(tenant),
                        PageRequest.of(0, 1));
        view.put("lastRun", last.isEmpty() ? null : runView(last.get(0)));
        Counts eligible = countEligible(tenant,
                configRow(tenant).getRetentionDays());
        view.put("eligible", eligible.toMap());
        return view;
    }

    public Map<String, Object> listRuns(String tenant, int start,
                                        int size) {
        return listRuns(tenant, start, size, null, null);
    }

    /** Monitor list, filterable by status and scope type [docs]. */
    public Map<String, Object> listRuns(String tenant, int start,
                                        int size, String status,
                                        String scopeType) {
        String effective = HistoryConstants.effectiveTenant(tenant);
        String wantedStatus = status == null || status.isBlank()
                ? null : status.trim().toUpperCase();
        String wantedScope = scopeType == null || scopeType.isBlank()
                ? null : scopeType.trim().toLowerCase();
        if (wantedScope != null && !HistoryConstants
                .HOUSEKEEPING_SCOPES.contains(wantedScope)) {
            throw HistoryException.invalid(
                    "scopeType must be process, case or all");
        }
        if (wantedStatus != null && !HistoryConstants.RUN_STATUSES
                .contains(wantedStatus)) {
            throw HistoryException.invalid(
                    "status must be RUNNING, COMPLETED, FAILED"
                            + " or STOPPED");
        }
        int pageSize = WorkHistoryService.pageSize(size);
        var pageable = PageRequest.of(
                WorkHistoryService.pageStart(start) / pageSize,
                pageSize);
        List<HousekeepingRunEntity> rows;
        long total;
        if (wantedStatus != null && wantedScope != null) {
            rows = runs
                    .findByTenantIdAndStatusAndScopeTypeOrderByStartedAtDesc(
                            effective, wantedStatus, wantedScope,
                            pageable);
            total = runs.countByTenantIdAndStatusAndScopeType(
                    effective, wantedStatus, wantedScope);
        } else if (wantedStatus != null) {
            rows = runs.findByTenantIdAndStatusOrderByStartedAtDesc(
                    effective, wantedStatus, pageable);
            total = runs.countByTenantIdAndStatus(effective,
                    wantedStatus);
        } else if (wantedScope != null) {
            rows = runs.findByTenantIdAndScopeTypeOrderByStartedAtDesc(
                    effective, wantedScope, pageable);
            total = runs.countByTenantIdAndScopeType(effective,
                    wantedScope);
        } else {
            rows = runs.findByTenantIdOrderByStartedAtDesc(effective,
                    pageable);
            total = runs.countByTenantId(effective);
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", rows.stream()
                .map(HousekeepingService::runView).toList());
        view.put("total", total);
        view.put("start", WorkHistoryService.pageStart(start));
        view.put("size", pageSize);
        return view;
    }

    public Map<String, Object> runDetail(String tenant, String runId) {
        return runs.findByTenantIdAndId(
                        HistoryConstants.effectiveTenant(tenant), runId)
                .map(HousekeepingService::runView)
                .orElseThrow(() ->
                        HistoryException.notFound("Housekeeping run"));
    }

    // --- run --------------------------------------------------------------

    /**
     * Manual (or scheduled) run. Dry-run counts exactly what a real
     * run would delete and records a monitor row too. A real run
     * deletes, per eligible instance: scoped unified-audit rows (+
     * their outbox rows), documents (rows + bytes via the content
     * service, then the empty scope folders), comments, search index
     * rows, decision audit rows, engine historic decision executions,
     * and finally the historic process/case instance itself.
     */
    public Map<String, Object> run(String tenant, String actor,
                                   boolean dryRun,
                                   Integer retentionOverride,
                                   String trigger) {
        return run(tenant, actor, dryRun, retentionOverride, trigger,
                RunFilter.ALL);
    }

    public Map<String, Object> run(String tenant, String actor,
                                   boolean dryRun,
                                   Integer retentionOverride,
                                   String trigger, RunFilter filter) {
        if (HistoryConstants.TRIGGER_MANUAL.equals(trigger)) {
            requireManualFilter(filter);
            if (!dryRun) {
                requirePreviewNonEmpty(tenant, retentionOverride,
                        filter);
            }
        }
        HousekeepingRunEntity run = createRun(tenant, actor, dryRun,
                retentionOverride, trigger, filter);
        executeRun(run, actor, filter.normalized());
        return runView(run);
    }

    /**
     * Wizard preview [docs: live preview of matching instances
     * before anything is deleted]: exact counts plus a small sample
     * (name/definition/finish time, no raw ids), no run row, no
     * deletion. The run may only start from a preview that found
     * something — enforced server-side in run/startRun, not only
     * by the UI disabling its button.
     */
    public Map<String, Object> preview(String tenant,
                                       Integer retentionOverride,
                                       RunFilter filter) {
        requireManualFilter(filter);
        RunFilter normalized = filter.normalized();
        int retention = retentionDays(tenant, retentionOverride);
        Instant cutoff = Instant.now().minus(Duration.ofDays(retention));
        List<Map<String, Object>> sample = new ArrayList<>();
        Counts counts = execute(
                HistoryConstants.effectiveTenant(tenant), cutoff, true,
                null, normalized, sample);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("retentionDays", retention);
        view.put("cutoff", String.valueOf(cutoff));
        view.put("scopeType", normalized.scopeType());
        view.put("definitionKey", normalized.definitionKey());
        view.put("counts", counts.toMap());
        view.put("sample", sample);
        view.put("truncated", counts.truncated);
        return view;
    }

    /**
     * Start a manual real run off-thread [docs: run appears in the
     * list, detail shows progress, Stop Run while in progress].
     * Returns the RUNNING row immediately.
     */
    public Map<String, Object> startRun(String tenant, String actor,
                                        Integer retentionOverride,
                                        RunFilter filter) {
        requireManualFilter(filter);
        requirePreviewNonEmpty(tenant, retentionOverride, filter);
        HousekeepingRunEntity run = createRun(tenant, actor, false,
                retentionOverride, HistoryConstants.TRIGGER_MANUAL,
                filter);
        RunFilter normalized = filter.normalized();
        runExecutor.submit(() -> executeRun(run, actor, normalized));
        return runView(run);
    }

    /** Stop an in-progress run [docs]; partial counts are kept. */
    public Map<String, Object> stopRun(String tenant, String runId,
                                       String actor) {
        HousekeepingRunEntity run = runs.findByTenantIdAndId(
                        HistoryConstants.effectiveTenant(tenant), runId)
                .orElseThrow(() ->
                        HistoryException.notFound("Housekeeping run"));
        if (!HistoryConstants.RUN_RUNNING.equals(run.getStatus())) {
            throw HistoryException.conflict(
                    "Housekeeping run is not running");
        }
        stopRequests.add(run.getId());
        audit.record(run.getTenantId(), AuditDefaults.HUB,
                "housekeeping.stop", actor, "housekeeping", run.getId(),
                AuditDefaults.SUCCESS, "stop requested");
        return runView(run);
    }

    /**
     * Server-side wizard gate [docs]: every manual preview, dry-run
     * and real run needs a narrowing filter (process/case scope or
     * a definition) — the UI disabling a button is not enforcement,
     * and scope "all" alone is not a filter, not even to preview
     * (wave1 regression: preview/dry "all" counted the whole
     * tenant). Scheduled cleaning keeps its own config-gated path.
     */
    public static void requireManualFilter(RunFilter filter) {
        if (filter == null || !filter.hasNarrowingFilter()) {
            throw HistoryException.invalid(
                    "A filter is required: choose scopeType"
                            + " (process or case) or definitionKey");
        }
    }

    /** Real manual run only from a non-empty preview, recomputed
     * server-side at start time [docs]. */
    private void requirePreviewNonEmpty(String tenant,
                                        Integer retentionOverride,
                                        RunFilter filter) {
        int retention = retentionDays(tenant, retentionOverride);
        Instant cutoff = Instant.now().minus(Duration.ofDays(retention));
        Counts counts = execute(
                HistoryConstants.effectiveTenant(tenant), cutoff, true,
                null, filter.normalized(), null);
        if (counts.processInstances + counts.caseInstances == 0) {
            throw HistoryException.invalid(
                    "No completed instances match this filter");
        }
    }

    private int retentionDays(String tenant, Integer override) {
        int retention = override != null ? override
                : configRow(tenant).getRetentionDays();
        if (retention < HistoryConstants.MIN_RETENTION_DAYS
                || retention > HistoryConstants.MAX_RETENTION_DAYS) {
            throw HistoryException.invalid(
                    "retentionDays must be between "
                            + HistoryConstants.MIN_RETENTION_DAYS
                            + " and "
                            + HistoryConstants.MAX_RETENTION_DAYS);
        }
        return retention;
    }

    private HousekeepingRunEntity createRun(String tenant, String actor,
                                            boolean dryRun,
                                            Integer retentionOverride,
                                            String trigger,
                                            RunFilter filter) {
        String effective = HistoryConstants.effectiveTenant(tenant);
        RunFilter normalized = filter.normalized();
        int retention = retentionDays(tenant, retentionOverride);
        if (runs.existsByTenantIdAndStatus(effective,
                HistoryConstants.RUN_RUNNING)) {
            throw HistoryException.conflict(
                    "A housekeeping run is already running for this tenant");
        }
        HousekeepingRunEntity run = new HousekeepingRunEntity();
        run.setId(UUID.randomUUID().toString());
        run.setTenantId(effective);
        run.setTriggerType(trigger);
        run.setDryRun(dryRun);
        run.setRetentionDays(retention);
        run.setCutoff(Instant.now().minus(Duration.ofDays(retention)));
        run.setStatus(HistoryConstants.RUN_RUNNING);
        run.setStartedBy(actor);
        run.setStartedAt(Instant.now());
        run.setName(normalized.name());
        run.setScopeType(normalized.scopeType());
        run.setDefinitionKey(normalized.definitionKey());
        run.setBatchSize(normalized.batchSize());
        runs.save(run);
        return run;
    }

    private void executeRun(HousekeepingRunEntity run, String actor,
                            RunFilter filter) {
        try {
            Counts counts = execute(run.getTenantId(), run.getCutoff(),
                    run.isDryRun(), run, filter, null);
            run.setProcessInstances(counts.processInstances);
            run.setCaseInstances(counts.caseInstances);
            run.setAuditRows(counts.auditRows);
            run.setDocumentRows(counts.documentRows);
            run.setCommentRows(counts.commentRows);
            run.setIndexRows(counts.indexRows);
            run.setDecisionRows(counts.decisionRows);
            run.setTruncated(counts.truncated);
            run.setStatus(counts.stopped
                    ? HistoryConstants.RUN_STOPPED
                    : HistoryConstants.RUN_COMPLETED);
        } catch (RuntimeException e) {
            LOG.warn("Housekeeping run {} failed: {}", run.getId(),
                    e.getMessage());
            run.setStatus(HistoryConstants.RUN_FAILED);
            run.setErrorMessage(String.valueOf(e.getMessage()));
        } finally {
            stopRequests.remove(run.getId());
        }
        run.setFinishedAt(Instant.now());
        runs.save(run);
        boolean failed = HistoryConstants.RUN_FAILED.equals(
                run.getStatus());
        audit.record(run.getTenantId(), AuditDefaults.HUB,
                run.isDryRun() ? "housekeeping.dryRun"
                        : "housekeeping.run",
                actor, "housekeeping", run.getId(),
                failed ? AuditDefaults.FAILURE : AuditDefaults.SUCCESS,
                "retentionDays=" + run.getRetentionDays()
                        + " scopeType=" + run.getScopeType()
                        + " processInstances="
                        + run.getProcessInstances()
                        + " caseInstances=" + run.getCaseInstances()
                        + (HistoryConstants.RUN_STOPPED.equals(
                                run.getStatus()) ? " stopped=true" : "")
                        + (failed ? " error=housekeeping run failed"
                                : ""));
    }

    /** Scheduled cleaning; inert unless globally + per-tenant enabled. */
    @Scheduled(cron = "${spike.housekeeping.cron:0 0 3 * * *}")
    public void scheduledRun() {
        if (!scheduleGloballyEnabled) {
            return;
        }
        for (HousekeepingConfigEntity config
                : configs.findByScheduleEnabledTrue()) {
            try {
                run(config.getTenantId(), "system", false, null,
                        HistoryConstants.TRIGGER_SCHEDULED);
            } catch (RuntimeException e) {
                LOG.warn("Scheduled housekeeping for {} skipped: {}",
                        config.getTenantId(), e.getMessage());
            }
        }
    }

    // --- internals ---------------------------------------------------------

    private static final class Counts {
        long processInstances;
        long caseInstances;
        long auditRows;
        long documentRows;
        long commentRows;
        long indexRows;
        long decisionRows;
        boolean truncated;
        boolean stopped;

        Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("processInstances", processInstances);
            map.put("caseInstances", caseInstances);
            map.put("auditRows", auditRows);
            map.put("documentRows", documentRows);
            map.put("commentRows", commentRows);
            map.put("indexRows", indexRows);
            map.put("decisionRows", decisionRows);
            map.put("truncated", truncated);
            return map;
        }
    }

    private Counts countEligible(String tenant, int retentionDays) {
        Instant cutoff = Instant.now()
                .minus(Duration.ofDays(retentionDays));
        return execute(HistoryConstants.effectiveTenant(tenant), cutoff,
                true, null, RunFilter.ALL, null);
    }

    private Counts execute(String tenant, Instant cutoff, boolean dryRun,
                           HousekeepingRunEntity run, RunFilter filter,
                           List<Map<String, Object>> sample) {
        Counts counts = new Counts();
        Date cutoffDate = Date.from(cutoff);
        int cap = filter.cap();
        boolean wantProcess = !HistoryConstants.SCOPE_CASE
                .equals(filter.scopeType());
        boolean wantCase = !HistoryConstants.SCOPE_PROCESS
                .equals(filter.scopeType());
        var processQuery = historyService
                .createHistoricProcessInstanceQuery()
                .finishedBefore(cutoffDate);
        if (filter.definitionKey() != null) {
            processQuery.processDefinitionKey(filter.definitionKey());
        }
        List<org.flowable.engine.history.HistoricProcessInstance>
                processes = !wantProcess ? List.of() : processQuery
                .orderByProcessInstanceEndTime().asc()
                .listPage(0, cap + 1)
                .stream()
                .filter(instance -> HistoryConstants.tenantMatches(
                        tenant, instance.getTenantId()))
                .toList();
        var caseQuery = cmmnHistoryService
                .createHistoricCaseInstanceQuery()
                .finishedBefore(cutoffDate);
        if (filter.definitionKey() != null) {
            caseQuery.caseDefinitionKey(filter.definitionKey());
        }
        List<org.flowable.cmmn.api.history.HistoricCaseInstance>
                cases = !wantCase ? List.of() : caseQuery
                .orderByEndTime().asc()
                .listPage(0, cap + 1)
                .stream()
                .filter(instance -> HistoryConstants.tenantMatches(
                        tenant, instance.getTenantId()))
                .toList();
        if (processes.size() > cap) {
            counts.truncated = true;
            processes = processes.subList(0, cap);
        }
        if (cases.size() > cap) {
            counts.truncated = true;
            cases = cases.subList(0, cap);
        }
        for (var instance : processes) {
            if (stopRequested(run)) {
                counts.stopped = true;
                return counts;
            }
            counts.processInstances++;
            addSample(sample, HistoryConstants.SCOPE_PROCESS,
                    instance.getName(),
                    instance.getProcessDefinitionKey(),
                    instance.getEndTime());
            cleanInstance(tenant, instance.getId(), true, dryRun,
                    counts);
        }
        for (var instance : cases) {
            if (stopRequested(run)) {
                counts.stopped = true;
                return counts;
            }
            counts.caseInstances++;
            addSample(sample, HistoryConstants.SCOPE_CASE,
                    instance.getName(),
                    instance.getCaseDefinitionKey(),
                    instance.getEndTime());
            cleanInstance(tenant, instance.getId(), false, dryRun,
                    counts);
        }
        return counts;
    }

    private boolean stopRequested(HousekeepingRunEntity run) {
        return run != null && stopRequests.contains(run.getId());
    }

    private static void addSample(List<Map<String, Object>> sample,
                                  String type, String name,
                                  String definitionKey, Date endTime) {
        if (sample == null || sample.size()
                >= HistoryConstants.PREVIEW_SAMPLE_SIZE) {
            return;
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("type", type);
        row.put("name", name);
        row.put("definitionKey", definitionKey);
        row.put("finishedAt", endTime == null ? null
                : endTime.toInstant().toString());
        sample.add(row);
    }

    private void cleanInstance(String tenant, String instanceId,
                               boolean process, boolean dryRun,
                               Counts counts) {
        List<String> taskIds = historicTaskIds(instanceId, process);
        counts.auditRows += countAuditRows(tenant, instanceId);
        List<ContentItemEntity> documents = contentItems
                .findByTenantIdAndScopeId(tenant, instanceId);
        if (process) {
            var byProcess = contentItems
                    .findByTenantIdAndProcessInstanceId(tenant, instanceId);
            Map<String, ContentItemEntity> merged = new LinkedHashMap<>();
            documents.forEach(row -> merged.put(row.getId(), row));
            byProcess.forEach(row -> merged.put(row.getId(), row));
            documents = new ArrayList<>(merged.values());
        }
        counts.documentRows += documents.size();
        counts.commentRows += countComments(instanceId, taskIds);
        counts.indexRows += countIndexRows(tenant, instanceId, taskIds);
        counts.decisionRows += process
                ? decisionAudits.countByTenantIdAndProcessInstanceId(
                        tenant, instanceId)
                : decisionAudits.countByTenantIdAndCaseInstanceId(
                        tenant, instanceId);
        if (dryRun) {
            return;
        }
        deleteAuditRows(tenant, instanceId);
        deleteDocuments(tenant, documents);
        deleteComments(instanceId, taskIds);
        deleteIndexRows(tenant, instanceId, taskIds);
        transactions.executeWithoutResult(status -> {
            if (process) {
                decisionAudits.deleteByProcessInstance(tenant, instanceId);
            } else {
                decisionAudits.deleteByCaseInstance(tenant, instanceId);
            }
        });
        dmnHistoryService
                .bulkDeleteHistoricDecisionExecutionsByInstanceIdsAndScopeType(
                        List.of(instanceId),
                        process ? "bpmn" : "cmmn");
        if (process) {
            historyService.deleteHistoricProcessInstance(instanceId);
        } else {
            cmmnHistoryService.deleteHistoricCaseInstance(instanceId);
        }
        // Engine historic delete may leave comments behind; sweep again.
        deleteComments(instanceId, taskIds);
    }

    private List<String> historicTaskIds(String instanceId,
                                         boolean process) {
        var query = process
                ? historyService.createHistoricTaskInstanceQuery()
                        .processInstanceId(instanceId)
                : cmmnHistoryService.createHistoricTaskInstanceQuery()
                        .caseInstanceId(instanceId);
        return query.list().stream().map(task -> task.getId()).toList();
    }

    private long countAuditRows(String tenant, String instanceId) {
        Long count = jdbc.queryForObject(
                "select count(*) from unified_audit"
                        + " where tenant_id = ? and scope_id = ?",
                Long.class, tenant, instanceId);
        return count == null ? 0 : count;
    }

    private void deleteAuditRows(String tenant, String instanceId) {
        // Outbox first (no FK, but keep the projection queue clean),
        // then the scoped audit rows of this eligible instance only.
        jdbc.update("delete from audit_outbox where audit_id in"
                + " (select id from unified_audit"
                + " where tenant_id = ? and scope_id = ?)",
                tenant, instanceId);
        jdbc.update("delete from unified_audit"
                + " where tenant_id = ? and scope_id = ?",
                tenant, instanceId);
    }

    private void deleteDocuments(String tenant,
                                 List<ContentItemEntity> documents) {
        List<ContentItemEntity> folders = new ArrayList<>();
        for (ContentItemEntity row : documents) {
            if (row.isFolder()) {
                folders.add(row);
            } else {
                try {
                    contentService.deleteForHub(tenant, row.getId());
                } catch (RuntimeException e) {
                    // Version chain already deleted via a sibling row.
                    LOG.debug("Document {} already gone: {}",
                            row.getId(), e.getMessage());
                }
            }
        }
        // Scope folders are special (deleteForHub refuses them); they
        // are empty now and belong to the deleted instance.
        for (ContentItemEntity folder : folders) {
            jdbc.update("delete from content_item"
                    + " where tenant_id = ? and id = ?",
                    tenant, folder.getId());
        }
    }

    private long countComments(String instanceId, List<String> taskIds) {
        Long count = jdbc.queryForObject(
                "select count(*) from act_hi_comment"
                        + " where proc_inst_id_ = ?"
                        + taskIdClause(taskIds),
                Long.class, commentArgs(instanceId, taskIds));
        return count == null ? 0 : count;
    }

    private void deleteComments(String instanceId, List<String> taskIds) {
        jdbc.update("delete from act_hi_comment"
                + " where proc_inst_id_ = ?" + taskIdClause(taskIds),
                commentArgs(instanceId, taskIds));
    }

    private String taskIdClause(List<String> taskIds) {
        if (taskIds.isEmpty()) {
            return "";
        }
        return " or task_id_ in ("
                + String.join(",", taskIds.stream()
                        .map(id -> "?").toList()) + ")";
    }

    private Object[] commentArgs(String instanceId, List<String> taskIds) {
        List<Object> args = new ArrayList<>();
        args.add(instanceId);
        args.addAll(taskIds);
        return args.toArray();
    }

    private long countIndexRows(String tenant, String instanceId,
                                List<String> taskIds) {
        List<String> ids = indexIds(instanceId, taskIds);
        Long count = jdbc.queryForObject(
                "select count(*) from work_index_item"
                        + " where tenant_id = ? and (item_id in ("
                        + placeholders(ids) + ") or parent_id = ?)",
                Long.class, indexArgs(tenant, ids, instanceId));
        return count == null ? 0 : count;
    }

    private void deleteIndexRows(String tenant, String instanceId,
                                 List<String> taskIds) {
        List<String> ids = indexIds(instanceId, taskIds);
        jdbc.update("delete from work_index_variable"
                + " where tenant_id = ? and item_id in ("
                + placeholders(ids) + ")",
                indexArgs(tenant, ids, null));
        jdbc.update("delete from work_index_participant"
                + " where tenant_id = ? and item_id in ("
                + placeholders(ids) + ")",
                indexArgs(tenant, ids, null));
        jdbc.update("delete from work_index_item"
                + " where tenant_id = ? and (item_id in ("
                + placeholders(ids) + ") or parent_id = ?)",
                indexArgs(tenant, ids, instanceId));
    }

    private List<String> indexIds(String instanceId,
                                  List<String> taskIds) {
        List<String> ids = new ArrayList<>();
        ids.add(instanceId);
        ids.addAll(taskIds);
        return ids;
    }

    private String placeholders(List<String> ids) {
        return String.join(",", ids.stream().map(id -> "?").toList());
    }

    private Object[] indexArgs(String tenant, List<String> ids,
                               String parentId) {
        List<Object> args = new ArrayList<>();
        args.add(tenant);
        args.addAll(ids);
        if (parentId != null) {
            args.add(parentId);
        }
        return args.toArray();
    }

    private HousekeepingConfigEntity configRow(String tenant) {
        String effective = HistoryConstants.effectiveTenant(tenant);
        return configs.findById(effective).orElseGet(() -> {
            HousekeepingConfigEntity row = new HousekeepingConfigEntity();
            row.setTenantId(effective);
            row.setRetentionDays(defaultRetentionDays);
            row.setScheduleEnabled(false);
            return row;
        });
    }

    static Map<String, Object> runView(HousekeepingRunEntity run) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", run.getId());
        view.put("tenantId", run.getTenantId());
        view.put("trigger", run.getTriggerType());
        view.put("dryRun", run.isDryRun());
        view.put("retentionDays", run.getRetentionDays());
        view.put("cutoff", String.valueOf(run.getCutoff()));
        view.put("status", run.getStatus());
        view.put("startedBy", run.getStartedBy());
        view.put("startedAt", String.valueOf(run.getStartedAt()));
        view.put("finishedAt", run.getFinishedAt() == null ? null
                : String.valueOf(run.getFinishedAt()));
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("processInstances", run.getProcessInstances());
        counts.put("caseInstances", run.getCaseInstances());
        counts.put("auditRows", run.getAuditRows());
        counts.put("documentRows", run.getDocumentRows());
        counts.put("commentRows", run.getCommentRows());
        counts.put("indexRows", run.getIndexRows());
        counts.put("decisionRows", run.getDecisionRows());
        view.put("counts", counts);
        view.put("name", run.getName());
        view.put("scopeType", run.getScopeType());
        view.put("definitionKey", run.getDefinitionKey());
        view.put("batchSize", run.getBatchSize());
        view.put("truncated", run.isTruncated());
        view.put("errorMessage", run.getErrorMessage());
        return view;
    }
}
