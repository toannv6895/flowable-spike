package com.example.spike.inspect.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.audit.api.AuditDefaults;
import com.example.spike.audit.api.AuditTrail;
import com.example.spike.inspect.domain.InspectConstants;
import com.example.spike.inspect.domain.InspectException;
import com.example.spike.web.api.HeaderAccessService;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.FlowElement;
import org.flowable.bpmn.model.SequenceFlow;
import org.flowable.bpmn.model.ServiceTask;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;

/**
 * Skip/mock service task and form debugger [docs concepts;
 * own-decision semantics, ADR-0007].
 *
 * Skip is spike-gated honesty: BPMN only, activity must be a
 * current service task with exactly one unconditional outgoing
 * flow; mock variables are set, then the execution is moved past
 * the activity with the engine change-state API. Anything else
 * (CMMN, not current, ambiguous flow, engine refusal) is a clean
 * 422 and the execution does not move. No mechanism blocks
 * synchronous execution.
 *
 * Form debugger edits a payload against the live instance:
 * dry-run diff + expression evaluate in the merged scope without
 * persisting, or apply=true to set the variables (write gate,
 * audited, recorded). It deliberately does not validate against
 * the form schema: inspect has no form-module consumer contract
 * (PORT_CONSUMERS), so schema validation stays partial instead of
 * faked (ADR-0007).
 */
@Service
public class InspectDebugService {

    private final InspectInstanceService instances;
    private final RuntimeService runtimeService;
    private final RepositoryService repositoryService;
    private final TaskService taskService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final AuditTrail audit;
    private final InspectRecordingRecorder recorder;

    public InspectDebugService(InspectInstanceService instances,
            RuntimeService runtimeService,
            RepositoryService repositoryService,
            TaskService taskService,
            CmmnRuntimeService cmmnRuntimeService, AuditTrail audit,
            InspectRecordingRecorder recorder) {
        this.instances = instances;
        this.runtimeService = runtimeService;
        this.repositoryService = repositoryService;
        this.taskService = taskService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.audit = audit;
        this.recorder = recorder;
    }

    public Map<String, Object> skipActivity(
            HeaderAccessService.Identity identity, String type,
            String id, String activityId,
            Map<String, Object> mockVariables, String reason) {
        String tenant = identity.effectiveTenant();
        try {
            // Optimistic-lock races with the async executor are
            // retried while the activity is still current; a real
            // refusal (422 guard) is never retried into a fake pass.
            for (int attempt = 0; ; attempt++) {
                try {
                    return skipInternal(identity, tenant, type, id,
                            activityId, mockVariables, reason);
                } catch (InspectException e) {
                    if (attempt >= 4 || e.getStatus() != 422
                            || e.getMessage() == null
                            || !e.getMessage().contains(
                                    "changed at the same time")) {
                        throw e;
                    }
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                }
            }
        } catch (InspectException e) {
            audit.record(tenant, AuditDefaults.INSPECT,
                    "activity.skip", identity.userId(),
                    InspectConstants.RES_INSTANCE, id,
                    AuditDefaults.FAILURE,
                    "type=" + type + " activity=" + activityId
                            + " reason=" + reason
                            + " error=" + e.getMessage());
            throw e;
        }
    }

    private Map<String, Object> skipInternal(
            HeaderAccessService.Identity identity, String tenant,
            String type, String id, String activityId,
            Map<String, Object> mockVariables, String reason) {
        InspectInstanceService.requireType(type);
        if (reason == null || reason.isBlank()) {
            throw InspectException.invalid(
                    "reason is required to skip an activity");
        }
        if (activityId == null || activityId.isBlank()) {
            throw InspectException.invalid("activityId is required");
        }
        Map<String, Object> mock = InspectInstanceService
                .sanitizeVariables(mockVariables);
        instances.requireRunning(tenant, type, id);
        if (!InspectConstants.TYPE_PROCESS.equals(type)) {
            throw InspectException.unsupported(
                    "Only a process service task can be skipped; "
                    + "a case plan item cannot");
        }
        ProcessInstance instance = runtimeService
                .createProcessInstanceQuery().processInstanceId(id)
                .singleResult();
        Set<String> current = instances.currentActivities(type, id);
        if (!current.contains(activityId)) {
            throw InspectException.unsupported(
                    "Activity " + activityId
                    + " is not current on this instance");
        }
        BpmnModel model = repositoryService.getBpmnModel(
                instance.getProcessDefinitionId());
        FlowElement element = model == null ? null
                : model.getFlowElement(activityId);
        if (!(element instanceof ServiceTask serviceTask)) {
            throw InspectException.unsupported(
                    "Only a service task can be skipped here");
        }
        List<SequenceFlow> outgoing = serviceTask.getOutgoingFlows();
        if (outgoing.size() != 1) {
            throw InspectException.unsupported(
                    "Service task has " + outgoing.size()
                    + " outgoing flows; skip needs exactly one");
        }
        SequenceFlow flow = outgoing.get(0);
        if (flow.getConditionExpression() != null
                && !flow.getConditionExpression().isBlank()) {
            throw InspectException.unsupported(
                    "Service task outgoing flow is conditional; "
                    + "skip would guess the branch");
        }
        String target = flow.getTargetRef();
        Set<String> completedBefore = instances
                .completedActivities(type, id);
        boolean wasSuspended = instance.isSuspended();
        Map<String, Object> before = new LinkedHashMap<>();
        mock.keySet().forEach(name -> before.put(name,
                runtimeService.hasVariable(id, name)
                        ? runtimeService.getVariable(id, name)
                        : null));
        try {
            if (wasSuspended) {
                runtimeService.activateProcessInstanceById(id);
            }
            if (!mock.isEmpty()) {
                runtimeService.setVariables(id, mock);
            }
            runtimeService.createChangeActivityStateBuilder()
                    .processInstanceId(id)
                    .moveActivityIdTo(activityId, target)
                    .changeState();
            if (wasSuspended) {
                instances.suspendWithRetry(id);
            }
        } catch (RuntimeException e) {
            // Roll the mock variables back: a refused skip must not
            // leave half-applied state behind.
            try {
                before.forEach((name, value) -> {
                    if (value == null) {
                        runtimeService.removeVariable(id, name);
                    } else {
                        runtimeService.setVariable(id, name, value);
                    }
                });
                if (wasSuspended && instances.instanceRunning(type, id)
                        && !runtimeService
                                .createProcessInstanceQuery()
                                .processInstanceId(id).singleResult()
                                .isSuspended()) {
                    runtimeService.suspendProcessInstanceById(id);
                }
            } catch (RuntimeException ignored) {
                // Best-effort rollback; the 422 below is the truth.
            }
            throw InspectException.unsupported(
                    "The engine refused to skip this activity: "
                    + InspectInstanceService.cleanEngineMessage(
                            "skip", e));
        }
        audit.record(tenant, AuditDefaults.INSPECT, "activity.skip",
                identity.userId(), InspectConstants.RES_INSTANCE, id,
                AuditDefaults.SUCCESS,
                "type=" + type + " activity=" + activityId
                        + " target=" + target + " reason=" + reason
                        + " mockVariables=" + mock.keySet());
        recorder.append(tenant, type, id, "activity.skip",
                InspectInstanceService.map("activityId", activityId,
                        "mockVariables",
                        InspectInstanceService.jsonSafeMap(mock),
                        "reason", reason),
                identity.userId());
        instances.enforceBreakpoints(identity, tenant, type, id,
                completedBefore);
        if (wasSuspended && instances.instanceRunning(type, id)
                && !runtimeService.createProcessInstanceQuery()
                        .processInstanceId(id).singleResult()
                        .isSuspended()) {
            runtimeService.suspendProcessInstanceById(id);
        }
        Map<String, Object> detail = instances.detail(identity, type,
                id);
        detail.put("skippedActivityId", activityId);
        detail.put("skipTargetActivityId", target);
        detail.put("mockVariableNames", new ArrayList<>(mock.keySet()));
        return detail;
    }

    /**
     * Form debugger [own-decision]: payload diff against live
     * variables, optional expression evaluate in the merged scope,
     * optional apply. Dry-run never persists; apply is a write verb
     * (controller enforces the write gate) and is audited/recorded.
     * Sensitive payload values are masked in the response and kept
     * out of evaluate scope.
     */
    public Map<String, Object> formDebug(
            HeaderAccessService.Identity identity, String type,
            String id, String taskId, Map<String, Object> payload,
            String expression, boolean apply) {
        String tenant = identity.effectiveTenant();
        InspectInstanceService.requireType(type);
        Map<String, Object> edited = InspectInstanceService
                .sanitizeVariables(payload);
        instances.requireRunning(tenant, type, id);
        String formKey = null;
        String taskKey = null;
        if (taskId != null && !taskId.isBlank()) {
            Task task = taskService.createTaskQuery().taskId(taskId)
                    .singleResult();
            boolean belongs = task != null
                    && (id.equals(task.getProcessInstanceId())
                            || id.equals(task.getScopeId()));
            if (!belongs) {
                throw InspectException.notFound("Task");
            }
            formKey = task.getFormKey();
            taskKey = task.getTaskDefinitionKey();
        }
        Map<String, Object> live = InspectConstants.TYPE_CASE
                .equals(type)
                ? cmmnRuntimeService.getVariables(id)
                : runtimeService.getVariables(id);
        List<Map<String, Object>> diff = new ArrayList<>();
        edited.forEach((name, value) -> {
            Object current = live.get(name);
            boolean masked = InspectInstanceService.isSensitive(name);
            diff.add(InspectInstanceService.map(
                    "name", name,
                    "current", masked
                            ? InspectConstants.MASKED_VALUE
                            : InspectInstanceService.jsonSafe(current),
                    "edited", masked
                            ? InspectConstants.MASKED_VALUE
                            : InspectInstanceService.jsonSafe(value),
                    "changed", !java.util.Objects.equals(
                            String.valueOf(current),
                            String.valueOf(value)),
                    "masked", masked));
        });
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", type);
        body.put("instanceId", id);
        body.put("taskId", taskId);
        body.put("taskKey", taskKey);
        body.put("formKey", formKey);
        body.put("diff", diff);
        body.put("applied", false);
        body.put("validationAvailable", false);
        body.put("validationNote",
                "Payload is checked for variable names only; form "
                + "schema validation is not available in Inspect");
        if (expression != null && !expression.isBlank()) {
            body.put("evaluation", instances.evaluateExpression(
                    identity, type, id, expression, edited));
        }
        if (apply) {
            try {
                if (InspectConstants.TYPE_CASE.equals(type)) {
                    throw InspectException.unsupported(
                            "Applying a form payload is only "
                            + "available on a process instance");
                }
                if (!edited.isEmpty()) {
                    runtimeService.setVariables(id, edited);
                }
            } catch (InspectException e) {
                audit.record(tenant, AuditDefaults.INSPECT,
                        "form-debug.apply", identity.userId(),
                        InspectConstants.RES_INSTANCE, id,
                        AuditDefaults.FAILURE,
                        "type=" + type + " variables="
                                + edited.keySet() + " error="
                                + e.getMessage());
                throw e;
            } catch (RuntimeException e) {
                audit.record(tenant, AuditDefaults.INSPECT,
                        "form-debug.apply", identity.userId(),
                        InspectConstants.RES_INSTANCE, id,
                        AuditDefaults.FAILURE,
                        "type=" + type + " variables="
                                + edited.keySet());
                throw InspectException.conflict(
                        InspectInstanceService.cleanEngineMessage(
                                "form-debug", e));
            }
            audit.record(tenant, AuditDefaults.INSPECT,
                    "form-debug.apply", identity.userId(),
                    InspectConstants.RES_INSTANCE, id,
                    AuditDefaults.SUCCESS,
                    "type=" + type + " variables=" + edited.keySet());
            edited.forEach((name, value) -> recorder.append(tenant,
                    type, id, "variable.set",
                    InspectInstanceService.map("name", name,
                            "value", InspectInstanceService
                                    .jsonSafe(value, false),
                            "scope",
                            InspectConstants.SCOPE_INSTANCE),
                    identity.userId()));
            body.put("applied", true);
        }
        return body;
    }
}
