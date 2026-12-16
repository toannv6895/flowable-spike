package com.example.spike.modeling.application;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.modeling.api.SimulationRequest;
import com.example.spike.modeling.domain.ErrorCodes;
import com.example.spike.modeling.domain.ModelingDefinition;
import com.example.spike.modeling.domain.ModelingException;
import com.example.spike.modeling.domain.ModelingTypes;
import com.example.spike.serviceregistry.application.CurrentUserContext;
import com.example.spike.serviceregistry.application.ServiceExecutionService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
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
 * execute here: script tasks run in the {@link SafeExpressionEvaluator}
 * sandbox (assignments / {@code execution.setVariable} / SpEL-style
 * expressions, timeout-capped; real Groovy/JavaScript is reported as a
 * warning, never executed), service tasks call the Service Registry
 * test operation ({@code executeRaw}) with the caller's tenant/groups,
 * DMN/business-rule/decision tasks evaluate the deployed decision, and
 * HTTP tasks make the real guarded call ({@link ModelingHttpTask}).
 * Boundary events fire manually ({@code fireBoundary}), on a matching
 * service/script/HTTP error code, when a conditional boundary's
 * condition turns true, or when the simulated clock
 * ({@code advanceTime}) passes a timer boundary / intermediate timer /
 * CMMN timer event duration. User/human tasks and event listeners
 * wait for an explicit {@code complete}/{@code trigger} action.
 *
 * <p>Partial by design: process/case tasks, send/receive message
 * correlation across models and multi-instance/loop characteristics
 * are logged and passed through, not executed; a node whose real
 * execution fails keeps its token/status and the failure is in the
 * log/warnings so variables can be fixed and the step retried.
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
    record Node(String id, String type, String label,
                Map<String, String> props, Map<String, Boolean> flags) {
        String prop(String... names) {
            for (String name : names) {
                String value = props.get(name);
                if (value != null && !value.isBlank()) {
                    return value;
                }
            }
            return null;
        }

        boolean flag(String name) {
            return Boolean.TRUE.equals(flags.get(name));
        }
    }

    record Edge(String id, String source, String target, String kind,
                String condition, String standardEvent) {
    }

    /** Mutable per-call simulation state, serialised in/out. */
    static final class State {
        final List<String> tokens = new ArrayList<>();
        final Map<String, String> status = new LinkedHashMap<>();
        final Set<String> visitedNodes = new LinkedHashSet<>();
        final Set<String> visitedEdges = new LinkedHashSet<>();
        final Map<String, Integer> joinArrivals = new LinkedHashMap<>();
        final Map<String, Long> tokenSince = new LinkedHashMap<>();
        final Map<String, Long> statusSince = new LinkedHashMap<>();
        final Map<String, Object> variables = new LinkedHashMap<>();
        final List<LogEntry> log = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();
        long elapsedSeconds;
        int stepCount;
        AwaitingChoice awaitingChoice;

        void log(Node node, String kind, String note) {
            log.add(new LogEntry(node == null ? "" : node.id(),
                    node == null ? "" : node.label(), kind, note));
            if (node != null) {
                visitedNodes.add(node.id());
            }
        }
    }

    private final ModelingDefinitionService definitionService;
    private final SafeExpressionEvaluator expressions;
    private final ServiceExecutionService serviceExecutionService;
    private final CurrentUserContext userContext;
    private final DmnRuntimeService dmnRuntimeService;
    private final ModelingHttpTask httpTask;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SimulationService(ModelingDefinitionService definitionService,
                             SafeExpressionEvaluator expressions,
                             ServiceExecutionService serviceExecutionService,
                             CurrentUserContext userContext,
                             DmnRuntimeService dmnRuntimeService,
                             ModelingHttpTask httpTask) {
        this.definitionService = definitionService;
        this.expressions = expressions;
        this.serviceExecutionService = serviceExecutionService;
        this.userContext = userContext;
        this.dmnRuntimeService = dmnRuntimeService;
        this.httpTask = httpTask;
    }

    public SimulationResult step(String tenantId, String userId,
                                 Set<String> callerGroups, String type,
                                 String key, SimulationRequest request) {
        if (!ModelingTypes.BPMN.equals(type)
                && !ModelingTypes.CMMN.equals(type)) {
            throw new ModelingException(ErrorCodes.SIMULATION_INVALID, 400,
                    "Simulation supports bpmn and cmmn definitions, not '"
                            + type + "'");
        }
        ModelingDefinition definition =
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
        Caller caller = new Caller(tenantId, userId, callerGroups);
        if (ModelingTypes.BPMN.equals(type)) {
            new BpmnSimulation(this, graph, state, caller)
                    .apply(kind, action);
        } else {
            new CmmnSimulation(this, graph, state, caller)
                    .apply(kind, action);
        }
        state.stepCount++;
        return result(type, key, graph, state);
    }

    record Caller(String tenantId, String userId, Set<String> groups) {
    }

    /** Sandbox condition over the variables; null when unsupported. */
    Boolean condition(String condition, Map<String, Object> variables) {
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
        if (ModelingTypes.BPMN.equals(type)) {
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
    static final class Graph {
        final Map<String, Node> byId = new LinkedHashMap<>();
        final List<Edge> edges = new ArrayList<>();
        final Map<String, List<Edge>> outgoing = new LinkedHashMap<>();
        final Map<String, List<Edge>> incoming = new LinkedHashMap<>();

        static Graph parse(JsonNode content) {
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
        try {
            switch (node.type() == null ? "" : node.type()) {
                case "scriptTask" -> executeScript(node, state);
                case "serviceTask", "sendTask" -> {
                    if (node.prop("serviceKey") != null) {
                        executeService(caller, node, state);
                    } else if (node.prop("decisionKey") != null) {
                        executeDecision(caller, node, state);
                    } else {
                        state.log(node, "service",
                                "Service task without serviceKey: "
                                        + "passed through (partial)");
                    }
                }
                case "dmnTask", "businessRuleTask", "decisionTask" ->
                        executeDecision(caller, node, state);
                case "httpTask" -> executeHttp(node, state);
                case "processTask", "caseTask", "callActivity" ->
                        state.log(node, "call",
                                "Sub-model call not executed in "
                                        + "simulation (partial)");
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

    private void executeDecision(Caller caller, Node node, State state) {
        String decisionKey = node.prop("decisionKey", "decisionRef");
        if (decisionKey == null) {
            state.log(node, "decision",
                    "Decision task without decisionKey: passed through "
                            + "(partial)");
            return;
        }
        Map<String, Object> inputs = new LinkedHashMap<>(state.variables);
        applyMapping(node.prop("decisionMapping", "mappingIn"),
                state.variables, inputs);
        DmnRuntimeService.EvaluateResult evaluated;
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
        ModelingHttpTask.HttpConfig config = new ModelingHttpTask.HttpConfig(
                node.prop("httpMethod", "requestMethod"),
                node.prop("httpUrl", "requestUrl", "url"),
                node.prop("httpHeaders", "requestHeaders"),
                node.prop("httpBody", "requestBody"),
                node.prop("responseVariableName", "resultVariable"),
                node.prop("statusVariable"));
        try {
            ModelingHttpTask.HttpResult result = httpTask.executeHttp(
                    config, state.variables::get);
            state.variables.put(config.statusVariable() == null
                    ? "httpStatus" : config.statusVariable(),
                    result.status());
            state.variables.put(config.responseVariable() == null
                    ? "httpResponseBody" : config.responseVariable(),
                    result.body());
            state.log(node, "http", "HTTP " + result.status() + " from "
                    + config.url());
        } catch (ModelingHttpTask.HttpTaskException e) {
            throw new NodeExecutionException(e.errorCode(), e.getMessage());
        }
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
    static Long durationSeconds(String text) {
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
