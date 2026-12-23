package com.example.spike.design.application;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.decisionservice.api.DecisionServiceEvaluation;
import com.example.spike.design.http.SimulationRequest;
import com.example.spike.bpmn.api.BpmnExecution;
import com.example.spike.cmmn.api.CmmnExecution;
import com.example.spike.dmn.api.DmnEvaluation;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.EngineDefinitionReader;
import com.example.spike.engineshared.api.EngineModelTypes;
import com.example.spike.engineshared.api.EngineTenant;
import com.example.spike.engineshared.api.JsonNodes;
import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.ExpressionEvaluation;
import com.example.spike.engineshared.api.HttpTaskExecution;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.notification.api.NotificationRuntime;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.serviceregistry.api.ServiceExecutionService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.cmmn.api.CmmnHistoryService;
import org.flowable.cmmn.api.CmmnTaskService;
import org.flowable.engine.HistoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.springframework.stereotype.Service;

/**
 * Backend simulation step API for the BPMN/CMMN editors. Stateless:
 * the client carries the state (tokens/status, variables, simulated
 * clock, visited sets) and posts one action per call to
 * {@code POST /api/modeling/definitions/{type}/{key}/simulation/step};
 * the response is the full next state plus this step's log, so the
 * frontend only renders markers and echoes state back.
 *
 * <p>Unlike the old frontend-only token simulation, auto nodes really
 * execute here: script tasks run in the {@code ExpressionEvaluation}
 * sandbox (assignments / {@code execution.setVariable} / SpEL-style
 * expressions, timeout-capped; real Groovy/JavaScript is reported as a
 * warning, never executed), service tasks call the Service Registry
 * test operation ({@code executeRaw}) with the caller's tenant/groups,
 * DMN/business-rule/decision tasks evaluate the deployed decision, and
 * HTTP tasks make the real guarded call ({@code HttpTaskExecution}).
 * Boundary events fire manually ({@code fireBoundary}), on a matching
 * service/script/HTTP error code, when a conditional boundary's
 * condition turns true, or when the simulated clock
 * ({@code advanceTime}) passes a timer boundary / intermediate timer /
 * CMMN timer event duration. User/human tasks and event listeners
 * wait for an explicit {@code complete}/{@code trigger} action.
 *
 * <p>Process tasks / call activities and case tasks also run for
 * real: the child process/case is started in the caller's tenant
 * (deploying the modeled definition first when needed) with the
 * simulation variables, the token/plan item waits while the child
 * runs (status + child variables are reported in the log and in
 * {@code __sim_<node>_status}/{@code __sim_<node>_variables}), a
 * {@code complete}/{@code trigger} action completes the child's
 * current user/human tasks, and when the child ends its variables
 * merge back (mappingOut/resultVariable when modeled). The child
 * instance id rides in {@code __sim_<node>_instanceId} because the
 * simulation state is client-carried. Partial by design:
 * send/receive message correlation across models, async jobs/timers
 * inside the child (not executed by the simulation), and
 * multi-instance/loop characteristics are logged, not executed; a
 * node whose real execution fails keeps its token/status and the
 * failure is in the log/warnings so variables can be fixed and the
 * step retried.
 */
@Service
public class SimulationService {

    public record LogEntry(String nodeId, String label, String kind,
                           String note) {
    }

    public record AwaitingChoice(String nodeId, List<String> edgeIds) {
    }

    /** A pending timer/boundary the simulated clock can fire. */
    public record TimerView(String nodeId, String hostId, String kind,
                            long dueInSeconds) {
    }

    public record SimulationResult(
            String type, String key, List<String> tokens,
            Map<String, String> status, List<String> visitedNodes,
            List<String> visitedEdges, Map<String, Integer> joinArrivals,
            Map<String, Long> tokenSince, Map<String, Long> statusSince,
            Map<String, Object> variables, long elapsedSeconds,
            int stepCount, boolean done, AwaitingChoice awaitingChoice,
            List<String> awaiting, List<TimerView> timers,
            List<LogEntry> log, List<String> warnings) {
    }

    /** One editor graph node. */
    public record Node(String id, String type, String label,
                Map<String, String> props, Map<String, Boolean> flags) {
        public String prop(String... names) {
            for (String name : names) {
                String value = props.get(name);
                if (value != null && !value.isBlank()) {
                    return value;
                }
            }
            return null;
        }

        public boolean flag(String name) {
            return Boolean.TRUE.equals(flags.get(name));
        }
    }

    public record Edge(String id, String source, String target, String kind,
                String condition, String standardEvent) {
    }

    /** Mutable per-call simulation state, serialised in/out. */
    public static final class State {
        public final List<String> tokens = new ArrayList<>();
        public final Map<String, String> status = new LinkedHashMap<>();
        public final Set<String> visitedNodes = new LinkedHashSet<>();
        public final Set<String> visitedEdges = new LinkedHashSet<>();
        public final Map<String, Integer> joinArrivals = new LinkedHashMap<>();
        public final Map<String, Long> tokenSince = new LinkedHashMap<>();
        public final Map<String, Long> statusSince = new LinkedHashMap<>();
        public final Map<String, Object> variables = new LinkedHashMap<>();
        public final Set<String> waitingExecutions = new LinkedHashSet<>();
        public final List<LogEntry> log = new ArrayList<>();
        public final List<String> warnings = new ArrayList<>();
        public long elapsedSeconds;
        public int stepCount;
        public AwaitingChoice awaitingChoice;

        public void log(Node node, String kind, String note) {
            log.add(new LogEntry(node == null ? "" : node.id(),
                    node == null ? "" : node.label(), kind, note));
            if (node != null) {
                visitedNodes.add(node.id());
            }
        }
    }

    private final EngineDefinitionReader definitionService;
    private final ExpressionEvaluation expressions;
    private final ServiceExecutionService serviceExecutionService;
    private final CurrentUserContext userContext;
    private final DmnEvaluation dmnRuntimeService;
    private final HttpTaskExecution httpTask;
    private final BpmnExecution bpmnRuntimeService;
    private final CmmnExecution cmmnRuntimeService;
    private final RuntimeService runtimeService;
    private final TaskService taskService;
    private final HistoryService historyService;
    private final org.flowable.cmmn.api.CmmnRuntimeService cmmnEngine;
    private final CmmnTaskService cmmnTaskService;
    private final CmmnHistoryService cmmnHistoryService;
    private final org.springframework.beans.factory.ObjectProvider<
            DecisionServiceEvaluation> decisionServices;
    private final org.springframework.beans.factory.ObjectProvider<
            NotificationRuntime> notifications;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SimulationService(EngineDefinitionReader definitionService,
                             ExpressionEvaluation expressions,
                             ServiceExecutionService serviceExecutionService,
                             CurrentUserContext userContext,
                             DmnEvaluation dmnRuntimeService,
                             HttpTaskExecution httpTask,
                             BpmnExecution bpmnRuntimeService,
                             CmmnExecution cmmnRuntimeService,
                             RuntimeService runtimeService,
                             TaskService taskService,
                             HistoryService historyService,
                             org.flowable.cmmn.api.CmmnRuntimeService cmmnEngine,
                             CmmnTaskService cmmnTaskService,
                             CmmnHistoryService cmmnHistoryService,
                             org.springframework.beans.factory.ObjectProvider<
                                     DecisionServiceEvaluation>
                                     decisionServices,
                             org.springframework.beans.factory.ObjectProvider<
                                     NotificationRuntime>
                                     notifications) {
        this.definitionService = definitionService;
        this.expressions = expressions;
        this.serviceExecutionService = serviceExecutionService;
        this.userContext = userContext;
        this.dmnRuntimeService = dmnRuntimeService;
        this.httpTask = httpTask;
        this.bpmnRuntimeService = bpmnRuntimeService;
        this.cmmnRuntimeService = cmmnRuntimeService;
        this.runtimeService = runtimeService;
        this.taskService = taskService;
        this.historyService = historyService;
        this.cmmnEngine = cmmnEngine;
        this.cmmnTaskService = cmmnTaskService;
        this.cmmnHistoryService = cmmnHistoryService;
        this.decisionServices = decisionServices;
        this.notifications = notifications;
    }

    public SimulationResult step(String tenantId, String userId,
                                 Set<String> callerGroups, String type,
                                 String key, SimulationRequest request) {
        if (!EngineModelTypes.BPMN.equals(type)
                && !EngineModelTypes.CMMN.equals(type)) {
            throw new EngineException(ErrorCodes.SIMULATION_INVALID, 400,
                    "Simulation supports bpmn and cmmn definitions, not '"
                            + type + "'");
        }
        EngineDefinition definition =
                definitionService.getRequired(tenantId, type, key);
        JsonNode content = request != null && request.content() != null
                && request.content().isObject()
                        ? request.content() : definition.content();
        Graph graph = Graph.parse(content);
        State state = initialState(request);
        SimulationRequest.Action action = request == null ? null
                : request.action();
        String kind = action == null || action.kind() == null
                ? "step" : action.kind();
        if (request != null && request.setVariables() != null) {
            state.variables.putAll(request.setVariables());
        }
        requireKnownAction(type, key, graph, kind, action);
        Caller caller = new Caller(tenantId, userId, callerGroups);
        if (EngineModelTypes.BPMN.equals(type)) {
            new BpmnSimulation(this, graph, state, caller)
                    .apply(kind, action);
        } else {
            new CmmnSimulation(this, graph, state, caller)
                    .apply(kind, action);
        }
        state.stepCount++;
        return result(type, key, graph, state);
    }

    /**
     * Fail-closed action validation (§7.2): an unknown action kind, or a
     * trigger/complete/fireBoundary naming a node that is not in the
     * model, is a clear error — never a 200 with unchanged status and a
     * stepCount that still advanced (wave1b runtime-3). A known node in
     * the wrong state stays a warning in the result, as before.
     */
    public static void requireKnownAction(String type, String key, Graph graph,
            String kind, SimulationRequest.Action action) {
        Set<String> kinds = EngineModelTypes.BPMN.equals(type)
                ? Set.of("step", "reset", "complete", "choose",
                        "fireBoundary", "advanceTime")
                : Set.of("step", "reset", "trigger", "complete",
                        "advanceTime");
        if (!kinds.contains(kind)) {
            throw new EngineException(ErrorCodes.SIMULATION_INVALID, 400,
                    "Unknown simulation action '" + kind + "' for "
                            + type + " '" + key + "'; use one of "
                            + kinds.stream().sorted().toList());
        }
        if (Set.of("trigger", "complete", "fireBoundary").contains(kind)) {
            String nodeId = action == null ? null : action.nodeId();
            if (nodeId == null || nodeId.isBlank()) {
                throw new EngineException(ErrorCodes.SIMULATION_INVALID,
                        400, "Simulation action '" + kind
                                + "' needs a nodeId");
            }
            if (!graph.byId.containsKey(nodeId)) {
                throw new EngineException(ErrorCodes.PLAN_ITEM_NOT_FOUND,
                        404, "Simulation node '" + nodeId
                                + "' does not exist in " + type + " '"
                                + key + "'");
            }
        }
        if ("choose".equals(kind)) {
            String edgeId = action == null ? null : action.edgeId();
            boolean known = edgeId != null && graph.edges.stream()
                    .anyMatch(edge -> edgeId.equals(edge.id()));
            if (!known) {
                throw new EngineException(ErrorCodes.SIMULATION_INVALID,
                        400, "Simulation choose needs an edgeId from the "
                                + "model; '" + edgeId + "' is not one");
            }
        }
    }

    public record Caller(String tenantId, String userId, Set<String> groups) {
    }

    /** Sandbox condition over the variables; null when unsupported. */
    public Boolean condition(String condition, Map<String, Object> variables) {
        return expressions.evaluateCondition(condition, variables);
    }

    private State initialState(SimulationRequest request) {
        State state = new State();
        if (request == null) {
            return state;
        }
        if (request.variables() != null) {
            state.variables.putAll(request.variables());
        }
        if (request.tokens() != null) {
            state.tokens.addAll(request.tokens());
        }
        if (request.status() != null) {
            state.status.putAll(request.status());
        }
        if (request.visitedNodes() != null) {
            state.visitedNodes.addAll(request.visitedNodes());
        }
        if (request.visitedEdges() != null) {
            state.visitedEdges.addAll(request.visitedEdges());
        }
        if (request.joinArrivals() != null) {
            state.joinArrivals.putAll(request.joinArrivals());
        }
        if (request.tokenSince() != null) {
            state.tokenSince.putAll(request.tokenSince());
        }
        if (request.statusSince() != null) {
            state.statusSince.putAll(request.statusSince());
        }
        state.elapsedSeconds = request.elapsedSeconds() == null
                ? 0 : request.elapsedSeconds();
        state.stepCount = request.stepCount() == null
                ? 0 : request.stepCount();
        return state;
    }

    private SimulationResult result(String type, String key, Graph graph,
                                    State state) {
        List<String> awaiting = new ArrayList<>();
        List<TimerView> timers = new ArrayList<>();
        boolean done;
        if (EngineModelTypes.BPMN.equals(type)) {
            for (String token : state.tokens) {
                Node node = graph.byId.get(token);
                if (node != null && BpmnSimulation.isWaiting(node)) {
                    awaiting.add(token);
                }
            }
            timers = BpmnSimulation.timers(graph, state);
            done = state.tokens.isEmpty() && state.awaitingChoice == null;
        } else {
            state.status.forEach((nodeId, status) -> {
                Node node = graph.byId.get(nodeId);
                if (node != null && ("available".equals(status)
                        || ("active".equals(status)
                                && CmmnSimulation.isWaiting(node)))) {
                    awaiting.add(nodeId);
                }
            });
            timers = CmmnSimulation.timers(graph, state);
            done = state.status.values().stream().allMatch(status ->
                    "completed".equals(status)
                            || "terminated".equals(status));
        }
        return new SimulationResult(type, key, List.copyOf(state.tokens),
                Map.copyOf(state.status),
                List.copyOf(state.visitedNodes),
                List.copyOf(state.visitedEdges),
                Map.copyOf(state.joinArrivals),
                Map.copyOf(state.tokenSince),
                Map.copyOf(state.statusSince),
                new LinkedHashMap<>(state.variables),
                state.elapsedSeconds, state.stepCount, done,
                state.awaitingChoice, awaiting, timers,
                List.copyOf(state.log), List.copyOf(state.warnings));
    }

    /** Editor graph parsed once per call. */
    public static final class Graph {
        public final Map<String, Node> byId = new LinkedHashMap<>();
        public final List<Edge> edges = new ArrayList<>();
        public final Map<String, List<Edge>> outgoing = new LinkedHashMap<>();
        public final Map<String, List<Edge>> incoming = new LinkedHashMap<>();

        public static Graph parse(JsonNode content) {
            Graph graph = new Graph();
            JsonNode nodes = JsonNodes.array(content, "nodes");
            if (nodes != null) {
                for (JsonNode node : nodes) {
                    String id = JsonNodes.text(node, "id");
                    if (id == null) {
                        continue;
                    }
                    Map<String, String> props = new LinkedHashMap<>();
                    Map<String, Boolean> flags = new LinkedHashMap<>();
                    collect(node, props, flags);
                    if (node.hasNonNull("props")) {
                        collect(node.get("props"), props, flags);
                    }
                    graph.byId.put(id, new Node(id,
                            JsonNodes.text(node, "type"),
                            JsonNodes.text(node, "label"), props, flags));
                }
            }
            JsonNode edges = JsonNodes.array(content, "edges");
            if (edges != null) {
                for (JsonNode edge : edges) {
                    Edge parsed = new Edge(
                            JsonNodes.text(edge, "id"),
                            JsonNodes.text(edge, "source"),
                            JsonNodes.text(edge, "target"),
                            JsonNodes.text(edge, "kind"),
                            JsonNodes.text(edge, "condition"),
                            JsonNodes.text(edge, "standardEvent"));
                    if (parsed.source() == null || parsed.target() == null) {
                        continue;
                    }
                    graph.edges.add(parsed);
                    graph.outgoing.computeIfAbsent(parsed.source(),
                            k -> new ArrayList<>()).add(parsed);
                    graph.incoming.computeIfAbsent(parsed.target(),
                            k -> new ArrayList<>()).add(parsed);
                }
            }
            return graph;
        }

        private static void collect(JsonNode node, Map<String, String> props,
                                    Map<String, Boolean> flags) {
            if (node == null || !node.isObject()) {
                return;
            }
            node.properties().forEach(entry -> {
                JsonNode value = entry.getValue();
                if (value.isString() && !value.asString().isBlank()) {
                    props.put(entry.getKey(), value.asString().trim());
                } else if (value.isBoolean()) {
                    flags.put(entry.getKey(), value.asBoolean());
                } else if (value.isNumber()) {
                    props.put(entry.getKey(), value.asString());
                }
            });
        }

        List<Edge> out(String nodeId) {
            return outgoing.getOrDefault(nodeId, List.of());
        }

        List<Edge> in(String nodeId) {
            return incoming.getOrDefault(nodeId, List.of());
        }
    }

    // --- Real node execution, shared by BPMN and CMMN ---

    /**
     * Executes one auto node for real. Returns an error code when the
     * execution failed (boundary matching / retry), null on success or
     * pass-through. Failures are logged + warned, never thrown.
     */
    String executeNode(Caller caller, Node node, State state) {
        return executeNode(caller, node, state, false);
    }

    /**
     * @param completeChild true on an explicit complete/trigger
     *        action: a running child process/case gets its current
     *        user/human tasks completed before polling again
     */
    String executeNode(Caller caller, Node node, State state,
                       boolean completeChild) {
        try {
            switch (node.type() == null ? "" : node.type()) {
                case "scriptTask" -> executeScript(node, state);
                case "serviceTask", "sendTask", "task" -> {
                    if (node.prop("notificationKey") != null) {
                        executeNotification(caller, node, state);
                    } else if (node.prop("decisionServiceKey") != null
                            || node.prop("decisionKey") != null) {
                        executeDecision(caller, node, state);
                    } else if (node.prop("serviceKey") != null) {
                        executeService(caller, node, state);
                    } else {
                        state.log(node, "service",
                                "Service task without serviceKey: "
                                        + "passed through (partial)");
                    }
                }
                case "dmnTask", "businessRuleTask", "decisionTask" ->
                        executeDecision(caller, node, state);
                case "auditTask" -> state.log(node, "audit",
                        "Audit entry simulated (type "
                                + node.prop("auditType")
                                + "); no audit row is written");
                case "httpTask" -> executeHttp(node, state);
                case "processTask", "caseTask", "callActivity" ->
                        executeSubModel(caller, node, state, completeChild);
                case "choreographyTask", "subChoreography",
                        "callChoreography" ->
                        state.log(node, "choreography",
                                "Choreography exchange simulated; deploy "
                                        + "compiles it to a send/receive "
                                        + "pair in the executable process");
                default -> {
                    // Human/event/gateway/container: no execution.
                }
            }
            return null;
        } catch (NodeExecutionException e) {
            state.log(node, "error", e.getMessage());
            state.warnings.add("Node '" + node.id() + "' failed: "
                    + e.getMessage());
            return e.errorCode();
        }
    }

    private void executeScript(Node node, State state) {
        String script = node.prop("script");
        if (script == null) {
            state.log(node, "script", "Script task without script");
            return;
        }
        try {
            Object value = expressions.runScript(script, state.variables);
            String resultVariable = node.prop("resultVariable");
            if (resultVariable != null && value != null) {
                state.variables.put(resultVariable, value);
            }
            state.log(node, "script", "Script executed (sandbox)");
        } catch (IllegalArgumentException e) {
            // Real Groovy/JS is never executed; say so instead of faking.
            state.log(node, "script",
                    "Script not executed: outside the simulation sandbox "
                            + "grammar (" + e.getMessage() + ")");
            state.warnings.add("Script of node '" + node.id()
                    + "' is outside the sandbox grammar and was not "
                    + "executed (partial)");
        }
    }

    private void executeService(Caller caller, Node node, State state) {
        String serviceKey = node.prop("serviceKey");
        String operationKey = node.prop("operationKey", "operation");
        if (operationKey == null) {
            throw new NodeExecutionException("SERVICE_OPERATION_MISSING",
                    "Service task '" + node.id() + "' has serviceKey '"
                            + serviceKey + "' but no operationKey");
        }
        Map<String, Object> inputs = new LinkedHashMap<>(state.variables);
        applyMapping(node.prop("mappingIn"), state.variables, inputs);
        CurrentUserContext.Principal previous = userContext.get();
        userContext.set(new CurrentUserContext.Principal(caller.userId(),
                caller.tenantId(), caller.groups()));
        JsonNode result;
        try {
            result = serviceExecutionService.executeRaw(serviceKey,
                    operationKey, inputs);
        } catch (RuntimeException e) {
            throw new NodeExecutionException("SERVICE_CALL_FAILED",
                    "Service " + serviceKey + "/" + operationKey
                            + " failed: " + e.getMessage());
        } finally {
            if (previous == null) {
                userContext.clear();
            } else {
                userContext.set(previous);
            }
        }
        Map<String, Object> outputs = jsonToMap(result);
        String resultVariable = node.prop("resultVariable");
        if (resultVariable != null) {
            state.variables.put(resultVariable,
                    outputs.isEmpty() ? jsonValue(result) : outputs);
        } else if (!applyMapping(node.prop("mappingOut"), outputs,
                state.variables)) {
            state.variables.putAll(outputs);
        }
        state.log(node, "service", "Service " + serviceKey + "/"
                + operationKey + " executed");
    }

    private void executeNotification(Caller caller, Node node,
                                     State state) {
        String notificationKey = node.prop("notificationKey");
        String customEventKey = node.prop("customEventKey");
        try {
            var context = NotificationRuntime.Context
                    .builder(caller.tenantId(), "custom")
                    .customEventKey(customEventKey)
                    .variables(new LinkedHashMap<>(state.variables))
                    .taskAssignee(state.variables.get("assignee") == null
                            ? null : String.valueOf(
                                    state.variables.get("assignee")))
                    .initiator(state.variables.get("initiator") == null
                            ? caller.userId() : String.valueOf(
                                    state.variables.get("initiator")))
                    .build();
            // Simulation previews only: no mail is queued.
            var outcomes = notifications.getObject().preview(
                    caller.tenantId(), notificationKey, context);
            state.variables.put("notificationStatus",
                    outcomes.isEmpty() ? "NO_ENTRY"
                            : outcomes.get(0).status());
            state.log(node, "notification",
                    "Notification '" + notificationKey
                            + "' previewed (not queued): " + outcomes);
        } catch (RuntimeException e) {
            throw new NodeExecutionException("NOTIFICATION_FAILED",
                    "Notification '" + notificationKey + "' failed: "
                            + e.getMessage());
        }
    }

    private void executeDecision(Caller caller, Node node, State state) {
        String decisionServiceKey = node.prop("decisionServiceKey");
        String decisionKey = node.prop("decisionKey", "decisionRef");
        if (decisionServiceKey != null && decisionKey != null) {
            throw new NodeExecutionException("DECISION_AMBIGUOUS",
                    "Decision task '" + node.id() + "' references both "
                            + "a decision table and a decision service");
        }
        if (decisionServiceKey != null) {
            Map<String, Object> inputs =
                    new LinkedHashMap<>(state.variables);
            applyMapping(node.prop("decisionMapping", "mappingIn"),
                    state.variables, inputs);
            Map<String, Object> outputs;
            try {
                outputs = decisionServices.getObject()
                        .evaluateOutputs(caller.tenantId(),
                                decisionServiceKey, inputs);
            } catch (RuntimeException e) {
                throw new NodeExecutionException(
                        "DECISION_SERVICE_FAILED",
                        "Decision service '" + decisionServiceKey
                                + "' failed: " + e.getMessage());
            }
            String resultVariable = node.prop("resultVariable");
            if (resultVariable != null) {
                state.variables.put(resultVariable, outputs);
            } else if (!applyMapping(node.prop("mappingOut"), outputs,
                    state.variables)) {
                state.variables.putAll(outputs);
            }
            state.log(node, "decision",
                    "Decision service '" + decisionServiceKey
                            + "' evaluated: " + outputs);
            return;
        }
        if (decisionKey == null) {
            state.log(node, "decision",
                    "Decision task without decisionKey: passed through "
                            + "(partial)");
            return;
        }
        Map<String, Object> inputs = new LinkedHashMap<>(state.variables);
        applyMapping(node.prop("decisionMapping", "mappingIn"),
                state.variables, inputs);
        DmnEvaluation.EvaluateResult evaluated;
        try {
            evaluated = dmnRuntimeService.evaluate(caller.tenantId(),
                    decisionKey, inputs);
        } catch (RuntimeException e) {
            throw new NodeExecutionException("DMN_EVALUATE_FAILED",
                    "DMN '" + decisionKey + "' failed: " + e.getMessage());
        }
        Map<String, Object> outputs = evaluated.result() == null
                ? Map.of() : evaluated.result();
        String resultVariable = node.prop("resultVariable");
        if (resultVariable != null) {
            state.variables.put(resultVariable, outputs);
        } else if (!applyMapping(node.prop("mappingOut"), outputs,
                state.variables)) {
            state.variables.putAll(outputs);
        }
        state.log(node, "decision",
                "DMN '" + decisionKey + "' evaluated: " + outputs);
    }

    private void executeHttp(Node node, State state) {
        HttpTaskExecution.HttpConfig config = new HttpTaskExecution.HttpConfig(
                node.prop("httpMethod", "requestMethod"),
                node.prop("httpUrl", "requestUrl", "url"),
                node.prop("httpHeaders", "requestHeaders"),
                node.prop("httpBody", "requestBody"),
                node.prop("responseVariableName", "resultVariable"),
                node.prop("statusVariable"));
        try {
            HttpTaskExecution.HttpResult result = httpTask.executeHttp(
                    config, state.variables::get);
            state.variables.put(config.statusVariable() == null
                    ? "httpStatus" : config.statusVariable(),
                    result.status());
            state.variables.put(config.responseVariable() == null
                    ? "httpResponseBody" : config.responseVariable(),
                    result.body());
            state.log(node, "http", "HTTP " + result.status() + " from "
                    + config.url());
        } catch (HttpTaskExecution.HttpTaskException e) {
            throw new NodeExecutionException(e.errorCode(), e.getMessage());
        }
    }

    // --- Deep simulation: process task / call activity / case task ---

    /**
     * Starts (or polls/completes) the child process/case for real.
     * While the child runs the node is marked waiting so the token /
     * plan item stays; when it ends, child variables merge back.
     */
    private void executeSubModel(Caller caller, Node node, State state,
                                 boolean completeChild) {
        boolean caseTask = "caseTask".equals(node.type());
        String called = caseTask
                ? node.prop("caseKey", "caseDefinitionKey", "caseRef",
                        "calledElement", "refKey", "referenceKey")
                : node.prop("calledElement", "processKey",
                        "processDefinitionKey", "processRef", "refKey",
                        "referenceKey");
        if (called == null) {
            throw new NodeExecutionException("CALL_ELEMENT_MISSING",
                    "Node '" + node.id() + "' (" + node.type()
                            + ") has no called element to start");
        }
        String prefix = "__sim_" + node.id().replaceAll("[^A-Za-z0-9_]", "_");
        String instanceVariable = prefix + "_instanceId";
        Object existing = state.variables.get(instanceVariable);
        String instanceId = existing instanceof String text
                && !text.isBlank() ? text : null;
        if (instanceId == null) {
            instanceId = caseTask
                    ? startChildCase(caller, node, called, state)
                    : startChildProcess(caller, node, called, state);
            state.variables.put(instanceVariable, instanceId);
            state.log(node, "call", "Started child "
                    + (caseTask ? "case" : "process") + " '" + called
                    + "' instance " + instanceId);
        } else if (completeChild) {
            int completed = caseTask
                    ? completeChildCaseTasks(node, instanceId, state)
                    : completeChildProcessTasks(node, instanceId, state);
            state.log(node, "call", "Completed " + completed
                    + " child task(s) of instance " + instanceId);
        }
        SubModelStatus status = caseTask
                ? pollChildCase(instanceId)
                : pollChildProcess(instanceId);
        if (status == null) {
            state.variables.remove(instanceVariable);
            throw new NodeExecutionException("SUBMODEL_NOT_FOUND",
                    "Child instance " + instanceId + " of node '"
                            + node.id() + "' no longer exists");
        }
        state.variables.put(prefix + "_status",
                status.running() ? "running" : "completed");
        state.variables.put(prefix + "_variables",
                jsonSafeVariables(status.variables()));
        if (status.running()) {
            state.waitingExecutions.add(node.id());
            state.log(node, "call", "Child '" + called + "' instance "
                    + instanceId + " still running at "
                    + status.activities() + " variables="
                    + jsonSafeVariables(status.variables()));
            return;
        }
        state.variables.remove(instanceVariable);
        Map<String, Object> outputs = new LinkedHashMap<>();
        status.variables().forEach((name, value) -> {
            if (!name.startsWith("__")) {
                outputs.put(name, value);
            }
        });
        String resultVariable = node.prop("resultVariable");
        if (resultVariable != null) {
            state.variables.put(resultVariable,
                    jsonSafeVariables(outputs));
        } else if (!applyMapping(node.prop("mappingOut"), outputs,
                state.variables)) {
            state.variables.putAll(jsonSafeVariables(outputs));
        }
        state.log(node, "call", "Child '" + called + "' instance "
                + instanceId + " completed, variables=" + outputs.keySet());
    }

    private record SubModelStatus(boolean running, List<String> activities,
                                  Map<String, Object> variables) {
    }

    private Map<String, Object> childInputs(Node node, State state) {
        Map<String, Object> inputs = new LinkedHashMap<>();
        state.variables.forEach((name, value) -> {
            if (!name.startsWith("__sim_")) {
                inputs.put(name, value);
            }
        });
        applyMapping(node.prop("mappingIn"), state.variables, inputs);
        return inputs;
    }

    private String startChildProcess(Caller caller, Node node, String called,
                                     State state) {
        Map<String, Object> inputs = childInputs(node, state);
        try {
            return bpmnRuntimeService.start(caller.tenantId(), called,
                    inputs, caller.groups(), null)
                    .processInstanceId();
        } catch (EngineException e) {
            if (e.getStatus() != 404) {
                throw new NodeExecutionException("SUBMODEL_START_FAILED",
                        "Child process '" + called + "' failed to start: "
                                + e.getMessage());
            }
            // No modeling definition: try an engine-deployed process.
            try {
                String engineTenant =
                        EngineTenant.engineTenantId(caller.tenantId());
                var instance = engineTenant == null
                        ? runtimeService.startProcessInstanceByKey(called,
                                inputs)
                        : runtimeService.startProcessInstanceByKeyAndTenantId(
                                called, inputs, engineTenant);
                return instance.getId();
            } catch (RuntimeException engineError) {
                throw new NodeExecutionException("SUBMODEL_START_FAILED",
                        "Child process '" + called + "' is neither a "
                                + "modeling definition nor deployed in "
                                + "the engine: " + engineError.getMessage());
            }
        }
    }

    private String startChildCase(Caller caller, Node node, String called,
                                  State state) {
        Map<String, Object> inputs = childInputs(node, state);
        try {
            return cmmnRuntimeService.start(caller.tenantId(), called,
                    inputs, caller.groups(), null).caseInstanceId();
        } catch (EngineException e) {
            if (e.getStatus() != 404) {
                throw new NodeExecutionException("SUBMODEL_START_FAILED",
                        "Child case '" + called + "' failed to start: "
                                + e.getMessage());
            }
            try {
                String tenant = caller.tenantId() == null
                        || caller.tenantId().isBlank() ? "default"
                                : caller.tenantId();
                return cmmnEngine.createCaseInstanceBuilder()
                        .caseDefinitionKey(called)
                        .tenantId(tenant)
                        .variables(inputs)
                        .start().getId();
            } catch (RuntimeException engineError) {
                throw new NodeExecutionException("SUBMODEL_START_FAILED",
                        "Child case '" + called + "' is neither a "
                                + "modeling definition nor deployed in "
                                + "the engine: " + engineError.getMessage());
            }
        }
    }

    private int completeChildProcessTasks(Node node, String instanceId,
                                          State state) {
        var tasks = taskService.createTaskQuery()
                .processInstanceId(instanceId).list();
        for (var task : tasks) {
            taskService.complete(task.getId(), childInputs(node, state));
        }
        if (tasks.isEmpty()) {
            state.warnings.add("Node '" + node.id() + "' child instance "
                    + instanceId + " has no user task to complete "
                    + "(waiting on an event/timer/async job, which the "
                    + "simulation does not execute)");
        }
        return tasks.size();
    }

    private int completeChildCaseTasks(Node node, String instanceId,
                                       State state) {
        var tasks = cmmnTaskService.createTaskQuery()
                .caseInstanceId(instanceId).list();
        for (var task : tasks) {
            cmmnTaskService.complete(task.getId(),
                    childInputs(node, state));
        }
        if (tasks.isEmpty()) {
            state.warnings.add("Node '" + node.id() + "' child case "
                    + instanceId + " has no human task to complete");
        }
        return tasks.size();
    }

    private SubModelStatus pollChildProcess(String instanceId) {
        var instance = runtimeService.createProcessInstanceQuery()
                .processInstanceId(instanceId).singleResult();
        if (instance != null) {
            return new SubModelStatus(true,
                    runtimeService.getActiveActivityIds(instanceId),
                    runtimeService.getVariables(instanceId));
        }
        var historic = historyService.createHistoricProcessInstanceQuery()
                .processInstanceId(instanceId).singleResult();
        if (historic == null) {
            return null;
        }
        Map<String, Object> variables = new LinkedHashMap<>();
        historyService.createHistoricVariableInstanceQuery()
                .processInstanceId(instanceId).list()
                .forEach(variable -> variables.put(
                        variable.getVariableName(),
                        variable.getValue()));
        return new SubModelStatus(false, List.of(), variables);
    }

    private SubModelStatus pollChildCase(String instanceId) {
        var instance = cmmnEngine.createCaseInstanceQuery()
                .caseInstanceId(instanceId).singleResult();
        if (instance != null) {
            List<String> activities = cmmnEngine
                    .createPlanItemInstanceQuery()
                    .caseInstanceId(instanceId).list().stream()
                    .filter(item -> "active".equals(item.getState())
                            || "available".equals(item.getState())
                            || "enabled".equals(item.getState()))
                    .map(item -> item.getPlanItemDefinitionId())
                    .toList();
            return new SubModelStatus(true, activities,
                    cmmnEngine.getVariables(instanceId));
        }
        var historic = cmmnHistoryService
                .createHistoricCaseInstanceQuery()
                .caseInstanceId(instanceId).singleResult();
        if (historic == null) {
            return null;
        }
        Map<String, Object> variables = new LinkedHashMap<>();
        cmmnHistoryService.createHistoricVariableInstanceQuery()
                .caseInstanceId(instanceId).list()
                .forEach(variable -> variables.put(
                        variable.getVariableName(),
                        variable.getValue()));
        return new SubModelStatus(false, List.of(), variables);
    }

    /** Variables as JSON-friendly values; others stringified. */
    private Map<String, Object> jsonSafeVariables(
            Map<String, Object> variables) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (variables != null) {
            variables.forEach((name, value) ->
                    result.put(name, jsonSafe(value)));
        }
        return result;
    }

    private Object jsonSafe(Object value) {
        if (value == null || value instanceof String
                || value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((k, v) -> result.put(String.valueOf(k),
                    jsonSafe(v)));
            return result;
        }
        if (value instanceof Iterable<?> iterable) {
            List<Object> result = new ArrayList<>();
            iterable.forEach(item -> result.add(jsonSafe(item)));
            return result;
        }
        return String.valueOf(value);
    }

    /** {@code source=target; a=b} mapping; true when a mapping applied. */
    boolean applyMapping(String mapping, Map<String, Object> from,
                         Map<String, Object> to) {
        if (mapping == null || mapping.isBlank()) {
            return false;
        }
        boolean applied = false;
        for (String part : mapping.split(";")) {
            String[] pair = part.split("=", 2);
            if (pair.length == 2 && from.containsKey(pair[0].trim())) {
                to.put(pair[1].trim(), from.get(pair[0].trim()));
                applied = true;
            }
        }
        return applied;
    }

    private Map<String, Object> jsonToMap(JsonNode node) {
        if (node == null || !node.isObject()) {
            return Map.of();
        }
        return objectMapper.convertValue(node,
                new tools.jackson.core.type.TypeReference<>() {
                });
    }

    private Object jsonValue(JsonNode node) {
        return node == null ? null
                : objectMapper.convertValue(node, Object.class);
    }

    /** ISO-8601 duration to seconds, or null when unparseable. */
    public static Long durationSeconds(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Duration.parse(text.trim()).getSeconds();
        } catch (RuntimeException e) {
            return null;
        }
    }

    static final class NodeExecutionException extends RuntimeException {
        private final String errorCode;

        NodeExecutionException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        String errorCode() {
            return errorCode;
        }
    }
}
