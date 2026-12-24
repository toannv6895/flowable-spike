package com.example.spike.testmodel.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.design.api.InstanceAccess;
import com.example.spike.design.api.VersionedModelJson;
import com.example.spike.form.api.FormDefinitions;
import com.example.spike.bpmn.api.BpmnExecution;
import com.example.spike.cmmn.api.CmmnExecution;
import com.example.spike.dmn.api.DmnEvaluation;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.FlowElement;
import org.flowable.bpmn.model.SequenceFlow;
import org.flowable.bpmn.model.ServiceTask;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnManagementService;
import org.flowable.cmmn.api.CmmnRuntimeService;
import org.flowable.cmmn.api.runtime.PlanItemInstance;
import org.flowable.engine.HistoryService;
import org.flowable.engine.ManagementService;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.job.api.Job;
import org.flowable.task.api.Task;
import org.springframework.stereotype.Service;

/**
 * Test model runtime: runs every test of a test set on the real
 * local engines [docs concepts; execution own-decision, demo
 * executes via Inspect which is 403 on the demo tenant].
 * bpmn/cmmn: start a real instance, apply step actions
 * (setVariable/completeTask/assert*), assert variables/state/task
 * existence, then terminate/delete the instance so test data does
 * not leak into Work. dmn: evaluate the real table and assert
 * outputs. form: run the real submission validator and assert
 * outcome/variables/problems. Outcomes: passed/failed/skipped with
 * expected vs actual per assertion.
 */
@Service
public class TestModelRuntimeService {

    private final TestModelDefinitionService definitions;
    private final BpmnExecution bpmnRuntime;
    private final CmmnExecution cmmnRuntime;
    private final DmnEvaluation dmnRuntime;
    private final FormDefinitions formDefinitions;
    private final InstanceAccess instances;
    private final TaskService taskService;
    private final RuntimeService runtimeService;
    private final CmmnRuntimeService cmmnRuntimeService;
    private final RepositoryService repositoryService;
    private final ManagementService managementService;
    private final CmmnManagementService cmmnManagementService;
    private final HistoryService historyService;
    private final CmmnHistoryService cmmnHistoryService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public TestModelRuntimeService(
            TestModelDefinitionService definitions,
            BpmnExecution bpmnRuntime,
            CmmnExecution cmmnRuntime,
            DmnEvaluation dmnRuntime,
            FormDefinitions formDefinitions,
            InstanceAccess instances,
            TaskService taskService,
            RuntimeService runtimeService,
            CmmnRuntimeService cmmnRuntimeService,
            RepositoryService repositoryService,
            ManagementService managementService,
            CmmnManagementService cmmnManagementService,
            HistoryService historyService,
            CmmnHistoryService cmmnHistoryService) {
        this.definitions = definitions;
        this.bpmnRuntime = bpmnRuntime;
        this.cmmnRuntime = cmmnRuntime;
        this.dmnRuntime = dmnRuntime;
        this.formDefinitions = formDefinitions;
        this.instances = instances;
        this.taskService = taskService;
        this.runtimeService = runtimeService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.repositoryService = repositoryService;
        this.managementService = managementService;
        this.cmmnManagementService = cmmnManagementService;
        this.historyService = historyService;
        this.cmmnHistoryService = cmmnHistoryService;
    }

    public Map<String, Object> run(String tenant, String userId,
                                   Set<String> groups, String key) {
        var model = definitions.getModel(tenant, key);
        JsonNode content = model.content();
        String targetType = text(content, "targetType");
        String targetKey = text(content, "targetKey");
        List<Map<String, Object>> results = new ArrayList<>();
        int passed = 0;
        int failed = 0;
        int skipped = 0;
        for (JsonNode test : array(content, "tests")) {
            Map<String, Object> result = runOne(tenant, userId, groups,
                    targetType, targetKey, test);
            results.add(result);
            switch (String.valueOf(result.get("status"))) {
                case "passed" -> passed++;
                case "skipped" -> skipped++;
                default -> failed++;
            }
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("key", model.key());
        view.put("name", model.name());
        view.put("version", model.version());
        view.put("targetType", targetType);
        view.put("targetKey", targetKey);
        view.put("passed", passed);
        view.put("failed", failed);
        view.put("skipped", skipped);
        view.put("status", failed == 0 ? "passed" : "failed");
        view.put("tests", results);
        return view;
    }

    private Map<String, Object> runOne(String tenant, String userId,
            Set<String> groups, String targetType, String targetKey,
            JsonNode test) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("key", text(test, "key"));
        result.put("name", text(test, "name") == null
                ? text(test, "key") : text(test, "name"));
        List<Map<String, Object>> assertions = new ArrayList<>();
        List<String> log = new ArrayList<>();
        result.put("assertions", assertions);
        result.put("log", log);
        if (test.path("skip").asBoolean(false)) {
            result.put("status", "skipped");
            return result;
        }
        try {
            switch (targetType) {
                case "dmn" -> runDmn(tenant, targetKey, test,
                        assertions, log);
                case "form" -> runForm(tenant, targetKey, test,
                        assertions, log);
                default -> runInstance(tenant, userId, groups,
                        targetType, targetKey, test, assertions, log,
                        result);
            }
        } catch (RuntimeException e) {
            log.add("error: " + e.getMessage());
            assertions.add(assertion("execution", "equals",
                    "no error", e.getMessage(), false));
        }
        boolean ok = assertions.stream().allMatch(
                a -> Boolean.TRUE.equals(a.get("passed")));
        result.put("status", ok ? "passed" : "failed");
        return result;
    }

    private void runDmn(String tenant, String targetKey, JsonNode test,
                        List<Map<String, Object>> assertions,
                        List<String> log) {
        Map<String, Object> variables = variables(test);
        var evaluated = dmnRuntime.evaluate(tenant, targetKey,
                variables);
        Map<String, Object> outputs = evaluated.result() == null
                ? Map.of() : evaluated.result();
        log.add("dmn " + targetKey + " outputs " + outputs);
        for (JsonNode assertion : allAssertions(test)) {
            String name = firstText(assertion, "output", "variable");
            check(assertions, name, assertion, outputs.get(name));
        }
    }

    private void runForm(String tenant, String targetKey, JsonNode test,
                         List<Map<String, Object>> assertions,
                         List<String> log) {
        JsonNode definition = formDefinitions.getRequired(tenant,
                targetKey, null);
        String outcome = text(test, "outcome");
        var validated = formDefinitions.validateSubmission(definition,
                outcome, test.get("variables"));
        Map<String, Object> variables = objectMapper.convertValue(
                validated.variables(), Map.class);
        log.add("form " + targetKey + " problems "
                + validated.problemCount());
        for (JsonNode assertion : allAssertions(test)) {
            String name = firstText(assertion, "variable", "output");
            Object actual = "problems".equals(name)
                    ? validated.problemCount()
                    : "outcome".equals(name) ? validated.outcome()
                    : variables.get(name);
            check(assertions, name, assertion, actual);
        }
    }

    private void runInstance(String tenant, String userId,
            Set<String> groups, String targetType, String targetKey,
            JsonNode test, List<Map<String, Object>> assertions,
            List<String> log, Map<String, Object> result) {
        Map<String, Object> variables = variables(test);
        String instanceId;
        if ("cmmn".equals(targetType)) {
            instanceId = cmmnRuntime.start(tenant, targetKey,
                    variables, groups, userId).caseInstanceId();
        } else {
            instanceId = bpmnRuntime.start(tenant, targetKey,
                    variables, groups, userId).processInstanceId();
        }
        result.put("instanceId", instanceId);
        log.add("started " + targetType + " " + targetKey);
        try {
            for (JsonNode step : array(test, "steps")) {
                for (JsonNode action : array(step, "actions")) {
                    applyAction(tenant, targetType, instanceId,
                            action, assertions, log);
                }
            }
            for (JsonNode assertion : array(test, "assertions")) {
                checkInstanceAssertion(tenant, targetType, instanceId,
                        assertion, assertions);
            }
        } finally {
            instances.delete(tenant, targetType, instanceId);
            log.add("cleaned up instance");
        }
    }

    private void applyAction(String tenant, String targetType,
            String instanceId, JsonNode action,
            List<Map<String, Object>> assertions, List<String> log) {
        String type = text(action, "type");
        switch (type == null ? "" : type) {
            case "start" -> log.add("start step");
            case "setVariable" -> {
                // Variables are set through the engine task/variable
                // services by completing with variables; a bare set
                // uses the runtime variable API via task completion
                // fallback below.
                String variable = text(action, "variable");
                Object value = objectMapper.convertValue(
                        action.get("value"), Object.class);
                setVariable(targetType, instanceId, variable, value);
                log.add("set " + variable);
            }
            case "completeTask" -> {
                String taskKey = firstText(action, "taskKey",
                        "activityId", "task");
                Task task = findTask(instanceId, taskKey);
                if (task == null) {
                    assertions.add(assertion("task " + taskKey,
                            "exists", true, false, false));
                } else {
                    bpmnRuntime.completeTask(tenant, task.getId(),
                            variables(action));
                    log.add("completed task " + task.getId());
                }
            }
            case "deleteVariable" -> {
                String variable = text(action, "variable");
                if ("cmmn".equals(targetType)) {
                    cmmnRuntimeService.removeVariable(instanceId,
                            variable);
                } else {
                    runtimeService.removeVariable(instanceId, variable);
                }
                log.add("deleted " + variable);
            }
            case "manualActivation" -> manualActivation(targetType,
                    instanceId, action, assertions, log);
            case "skipActivity" -> skipActivity(instanceId, action,
                    assertions, log);
            case "trigger" -> triggerAction(targetType, instanceId,
                    action, assertions, log);
            case "assertVariable", "assertOutput", "assertState",
                    "assertTaskExists" -> checkInstanceAssertion(
                            tenant, targetType, instanceId, action,
                            assertions);
            default -> log.add("ignored action " + type);
        }
    }

    /** Replay a recorded manual activation on the real engine. */
    private void manualActivation(String targetType, String instanceId,
            JsonNode action, List<Map<String, Object>> assertions,
            List<String> log) {
        String activityId = firstText(action, "activityId",
                "planItemDefinitionId", "taskKey");
        Map<String, Object> vars = variables(action);
        try {
            if ("cmmn".equals(targetType)) {
                PlanItemInstance target = cmmnRuntimeService
                        .createPlanItemInstanceQuery()
                        .caseInstanceId(instanceId)
                        .planItemInstanceStateEnabled().list().stream()
                        .filter(pl -> activityId == null
                                || activityId.equals(
                                        pl.getPlanItemDefinitionId())
                                || activityId.equals(pl.getId()))
                        .findFirst().orElse(null);
                if (target == null) {
                    assertions.add(assertion(
                            "manualActivation " + activityId,
                            "exists", true, false, false));
                    return;
                }
                if (!vars.isEmpty()) {
                    cmmnRuntimeService.setVariables(instanceId, vars);
                }
                cmmnRuntimeService.triggerPlanItemInstance(
                        target.getId());
            } else {
                String executionId = runtimeService
                        .createExecutionQuery()
                        .processInstanceId(instanceId).list().stream()
                        .filter(e -> e.getParentId() != null)
                        .filter(e -> activityId == null
                                || activityId.equals(e.getActivityId())
                                || runtimeService
                                        .getActiveActivityIds(e.getId())
                                        .contains(activityId))
                        .map(e -> e.getId()).findFirst().orElse(null);
                if (executionId == null) {
                    assertions.add(assertion(
                            "manualActivation " + activityId,
                            "exists", true, false, false));
                    return;
                }
                runtimeService.trigger(executionId, vars);
            }
            log.add("manual activation " + activityId);
        } catch (RuntimeException e) {
            assertions.add(assertion("manualActivation " + activityId,
                    "equals", "activated", e.getMessage(), false));
        }
    }

    /**
     * Replay a recorded skip/mock of a BPMN service task: set the
     * mock variables, then move the execution past the activity
     * with the engine change-state API. Same guard as Inspect
     * (single unconditional outgoing flow); anything else is a
     * failed assertion, never a fake pass. Duplicated minimal
     * engine move because testmodel -> inspect is not an allowed
     * surface edge [own-decision].
     */
    private void skipActivity(String instanceId, JsonNode action,
            List<Map<String, Object>> assertions, List<String> log) {
        String activityId = text(action, "activityId");
        try {
            var instance = runtimeService.createProcessInstanceQuery()
                    .processInstanceId(instanceId).singleResult();
            if (instance == null) {
                assertions.add(assertion("skip " + activityId,
                        "exists", true, false, false));
                return;
            }
            BpmnModel model = repositoryService.getBpmnModel(
                    instance.getProcessDefinitionId());
            FlowElement element = model.getFlowElement(activityId);
            if (!(element instanceof ServiceTask serviceTask)
                    || serviceTask.getOutgoingFlows().size() != 1) {
                assertions.add(assertion("skip " + activityId,
                        "equals", "skippable service task",
                        "not skippable", false));
                return;
            }
            SequenceFlow flow = serviceTask.getOutgoingFlows().get(0);
            if (flow.getConditionExpression() != null
                    && !flow.getConditionExpression().isBlank()) {
                assertions.add(assertion("skip " + activityId,
                        "equals", "unconditional outgoing flow",
                        "conditional", false));
                return;
            }
            Map<String, Object> mock = variables(action.get(
                    "mockVariables") == null ? action
                    : wrapVariables(action.get("mockVariables")));
            if (!mock.isEmpty()) {
                runtimeService.setVariables(instanceId, mock);
            }
            runtimeService.createChangeActivityStateBuilder()
                    .processInstanceId(instanceId)
                    .moveActivityIdTo(activityId, flow.getTargetRef())
                    .changeState();
            log.add("skipped " + activityId + " -> "
                    + flow.getTargetRef());
        } catch (RuntimeException e) {
            assertions.add(assertion("skip " + activityId, "equals",
                    "skipped", e.getMessage(), false));
        }
    }

    private JsonNode wrapVariables(JsonNode variablesNode) {
        var wrapper = objectMapper.createObjectNode();
        wrapper.set("variables", variablesNode);
        return wrapper;
    }

    /** Replay a recorded Inspect trigger (timer/signal/message/wait). */
    private void triggerAction(String targetType, String instanceId,
            JsonNode action, List<Map<String, Object>> assertions,
            List<String> log) {
        String kind = text(action, "kind");
        String name = text(action, "name");
        Map<String, Object> vars = variables(action);
        try {
            switch (kind == null ? "" : kind) {
                case "timer" -> {
                    List<Job> timers = "cmmn".equals(targetType)
                            ? cmmnManagementService
                                    .createTimerJobQuery()
                                    .caseInstanceId(instanceId).list()
                            : managementService.createTimerJobQuery()
                                    .processInstanceId(instanceId)
                                    .list();
                    if (timers.isEmpty()) {
                        assertions.add(assertion("trigger timer",
                                "exists", true, false, false));
                        return;
                    }
                    Job timer = timers.get(0);
                    if ("cmmn".equals(targetType)) {
                        cmmnManagementService
                                .moveTimerToExecutableJob(timer.getId());
                        cmmnManagementService.executeJob(timer.getId());
                    } else {
                        managementService.moveTimerToExecutableJob(
                                timer.getId());
                        managementService.executeJob(timer.getId());
                    }
                }
                case "signal" -> {
                    if ("cmmn".equals(targetType)) {
                        var listener = cmmnRuntimeService
                                .createSignalEventListenerInstanceQuery()
                                .caseInstanceId(instanceId).list()
                                .stream()
                                .filter(l -> name != null
                                        && name.equals(l.getName()))
                                .findFirst().orElse(null);
                        if (listener == null) {
                            assertions.add(assertion(
                                    "trigger signal " + name,
                                    "exists", true, false, false));
                            return;
                        }
                        cmmnRuntimeService.triggerPlanItemInstance(
                                listener.getId());
                    } else {
                        runtimeService.signalEventReceived(name,
                                eventExecution(instanceId, "signal",
                                        name), vars);
                    }
                }
                case "message" -> runtimeService.messageEventReceived(
                        name, eventExecution(instanceId, "message",
                                name), vars);
                case "trigger" -> manualActivation(targetType,
                        instanceId, action, assertions, log);
                default -> assertions.add(assertion("trigger " + kind,
                        "equals", "known kind", kind, false));
            }
            log.add("trigger " + kind + " " + name);
        } catch (RuntimeException e) {
            assertions.add(assertion("trigger " + kind, "equals",
                    "triggered", e.getMessage(), false));
        }
    }

    private String eventExecution(String instanceId, String kind,
                                  String name) {
        return runtimeService.createEventSubscriptionQuery()
                .processInstanceId(instanceId).list().stream()
                .filter(sub -> kind.equals(sub.getEventType())
                        && name != null
                        && name.equals(sub.getEventName()))
                .map(sub -> sub.getExecutionId())
                .findFirst().orElseThrow(() -> new IllegalStateException(
                        "Nothing waiting for " + kind + " " + name));
    }

    private void setVariable(String targetType, String instanceId,
                             String variable, Object value) {
        // InstanceAccess is read-only; use task service variable API
        // through a task when present, otherwise the assertion that
        // follows will report the real value.
        List<Task> tasks = taskService.createTaskQuery()
                .processInstanceId(instanceId).list();
        if (tasks.isEmpty()) {
            tasks = taskService.createTaskQuery()
                    .caseInstanceId(instanceId).list();
        }
        if (!tasks.isEmpty() && variable != null) {
            taskService.setVariable(tasks.get(0).getId(), variable,
                    value);
        }
    }

    private Task findTask(String instanceId, String taskKey) {
        List<Task> tasks = new ArrayList<>();
        tasks.addAll(taskService.createTaskQuery()
                .processInstanceId(instanceId).list());
        tasks.addAll(taskService.createTaskQuery()
                .caseInstanceId(instanceId).list());
        for (Task task : tasks) {
            if (taskKey == null || taskKey.equals(task.getTaskDefinitionKey())
                    || taskKey.equals(task.getName())) {
                return task;
            }
        }
        return null;
    }

    private void checkInstanceAssertion(String tenant,
            String targetType, String instanceId, JsonNode assertion,
            List<Map<String, Object>> assertions) {
        String type = text(assertion, "type");
        if ("assertState".equals(type)
                || assertion.hasNonNull("state")) {
            boolean exists = instances.exists(tenant, targetType,
                    instanceId);
            String actual = exists ? "active" : "completed";
            check(assertions, "state", assertion, actual);
            return;
        }
        if ("assertTaskExists".equals(type)
                || assertion.hasNonNull("task")) {
            String taskKey = firstText(assertion, "task", "taskKey",
                    "activityId");
            boolean exists = findTask(instanceId, taskKey) != null;
            assertions.add(assertion("task " + taskKey, "exists",
                    true, exists, exists));
            return;
        }
        String name = firstText(assertion, "variable", "output");
        Map<String, Object> variables = new LinkedHashMap<>(
                instances.variables(tenant, targetType, instanceId));
        if (!variables.containsKey(name)) {
            // Completed instance: runtime variables are gone, the
            // historic record is the truth for assertions.
            try {
                if ("cmmn".equals(targetType)) {
                    cmmnHistoryService
                            .createHistoricVariableInstanceQuery()
                            .caseInstanceId(instanceId).list()
                            .forEach(v -> variables.putIfAbsent(
                                    v.getVariableName(), v.getValue()));
                } else {
                    historyService
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(instanceId).list()
                            .forEach(v -> variables.putIfAbsent(
                                    v.getVariableName(), v.getValue()));
                }
            } catch (RuntimeException ignored) {
                // Assertion below reports the real (missing) value.
            }
        }
        check(assertions, name, assertion, variables.get(name));
    }

    private List<JsonNode> allAssertions(JsonNode test) {
        List<JsonNode> all = new ArrayList<>(array(test,
                "assertions"));
        for (JsonNode step : array(test, "steps")) {
            for (JsonNode action : array(step, "actions")) {
                String type = text(action, "type");
                if (type != null && type.startsWith("assert")) {
                    all.add(action);
                }
            }
        }
        return all;
    }

    private void check(List<Map<String, Object>> assertions,
                       String name, JsonNode assertion, Object actual) {
        String operator = text(assertion, "operator");
        if (operator == null) {
            operator = "equals";
        }
        Object expected = objectMapper.convertValue(
                assertion.get("expected"), Object.class);
        boolean passed = evaluate(operator, actual, expected,
                assertion);
        assertions.add(assertion(name, operator, expected,
                InstanceAccess.jsonSafeValue(actual), passed));
    }

    static boolean evaluate(String operator, Object actual,
                            Object expected, JsonNode assertion) {
        return switch (operator) {
            case "equals" -> looseEquals(actual, expected);
            case "notEquals" -> !looseEquals(actual, expected);
            case "contains" -> actual != null && expected != null
                    && String.valueOf(actual)
                            .contains(String.valueOf(expected));
            case "greaterThan" -> compare(actual, expected) > 0;
            case "lessThan" -> compare(actual, expected) < 0;
            case "between" -> {
                Object low = expected;
                Object high = assertion == null ? null
                        : new ObjectMapper().convertValue(
                                assertion.get("expectedTo"),
                                Object.class);
                yield compare(actual, low) >= 0
                        && compare(actual, high) <= 0;
            }
            case "matches" -> actual != null && expected != null
                    && Pattern.compile(String.valueOf(expected))
                            .matcher(String.valueOf(actual)).find();
            case "exists" -> actual != null;
            case "notExists" -> actual == null;
            default -> false;
        };
    }

    private static boolean looseEquals(Object actual, Object expected) {
        if (actual == null || expected == null) {
            return actual == expected;
        }
        if (actual instanceof Number a && expected instanceof Number e) {
            return a.doubleValue() == e.doubleValue();
        }
        return String.valueOf(actual).equals(String.valueOf(expected));
    }

    private static int compare(Object actual, Object expected) {
        if (actual instanceof Number a && expected instanceof Number e) {
            return Double.compare(a.doubleValue(), e.doubleValue());
        }
        return String.valueOf(actual).compareTo(
                String.valueOf(expected));
    }

    private Map<String, Object> assertion(String name, String operator,
            Object expected, Object actual, boolean passed) {
        Map<String, Object> assertion = new LinkedHashMap<>();
        assertion.put("name", name);
        assertion.put("operator", operator);
        assertion.put("expected", expected);
        assertion.put("actual", actual);
        assertion.put("passed", passed);
        return assertion;
    }

    private Map<String, Object> variables(JsonNode node) {
        JsonNode variables = node == null ? null
                : node.get("variables");
        if (variables == null || !variables.isObject()) {
            return new LinkedHashMap<>();
        }
        return new LinkedHashMap<>(objectMapper.convertValue(
                variables, Map.class));
    }

    private List<JsonNode> array(JsonNode node, String field) {
        List<JsonNode> items = new ArrayList<>();
        JsonNode array = node == null ? null : node.get(field);
        if (array != null && array.isArray()) {
            array.forEach(items::add);
        }
        return items;
    }

    private String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = text(node, field);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private String text(JsonNode node, String field) {
        return VersionedModelJson.text(node, field);
    }
}
