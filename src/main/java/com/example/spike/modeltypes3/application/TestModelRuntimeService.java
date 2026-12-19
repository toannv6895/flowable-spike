package com.example.spike.modeltypes3.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.form.application.FormDefinitionService;
import com.example.spike.form.application.FormSubmissionValidator;
import com.example.spike.modeling.application.BpmnRuntimeService;
import com.example.spike.modeling.application.CmmnRuntimeService;
import com.example.spike.modeling.application.DmnRuntimeService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.engine.TaskService;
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
    private final BpmnRuntimeService bpmnRuntime;
    private final CmmnRuntimeService cmmnRuntime;
    private final DmnRuntimeService dmnRuntime;
    private final FormDefinitionService formDefinitions;
    private final FormSubmissionValidator formValidator;
    private final InstanceAccess instances;
    private final TaskService taskService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public TestModelRuntimeService(
            TestModelDefinitionService definitions,
            BpmnRuntimeService bpmnRuntime,
            CmmnRuntimeService cmmnRuntime,
            DmnRuntimeService dmnRuntime,
            FormDefinitionService formDefinitions,
            FormSubmissionValidator formValidator,
            InstanceAccess instances,
            TaskService taskService) {
        this.definitions = definitions;
        this.bpmnRuntime = bpmnRuntime;
        this.cmmnRuntime = cmmnRuntime;
        this.dmnRuntime = dmnRuntime;
        this.formDefinitions = formDefinitions;
        this.formValidator = formValidator;
        this.instances = instances;
        this.taskService = taskService;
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
        var validated = formValidator.validate(definition, outcome,
                test.get("variables"));
        Map<String, Object> variables = objectMapper.convertValue(
                validated.variables(), Map.class);
        log.add("form " + targetKey + " problems "
                + validated.problems().size());
        for (JsonNode assertion : allAssertions(test)) {
            String name = firstText(assertion, "variable", "output");
            Object actual = "problems".equals(name)
                    ? validated.problems().size()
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
            case "assertVariable", "assertOutput", "assertState",
                    "assertTaskExists" -> checkInstanceAssertion(
                            tenant, targetType, instanceId, action,
                            assertions);
            default -> log.add("ignored action " + type);
        }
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
        Map<String, Object> variables = instances.variables(tenant,
                targetType, instanceId);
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
        return AbstractModelDefinitionService.text(node, field);
    }
}
