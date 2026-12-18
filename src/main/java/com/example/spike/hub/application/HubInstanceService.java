package com.example.spike.hub.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.content.infrastructure.persistence.ContentItemRepository;
import com.example.spike.form.application.FormAccessControl;
import com.example.spike.hub.domain.HubConstants;
import com.example.spike.hub.domain.HubException;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.cmmn.api.history.HistoricCaseInstance;
import org.flowable.cmmn.api.history.HistoricPlanItemInstance;
import org.flowable.cmmn.api.runtime.CaseInstance;
import org.flowable.cmmn.api.runtime.PlanItemInstance;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.flowable.task.api.history.HistoricTaskInstance;
import org.springframework.stereotype.Service;

/**
 * Hub instances: unified case/process/task list, detail (variables,
 * current activity/stage, history, related documents) and operator
 * actions. CMMN cases cannot be suspended by the engine, so suspend
 * is process-only and a case suspend attempt is a clean 400, never a
 * fake success. Variables are read-only in phase 1.
 */
@Service
public class HubInstanceService {

    private final HubSupport support;
    private final RuntimeService runtimeService;
    private final HistoryService historyService;
    private final TaskService taskService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final CmmnHistoryService cmmnHistoryService;
    private final CmmnTaskService cmmnTaskService;
    private final ContentItemRepository contentItems;

    public HubInstanceService(HubSupport support,
                              RuntimeService runtimeService,
                              HistoryService historyService,
                              TaskService taskService,
                              CmmnRuntimeService cmmnRuntimeService,
                              CmmnHistoryService cmmnHistoryService,
                              CmmnTaskService cmmnTaskService,
                              ContentItemRepository contentItems) {
        this.support = support;
        this.runtimeService = runtimeService;
        this.historyService = historyService;
        this.taskService = taskService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.cmmnHistoryService = cmmnHistoryService;
        this.cmmnTaskService = cmmnTaskService;
        this.contentItems = contentItems;
    }

    public record ListRequest(String type, String status,
                              String definitionKey, String query,
                              String from, String to,
                              int page, int perPage) {
    }

    public Map<String, Object> list(FormAccessControl.Identity identity,
                                    ListRequest request) {
        String tenant = support.tenant(identity);
        String type = blank(request.type());
        if (type != null && !HubConstants.INSTANCE_TYPES.contains(type)) {
            throw HubException.invalid("Unknown instance type: " + type);
        }
        Instant from = support.parseBound(request.from(), false);
        Instant to = support.parseBound(request.to(), true);
        List<Map<String, Object>> rows = new ArrayList<>();
        if (type == null || HubConstants.TYPE_CASE.equals(type)) {
            rows.addAll(caseRows(tenant));
        }
        if (type == null || HubConstants.TYPE_PROCESS.equals(type)) {
            rows.addAll(processRows(tenant));
        }
        if (type == null || HubConstants.TYPE_TASK.equals(type)) {
            rows.addAll(taskRows(tenant));
        }
        String status = blank(request.status());
        String definitionKey = request.definitionKey() == null
                || request.definitionKey().isBlank() ? null
                : request.definitionKey().trim();
        rows.removeIf(row -> status != null
                && !status.equals(row.get("status")));
        rows.removeIf(row -> definitionKey != null
                && !definitionKey.equals(row.get("definitionKey")));
        rows.removeIf(row -> !support.matchesQuery(request.query(),
                str(row.get("name")), str(row.get("definitionKey")),
                str(row.get("definitionName")), str(row.get("businessKey")),
                str(row.get("assignee")), str(row.get("id"))));
        rows.removeIf(row -> !support.inRange(
                parseIso(str(row.get("startTime"))), from, to));
        rows.sort(Comparator.comparing(
                (Map<String, Object> row) -> str(row.get("startTime")),
                Comparator.nullsLast(Comparator.naturalOrder())).reversed());
        return support.page(rows, request.page(), request.perPage());
    }

    public Map<String, Object> detail(FormAccessControl.Identity identity,
                                      String type, String id) {
        String tenant = support.tenant(identity);
        return switch (requireType(type)) {
            case HubConstants.TYPE_CASE -> caseDetail(tenant, id);
            case HubConstants.TYPE_PROCESS -> processDetail(tenant, id);
            default -> taskDetail(tenant, id);
        };
    }

    public Map<String, Object> action(FormAccessControl.Identity identity,
                                      String type, String id, String action,
                                      String reason) {
        String tenant = support.tenant(identity);
        String kind = requireType(type);
        String verb = blank(action);
        if (verb == null) {
            throw HubException.invalid("action is required");
        }
        String detail = "type=" + kind
                + (reason == null || reason.isBlank() ? ""
                        : " reason=" + reason.trim());
        return support.audited(identity, "instance." + verb,
                HubConstants.RES_INSTANCE, id, detail, () -> {
            switch (kind) {
                case HubConstants.TYPE_PROCESS ->
                        processAction(tenant, id, verb, reason);
                case HubConstants.TYPE_CASE ->
                        caseAction(tenant, id, verb, reason);
                default -> taskAction(tenant, id, verb, reason);
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("id", id);
            body.put("type", kind);
            body.put("action", verb);
            body.put("status", currentStatus(tenant, kind, id));
            return body;
        });
    }

    /** Running counts for the Hub overview. */
    public Map<String, Object> counts(String tenant) {
        long cases = caseRows(tenant).stream()
                .filter(r -> HubConstants.STATUS_RUNNING.equals(r.get("status")))
                .count();
        long processes = processRows(tenant).stream()
                .filter(r -> !HubConstants.STATUS_COMPLETED.equals(r.get("status"))
                        && !HubConstants.STATUS_TERMINATED.equals(r.get("status")))
                .count();
        long tasks = taskRows(tenant).stream()
                .filter(r -> !HubConstants.STATUS_COMPLETED.equals(r.get("status"))
                        && !HubConstants.STATUS_TERMINATED.equals(r.get("status")))
                .count();
        return support.map("cases", cases, "processes", processes,
                "tasks", tasks);
    }

    // --- list rows -----------------------------------------------------

    private List<Map<String, Object>> caseRows(String tenant) {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        var query = cmmnRuntimeService.createCaseInstanceQuery();
        if (support.isDefaultTenant(tenant)) {
            query.caseInstanceWithoutTenantId();
        } else {
            query.caseInstanceTenantId(tenant);
        }
        for (CaseInstance instance : query.orderByStartTime().desc()
                .listPage(0, HubConstants.MERGE_CAP)) {
            byId.put(instance.getId(), caseRow(instance));
        }
        var historicQuery = cmmnHistoryService
                .createHistoricCaseInstanceQuery().finished();
        if (support.isDefaultTenant(tenant)) {
            historicQuery.caseInstanceWithoutTenantId();
        } else {
            historicQuery.caseInstanceTenantId(tenant);
        }
        for (HistoricCaseInstance instance : historicQuery
                .orderByStartTime().desc()
                .listPage(0, HubConstants.MERGE_CAP)) {
            byId.putIfAbsent(instance.getId(), historicCaseRow(instance));
        }
        return new ArrayList<>(byId.values());
    }

    private List<Map<String, Object>> processRows(String tenant) {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        var query = runtimeService.createProcessInstanceQuery();
        if (support.isDefaultTenant(tenant)) {
            query.processInstanceWithoutTenantId();
        } else {
            query.processInstanceTenantId(tenant);
        }
        for (ProcessInstance instance : query.orderByStartTime().desc()
                .listPage(0, HubConstants.MERGE_CAP)) {
            byId.put(instance.getId(), processRow(instance));
        }
        var historicQuery = historyService
                .createHistoricProcessInstanceQuery().finished();
        if (support.isDefaultTenant(tenant)) {
            historicQuery.processInstanceWithoutTenantId();
        } else {
            historicQuery.processInstanceTenantId(tenant);
        }
        for (HistoricProcessInstance instance : historicQuery
                .orderByProcessInstanceStartTime().desc()
                .listPage(0, HubConstants.MERGE_CAP)) {
            byId.putIfAbsent(instance.getId(),
                    historicProcessRow(instance));
        }
        return new ArrayList<>(byId.values());
    }

    private List<Map<String, Object>> taskRows(String tenant) {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Task task : tenantTasks(tenant, true)) {
            byId.put(task.getId(), taskRow(task));
        }
        for (Task task : tenantTasks(tenant, false)) {
            byId.putIfAbsent(task.getId(), taskRow(task));
        }
        for (HistoricTaskInstance task : historicTasks(tenant, true)) {
            byId.putIfAbsent(task.getId(), historicTaskRow(task));
        }
        for (HistoricTaskInstance task : historicTasks(tenant, false)) {
            byId.putIfAbsent(task.getId(), historicTaskRow(task));
        }
        return new ArrayList<>(byId.values());
    }

    private List<Task> tenantTasks(String tenant, boolean bpmn) {
        var query = bpmn ? taskService.createTaskQuery()
                : cmmnTaskService.createTaskQuery();
        if (support.isDefaultTenant(tenant)) {
            query.taskWithoutTenantId();
        } else {
            query.taskTenantId(tenant);
        }
        return query.orderByTaskCreateTime().desc()
                .listPage(0, HubConstants.MERGE_CAP);
    }

    private List<HistoricTaskInstance> historicTasks(String tenant,
                                                     boolean bpmn) {
        var query = bpmn ? historyService.createHistoricTaskInstanceQuery()
                : cmmnHistoryService.createHistoricTaskInstanceQuery();
        query.finished();
        if (support.isDefaultTenant(tenant)) {
            query.taskWithoutTenantId();
        } else {
            query.taskTenantId(tenant);
        }
        return query.orderByHistoricTaskInstanceStartTime().desc()
                .listPage(0, HubConstants.MERGE_CAP);
    }

    private Map<String, Object> caseRow(CaseInstance instance) {
        return support.map(
                "id", instance.getId(), "type", HubConstants.TYPE_CASE,
                "name", first(instance.getName(),
                        instance.getCaseDefinitionName(),
                        instance.getCaseDefinitionKey()),
                "definitionKey", instance.getCaseDefinitionKey(),
                "definitionName", instance.getCaseDefinitionName(),
                "definitionId", instance.getCaseDefinitionId(),
                "definitionVersion", instance.getCaseDefinitionVersion(),
                "businessKey", instance.getBusinessKey(),
                "businessStatus", instance.getBusinessStatus(),
                "state", instance.getState(),
                "status", HubConstants.STATUS_RUNNING,
                "assignee", null, "startedBy", instance.getStartUserId(),
                "startTime", support.iso(instance.getStartTime()),
                "endTime", null, "tenantId",
                support.effectiveTenant(instance.getTenantId()));
    }

    private Map<String, Object> historicCaseRow(
            HistoricCaseInstance instance) {
        String state = instance.getState() == null ? ""
                : instance.getState().toLowerCase();
        String status = state.contains("terminat")
                ? HubConstants.STATUS_TERMINATED
                : HubConstants.STATUS_COMPLETED;
        return support.map(
                "id", instance.getId(), "type", HubConstants.TYPE_CASE,
                "name", first(instance.getName(),
                        instance.getCaseDefinitionName(),
                        instance.getCaseDefinitionKey()),
                "definitionKey", instance.getCaseDefinitionKey(),
                "definitionName", instance.getCaseDefinitionName(),
                "definitionId", instance.getCaseDefinitionId(),
                "definitionVersion", instance.getCaseDefinitionVersion(),
                "businessKey", instance.getBusinessKey(),
                "businessStatus", instance.getBusinessStatus(),
                "state", instance.getState(), "status", status,
                "assignee", null, "startedBy", instance.getStartUserId(),
                "startTime", support.iso(instance.getStartTime()),
                "endTime", support.iso(instance.getEndTime()),
                "tenantId", support.effectiveTenant(instance.getTenantId()));
    }

    private Map<String, Object> processRow(ProcessInstance instance) {
        return support.map(
                "id", instance.getId(), "type", HubConstants.TYPE_PROCESS,
                "name", first(instance.getName(),
                        instance.getProcessDefinitionName(),
                        instance.getProcessDefinitionKey()),
                "definitionKey", instance.getProcessDefinitionKey(),
                "definitionName", instance.getProcessDefinitionName(),
                "definitionId", instance.getProcessDefinitionId(),
                "definitionVersion", instance.getProcessDefinitionVersion(),
                "businessKey", instance.getBusinessKey(),
                "businessStatus", instance.getBusinessStatus(),
                "state", instance.isSuspended() ? "SUSPENDED" : "ACTIVE",
                "status", instance.isSuspended()
                        ? HubConstants.STATUS_SUSPENDED
                        : HubConstants.STATUS_RUNNING,
                "assignee", null, "startedBy", instance.getStartUserId(),
                "startTime", support.iso(instance.getStartTime()),
                "endTime", null, "tenantId",
                support.effectiveTenant(instance.getTenantId()));
    }

    private Map<String, Object> historicProcessRow(
            HistoricProcessInstance instance) {
        String status = instance.getDeleteReason() != null
                && !instance.getDeleteReason().isBlank()
                ? HubConstants.STATUS_TERMINATED
                : HubConstants.STATUS_COMPLETED;
        return support.map(
                "id", instance.getId(), "type", HubConstants.TYPE_PROCESS,
                "name", first(instance.getName(),
                        instance.getProcessDefinitionName(),
                        instance.getProcessDefinitionKey()),
                "definitionKey", instance.getProcessDefinitionKey(),
                "definitionName", instance.getProcessDefinitionName(),
                "definitionId", instance.getProcessDefinitionId(),
                "definitionVersion", instance.getProcessDefinitionVersion(),
                "businessKey", instance.getBusinessKey(),
                "businessStatus", instance.getBusinessStatus(),
                "state", instance.getState(), "status", status,
                "assignee", null, "startedBy", instance.getStartUserId(),
                "startTime", support.iso(instance.getStartTime()),
                "endTime", support.iso(instance.getEndTime()),
                "tenantId", support.effectiveTenant(instance.getTenantId()));
    }

    private Map<String, Object> taskRow(Task task) {
        String status = task.isSuspended() || task.getSuspendedTime() != null
                ? HubConstants.STATUS_SUSPENDED
                : task.getAssignee() == null || task.getAssignee().isBlank()
                        ? HubConstants.STATUS_UNASSIGNED
                        : HubConstants.STATUS_ASSIGNED;
        return support.map(
                "id", task.getId(), "type", HubConstants.TYPE_TASK,
                "name", first(task.getName(), task.getTaskDefinitionKey()),
                "definitionKey", task.getTaskDefinitionKey(),
                "definitionName", task.getName(),
                "definitionId", task.getProcessDefinitionId() != null
                        ? task.getProcessDefinitionId()
                        : task.getScopeDefinitionId(),
                "definitionVersion", null, "businessKey", null,
                "businessStatus", null, "state", task.getState(),
                "status", status, "assignee", task.getAssignee(),
                "startedBy", task.getOwner(),
                "startTime", support.iso(task.getCreateTime()),
                "endTime", null, "dueDate", support.iso(task.getDueDate()),
                "parentId", task.getProcessInstanceId() != null
                        ? task.getProcessInstanceId() : task.getScopeId(),
                "scopeType", task.getScopeType(),
                "tenantId", support.effectiveTenant(task.getTenantId()));
    }

    private Map<String, Object> historicTaskRow(HistoricTaskInstance task) {
        String reason = task.getDeleteReason() == null ? ""
                : task.getDeleteReason().toLowerCase();
        String status = reason.contains("terminat")
                || reason.contains("delet")
                ? HubConstants.STATUS_TERMINATED
                : HubConstants.STATUS_COMPLETED;
        return support.map(
                "id", task.getId(), "type", HubConstants.TYPE_TASK,
                "name", first(task.getName(), task.getTaskDefinitionKey()),
                "definitionKey", task.getTaskDefinitionKey(),
                "definitionName", task.getName(),
                "definitionId", task.getProcessDefinitionId() != null
                        ? task.getProcessDefinitionId()
                        : task.getScopeDefinitionId(),
                "definitionVersion", null, "businessKey", null,
                "businessStatus", null, "state", task.getState(),
                "status", status, "assignee", task.getAssignee(),
                "startedBy", task.getOwner(),
                "startTime", support.iso(task.getStartTime()),
                "endTime", support.iso(task.getEndTime()),
                "dueDate", support.iso(task.getDueDate()),
                "parentId", task.getProcessInstanceId() != null
                        ? task.getProcessInstanceId() : task.getScopeId(),
                "scopeType", task.getScopeType(),
                "tenantId", support.effectiveTenant(task.getTenantId()));
    }

    // --- detail --------------------------------------------------------

    private Map<String, Object> caseDetail(String tenant, String id) {
        CaseInstance instance = findCase(tenant, id);
        HistoricCaseInstance historic = instance == null
                ? findHistoricCase(tenant, id) : null;
        if (instance == null && historic == null) {
            throw HubException.notFound("Case instance");
        }
        Map<String, Object> body = new LinkedHashMap<>(instance != null
                ? caseRow(instance) : historicCaseRow(historic));
        Map<String, Object> variables = safe(() -> instance != null
                ? cmmnRuntimeService.getVariables(id)
                : historic.getCaseVariables());
        body.put("variables", support.variablesView(variables));
        List<Map<String, Object>> planItems = new ArrayList<>();
        if (instance != null) {
            for (PlanItemInstance item : cmmnRuntimeService
                    .createPlanItemInstanceQuery().caseInstanceId(id)
                    .listPage(0, HubConstants.MERGE_CAP)) {
                planItems.add(support.map("id", item.getId(),
                        "name", first(item.getName(), item.getElementId()),
                        "elementId", item.getElementId(),
                        "type", item.getPlanItemDefinitionType(),
                        "state", item.getState(), "stage", item.isStage(),
                        "assignee", item.getAssignee(),
                        "startTime", support.iso(item.getCreateTime()),
                        "endTime", support.iso(item.getEndedTime())));
            }
        }
        body.put("activities", planItems);
        body.put("currentActivities", planItems.stream()
                .filter(item -> "active".equalsIgnoreCase(str(item.get("state")))
                        || "enabled".equalsIgnoreCase(str(item.get("state"))))
                .map(item -> item.get("name")).toList());
        List<Map<String, Object>> history = new ArrayList<>();
        for (HistoricPlanItemInstance item : cmmnHistoryService
                .createHistoricPlanItemInstanceQuery().planItemInstanceCaseInstanceId(id)
                .orderByCreateTime().asc()
                .listPage(0, HubConstants.MERGE_CAP)) {
            history.add(support.map("id", item.getId(),
                    "name", first(item.getName(), item.getElementId()),
                    "elementId", item.getElementId(),
                    "type", item.getPlanItemDefinitionType(),
                    "state", item.getState(),
                    "startTime", support.iso(item.getCreateTime()),
                    "endTime", support.iso(item.getEndedTime())));
        }
        body.put("history", history);
        body.put("tasks", relatedTasks(tenant, id));
        body.put("documents", documents(tenant, id, null, null));
        body.put("canSuspend", false);
        return body;
    }

    private Map<String, Object> processDetail(String tenant, String id) {
        ProcessInstance instance = findProcess(tenant, id);
        HistoricProcessInstance historic = instance == null
                ? findHistoricProcess(tenant, id) : null;
        if (instance == null && historic == null) {
            throw HubException.notFound("Process instance");
        }
        Map<String, Object> body = new LinkedHashMap<>(instance != null
                ? processRow(instance) : historicProcessRow(historic));
        Map<String, Object> variables = safe(() -> instance != null
                ? runtimeService.getVariables(id)
                : historic.getProcessVariables());
        body.put("variables", support.variablesView(variables));
        List<String> active = instance == null ? List.of()
                : safeList(() -> runtimeService.getActiveActivityIds(id));
        body.put("currentActivities", active);
        List<Map<String, Object>> history = new ArrayList<>();
        historyService.createHistoricActivityInstanceQuery()
                .processInstanceId(id).orderByHistoricActivityInstanceStartTime()
                .asc().listPage(0, HubConstants.MERGE_CAP)
                .forEach(activity -> history.add(support.map(
                        "id", activity.getId(),
                        "name", first(activity.getActivityName(),
                                activity.getActivityId()),
                        "elementId", activity.getActivityId(),
                        "type", activity.getActivityType(),
                        "assignee", activity.getAssignee(),
                        "startTime", support.iso(activity.getStartTime()),
                        "endTime", support.iso(activity.getEndTime()))));
        body.put("activities", history);
        body.put("history", history);
        body.put("tasks", relatedTasks(tenant, id));
        body.put("documents", documents(tenant, id, id, null));
        body.put("canSuspend", instance != null);
        return body;
    }

    private Map<String, Object> taskDetail(String tenant, String id) {
        Task task = findTask(tenant, id);
        HistoricTaskInstance historic = task == null
                ? findHistoricTask(tenant, id) : null;
        if (task == null && historic == null) {
            throw HubException.notFound("Task");
        }
        Map<String, Object> body = new LinkedHashMap<>(task != null
                ? taskRow(task) : historicTaskRow(historic));
        boolean cmmn = (task != null ? task.getScopeType()
                : historic.getScopeType()) != null
                && (task != null ? task.getProcessInstanceId()
                        : historic.getProcessInstanceId()) == null;
        Map<String, Object> variables = safe(() -> task == null
                ? historic.getTaskLocalVariables()
                : cmmn ? cmmnTaskService.getVariables(id)
                        : taskService.getVariables(id));
        body.put("variables", support.variablesView(variables));
        body.put("currentActivities", List.of());
        body.put("activities", List.of());
        body.put("history", List.of());
        body.put("tasks", List.of());
        body.put("documents", documents(tenant, null, null, id));
        body.put("canSuspend", false);
        return body;
    }

    private List<Map<String, Object>> relatedTasks(String tenant,
                                                   String parentId) {
        return taskRows(tenant).stream()
                .filter(row -> parentId.equals(row.get("parentId")))
                .toList();
    }

    private List<Map<String, Object>> documents(String tenant, String scopeId,
                                                String processInstanceId,
                                                String taskId) {
        Map<String, ContentItemEntity> byId = new LinkedHashMap<>();
        if (scopeId != null) {
            contentItems.findByTenantIdAndScopeId(tenant, scopeId)
                    .forEach(item -> byId.put(item.getId(), item));
        }
        if (processInstanceId != null) {
            contentItems.findByTenantIdAndProcessInstanceId(tenant,
                    processInstanceId)
                    .forEach(item -> byId.put(item.getId(), item));
        }
        if (taskId != null) {
            contentItems.findByTenantIdAndTaskId(tenant, taskId)
                    .forEach(item -> byId.put(item.getId(), item));
        }
        // Latest version per chain, files only.
        Map<String, ContentItemEntity> latest = new LinkedHashMap<>();
        for (ContentItemEntity item : byId.values()) {
            if (item.isFolder()) {
                continue;
            }
            String chain = item.getVersionParentId() == null
                    ? item.getId() : item.getVersionParentId();
            latest.merge(chain, item, (a, b) -> a.getVersion() >= b.getVersion()
                    ? a : b);
        }
        return latest.values().stream()
                .sorted(Comparator.comparing(ContentItemEntity::getName,
                        String.CASE_INSENSITIVE_ORDER))
                .map(item -> support.map("id", item.getId(),
                        "name", item.getName(), "mimeType", item.getMimeType(),
                        "size", item.getSize(), "version", item.getVersion(),
                        "scopeType", item.getScopeType(),
                        "createdBy", item.getCreatedBy(),
                        "createdAt", support.iso(item.getCreatedAt())))
                .toList();
    }

    // --- actions -------------------------------------------------------

    private void processAction(String tenant, String id, String verb,
                               String reason) {
        ProcessInstance instance = findProcess(tenant, id);
        if (instance == null) {
            if (findHistoricProcess(tenant, id) != null) {
                throw HubException.conflict(
                        "Process instance already finished");
            }
            throw HubException.notFound("Process instance");
        }
        switch (verb) {
            case HubConstants.ACTION_SUSPEND -> {
                if (instance.isSuspended()) {
                    throw HubException.conflict("Already suspended");
                }
                runtimeService.suspendProcessInstanceById(id);
            }
            case HubConstants.ACTION_ACTIVATE -> {
                if (!instance.isSuspended()) {
                    throw HubException.conflict("Not suspended");
                }
                runtimeService.activateProcessInstanceById(id);
            }
            case HubConstants.ACTION_TERMINATE,
                    HubConstants.ACTION_DELETE ->
                    runtimeService.deleteProcessInstance(id,
                            reasonText(reason, "hub " + verb));
            default -> throw HubException.invalid(
                    "Unknown process action: " + verb);
        }
    }

    private void caseAction(String tenant, String id, String verb,
                            String reason) {
        CaseInstance instance = findCase(tenant, id);
        if (instance == null) {
            if (findHistoricCase(tenant, id) != null
                    && !HubConstants.ACTION_DELETE.equals(verb)) {
                throw HubException.conflict("Case instance already finished");
            }
            if (HubConstants.ACTION_DELETE.equals(verb)
                    && findHistoricCase(tenant, id) != null) {
                cmmnHistoryService.deleteHistoricCaseInstance(id);
                return;
            }
            throw HubException.notFound("Case instance");
        }
        switch (verb) {
            case HubConstants.ACTION_SUSPEND,
                    HubConstants.ACTION_ACTIVATE ->
                    throw HubException.invalid(
                            "CMMN case instances cannot be suspended");
            case HubConstants.ACTION_TERMINATE ->
                    cmmnRuntimeService.terminateCaseInstance(id);
            case HubConstants.ACTION_DELETE -> {
                cmmnRuntimeService.terminateCaseInstance(id);
                cmmnHistoryService.deleteHistoricCaseInstance(id);
            }
            default -> throw HubException.invalid(
                    "Unknown case action: " + verb);
        }
    }

    private void taskAction(String tenant, String id, String verb,
                            String reason) {
        Task task = findTask(tenant, id);
        if (task == null) {
            if (findHistoricTask(tenant, id) != null) {
                throw HubException.conflict("Task already finished");
            }
            throw HubException.notFound("Task");
        }
        switch (verb) {
            case HubConstants.ACTION_TERMINATE,
                    HubConstants.ACTION_DELETE -> {
                boolean cmmn = task.getProcessInstanceId() == null
                        && task.getScopeId() != null;
                if (cmmn) {
                    cmmnTaskService.deleteTask(id, true);
                } else {
                    taskService.deleteTask(id,
                            reasonText(reason, "hub " + verb));
                }
            }
            case HubConstants.ACTION_SUSPEND,
                    HubConstants.ACTION_ACTIVATE ->
                    throw HubException.invalid(
                            "Suspend the parent process instance instead");
            default -> throw HubException.invalid(
                    "Unknown task action: " + verb);
        }
    }

    private String currentStatus(String tenant, String type, String id) {
        try {
            return str(detailRowStatus(tenant, type, id));
        } catch (RuntimeException e) {
            return "deleted";
        }
    }

    private Object detailRowStatus(String tenant, String type, String id) {
        return switch (type) {
            case HubConstants.TYPE_CASE -> {
                CaseInstance instance = findCase(tenant, id);
                if (instance != null) {
                    yield HubConstants.STATUS_RUNNING;
                }
                HistoricCaseInstance historic = findHistoricCase(tenant, id);
                yield historic == null ? "deleted"
                        : historicCaseRow(historic).get("status");
            }
            case HubConstants.TYPE_PROCESS -> {
                ProcessInstance instance = findProcess(tenant, id);
                if (instance != null) {
                    yield processRow(instance).get("status");
                }
                HistoricProcessInstance historic =
                        findHistoricProcess(tenant, id);
                yield historic == null ? "deleted"
                        : historicProcessRow(historic).get("status");
            }
            default -> {
                Task task = findTask(tenant, id);
                if (task != null) {
                    yield taskRow(task).get("status");
                }
                HistoricTaskInstance historic = findHistoricTask(tenant, id);
                yield historic == null ? "deleted"
                        : historicTaskRow(historic).get("status");
            }
        };
    }

    // --- finders (tenant-checked, other tenant = absent) ---------------

    private CaseInstance findCase(String tenant, String id) {
        CaseInstance instance = cmmnRuntimeService
                .createCaseInstanceQuery().caseInstanceId(id).singleResult();
        return instance != null
                && support.matchesTenant(tenant, instance.getTenantId())
                ? instance : null;
    }

    private HistoricCaseInstance findHistoricCase(String tenant, String id) {
        HistoricCaseInstance instance = cmmnHistoryService
                .createHistoricCaseInstanceQuery().caseInstanceId(id)
                .singleResult();
        return instance != null
                && support.matchesTenant(tenant, instance.getTenantId())
                ? instance : null;
    }

    private ProcessInstance findProcess(String tenant, String id) {
        ProcessInstance instance = runtimeService
                .createProcessInstanceQuery().processInstanceId(id)
                .singleResult();
        return instance != null
                && support.matchesTenant(tenant, instance.getTenantId())
                ? instance : null;
    }

    private HistoricProcessInstance findHistoricProcess(String tenant,
                                                        String id) {
        HistoricProcessInstance instance = historyService
                .createHistoricProcessInstanceQuery().processInstanceId(id)
                .singleResult();
        return instance != null
                && support.matchesTenant(tenant, instance.getTenantId())
                ? instance : null;
    }

    private Task findTask(String tenant, String id) {
        Task task = taskService.createTaskQuery().taskId(id).singleResult();
        if (task == null) {
            task = cmmnTaskService.createTaskQuery().taskId(id)
                    .singleResult();
        }
        return task != null
                && support.matchesTenant(tenant, task.getTenantId())
                ? task : null;
    }

    private HistoricTaskInstance findHistoricTask(String tenant, String id) {
        HistoricTaskInstance task = historyService
                .createHistoricTaskInstanceQuery().taskId(id).singleResult();
        if (task == null) {
            task = cmmnHistoryService.createHistoricTaskInstanceQuery()
                    .taskId(id).singleResult();
        }
        return task != null
                && support.matchesTenant(tenant, task.getTenantId())
                ? task : null;
    }

    // --- small helpers ---------------------------------------------------

    private String requireType(String type) {
        String kind = blank(type);
        if (kind == null || !HubConstants.INSTANCE_TYPES.contains(kind)) {
            throw HubException.invalid("Unknown instance type: " + type);
        }
        return kind;
    }

    private String reasonText(String reason, String fallback) {
        return reason == null || reason.isBlank() ? fallback : reason.trim();
    }

    private Map<String, Object> safe(
            java.util.function.Supplier<Map<String, Object>> supplier) {
        try {
            Map<String, Object> value = supplier.get();
            return value == null ? Map.of() : value;
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    private List<String> safeList(
            java.util.function.Supplier<List<String>> supplier) {
        try {
            List<String> value = supplier.get();
            return value == null ? List.of() : value;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private Instant parseIso(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String blank(String value) {
        return value == null || value.isBlank() ? null
                : value.trim().toLowerCase();
    }

    private String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private String first(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    // Kept for symmetry with engine Date handling in rows above.
    @SuppressWarnings("unused")
    private Date date(Instant instant) {
        return instant == null ? null : Date.from(instant);
    }

    @SuppressWarnings("unused")
    private Set<String> unused(Set<String> set) {
        return new LinkedHashSet<>(set);
    }
}
