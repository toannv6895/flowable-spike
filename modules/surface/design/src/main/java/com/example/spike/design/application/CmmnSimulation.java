package com.example.spike.design.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.example.spike.design.http.SimulationRequest;
import com.example.spike.design.application.SimulationService.Edge;
import com.example.spike.design.application.SimulationService.Graph;
import com.example.spike.design.application.SimulationService.Node;
import com.example.spike.design.application.SimulationService.State;
import com.example.spike.design.application.SimulationService.TimerView;

/**
 * CMMN case simulation for {@link SimulationService}: plan items move
 * waiting -&gt; available -&gt; active -&gt; completed/terminated.
 * Entry sentries (on-part standard event + if-part condition) and
 * applicability/completion-neutral rules are evaluated against the
 * variables; auto tasks (script/service/HTTP/decision) execute for
 * real on a step, human tasks and event listeners wait for
 * {@code complete}/{@code trigger}, discretionary items wait for
 * {@code trigger} (plan), timer events fire when the simulated clock
 * passes their duration, and an auto-complete stage completes once no
 * child blocks it (a completion-neutral child never blocks).
 */
public final class CmmnSimulation {

    private static final Set<String> EVENTS = Set.of(
            "userEventListener", "timerEvent", "signalEventListener",
            "variableEventListener", "genericEventListener",
            "caseFileItem");
    private static final Set<String> AUTO = Set.of(
            "scriptTask", "serviceTask", "httpTask", "decisionTask",
            "processTask", "caseTask", "task", "auditTask");
    private static final Set<String> CONTAINERS = Set.of(
            "stage", "planFragment");

    private final SimulationService service;
    private final Graph graph;
    private final State state;
    private final SimulationService.Caller caller;

    public CmmnSimulation(SimulationService service, Graph graph, State state,
                   SimulationService.Caller caller) {
        this.service = service;
        this.graph = graph;
        this.state = state;
        this.caller = caller;
    }

    public static boolean isWaiting(Node node) {
        return "humanTask".equals(node.type())
                || EVENTS.contains(node.type());
    }

    public void apply(String kind, SimulationRequest.Action action) {
        if ("reset".equals(kind) || state.status.isEmpty()) {
            reset();
            return;
        }
        switch (kind) {
            case "step" -> {
                fireDueTimers();
                runAutoTasks();
            }
            case "trigger", "complete" -> {
                String nodeId = action == null ? null : action.nodeId();
                Node node = nodeId == null ? null : graph.byId.get(nodeId);
                if (node == null || !trigger(node)) {
                    state.warnings.add(kind + ": plan item '" + nodeId
                            + "' cannot be triggered now (status "
                            + state.status.get(nodeId) + ")");
                }
            }
            case "advanceTime" -> {
                long advance = action == null
                        || action.advanceSeconds() == null
                                ? 0 : Math.max(0, action.advanceSeconds());
                state.elapsedSeconds += advance;
                state.log(null, "clock", "Simulated clock advanced to "
                        + state.elapsedSeconds + "s");
                fireDueTimers();
            }
            default -> state.warnings.add(
                    "Unknown simulation action '" + kind + "'");
        }
        afterChange();
    }

    private void reset() {
        state.status.clear();
        state.statusSince.clear();
        state.visitedNodes.clear();
        state.visitedEdges.clear();
        for (Node node : graph.byId.values()) {
            state.status.put(node.id(), "waiting");
            state.statusSince.put(node.id(), state.elapsedSeconds);
        }
        state.log(null, "case", "Case simulation started");
        afterChange();
    }

    /** User/generic event occur, plan discretionary, complete human. */
    private boolean trigger(Node node) {
        String status = state.status.get(node.id());
        // Available behind an unsatisfied entry sentry is waiting, not
        // manually startable (runtime parity): only discretionary
        // planning and manual activation may start from available.
        if ("available".equals(status) && !node.flag("discretionary")
                && !node.flag("manualActivation")
                && !entrySatisfied(node)) {
            return false;
        }
        if (EVENTS.contains(node.type())
                && ("available".equals(status) || "active".equals(status))) {
            if ("caseFileItem".equals(node.type())) {
                // Deploy compiles the item to a case variable; the
                // simulated transition creates/updates that variable.
                state.variables.putIfAbsent(node.id(),
                        java.util.Map.of("_caseFileItem", node.id()));
            }
            setStatus(node, "completed", "Event occurred");
            return true;
        }
        if ("available".equals(status)) {
            setStatus(node, "active", node.flag("discretionary")
                    ? "Discretionary item planned" : "Manually started");
            return true;
        }
        if ("active".equals(status) && !CONTAINERS.contains(node.type())) {
            if (AUTO.contains(node.type())) {
                return runAutoTask(node, true);
            }
            setStatus(node, "completed", "Completed");
            return true;
        }
        return false;
    }

    private void runAutoTasks() {
        // Snapshot: completing one may activate the next, which runs on
        // the following step (one layer per step, like BPMN tokens).
        List<Node> active = graph.byId.values().stream()
                .filter(node -> "active".equals(state.status.get(node.id())))
                .filter(node -> AUTO.contains(node.type()))
                .toList();
        for (Node node : active) {
            runAutoTask(node, false);
        }
    }

    private boolean runAutoTask(Node node, boolean completeChild) {
        String errorCode = service.executeNode(caller, node, state,
                completeChild);
        if (errorCode != null) {
            return false;
        }
        if (state.waitingExecutions.remove(node.id())) {
            // Child process/case still running: plan item stays active
            // and the next step polls / trigger completes child tasks.
            return true;
        }
        setStatus(node, "completed", "Completed");
        return true;
    }

    private void fireDueTimers() {
        for (Node node : graph.byId.values()) {
            if (!"timerEvent".equals(node.type())) {
                continue;
            }
            String status = state.status.get(node.id());
            if (!"available".equals(status) && !"active".equals(status)) {
                continue;
            }
            Long duration = SimulationService.durationSeconds(
                    node.prop("timerDuration", "timerExpression"));
            Long since = state.statusSince.get(node.id());
            if (duration != null && since != null
                    && state.elapsedSeconds - since >= duration) {
                setStatus(node, "completed",
                        "Timer occurred after " + duration + "s");
            }
        }
    }

    /** Sentry/stage bookkeeping after any change, to a fixed point. */
    private void afterChange() {
        for (int round = 0; round < graph.byId.size() + 2; round++) {
            boolean changed = applyExitSentries()
                    | activateEligible() | completeStages();
            if (!changed) {
                return;
            }
        }
    }

    private boolean activateEligible() {
        boolean changed = false;
        for (Node node : graph.byId.values()) {
            String current = state.status.get(node.id());
            if (!"waiting".equals(current)
                    && !"available".equals(current)) {
                continue;
            }
            if (!parentActive(node)) {
                continue;
            }
            if (!entrySatisfied(node)) {
                // Runtime parity: a plan item whose parent is active
                // but whose entry sentry has not fired is available
                // (milestone/task waiting on its criterion), never
                // completed/active. Containers stay waiting until
                // their own entry criterion fires.
                if (!CONTAINERS.contains(node.type())
                        && !"available".equals(current)) {
                    setStatus(node, "available",
                            "Available, waiting for entry criterion");
                    changed = true;
                }
                continue;
            }
            if ("available".equals(current)
                    && (node.flag("discretionary")
                            || EVENTS.contains(node.type())
                            || node.flag("manualActivation"))) {
                continue; // already in its resting available state
            }
            if (node.flag("discretionary")) {
                String rule = node.prop("applicabilityRule");
                if (rule != null && Boolean.FALSE.equals(
                        service.condition(rule, state.variables))) {
                    continue;
                }
                setStatus(node, "available", "Discretionary item available");
            } else if (EVENTS.contains(node.type())
                    || node.flag("manualActivation")) {
                setStatus(node, "available", "Available");
            } else if (CONTAINERS.contains(node.type())) {
                setStatus(node, "active", "Stage active");
            } else if ("milestone".equals(node.type())) {
                setStatus(node, "completed", "Milestone achieved");
            } else {
                setStatus(node, "active", "Active");
            }
            changed = true;
        }
        return changed;
    }

    private boolean parentActive(Node node) {
        String parentId = node.prop("parentId", "discretionaryParentId");
        if (parentId == null) {
            return true;
        }
        Node parent = graph.byId.get(parentId);
        if (parent == null) {
            return true;
        }
        // A plan fragment has no lifecycle: its parent stage governs.
        // A discretionary fragment that has not been planned yet does
        // not activate its children, though (runtime: they stay
        // enabled/waiting until the fragment is planned).
        if ("planFragment".equals(parent.type())) {
            if (parent.flag("discretionary")
                    && !"active".equals(state.status.get(parentId))) {
                return false;
            }
            return parentActive(parent);
        }
        return "active".equals(state.status.get(parentId));
    }

    /**
     * Entry sentries are OR-ed criteria: satisfied when any entry edge's
     * source reached the standard event and its condition holds. No
     * entry edge means eligible as soon as the parent is active.
     */
    private boolean entrySatisfied(Node node) {
        List<Edge> entry = graph.in(node.id()).stream()
                .filter(edge -> !"exit".equals(edge.kind()))
                .toList();
        if (entry.isEmpty()) {
            return true;
        }
        for (Edge edge : entry) {
            String sourceStatus = state.status.get(edge.source());
            // The on-part standard event decides which source state
            // fires the sentry: complete/occur/exit need a terminal
            // source (an active task has not completed yet); start /
            // enable fire when the source becomes active/enabled.
            String event = edge.standardEvent() == null ? ""
                    : edge.standardEvent().toLowerCase(
                            java.util.Locale.ROOT);
            boolean occurred = switch (event) {
                case "start", "manualstart" ->
                        "active".equals(sourceStatus)
                                || "completed".equals(sourceStatus);
                case "enable", "reenable" ->
                        "available".equals(sourceStatus)
                                || "active".equals(sourceStatus)
                                || "completed".equals(sourceStatus);
                case "create" -> sourceStatus != null
                        && !"waiting".equals(sourceStatus);
                default -> "completed".equals(sourceStatus)
                        || "terminated".equals(sourceStatus);
            };
            boolean condition = edge.condition() == null
                    || Boolean.TRUE.equals(service.condition(
                            edge.condition(), state.variables));
            if (occurred && condition) {
                if (edge.id() != null) {
                    state.visitedEdges.add(edge.id());
                }
                return true;
            }
        }
        return false;
    }

    private boolean applyExitSentries() {
        boolean changed = false;
        for (Edge edge : graph.edges) {
            if (!"exit".equals(edge.kind())) {
                continue;
            }
            Node target = graph.byId.get(edge.target());
            String targetStatus = state.status.get(edge.target());
            String sourceStatus = state.status.get(edge.source());
            boolean occurred = "completed".equals(sourceStatus)
                    || "terminated".equals(sourceStatus);
            boolean condition = edge.condition() == null
                    || Boolean.TRUE.equals(service.condition(
                            edge.condition(), state.variables));
            if (target != null && occurred && condition
                    && !"completed".equals(targetStatus)
                    && !"terminated".equals(targetStatus)) {
                setStatus(target, "terminated", "Exit sentry fired");
                changed = true;
            }
        }
        return changed;
    }

    private boolean completeStages() {
        boolean changed = false;
        for (Node stage : graph.byId.values()) {
            if (!CONTAINERS.contains(stage.type())
                    || !"active".equals(state.status.get(stage.id()))) {
                continue;
            }
            String completion = stage.prop("completionCondition");
            boolean conditionMet = completion != null
                    && Boolean.TRUE.equals(service.condition(completion,
                            state.variables));
            List<Node> children = childrenOf(stage);
            boolean blocked = children.stream().anyMatch(this::blocks);
            if (conditionMet || (!children.isEmpty() && !blocked)) {
                for (Node child : children) {
                    String childStatus = state.status.get(child.id());
                    if (!"completed".equals(childStatus)
                            && !"terminated".equals(childStatus)) {
                        setStatus(child, "terminated",
                                "Stage completed");
                    }
                }
                setStatus(stage, "completed", conditionMet
                        ? "Completion condition met" : "Stage completed");
                changed = true;
            }
        }
        return changed;
    }

    /** Whether a child still blocks its stage from completing. */
    private boolean blocks(Node child) {
        String status = state.status.get(child.id());
        if ("completed".equals(status) || "terminated".equals(status)) {
            return false;
        }
        if (child.flag("discretionary") && !"active".equals(status)) {
            return false;
        }
        String neutral = child.prop("completionNeutralRule");
        if (neutral != null && Boolean.TRUE.equals(
                service.condition(neutral, state.variables))) {
            return false;
        }
        // A child whose entry sentry is unsatisfied (waiting, or
        // available behind its criterion) does not block yet; an
        // available/active required child that may run does.
        if (!entrySatisfied(child)
                && !EVENTS.contains(child.type())) {
            return false;
        }
        return !"waiting".equals(status) || entrySatisfied(child);
    }

    private List<Node> childrenOf(Node stage) {
        List<Node> children = new ArrayList<>();
        for (Node node : graph.byId.values()) {
            if (stage.id().equals(node.prop("parentId"))) {
                children.add(node);
            }
        }
        return children;
    }

    private void setStatus(Node node, String status, String note) {
        state.status.put(node.id(), status);
        state.statusSince.put(node.id(), state.elapsedSeconds);
        state.log(node, status, note);
    }

    /** Pending CMMN timer events for the UI. */
    public static List<TimerView> timers(Graph graph, State state) {
        List<TimerView> timers = new ArrayList<>();
        for (Node node : graph.byId.values()) {
            if (!"timerEvent".equals(node.type())) {
                continue;
            }
            String status = state.status.get(node.id());
            Long duration = SimulationService.durationSeconds(
                    node.prop("timerDuration", "timerExpression"));
            Long since = state.statusSince.get(node.id());
            if (duration != null && since != null
                    && ("available".equals(status)
                            || "active".equals(status))) {
                timers.add(new TimerView(node.id(), null, "timerEvent",
                        Math.max(0, since + duration
                                - state.elapsedSeconds)));
            }
        }
        return timers;
    }
}
