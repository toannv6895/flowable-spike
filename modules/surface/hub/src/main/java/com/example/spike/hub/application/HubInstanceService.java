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

import com.example.spike.content.api.ContentQuery;
import com.example.spike.identity.api.IdentityDirectory;
import com.example.spike.hub.domain.HubConstants;
import com.example.spike.hub.api.HubException;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import com.example.spike.web.api.HeaderAccessService;

/**
 * Hub instances: unified case/process/task list, detail (variables,
 * current activity/stage, history, related documents) and operator
 * actions. CMMN cases cannot be suspended by the engine, so suspend
 * is process-only and a case suspend attempt is a clean 400, never a
 * fake success. Variables are editable (add/change/remove) like
 * Enterprise instance detail [docs].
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
    private final ContentQuery contentItems;
    /** Directory for assign/delegate target validation; null only
     * in unit tests built through the legacy constructor, where
     * assign/delegate fail closed. */
    private final IdentityDirectory identityDirectory;

    public HubInstanceService(HubSupport support,
                              RuntimeService runtimeService,
                              HistoryService historyService,
                              TaskService taskService,
                              CmmnRuntimeService cmmnRuntimeService,
                              CmmnHistoryService cmmnHistoryService,
                              CmmnTaskService cmmnTaskService,
                              ContentQuery contentItems) {
        this(support, runtimeService, historyService, taskService,
                cmmnRuntimeService, cmmnHistoryService, cmmnTaskService,
                contentItems, null);
    }

    @Autowired
    public HubInstanceService(HubSupport support,
                              RuntimeService runtimeService,
                              HistoryService historyService,
                              TaskService taskService,
                              CmmnRuntimeService cmmnRuntimeService,
                              CmmnHistoryService cmmnHistoryService,
                              CmmnTaskService cmmnTaskService,
                              ContentQuery contentItems,
                              IdentityDirectory identityDirectory) {
        this.support = support;
        this.runtimeService = runtimeService;
        this.historyService = historyService;
        this.taskService = taskService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.cmmnHistoryService = cmmnHistoryService;
        this.cmmnTaskService = cmmnTaskService;
        this.contentItems = contentItems;
        this.identityDirectory = identityDirectory;
    }

    public record ListRequest(String type, String status,
                              String definitionKey, String query,
                              String from, String to,
                              int page, int perPage) {
    }

    public Map<String, Object> list(HeaderAccessService.Identity identity,
                                    ListRequest request) {
        String tenant = support.tenant(identity);
        String type = blank(request.type());
        if (type != null && !HubConstants.INSTANCE_TYPES.contains(type)) {
            throw HubException.invalid("Unknown instance type: " + type);
        }
        Instant from = support.parseBound(request.from(), false);
        Instant to = support.parseBound(request.to(), true);
        if (from != null && to != null && !from.isBefore(to)) {
            // Reversed range is a caller error, not an empty list
            // that looks like "no instances" (wave1b adv-6). The
            // to-bound is exclusive, so from == to is empty too.
            throw HubException.invalid("from must not be after to");
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        boolean truncated = false;
        if (type == null || HubConstants.TYPE_CASE.equals(type)) {
            var scanned = caseRows(tenant);
            rows.addAll(scanned.items());
            truncated |= scanned.truncated();
        }
        if (type == null || HubConstants.TYPE_PROCESS.equals(type)) {
            var scanned = processRows(tenant);
            rows.addAll(scanned.items());
            truncated |= scanned.truncated();
        }
        if (type == null || HubConstants.TYPE_TASK.equals(type)) {
            var scanned = taskRows(tenant);
            rows.addAll(scanned.items());
            truncated |= scanned.truncated();
        }
        String status = blank(request.status());
        if (status != null
                && !HubConstants.INSTANCE_STATUSES.contains(status)) {
            throw HubException.invalid("Unknown instance status: "
                    + status);
        }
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
        return support.page(rows, request.page(), request.perPage(),
                truncated, HubConstants.MERGE_CAP);
    }

    public Map<String, Object> detail(HeaderAccessService.Identity identity,
                                      String type, String id) {
        String tenant = support.tenant(identity);
        return switch (requireType(type)) {
            case HubConstants.TYPE_CASE -> caseDetail(tenant, id);
            case HubConstants.TYPE_PROCESS -> processDetail(tenant, id);
            default -> taskDetail(tenant, id);
        };
    }

    public Map<String, Object> action(HeaderAccessService.Identity identity,
                                      String type, String id, String action,
                                      String reason) {
        return action(identity, type, id, action, reason, null);
    }

    /**
     * Operator action; {@code assignee} is the target user for the
     * task-only assign/delegate verbs (ignored otherwise).
     */
    public Map<String, Object> action(HeaderAccessService.Identity identity,
                                      String type, String id, String action,
                                      String reason, String assignee) {
        String tenant = support.tenant(identity);
        String kind = requireType(type);
        String verb = blank(action);
        if (verb == null) {
            throw HubException.invalid("action is required");
        }
        if (!HubConstants.INSTANCE_ACTIONS.contains(verb)) {
            // Normalised audit only (instance.invalid, no scoped
            // subType): a caller-invented verb must not pollute the
            // scoped trail taxonomy or fake a lifecycle state.
            support.auditInvalidAction(identity, kind, verb);
            throw HubException.invalid("Unknown instance action");
        }
        String target = assignee == null || assignee.isBlank()
                ? null : assignee.trim();
        String detail = "type=" + kind
                + (HubConstants.TASK_ONLY_ACTIONS.contains(verb)
                        && target != null ? " assignee=" + target : "")
                + (reason == null || reason.isBlank() ? ""
                        : " reason=" + reason.trim());
        String[] scope = trailScope(tenant, kind, id);
        // Process terminate has no engine lifecycle event
        // (deleteProcessInstance dispatches no PROCESS_CANCELLED),
        // so the operator row itself carries the lifecycle
        // sub-type, symmetric with case terminated (wave1
        // regression). Case keeps the verb: its CASE_ENDED
        // lifecycle row already records terminated.
        String trailSubType = HubConstants.TYPE_PROCESS.equals(kind)
                && HubConstants.ACTION_TERMINATE.equals(verb)
                ? HubConstants.STATUS_TERMINATED : verb;
        return support.auditedScoped(identity, "instance." + verb,
                HubConstants.RES_INSTANCE, id, detail,
                scope[0], scope[1], scope[2], kind, trailSubType, () -> {
            switch (kind) {
                case HubConstants.TYPE_PROCESS ->
                        processAction(tenant, id, verb, reason);
                case HubConstants.TYPE_CASE ->
                        caseAction(tenant, id, verb, reason);
                default -> taskAction(tenant, id, verb, reason, target);
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("id", id);
            body.put("type", kind);
            body.put("action", verb);
            body.put("status", currentStatus(tenant, kind, id));
            if (HubConstants.TYPE_TASK.equals(kind)) {
                Task after = findTask(tenant, id);
                if (after != null) {
                    body.put("assignee", after.getAssignee());
                    body.put("owner", after.getOwner());
                    body.put("delegationState",
                            after.getDelegationState() == null ? null
                                    : after.getDelegationState().name());
                }
            }
            return body;
        });
    }

    /**
     * Add/change ({@code set}) or remove ({@code delete}) one variable
     * on a running case/process/task. Audited on the scoped trail.
     *
     * <p>Overwrite contract (wave1b adv-3, style guide 7.5): the
     * detail response carries a version token per variable
     * ({@code variableVersions}); a write echoes the token it read
     * as {@code expectedVersion} ({@code "absent"} when creating).
     * A stale token is a 409 telling the caller to reload, never a
     * silent overwrite. Creating a new variable needs no token;
     * overwriting or deleting an existing one without a token is
     * also a 409, so protection is not opt-in. The Hub UI always
     * sends the token from the detail it rendered.
     */
    public Map<String, Object> variable(
            HeaderAccessService.Identity identity, String type, String id,
            String action, String name, Object value,
            String expectedVersion) {
        String tenant = support.tenant(identity);
        String kind = requireType(type);
        String verb = blank(action);
        if (!"set".equals(verb) && !"delete".equals(verb)) {
            throw HubException.invalid(
                    "variable action must be set or delete");
        }
        if (name == null || name.isBlank()) {
            throw HubException.invalid("variable name is required");
        }
        if (name.trim().length() > HubConstants.MAX_VARIABLE_NAME) {
            throw HubException.invalid("variable name is too long");
        }
        if (name.trim().toLowerCase().startsWith("flowable")) {
            throw HubException.invalid(
                    "variable name must not start with flowable");
        }
        if ("set".equals(verb) && value != null
                && !(value instanceof String || value instanceof Number
                        || value instanceof Boolean)) {
            throw HubException.invalid(
                    "variable value must be text, number or boolean");
        }
        String variable = name.trim();
        String[] scope = trailScope(tenant, kind, id);
        return support.auditedScoped(identity, "variable." + verb,
                HubConstants.RES_INSTANCE, id,
                "type=" + kind + " variable=" + variable,
                scope[0], scope[1], scope[2], "variable", verb, () -> {
            // Response/effect invariants (style guide 7.2/7.3):
            // deleting a variable that does not exist is a 404,
            // never a fake SUCCESS; writing back the capped display
            // text of a long value is rejected instead of silently
            // dropping its tail.
            if ("delete".equals(verb)
                    && !localVariables(tenant, kind, id)
                            .containsKey(variable)) {
                throw HubException.notFound("Variable");
            }
            Map<String, Object> visible =
                    visibleVariables(tenant, kind, id);
            if ("set".equals(verb) && HubSupport.isTruncatedWriteBack(
                    visible.get(variable), value)) {
                throw new HubException(
                        HubConstants.ERR_VARIABLE_TRUNCATED, 400,
                        "Variable value is longer than the display"
                                + " limit; the truncated text cannot"
                                + " be saved back");
            }
            if (HubConstants.TYPE_PROCESS.equals(kind)) {
                ProcessInstance running =
                        requireRunningProcess(tenant, id);
                if (running.isSuspended()) {
                    throw new HubException(
                            HubConstants.ERR_INSTANCE_SUSPENDED, 400,
                            "Process instance is suspended;"
                                    + " activate it before changing"
                                    + " variables");
                }
            }
            requireVariableVersion(visible, variable,
                    expectedVersion);
            switch (kind) {
                case HubConstants.TYPE_CASE -> {
                    requireRunningCase(tenant, id);
                    if ("set".equals(verb)) {
                        cmmnRuntimeService.setVariable(id, variable,
                                value);
                    } else {
                        cmmnRuntimeService.removeVariable(id, variable);
                    }
                }
                case HubConstants.TYPE_PROCESS -> {
                    requireRunningProcess(tenant, id);
                    if ("set".equals(verb)) {
                        runtimeService.setVariable(id, variable, value);
                    } else {
                        runtimeService.removeVariable(id, variable);
                    }
                }
                default -> {
                    Task task = requireTask(tenant, id);
                    if ("set".equals(verb)) {
                        taskService.setVariable(task.getId(), variable,
                                value);
                    } else {
                        taskService.removeVariable(task.getId(),
                                variable);
                    }
                }
            }
            return detail(identity, kind, id);
        });
    }

    /** Stale-write guard: see the contract on {@link #variable}. */
    private void requireVariableVersion(Map<String, Object> visible,
                                        String variable,
                                        String expectedVersion) {
        boolean exists = visible.containsKey(variable);
        String current = exists
                ? support.variableVersion(visible.get(variable))
                : HubConstants.VARIABLE_ABSENT_VERSION;
        String expected = expectedVersion == null
                || expectedVersion.isBlank()
                        ? null : expectedVersion.trim();
        if (expected == null && !exists) {
            return;
        }
        if (!current.equals(expected)) {
            throw new HubException(
                    HubConstants.ERR_VARIABLE_CONFLICT, 409,
                    "Variable was changed by someone else;"
                            + " reload the instance and try again");
        }
    }

    /** Variables as the detail view shows them (task: merged with
     * the parent scope), for the truncated write-back guard. */
    private Map<String, Object> visibleVariables(String tenant,
                                                 String kind,
                                                 String id) {
        return switch (kind) {
            case HubConstants.TYPE_CASE -> {
                requireRunningCase(tenant, id);
                yield safe(() -> cmmnRuntimeService.getVariables(id));
            }
            case HubConstants.TYPE_PROCESS -> {
                requireRunningProcess(tenant, id);
                yield safe(() -> runtimeService.getVariables(id));
            }
            default -> {
                Task task = requireTask(tenant, id);
                yield safe(() -> taskService.getVariables(task.getId()));
            }
        };
    }

    /** Variables owned by this instance itself; delete only has an
     * effect on these, so existence is checked here. */
    private Map<String, Object> localVariables(String tenant,
                                               String kind, String id) {
        if (HubConstants.TYPE_TASK.equals(kind)) {
            Task task = requireTask(tenant, id);
            boolean cmmn = task.getProcessInstanceId() == null
                    && task.getScopeId() != null;
            return safe(() -> cmmn
                    ? cmmnTaskService.getVariablesLocal(task.getId())
                    : taskService.getVariablesLocal(task.getId()));
        }
        return visibleVariables(tenant, kind, id);
    }

    /**
     * Scoped-trail placement {scopeType, scopeId, subScopeId}: task
     * actions land on its case/process trail with the task id as
     * sub-scope, so they are retrievable both from the parent trail
     * and via {@code scopeType=task} (wave1b adversarial-1).
     */
    private String[] trailScope(String tenant, String kind, String id) {
        return switch (kind) {
            case HubConstants.TYPE_CASE ->
                    new String[] {"cmmn", id, null};
            case HubConstants.TYPE_PROCESS ->
                    new String[] {"bpmn", id, null};
            default -> {
                Task task = taskService.createTaskQuery()
                        .taskId(id).singleResult();
                // Tenant guard: another tenant's task must not leak
                // its case/process id into the caller's audit row.
                if (task != null && !support.matchesTenant(tenant,
                        task.getTenantId())) {
                    yield new String[] {"task", id, null};
                }
                if (task != null && task.getScopeId() != null) {
                    yield new String[] {"cmmn", task.getScopeId(), id};
                }
                if (task != null && task.getProcessInstanceId() != null) {
                    yield new String[] {"bpmn",
                            task.getProcessInstanceId(), id};
                }
                yield new String[] {"task", id, null};
            }
        };
    }

    public record BulkItem(String type, String id) {
    }

    static final int MAX_BULK = 100;

    /**
     * Bulk terminate/delete/suspend/activate over selected instances
     * (wave1b ui-4, same pattern as job bulk). Each item runs the
     * single-instance audited action; one failure does not stop the
     * rest and is reported per item.
     */
    public Map<String, Object> bulk(HeaderAccessService.Identity identity,
                                    String action, String reason,
                                    List<BulkItem> items) {
        String verb = blank(action);
        if (verb == null
                || !HubConstants.BULK_INSTANCE_ACTIONS.contains(verb)) {
            throw HubException.invalid(
                    "bulk action must be suspend, activate,"
                            + " terminate or delete");
        }
        if (items == null || items.isEmpty()) {
            throw HubException.invalid("items is required");
        }
        if (items.size() > MAX_BULK) {
            throw HubException.invalid(
                    "bulk is capped at " + MAX_BULK + " instances");
        }
        List<Map<String, Object>> results = new ArrayList<>();
        int succeeded = 0;
        for (BulkItem item : items) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("type", item.type());
            row.put("id", item.id());
            try {
                action(identity, item.type(), item.id(), verb, reason);
                row.put("ok", true);
                succeeded++;
            } catch (RuntimeException e) {
                row.put("ok", false);
                // Sanitised like the audit FAILURE detail: raw
                // engine/DB message text never reaches the caller
                // (scout-hub P0-4a).
                row.put("error", HubSupport.failureLabel(e));
                row.put("errorCode", HubSupport.failureCode(e));
            }
            results.add(row);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("action", verb);
        body.put("succeeded", succeeded);
        body.put("failed", results.size() - succeeded);
        body.put("results", results);
        return body;
    }

    /**
     * Full value of one variable on demand (wave1b runtime-3): the
     * detail view caps long text for display, this endpoint returns
     * it whole for investigation. Secret-named variables stay
     * masked; a missing variable/instance is 404.
     */
    public Map<String, Object> fullVariable(
            HeaderAccessService.Identity identity, String type, String id,
            String name) {
        String tenant = support.tenant(identity);
        String kind = requireType(type);
        if (name == null || name.isBlank()) {
            throw HubException.invalid("variable name is required");
        }
        String variable = name.trim();
        Map<String, Object> variables = rawVariables(tenant, kind, id);
        if (!variables.containsKey(variable)) {
            throw HubException.notFound("Variable");
        }
        Object value = variables.get(variable);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", variable);
        body.put("version", support.variableVersion(value));
        if (HubSupport.isSecretKey(variable)) {
            body.put("value", HubConstants.MASKED_VALUE);
            body.put("masked", true);
            return body;
        }
        body.put("masked", false);
        if (value instanceof byte[] bytes) {
            body.put("value", "<binary " + bytes.length + " bytes>");
        } else if (value instanceof Date date) {
            body.put("value", support.iso(date));
        } else if (value == null || value instanceof Number
                || value instanceof Boolean) {
            body.put("value", value);
        } else {
            String text = String.valueOf(value);
            body.put("value", text);
            body.put("length", text.length());
        }
        return body;
    }

    /** Variables from the same source the detail view uses
     * (running or historic), uncapped. */
    private Map<String, Object> rawVariables(String tenant, String kind,
                                             String id) {
        return switch (kind) {
            case HubConstants.TYPE_CASE -> {
                CaseInstance instance = findCase(tenant, id);
                HistoricCaseInstance historic = instance == null
                        ? findHistoricCase(tenant, id) : null;
                if (instance == null && historic == null) {
                    throw HubException.notFound("Case instance");
                }
                yield safe(() -> instance != null
                        ? cmmnRuntimeService.getVariables(id)
                        : historic.getCaseVariables());
            }
            case HubConstants.TYPE_PROCESS -> {
                ProcessInstance instance = findProcess(tenant, id);
                HistoricProcessInstance historic = instance == null
                        ? findHistoricProcess(tenant, id) : null;
                if (instance == null && historic == null) {
                    throw HubException.notFound("Process instance");
                }
                yield safe(() -> instance != null
                        ? runtimeService.getVariables(id)
                        : historic.getProcessVariables());
            }
            default -> {
                Task task = findTask(tenant, id);
                HistoricTaskInstance historic = task == null
                        ? findHistoricTask(tenant, id) : null;
                if (task == null && historic == null) {
                    throw HubException.notFound("Task");
                }
                boolean cmmn = (task != null ? task.getScopeType()
                        : historic.getScopeType()) != null
                        && (task != null ? task.getProcessInstanceId()
                                : historic.getProcessInstanceId()) == null;
                yield safe(() -> task == null
                        ? historic.getTaskLocalVariables()
                        : cmmn ? cmmnTaskService.getVariables(id)
                                : taskService.getVariables(id));
            }
        };
    }

    private void requireRunningCase(String tenant, String id) {
        CaseInstance instance = cmmnRuntimeService
                .createCaseInstanceQuery().caseInstanceId(id)
                .singleResult();
        if (instance == null
                || !support.matchesTenant(tenant,
                        instance.getTenantId())) {
            throw HubException.notFound("Case instance");
        }
    }

    private ProcessInstance requireRunningProcess(String tenant, String id) {
        ProcessInstance instance = runtimeService
                .createProcessInstanceQuery().processInstanceId(id)
                .singleResult();
        if (instance == null
                || !support.matchesTenant(tenant,
                        instance.getTenantId())) {
            throw HubException.notFound("Process instance");
        }
        return instance;
    }

    private Task requireTask(String tenant, String id) {
        Task task = taskService.createTaskQuery().taskId(id)
                .singleResult();
        if (task == null
                || !support.matchesTenant(tenant, task.getTenantId())) {
            throw HubException.notFound("Task");
        }
        return task;
    }

    /** Running counts for the Hub overview. Counts come from the
     * merge-cap scan, so {@code truncated} marks them as lower
     * bounds when any source hit the cap (scout-hub P0-1). */
    public Map<String, Object> counts(String tenant) {
        var caseScan = caseRows(tenant);
        var processScan = processRows(tenant);
        var taskScan = taskRows(tenant);
        long cases = caseScan.items().stream()
                .filter(r -> HubConstants.STATUS_RUNNING.equals(r.get("status")))
                .count();
        long processes = processScan.items().stream()
                .filter(r -> !HubConstants.STATUS_COMPLETED.equals(r.get("status"))
                        && !HubConstants.STATUS_TERMINATED.equals(r.get("status")))
                .count();
        long tasks = taskScan.items().stream()
                .filter(r -> !HubConstants.STATUS_COMPLETED.equals(r.get("status"))
                        && !HubConstants.STATUS_TERMINATED.equals(r.get("status")))
                .count();
        return support.map("cases", cases, "processes", processes,
                "tasks", tasks, "truncated",
                caseScan.truncated() || processScan.truncated()
                        || taskScan.truncated(),
                "scanLimit", HubConstants.MERGE_CAP);
    }

    // --- list rows -----------------------------------------------------

    private HubSupport.Capped<Map<String, Object>> caseRows(
            String tenant) {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        var query = cmmnRuntimeService.createCaseInstanceQuery();
        if (support.isDefaultTenant(tenant)) {
            query.caseInstanceWithoutTenantId();
        } else {
            query.caseInstanceTenantId(tenant);
        }
        var running = HubSupport.capped(query.orderByStartTime().desc()
                .listPage(0, HubConstants.MERGE_CAP + 1),
                HubConstants.MERGE_CAP);
        for (CaseInstance instance : running.items()) {
            byId.put(instance.getId(), caseRow(instance));
        }
        var historicQuery = cmmnHistoryService
                .createHistoricCaseInstanceQuery().finished();
        if (support.isDefaultTenant(tenant)) {
            historicQuery.caseInstanceWithoutTenantId();
        } else {
            historicQuery.caseInstanceTenantId(tenant);
        }
        var historic = HubSupport.capped(historicQuery
                .orderByStartTime().desc()
                .listPage(0, HubConstants.MERGE_CAP + 1),
                HubConstants.MERGE_CAP);
        for (HistoricCaseInstance instance : historic.items()) {
            byId.putIfAbsent(instance.getId(), historicCaseRow(instance));
        }
        return new HubSupport.Capped<>(new ArrayList<>(byId.values()),
                running.truncated() || historic.truncated());
    }

    private HubSupport.Capped<Map<String, Object>> processRows(
            String tenant) {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        var query = runtimeService.createProcessInstanceQuery();
        if (support.isDefaultTenant(tenant)) {
            query.processInstanceWithoutTenantId();
        } else {
            query.processInstanceTenantId(tenant);
        }
        var running = HubSupport.capped(query.orderByStartTime().desc()
                .listPage(0, HubConstants.MERGE_CAP + 1),
                HubConstants.MERGE_CAP);
        for (ProcessInstance instance : running.items()) {
            byId.put(instance.getId(), processRow(instance));
        }
        var historicQuery = historyService
                .createHistoricProcessInstanceQuery().finished();
        if (support.isDefaultTenant(tenant)) {
            historicQuery.processInstanceWithoutTenantId();
        } else {
            historicQuery.processInstanceTenantId(tenant);
        }
        var historic = HubSupport.capped(historicQuery
                .orderByProcessInstanceStartTime().desc()
                .listPage(0, HubConstants.MERGE_CAP + 1),
                HubConstants.MERGE_CAP);
        for (HistoricProcessInstance instance : historic.items()) {
            byId.putIfAbsent(instance.getId(),
                    historicProcessRow(instance));
        }
        return new HubSupport.Capped<>(new ArrayList<>(byId.values()),
                running.truncated() || historic.truncated());
    }

    private HubSupport.Capped<Map<String, Object>> taskRows(
            String tenant) {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        boolean truncated = false;
        var bpmnRunning = tenantTasks(tenant, true);
        truncated |= bpmnRunning.truncated();
        for (Task task : bpmnRunning.items()) {
            byId.put(task.getId(), taskRow(task));
        }
        var cmmnRunning = tenantTasks(tenant, false);
        truncated |= cmmnRunning.truncated();
        for (Task task : cmmnRunning.items()) {
            byId.putIfAbsent(task.getId(), taskRow(task));
        }
        var bpmnHistoric = historicTasks(tenant, true);
        truncated |= bpmnHistoric.truncated();
        for (HistoricTaskInstance task : bpmnHistoric.items()) {
            byId.putIfAbsent(task.getId(), historicTaskRow(task));
        }
        var cmmnHistoric = historicTasks(tenant, false);
        truncated |= cmmnHistoric.truncated();
        for (HistoricTaskInstance task : cmmnHistoric.items()) {
            byId.putIfAbsent(task.getId(), historicTaskRow(task));
        }
        return new HubSupport.Capped<>(new ArrayList<>(byId.values()),
                truncated);
    }

    private HubSupport.Capped<Task> tenantTasks(String tenant,
                                                boolean bpmn) {
        var query = bpmn ? taskService.createTaskQuery()
                : cmmnTaskService.createTaskQuery();
        if (support.isDefaultTenant(tenant)) {
            query.taskWithoutTenantId();
        } else {
            query.taskTenantId(tenant);
        }
        return HubSupport.capped(query.orderByTaskCreateTime().desc()
                .listPage(0, HubConstants.MERGE_CAP + 1),
                HubConstants.MERGE_CAP);
    }

    private HubSupport.Capped<HistoricTaskInstance> historicTasks(
            String tenant, boolean bpmn) {
        var query = bpmn ? historyService.createHistoricTaskInstanceQuery()
                : cmmnHistoryService.createHistoricTaskInstanceQuery();
        query.finished();
        if (support.isDefaultTenant(tenant)) {
            query.taskWithoutTenantId();
        } else {
            query.taskTenantId(tenant);
        }
        return HubSupport.capped(query
                .orderByHistoricTaskInstanceStartTime().desc()
                .listPage(0, HubConstants.MERGE_CAP + 1),
                HubConstants.MERGE_CAP);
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
                "owner", task.getOwner(), "delegationState",
                task.getDelegationState() == null ? null
                        : task.getDelegationState().name(),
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
        body.put("truncatedVariables",
                support.truncatedVariableNames(variables));
        body.put("variableVersions",
                support.variableVersions(variables));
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
        body.put("documents", documents(tenant, id, null,
                relatedTaskIds(id, false)));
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
        body.put("truncatedVariables",
                support.truncatedVariableNames(variables));
        body.put("variableVersions",
                support.variableVersions(variables));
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
        body.put("documents", documents(tenant, id, id,
                relatedTaskIds(id, true)));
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
        body.put("truncatedVariables",
                support.truncatedVariableNames(variables));
        body.put("variableVersions",
                support.variableVersions(variables));
        body.put("currentActivities", List.of());
        body.put("activities", List.of());
        body.put("history", List.of());
        body.put("tasks", List.of());
        body.put("documents", documents(tenant, null, null,
                List.of(id)));
        body.put("canSuspend", false);
        return body;
    }

    private List<Map<String, Object>> relatedTasks(String tenant,
                                                   String parentId) {
        return taskRows(tenant).items().stream()
                .filter(row -> parentId.equals(row.get("parentId")))
                .toList();
    }

    /** Task ids (running + historic) belonging to a case/process,
     * so documents uploaded onto its tasks show on the instance
     * detail even after the task/case completed. */
    private List<String> relatedTaskIds(String parentId, boolean bpmn) {
        try {
            var query = bpmn
                    ? historyService.createHistoricTaskInstanceQuery()
                            .processInstanceId(parentId)
                    : cmmnHistoryService.createHistoricTaskInstanceQuery()
                            .caseInstanceId(parentId);
            return query.listPage(0, HubConstants.MERGE_CAP).stream()
                    .map(HistoricTaskInstance::getId).toList();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private List<Map<String, Object>> documents(String tenant, String scopeId,
                                                String processInstanceId,
                                                List<String> taskIds) {
        Map<String, ContentQuery.Item> byId = new LinkedHashMap<>();
        if (scopeId != null) {
            contentItems.byTenantAndScopeId(tenant, scopeId)
                    .forEach(item -> byId.put(item.id(), item));
        }
        if (processInstanceId != null) {
            contentItems.byTenantAndProcessInstanceId(tenant,
                    processInstanceId)
                    .forEach(item -> byId.put(item.id(), item));
        }
        if (taskIds != null && !taskIds.isEmpty()) {
            contentItems.byTenantAndTaskIdIn(tenant, taskIds)
                    .forEach(item -> byId.put(item.id(), item));
        }
        // Latest version per chain, files only.
        Map<String, ContentQuery.Item> latest = new LinkedHashMap<>();
        for (ContentQuery.Item item : byId.values()) {
            if (item.folder()) {
                continue;
            }
            String chain = item.versionParentId() == null
                    ? item.id() : item.versionParentId();
            latest.merge(chain, item, (a, b) -> a.version() >= b.version()
                    ? a : b);
        }
        return latest.values().stream()
                .sorted(Comparator.comparing(ContentQuery.Item::name,
                        String.CASE_INSENSITIVE_ORDER))
                .map(item -> support.map("id", item.id(),
                        "name", item.name(), "mimeType", item.mimeType(),
                        "size", item.size(), "version", item.version(),
                        "scopeType", item.scopeType(),
                        "createdBy", item.createdBy(),
                        "createdAt", support.iso(item.createdAt())))
                .toList();
    }

    // --- actions -------------------------------------------------------

    private void processAction(String tenant, String id, String verb,
                               String reason) {
        if (HubConstants.TASK_ONLY_ACTIONS.contains(verb)) {
            throw HubException.invalid(
                    "Only task instances can be assigned"
                            + " or delegated");
        }
        ProcessInstance instance = findProcess(tenant, id);
        if (instance == null) {
            if (findHistoricProcess(tenant, id) != null) {
                // Delete permanently removes a finished process too
                // (docs: Delete instance), symmetric with case;
                // terminate/suspend of a finished one stays 409.
                if (HubConstants.ACTION_DELETE.equals(verb)) {
                    historyService.deleteHistoricProcessInstance(id);
                    return;
                }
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
            case HubConstants.ACTION_TERMINATE ->
                    runtimeService.deleteProcessInstance(id,
                            reasonText(reason, "hub " + verb));
            case HubConstants.ACTION_DELETE -> {
                // Terminate keeps history; delete removes it too, so
                // detail/list answer 404 afterwards like case delete.
                runtimeService.deleteProcessInstance(id,
                        reasonText(reason, "hub " + verb));
                historyService.deleteHistoricProcessInstance(id);
            }
            case HubConstants.ACTION_ASSIGN,
                    HubConstants.ACTION_UNASSIGN,
                    HubConstants.ACTION_DELEGATE ->
                    throw HubException.invalid(
                            "Only task instances can be assigned"
                                    + " or delegated");
            default -> throw HubException.invalid(
                    "Unknown process action: " + verb);
        }
    }

    private void caseAction(String tenant, String id, String verb,
                            String reason) {
        if (HubConstants.TASK_ONLY_ACTIONS.contains(verb)) {
            throw HubException.invalid(
                    "Only task instances can be assigned"
                            + " or delegated");
        }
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
            case HubConstants.ACTION_ASSIGN,
                    HubConstants.ACTION_UNASSIGN,
                    HubConstants.ACTION_DELEGATE ->
                    throw HubException.invalid(
                            "Only task instances can be assigned"
                                    + " or delegated");
            default -> throw HubException.invalid(
                    "Unknown case action: " + verb);
        }
    }

    private void taskAction(String tenant, String id, String verb,
                            String reason, String assignee) {
        Task task = findTask(tenant, id);
        if (task == null) {
            HistoricTaskInstance historic = findHistoricTask(tenant, id);
            if (historic != null) {
                if (HubConstants.ACTION_DELETE.equals(verb)) {
                    if (historic.getProcessInstanceId() == null
                            && historic.getScopeId() != null) {
                        cmmnHistoryService.deleteHistoricTaskInstance(id);
                    } else {
                        historyService.deleteHistoricTaskInstance(id);
                    }
                    return;
                }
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
            case HubConstants.ACTION_ASSIGN ->
                    assignTask(tenant, task, assignee);
            case HubConstants.ACTION_UNASSIGN -> unassignTask(task);
            case HubConstants.ACTION_DELEGATE ->
                    delegateTask(tenant, task, assignee, reason);
            default -> throw HubException.invalid(
                    "Unknown task action: " + verb);
        }
    }

    /**
     * Operator reassign (scout-hub P0-2): hands the task to another
     * known user of the tenant outright. A pending delegation is
     * cleared with it, so the new assignee completing the task does
     * not silently resolve it back to the old owner (same rule as
     * Work reassign). Assigning to the current assignee is a 409,
     * like suspending an already suspended instance.
     */
    private void assignTask(String tenant, Task task, String assignee) {
        String target = requireKnownUser(tenant, assignee);
        if (target.equals(task.getAssignee())) {
            throw HubException.conflict(
                    "Task is already assigned to " + target);
        }
        taskService.setAssignee(task.getId(), target);
        clearDelegation(task.getId());
    }

    /** Return the task to the unassigned pool, delegation cleared. */
    private void unassignTask(Task task) {
        if (task.getAssignee() == null
                || task.getAssignee().isBlank()) {
            throw HubException.conflict("Task is not assigned");
        }
        taskService.setAssignee(task.getId(), null);
        clearDelegation(task.getId());
    }

    /**
     * Operator delegate: the current assignee stays owner and the
     * task returns to them on resolve. Reason is required so the
     * audit row explains why an operator intervened. Delegating an
     * unassigned task (no owner to return to) or to the current
     * assignee is a 409, never a parked PENDING delegation.
     */
    private void delegateTask(String tenant, Task task, String assignee,
                              String reason) {
        if (reason == null || reason.isBlank()) {
            throw HubException.invalid(
                    "Delegating a task requires a reason");
        }
        String target = requireKnownUser(tenant, assignee);
        if (task.getAssignee() == null
                || task.getAssignee().isBlank()) {
            throw HubException.conflict(
                    "Task is not assigned; assign it before"
                            + " delegating");
        }
        if (target.equals(task.getAssignee())) {
            throw HubException.conflict(
                    "Task is already assigned to " + target
                            + "; choose another person to delegate to");
        }
        taskService.delegateTask(task.getId(), target);
    }

    /** Only a delegated task loses its owner on reassign/unassign:
     * an adhoc task's owner is its creator and survives (Work rule). */
    private void clearDelegation(String taskId) {
        Task current = taskService.createTaskQuery().taskId(taskId)
                .singleResult();
        if (current != null && current.getDelegationState() != null) {
            current.setDelegationState(null);
            current.setOwner(null);
            taskService.saveTask(current);
        }
    }

    /**
     * Assign/delegate target must be a known, active directory user
     * of the caller's tenant (fail-closed: an empty directory knows
     * nobody, so a ghost assignee is a 400, never a task assigned
     * to a user who can never see it).
     */
    private String requireKnownUser(String tenant, String assignee) {
        String target = assignee == null ? "" : assignee.trim();
        if (target.isBlank()) {
            throw HubException.invalid("assignee is required");
        }
        if (identityDirectory == null) {
            throw HubException.invalid(
                    "Assignee cannot be verified for this tenant");
        }
        Object items = identityDirectory.users(tenant).get("items");
        if (items instanceof List<?> users) {
            for (Object entry : users) {
                if (entry instanceof Map<?, ?> user
                        && target.equals(user.get("id"))
                        && !Boolean.FALSE.equals(user.get("active"))) {
                    return target;
                }
            }
        }
        throw HubException.invalid(
                "User " + target + " does not exist in this tenant");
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
                .includeCaseVariables().singleResult();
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
                .includeProcessVariables().singleResult();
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
                .createHistoricTaskInstanceQuery().taskId(id)
                .includeTaskLocalVariables().singleResult();
        if (task == null) {
            task = cmmnHistoryService.createHistoricTaskInstanceQuery()
                    .taskId(id).includeTaskLocalVariables()
                    .singleResult();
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
