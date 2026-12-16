package com.example.spike.modeling.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.example.spike.modeling.domain.ProblemIds;
import com.example.spike.modeling.domain.ValidationProblem;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Validates CMMN editor content: a plan-item graph
 * {@code {nodes:[{id,type,label,parentId,props}], edges:[{id,source,target}],
 * sentries:[{id,kind:entry|exit,targetId,sourceId,standardEvent,condition}]}}
 * plus XML well-formedness / case-id agreement when XML is supplied.
 *
 * <p>Node types are {@code stage}, {@code humanTask}, {@code processTask},
 * {@code caseTask}, {@code decisionTask}, {@code userEventListener},
 * {@code milestone}, {@code timerEvent} (alias {@code timerEventListener})
 * and {@code planFragment}; type names are matched leniently
 * ({@code cmmn:HumanTask} / {@code human-task} count as {@code humanTask})
 * and node properties may sit flat on the node or under {@code props},
 * mirroring the BPMN editor schema. A node's parent, when present, must be
 * a stage (or plan fragment) and the parent chain must not cycle. Sentries
 * may also arrive as {@code entrySentries}/{@code exitSentries} arrays or
 * carry an {@code onParts} list; a sentry needs a known target and either a
 * known source plan item or an if-part condition. Missing
 * process/case/decision references and timer expressions are warnings (the
 * graph can still be saved as a draft), like the BPMN validator's
 * reference warnings.
 */
@Component
public class CmmnValidator {

    private static final String STAGE = "stage";
    private static final String PLAN_FRAGMENT = "planfragment";
    private static final String HUMAN_TASK = "humantask";
    private static final String PROCESS_TASK = "processtask";
    private static final String CASE_TASK = "casetask";
    private static final String DECISION_TASK = "decisiontask";
    private static final String TIMER_EVENT = "timerevent";

    private static final Set<String> NODE_TYPES = Set.of(
            STAGE, HUMAN_TASK, PROCESS_TASK, CASE_TASK, DECISION_TASK,
            "usereventlistener", "milestone", TIMER_EVENT, PLAN_FRAGMENT);

    /** CMMN standard events (normalised: lower-case, letters only). */
    private static final Set<String> STANDARD_EVENTS = Set.of(
            "create", "enable", "disable", "reenable", "start", "manualstart",
            "suspend", "resume", "parentsuspend", "parentresume", "complete",
            "fault", "terminate", "exit", "occur");

    private static final String KIND_ENTRY = "entry";
    private static final String KIND_EXIT = "exit";

    private final XmlInspector xmlInspector;

    public CmmnValidator(XmlInspector xmlInspector) {
        this.xmlInspector = xmlInspector;
    }

    public List<ValidationProblem> validate(String key, JsonNode content, String xml) {
        List<ValidationProblem> problems = new ArrayList<>();
        if (!JsonNodes.isObject(content)) {
            problems.add(ValidationProblem.error(ProblemIds.CONTENT_MISSING,
                    "CMMN content object is required"));
        } else {
            validateGraph(content, problems);
        }
        validateXml(key, xml, problems);
        return problems;
    }

    private void validateGraph(JsonNode content, List<ValidationProblem> problems) {
        JsonNode nodes = JsonNodes.array(content, "nodes");
        if (JsonNodes.size(nodes) == 0) {
            problems.add(ValidationProblem.error(ProblemIds.CMMN_NODES_EMPTY,
                    "At least one plan item node is required"));
            return;
        }
        Map<String, JsonNode> nodesById = new HashMap<>();
        Map<String, String> typesById = new HashMap<>();
        for (JsonNode node : nodes) {
            String id = JsonNodes.text(node, "id");
            if (id == null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_NODE_ID_MISSING,
                        "Every node needs an id"));
                continue;
            }
            if (nodesById.putIfAbsent(id, node) != null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_NODE_ID_DUPLICATE,
                        "Duplicate node id '" + id + "'"));
                continue;
            }
            String type = normalizedType(JsonNodes.text(node, "type"));
            typesById.put(id, type);
            if (!NODE_TYPES.contains(type)) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_NODE_TYPE_UNKNOWN,
                        "Node '" + id + "' has unknown CMMN type '"
                                + JsonNodes.text(node, "type") + "'"));
            }
        }
        validateParents(nodesById, typesById, problems);
        validateNodeReferences(nodesById, typesById, problems);
        validateEdges(content, nodesById, problems);
        validateSentries(content, nodesById, typesById, problems);
    }

    /** Parent must exist, be a stage/plan fragment, and not form a cycle. */
    private void validateParents(Map<String, JsonNode> nodesById,
            Map<String, String> typesById, List<ValidationProblem> problems) {
        Map<String, String> parentById = new HashMap<>();
        Map<String, Integer> childCount = new HashMap<>();
        for (Map.Entry<String, JsonNode> entry : nodesById.entrySet()) {
            String id = entry.getKey();
            String parentId = propsText(entry.getValue(),
                    "parentId", "parent", "stageId", "containerId");
            if (parentId == null) {
                continue;
            }
            parentById.put(id, parentId);
            childCount.merge(parentId, 1, Integer::sum);
            if (!nodesById.containsKey(parentId)) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_PARENT_UNKNOWN,
                        "Node '" + id + "' parent '" + parentId + "' is not a node"));
            } else if (!isContainer(typesById.get(parentId))) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_PARENT_NOT_STAGE,
                        "Node '" + id + "' parent '" + parentId
                                + "' is not a stage or plan fragment"));
            }
        }
        Set<String> cycleReported = new HashSet<>();
        for (String id : nodesById.keySet()) {
            Set<String> seen = new HashSet<>();
            String current = id;
            while (current != null && parentById.containsKey(current)) {
                if (!seen.add(current)) {
                    if (cycleReported.add(current)) {
                        problems.add(ValidationProblem.error(ProblemIds.CMMN_PARENT_CYCLE,
                                "Parent chain of node '" + id + "' cycles at '"
                                        + current + "'"));
                    }
                    break;
                }
                current = parentById.get(current);
            }
        }
        for (Map.Entry<String, String> entry : typesById.entrySet()) {
            if (childCount.getOrDefault(entry.getKey(), 0) > 0) {
                continue;
            }
            if (STAGE.equals(entry.getValue())) {
                problems.add(ValidationProblem.warning(ProblemIds.CMMN_STAGE_EMPTY,
                        "Stage '" + entry.getKey() + "' contains no plan items"));
            } else if (PLAN_FRAGMENT.equals(entry.getValue())) {
                problems.add(ValidationProblem.warning(ProblemIds.CMMN_PLAN_FRAGMENT_EMPTY,
                        "Plan fragment '" + entry.getKey() + "' contains no plan items"));
            }
        }
    }

    /** Reference/timer/assignee configuration warnings per node type. */
    private void validateNodeReferences(Map<String, JsonNode> nodesById,
            Map<String, String> typesById, List<ValidationProblem> problems) {
        for (Map.Entry<String, JsonNode> entry : nodesById.entrySet()) {
            String id = entry.getKey();
            JsonNode node = entry.getValue();
            switch (typesById.getOrDefault(id, "")) {
                case PROCESS_TASK -> {
                    if (propsText(node, "processKey", "processDefinitionKey", "processRef",
                            "calledElement", "refKey", "referenceKey") == null) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_PROCESS_REFERENCE_MISSING,
                                "Process task '" + id + "' has no process reference"));
                    }
                }
                case CASE_TASK -> {
                    if (propsText(node, "caseKey", "caseDefinitionKey", "caseRef",
                            "calledElement", "refKey", "referenceKey") == null) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_CASE_REFERENCE_MISSING,
                                "Case task '" + id + "' has no case reference"));
                    }
                }
                case DECISION_TASK -> {
                    if (propsText(node, "decisionKey", "decisionTableKey", "decisionRef",
                            "decisionTableReferenceKey", "refKey", "referenceKey") == null) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_DECISION_REFERENCE_MISSING,
                                "Decision task '" + id + "' has no decision reference"));
                    }
                }
                case TIMER_EVENT -> {
                    if (propsText(node, "timerDuration", "duration", "timeDuration",
                            "timerExpression", "timerDate", "timeDate",
                            "timerCycle", "timeCycle") == null) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_TIMER_EXPRESSION_MISSING,
                                "Timer event '" + id + "' has no timer expression"));
                    }
                }
                case HUMAN_TASK -> {
                    if (propsText(node, "assignee", "candidateUsers", "candidateGroups",
                            "owner") == null) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_HUMAN_TASK_ASSIGNEE_MISSING,
                                "Human task '" + id + "' has no assignee or candidates"));
                    }
                }
                default -> {
                    // stage / planFragment / milestone / userEventListener:
                    // no required reference configuration.
                }
            }
        }
    }

    private void validateEdges(JsonNode content, Map<String, JsonNode> nodesById,
            List<ValidationProblem> problems) {
        JsonNode edges = JsonNodes.array(content, "edges");
        if (edges == null) {
            return;
        }
        for (JsonNode edge : edges) {
            String edgeId = JsonNodes.text(edge, "id");
            String source = JsonNodes.text(edge, "source");
            String target = JsonNodes.text(edge, "target");
            if (source == null || !nodesById.containsKey(source)) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_EDGE_SOURCE_UNKNOWN,
                        "Edge '" + edgeId + "' source '" + source + "' is not a node"));
            }
            if (target == null || !nodesById.containsKey(target)) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_EDGE_TARGET_UNKNOWN,
                        "Edge '" + edgeId + "' target '" + target + "' is not a node"));
            }
        }
    }

    private void validateSentries(JsonNode content, Map<String, JsonNode> nodesById,
            Map<String, String> typesById, List<ValidationProblem> problems) {
        List<Sentry> sentries = new ArrayList<>();
        collectSentries(JsonNodes.array(content, "sentries"), null, sentries);
        collectSentries(JsonNodes.array(content, "entrySentries"), KIND_ENTRY, sentries);
        collectSentries(JsonNodes.array(content, "exitSentries"), KIND_EXIT, sentries);

        Set<String> sentryIds = new HashSet<>();
        for (Sentry sentry : sentries) {
            if (sentry.id() == null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_ID_MISSING,
                        "Every sentry needs an id"));
            } else if (!sentryIds.add(sentry.id())) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_ID_DUPLICATE,
                        "Duplicate sentry id '" + sentry.id() + "'"));
            }
            String label = sentry.id() == null ? "<no id>" : sentry.id();
            if (sentry.kind() == null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_KIND_INVALID,
                        "Sentry '" + label + "' kind must be entry or exit"));
            }
            if (sentry.targetId() == null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_TARGET_MISSING,
                        "Sentry '" + label + "' has no target plan item"));
            } else if (!nodesById.containsKey(sentry.targetId())) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_TARGET_UNKNOWN,
                        "Sentry '" + label + "' target '" + sentry.targetId()
                                + "' is not a node"));
            } else if (KIND_EXIT.equals(sentry.kind())
                    && !isContainer(typesById.get(sentry.targetId()))) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_SENTRY_EXIT_TARGET_NOT_STAGE,
                        "Exit sentry '" + label + "' target '" + sentry.targetId()
                                + "' is not a stage or plan fragment"));
            }
            if (sentry.sources().isEmpty() && sentry.condition() == null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_SOURCE_MISSING,
                        "Sentry '" + label + "' needs a source plan item or a condition"));
            }
            for (Source source : sentry.sources()) {
                if (source.sourceId() == null
                        || !nodesById.containsKey(source.sourceId())) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_SENTRY_SOURCE_UNKNOWN,
                            "Sentry '" + label + "' source '" + source.sourceId()
                                    + "' is not a node"));
                } else if (source.sourceId().equals(sentry.targetId())) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_SENTRY_SOURCE_EQUALS_TARGET,
                            "Sentry '" + label + "' source and target are both '"
                                    + source.sourceId() + "'"));
                }
                if (source.standardEvent() != null
                        && !STANDARD_EVENTS.contains(normalizedType(source.standardEvent()))) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.CMMN_SENTRY_EVENT_INVALID,
                            "Sentry '" + label + "' standard event '"
                                    + source.standardEvent() + "' is not a CMMN event"));
                }
            }
            String condition = sentry.condition();
            if (condition != null && condition.startsWith("${") && !condition.endsWith("}")) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_SENTRY_CONDITION_INVALID,
                        "Sentry '" + label + "' condition '" + condition
                                + "' is not a closed ${...} expression"));
            }
        }
    }

    private record Source(String sourceId, String standardEvent) {
    }

    private record Sentry(String id, String kind, String targetId,
                          List<Source> sources, String condition) {
    }

    private void collectSentries(JsonNode array, String forcedKind, List<Sentry> sentries) {
        if (array == null) {
            return;
        }
        for (JsonNode node : array) {
            String kind = forcedKind != null ? forcedKind
                    : normalizedKind(propsText(node, "kind", "type", "criterion"));
            List<Source> sources = new ArrayList<>();
            JsonNode onParts = JsonNodes.array(node, "onParts");
            if (onParts != null) {
                for (JsonNode onPart : onParts) {
                    sources.add(new Source(
                            propsText(onPart, "sourceId", "source", "sourceRef"),
                            propsText(onPart, "standardEvent", "event")));
                }
            } else {
                String sourceId = propsText(node, "sourceId", "source", "sourceRef");
                if (sourceId != null) {
                    sources.add(new Source(sourceId,
                            propsText(node, "standardEvent", "event")));
                }
            }
            sentries.add(new Sentry(
                    JsonNodes.text(node, "id"),
                    kind,
                    propsText(node, "targetId", "target", "targetRef", "planItemId"),
                    sources,
                    propsText(node, "condition", "ifPart", "conditionExpression")));
        }
    }

    /** entry/entryCriterion -> entry, exit/exitCriterion -> exit, absent -> entry. */
    private String normalizedKind(String kind) {
        if (kind == null) {
            return KIND_ENTRY;
        }
        String normalized = normalizedType(kind);
        if (normalized.contains(KIND_ENTRY)) {
            return KIND_ENTRY;
        }
        if (normalized.contains(KIND_EXIT)) {
            return KIND_EXIT;
        }
        return null;
    }

    private boolean isContainer(String type) {
        return STAGE.equals(type) || PLAN_FRAGMENT.equals(type);
    }

    /** First non-blank string among {@code fields}, flat on the node or under props. */
    private String propsText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = JsonNodes.text(node, field);
            if (value == null && node != null && node.hasNonNull("props")) {
                value = JsonNodes.text(node.get("props"), field);
            }
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private void validateXml(String key, String xml, List<ValidationProblem> problems) {
        if (xml == null || xml.isBlank()) {
            return;
        }
        xmlInspector.wellFormednessProblem(xml).ifPresent(message -> problems.add(
                ValidationProblem.error(ProblemIds.XML_NOT_WELL_FORMED,
                        "XML is not well-formed: " + message)));
        if (key != null) {
            var caseId = xmlInspector.firstElementId(xml, "case");
            if (caseId.isEmpty() || !caseId.get().equals(key)) {
                problems.add(ValidationProblem.warning(ProblemIds.XML_ID_MISMATCH,
                        "CMMN case id '" + caseId.orElse("<none>")
                                + "' differs from key '" + key + "'"));
            }
        }
    }

    /**
     * {@code cmmn:HumanTask} / {@code human-task} -> {@code humantask};
     * {@code timerEventListener} is an alias of the editor's {@code timerEvent}.
     */
    private String normalizedType(String type) {
        if (type == null) {
            return "";
        }
        String local = type.substring(type.lastIndexOf(':') + 1);
        String normalized = local.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        return "timereventlistener".equals(normalized) ? TIMER_EVENT : normalized;
    }
}
