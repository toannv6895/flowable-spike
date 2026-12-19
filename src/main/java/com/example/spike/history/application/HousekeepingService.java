package com.example.spike.history.application;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.spike.content.application.ContentService;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.content.infrastructure.persistence.ContentItemRepository;
import com.example.spike.history.domain.HistoryConstants;
import com.example.spike.history.domain.HistoryException;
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

    private final HistoryService historyService;
    private final CmmnHistoryService cmmnHistoryService;
    private final DmnHistoryService dmnHistoryService;
    private final HousekeepingConfigRepository configs;
    private final HousekeepingRunRepository runs;
    private final DecisionAuditRepository decisionAudits;
    private final ContentItemRepository contentItems;
    private final ContentService contentService;
    private final JdbcTemplate jdbc;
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
        view.put("updatedAt", String.valueOf(row.getUpdatedAt()));
        return view;
    }

    public Map<String, Object> putConfig(String tenant, Integer retentionDays,
                                         Boolean scheduleEnabled,
                                         String actor) {
        HousekeepingConfigEntity row = configRow(tenant);
        if (retentionDays != null) {
            if (retentionDays < 0 || retentionDays > 3650) {
                throw HistoryException.invalid(
                        "retentionDays must be between 0 and 3650");
            }
            row.setRetentionDays(retentionDays);
        }
        if (scheduleEnabled != null) {
            row.setScheduleEnabled(scheduleEnabled);
        }
        row.setUpdatedBy(actor);
        row.setUpdatedAt(Instant.now());
        configs.save(row);
        return config(tenant);
    }

    /** Config + Quickwit retention + last run + eligible preview. */
    public Map<String, Object> status(String tenant) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("config", config(tenant));
        Map<String, Object> quickwit = new LinkedHashMap<>();
        quickwit.put("enabled", quickwitEnabled);
        quickwit.put("index", quickwitIndex);
        quickwit.put("retentionDays", quickwitRetentionDays);
        quickwit.put("note", "Quickwit drops whole splits older than "
                + "retentionDays; audit rows deleted by housekeeping "
                + "leave the projection on the next index rebuild");
        view.put("quickwitRetention", quickwit);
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

    public Map<String, Object> listRuns(String tenant, int start, int size) {
        List<Map<String, Object>> items = runs
                .findByTenantIdOrderByStartedAtDesc(
                        HistoryConstants.effectiveTenant(tenant),
                        PageRequest.of(
                                WorkHistoryService.pageStart(start)
                                        / WorkHistoryService.pageSize(size),
                                WorkHistoryService.pageSize(size)))
                .stream().map(HousekeepingService::runView).toList();
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("items", items);
        view.put("start", WorkHistoryService.pageStart(start));
        view.put("size", WorkHistoryService.pageSize(size));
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
        String effective = HistoryConstants.effectiveTenant(tenant);
        int retention = retentionOverride != null ? retentionOverride
                : configRow(tenant).getRetentionDays();
        if (retention < 0 || retention > 3650) {
            throw HistoryException.invalid(
                    "retentionDays must be between 0 and 3650");
        }
        if (runs.existsByTenantIdAndStatus(effective,
                HistoryConstants.RUN_RUNNING)) {
            throw HistoryException.conflict(
                    "A housekeeping run is already running for this tenant");
        }
        Instant cutoff = Instant.now().minus(Duration.ofDays(retention));
        HousekeepingRunEntity run = new HousekeepingRunEntity();
        run.setId(UUID.randomUUID().toString());
        run.setTenantId(effective);
        run.setTriggerType(trigger);
        run.setDryRun(dryRun);
        run.setRetentionDays(retention);
        run.setCutoff(cutoff);
        run.setStatus(HistoryConstants.RUN_RUNNING);
        run.setStartedBy(actor);
        run.setStartedAt(Instant.now());
        runs.save(run);
        try {
            Counts counts = execute(effective, cutoff, dryRun, run);
            run.setProcessInstances(counts.processInstances);
            run.setCaseInstances(counts.caseInstances);
            run.setAuditRows(counts.auditRows);
            run.setDocumentRows(counts.documentRows);
            run.setCommentRows(counts.commentRows);
            run.setIndexRows(counts.indexRows);
            run.setDecisionRows(counts.decisionRows);
            run.setTruncated(counts.truncated);
            run.setStatus(HistoryConstants.RUN_COMPLETED);
        } catch (RuntimeException e) {
            LOG.warn("Housekeeping run {} failed: {}", run.getId(),
                    e.getMessage());
            run.setStatus(HistoryConstants.RUN_FAILED);
            run.setErrorMessage(String.valueOf(e.getMessage()));
        }
        run.setFinishedAt(Instant.now());
        runs.save(run);
        return runView(run);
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
                true, null);
    }

    private Counts execute(String tenant, Instant cutoff, boolean dryRun,
                           HousekeepingRunEntity run) {
        Counts counts = new Counts();
        Date cutoffDate = Date.from(cutoff);
        List<String> processIds = historyService
                .createHistoricProcessInstanceQuery()
                .finishedBefore(cutoffDate)
                .orderByProcessInstanceEndTime().asc()
                .listPage(0, HistoryConstants.MAX_INSTANCES_PER_RUN + 1)
                .stream()
                .filter(instance -> HistoryConstants.tenantMatches(
                        tenant, instance.getTenantId()))
                .map(instance -> instance.getId()).toList();
        List<String> caseIds = cmmnHistoryService
                .createHistoricCaseInstanceQuery()
                .finishedBefore(cutoffDate)
                .orderByEndTime().asc()
                .listPage(0, HistoryConstants.MAX_INSTANCES_PER_RUN + 1)
                .stream()
                .filter(instance -> HistoryConstants.tenantMatches(
                        tenant, instance.getTenantId()))
                .map(instance -> instance.getId()).toList();
        if (processIds.size() > HistoryConstants.MAX_INSTANCES_PER_RUN) {
            counts.truncated = true;
            processIds = processIds.subList(0,
                    HistoryConstants.MAX_INSTANCES_PER_RUN);
        }
        if (caseIds.size() > HistoryConstants.MAX_INSTANCES_PER_RUN) {
            counts.truncated = true;
            caseIds = caseIds.subList(0,
                    HistoryConstants.MAX_INSTANCES_PER_RUN);
        }
        for (String id : processIds) {
            counts.processInstances++;
            cleanInstance(tenant, id, true, dryRun, counts);
        }
        for (String id : caseIds) {
            counts.caseInstances++;
            cleanInstance(tenant, id, false, dryRun, counts);
        }
        return counts;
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
            row.setUpdatedAt(Instant.now());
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
        view.put("truncated", run.isTruncated());
        view.put("errorMessage", run.getErrorMessage());
        return view;
    }
}
