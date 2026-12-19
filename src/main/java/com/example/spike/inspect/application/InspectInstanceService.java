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
    private final ProcessEngineConfigurationImpl engineConfiguration;

    public InspectInstanceService(RuntimeService runtimeService,
            HistoryService historyService,
            RepositoryService repositoryService,
            ManagementService managementService,
            CmmnRuntimeService cmmnRuntimeService,
            CmmnHistoryService cmmnHistoryService,
            CmmnRepositoryService cmmnRepositoryService,
            CmmnManagementService cmmnManagementService,
            InspectBreakpointRepository breakpoints,
            UnifiedAuditService audit,
            ProcessEngineConfigurationImpl engineConfiguration) {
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
        this.engineConfiguration = engineConfiguration;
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
        putDiagram(body, bpmnDiagram(definitionId, current, completed),
                current);
        body.put("variables", variables(instance == null ? Map.of()
                : runtimeService.getVariables(id), historicVariables(id)));
        body.put("jobs", jobs(id, false));
        body.put("waitingEvents", instance == null ? List.of()
                : waitingEvents(id, false));
        body.put("exceptions", exceptions(id, false));
        body.put("details", processDetails(id, instance, historic,
                definitionId, body.get("status")));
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
        putDiagram(body, cmmnDiagram(definitionId, current, completed),
                current);
        body.put("variables", variables(instance == null ? Map.of()
                : cmmnRuntimeService.getVariables(id), Map.of()));
        body.put("jobs", jobs(id, true));
        body.put("waitingEvents", instance == null ? List.of()
                : waitingEvents(id, true));
        body.put("exceptions", exceptions(id, true));
        body.put("details", caseDetails(id, instance, historic,
                definitionId, body.get("status")));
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
            List<String> current, Set<String> completed) {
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
                    current, completed));
        }
        return map("elements", elements, "connectors", connectors);
    }

    private Map<String, Object> cmmnDiagram(String definitionId,
            List<String> current, Set<String> completed) {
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
        collectStage(planModel, null, model, current, completed,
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
            Set<String> completed,
            Map<String, String> definitionByPlanItem,
            Map<String, String> parentByDefinition,
            List<Map<String, Object>> elements,
            List<Map<String, Object>> connectors) {
        elements.add(diagramElement(stage.getId(), stage.getName(),
                "Stage", InspectConstants.KIND_STAGE, parentId,
                model.getGraphicInfo(stage.getId()), current, completed));
        // Sentry diamonds belonging to this stage.
        Map<String, Sentry> sentries = new LinkedHashMap<>();
        if (stage.getSentries() != null) {
            for (Sentry sentry : stage.getSentries()) {
                sentries.put(sentry.getId(), sentry);
                elements.add(diagramElement(sentry.getId(),
                        sentry.getName(), "Sentry",
                        InspectConstants.KIND_SENTRY, stage.getId(),
                        model.getGraphicInfo(sentry.getId()), current,
                        completed));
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
                        model, current, completed, definitionByPlanItem,
                        parentByDefinition, elements, connectors);
            } else {
                elements.add(diagramElement(definition.getId(),
                        definition.getName(),
                        definition.getClass().getSimpleName(),
                        InspectConstants.KIND_STEP,
                        parentByDefinition.getOrDefault(definition.getId(),
                                stage.getId()),
                        model.getGraphicInfo(definition.getId()), current,
                        completed));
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
        return diagramElement(id, name, type, kind, parentId,
                info == null ? null : info.getX(),
                info == null ? null : info.getY(),
                info == null ? null : info.getWidth(),
                info == null ? null : info.getHeight(), current, completed);
    }

    private Map<String, Object> diagramElement(String id, String name,
            String type, String kind, String parentId, Double x, Double y,
            Double width, Double height, List<String> current,
            Set<String> completed) {
        String state = current.contains(id) ? "current"
                : completed.contains(id) ? "completed" : "pending";
        return map("id", id, "name", first(name, id), "elementType", type,
                "kind", kind, "parentId", parentId, "state", state,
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
        return trigger(identity, type, id, kind, name, executionId,
                null, variables);
    }

    public Map<String, Object> trigger(
            FormAccessControl.Identity identity, String type, String id,
            String kind, String name, String executionId, String jobId,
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
                case InspectConstants.TRIGGER_TIMER -> triggerTimer(type, id, jobId);
                case InspectConstants.TRIGGER_WAIT -> triggerWait(type, id,
                        executionId, vars);
                case InspectConstants.TRIGGER_SIGNAL -> {
                    requireName(name, kind);
                    if (InspectConstants.TYPE_CASE.equals(type)) {
                        triggerCaseSignal(id, name, executionId);
                    } else {
                    runtimeService.signalEventReceived(name,
                            requireExecution(id, executionId), vars);
                    }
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
        triggerTimer(type, id, null);
    }

    private void triggerTimer(String type, String id, String jobId) {
        List<Job> timers = InspectConstants.TYPE_CASE.equals(type)
                ? cmmnManagementService.createTimerJobQuery()
                        .caseInstanceId(id).list()
                : managementService.createTimerJobQuery()
                        .processInstanceId(id).list();
        Job timer = timers.stream()
                .filter(job -> jobId == null || jobId.equals(job.getId()))
                .findFirst().orElseThrow(() -> InspectException
                        .conflict(jobId == null
                                ? "No timer job on instance"
                                : "Timer job not found on instance"));
        if (InspectConstants.TYPE_CASE.equals(type)) {
            cmmnManagementService.moveTimerToExecutableJob(timer.getId());
            cmmnManagementService.executeJob(timer.getId());
        } else {
            managementService.moveTimerToExecutableJob(timer.getId());
            managementService.executeJob(timer.getId());
        }
    }

    /**
     * CMMN signal: the OSS API has no signalEventReceived for cases;
     * triggering the matching signal event listener plan item is the
     * real engine path. If the engine rejects it, surface a clean
     * conflict instead of faking delivery.
     */
    private void triggerCaseSignal(String id, String name,
                                   String executionId) {
        var listener = cmmnRuntimeService
                .createSignalEventListenerInstanceQuery()
                .caseInstanceId(id).list().stream()
                .filter(l -> executionId != null
                        ? executionId.equals(l.getId())
                        : name.equals(l.getName()))
                .findFirst().orElseThrow(() -> InspectException
                        .conflict("No signal listener '" + name
                                + "' waiting on this case"));
        cmmnRuntimeService.triggerPlanItemInstance(listener.getId());
    }

    private void triggerWait(String type, String id, String executionId,
                             Map<String, Object> vars) {
        if (InspectConstants.TYPE_CASE.equals(type)) {
            if (executionId != null) {
                boolean userEvent = cmmnRuntimeService
                        .createUserEventListenerInstanceQuery()
                        .caseInstanceId(id).list().stream()
                        .anyMatch(l -> executionId.equals(l.getId()));
                if (userEvent) {
                    cmmnRuntimeService
                            .completeUserEventListenerInstance(
                                    executionId);
                    return;
                }
                boolean genericEvent = cmmnRuntimeService
                        .createGenericEventListenerInstanceQuery()
                        .caseInstanceId(id).list().stream()
                        .anyMatch(l -> executionId.equals(l.getId()));
                if (genericEvent) {
                    cmmnRuntimeService
                            .completeGenericEventListenerInstance(
                                    executionId);
                    return;
                }
            }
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
                    "exception", timer.getExceptionMessage()));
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
                    "exception", job.getExceptionMessage(),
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
            FormAccessControl.Identity identity, String type, String id,
            String name) {
        String tenant = identity.effectiveTenant();
        requireType(type);
        if (name == null || name.isBlank()
                || name.startsWith(
                        InspectConstants.SYSTEM_VARIABLE_PREFIX)) {
            throw InspectException.invalid(
                    "Variable name is required (system variables "
                    + "cannot be deleted here)");
        }
        requireRunning(tenant, type, id);
        boolean isCase = InspectConstants.TYPE_CASE.equals(type);
        Object before = isCase
                ? cmmnRuntimeService.getVariable(id, name)
                : runtimeService.getVariable(id, name);
        boolean exists = isCase
                ? cmmnRuntimeService.hasVariable(id, name)
                : runtimeService.hasVariable(id, name);
        if (!exists) {
            throw InspectException.notFound("Variable " + name);
        }
        if (isCase) {
            cmmnRuntimeService.removeVariable(id, name);
        } else {
            runtimeService.removeVariable(id, name);
        }
        audit.record(tenant, AuditDefaults.INSPECT, "variable.delete",
                identity.userId(), InspectConstants.RES_INSTANCE, id,
                AuditDefaults.SUCCESS, "type=" + type + " variable="
                        + name + " before=" + truncate(before));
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
            FormAccessControl.Identity identity, String type, String id,
            String expression) {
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
        if (inner.isBlank() || inner.contains("(")
                || inner.contains(";") || inner.contains(".class")
                || inner.matches("(?s).*\\bexecution\\b.*")
                || inner.matches("(?s).*(?<![=!<>])=(?!=).*")) {
            throw InspectException.invalid(
                    "Only variable expressions are allowed here "
                    + "(no method/bean calls or assignment)");
        }
        requireRunning(tenant, type, id);
        Map<String, Object> variables = InspectConstants.TYPE_CASE
                .equals(type)
                ? cmmnRuntimeService.getVariables(id)
                : runtimeService.getVariables(id);
        Map<String, Object> safe = new LinkedHashMap<>();
        variables.forEach((key, value) -> {
            if (!key.startsWith(
                    InspectConstants.SYSTEM_VARIABLE_PREFIX)) {
                safe.put(key, deepJsonSafe(value));
            }
        });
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
            audit.record(tenant, AuditDefaults.INSPECT,
                    "expression.evaluate", identity.userId(),
                    InspectConstants.RES_INSTANCE, id,
                    AuditDefaults.SUCCESS, "type=" + type
                            + " expression=" + truncate(inner));
            return map("expression", inner,
                    "value", deepJsonSafe(value),
                    "type", value == null ? "null"
                            : value.getClass().getSimpleName());
        } catch (RuntimeException e) {
            audit.record(tenant, AuditDefaults.INSPECT,
                    "expression.evaluate", identity.userId(),
                    InspectConstants.RES_INSTANCE, id,
                    AuditDefaults.FAILURE, "type=" + type
                            + " expression=" + truncate(inner));
            String message = e.getMessage();
            throw InspectException.invalid("Expression failed: "
                    + (message == null ? e.getClass().getSimpleName()
                            : message.length() > 300
                                    ? message.substring(0, 300)
                                    : message));
        }
    }

    private static Object deepJsonSafe(Object value) {
        if (value instanceof Map<?, ?> mapValue) {
            Map<String, Object> copy = new LinkedHashMap<>();
            mapValue.forEach((k, v) -> copy.put(String.valueOf(k),
                    deepJsonSafe(v)));
            return copy;
        }
        if (value instanceof List<?> list) {
            return list.stream()
                    .map(InspectInstanceService::deepJsonSafe).toList();
        }
        return jsonSafe(value);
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
                .filter(entry -> !entry.getKey().startsWith(
                        InspectConstants.SYSTEM_VARIABLE_PREFIX))
                .sorted(Map.Entry.comparingByKey())
                .limit(InspectConstants.MAX_VARIABLES)
                .forEach(entry -> views.add(map(
                        "name", entry.getKey(),
                        "scope", "instance",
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
