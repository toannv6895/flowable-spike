package com.example.spike.inspect.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.example.spike.inspect.domain.InspectConstants;
import com.example.spike.inspect.domain.InspectException;
import com.example.spike.inspect.infrastructure.persistence.InspectBreakpointEntity;
import com.example.spike.inspect.infrastructure.persistence.InspectBreakpointRepository;
import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.FlowElement;
import org.flowable.bpmn.model.GraphicInfo;
import org.flowable.bpmn.model.SequenceFlow;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnManagementService;
import org.flowable.cmmn.api.CmmnRepositoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.history.HistoricCaseInstance;
import org.flowable.cmmn.api.history.HistoricPlanItemInstance;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.cmmn.api.runtime.PlanItemInstance;
import org.flowable.cmmn.model.Case;
import org.flowable.cmmn.model.CmmnModel;
import org.flowable.cmmn.model.Criterion;
import org.flowable.cmmn.model.PlanItem;
import org.flowable.cmmn.model.PlanItemDefinition;
import org.flowable.cmmn.model.Sentry;
import org.flowable.cmmn.model.SentryOnPart;
import org.flowable.cmmn.model.Stage;
import org.flowable.engine.HistoryService;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.history.HistoricActivityInstance;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.runtime.Execution;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.common.engine.api.variable.VariableContainer;
import org.flowable.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.flowable.eventsubscription.api.EventSubscription;
import org.flowable.identitylink.api.IdentityLink;
import org.flowable.job.api.Job;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.example.spike.audit.api.AuditTrailReader;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Inspect instance debugging [docs concepts; demo Inspect 403, so
 * not observed]. Execution tree, diagram elements with current
 * activity/stage highlight, variables (edit audited), trigger
 * signal/message/timer/wait-state, timeline from history + audit.
 *
 * Breakpoint/step honesty: the OSS engine exposes no breakpoint
 * hook, so a breakpoint cannot stop synchronous execution. What is
 * real here: breakpoint definitions are stored per instance, a hit
 * is reported when a current activity matches, creating one on an
 * active async activity pauses the process (suspend), and step
 * executes exactly one async/timer job then re-pauses. CMMN cases
 * cannot be suspended by the engine: pause is a clean 422.
 */
@Service
public class InspectInstanceService {

    private final RuntimeService runtimeService;
    private final HistoryService historyService;
    private final RepositoryService repositoryService;
    private final ManagementService managementService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final CmmnHistoryService cmmnHistoryService;
    private final CmmnRepositoryService cmmnRepositoryService;
    private final CmmnManagementService cmmnManagementService;
    private final InspectBreakpointRepository breakpoints;
    private final AuditTrail audit;
    private final AuditTrailReader auditReader;
    private final ProcessEngineConfigurationImpl engineConfiguration;
    private final InspectRecordingRecorder recorder;

    /** Property access that must never be reachable from evaluate. */
    private static final java.util.regex.Pattern DANGEROUS_PROPERTY =
            java.util.regex.Pattern.compile(
                    "(?i)(\\.\\s*(class|bytes|classLoader"
                    + "|declaringClass|protectionDomain)\\b)"
                    + "|(\\[\\s*['\"](class|bytes|classLoader"
                    + "|declaringClass|protectionDomain)['\"]\\s*\\])");

    public InspectInstanceService(RuntimeService runtimeService,
            HistoryService historyService,
            RepositoryService repositoryService,
            ManagementService managementService,
            CmmnRuntimeService cmmnRuntimeService,
            CmmnHistoryService cmmnHistoryService,
            CmmnRepositoryService cmmnRepositoryService,
            CmmnManagementService cmmnManagementService,
            InspectBreakpointRepository breakpoints,
            AuditTrail audit,
            AuditTrailReader auditReader,
            ProcessEngineConfigurationImpl engineConfiguration,
            InspectRecordingRecorder recorder) {
        this.runtimeService = runtimeService;
        this.historyService = historyService;
        this.repositoryService = repositoryService;
        this.managementService = managementService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.cmmnHistoryService = cmmnHistoryService;
        this.cmmnRepositoryService = cmmnRepositoryService;
        this.cmmnManagementService = cmmnManagementService;
        this.breakpoints = breakpoints;
        this.audit = audit;
        this.auditReader = auditReader;
        this.engineConfiguration = engineConfiguration;
        this.recorder = recorder;
    }

    // --- list ------------------------------------------------------

    public Map<String, Object> list(HeaderAccessService.Identity identity,
                                    String type, String query) {
        return list(identity, type, query, 0,
                InspectConstants.MAX_ROWS);
    }

    public Map<String, Object> list(HeaderAccessService.Identity identity,
                                    String type, String query,
                                    int page, int size) {
        String tenant = identity.effectiveTenant();
        if (type != null && !type.isBlank()
                && !InspectConstants.TYPES.contains(type)) {
            throw InspectException.invalid("Unknown type: " + type);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        // Truncation is a property of the scan, decided per source
        // BEFORE the query filter and merge/dedup below: filtering a
        // capped scan down under the cap must not report
        // truncated=false while rows beyond the cap were never seen
        // (scout 2026-12-23 §3.5).
        boolean truncated = false;
        if (type == null || type.isBlank()
                || InspectConstants.TYPE_CASE.equals(type)) {
            Scan scan = caseRows(tenant);
            rows.addAll(scan.rows());
            truncated |= scan.truncated();
        }
        if (type == null || type.isBlank()
                || InspectConstants.TYPE_PROCESS.equals(type)) {
            Scan scan = processRows(tenant);
            rows.addAll(scan.rows());
            truncated |= scan.truncated();
        }
        if (query != null && !query.isBlank()) {
            String needle = query.trim().toLowerCase();
            // Search also matches business variable values (GEN-4):
            // historic variables cover running and finished instances.
            Set<String> rowIds = new LinkedHashSet<>();
            rows.forEach(row -> rowIds.add(String.valueOf(row.get("id"))));
            VariableMatches variableMatches = variableMatchIds(
                    tenant, type, needle, rowIds);
            truncated |= variableMatches.truncated();
            rows.removeIf(row -> !String.valueOf(row.values())
                    .toLowerCase().contains(needle)
                    && !variableMatches.ids().contains(
                            String.valueOf(row.get("id"))));
        }
        rows.sort(Comparator.comparing(
                (Map<String, Object> row) -> str(row.get("startTime")),
                Comparator.nullsLast(Comparator.naturalOrder()))
                .reversed());
        int pageSize = Math.min(Math.max(size, 1),
                InspectConstants.MAX_ROWS);
        int pageIndex = Math.max(page, 0);
        // Long math: page=Integer.MAX_VALUE must not overflow into a
        // negative subList index (500); it is an empty page.
        long fromLong = Math.min((long) pageIndex * pageSize,
                rows.size());
        int from = (int) fromLong;
        int to = Math.min(from + pageSize, rows.size());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", rows.subList(from, to));
        body.put("total", rows.size());
        body.put("page", pageIndex);
        body.put("size", pageSize);
        // Scan cap is explicit, never silent (adv-8): when any
        // source hit its cap, total is the scanned/filtered count
        // only and search may be partial.
        body.put("truncated", truncated);
        body.put("scanLimit", InspectConstants.MAX_SCAN_ROWS);
        return body;
    }

    /**
     * Cap decision for a cap+1 fetch: truncated only when a row
     * beyond the cap actually exists, so exactly-at-cap is complete
     * and one-over is reported even after later filtering/dedup.
     */
    static boolean isCapped(int fetchedSize, int cap) {
        return fetchedSize > cap;
    }

    /** Most recent {@code cap} rows, order preserved. */
    static List<Map<String, Object>> capMostRecent(
            List<Map<String, Object>> rows, int cap) {
        return rows.size() <= cap ? rows
                : new ArrayList<>(rows.subList(rows.size() - cap,
                        rows.size()));
    }

    /** Rows from one merged scan plus whether any source capped. */
    private record Scan(List<Map<String, Object>> rows,
                        boolean truncated) {
    }

    /** Variable-search matches plus whether the scan capped/failed. */
    private record VariableMatches(Set<String> ids,
                                   boolean truncated) {
    }

    private Scan caseRows(String tenant) {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        boolean truncated = false;
        for (String variant : tenantVariants(tenant)) {
        var running = cmmnRuntimeService.createCaseInstanceQuery();
        var historic = cmmnHistoryService.createHistoricCaseInstanceQuery();
        if (variant == null) {
            running.caseInstanceWithoutTenantId();
            historic.caseInstanceWithoutTenantId();
        } else {
            running.caseInstanceTenantId(variant);
            historic.caseInstanceTenantId(variant);
        }
        // Fetch cap+1 so exactly-at-cap is not falsely truncated.
        List<CaseInstance> runningRows = running.orderByStartTime()
                .desc().listPage(0,
                        InspectConstants.MAX_SCAN_ROWS + 1);
        truncated |= isCapped(runningRows.size(),
                InspectConstants.MAX_SCAN_ROWS);
        for (CaseInstance instance : runningRows.subList(0, Math.min(
                runningRows.size(),
                InspectConstants.MAX_SCAN_ROWS))) {
            byId.put(instance.getId(), map(
                    "id", instance.getId(), "type", InspectConstants.TYPE_CASE,
                    "name", first(instance.getName(),
                            instance.getCaseDefinitionName(),
                            instance.getCaseDefinitionKey()),
                    "definitionKey", instance.getCaseDefinitionKey(),
                    "businessKey", instance.getBusinessKey(),
                    "status", InspectConstants.STATUS_RUNNING,
                    "state", instance.getState(),
                    "startTime", iso(instance.getStartTime()),
                    "endTime", null));
        }
        List<HistoricCaseInstance> historicRows = historic
                .orderByStartTime().desc().listPage(0,
                        InspectConstants.MAX_SCAN_ROWS + 1);
        truncated |= isCapped(historicRows.size(),
                InspectConstants.MAX_SCAN_ROWS);
        for (HistoricCaseInstance instance : historicRows.subList(0,
                Math.min(historicRows.size(),
                        InspectConstants.MAX_SCAN_ROWS))) {
            byId.putIfAbsent(instance.getId(), map(
                    "id", instance.getId(), "type", InspectConstants.TYPE_CASE,
                    "name", first(instance.getName(),
                            instance.getCaseDefinitionName(),
                            instance.getCaseDefinitionKey()),
                    "definitionKey", instance.getCaseDefinitionKey(),
                    "businessKey", instance.getBusinessKey(),
                    "status", caseHistoricStatus(instance),
                    "state", instance.getState(),
                    "startTime", iso(instance.getStartTime()),
                    "endTime", iso(instance.getEndTime())));
        }
        }
        return new Scan(new ArrayList<>(byId.values()), truncated);
    }

    private Scan processRows(String tenant) {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        boolean truncated = false;
        for (String variant : tenantVariants(tenant)) {
        var running = runtimeService.createProcessInstanceQuery();
        var historic = historyService.createHistoricProcessInstanceQuery();
        if (variant == null) {
            running.processInstanceWithoutTenantId();
            historic.processInstanceWithoutTenantId();
        } else {
            running.processInstanceTenantId(variant);
            historic.processInstanceTenantId(variant);
        }
        List<ProcessInstance> runningRows = running
                .orderByStartTime().desc().listPage(0,
                        InspectConstants.MAX_SCAN_ROWS + 1);
        truncated |= isCapped(runningRows.size(),
                InspectConstants.MAX_SCAN_ROWS);
        for (ProcessInstance instance : runningRows.subList(0,
                Math.min(runningRows.size(),
                        InspectConstants.MAX_SCAN_ROWS))) {
            byId.put(instance.getId(), map(
                    "id", instance.getId(),
                    "type", InspectConstants.TYPE_PROCESS,
                    "name", first(instance.getName(),
                            instance.getProcessDefinitionName(),
                            instance.getProcessDefinitionKey()),
                    "definitionKey", instance.getProcessDefinitionKey(),
                    "businessKey", instance.getBusinessKey(),
                    "status", instance.isSuspended()
                            ? InspectConstants.STATUS_SUSPENDED
                            : InspectConstants.STATUS_RUNNING,
                    "state", instance.isSuspended() ? "SUSPENDED" : "ACTIVE",
                    "startTime", iso(instance.getStartTime()),
                    "endTime", null));
        }
        List<HistoricProcessInstance> historicRows = historic
                .orderByProcessInstanceStartTime().desc().listPage(0,
                        InspectConstants.MAX_SCAN_ROWS + 1);
        truncated |= isCapped(historicRows.size(),
                InspectConstants.MAX_SCAN_ROWS);
        for (HistoricProcessInstance instance : historicRows.subList(
                0, Math.min(historicRows.size(),
                        InspectConstants.MAX_SCAN_ROWS))) {
            byId.putIfAbsent(instance.getId(), map(
                    "id", instance.getId(),
                    "type", InspectConstants.TYPE_PROCESS,
                    "name", first(instance.getName(),
                            instance.getProcessDefinitionName(),
                            instance.getProcessDefinitionKey()),
                    "definitionKey", instance.getProcessDefinitionKey(),
                    "businessKey", instance.getBusinessKey(),
                    "status", processHistoricStatus(instance),
                    "state", instance.getState(),
                    "startTime", iso(instance.getStartTime()),
                    "endTime", iso(instance.getEndTime())));
        }
        }
        return new Scan(new ArrayList<>(byId.values()), truncated);
    }

    private static String caseHistoricStatus(
            HistoricCaseInstance historic) {
        if (historic.getEndTime() == null) {
            return InspectConstants.STATUS_RUNNING;
        }
        return historic.getState() != null && historic.getState()
                .toLowerCase().contains("terminat")
                        ? InspectConstants.STATUS_TERMINATED
                        : InspectConstants.STATUS_COMPLETED;
    }

    private static String processHistoricStatus(
            HistoricProcessInstance historic) {
        if (historic.getEndTime() == null) {
            return InspectConstants.STATUS_RUNNING;
        }
        return historic.getDeleteReason() != null
                && !historic.getDeleteReason().isBlank()
                        ? InspectConstants.STATUS_TERMINATED
                        : InspectConstants.STATUS_COMPLETED;
    }

    /**
     * Instance ids whose variable values contain the needle.
     * Sensitive-named variables never match: search must not become
     * an oracle for secret values that detail masks. A capped or
     * failed scan reports truncated so partial search is explicit.
     */
    private VariableMatches variableMatchIds(String tenant, String type,
                                         String needle,
                                         Set<String> rowIds) {
        Set<String> ids = new LinkedHashSet<>();
        boolean truncated = false;
        int cap = InspectConstants.MAX_SCAN_ROWS * 4;
        try {
            if (type == null || type.isBlank()
                    || InspectConstants.TYPE_PROCESS.equals(type)) {
                var scanned = historyService
                        .createHistoricVariableInstanceQuery()
                        .listPage(0, cap + 1);
                truncated |= isCapped(scanned.size(), cap);
                scanned.subList(0, Math.min(scanned.size(), cap))
                        .forEach(v -> {
                            if (!v.getVariableName().startsWith(
                                    InspectConstants
                                            .SYSTEM_VARIABLE_PREFIX)
                                    && !isSensitive(
                                            v.getVariableName())
                                    && rowIds.contains(
                                            v.getProcessInstanceId())
                                    && String.valueOf(v.getValue())
                                            .toLowerCase()
                                            .contains(needle)) {
                                ids.add(v.getProcessInstanceId());
                            }
                        });
            }
            if (type == null || type.isBlank()
                    || InspectConstants.TYPE_CASE.equals(type)) {
                var scanned = cmmnHistoryService
                        .createHistoricVariableInstanceQuery()
                        .listPage(0, cap + 1);
                truncated |= isCapped(scanned.size(), cap);
                scanned.subList(0, Math.min(scanned.size(), cap))
                        .forEach(v -> {
                            if (!v.getVariableName().startsWith(
                                    InspectConstants
                                            .SYSTEM_VARIABLE_PREFIX)
                                    && !isSensitive(
                                            v.getVariableName())
                                    && rowIds.contains(v.getScopeId())
                                    && String.valueOf(v.getValue())
                                            .toLowerCase()
                                            .contains(needle)) {
                                ids.add(v.getScopeId());
                            }
                        });
            }
        } catch (RuntimeException ignored) {
            // Variable search is best-effort; row search still works,
            // but the result is partial and must say so.
            truncated = true;
        }
        return new VariableMatches(ids, truncated);
    }

    // --- detail ----------------------------------------------------

    public Map<String, Object> detail(HeaderAccessService.Identity identity,
                                      String type, String id) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        return InspectConstants.TYPE_CASE.equals(type)
                ? caseDetail(tenant, id) : processDetail(tenant, id);
    }

    private Map<String, Object> processDetail(String tenant, String id) {
        ProcessInstance instance = runtimeService
                .createProcessInstanceQuery().processInstanceId(id)
                .singleResult();
        HistoricProcessInstance historic = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceId(id).singleResult();
        if (instance == null && historic == null) {
            throw InspectException.notFound("Process instance");
        }
        String engineTenant = instance != null ? instance.getTenantId()
                : historic.getTenantId();
        if (!matchesTenant(tenant, engineTenant)) {
            throw InspectException.notFound("Process instance");
        }
        String definitionId = instance != null
                ? instance.getProcessDefinitionId()
                : historic.getProcessDefinitionId();
        Set<String> currentSet = new LinkedHashSet<>();
        List<Map<String, Object>> tree = new ArrayList<>();
        if (instance != null) {
            for (Execution execution : runtimeService
                    .createExecutionQuery().processInstanceId(id).list()) {
                List<String> activities = runtimeService
                        .getActiveActivityIds(execution.getId());
                currentSet.addAll(activities);
                tree.add(map("id", execution.getId(),
                        "parentId", execution.getParentId(),
                        "activityIds", activities,
                        "ended", execution.isEnded(),
                        "suspended", execution.isSuspended()));
            }
        }
        Set<String> completed = new LinkedHashSet<>();
        List<Map<String, Object>> timeline = new ArrayList<>();
        // Timeline is capped at the most recent MAX_TIMELINE rows
        // (cap+1 fetch detects overflow); timelineTruncated in the
        // body says when older rows were left out. Completed
        // highlight likewise covers the capped window only then.
        List<HistoricActivityInstance> activities = historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(id)
                .orderByHistoricActivityInstanceStartTime().desc()
                .listPage(0, InspectConstants.MAX_TIMELINE + 1);
        boolean timelineTruncated = isCapped(activities.size(),
                InspectConstants.MAX_TIMELINE);
        activities = new ArrayList<>(activities.subList(0, Math.min(
                activities.size(), InspectConstants.MAX_TIMELINE)));
        Collections.reverse(activities);
        for (HistoricActivityInstance activity : activities) {
            if (activity.getEndTime() != null) {
                completed.add(activity.getActivityId());
            }
            timeline.add(map("time", iso(activity.getStartTime()),
                    "endTime", iso(activity.getEndTime()),
                    "kind", "activity",
                    "label", first(activity.getActivityName(),
                            activity.getActivityId()),
                    "elementId", activity.getActivityId(),
                    "elementType", activity.getActivityType(),
                    "assignee", activity.getAssignee()));
        }
        if (instance != null) {
            // Async wait: the execution has no active activity id
            // while its job waits; the job element is the current
            // activity (skip/breakpoint truth).
            jobs(id, false).forEach(job -> {
                if (job.get("elementId") != null) {
                    currentSet.add(String.valueOf(
                            job.get("elementId")));
                }
            });
            runtimeService.createExecutionQuery()
                    .processInstanceId(id).list().forEach(e -> {
                        if (e.getActivityId() != null) {
                            currentSet.add(e.getActivityId());
                        }
                    });
        }
        List<String> current = new ArrayList<>(currentSet);
        List<String> incident = incidentActivities(id, false, current);
        if (instance == null && tree.isEmpty()) {
            tree = historicProcessTree(id);
        }
        Map<String, Object> body = baseDetail(id,
                InspectConstants.TYPE_PROCESS,
                instance != null ? first(instance.getName(),
                        instance.getProcessDefinitionName(),
                        instance.getProcessDefinitionKey())
                        : first(historic.getName(),
                                historic.getProcessDefinitionName(),
                                historic.getProcessDefinitionKey()),
                instance != null ? instance.getProcessDefinitionKey()
                        : historic.getProcessDefinitionKey(),
                instance == null ? processHistoricStatus(historic)
                        : instance.isSuspended()
                                ? InspectConstants.STATUS_SUSPENDED
                                : InspectConstants.STATUS_RUNNING,
                instance != null ? instance.getBusinessKey()
                        : historic.getBusinessKey(),
                instance != null ? instance.getStartTime()
                        : historic.getStartTime(),
                historic == null ? null : historic.getEndTime());
        body.put("currentActivities", current);
        body.put("incidentActivities", incident);
        body.put("executionTree", tree);
        putDiagram(body, bpmnDiagram(definitionId, current, completed,
                incident), current);
        putVariables(body, instance == null ? Map.of()
                : runtimeService.getVariablesLocal(id),
                historicVariables(id));
        body.put("jobs", jobs(id, false));
        body.put("waitingEvents", instance == null ? List.of()
                : waitingEvents(id, false));
        body.put("exceptions", exceptions(id, false));
        body.put("details", processDetails(id, instance, historic,
                definitionId, body.get("status")));
        putTimeline(body, tenant, id, timeline, timelineTruncated);
        body.put("breakpoints", breakpointViews(tenant,
                InspectConstants.TYPE_PROCESS, id, current));
        body.put("canPause", instance != null && !instance.isSuspended());
        body.put("canResume", instance != null && instance.isSuspended());
        body.put("isTestRun", isTestRun(false, id, instance != null));
        return body;
    }

    private Map<String, Object> caseDetail(String tenant, String id) {
        CaseInstance instance = cmmnRuntimeService
                .createCaseInstanceQuery().caseInstanceId(id)
                .singleResult();
        HistoricCaseInstance historic = cmmnHistoryService
                .createHistoricCaseInstanceQuery().caseInstanceId(id)
                .singleResult();
        if (instance == null && historic == null) {
            throw InspectException.notFound("Case instance");
        }
        String engineTenant = instance != null ? instance.getTenantId()
                : historic.getTenantId();
        if (!matchesTenant(tenant, engineTenant)) {
            throw InspectException.notFound("Case instance");
        }
        String definitionId = instance != null
                ? instance.getCaseDefinitionId()
                : historic.getCaseDefinitionId();
        Set<String> currentSet = new LinkedHashSet<>();
        List<Map<String, Object>> tree = new ArrayList<>();
        if (instance != null) {
            for (PlanItemInstance planItem : cmmnRuntimeService
                    .createPlanItemInstanceQuery().caseInstanceId(id)
                    .list()) {
                if ("active".equalsIgnoreCase(planItem.getState())
                        || "enabled".equalsIgnoreCase(planItem.getState())) {
                    currentSet.add(planItem.getPlanItemDefinitionId());
                }
                tree.add(map("id", planItem.getId(),
                        "parentId", planItem.getStageInstanceId(),
                        "activityIds",
                        List.of(planItem.getPlanItemDefinitionId()),
                        "name", first(planItem.getName(),
                                planItem.getPlanItemDefinitionId()),
                        "state", planItem.getState(),
                        "stage", planItem.isStage(),
                        "assignee", planItem.getAssignee()));
            }
        }
        Set<String> completed = new LinkedHashSet<>();
        List<Map<String, Object>> timeline = new ArrayList<>();
        List<HistoricPlanItemInstance> planItems = cmmnHistoryService
                .createHistoricPlanItemInstanceQuery()
                .planItemInstanceCaseInstanceId(id)
                .orderByCreateTime().desc()
                .listPage(0, InspectConstants.MAX_TIMELINE + 1);
        boolean timelineTruncated = isCapped(planItems.size(),
                InspectConstants.MAX_TIMELINE);
        planItems = new ArrayList<>(planItems.subList(0, Math.min(
                planItems.size(), InspectConstants.MAX_TIMELINE)));
        Collections.reverse(planItems);
        for (HistoricPlanItemInstance planItem : planItems) {
            if (planItem.getEndedTime() != null) {
                completed.add(planItem.getPlanItemDefinitionId());
            }
            timeline.add(map("time", iso(planItem.getCreateTime()),
                    "endTime", iso(planItem.getEndedTime()),
                    "kind", "planItem",
                    "label", first(planItem.getName(),
                            planItem.getPlanItemDefinitionId()),
                    "elementId", planItem.getPlanItemDefinitionId(),
                    "elementType", planItem.getPlanItemDefinitionType(),
                    "state", planItem.getState(),
                    "assignee", planItem.getAssignee()));
        }
        List<String> current = new ArrayList<>(currentSet);
        List<String> incident = incidentActivities(id, true, current);
        if (instance == null && tree.isEmpty()) {
            tree = historicCaseTree(id);
        }
        Map<String, Object> body = baseDetail(id,
                InspectConstants.TYPE_CASE,
                instance != null ? first(instance.getName(),
                        instance.getCaseDefinitionName(),
                        instance.getCaseDefinitionKey())
                        : first(historic.getName(),
                                historic.getCaseDefinitionName(),
                                historic.getCaseDefinitionKey()),
                instance != null ? instance.getCaseDefinitionKey()
                        : historic.getCaseDefinitionKey(),
                instance == null ? caseHistoricStatus(historic)
                        : InspectConstants.STATUS_RUNNING,
                instance != null ? instance.getBusinessKey()
                        : historic.getBusinessKey(),
                instance != null ? instance.getStartTime()
                        : historic.getStartTime(),
                historic == null ? null : historic.getEndTime());
        body.put("currentActivities", current);
        body.put("incidentActivities", incident);
        body.put("executionTree", tree);
        putDiagram(body, cmmnDiagram(definitionId, current, completed,
                incident), current);
        putVariables(body, instance == null ? Map.of()
                : cmmnRuntimeService.getVariables(id),
                historicCaseVariables(id));
        body.put("jobs", jobs(id, true));
        body.put("waitingEvents", instance == null ? List.of()
                : waitingEvents(id, true));
        body.put("exceptions", exceptions(id, true));
        body.put("details", caseDetails(id, instance, historic,
                definitionId, body.get("status")));
        putTimeline(body, tenant, id, timeline, timelineTruncated);
        body.put("breakpoints", breakpointViews(tenant,
                InspectConstants.TYPE_CASE, id, current));
        // Engine cannot suspend a case: pause stays unavailable.
        body.put("canPause", false);
        body.put("canResume", false);
        body.put("isTestRun", isTestRun(true, id, instance != null));
        return body;
    }

    private Map<String, Object> baseDetail(String id, String type,
            String name, String definitionKey, String status,
            String businessKey, Date start, Date end) {
        return map("id", id, "type", type, "name", name,
                "definitionKey", definitionKey, "status", status,
                "businessKey", businessKey, "startTime", iso(start),
                "endTime", iso(end));
    }

    // --- diagram ---------------------------------------------------
    // Elements carry kind (stage/step/sentry) + parentId so the UI can
    // draw real containers; connectors carry the actual sequence flows
    // (BPMN) and sentry entry/exit wiring (CMMN) from the model, never
    // inferred order. Sentry elements are diamonds on their connector.

    @SuppressWarnings("unchecked")
    private void putDiagram(Map<String, Object> body,
            Map<String, Object> diagram, List<String> current) {
        List<Map<String, Object>> elements =
                (List<Map<String, Object>>) diagram.get("elements");
        body.put("diagram", elements);
        body.put("connectors", diagram.get("connectors"));
        // Display names for the header: raw activity ids never surface.
        Map<String, String> names = new LinkedHashMap<>();
        elements.forEach(e -> names.put(String.valueOf(e.get("id")),
                String.valueOf(e.get("name"))));
        body.put("currentActivityNames", current.stream()
                .map(id -> names.getOrDefault(id, id)).distinct().toList());
    }

    private Map<String, Object> bpmnDiagram(String definitionId,
            List<String> current, Set<String> completed,
            List<String> incident) {
        List<Map<String, Object>> elements = new ArrayList<>();
        List<Map<String, Object>> connectors = new ArrayList<>();
        if (definitionId == null) {
            return map("elements", elements, "connectors", connectors);
        }
        BpmnModel model = repositoryService.getBpmnModel(definitionId);
        if (model == null || model.getMainProcess() == null) {
            return map("elements", elements, "connectors", connectors);
        }
        for (FlowElement element : model.getMainProcess()
                .getFlowElements()) {
            if (element instanceof SequenceFlow flow) {
                connectors.add(connector(flow.getId(), flow.getSourceRef(),
                        flow.getTargetRef(),
                        InspectConstants.CONNECTOR_SEQUENCE,
                        flow.getName()));
                continue;
            }
            GraphicInfo info = model.getGraphicInfo(element.getId());
            elements.add(diagramElement(element.getId(), element.getName(),
                    element.getClass().getSimpleName(),
                    InspectConstants.KIND_STEP, null,
                    info == null ? null : info.getX(),
                    info == null ? null : info.getY(),
                    info == null ? null : info.getWidth(),
                    info == null ? null : info.getHeight(),
                    current, completed, incident));
        }
        return map("elements", elements, "connectors", connectors);
    }

    private Map<String, Object> cmmnDiagram(String definitionId,
            List<String> current, Set<String> completed,
            List<String> incident) {
        List<Map<String, Object>> elements = new ArrayList<>();
        List<Map<String, Object>> connectors = new ArrayList<>();
        if (definitionId == null) {
            return map("elements", elements, "connectors", connectors);
        }
        CmmnModel model = cmmnRepositoryService.getCmmnModel(definitionId);
        if (model == null || model.getPrimaryCase() == null
                || model.getPrimaryCase().getPlanModel() == null) {
            return map("elements", elements, "connectors", connectors);
        }
        Stage planModel = model.getPrimaryCase().getPlanModel();
        // Sentry on-parts reference plan item ids; elements use
        // definition ids, so map across every stage first.
        Map<String, String> definitionByPlanItem = new LinkedHashMap<>();
        Map<String, String> parentByDefinition = new LinkedHashMap<>();
        collectPlanItemDefinitions(planModel, definitionByPlanItem,
                parentByDefinition);
        collectStage(planModel, null, model, current, completed, incident,
                definitionByPlanItem, parentByDefinition, elements,
                connectors);
        return map("elements", elements, "connectors", connectors);
    }

    private void collectPlanItemDefinitions(Stage stage,
            Map<String, String> definitionByPlanItem,
            Map<String, String> parentByDefinition) {
        if (stage.getPlanItems() != null) {
            for (PlanItem item : stage.getPlanItems()) {
                definitionByPlanItem.put(item.getId(),
                        item.getDefinitionRef());
                // Plan item containment is the real parent (a
                // discretionary fragment's steps are defined in the
                // outer stage but belong to the fragment).
                if (item.getDefinitionRef() != null) {
                    parentByDefinition.put(item.getDefinitionRef(),
                            stage.getId());
                }
            }
        }
        if (stage.getPlanItemDefinitions() != null) {
            for (PlanItemDefinition definition
                    : stage.getPlanItemDefinitions()) {
                if (definition instanceof Stage nested) {
                    collectPlanItemDefinitions(nested,
                            definitionByPlanItem, parentByDefinition);
                }
            }
        }
    }

    private void collectStage(Stage stage, String parentId,
            CmmnModel model, List<String> current,
            Set<String> completed, List<String> incident,
            Map<String, String> definitionByPlanItem,
            Map<String, String> parentByDefinition,
            List<Map<String, Object>> elements,
            List<Map<String, Object>> connectors) {
        elements.add(diagramElement(stage.getId(), stage.getName(),
                "Stage", InspectConstants.KIND_STAGE, parentId,
                model.getGraphicInfo(stage.getId()), current, completed,
                incident));
        // Sentry diamonds belonging to this stage.
        Map<String, Sentry> sentries = new LinkedHashMap<>();
        if (stage.getSentries() != null) {
            for (Sentry sentry : stage.getSentries()) {
                sentries.put(sentry.getId(), sentry);
                elements.add(diagramElement(sentry.getId(),
                        sentry.getName(), "Sentry",
                        InspectConstants.KIND_SENTRY, stage.getId(),
                        model.getGraphicInfo(sentry.getId()), current,
                        completed, incident));
            }
        }
        // Entry/exit wiring: source step -> sentry -> target step.
        if (stage.getPlanItems() != null) {
            for (PlanItem item : stage.getPlanItems()) {
                addCriterionConnectors(item.getEntryCriteria(),
                        item.getDefinitionRef(),
                        InspectConstants.CONNECTOR_SENTRY_ENTRY, model,
                        definitionByPlanItem, elements, connectors);
                addCriterionConnectors(item.getExitCriteria(),
                        item.getDefinitionRef(),
                        InspectConstants.CONNECTOR_SENTRY_EXIT, model,
                        definitionByPlanItem, elements, connectors);
            }
        }
        addCriterionConnectors(stage.getExitCriteria(), stage.getId(),
                InspectConstants.CONNECTOR_SENTRY_EXIT, model,
                definitionByPlanItem, elements, connectors);
        if (stage.getPlanItemDefinitions() == null) {
            return;
        }
        for (PlanItemDefinition definition
                : stage.getPlanItemDefinitions()) {
            if (definition instanceof Stage nested) {
                collectStage(nested,
                        parentByDefinition.getOrDefault(nested.getId(),
                                stage.getId()),
                        model, current, completed, incident,
                        definitionByPlanItem,
                        parentByDefinition, elements, connectors);
            } else {
                elements.add(diagramElement(definition.getId(),
                        definition.getName(),
                        definition.getClass().getSimpleName(),
                        InspectConstants.KIND_STEP,
                        parentByDefinition.getOrDefault(definition.getId(),
                                stage.getId()),
                        model.getGraphicInfo(definition.getId()), current,
                        completed, incident));
            }
        }
    }

    private void addCriterionConnectors(List<Criterion> criteria,
            String targetDefinitionId, String kind, CmmnModel model,
            Map<String, String> definitionByPlanItem,
            List<Map<String, Object>> elements,
            List<Map<String, Object>> connectors) {
        if (criteria == null) {
            return;
        }
        for (Criterion criterion : criteria) {
            Sentry sentry = criterion.getSentry();
            String sentryId = sentry != null ? sentry.getId()
                    : criterion.getSentryRef();
            if (sentryId == null || targetDefinitionId == null) {
                continue;
            }
            boolean known = elements.stream().anyMatch(
                    e -> sentryId.equals(e.get("id")));
            if (!known) {
                // Sentry defined in a parent stage: still draw it,
                // attached to the target.
                elements.add(diagramElement(sentryId,
                        sentry == null ? null : sentry.getName(), "Sentry",
                        InspectConstants.KIND_SENTRY, targetDefinitionId,
                        null, null, null, null, List.of(), Set.of()));
            }
            if (sentry != null && sentry.getOnParts() != null) {
                for (SentryOnPart onPart : sentry.getOnParts()) {
                    String source = definitionByPlanItem.getOrDefault(
                            onPart.getSourceRef(), onPart.getSourceRef());
                    if (source != null) {
                        connectors.add(connector(
                                sentryId + "-in-" + source, source,
                                sentryId, kind, onPart.getStandardEvent()));
                    }
                }
            }
            connectors.add(connector(sentryId + "-out", sentryId,
                    targetDefinitionId, kind, null));
        }
    }

    private Map<String, Object> connector(String id, String sourceId,
            String targetId, String kind, String label) {
        return map("id", id, "sourceId", sourceId, "targetId", targetId,
                "kind", kind, "label", label);
    }

    private Map<String, Object> diagramElement(String id, String name,
            String type, String kind, String parentId,
            org.flowable.cmmn.model.GraphicInfo info,
            List<String> current, Set<String> completed) {
        return diagramElement(id, name, type, kind, parentId, info,
                current, completed, List.of());
    }

    private Map<String, Object> diagramElement(String id, String name,
            String type, String kind, String parentId,
            org.flowable.cmmn.model.GraphicInfo info,
            List<String> current, Set<String> completed,
            List<String> incident) {
        return diagramElement(id, name, type, kind, parentId,
                info == null ? null : info.getX(),
                info == null ? null : info.getY(),
                info == null ? null : info.getWidth(),
                info == null ? null : info.getHeight(), current,
                completed, incident);
    }

    private Map<String, Object> diagramElement(String id, String name,
            String type, String kind, String parentId, Double x, Double y,
            Double width, Double height, List<String> current,
            Set<String> completed) {
        return diagramElement(id, name, type, kind, parentId, x, y,
                width, height, current, completed, List.of());
    }

    private Map<String, Object> diagramElement(String id, String name,
            String type, String kind, String parentId, Double x, Double y,
            Double width, Double height, List<String> current,
            Set<String> completed, List<String> incident) {
        String state = incident.contains(id) ? "incident"
                : current.contains(id) ? "current"
                : completed.contains(id) ? "completed" : "pending";
        return map("id", id, "name", first(name, id), "elementType", type,
                "kind", kind, "parentId", parentId, "state", state,
                "x", x, "y", y, "width", width, "height", height);
    }

    // --- variables / trigger / step --------------------------------

    /** EL-addressable variable name: letter then letters/digits/_/$. */
    private static final java.util.regex.Pattern VARIABLE_NAME =
            java.util.regex.Pattern.compile(
                    "\\p{L}[\\p{L}\\p{N}_$]*");

    /**
     * Credential-looking variable names: values are redacted in
     * audit, masked in detail, unmatchable in list search and not
     * addressable from evaluate (one list, every surface).
     */
    private static final java.util.regex.Pattern SENSITIVE_NAME =
            java.util.regex.Pattern.compile("(?i).*(password|passwd"
                    + "|pwd|secret|token|api[-_]?key|private[-_]?key"
                    + "|access[-_]?key|authorization|credential"
                    + "|session|cookie|bearer|jwt).*");

    /**
     * Variable names must be addressable in evaluate and non-system
     * (wave1b adversarial-5): "a.b"/"a b" could be created but never
     * referenced, and an over-long name failed as a generic 409 from
     * the engine instead of a clear 400 here.
     */
    static void requireVariableName(String name) {
        if (name == null || name.isBlank()
                || name.length() > InspectConstants.MAX_VARIABLE_NAME
                || !VARIABLE_NAME.matcher(name).matches()) {
            throw InspectException.invalid(
                    "Variable name must start with a letter, contain "
                    + "only letters, digits, '_' or '$', and be at "
                    + "most " + InspectConstants.MAX_VARIABLE_NAME
                    + " characters");
        }
    }

    /**
     * Audit rendering of a variable value: credential-looking names
     * never carry their value into the audit trail, whatever the
     * detail format (wave1b adversarial-1: "variable=apiToken ...
     * after=<value>" slipped past the assignment redactor).
     */
    static String auditValue(String name, Object value) {
        return isSensitive(name)
                ? InspectConstants.MASKED_VALUE : truncate(value);
    }

    /** True for password/secret/token-style variable names. */
    static boolean isSensitive(String name) {
        return name != null && SENSITIVE_NAME.matcher(name).matches();
    }

    /** Failure audit for write actions (wave1b adversarial-8). */
    private void auditFailure(String tenant, String action,
            HeaderAccessService.Identity identity, String type,
            String id, RuntimeException failure) {
        try {
            audit.record(tenant, AuditDefaults.INSPECT, action,
                    identity.userId(), InspectConstants.RES_INSTANCE,
                    id, AuditDefaults.FAILURE,
                    "type=" + type + " error="
                            + truncate(failure.getMessage()));
        } catch (RuntimeException ignored) {
            // Audit must never mask the original failure.
        }
    }

    /** Reject system ('_') keys in any caller-supplied variable map. */
    static Map<String, Object> sanitizeVariables(
            Map<String, Object> variables) {
        Map<String, Object> vars = variables == null ? Map.of()
                : variables;
        vars.keySet().forEach(InspectInstanceService::requireVariableName);
        return vars;
    }

    public Map<String, Object> setVariable(
            HeaderAccessService.Identity identity, String type, String id,
            String name, Object value) {
        return setVariable(identity, type, id, name, value,
                InspectConstants.SCOPE_INSTANCE, null);
    }

    /**
     * Set a variable, optionally in one BPMN execution's local
     * scope [own-decision]: local writes never leak to instance
     * scope and vice versa; an execution of another instance (or
     * tenant) is 404. CMMN local scope is 422, not faked.
     */
    public Map<String, Object> setVariable(
            HeaderAccessService.Identity identity, String type, String id,
            String name, Object value, String scope,
            String executionId) {
        try {
            return setVariableInternal(identity, type, id, name, value,
                    scope, executionId);
        } catch (InspectException e) {
            auditFailure(identity.effectiveTenant(), "variable.set",
                    identity, type, id, e);
            throw e;
        }
    }

    private Map<String, Object> setVariableInternal(
            HeaderAccessService.Identity identity, String type, String id,
            String name, Object value, String scope,
            String executionId) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        requireVariableName(name);
        String effectiveScope = requireScope(scope);
        requireRunning(tenant, type, id);
        boolean local = InspectConstants.SCOPE_LOCAL
                .equals(effectiveScope);
        if (local) {
            requireLocalExecution(type, id, executionId);
        }
        Object before = local
                ? runtimeService.getVariableLocal(executionId, name)
                : InspectConstants.TYPE_CASE.equals(type)
                ? cmmnRuntimeService.getVariable(id, name)
                : runtimeService.getVariable(id, name);
        try {
            if (local) {
                runtimeService.setVariableLocal(executionId, name,
                        value);
            } else if (InspectConstants.TYPE_CASE.equals(type)) {
                cmmnRuntimeService.setVariable(id, name, value);
            } else {
                runtimeService.setVariable(id, name, value);
            }
        } catch (RuntimeException e) {
            // Suspended process (pause/breakpoint): engine rejects
            // variable writes; surface a clean 409, never raw 500.
            throw InspectException.conflict(cleanEngineMessage(
                    "variable", e));
        }
        audit.record(AuditTrail.AuditEvent.user(tenant,
                AuditDefaults.INSPECT, "variable.set",
                identity.userId(), InspectConstants.RES_INSTANCE, id,
                AuditDefaults.SUCCESS,
                "type=" + type + " variable=" + name + " scope="
                        + effectiveScope + " before="
                        + auditValue(name, before) + " after="
                        + auditValue(name, value))
                .withScope(InspectConstants.TYPE_CASE.equals(type)
                                ? AuditDefaults.SCOPE_CMMN
                                : AuditDefaults.SCOPE_BPMN,
                        id, null, "variable", "set"));
        recorder.append(tenant, type, id, "variable.set",
                map("name", name, "value", jsonSafe(value, false),
                        "scope", effectiveScope),
                identity.userId());
        return detail(identity, type, id);
    }

    static String requireScope(String scope) {
        String effective = scope == null || scope.isBlank()
                ? InspectConstants.SCOPE_INSTANCE : scope;
        if (!InspectConstants.VARIABLE_SCOPES.contains(effective)) {
            throw InspectException.invalid(
                    "Unknown variable scope: " + scope);
        }
        return effective;
    }

    /** Local scope is BPMN-execution only; foreign execution 404. */
    void requireLocalExecution(String type, String id,
                               String executionId) {
        if (InspectConstants.TYPE_CASE.equals(type)) {
            throw InspectException.unsupported(
                    "Local variables are only available on a process "
                    + "execution, not on a case");
        }
        if (executionId == null || executionId.isBlank()
                || runtimeService.createExecutionQuery()
                        .executionId(executionId)
                        .processInstanceId(id).count() == 0) {
            throw InspectException.notFound("Execution");
        }
    }

    /**
     * Variables of one scope [own-decision]: instance scope is the
     * detail list; local scope reads one execution's local
     * variables only. Sensitive masked, system hidden, both scopes.
     */
    public Map<String, Object> variablesInScope(
            HeaderAccessService.Identity identity, String type,
            String id, String scope, String executionId) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        String effectiveScope = requireScope(scope);
        // Existence + tenant (404 across tenants) via detail rules;
        // a finished instance still answers with its historic list.
        Map<String, Object> detail = detail(identity, type, id);
        if (InspectConstants.SCOPE_INSTANCE.equals(effectiveScope)) {
            return map("scope", effectiveScope, "executionId", null,
                    "variables", detail.get("variables"),
                    "total", detail.get("variablesTotal"));
        }
        requireLocalExecution(type, id, executionId);
        Map<String, Object> local = runtimeService
                .getVariablesLocal(executionId);
        List<Map<String, Object>> views = variables(local, Map.of());
        views.forEach(view -> view.put("scope",
                InspectConstants.SCOPE_LOCAL));
        return map("scope", effectiveScope,
                "executionId", executionId,
                "variables", views, "total", views.size());
    }

    public Map<String, Object> trigger(
            HeaderAccessService.Identity identity, String type, String id,
            String kind, String name, String executionId,
            Map<String, Object> variables) {
        return trigger(identity, type, id, kind, name, executionId,
                null, variables);
    }

    public Map<String, Object> trigger(
            HeaderAccessService.Identity identity, String type, String id,
            String kind, String name, String executionId, String jobId,
            Map<String, Object> variables) {
        try {
            return triggerInternal(identity, type, id, kind, name,
                    executionId, jobId, variables);
        } catch (InspectException e) {
            auditFailure(identity.effectiveTenant(),
                    "trigger." + kind, identity, type, id, e);
            throw e;
        }
    }

    private Map<String, Object> triggerInternal(
            HeaderAccessService.Identity identity, String type, String id,
            String kind, String name, String executionId, String jobId,
            Map<String, Object> variables) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        if (kind == null
                || !InspectConstants.TRIGGER_KINDS.contains(kind)) {
            throw InspectException.invalid("Unknown trigger kind: " + kind);
        }
        requireRunning(tenant, type, id);
        Map<String, Object> vars = sanitizeVariables(variables);
        Set<String> completedBefore = completedActivities(type, id);
        try {
            switch (kind) {
                case InspectConstants.TRIGGER_TIMER -> triggerTimer(type, id, jobId);
                case InspectConstants.TRIGGER_WAIT -> triggerWait(type, id,
                        executionId, vars);
                case InspectConstants.TRIGGER_SIGNAL -> {
                    requireName(name, kind);
                    if (InspectConstants.TYPE_CASE.equals(type)) {
                        triggerCaseSignal(id, name, executionId);
                    } else {
                    runtimeService.signalEventReceived(name,
                            requireEventExecution(id, executionId,
                                    InspectConstants.TRIGGER_SIGNAL,
                                    name), vars);
                    }
                }
                case InspectConstants.TRIGGER_MESSAGE -> {
                    requireName(name, kind);
                    if (InspectConstants.TYPE_CASE.equals(type)) {
                        throw InspectException.unsupported(
                                "Message events can only be triggered "
                                + "on a process, not on a case");
                    }
                    runtimeService.messageEventReceived(name,
                            requireEventExecution(id, executionId,
                                    InspectConstants.TRIGGER_MESSAGE,
                                    name), vars);
                }
                default -> throw InspectException.invalid(kind);
            }
        } catch (InspectException e) {
            throw e;
        } catch (RuntimeException e) {
            throw InspectException.conflict(cleanEngineMessage(kind, e));
        }
        audit.record(tenant, AuditDefaults.INSPECT, "trigger." + kind,
                identity.userId(), InspectConstants.RES_INSTANCE, id,
                AuditDefaults.SUCCESS,
                "type=" + type + (name == null ? "" : " name=" + name));
        recorder.append(tenant, type, id, "trigger." + kind,
                map("kind", kind, "name", name,
                        "variables", jsonSafeMap(vars)),
                identity.userId());
        enforceBreakpoints(identity, tenant, type, id,
                completedBefore);
        return detail(identity, type, id);
    }

    private void triggerTimer(String type, String id) {
        triggerTimer(type, id, null);
    }

    private void triggerTimer(String type, String id, String jobId) {
        List<Job> timers = InspectConstants.TYPE_CASE.equals(type)
                ? cmmnManagementService.createTimerJobQuery()
                        .caseInstanceId(id).list()
                : managementService.createTimerJobQuery()
                        .processInstanceId(id).list();
        List<Job> matching = timers.stream()
                .filter(job -> jobId == null || jobId.equals(job.getId()))
                .toList();
        if (matching.isEmpty()) {
            throw InspectException.conflict(jobId == null
                    ? "No timer job on instance"
                    : "Timer job not found on instance");
        }
        if (jobId == null && matching.size() > 1) {
            throw InspectException.conflict(
                    "Several timers are waiting; choose the timer "
                    + "to trigger");
        }
        Job timer = matching.get(0);
        try {
            if (InspectConstants.TYPE_CASE.equals(type)) {
                cmmnManagementService
                        .moveTimerToExecutableJob(timer.getId());
                cmmnManagementService.executeJob(timer.getId());
            } else {
                managementService.moveTimerToExecutableJob(timer.getId());
                managementService.executeJob(timer.getId());
            }
        } catch (RuntimeException e) {
            // The async executor may pick the moved job up first and
            // run it; then executeJob conflicts although the timer
            // already fired. That is success (audited by the caller),
            // not a failed trigger with a hidden side effect.
            if (!jobStillExists(type, timer.getId())) {
                return;
            }
            throw e;
        }
    }

    private boolean jobStillExists(String type, String jobId) {
        try {
            if (InspectConstants.TYPE_CASE.equals(type)) {
                return cmmnManagementService.createJobQuery()
                        .jobId(jobId).count() > 0
                        || cmmnManagementService.createTimerJobQuery()
                                .jobId(jobId).count() > 0
                        || cmmnManagementService
                                .createDeadLetterJobQuery()
                                .jobId(jobId).count() > 0
                        || cmmnManagementService
                                .createSuspendedJobQuery()
                                .jobId(jobId).count() > 0;
            }
            return managementService.createJobQuery().jobId(jobId)
                    .count() > 0
                    || managementService.createTimerJobQuery()
                            .jobId(jobId).count() > 0
                    || managementService.createDeadLetterJobQuery()
                            .jobId(jobId).count() > 0
                    || managementService.createSuspendedJobQuery()
                            .jobId(jobId).count() > 0;
        } catch (RuntimeException ignored) {
            return true;
        }
    }

    /** Engine messages without raw ids / implementation details. */
    static String cleanEngineMessage(String action, RuntimeException e) {
        String message = e.getMessage() == null ? "" : e.getMessage();
        String lower = message.toLowerCase();
        if (lower.contains("no subscription")
                || lower.contains("no execution")
                || lower.contains("not waiting")
                || lower.contains("cannot find")) {
            return "Nothing is waiting for this "
                    + ("signal".equals(action) || "message".equals(action)
                            ? action : "trigger")
                    + " on this instance";
        }
        if (lower.contains("suspended")) {
            return "This instance is paused; resume it before "
                    + "changing variables or triggering events";
        }
        if (lower.contains("concurrently")
                || lower.contains("optimistic")) {
            return "The instance changed at the same time; "
                    + "reload and try again";
        }
        if (lower.contains("unknown property")
                || lower.contains("expression")
                || lower.contains("could not execute")
                || message.contains("${")
                || lower.contains("with execution")) {
            // Raw engine text embeds the model expression and
            // definition coordinates; never surface it (runtime-5).
            return "The job could not be completed; check the "
                    + "model and its variables, then retry";
        }
        if (lower.contains("already suspended")
                || lower.contains("is suspended")
                || lower.contains("not suspended")
                || lower.contains("already active")) {
            return "This instance is already in that state";
        }
        String cleaned = message
                .replaceAll("[0-9a-fA-F]{8}-[0-9a-fA-F-]{27,}", "…")
                .replaceAll("\\b[\\w.$]+@[0-9a-fA-F]+\\b", "…")
                .replaceAll("(?i)execution id\\s*[:=]?\\s*\\S+", "execution")
                .replaceAll("(?i)definition id\\s*[:=]?\\s*\\S+",
                        "definition")
                .trim();
        if (cleaned.isBlank() || cleaned.length() > 200) {
            return "The action could not be completed on this instance";
        }
        return cleaned;
    }

    /**
     * Dead-letter/timer exception text for the UI: plain language,
     * never the raw engine message with model expressions or ids
     * (wave1b runtime-5). The collapsed stacktrace stays available
     * as operator detail.
     */
    static String cleanJobException(String message) {
        if (message == null || message.isBlank()) {
            return null;
        }
        String cleaned = cleanEngineMessage("job",
                new RuntimeException(message));
        // Only the known plain-language categories surface; any
        // other raw engine text becomes one honest generic line.
        return cleaned.startsWith("Nothing is waiting")
                || cleaned.startsWith("This instance")
                || cleaned.startsWith("The instance changed")
                || cleaned.startsWith("The job could not")
                ? cleaned
                : "The job could not be completed; check the "
                        + "model and its variables, then retry";
    }

    /**
     * CMMN signal: the OSS API has no signalEventReceived for cases;
     * triggering the matching signal event listener plan item is the
     * real engine path. If the engine rejects it, surface a clean
     * conflict instead of faking delivery.
     */
    private void triggerCaseSignal(String id, String name,
                                   String executionId) {
        var matches = cmmnRuntimeService
                .createSignalEventListenerInstanceQuery()
                .caseInstanceId(id).list().stream()
                .filter(l -> name.equals(l.getName())
                        && (executionId == null
                                || executionId.equals(l.getId())))
                .toList();
        if (matches.isEmpty()) {
            throw InspectException.conflict(
                    "Nothing is waiting for this signal on this "
                    + "instance");
        }
        if (executionId == null && matches.size() > 1) {
            throw InspectException.conflict(
                    "Several listeners wait for this signal; choose "
                    + "the waiting event to trigger");
        }
        var listener = matches.get(0);
        cmmnRuntimeService.triggerPlanItemInstance(listener.getId());
    }

    private void triggerWait(String type, String id, String executionId,
                             Map<String, Object> vars) {
        if (InspectConstants.TYPE_CASE.equals(type)) {
            // Exact listener/plan-item instance id only: never match a
            // definition id (several instances share it) and never
            // guess among several candidates (adv-4).
            List<String> userEvents = cmmnRuntimeService
                    .createUserEventListenerInstanceQuery()
                    .caseInstanceId(id).list().stream()
                    .map(l -> l.getId()).toList();
            List<String> genericEvents = cmmnRuntimeService
                    .createGenericEventListenerInstanceQuery()
                    .caseInstanceId(id).list().stream()
                    .map(l -> l.getId()).toList();
            List<PlanItemInstance> enabled = cmmnRuntimeService
                    .createPlanItemInstanceQuery().caseInstanceId(id)
                    .planItemInstanceStateEnabled().list();
            if (executionId != null) {
                if (userEvents.contains(executionId)) {
                    cmmnRuntimeService
                            .completeUserEventListenerInstance(
                                    executionId);
                    return;
                }
                if (genericEvents.contains(executionId)) {
                    cmmnRuntimeService
                            .completeGenericEventListenerInstance(
                                    executionId);
                    return;
                }
                PlanItemInstance target = enabled.stream()
                        .filter(pl -> executionId.equals(pl.getId()))
                        .findFirst().orElseThrow(() -> InspectException
                                .conflict("No enabled plan item "
                                        + "matches the chosen event"));
                cmmnRuntimeService.triggerPlanItemInstance(
                        target.getId());
                return;
            }
            int candidates = userEvents.size() + genericEvents.size()
                    + enabled.size();
            if (candidates == 0) {
                throw InspectException.conflict(
                        "No enabled plan item to trigger");
            }
            if (candidates > 1) {
                throw InspectException.conflict(
                        "Several events are waiting; choose the "
                        + "waiting event to trigger");
            }
            if (!userEvents.isEmpty()) {
                cmmnRuntimeService.completeUserEventListenerInstance(
                        userEvents.get(0));
            } else if (!genericEvents.isEmpty()) {
                cmmnRuntimeService
                        .completeGenericEventListenerInstance(
                                genericEvents.get(0));
            } else {
                cmmnRuntimeService.triggerPlanItemInstance(
                        enabled.get(0).getId());
            }
            return;
        }
        runtimeService.trigger(requireExecution(id, executionId), vars);
    }

    /**
     * Execution waiting for exactly this signal/message (adv-4):
     * an explicit executionId must hold a matching subscription;
     * without one, only an unambiguous single subscription is used.
     */
    private String requireEventExecution(String processInstanceId,
            String executionId, String kind, String name) {
        List<EventSubscription> matches = runtimeService
                .createEventSubscriptionQuery()
                .processInstanceId(processInstanceId).list().stream()
                .filter(sub -> kind.equals(sub.getEventType())
                        && name.equals(sub.getEventName())
                        && (executionId == null || executionId.isBlank()
                                || executionId.equals(
                                        sub.getExecutionId())))
                .toList();
        if (matches.isEmpty()) {
            throw InspectException.conflict(
                    "Nothing is waiting for this " + kind
                    + " on this instance");
        }
        Set<String> executions = new LinkedHashSet<>();
        matches.forEach(m -> executions.add(m.getExecutionId()));
        if ((executionId == null || executionId.isBlank())
                && executions.size() > 1) {
            throw InspectException.conflict(
                    "Several branches wait for this " + kind
                    + "; choose the waiting event to trigger");
        }
        return matches.get(0).getExecutionId();
    }

    private String requireExecution(String processInstanceId,
                                    String executionId) {
        if (executionId != null && !executionId.isBlank()) {
            Execution execution = runtimeService.createExecutionQuery()
                    .executionId(executionId)
                    .processInstanceId(processInstanceId).singleResult();
            if (execution == null) {
                throw InspectException.notFound("Execution");
            }
            return executionId;
        }
        List<Execution> children = runtimeService
                .createExecutionQuery().processInstanceId(processInstanceId)
                .list().stream()
                .filter(e -> e.getParentId() != null).toList();
        if (children.isEmpty()) {
            throw InspectException.conflict(
                    "No waiting execution to trigger");
        }
        if (children.size() > 1) {
            // Parallel branches: never guess which one (adv-4).
            throw InspectException.conflict(
                    "Several branches are waiting; choose the "
                    + "waiting event to trigger");
        }
        return children.get(0).getId();
    }

    public Map<String, Object> step(HeaderAccessService.Identity identity,
            String type, String id, String action) {
        return step(identity, type, id, action, null);
    }

    public Map<String, Object> step(HeaderAccessService.Identity identity,
            String type, String id, String action, String jobId) {
        try {
            return stepInternal(identity, type, id, action, jobId);
        } catch (InspectException e) {
            auditFailure(identity.effectiveTenant(), "step." + action,
                    identity, type, id, e);
            throw e;
        }
    }

    private Map<String, Object> stepInternal(
            HeaderAccessService.Identity identity,
            String type, String id, String action, String jobId) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        if (action == null
                || !InspectConstants.STEP_ACTIONS.contains(action)) {
            throw InspectException.invalid("Unknown step action: " + action);
        }
        requireRunning(tenant, type, id);
        boolean isCase = InspectConstants.TYPE_CASE.equals(type);
        Set<String> completedBefore = completedActivities(type, id);
        Map<String, Object> fastForward = null;
        try {
            switch (action) {
                case InspectConstants.STEP_PAUSE -> {
                    if (isCase) {
                        throw InspectException.unsupported(
                                "A case cannot be paused; only a "
                                + "process can");
                    }
                    if (runtimeService.createProcessInstanceQuery()
                            .processInstanceId(id).singleResult()
                            .isSuspended()) {
                        throw InspectException.conflict(
                                "This instance is already paused");
                    }
                    runtimeService.suspendProcessInstanceById(id);
                }
                case InspectConstants.STEP_RESUME -> {
                    if (isCase) {
                        throw InspectException.unsupported(
                                "A case cannot be paused or resumed; "
                                + "only a process can");
                    }
                    if (!runtimeService.createProcessInstanceQuery()
                            .processInstanceId(id).singleResult()
                            .isSuspended()) {
                        throw InspectException.conflict(
                                "This instance is not paused");
                    }
                    runtimeService.activateProcessInstanceById(id);
                }
                case InspectConstants.STEP_JOB -> stepJob(type, id);
                case InspectConstants.STEP_FAST_FORWARD ->
                        fastForward = fastForward(identity, tenant,
                                type, id, completedBefore);
                case InspectConstants.STEP_RETRY_DEADLETTER ->
                        retryDeadLetter(type, id, jobId);
                default -> throw InspectException.invalid(action);
            }
        } catch (InspectException e) {
            throw e;
        } catch (RuntimeException e) {
            throw InspectException.conflict(
                    cleanEngineMessage(action, e));
        }
        audit.record(tenant, AuditDefaults.INSPECT, "step." + action,
                identity.userId(), InspectConstants.RES_INSTANCE, id,
                AuditDefaults.SUCCESS, "type=" + type
                        + (fastForward == null ? ""
                                : " executed="
                                        + fastForward.get("executed")
                                        + " stoppedReason="
                                        + fastForward.get(
                                                "stoppedReason")));
        recorder.append(tenant, type, id, "step." + action,
                map("action", action), identity.userId());
        // Resume must continue past an armed breakpoint on the
        // current activity; only execution-moving steps re-check.
        // Fast-forward already enforced breakpoints per job.
        if (InspectConstants.STEP_JOB.equals(action)) {
            enforceBreakpoints(identity, tenant, type, id,
                    completedBefore);
        }
        Map<String, Object> detail = detail(identity, type, id);
        if (fastForward != null) {
            detail.putAll(fastForward);
        }
        return detail;
    }

    /**
     * Fast-forward [own-decision]: execute executable async jobs
     * one by one until a breakpoint hits, the instance ends, no
     * executable job remains, or the 50-job ceiling is reached.
     * Timer jobs are never fired here (explicit trigger only, as
     * step-job). A process paused on entry is re-paused on exit
     * unless it completed, so fast-forward is a debugger verb, not
     * a silent resume. The async executor may run a job first;
     * executed counts only jobs this call executed.
     */
    private Map<String, Object> fastForward(
            HeaderAccessService.Identity identity, String tenant,
            String type, String id, Set<String> completedBefore) {
        boolean isCase = InspectConstants.TYPE_CASE.equals(type);
        boolean wasSuspended = !isCase && runtimeService
                .createProcessInstanceQuery().processInstanceId(id)
                .singleResult().isSuspended();
        // Do not activate a paused process up front: the async
        // executor would race this loop for every job. Suspended
        // jobs are moved to executable one at a time below and
        // executed immediately; the process is re-paused at the end.
        int executed = 0;
        int attempts = 0;
        String stoppedReason = "no-job";
        Set<String> completed = new LinkedHashSet<>(completedBefore);
        try {
            while (executed < InspectConstants.FAST_FORWARD_CAP
                    && attempts < InspectConstants.FAST_FORWARD_CAP * 2) {
                if (!instanceRunning(type, id)) {
                    stoppedReason = "completed";
                    break;
                }
                attempts++;
                String jobId = null;
                try {
                // Activate a paused process for this one job only;
                // re-pause after executing it (below) so the async
                // executor cannot race the whole chain.
                if (wasSuspended && instanceRunning(type, id)
                        && runtimeService
                                .createProcessInstanceQuery()
                                .processInstanceId(id)
                                .singleResult().isSuspended()) {
                    runtimeService.activateProcessInstanceById(id);
                }
                List<Job> executable = isCase
                        ? cmmnManagementService.createJobQuery()
                                .caseInstanceId(id).list()
                        : managementService.createJobQuery()
                                .processInstanceId(id).list();
                if (!executable.isEmpty()) {
                    jobId = executable.get(0).getId();
                } else {
                    List<Job> suspended = isCase
                            ? cmmnManagementService
                                    .createSuspendedJobQuery()
                                    .caseInstanceId(id).list()
                            : managementService
                                    .createSuspendedJobQuery()
                                    .processInstanceId(id).list();
                    if (suspended.isEmpty()) {
                        stoppedReason = instanceRunning(type, id)
                                ? "no-job" : "completed";
                        break;
                    }
                    jobId = suspended.get(0).getId();
                    if (isCase) {
                        cmmnManagementService
                                .moveSuspendedJobToExecutableJob(jobId);
                    } else {
                        managementService
                                .moveSuspendedJobToExecutableJob(jobId);
                    }
                }
                    // Engine refuses to execute a job of a suspended
                    // process: activate around this one job, then
                    // re-pause before the next, so the async
                    // executor cannot race the whole chain.
                    if (wasSuspended && instanceRunning(type, id)
                            && runtimeService
                                    .createProcessInstanceQuery()
                                    .processInstanceId(id)
                                    .singleResult().isSuspended()) {
                        runtimeService.activateProcessInstanceById(id);
                    }
                    if (isCase) {
                        cmmnManagementService.executeJob(jobId);
                    } else {
                        managementService.executeJob(jobId);
                    }
                    executed++;
                    if (wasSuspended && instanceRunning(type, id)) {
                        suspendWithRetry(id);
                    }
                } catch (RuntimeException e) {
                    // Executor took the job first, it failed into
                    // retry/dead-letter, or re-pausing raced its
                    // execution: re-read real state instead of
                    // claiming execution or failing the whole verb.
                    String message = String.valueOf(e.getMessage())
                            .toLowerCase();
                    if (jobId != null && jobStillExists(type, jobId)
                            && !message.contains("suspended")
                            && !message.contains("optimistic")
                            && !message.contains("concurrently")) {
                        throw e;
                    }
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                    continue;
                }
                if (!instanceRunning(type, id)) {
                    stoppedReason = "completed";
                    break;
                }
                if (breakpointHit(tenant, type, id, completed)) {
                    stoppedReason = "breakpoint";
                    break;
                }
                completed = completedActivities(type, id);
            }
            if (executed >= InspectConstants.FAST_FORWARD_CAP
                    && instanceRunning(type, id)
                    && !"breakpoint".equals(stoppedReason)) {
                stoppedReason = "cap";
            }
        } finally {
            if (instanceRunning(type, id)
                    && ("breakpoint".equals(stoppedReason)
                            || wasSuspended)
                    && !isCase) {
                suspendWithRetry(id);
            }
        }
        if ("breakpoint".equals(stoppedReason)) {
            audit.record(tenant, AuditDefaults.INSPECT,
                    "breakpoint.hit", identity.userId(),
                    InspectConstants.RES_INSTANCE, id,
                    AuditDefaults.SUCCESS,
                    "type=" + type + " via=fast-forward");
        }
        return map("executed", executed,
                "stoppedReason", stoppedReason,
                "cap", InspectConstants.FAST_FORWARD_CAP);
    }

    boolean instanceRunning(String type, String id) {
        return InspectConstants.TYPE_CASE.equals(type)
                ? cmmnRuntimeService.createCaseInstanceQuery()
                        .caseInstanceId(id).count() > 0
                : runtimeService.createProcessInstanceQuery()
                        .processInstanceId(id).count() > 0;
    }

    /** Activities with an end time in history (BPMN/CMMN). */
    Set<String> completedActivities(String type, String id) {
        Set<String> completed = new LinkedHashSet<>();
        try {
            if (InspectConstants.TYPE_CASE.equals(type)) {
                cmmnHistoryService
                        .createHistoricPlanItemInstanceQuery()
                        .planItemInstanceCaseInstanceId(id).list()
                        .forEach(item -> {
                            if (item.getEndedTime() != null) {
                                completed.add(item
                                        .getPlanItemDefinitionId());
                            }
                        });
            } else {
                historyService.createHistoricActivityInstanceQuery()
                        .processInstanceId(id).list()
                        .forEach(activity -> {
                            if (activity.getEndTime() != null) {
                                completed.add(activity
                                        .getActivityId());
                            }
                        });
            }
        } catch (RuntimeException ignored) {
            // History unavailable: after-breakpoints simply do not
            // hit on this verb; detail reflects the real state.
        }
        return completed;
    }

    Set<String> currentActivities(String type, String id) {
        Set<String> current = new LinkedHashSet<>();
        if (InspectConstants.TYPE_CASE.equals(type)) {
            cmmnRuntimeService.createPlanItemInstanceQuery()
                    .caseInstanceId(id).list().forEach(item -> {
                        if (item.getEndedTime() == null) {
                            current.add(item
                                    .getPlanItemDefinitionId());
                        }
                    });
        } else if (instanceRunning(type, id)) {
            runtimeService.createExecutionQuery()
                    .processInstanceId(id).list()
                    .forEach(e -> {
                        current.addAll(runtimeService
                                .getActiveActivityIds(e.getId()));
                        if (e.getActivityId() != null) {
                            current.add(e.getActivityId());
                        }
                    });
            jobs(id, false).forEach(job -> {
                if (job.get("elementId") != null) {
                    current.add(String.valueOf(job.get("elementId")));
                }
            });
        }
        return current;
    }

    /**
     * Breakpoint hit test [own-decision]: a before breakpoint hits
     * when its activity is current; an after breakpoint hits when
     * its activity newly completed since completedBefore (so resume
     * does not re-hit an old completion, and a loop hits again on
     * the next completion).
     */
    boolean breakpointHit(String tenant, String type, String id,
                          Set<String> completedBefore) {
        var armed = breakpoints
                .findByTenantIdAndScopeTypeAndScopeId(tenant, type, id);
        if (armed.isEmpty()) {
            return false;
        }
        Set<String> current = currentActivities(type, id);
        Set<String> newlyCompleted = completedActivities(type, id);
        newlyCompleted.removeAll(completedBefore == null
                ? Set.of() : completedBefore);
        return armed.stream().anyMatch(b ->
                InspectConstants.POSITION_AFTER.equals(b.getPosition())
                        ? newlyCompleted.contains(b.getActivityId())
                        : current.contains(b.getActivityId()));
    }

    /** Execute exactly one async/timer job, re-pausing a process. */
    private void stepJob(String type, String id) {
        boolean isCase = InspectConstants.TYPE_CASE.equals(type);
        boolean wasSuspended = !isCase && runtimeService
                .createProcessInstanceQuery().processInstanceId(id)
                .singleResult().isSuspended();
        if (wasSuspended) {
            runtimeService.activateProcessInstanceById(id);
        }
        try {
            List<Job> executable = isCase
                    ? cmmnManagementService.createJobQuery()
                            .caseInstanceId(id).list()
                    : managementService.createJobQuery()
                            .processInstanceId(id).list();
            if (!executable.isEmpty()) {
                Job job = executable.get(0);
                if (isCase) {
                    cmmnManagementService.executeJob(job.getId());
                } else {
                    managementService.executeJob(job.getId());
                }
                return;
            }
            // Never fire a timer from step-job (wave1b
            // adversarial-2): a 4h timer fired instantly with no
            // confirmation. Timers go through the explicit trigger
            // action, which the UI confirms by name.
            boolean hasTimer = !(isCase
                    ? cmmnManagementService.createTimerJobQuery()
                            .caseInstanceId(id).list()
                    : managementService.createTimerJobQuery()
                            .processInstanceId(id).list()).isEmpty();
            if (hasTimer) {
                throw InspectException.conflict(
                        "Only a timer is waiting on this instance; "
                        + "trigger it explicitly from Waiting events");
            }
            boolean hasDeadLetter = !(isCase
                    ? cmmnManagementService.createDeadLetterJobQuery()
                            .caseInstanceId(id).list()
                    : managementService.createDeadLetterJobQuery()
                            .processInstanceId(id).list()).isEmpty();
            if (hasDeadLetter) {
                throw InspectException.conflict(
                        "A job on this instance has failed "
                        + "permanently; fix the cause and retry it "
                        + "from Waiting events");
            }
            throw InspectException.conflict(
                    "No executable job on this instance");
        } finally {
            if (wasSuspended && runtimeService
                    .createProcessInstanceQuery().processInstanceId(id)
                    .count() > 0) {
                runtimeService.suspendProcessInstanceById(id);
            }
        }
    }

    /**
     * Move a dead-letter job back to executable with fresh retries
     * (Hub Jobs "Move" [docs]; wave1b runtime-5). The async executor
     * then runs it; moving only (not executing inline) keeps the
     * response honest if the job fails again.
     */
    private void retryDeadLetter(String type, String id, String jobId) {
        boolean isCase = InspectConstants.TYPE_CASE.equals(type);
        List<Job> dead = isCase
                ? cmmnManagementService.createDeadLetterJobQuery()
                        .caseInstanceId(id).list()
                : managementService.createDeadLetterJobQuery()
                        .processInstanceId(id).list();
        List<Job> matching = dead.stream()
                .filter(job -> jobId == null || jobId.equals(job.getId()))
                .toList();
        if (matching.isEmpty()) {
            throw InspectException.conflict(
                    "No failed job to retry on this instance");
        }
        if (jobId == null && matching.size() > 1) {
            throw InspectException.conflict(
                    "Several failed jobs are waiting; choose the "
                    + "job to retry");
        }
        Job job = matching.get(0);
        if (isCase) {
            cmmnManagementService.moveDeadLetterJobToExecutableJob(
                    job.getId(), InspectConstants.DEADLETTER_RETRIES);
        } else {
            managementService.moveDeadLetterJobToExecutableJob(
                    job.getId(), InspectConstants.DEADLETTER_RETRIES);
        }
    }

    // --- breakpoints ------------------------------------------------

    /**
     * A breakpoint armed on a pending activity must break when
     * execution arrives there (runtime-2): after any action that can
     * move execution, if a current activity has a breakpoint and the
     * process is still running, suspend it and audit the hit. The
     * OSS engine has no synchronous breakpoint hook, so this covers
     * wait-state/async arrivals reached via trigger/step/timer.
     */
    /**
     * Suspend, retrying briefly on optimistic-lock races with the
     * async executor: a breakpoint hit that fails to pause because
     * a job was mid-flight must not silently become no pause.
     */
    void suspendWithRetry(String id) {
        for (int attempt = 0; attempt < 10; attempt++) {
            ProcessInstance instance = runtimeService
                    .createProcessInstanceQuery()
                    .processInstanceId(id).singleResult();
            if (instance == null || instance.isSuspended()) {
                return;
            }
            try {
                runtimeService.suspendProcessInstanceById(id);
                return;
            } catch (RuntimeException e) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    void enforceBreakpoints(
            HeaderAccessService.Identity identity, String tenant,
            String type, String id, Set<String> completedBefore) {
        if (!InspectConstants.TYPE_PROCESS.equals(type)) {
            return;
        }
        try {
            ProcessInstance instance = runtimeService
                    .createProcessInstanceQuery().processInstanceId(id)
                    .singleResult();
            if (instance == null || instance.isSuspended()) {
                return;
            }
            if (!breakpointHit(tenant, type, id, completedBefore)) {
                return;
            }
            suspendWithRetry(id);
            audit.record(tenant, AuditDefaults.INSPECT,
                    "breakpoint.hit", identity.userId(),
                    InspectConstants.RES_INSTANCE, id,
                    AuditDefaults.SUCCESS,
                    "type=" + type + " activity="
                            + String.join(",",
                                    currentActivities(type, id)));
        } catch (RuntimeException ignored) {
            // Instance finished concurrently; detail reflects truth.
        }
    }

    @Transactional
    public Map<String, Object> addBreakpoint(
            HeaderAccessService.Identity identity, String type, String id,
            String activityId) {
        return addBreakpoint(identity, type, id, activityId,
                InspectConstants.POSITION_BEFORE);
    }

    /**
     * Add a before|after breakpoint [docs concept, own-decision
     * semantics]. Before on a current process activity pauses now
     * (legacy). After never pauses now: it pauses when the activity
     * newly completes on a later execution-moving verb. Neither
     * stops synchronous execution; the response says so.
     */
    @Transactional
    public Map<String, Object> addBreakpoint(
            HeaderAccessService.Identity identity, String type, String id,
            String activityId, String position) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        if (activityId == null || activityId.isBlank()) {
            throw InspectException.invalid("activityId is required");
        }
        String effectivePosition = position == null
                || position.isBlank()
                ? InspectConstants.POSITION_BEFORE : position;
        if (!InspectConstants.BREAKPOINT_POSITIONS
                .contains(effectivePosition)) {
            throw InspectException.invalid(
                    "Unknown breakpoint position: " + position);
        }
        requireRunning(tenant, type, id);
        Map<String, Object> before = detail(identity, type, id);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> elements =
                (List<Map<String, Object>>) before.get("diagram");
        var element = elements.stream()
                .filter(e -> activityId.equals(e.get("id")))
                .findFirst().orElseThrow(() -> InspectException.invalid(
                        "Activity is not part of this instance diagram"));
        if ("completed".equals(element.get("state"))) {
            throw InspectException.conflict(
                    "This step has already finished; a breakpoint "
                    + "there would never be reached");
        }
        boolean exists = breakpoints
                .findByTenantIdAndScopeTypeAndScopeIdAndActivityIdAndPosition(
                        tenant, type, id, activityId, effectivePosition)
                .isPresent();
        if (!exists) {
            breakpoints.save(new InspectBreakpointEntity(
                    UUID.randomUUID().toString(), tenant, type,
                    id, activityId, effectivePosition,
                    identity.userId(), Instant.now()));
        }
        // Pause at the activity when it is already current and the
        // engine can pause (process only); otherwise the definition
        // arms a hit report when execution reaches it.
        Map<String, Object> detail = detail(identity, type, id);
        @SuppressWarnings("unchecked")
        List<String> current = (List<String>) detail
                .get("currentActivities");
        boolean suspendedNow = false;
        if (InspectConstants.POSITION_BEFORE.equals(effectivePosition)
                && InspectConstants.TYPE_PROCESS.equals(type)
                && current.contains(activityId)
                && Boolean.TRUE.equals(detail.get("canPause"))) {
            runtimeService.suspendProcessInstanceById(id);
            suspendedNow = true;
            detail = detail(identity, type, id);
        }
        if (suspendedNow && exists) {
            // Duplicate add that re-suspends is a real side effect:
            // audit it as a hit, never silently (adv-7).
            audit.record(tenant, AuditDefaults.INSPECT,
                    "breakpoint.hit", identity.userId(),
                    InspectConstants.RES_INSTANCE, id,
                    AuditDefaults.SUCCESS,
                    "type=" + type + " activity=" + activityId);
            detail = detail(identity, type, id);
        }
        if (!exists) {
            audit.record(tenant, AuditDefaults.INSPECT,
                    "breakpoint.add", identity.userId(),
                    InspectConstants.RES_INSTANCE, id,
                    AuditDefaults.SUCCESS,
                    "type=" + type + " activity=" + activityId
                            + " position=" + effectivePosition);
            detail = detail(identity, type, id);
        }
        detail.put("breakpointNote",
                InspectConstants.BREAKPOINT_LIMITATION);
        return detail;
    }

    @Transactional
    public Map<String, Object> removeBreakpoint(
            HeaderAccessService.Identity identity, String type, String id,
            String activityId) {
        return removeBreakpoint(identity, type, id, activityId, null);
    }

    /** Remove one position, or both when position is omitted. */
    @Transactional
    public Map<String, Object> removeBreakpoint(
            HeaderAccessService.Identity identity, String type, String id,
            String activityId, String position) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        if (position != null && !position.isBlank()
                && !InspectConstants.BREAKPOINT_POSITIONS
                        .contains(position)) {
            throw InspectException.invalid(
                    "Unknown breakpoint position: " + position);
        }
        // Instance must exist for this tenant before any delete, so a
        // stale breakpoint is never removed behind a 404 (adv-7).
        detail(identity, type, id);
        boolean exists = position == null || position.isBlank()
                ? breakpoints
                        .findByTenantIdAndScopeTypeAndScopeIdAndActivityId(
                                tenant, type, id, activityId)
                        .isPresent()
                : breakpoints
                        .findByTenantIdAndScopeTypeAndScopeIdAndActivityIdAndPosition(
                                tenant, type, id, activityId, position)
                        .isPresent();
        if (!exists) {
            throw InspectException.notFound("Breakpoint");
        }
        if (position == null || position.isBlank()) {
            breakpoints
                    .deleteByTenantIdAndScopeTypeAndScopeIdAndActivityId(
                            tenant, type, id, activityId);
        } else {
            breakpoints
                    .deleteByTenantIdAndScopeTypeAndScopeIdAndActivityIdAndPosition(
                            tenant, type, id, activityId, position);
        }
        audit.record(tenant, AuditDefaults.INSPECT, "breakpoint.remove",
                identity.userId(), InspectConstants.RES_INSTANCE, id,
                AuditDefaults.SUCCESS,
                "type=" + type + " activity=" + activityId
                        + (position == null ? ""
                                : " position=" + position));
        return detail(identity, type, id);
    }

    private List<Map<String, Object>> breakpointViews(String tenant,
            String type, String id, List<String> current) {
        List<Map<String, Object>> views = new ArrayList<>();
        Set<String> completed = null;
        for (InspectBreakpointEntity breakpoint : breakpoints
                .findByTenantIdAndScopeTypeAndScopeId(tenant, type, id)) {
            boolean after = InspectConstants.POSITION_AFTER
                    .equals(breakpoint.getPosition());
            if (after && completed == null) {
                completed = completedActivities(type, id);
            }
            views.add(map("activityId", breakpoint.getActivityId(),
                    "position", breakpoint.getPosition(),
                    "hit", after
                            ? completed.contains(
                                    breakpoint.getActivityId())
                            : current.contains(
                                    breakpoint.getActivityId()),
                    "createdBy", breakpoint.getCreatedBy(),
                    "createdAt", String.valueOf(breakpoint.getCreatedAt())));
        }
        return views;
    }

    /**
     * Real event subscriptions of the instance [docs]: BPMN
     * signal/message subscriptions and timer jobs, CMMN event
     * listeners. A finished instance returns an empty list, never
     * ghost subscriptions. Tenant mismatch is 404 via detail.
     */
    public Map<String, Object> eventSubscriptions(
            HeaderAccessService.Identity identity, String type,
            String id) {
        requireType(type);
        Map<String, Object> detail = detail(identity, type, id);
        List<Map<String, Object>> items = new ArrayList<>();
        if (instanceRunning(type, id)) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> waiting =
                    (List<Map<String, Object>>) detail
                            .get("waitingEvents");
            for (Map<String, Object> row : waiting) {
                items.add(map("kind", row.get("kind"),
                        "name", row.get("name"),
                        "elementId", row.get("elementId"),
                        "executionId", row.get("executionId"),
                        "jobId", row.get("jobId"),
                        "createdAt", row.get("created") != null
                                ? row.get("created")
                                : row.get("dueDate"),
                        "state", row.get("state")));
            }
        }
        return map("items", items, "total", items.size());
    }

    /**
     * Delete a test-run instance (cleanup), audited. Removes the
     * runtime instance and its history, so it disappears from the
     * list and detail; a finished test run can be cleaned up too.
     * Non-test instances are never deleted here.
     */
    public Map<String, Object> deleteTestInstance(
            HeaderAccessService.Identity identity, String type, String id) {
        try {
            return deleteTestInstanceInternal(identity, type, id);
        } catch (InspectException e) {
            auditFailure(identity.effectiveTenant(), "test.delete",
                    identity, type, id, e);
            throw e;
        }
    }

    private Map<String, Object> deleteTestInstanceInternal(
            HeaderAccessService.Identity identity, String type, String id) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        boolean isCase = InspectConstants.TYPE_CASE.equals(type);
        boolean running = isCase
                ? cmmnRuntimeService.createCaseInstanceQuery()
                        .caseInstanceId(id).singleResult() != null
                : runtimeService.createProcessInstanceQuery()
                        .processInstanceId(id).singleResult() != null;
        // Existence + tenant (404 across tenants) via detail rules.
        detail(identity, type, id);
        if (!isTestRun(isCase, id, running)) {
            throw InspectException.conflict(
                    "Only Inspect test-run instances can be deleted here");
        }
        if (isCase) {
            if (running) {
                cmmnRuntimeService.terminateCaseInstance(id);
            }
            cmmnHistoryService.deleteHistoricCaseInstance(id);
        } else {
            if (running) {
                runtimeService.deleteProcessInstance(id,
                        "inspect-test-cleanup");
            }
            historyService.deleteHistoricProcessInstance(id);
        }
        breakpoints.findByTenantIdAndScopeTypeAndScopeId(tenant, type, id)
                .forEach(breakpoints::delete);
        audit.record(tenant, AuditDefaults.INSPECT, "test.delete",
                identity.userId(), InspectConstants.RES_INSTANCE, id,
                AuditDefaults.SUCCESS, "type=" + type);
        return map("id", id, "type", type, "deleted", true);
    }

    private boolean isTestRun(boolean isCase, String id,
                              boolean running) {
        try {
            Object marker = null;
            if (running) {
                marker = isCase
                        ? cmmnRuntimeService.getVariable(id,
                                InspectConstants.TEST_MARKER_VARIABLE)
                        : runtimeService.getVariable(id,
                                InspectConstants.TEST_MARKER_VARIABLE);
            }
            if (!Boolean.TRUE.equals(marker)) {
                Map<String, Object> historic = isCase
                        ? historicCaseVariables(id)
                        : historicVariables(id);
                marker = historic.get(
                        InspectConstants.TEST_MARKER_VARIABLE);
            }
            return Boolean.TRUE.equals(marker);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    // --- waiting events / exceptions / details ---------------------
    // Real engine data only: timer jobs, BPMN event subscriptions
    // (signal/message), CMMN signal/user/generic event listeners.
    // Each row carries what its own trigger button needs (jobId /
    // event name + executionId / listener id).

    private List<Map<String, Object>> waitingEvents(String id,
                                                    boolean isCase) {
        List<Map<String, Object>> rows = new ArrayList<>();
        List<Job> timers = isCase
                ? cmmnManagementService.createTimerJobQuery()
                        .caseInstanceId(id).list()
                : managementService.createTimerJobQuery()
                        .processInstanceId(id).list();
        for (Job timer : timers) {
            rows.add(map("kind", InspectConstants.TRIGGER_TIMER,
                    "name", timer.getElementName(),
                    "elementId", timer.getElementId(),
                    "jobId", timer.getId(),
                    "dueDate", iso(timer.getDuedate()),
                    "retries", timer.getRetries(),
                    "exception", cleanJobException(
                            timer.getExceptionMessage())));
        }
        if (!isCase) {
            for (EventSubscription sub : runtimeService
                    .createEventSubscriptionQuery()
                    .processInstanceId(id).list()) {
                if (!InspectConstants.TRIGGER_SIGNAL
                        .equals(sub.getEventType())
                        && !InspectConstants.TRIGGER_MESSAGE
                                .equals(sub.getEventType())) {
                    continue;
                }
                rows.add(map("kind", sub.getEventType(),
                        "name", sub.getEventName(),
                        "elementId", sub.getActivityId(),
                        "executionId", sub.getExecutionId(),
                        "created", iso(sub.getCreated())));
            }
            return rows;
        }
        cmmnRuntimeService.createSignalEventListenerInstanceQuery()
                .caseInstanceId(id).list().forEach(listener ->
                        rows.add(map("kind",
                                InspectConstants.TRIGGER_SIGNAL,
                                "name", listener.getName(),
                                "elementId",
                                listener.getPlanItemDefinitionId(),
                                "executionId", listener.getId(),
                                "state", listener.getState())));
        cmmnRuntimeService.createUserEventListenerInstanceQuery()
                .caseInstanceId(id).list().forEach(listener ->
                        rows.add(map("kind", "user-event",
                                "name", listener.getName(),
                                "elementId",
                                listener.getPlanItemDefinitionId(),
                                "executionId", listener.getId(),
                                "state", listener.getState())));
        cmmnRuntimeService.createGenericEventListenerInstanceQuery()
                .caseInstanceId(id).list().forEach(listener ->
                        rows.add(map("kind", "generic-event",
                                "name", listener.getName(),
                                "elementId",
                                listener.getPlanItemDefinitionId(),
                                "executionId", listener.getId(),
                                "state", listener.getState())));
        return rows;
    }

    /** Dead-letter jobs with their real stacktrace (UI collapses). */
    private List<Map<String, Object>> exceptions(String id,
                                                 boolean isCase) {
        List<Job> dead = isCase
                ? cmmnManagementService.createDeadLetterJobQuery()
                        .caseInstanceId(id).list()
                : managementService.createDeadLetterJobQuery()
                        .processInstanceId(id).list();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Job job : dead) {
            String stack = null;
            try {
                stack = isCase
                        ? cmmnManagementService
                                .getDeadLetterJobExceptionStacktrace(
                                        job.getId())
                        : managementService
                                .getDeadLetterJobExceptionStacktrace(
                                        job.getId());
            } catch (RuntimeException ignored) {
                // Message alone still surfaces; never fail detail.
            }
            rows.add(map("jobId", job.getId(),
                    "elementId", job.getElementId(),
                    "elementName", job.getElementName(),
                    "exception", cleanJobException(
                            job.getExceptionMessage()),
                    "stacktrace", stack == null ? null
                            : stack.length() > 8000
                                    ? stack.substring(0, 8000) : stack,
                    "retries", job.getRetries(),
                    "dueDate", iso(job.getDuedate())));
        }
        return rows;
    }

    private Map<String, Object> processDetails(String id,
            ProcessInstance instance, HistoricProcessInstance historic,
            String definitionId, Object status) {
        var definition = definitionId == null ? null
                : repositoryService.createProcessDefinitionQuery()
                        .processDefinitionId(definitionId).singleResult();
        List<IdentityLink> links = instance == null ? List.of()
                : runtimeService.getIdentityLinksForProcessInstance(id);
        return map("instanceId", id,
                "definitionName", definition == null ? null
                        : first(definition.getName(),
                                definition.getKey()),
                "definitionKey", definition == null ? null
                        : definition.getKey(),
                "definitionVersion", definition == null ? null
                        : definition.getVersion(),
                "startUserId", historic == null ? null
                        : historic.getStartUserId(),
                "identityLinks", identityLinkViews(links),
                "status", status,
                "businessKey", instance != null
                        ? instance.getBusinessKey()
                        : historic == null ? null
                                : historic.getBusinessKey(),
                "startTime", iso(instance != null
                        ? instance.getStartTime()
                        : historic == null ? null
                                : historic.getStartTime()),
                "endTime", iso(historic == null ? null
                        : historic.getEndTime()));
    }

    private Map<String, Object> caseDetails(String id,
            CaseInstance instance, HistoricCaseInstance historic,
            String definitionId, Object status) {
        var definition = definitionId == null ? null
                : cmmnRepositoryService.createCaseDefinitionQuery()
                        .caseDefinitionId(definitionId).singleResult();
        List<IdentityLink> links = instance == null ? List.of()
                : cmmnRuntimeService.getIdentityLinksForCaseInstance(id);
        return map("instanceId", id,
                "definitionName", definition == null ? null
                        : first(definition.getName(),
                                definition.getKey()),
                "definitionKey", definition == null ? null
                        : definition.getKey(),
                "definitionVersion", definition == null ? null
                        : definition.getVersion(),
                "startUserId", historic == null ? null
                        : historic.getStartUserId(),
                "identityLinks", identityLinkViews(links),
                "status", status,
                "businessKey", instance != null
                        ? instance.getBusinessKey()
                        : historic == null ? null
                                : historic.getBusinessKey(),
                "startTime", iso(instance != null
                        ? instance.getStartTime()
                        : historic == null ? null
                                : historic.getStartTime()),
                "endTime", iso(historic == null ? null
                        : historic.getEndTime()));
    }

    private List<Map<String, Object>> identityLinkViews(
            List<IdentityLink> links) {
        return links.stream().map(link -> map(
                "type", link.getType(), "userId", link.getUserId(),
                "groupId", link.getGroupId())).toList();
    }

    // --- delete variable / evaluate expression ---------------------

    public Map<String, Object> deleteVariable(
            HeaderAccessService.Identity identity, String type, String id,
            String name) {
        return deleteVariable(identity, type, id, name,
                InspectConstants.SCOPE_INSTANCE, null);
    }

    public Map<String, Object> deleteVariable(
            HeaderAccessService.Identity identity, String type, String id,
            String name, String scope, String executionId) {
        try {
            return deleteVariableInternal(identity, type, id, name,
                    scope, executionId);
        } catch (InspectException e) {
            auditFailure(identity.effectiveTenant(), "variable.delete",
                    identity, type, id, e);
            throw e;
        }
    }

    private Map<String, Object> deleteVariableInternal(
            HeaderAccessService.Identity identity, String type, String id,
            String name, String scope, String executionId) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        requireVariableName(name);
        String effectiveScope = requireScope(scope);
        requireRunning(tenant, type, id);
        boolean isCase = InspectConstants.TYPE_CASE.equals(type);
        boolean local = InspectConstants.SCOPE_LOCAL
                .equals(effectiveScope);
        if (local) {
            requireLocalExecution(type, id, executionId);
        }
        Object before = local
                ? runtimeService.getVariableLocal(executionId, name)
                : isCase
                ? cmmnRuntimeService.getVariable(id, name)
                : runtimeService.getVariable(id, name);
        boolean exists = local
                ? runtimeService.hasVariableLocal(executionId, name)
                : isCase
                ? cmmnRuntimeService.hasVariable(id, name)
                : runtimeService.hasVariable(id, name);
        if (!exists) {
            throw InspectException.notFound("Variable " + name);
        }
        try {
            if (local) {
                runtimeService.removeVariableLocal(executionId, name);
            } else if (isCase) {
                cmmnRuntimeService.removeVariable(id, name);
            } else {
                runtimeService.removeVariable(id, name);
            }
        } catch (RuntimeException e) {
            throw InspectException.conflict(cleanEngineMessage(
                    "variable", e));
        }
        audit.record(AuditTrail.AuditEvent.user(tenant,
                AuditDefaults.INSPECT, "variable.delete",
                identity.userId(), InspectConstants.RES_INSTANCE, id,
                AuditDefaults.SUCCESS, "type=" + type + " variable="
                        + name + " scope=" + effectiveScope
                        + " before=" + auditValue(name, before))
                .withScope(InspectConstants.TYPE_CASE.equals(type)
                                ? AuditDefaults.SCOPE_CMMN
                                : AuditDefaults.SCOPE_BPMN,
                        id, null, "variable", "delete"));
        recorder.append(tenant, type, id, "variable.delete",
                map("name", name, "scope", effectiveScope),
                identity.userId());
        return detail(identity, type, id);
    }

    /**
     * Evaluate an EL expression in the instance variable scope via
     * the engine ExpressionManager [docs concept]. Safety subset:
     * variable references, literals, operators and map/list property
     * access only — method/function/bean calls, assignment and
     * class access are rejected, values exposed to EL are JSON-safe
     * copies, and the container is read-only, so evaluation cannot
     * mutate the instance or reach Spring beans. Errors return a
     * clean 400; every evaluation is audited.
     */
    public Map<String, Object> evaluateExpression(
            HeaderAccessService.Identity identity, String type, String id,
            String expression) {
        return evaluateExpression(identity, type, id, expression,
                Map.of());
    }

    /**
     * Evaluate with caller payload overrides merged over instance
     * variables, without persisting them (form debugger dry-run
     * [own-decision]). Sensitive/system names stay out of scope
     * even when supplied as overrides.
     */
    Map<String, Object> evaluateExpression(
            HeaderAccessService.Identity identity, String type, String id,
            String expression, Map<String, Object> overrides) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        if (expression == null || expression.isBlank()
                || expression.length() > 500) {
            throw InspectException.invalid(
                    "Expression is required (max 500 chars)");
        }
        String text = expression.trim();
        String inner = text.startsWith("${") && text.endsWith("}")
                || text.startsWith("#{") && text.endsWith("}")
                ? text.substring(2, text.length() - 1).trim() : text;
        requireRunning(tenant, type, id);
        Map<String, Object> variables = new LinkedHashMap<>(
                InspectConstants.TYPE_CASE.equals(type)
                ? cmmnRuntimeService.getVariables(id)
                : runtimeService.getVariables(id));
        if (overrides != null) {
            variables.putAll(overrides);
        }
        // Sensitive variables are out of scope entirely: evaluate
        // must not be the unmasking bypass around detail masking.
        Map<String, Object> safe = new LinkedHashMap<>();
        variables.forEach((key, value) -> {
            if (!key.startsWith(
                    InspectConstants.SYSTEM_VARIABLE_PREFIX)
                    && !isSensitive(key)) {
                // Full values in scope (wave1b runtime-1): display
                // truncation must never change the evaluated result;
                // only the returned value is cut, with its flag.
                // Nested sensitive map keys stay masked in scope.
                safe.put(key, deepJsonSafe(value, false));
            }
        });
        if (!isSafeExpression(inner, safe.keySet())) {
            // Blocked attempts are audited too (adv-5).
            audit.record(tenant, AuditDefaults.INSPECT,
                    "expression.evaluate", identity.userId(),
                    InspectConstants.RES_INSTANCE, id,
                    AuditDefaults.FAILURE, "type=" + type
                            + " expression=" + truncate(inner)
                            + " blocked=true");
            throw InspectException.invalid(
                    "Only variable expressions are allowed here "
                    + "(no method/bean calls or assignment)");
        }
        VariableContainer scope = new VariableContainer() {
            @Override public boolean hasVariable(String name) {
                return safe.containsKey(name);
            }
            @Override public Object getVariable(String name) {
                return safe.get(name);
            }
            @Override public void setVariable(String name,
                                              Object value) {
                throw new UnsupportedOperationException(
                        "read-only inspect scope");
            }
            @Override public void setTransientVariable(String name,
                                                       Object value) {
                throw new UnsupportedOperationException(
                        "read-only inspect scope");
            }
            @Override public String getTenantId() {
                return tenant;
            }
            @Override public Set<String> getVariableNames() {
                return safe.keySet();
            }
        };
        try {
            Object value = engineConfiguration.getExpressionManager()
                    .createExpression("${" + inner + "}")
                    .getValue(scope);
            if (value instanceof Class<?> || value instanceof byte[]
                    || value != null && value.getClass().isArray()) {
                throw InspectException.invalid(
                        "Only variable expressions are allowed here "
                        + "(no method/bean calls or assignment)");
            }
            audit.record(tenant, AuditDefaults.INSPECT,
                    "expression.evaluate", identity.userId(),
                    InspectConstants.RES_INSTANCE, id,
                    AuditDefaults.SUCCESS, "type=" + type
                            + " expression=" + truncate(inner));
            Object safeValue = deepJsonSafe(value);
            return map("expression", inner,
                    "value", safeValue,
                    "truncated", isTruncated(value),
                    "originalLength", originalLength(value),
                    "type", value == null ? "null"
                            : value.getClass().getSimpleName());
        } catch (InspectException e) {
            throw e;
        } catch (RuntimeException e) {
            audit.record(tenant, AuditDefaults.INSPECT,
                    "expression.evaluate", identity.userId(),
                    InspectConstants.RES_INSTANCE, id,
                    AuditDefaults.FAILURE, "type=" + type
                            + " expression=" + truncate(inner));
            // Never leak engine internals (class names, hashes).
            throw InspectException.invalid(
                    "Expression could not be evaluated; check the "
                    + "variable names and syntax");
        }
    }

    private static final Set<String> EL_KEYWORDS = Set.of(
            "true", "false", "null", "empty", "and", "or", "not",
            "div", "mod", "eq", "ne", "lt", "gt", "le", "ge",
            "instanceof");

    /**
     * Read-only variable expression check (adv-5): no calls,
     * assignment, class access in any spelling (including bracket
     * string concatenation like ['cla'+'ss']), and every root
     * identifier must be an existing non-system variable, so EL can
     * never fall back to a bean resolver.
     */
    static boolean isSafeExpression(String inner,
                                    Set<String> variableNames) {
        if (inner == null || inner.isBlank()) {
            return false;
        }
        // Checks run on the expression with string literals blanked,
        // so a literal like 'a(b' or 'x=y' is not mistaken for a
        // call/assignment (wave1b adversarial-6).
        String stripped = stripLiterals(inner);
        if (stripped.contains("(") || stripped.contains(";")
                || stripped.matches("(?s).*(?<![=!<>])=(?!=).*")
                || DANGEROUS_PROPERTY.matcher(stripped).find()
                || stripped.contains("._")) {
            return false;
        }
        // Bracket access only with a plain literal index/key, never
        // a dangerous or system key, never concatenated.
        java.util.regex.Matcher brackets = java.util.regex.Pattern
                .compile("\\[([^\\]]*)\\]").matcher(inner);
        while (brackets.find()) {
            String index = brackets.group(1).trim();
            if (index.matches("\\d+")) {
                continue;
            }
            if (index.matches("'[^']*'")
                    || index.matches("\"[^\"]*\"")) {
                String key = index.substring(1, index.length() - 1);
                if (key.startsWith(InspectConstants
                                .SYSTEM_VARIABLE_PREFIX)
                        || isSensitive(key)
                        || DANGEROUS_KEYS.contains(
                                key.toLowerCase())) {
                    return false;
                }
                continue;
            }
            return false;
        }
        // Sensitive names are blocked in any position (root,
        // property after '.', e.g. payload.apiToken): the masked
        // detail value must not be readable via evaluate.
        java.util.regex.Matcher allIdentifiers = java.util.regex
                .Pattern.compile("(?<![\\w$])[A-Za-z_$][\\w$]*")
                .matcher(stripped);
        while (allIdentifiers.find()) {
            if (isSensitive(allIdentifiers.group())) {
                return false;
            }
        }
        // Root identifiers (not properties after '.') must be known
        // non-system variables or EL keywords: system variables
        // (_inspectTestRun) are never addressable here.
        java.util.regex.Matcher identifiers = java.util.regex.Pattern
                .compile("(?<![\\w.])[A-Za-z_$][\\w$]*")
                .matcher(stripped);
        while (identifiers.find()) {
            String ident = identifiers.group();
            if (ident.startsWith(
                    InspectConstants.SYSTEM_VARIABLE_PREFIX)) {
                return false;
            }
            if (!EL_KEYWORDS.contains(ident)
                    && !variableNames.contains(ident)) {
                return false;
            }
        }
        return true;
    }

    private static final Set<String> DANGEROUS_KEYS = Set.of(
            "class", "bytes", "classloader", "declaringclass",
            "protectiondomain");

    /** Blank out quoted literals, keeping the quote characters. */
    static String stripLiterals(String inner) {
        return inner
                .replaceAll("'(?:\\\\.|[^'\\\\])*'", "''")
                .replaceAll("\"(?:\\\\.|[^\"\\\\])*\"", "\"\"");
    }

    private static Object deepJsonSafe(Object value) {
        return deepJsonSafe(value, true);
    }

    private static Object deepJsonSafe(Object value, boolean truncate) {
        if (value instanceof Map<?, ?> mapValue) {
            Map<String, Object> copy = new LinkedHashMap<>();
            mapValue.forEach((k, v) -> copy.put(String.valueOf(k),
                    isSensitive(String.valueOf(k))
                            ? InspectConstants.MASKED_VALUE
                            : deepJsonSafe(v, truncate)));
            return copy;
        }
        if (value instanceof List<?> list) {
            return list.stream()
                    .map(v -> deepJsonSafe(v, truncate)).toList();
        }
        return jsonSafe(value, truncate);
    }

    // --- helpers ----------------------------------------------------

    void requireRunning(String tenant, String type, String id) {
        if (InspectConstants.TYPE_CASE.equals(type)) {
            CaseInstance instance = cmmnRuntimeService
                    .createCaseInstanceQuery().caseInstanceId(id)
                    .singleResult();
            if (instance != null
                    && matchesTenant(tenant, instance.getTenantId())) {
                return;
            }
            HistoricCaseInstance historic = cmmnHistoryService
                    .createHistoricCaseInstanceQuery()
                    .caseInstanceId(id).singleResult();
            if (historic != null
                    && matchesTenant(tenant, historic.getTenantId())) {
                throw InspectException.conflict(
                        "This instance has already finished and is "
                        + "read-only");
            }
            throw InspectException.notFound("Case instance");
        }
        ProcessInstance instance = runtimeService
                .createProcessInstanceQuery().processInstanceId(id)
                .singleResult();
        if (instance != null
                && matchesTenant(tenant, instance.getTenantId())) {
            return;
        }
        HistoricProcessInstance historic = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceId(id).singleResult();
        if (historic != null
                && matchesTenant(tenant, historic.getTenantId())) {
            throw InspectException.conflict(
                    "This instance has already finished and is "
                    + "read-only");
        }
        throw InspectException.notFound("Process instance");
    }

    private static void addJobs(List<Job> all,
            Map<String, String> kindByJobId, String kind,
            List<? extends Job> jobs) {
        for (Job job : jobs) {
            all.add(job);
            kindByJobId.put(job.getId(), kind);
        }
    }

    private List<Map<String, Object>> jobs(String id, boolean isCase) {
        List<Map<String, Object>> views = new ArrayList<>();
        List<Job> all = new ArrayList<>();
        Map<String, String> kindByJobId = new LinkedHashMap<>();
        if (isCase) {
            addJobs(all, kindByJobId, "executable", cmmnManagementService.createJobQuery()
                    .caseInstanceId(id).list());
            addJobs(all, kindByJobId, "timer", cmmnManagementService.createTimerJobQuery()
                    .caseInstanceId(id).list());
            addJobs(all, kindByJobId, "suspended", cmmnManagementService.createSuspendedJobQuery()
                    .caseInstanceId(id).list());
            addJobs(all, kindByJobId, "deadletter", cmmnManagementService.createDeadLetterJobQuery()
                    .caseInstanceId(id).list());
        } else {
            addJobs(all, kindByJobId, "executable", managementService.createJobQuery()
                    .processInstanceId(id).list());
            addJobs(all, kindByJobId, "timer", managementService.createTimerJobQuery()
                    .processInstanceId(id).list());
            addJobs(all, kindByJobId, "suspended", managementService.createSuspendedJobQuery()
                    .processInstanceId(id).list());
            addJobs(all, kindByJobId, "deadletter", managementService.createDeadLetterJobQuery()
                    .processInstanceId(id).list());
        }
        for (Job job : all) {
            views.add(map("id", job.getId(),
                    "kind", kindByJobId.get(job.getId()),
                    "elementId", job.getElementId(),
                    "elementName", job.getElementName(),
                    "handlerType", job.getJobHandlerType(),
                    "retries", job.getRetries(),
                    "dueDate", iso(job.getDuedate()),
                    // R1 wave1b: cùng bản sạch như exceptions[]/
                    // waitingEvents, không exception thô của engine
                    // (biểu thức model + UUID) trong payload API.
                    "exception", cleanJobException(
                            job.getExceptionMessage())));
        }
        return views;
    }

    private Map<String, Object> historicCaseVariables(String caseId) {
        Map<String, Object> values = new LinkedHashMap<>();
        try {
            cmmnHistoryService.createHistoricVariableInstanceQuery()
                    .caseInstanceId(caseId).list()
                    .forEach(v -> values.put(v.getVariableName(),
                            v.getValue()));
        } catch (RuntimeException ignored) {
            // History variables unavailable; detail still renders.
        }
        return values;
    }

    /** Dead-letter elements: incident highlight, not "current". */
    private List<String> incidentActivities(String id, boolean isCase,
                                            List<String> current) {
        Set<String> incident = new LinkedHashSet<>();
        try {
            List<Job> dead = isCase
                    ? cmmnManagementService.createDeadLetterJobQuery()
                            .caseInstanceId(id).list()
                    : managementService.createDeadLetterJobQuery()
                            .processInstanceId(id).list();
            dead.forEach(job -> {
                if (job.getElementId() != null) {
                    incident.add(job.getElementId());
                }
            });
        } catch (RuntimeException ignored) {
            // Incident markers are best-effort.
        }
        return new ArrayList<>(incident);
    }

    private List<Map<String, Object>> historicProcessTree(String id) {
        List<Map<String, Object>> tree = new ArrayList<>();
        historyService.createHistoricActivityInstanceQuery()
                .processInstanceId(id)
                .orderByHistoricActivityInstanceStartTime().asc().list()
                .forEach(activity -> tree.add(map(
                        "id", activity.getId(),
                        "parentId", null,
                        "activityIds", List.of(activity.getActivityId()),
                        "name", first(activity.getActivityName(),
                                activity.getActivityId()),
                        "state", activity.getEndTime() == null
                                ? "active" : "completed",
                        "assignee", activity.getAssignee())));
        return tree;
    }

    private List<Map<String, Object>> historicCaseTree(String id) {
        List<Map<String, Object>> tree = new ArrayList<>();
        cmmnHistoryService.createHistoricPlanItemInstanceQuery()
                .planItemInstanceCaseInstanceId(id)
                .orderByCreateTime().asc().list()
                .forEach(planItem -> tree.add(map(
                        "id", planItem.getId(),
                        "parentId", planItem.getStageInstanceId(),
                        "activityIds",
                        List.of(planItem.getPlanItemDefinitionId()),
                        "name", first(planItem.getName(),
                                planItem.getPlanItemDefinitionId()),
                        "state", planItem.getState(),
                        "stage", planItem.isStage(),
                        "assignee", planItem.getAssignee())));
        return tree;
    }

    private Map<String, Object> historicVariables(String processId) {
        Map<String, Object> values = new LinkedHashMap<>();
        historyService.createHistoricVariableInstanceQuery()
                .processInstanceId(processId).list()
                .forEach(v -> {
                    // Instance scope only: local execution variables
                    // belong to the local-scope read, not detail.
                    if (v.getExecutionId() == null
                            || processId.equals(v.getExecutionId())) {
                        values.put(v.getVariableName(), v.getValue());
                    }
                });
        return values;
    }

    /** Variables plus explicit total/truncated (never silent cap). */
    private void putVariables(Map<String, Object> body,
            Map<String, Object> live, Map<String, Object> historic) {
        List<Map<String, Object>> views = variables(live, historic);
        Map<String, Object> merged = new LinkedHashMap<>(historic);
        merged.putAll(live == null ? Map.of() : live);
        long total = merged.keySet().stream()
                .filter(k -> !k.startsWith(
                        InspectConstants.SYSTEM_VARIABLE_PREFIX)).count();
        body.put("variables", views);
        body.put("variablesTotal", total);
        body.put("variablesTruncated", total > views.size());
    }

    static List<Map<String, Object>> variables(
            Map<String, Object> live, Map<String, Object> historic) {
        Map<String, Object> merged = new LinkedHashMap<>(historic);
        merged.putAll(live == null ? Map.of() : live);
        List<Map<String, Object>> views = new ArrayList<>();
        merged.entrySet().stream()
                .filter(entry -> !entry.getKey().startsWith(
                        InspectConstants.SYSTEM_VARIABLE_PREFIX))
                .sorted(Map.Entry.comparingByKey())
                .limit(InspectConstants.MAX_VARIABLES)
                .forEach(entry -> {
                    // Sensitive values are masked unconditionally
                    // (like Hub): the write gate does not unmask,
                    // and no length leaks via truncated flags.
                    boolean masked = isSensitive(entry.getKey());
                    views.add(map(
                            "name", entry.getKey(),
                            "scope", "instance",
                            "value", masked
                                    ? InspectConstants.MASKED_VALUE
                                    : deepJsonSafe(entry.getValue()),
                            "masked", masked,
                            "truncated", !masked
                                    && isTruncated(entry.getValue()),
                            "originalLength", masked ? null
                                    : originalLength(entry.getValue()),
                            "type", entry.getValue() == null ? "null"
                                    : entry.getValue().getClass()
                                            .getSimpleName()));
                });
        return views;
    }

    /**
     * Merge audit rows into the timeline and cap the result at the
     * most recent MAX_TIMELINE rows. timelineTruncated is true when
     * the history source capped, the audit source capped, or the
     * merged list had to be cut: a partial timeline never poses as
     * complete (scout 2026-12-23 §3.5).
     */
    private void putTimeline(Map<String, Object> body, String tenant,
            String id, List<Map<String, Object>> timeline,
            boolean sourceTruncated) {
        List<Map<String, Object>> merged = new ArrayList<>(timeline);
        // Fetch one past the audit cap so overflow is detected.
        var auditRows = auditReader.query(tenant,
                new AuditTrailReader.Query(
                        AuditDefaults.INSPECT, null, null,
                        InspectConstants.RES_INSTANCE, id, null, null,
                        null, MAX_TIMELINE_AUDIT + 1, 0));
        boolean truncated = sourceTruncated
                || isCapped(auditRows.size(), MAX_TIMELINE_AUDIT);
        auditRows.subList(0, Math.min(auditRows.size(),
                MAX_TIMELINE_AUDIT)).forEach(row -> merged.add(map(
                        "time", row.createdAt(), "kind", "inspect",
                        "label", row.action(), "actor", row.actor(),
                        // R2 wave1b: outcome thật từ audit để UI phân
                        // biệt dòng thành công/thất bại.
                        "outcome", row.outcome(),
                        "detail", row.detail())));
        merged.sort(Comparator.comparing(
                (Map<String, Object> row) -> str(row.get("time")),
                Comparator.nullsLast(Comparator.naturalOrder())));
        List<Map<String, Object>> capped = merged;
        if (merged.size() > InspectConstants.MAX_TIMELINE) {
            truncated = true;
            capped = capMostRecent(merged,
                    InspectConstants.MAX_TIMELINE);
        }
        body.put("timeline", capped);
        body.put("timelineTruncated", truncated);
        body.put("timelineLimit", InspectConstants.MAX_TIMELINE);
    }

    /** Audit rows merged into a detail timeline. */
    private static final int MAX_TIMELINE_AUDIT = 100;

    static void requireType(String type) {
        if (type == null || !InspectConstants.TYPES.contains(type)) {
            throw InspectException.invalid("Unknown type: " + type);
        }
    }

    private static void requireName(String name, String kind) {
        if (name == null || name.isBlank()) {
            throw InspectException.invalid("name is required for " + kind);
        }
    }

    /** Engine tenant ids for a tenant: default is blank + literal. */
    static List<String> tenantVariants(String tenant) {
        return isDefault(tenant)
                ? java.util.Arrays.asList(null,
                        InspectConstants.DEFAULT_TENANT)
                : List.of(tenant);
    }

    static boolean isDefault(String tenant) {
        return tenant == null || tenant.isBlank()
                || InspectConstants.DEFAULT_TENANT.equals(tenant);
    }

    static boolean matchesTenant(String tenant, String engineTenant) {
        if (isDefault(tenant)) {
            // BPMN deploys default as blank tenant, CMMN as the
            // literal "default" (existing engine conventions).
            return engineTenant == null || engineTenant.isBlank()
                    || InspectConstants.DEFAULT_TENANT.equals(engineTenant);
        }
        return tenant.equals(engineTenant);
    }

    static Object jsonSafe(Object value) {
        return jsonSafe(value, true);
    }

    static Object jsonSafe(Object value, boolean truncate) {
        if (value == null || value instanceof Number
                || value instanceof Boolean) {
            return value;
        }
        if (value instanceof String text) {
            return truncate
                    && text.length() > InspectConstants.MAX_VARIABLE_TEXT
                    ? text.substring(0,
                            InspectConstants.MAX_VARIABLE_TEXT)
                    : text;
        }
        if (value instanceof Date date) {
            return date.toInstant().toString();
        }
        if (value instanceof Map<?, ?> mapValue) {
            Map<String, Object> copy = new LinkedHashMap<>();
            mapValue.forEach((k, v) -> copy.put(String.valueOf(k),
                    isSensitive(String.valueOf(k))
                            ? InspectConstants.MASKED_VALUE
                            : deepJsonSafe(v, truncate)));
            return copy;
        }
        if (value instanceof List<?> list) {
            return list.stream()
                    .map(v -> deepJsonSafe(v, truncate)).toList();
        }
        if (value instanceof byte[] || value instanceof Class<?>
                || value.getClass().isArray()) {
            return "[binary]";
        }
        String text = String.valueOf(value);
        return truncate
                && text.length() > InspectConstants.MAX_VARIABLE_TEXT
                ? text.substring(0, InspectConstants.MAX_VARIABLE_TEXT)
                : text;
    }

    /** True when any string in the value was cut for display. */
    static boolean isTruncated(Object value) {
        return originalLength(value) != null;
    }

    /** Longest original string length when truncation happened. */
    static Integer originalLength(Object value) {
        if (value instanceof String text) {
            return text.length() > InspectConstants.MAX_VARIABLE_TEXT
                    ? text.length() : null;
        }
        if (value instanceof Map<?, ?> mapValue) {
            Integer longest = null;
            for (Map.Entry<?, ?> entry : mapValue.entrySet()) {
                if (isSensitive(String.valueOf(entry.getKey()))) {
                    continue;
                }
                Object nested = entry.getValue();
                Integer length = originalLength(nested);
                if (length != null && (longest == null
                        || length > longest)) {
                    longest = length;
                }
            }
            return longest;
        }
        if (value instanceof List<?> list) {
            Integer longest = null;
            for (Object nested : list) {
                Integer length = originalLength(nested);
                if (length != null && (longest == null
                        || length > longest)) {
                    longest = length;
                }
            }
            return longest;
        }
        return null;
    }

    private static String truncate(Object value) {
        String text = String.valueOf(value);
        return text.length() > 200 ? text.substring(0, 200) : text;
    }

    static String iso(Date date) {
        return date == null ? null : date.toInstant().toString();
    }

    static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    static String first(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    static Map<String, Object> jsonSafeMap(
            Map<String, Object> values) {
        Map<String, Object> safe = new LinkedHashMap<>();
        if (values != null) {
            values.forEach((key, value) -> safe.put(key,
                    jsonSafe(value, false)));
        }
        return safe;
    }

    static Map<String, Object> map(Object... pairs) {
        Map<String, Object> body = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            body.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return body;
    }
}
