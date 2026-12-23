package com.example.spike.design.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.example.spike.design.http.SimulationRequest;
import com.example.spike.engineshared.api.ExpressionSyntaxChecker;
import com.example.spike.design.application.SimulationService.Edge;
import com.example.spike.design.application.SimulationService.Graph;
import com.example.spike.design.application.SimulationService.Node;
import com.example.spike.design.application.SimulationService.State;
import com.example.spike.design.application.SimulationService.TimerView;

/**
 * BPMN token simulation for {@link SimulationService}: one action per
 * call, auto nodes execute for real on departure, user/receive/catch
 * nodes wait for {@code complete}, exclusive gateways pick by
 * condition or await {@code choose}, parallel joins count arrivals,
 * and boundary events fire manually, on matching error codes, on true
 * conditional boundaries, or when the simulated clock passes a timer.
 */
public final class BpmnSimulation {

    private static final Set<String> WAITING = Set.of(
            "userTask", "manualTask", "receiveTask", "intermediateMessage",
            "intermediateTimer", "signalCatch", "conditionalCatch",
            "multipleCatch", "parallelMultipleCatch");
    private static final Set<String> BOUNDARY = Set.of(
            "boundaryTimer", "boundaryError", "boundaryMessage",
            "boundaryCompensation", "boundarySignal", "boundaryEscalation",
            "boundaryConditional", "boundaryCancel", "boundaryEvent",
            "multipleBoundary");
    private static final Set<String> START = Set.of(
            "startEvent", "messageStart", "timerStart", "signalStart",
            "escalationStart", "conditionalStart", "multipleStart");
    private static final Set<String> END = Set.of(
            "endEvent", "errorEnd", "terminateEnd", "compensateEnd",
            "cancelEnd");

    private final SimulationService service;
    private final Graph graph;
    private final State state;
    private final SimulationService.Caller caller;

    public BpmnSimulation(SimulationService service, Graph graph, State state,
                   SimulationService.Caller caller) {
        this.service = service;
        this.graph = graph;
        this.state = state;
        this.caller = caller;
    }

    public static boolean isWaiting(Node node) {
        return WAITING.contains(node.type());
    }

    public static boolean isBoundary(Node node) {
        return node != null && BOUNDARY.contains(node.type());
    }

    public void apply(String kind, SimulationRequest.Action action) {
        if ("reset".equals(kind) || (state.tokens.isEmpty()
                && state.stepCount == 0 && !"advanceTime".equals(kind))) {
            // Initialising call returns the initial state; the next
            // step action advances it.
            reset();
            return;
        }
        switch (kind) {
            case "step" -> {
                fireDueBoundaries();
                List<String> current = new ArrayList<>(state.tokens);
                state.tokens.clear();
                for (String token : current) {
                    advance(token, false);
                }
            }
            case "complete" -> {
                String nodeId = action == null ? null : action.nodeId();
                if (nodeId != null && state.tokens.remove(nodeId)) {
                    advance(nodeId, true);
                } else {
                    state.warnings.add("complete: no token at '" + nodeId
                            + "'");
                }
            }
            case "choose" -> choose(action == null ? null : action.edgeId());
            case "fireBoundary" -> {
                String nodeId = action == null ? null : action.nodeId();
                Node boundary = nodeId == null ? null
                        : graph.byId.get(nodeId);
                if (boundary == null || !fireBoundary(boundary, "manual")) {
                    state.warnings.add("fireBoundary: boundary '" + nodeId
                            + "' has no active host token");
                }
            }
            case "advanceTime" -> {
                long advance = action == null
                        || action.advanceSeconds() == null
                                ? 0 : Math.max(0, action.advanceSeconds());
                state.elapsedSeconds += advance;
                state.log(null, "clock", "Simulated clock advanced to "
                        + state.elapsedSeconds + "s");
                fireDueBoundaries();
                fireDueIntermediateTimers();
            }
            default -> state.warnings.add(
                    "Unknown simulation action '" + kind + "'");
        }
        // Conditional boundaries react to variable changes from the step.
        fireConditionalBoundaries();
    }

    private void reset() {
        state.tokens.clear();
        state.tokenSince.clear();
        state.joinArrivals.clear();
        state.visitedNodes.clear();
        state.visitedEdges.clear();
        state.awaitingChoice = null;
        for (Node node : graph.byId.values()) {
            if (!START.contains(node.type())) {
                continue;
            }
            Node parent = graph.byId.get(node.prop("parentId"));
            if (parent != null && isSubProcess(parent)) {
                continue;
            }
            addToken(node);
            state.log(node, "start", "Start");
        }
        if (state.tokens.isEmpty()) {
            state.warnings.add("No start event in the graph");
        }
    }

    /** Advances one token one layer; waiting nodes stay unless forced. */
    private void advance(String nodeId, boolean forced) {
        Node node = graph.byId.get(nodeId);
        if (node == null) {
            return;
        }
        if (isWaiting(node) && !forced && !timerDue(node)) {
            // Keep the original arrival time: boundary timers measure
            // from when the host token arrived, not from this step.
            if (!state.tokens.contains(node.id())) {
                state.tokens.add(node.id());
            }
            return;
        }
        if (isSubProcess(node)) {
            Node innerStart = graph.byId.values().stream()
                    .filter(child -> node.id().equals(child.prop("parentId")))
                    .filter(child -> START.contains(child.type()))
                    .findFirst().orElse(null);
            if (innerStart != null) {
                state.log(innerStart, "subprocess",
                        "Enter subprocess " + node.label());
                addToken(innerStart);
                return;
            }
            state.log(node, "subprocess",
                    "Subprocess without inner start: passed through");
            followEdges(node);
            return;
        }
        if (END.contains(node.type())) {
            state.log(node, "end", "End of branch");
            if ("terminateEnd".equals(node.type())) {
                state.tokens.clear();
                state.tokenSince.clear();
                return;
            }
            Node parent = graph.byId.get(node.prop("parentId"));
            if (parent != null && isSubProcess(parent)) {
                state.log(parent, "subprocess",
                        "Exit subprocess " + parent.label());
                followEdges(parent);
            }
            return;
        }
        if ("linkThrow".equals(node.type())) {
            Node catchNode = graph.byId.values().stream()
                    .filter(child -> "linkCatch".equals(child.type()))
                    .filter(child -> node.prop("linkName") != null
                            && node.prop("linkName")
                                    .equals(child.prop("linkName")))
                    .findFirst().orElse(null);
            if (catchNode != null) {
                state.log(catchNode, "link",
                        "Link (" + node.prop("linkName") + ")");
                addToken(catchNode);
            } else {
                state.warnings.add("Link throw '" + node.id()
                        + "' has no matching link catch");
            }
            return;
        }
        String errorCode = service.executeNode(caller, node, state, forced);
        if (errorCode == null
                && state.waitingExecutions.remove(node.id())) {
            // Child process/case still running: token waits here and
            // the next step polls / complete completes child tasks.
            addToken(node);
            return;
        }
        if (errorCode != null) {
            if (!fireErrorBoundary(node, errorCode)) {
                // Keep the token so the step can be retried after
                // fixing variables.
                addToken(node);
            }
            return;
        }
        followEdges(node);
    }

    private void followEdges(Node node) {
        List<Edge> sequence = graph.out(node.id()).stream()
                .filter(edge -> !"association".equals(edge.kind()))
                .filter(edge -> !isBoundary(graph.byId.get(edge.target())))
                .toList();
        if (sequence.isEmpty()) {
            return;
        }
        warnInvalidConditions(sequence);
        if ("exclusiveGateway".equals(node.type()) && sequence.size() > 1) {
            Edge matched = sequence.stream()
                    .filter(edge -> Boolean.TRUE.equals(condition(edge)))
                    .findFirst().orElse(null);
            Edge fallback = sequence.stream()
                    .filter(edge -> edge.condition() == null)
                    .findFirst().orElse(null);
            if (matched != null) {
                moveAlong(matched);
                return;
            }
            boolean allKnown = sequence.stream()
                    .allMatch(edge -> edge.condition() == null
                            || condition(edge) != null);
            if (allKnown && fallback != null) {
                moveAlong(fallback);
                return;
            }
            addToken(node);
            state.awaitingChoice = new SimulationService.AwaitingChoice(
                    node.id(),
                    sequence.stream().map(Edge::id).toList());
            state.log(node, "gateway", "Awaiting path choice");
            return;
        }
        if (("inclusiveGateway".equals(node.type())
                || "complexGateway".equals(node.type()))
                && sequence.size() > 1) {
            List<Edge> matched = sequence.stream()
                    .filter(edge -> Boolean.TRUE.equals(condition(edge)))
                    .toList();
            if (!matched.isEmpty()) {
                matched.forEach(this::moveAlong);
                return;
            }
            Edge fallback = sequence.stream()
                    .filter(edge -> edge.condition() == null)
                    .findFirst().orElse(null);
            if (fallback != null) {
                moveAlong(fallback);
                return;
            }
        }
        sequence.forEach(this::moveAlong);
    }

    /**
     * A condition that does not parse evaluates to "unknown", which
     * parks the token at awaitingChoice; without a warning that looks
     * like a normal path choice instead of a broken model (§7.1,
     * NN/g #1). Warn once per flow, naming the condition and reason.
     */
    private void warnInvalidConditions(List<Edge> sequence) {
        for (Edge edge : sequence) {
            if (edge.condition() == null) {
                continue;
            }
            ExpressionSyntaxChecker.conditionProblem(edge.condition())
                    .ifPresent(reason -> {
                        String warning = "Sequence flow '" + edge.id()
                                + "' condition '" + edge.condition()
                                + "' is not a valid expression: "
                                + reason
                                + "; fix the condition or choose a "
                                + "path manually";
                        if (!state.warnings.contains(warning)) {
                            state.warnings.add(warning);
                        }
                    });
        }
    }

    private Boolean condition(Edge edge) {
        return edge.condition() == null ? null
                : serviceCondition(edge.condition());
    }

    private Boolean serviceCondition(String condition) {
        // Reuse the sandbox via the service's evaluator indirectly:
        // conditions are expressions over the variables.
        return service.condition(condition, state.variables);
    }

    private void choose(String edgeId) {
        Edge edge = graph.edges.stream()
                .filter(candidate -> candidate.id() != null
                        && candidate.id().equals(edgeId))
                .findFirst().orElse(null);
        if (edge == null || !state.tokens.remove(edge.source())) {
            state.warnings.add("choose: edge '" + edgeId
                    + "' is not available");
            return;
        }
        state.awaitingChoice = null;
        moveAlong(edge);
    }

    private void moveAlong(Edge edge) {
        if (edge.id() != null) {
            state.visitedEdges.add(edge.id());
        }
        Node target = graph.byId.get(edge.target());
        if (target == null) {
            return;
        }
        if (("parallelGateway".equals(target.type())
                || "inclusiveGateway".equals(target.type())
                || "complexGateway".equals(target.type()))
                && graph.in(target.id()).size() > 1
                && graph.out(target.id()).size() >= 1
                && graph.in(target.id()).size()
                        > graph.out(target.id()).size()) {
            int arrivals = state.joinArrivals.merge(target.id(), 1,
                    Integer::sum);
            int needed = graph.in(target.id()).size();
            state.log(target, "join", "Join " + arrivals + "/" + needed);
            if (arrivals < needed) {
                return;
            }
            state.joinArrivals.put(target.id(), 0);
        } else {
            state.log(target, "token", target.type());
        }
        addToken(target);
    }

    private void addToken(Node node) {
        if (!state.tokens.contains(node.id())) {
            state.tokens.add(node.id());
            state.tokenSince.put(node.id(), state.elapsedSeconds);
        }
        state.visitedNodes.add(node.id());
    }

    // --- Boundaries and timers ---

    private List<Node> boundariesOf(String hostId) {
        return graph.byId.values().stream()
                .filter(BpmnSimulation::isBoundary)
                .filter(node -> hostId.equals(hostId(node)))
                .toList();
    }

    /** Fires a boundary whose host holds a token. */
    private boolean fireBoundary(Node boundary, String reason) {
        String hostId = hostId(boundary);
        if (hostId == null || !state.tokens.contains(hostId)) {
            return false;
        }
        boolean interrupting = !Boolean.FALSE.equals(
                boundary.flags().get("cancelActivity"));
        if (interrupting) {
            state.tokens.remove(hostId);
            state.tokenSince.remove(hostId);
        }
        state.log(boundary, "boundary",
                "Boundary fired (" + reason + ")"
                        + (interrupting ? ", host interrupted"
                                : ", non-interrupting"));
        graph.out(boundary.id()).stream()
                .filter(edge -> !"association".equals(edge.kind()))
                .forEach(this::moveAlong);
        return true;
    }

    private boolean fireErrorBoundary(Node host, String errorCode) {
        for (Node boundary : boundariesOf(host.id())) {
            if (!"boundaryError".equals(boundary.type())) {
                continue;
            }
            String modeled = boundary.prop("errorCode");
            if (modeled == null || modeled.equals(errorCode)) {
                return fireBoundary(boundary, "error " + errorCode);
            }
        }
        return false;
    }

    private void fireConditionalBoundaries() {
        for (Node boundary : graph.byId.values()) {
            if (!"boundaryConditional".equals(boundary.type())) {
                continue;
            }
            String condition = boundary.prop("conditionExpression",
                    "condition");
            if (condition != null && Boolean.TRUE.equals(
                    serviceCondition(condition))) {
                fireBoundary(boundary, "condition " + condition);
            }
        }
    }

    private void fireDueBoundaries() {
        for (Node boundary : graph.byId.values()) {
            if (!isTimerBoundary(boundary)) {
                continue;
            }
            String hostId = hostId(boundary);
            Long duration = SimulationService.durationSeconds(
                    boundary.prop("timerDuration", "timerExpression"));
            Long since = hostId == null ? null
                    : state.tokenSince.get(hostId);
            if (duration != null && since != null
                    && state.elapsedSeconds - since >= duration) {
                fireBoundary(boundary, "timer " + duration + "s");
            }
        }
    }

    private void fireDueIntermediateTimers() {
        List<String> current = new ArrayList<>(state.tokens);
        for (String token : current) {
            Node node = graph.byId.get(token);
            if (node != null && "intermediateTimer".equals(node.type())
                    && timerDue(node)) {
                state.tokens.remove(token);
                state.log(node, "timer", "Timer fired");
                followEdges(node);
            }
        }
    }

    private boolean timerDue(Node node) {
        if (!"intermediateTimer".equals(node.type())) {
            return false;
        }
        Long duration = SimulationService.durationSeconds(
                node.prop("timerDuration", "timerExpression"));
        Long since = state.tokenSince.get(node.id());
        return duration != null && since != null
                && state.elapsedSeconds - since >= duration;
    }

    /** Pending timer boundaries + intermediate timers for the UI. */
    public static List<TimerView> timers(Graph graph, State state) {
        List<TimerView> timers = new ArrayList<>();
        for (Node node : graph.byId.values()) {
            if (isTimerBoundary(node)) {
                String hostId = hostId(node);
                Long duration = SimulationService.durationSeconds(
                        node.prop("timerDuration", "timerExpression"));
                Long since = hostId == null ? null
                        : state.tokenSince.get(hostId);
                if (duration != null && since != null
                        && state.tokens.contains(hostId)) {
                    timers.add(new TimerView(node.id(), hostId,
                            "boundaryTimer", Math.max(0,
                                    since + duration
                                            - state.elapsedSeconds)));
                }
            } else if ("intermediateTimer".equals(node.type())
                    && state.tokens.contains(node.id())) {
                Long duration = SimulationService.durationSeconds(
                        node.prop("timerDuration", "timerExpression"));
                Long since = state.tokenSince.get(node.id());
                if (duration != null && since != null) {
                    timers.add(new TimerView(node.id(), null,
                            "intermediateTimer", Math.max(0,
                                    since + duration
                                            - state.elapsedSeconds)));
                }
            }
        }
        return timers;
    }

    /** Boundary host: props.hostId, or the seed graph's attachedTo. */
    private static String hostId(Node boundary) {
        return boundary.prop("hostId", "attachedTo");
    }

    private static boolean isTimerBoundary(Node node) {
        return "boundaryTimer".equals(node.type())
                || ("boundaryEvent".equals(node.type())
                        && node.prop("timerDuration") != null);
    }

    private boolean isSubProcess(Node node) {
        return "subProcess".equals(node.type())
                || "adHocSubProcess".equals(node.type());
    }
}
