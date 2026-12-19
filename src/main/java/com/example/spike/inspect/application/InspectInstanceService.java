package com.example.spike.inspect.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.example.spike.form.application.FormAccessControl;
import com.example.spike.inspect.domain.InspectConstants;
import com.example.spike.inspect.domain.InspectException;
import com.example.spike.inspect.infrastructure.persistence.InspectBreakpointEntity;
import com.example.spike.inspect.infrastructure.persistence.InspectBreakpointRepository;
import com.example.spike.platform.audit.AuditDefaults;
import com.example.spike.platform.audit.UnifiedAuditService;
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
import org.flowable.cmmn.model.PlanItemDefinition;
import org.flowable.cmmn.model.Stage;
import org.flowable.engine.HistoryService;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.history.HistoricActivityInstance;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.runtime.Execution;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.job.api.Job;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
    private final UnifiedAuditService audit;

    public InspectInstanceService(RuntimeService runtimeService,
            HistoryService historyService,
            RepositoryService repositoryService,
            ManagementService managementService,
            CmmnRuntimeService cmmnRuntimeService,
            CmmnHistoryService cmmnHistoryService,
            CmmnRepositoryService cmmnRepositoryService,
            CmmnManagementService cmmnManagementService,
            InspectBreakpointRepository breakpoints,
            UnifiedAuditService audit) {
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
    }

    // --- list ------------------------------------------------------

    public Map<String, Object> list(FormAccessControl.Identity identity,
                                    String type, String query) {
        String tenant = identity.effectiveTenant();
        if (type != null && !type.isBlank()
                && !InspectConstants.TYPES.contains(type)) {
            throw InspectException.invalid("Unknown type: " + type);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        if (type == null || type.isBlank()
                || InspectConstants.TYPE_CASE.equals(type)) {
            rows.addAll(caseRows(tenant));
        }
        if (type == null || type.isBlank()
                || InspectConstants.TYPE_PROCESS.equals(type)) {
            rows.addAll(processRows(tenant));
        }
        if (query != null && !query.isBlank()) {
            String needle = query.toLowerCase();
            rows.removeIf(row -> !String.valueOf(row.values())
                    .toLowerCase().contains(needle));
        }
        rows.sort(Comparator.comparing(
                (Map<String, Object> row) -> str(row.get("startTime")),
                Comparator.nullsLast(Comparator.naturalOrder()))
                .reversed());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", rows.size() > InspectConstants.MAX_ROWS
                ? rows.subList(0, InspectConstants.MAX_ROWS) : rows);
        body.put("total", rows.size());
        return body;
    }

    private List<Map<String, Object>> caseRows(String tenant) {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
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
        for (CaseInstance instance : running.orderByStartTime().desc()
                .listPage(0, InspectConstants.MAX_ROWS)) {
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
        for (HistoricCaseInstance instance : historic.orderByStartTime()
                .desc().listPage(0, InspectConstants.MAX_ROWS)) {
            byId.putIfAbsent(instance.getId(), map(
                    "id", instance.getId(), "type", InspectConstants.TYPE_CASE,
                    "name", first(instance.getName(),
                            instance.getCaseDefinitionName(),
                            instance.getCaseDefinitionKey()),
                    "definitionKey", instance.getCaseDefinitionKey(),
                    "businessKey", instance.getBusinessKey(),
                    "status", instance.getEndTime() == null
                            ? InspectConstants.STATUS_RUNNING
                            : InspectConstants.STATUS_COMPLETED,
                    "state", instance.getState(),
                    "startTime", iso(instance.getStartTime()),
                    "endTime", iso(instance.getEndTime())));
        }
        }
        return new ArrayList<>(byId.values());
    }

    private List<Map<String, Object>> processRows(String tenant) {
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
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
        for (ProcessInstance instance : running.orderByStartTime().desc()
                .listPage(0, InspectConstants.MAX_ROWS)) {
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
        for (HistoricProcessInstance instance : historic.orderByProcessInstanceStartTime()
                .desc().listPage(0, InspectConstants.MAX_ROWS)) {
            byId.putIfAbsent(instance.getId(), map(
                    "id", instance.getId(),
                    "type", InspectConstants.TYPE_PROCESS,
                    "name", first(instance.getName(),
                            instance.getProcessDefinitionName(),
                            instance.getProcessDefinitionKey()),
                    "definitionKey", instance.getProcessDefinitionKey(),
                    "businessKey", instance.getBusinessKey(),
                    "status", instance.getEndTime() == null
                            ? InspectConstants.STATUS_RUNNING
                            : InspectConstants.STATUS_COMPLETED,
                    "state", instance.getState(),
                    "startTime", iso(instance.getStartTime()),
                    "endTime", iso(instance.getEndTime())));
        }
        }
        return new ArrayList<>(byId.values());
    }

    // --- detail ----------------------------------------------------

    public Map<String, Object> detail(FormAccessControl.Identity identity,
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
        List<String> current = new ArrayList<>();
        List<Map<String, Object>> tree = new ArrayList<>();
        if (instance != null) {
            for (Execution execution : runtimeService
                    .createExecutionQuery().processInstanceId(id).list()) {
                List<String> activities = runtimeService
                        .getActiveActivityIds(execution.getId());
                current.addAll(activities);
                tree.add(map("id", execution.getId(),
                        "parentId", execution.getParentId(),
                        "activityIds", activities,
                        "ended", execution.isEnded(),
                        "suspended", execution.isSuspended()));
            }
        }
        Set<String> completed = new LinkedHashSet<>();
        List<Map<String, Object>> timeline = new ArrayList<>();
        for (HistoricActivityInstance activity : historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(id).orderByHistoricActivityInstanceStartTime()
                .asc().list()) {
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
                instance == null ? InspectConstants.STATUS_COMPLETED
                        : instance.isSuspended()
                                ? InspectConstants.STATUS_SUSPENDED
                                : InspectConstants.STATUS_RUNNING,
                instance != null ? instance.getBusinessKey()
                        : historic.getBusinessKey(),
                instance != null ? instance.getStartTime()
                        : historic.getStartTime(),
                historic == null ? null : historic.getEndTime());
        body.put("currentActivities", current);
        body.put("executionTree", tree);
        body.put("diagram", bpmnDiagram(definitionId, current, completed));
        body.put("variables", variables(instance == null ? Map.of()
                : runtimeService.getVariables(id), historicVariables(id)));
        body.put("jobs", jobs(id, false));
        body.put("timeline", withAudit(tenant, id, timeline));
        body.put("breakpoints", breakpointViews(tenant,
                InspectConstants.TYPE_PROCESS, id, current));
        body.put("canPause", instance != null && !instance.isSuspended());
        body.put("canResume", instance != null && instance.isSuspended());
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
        List<String> current = new ArrayList<>();
        List<Map<String, Object>> tree = new ArrayList<>();
        if (instance != null) {
            for (PlanItemInstance planItem : cmmnRuntimeService
                    .createPlanItemInstanceQuery().caseInstanceId(id)
                    .list()) {
                if ("active".equalsIgnoreCase(planItem.getState())
                        || "enabled".equalsIgnoreCase(planItem.getState())) {
                    current.add(planItem.getPlanItemDefinitionId());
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
        for (HistoricPlanItemInstance planItem : cmmnHistoryService
                .createHistoricPlanItemInstanceQuery().planItemInstanceCaseInstanceId(id)
                .orderByCreateTime().asc().list()) {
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
                instance == null ? InspectConstants.STATUS_COMPLETED
                        : InspectConstants.STATUS_RUNNING,
                instance != null ? instance.getBusinessKey()
                        : historic.getBusinessKey(),
                instance != null ? instance.getStartTime()
                        : historic.getStartTime(),
                historic == null ? null : historic.getEndTime());
        body.put("currentActivities", current);
        body.put("executionTree", tree);
        body.put("diagram", cmmnDiagram(definitionId, current, completed));
        body.put("variables", variables(instance == null ? Map.of()
                : cmmnRuntimeService.getVariables(id), Map.of()));
        body.put("jobs", jobs(id, true));
        body.put("timeline", withAudit(tenant, id, timeline));
        body.put("breakpoints", breakpointViews(tenant,
                InspectConstants.TYPE_CASE, id, current));
        // Engine cannot suspend a case: pause stays unavailable.
        body.put("canPause", false);
        body.put("canResume", false);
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

    private List<Map<String, Object>> bpmnDiagram(String definitionId,
            List<String> current, Set<String> completed) {
        List<Map<String, Object>> elements = new ArrayList<>();
        if (definitionId == null) {
            return elements;
        }
        BpmnModel model = repositoryService.getBpmnModel(definitionId);
        if (model == null || model.getMainProcess() == null) {
            return elements;
        }
        for (FlowElement element : model.getMainProcess()
                .getFlowElements()) {
            if (element instanceof SequenceFlow) {
                continue;
            }
            GraphicInfo info = model.getGraphicInfo(element.getId());
            elements.add(diagramElement(element.getId(), element.getName(),
                    element.getClass().getSimpleName(), info, current,
                    completed));
        }
        return elements;
    }

    private List<Map<String, Object>> cmmnDiagram(String definitionId,
            List<String> current, Set<String> completed) {
        List<Map<String, Object>> elements = new ArrayList<>();
        if (definitionId == null) {
            return elements;
        }
        CmmnModel model = cmmnRepositoryService.getCmmnModel(definitionId);
        if (model == null || model.getPrimaryCase() == null) {
            return elements;
        }
        Case primary = model.getPrimaryCase();
        if (primary.getPlanModel() != null) {
            collectStage(primary.getPlanModel(), model, current,
                    completed, elements);
        }
        return elements;
    }

    private void collectStage(Stage stage, CmmnModel model,
            List<String> current, Set<String> completed,
            List<Map<String, Object>> elements) {
        elements.add(diagramElement(stage.getId(), stage.getName(),
                "Stage", model.getGraphicInfo(stage.getId()), current,
                completed));
        if (stage.getPlanItemDefinitions() == null) {
            return;
        }
        for (PlanItemDefinition definition : stage
                .getPlanItemDefinitions()) {
            if (definition instanceof Stage nested) {
                collectStage(nested, model, current, completed, elements);
            } else {
                elements.add(diagramElement(definition.getId(),
                        definition.getName(),
                        definition.getClass().getSimpleName(),
                        model.getGraphicInfo(definition.getId()), current,
                        completed));
            }
        }
    }

    private Map<String, Object> diagramElement(String id, String name,
            String type, org.flowable.cmmn.model.GraphicInfo info,
            List<String> current, Set<String> completed) {
        return diagramElement(id, name, type,
                info == null ? null : info.getX(),
                info == null ? null : info.getY(),
                info == null ? null : info.getWidth(),
                info == null ? null : info.getHeight(), current, completed);
    }

    private Map<String, Object> diagramElement(String id, String name,
            String type, GraphicInfo info, List<String> current,
            Set<String> completed) {
        return diagramElement(id, name, type,
                info == null ? null : info.getX(),
                info == null ? null : info.getY(),
                info == null ? null : info.getWidth(),
                info == null ? null : info.getHeight(), current, completed);
    }

    private Map<String, Object> diagramElement(String id, String name,
            String type, Double x, Double y, Double width, Double height,
            List<String> current, Set<String> completed) {
        String state = current.contains(id) ? "current"
                : completed.contains(id) ? "completed" : "pending";
        return map("id", id, "name", first(name, id), "elementType", type,
                "state", state,
                "x", x, "y", y, "width", width, "height", height);
    }

    // --- variables / trigger / step --------------------------------

    public Map<String, Object> setVariable(
            FormAccessControl.Identity identity, String type, String id,
            String name, Object value) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        if (name == null || name.isBlank()) {
            throw InspectException.invalid("name is required");
        }
        requireRunning(tenant, type, id);
        Object before = InspectConstants.TYPE_CASE.equals(type)
                ? cmmnRuntimeService.getVariable(id, name)
                : runtimeService.getVariable(id, name);
        if (InspectConstants.TYPE_CASE.equals(type)) {
            cmmnRuntimeService.setVariable(id, name, value);
        } else {
            runtimeService.setVariable(id, name, value);
        }
        audit.record(tenant, AuditDefaults.INSPECT, "variable.set",
                identity.userId(), InspectConstants.RES_INSTANCE, id,
                AuditDefaults.SUCCESS,
                "type=" + type + " variable=" + name + " before="
                        + truncate(before) + " after=" + truncate(value));
        return detail(identity, type, id);
    }

    public Map<String, Object> trigger(
            FormAccessControl.Identity identity, String type, String id,
            String kind, String name, String executionId,
            Map<String, Object> variables) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        if (kind == null
                || !InspectConstants.TRIGGER_KINDS.contains(kind)) {
            throw InspectException.invalid("Unknown trigger kind: " + kind);
        }
        requireRunning(tenant, type, id);
        Map<String, Object> vars = variables == null ? Map.of() : variables;
        try {
            switch (kind) {
                case InspectConstants.TRIGGER_TIMER -> triggerTimer(type, id);
                case InspectConstants.TRIGGER_WAIT -> triggerWait(type, id,
                        executionId, vars);
                case InspectConstants.TRIGGER_SIGNAL -> {
                    requireName(name, kind);
                    if (InspectConstants.TYPE_CASE.equals(type)) {
                        throw InspectException.unsupported(
                                "Signal trigger is BPMN-only in the OSS engine");
                    }
                    runtimeService.signalEventReceived(name,
                            requireExecution(id, executionId), vars);
                }
                case InspectConstants.TRIGGER_MESSAGE -> {
                    requireName(name, kind);
                    if (InspectConstants.TYPE_CASE.equals(type)) {
                        throw InspectException.unsupported(
                                "Message trigger is BPMN-only in the OSS engine");
                    }
                    runtimeService.messageEventReceived(name,
                            requireExecution(id, executionId), vars);
                }
                default -> throw InspectException.invalid(kind);
            }
        } catch (InspectException e) {
            throw e;
        } catch (RuntimeException e) {
            throw InspectException.conflict(
                    "Trigger failed: " + e.getMessage());
        }
        audit.record(tenant, AuditDefaults.INSPECT, "trigger." + kind,
                identity.userId(), InspectConstants.RES_INSTANCE, id,
                AuditDefaults.SUCCESS,
                "type=" + type + (name == null ? "" : " name=" + name));
        return detail(identity, type, id);
    }

    private void triggerTimer(String type, String id) {
        List<Job> timers = InspectConstants.TYPE_CASE.equals(type)
                ? cmmnManagementService.createTimerJobQuery()
                        .caseInstanceId(id).list()
                : managementService.createTimerJobQuery()
                        .processInstanceId(id).list();
        if (timers.isEmpty()) {
            throw InspectException.conflict("No timer job on instance");
        }
        Job timer = timers.get(0);
        if (InspectConstants.TYPE_CASE.equals(type)) {
            cmmnManagementService.moveTimerToExecutableJob(timer.getId());
            cmmnManagementService.executeJob(timer.getId());
        } else {
            managementService.moveTimerToExecutableJob(timer.getId());
            managementService.executeJob(timer.getId());
        }
    }

    private void triggerWait(String type, String id, String executionId,
                             Map<String, Object> vars) {
        if (InspectConstants.TYPE_CASE.equals(type)) {
            // Manual activation of an enabled plan item.
            List<PlanItemInstance> enabled = cmmnRuntimeService
                    .createPlanItemInstanceQuery().caseInstanceId(id)
                    .planItemInstanceStateEnabled().list();
            PlanItemInstance target = enabled.stream()
                    .filter(p -> executionId == null
                            || executionId.equals(p.getId())
                            || executionId.equals(
                                    p.getPlanItemDefinitionId()))
                    .findFirst().orElseThrow(() -> InspectException
                            .conflict("No enabled plan item to trigger"));
            cmmnRuntimeService.triggerPlanItemInstance(target.getId());
            return;
        }
        runtimeService.trigger(requireExecution(id, executionId), vars);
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
        List<Execution> executions = runtimeService
                .createExecutionQuery().processInstanceId(processInstanceId)
                .list();
        return executions.stream()
                .filter(e -> e.getParentId() != null)
                .map(Execution::getId).findFirst()
                .orElseThrow(() -> InspectException
                        .conflict("No waiting execution to trigger"));
    }

    public Map<String, Object> step(FormAccessControl.Identity identity,
            String type, String id, String action) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        if (action == null
                || !InspectConstants.STEP_ACTIONS.contains(action)) {
            throw InspectException.invalid("Unknown step action: " + action);
        }
        requireRunning(tenant, type, id);
        boolean isCase = InspectConstants.TYPE_CASE.equals(type);
        try {
            switch (action) {
                case InspectConstants.STEP_PAUSE -> {
                    if (isCase) {
                        throw InspectException.unsupported(
                                "OSS engine cannot suspend a case instance");
                    }
                    runtimeService.suspendProcessInstanceById(id);
                }
                case InspectConstants.STEP_RESUME -> {
                    if (isCase) {
                        throw InspectException.unsupported(
                                "OSS engine cannot suspend a case instance");
                    }
                    runtimeService.activateProcessInstanceById(id);
                }
                case InspectConstants.STEP_JOB -> stepJob(type, id);
                default -> throw InspectException.invalid(action);
            }
        } catch (InspectException e) {
            throw e;
        } catch (RuntimeException e) {
            throw InspectException.conflict("Step failed: " + e.getMessage());
        }
        audit.record(tenant, AuditDefaults.INSPECT, "step." + action,
                identity.userId(), InspectConstants.RES_INSTANCE, id,
                AuditDefaults.SUCCESS, "type=" + type);
        return detail(identity, type, id);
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
            triggerTimer(type, id);
        } finally {
            if (wasSuspended && runtimeService
                    .createProcessInstanceQuery().processInstanceId(id)
                    .count() > 0) {
                runtimeService.suspendProcessInstanceById(id);
            }
        }
    }

    // --- breakpoints ------------------------------------------------

    @Transactional
    public Map<String, Object> addBreakpoint(
            FormAccessControl.Identity identity, String type, String id,
            String activityId) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        if (activityId == null || activityId.isBlank()) {
            throw InspectException.invalid("activityId is required");
        }
        requireRunning(tenant, type, id);
        breakpoints.findByTenantIdAndScopeTypeAndScopeIdAndActivityId(
                tenant, type, id, activityId).orElseGet(() -> breakpoints
                        .save(new InspectBreakpointEntity(
                                UUID.randomUUID().toString(), tenant, type,
                                id, activityId, identity.userId(),
                                Instant.now())));
        // Pause at the activity when it is already current and the
        // engine can pause (process only); otherwise the definition
        // arms a hit report when execution reaches it.
        Map<String, Object> detail = detail(identity, type, id);
        @SuppressWarnings("unchecked")
        List<String> current = (List<String>) detail
                .get("currentActivities");
        if (InspectConstants.TYPE_PROCESS.equals(type)
                && current.contains(activityId)
                && Boolean.TRUE.equals(detail.get("canPause"))) {
            runtimeService.suspendProcessInstanceById(id);
            detail = detail(identity, type, id);
        }
        audit.record(tenant, AuditDefaults.INSPECT, "breakpoint.add",
                identity.userId(), InspectConstants.RES_INSTANCE, id,
                AuditDefaults.SUCCESS,
                "type=" + type + " activity=" + activityId);
        return detail;
    }

    @Transactional
    public Map<String, Object> removeBreakpoint(
            FormAccessControl.Identity identity, String type, String id,
            String activityId) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        breakpoints.deleteByTenantIdAndScopeTypeAndScopeIdAndActivityId(
                tenant, type, id, activityId);
        audit.record(tenant, AuditDefaults.INSPECT, "breakpoint.remove",
                identity.userId(), InspectConstants.RES_INSTANCE, id,
                AuditDefaults.SUCCESS,
                "type=" + type + " activity=" + activityId);
        return detail(identity, type, id);
    }

    private List<Map<String, Object>> breakpointViews(String tenant,
            String type, String id, List<String> current) {
        List<Map<String, Object>> views = new ArrayList<>();
        for (InspectBreakpointEntity breakpoint : breakpoints
                .findByTenantIdAndScopeTypeAndScopeId(tenant, type, id)) {
            views.add(map("activityId", breakpoint.getActivityId(),
                    "hit", current.contains(breakpoint.getActivityId()),
                    "createdBy", breakpoint.getCreatedBy(),
                    "createdAt", String.valueOf(breakpoint.getCreatedAt())));
        }
        return views;
    }

    /** Delete a test-run instance (cleanup), audited. */
    public Map<String, Object> deleteTestInstance(
            FormAccessControl.Identity identity, String type, String id) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        requireRunning(tenant, type, id);
        Object marker = InspectConstants.TYPE_CASE.equals(type)
                ? cmmnRuntimeService.getVariable(id,
                        InspectConstants.TEST_MARKER_VARIABLE)
                : runtimeService.getVariable(id,
                        InspectConstants.TEST_MARKER_VARIABLE);
        if (!Boolean.TRUE.equals(marker)) {
            throw InspectException.conflict(
                    "Only Inspect test-run instances can be deleted here");
        }
        if (InspectConstants.TYPE_CASE.equals(type)) {
            // Terminate removes the runtime case instance.
            cmmnRuntimeService.terminateCaseInstance(id);
        } else {
            runtimeService.deleteProcessInstance(id, "inspect-test-cleanup");
        }
        audit.record(tenant, AuditDefaults.INSPECT, "test.delete",
                identity.userId(), InspectConstants.RES_INSTANCE, id,
                AuditDefaults.SUCCESS, "type=" + type);
        return map("id", id, "type", type, "deleted", true);
    }

    // --- helpers ----------------------------------------------------

    void requireRunning(String tenant, String type, String id) {
        if (InspectConstants.TYPE_CASE.equals(type)) {
            CaseInstance instance = cmmnRuntimeService
                    .createCaseInstanceQuery().caseInstanceId(id)
                    .singleResult();
            if (instance == null
                    || !matchesTenant(tenant, instance.getTenantId())) {
                throw InspectException.notFound("Case instance");
            }
        } else {
            ProcessInstance instance = runtimeService
                    .createProcessInstanceQuery().processInstanceId(id)
                    .singleResult();
            if (instance == null
                    || !matchesTenant(tenant, instance.getTenantId())) {
                throw InspectException.notFound("Process instance");
            }
        }
    }

    private List<Map<String, Object>> jobs(String id, boolean isCase) {
        List<Map<String, Object>> views = new ArrayList<>();
        List<Job> all = new ArrayList<>();
        if (isCase) {
            all.addAll(cmmnManagementService.createJobQuery()
                    .caseInstanceId(id).list());
            all.addAll(cmmnManagementService.createTimerJobQuery()
                    .caseInstanceId(id).list());
            all.addAll(cmmnManagementService.createSuspendedJobQuery()
                    .caseInstanceId(id).list());
            all.addAll(cmmnManagementService.createDeadLetterJobQuery()
                    .caseInstanceId(id).list());
        } else {
            all.addAll(managementService.createJobQuery()
                    .processInstanceId(id).list());
            all.addAll(managementService.createTimerJobQuery()
                    .processInstanceId(id).list());
            all.addAll(managementService.createSuspendedJobQuery()
                    .processInstanceId(id).list());
            all.addAll(managementService.createDeadLetterJobQuery()
                    .processInstanceId(id).list());
        }
        for (Job job : all) {
            views.add(map("id", job.getId(),
                    "elementId", job.getElementId(),
                    "elementName", job.getElementName(),
                    "handlerType", job.getJobHandlerType(),
                    "retries", job.getRetries(),
                    "dueDate", iso(job.getDuedate()),
                    "exception", job.getExceptionMessage()));
        }
        return views;
    }

    private Map<String, Object> historicVariables(String processId) {
        Map<String, Object> values = new LinkedHashMap<>();
        historyService.createHistoricVariableInstanceQuery()
                .processInstanceId(processId).list()
                .forEach(v -> values.put(v.getVariableName(), v.getValue()));
        return values;
    }

    private List<Map<String, Object>> variables(
            Map<String, Object> live, Map<String, Object> historic) {
        Map<String, Object> merged = new LinkedHashMap<>(historic);
        merged.putAll(live == null ? Map.of() : live);
        List<Map<String, Object>> views = new ArrayList<>();
        merged.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .limit(InspectConstants.MAX_VARIABLES)
                .forEach(entry -> views.add(map(
                        "name", entry.getKey(),
                        "value", jsonSafe(entry.getValue()),
                        "type", entry.getValue() == null ? "null"
                                : entry.getValue().getClass()
                                        .getSimpleName())));
        return views;
    }

    private List<Map<String, Object>> withAudit(String tenant, String id,
            List<Map<String, Object>> timeline) {
        List<Map<String, Object>> merged = new ArrayList<>(timeline);
        audit.query(tenant, new UnifiedAuditService.Query(
                AuditDefaults.INSPECT, null, null,
                InspectConstants.RES_INSTANCE, id, null, null, null,
                100, 0)).forEach(row -> merged.add(map(
                        "time", row.createdAt(), "kind", "inspect",
                        "label", row.action(), "actor", row.actor(),
                        "detail", row.detail())));
        merged.sort(Comparator.comparing(
                (Map<String, Object> row) -> str(row.get("time")),
                Comparator.nullsLast(Comparator.naturalOrder())));
        return merged;
    }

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
        if (value == null || value instanceof Number
                || value instanceof Boolean || value instanceof String) {
            return value instanceof String text
                    && text.length() > InspectConstants.MAX_VARIABLE_TEXT
                            ? text.substring(0,
                                    InspectConstants.MAX_VARIABLE_TEXT)
                            : value;
        }
        if (value instanceof Date date) {
            return date.toInstant().toString();
        }
        if (value instanceof Map || value instanceof List) {
            return value;
        }
        return String.valueOf(value);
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

    static Map<String, Object> map(Object... pairs) {
        Map<String, Object> body = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            body.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return body;
    }
}
