package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.XmlDom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.ExpressionSyntaxChecker;
import com.example.spike.engineshared.api.JsonNodes;
import com.example.spike.engineshared.api.SrReferenceKeys;
import tools.jackson.databind.JsonNode;

/**
 * Graph (editor content) rules of {@link BpmnValidator}: node/edge
 * structure, reachability, implementation and expression/timer fields,
 * plus the shared graph property accessors other families call.
 *
 * <p>Step 7f validator registry split: rule methods moved
 * verbatim from BpmnValidator; only the explicit
 * {@link BpmnValidationContext} parameter, ctx field access
 * and cross-family qualification changed. Problem order,
 * message and severity are behaviour and unchanged.
 */
final class BpmnGraphRules {

    private BpmnGraphRules() {
    }

    static void validateGraph(BpmnValidationContext ctx, String tenantId, String key, JsonNode content,
                               String xml,
                               List<ValidationProblem> problems) {
        JsonNode nodes = JsonNodes.array(content, "nodes");
        JsonNode edges = ctx.edges = JsonNodes.array(content, "edges");
        if (JsonNodes.size(nodes) == 0) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_NODES_EMPTY,
                    "At least one node is required"));
            return;
        }
        Set<String> nodeIds = new HashSet<>();
        Map<String, JsonNode> nodesById = ctx.nodesById = new HashMap<>();
        Map<String, String> typesById = ctx.typesById = new HashMap<>();
        boolean hasStart = false;
        boolean hasEnd = false;
        List<JsonNode> boundaryNodes = new ArrayList<>();
        for (JsonNode node : nodes) {
            String id = JsonNodes.text(node, "id");
            if (id == null) {
                problems.add(ValidationProblem.error(ProblemIds.BPMN_NODE_ID_MISSING,
                        "Every node needs an id"));
                continue;
            }
            if (!nodeIds.add(id)) {
                problems.add(ValidationProblem.error(ProblemIds.BPMN_NODE_ID_DUPLICATE,
                        "Duplicate node id '" + id + "'"));
            }
            String type = normalizedType(ctx, JsonNodes.text(node, "type"));
            nodesById.put(id, node);
            typesById.put(id, type);
            if (!KNOWN_TYPES.contains(type)) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_NODE_TYPE_UNKNOWN,
                        "Node '" + id + "' has unknown BPMN type '"
                                + JsonNodes.text(node, "type") + "'"));
            }
            String parentId = propsText(ctx, node, "parentId");
            String parentType = parentId == null ? null : typesById.get(parentId);
            boolean inSubProcess = "subprocess".equals(parentType)
                    || "adhocsubprocess".equals(parentType)
                    || "transaction".equals(parentType);
            if (type.contains("start") && !inSubProcess) {
                hasStart = true;
            }
            if (type.contains("end") && !inSubProcess) {
                hasEnd = true;
            }
            if (type.contains("boundary")) {
                boundaryNodes.add(node);
            }
        }
        // A pure choreography diagram has no process start/end:
        // the compiler synthesises them around the exchange
        // (REV-IDREF8 guard), so requiring them blocks a
        // deployable model.
        boolean pureChoreography = typesById.values().stream()
                .anyMatch(type -> type.contains("choreography"))
                && typesById.values().stream().allMatch(type ->
                        type.contains("choreography")
                                || Set.of("pool", "lane",
                                        "textannotation", "group",
                                        "dataobject", "datastore")
                                        .contains(type));
        if (!hasStart && !pureChoreography) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_START_MISSING,
                    "Process has no start event"));
        }
        if (!hasEnd && !pureChoreography) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_END_MISSING,
                    "Process has no end event"));
        }
        for (JsonNode boundary : boundaryNodes) {
            String attachedTo = JsonNodes.text(boundary, "attachedTo");
            if (attachedTo == null) {
                attachedTo = JsonNodes.text(boundary, "attachedToRef");
            }
            if (attachedTo == null && boundary.hasNonNull("props")) {
                // Editor graph schema: props.hostId là task chủ của boundary.
                attachedTo = JsonNodes.text(boundary.get("props"), "hostId");
            }
            String id = JsonNodes.text(boundary, "id");
            if (attachedTo == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_BOUNDARY_ATTACHED_TO_MISSING,
                        "Boundary event '" + id + "' has no attachedTo"));
            } else if (!nodeIds.contains(attachedTo)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_BOUNDARY_ATTACHED_TO_UNKNOWN,
                        "Boundary event '" + id + "' is attached to unknown node '"
                                + attachedTo + "'"));
            }
        }
        BpmnGraphExtendedRules.validateExtended(ctx, tenantId, key, nodesById, typesById, xml, problems);
        if (edges != null) {
            Set<String> edgeIds = new HashSet<>();
            for (JsonNode edge : edges) {
                String edgeId = JsonNodes.text(edge, "id");
                if (edgeId != null && !edgeIds.add(edgeId)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_EDGE_ID_DUPLICATE,
                            "Duplicate edge id '" + edgeId
                                    + "'; XML element ids must be unique"));
                }
                String condition = JsonNodes.text(edge, "condition");
                if (condition != null && !condition.isBlank()) {
                    ExpressionSyntaxChecker.conditionProblem(condition)
                            .ifPresent(reason -> problems.add(
                                    ValidationProblem.error(
                                            ProblemIds.BPMN_CONDITION_INVALID,
                                            "Sequence flow '" + edgeId
                                                    + "' condition '"
                                                    + condition
                                                    + "' is not a valid "
                                                    + "expression: " + reason)));
                }
                String source = JsonNodes.text(edge, "source");
                String target = JsonNodes.text(edge, "target");
                if (source == null || !nodeIds.contains(source)) {
                    problems.add(ValidationProblem.error(ProblemIds.BPMN_EDGE_SOURCE_UNKNOWN,
                            source == null ? "Edge '" + edgeId + "' is missing its source"
                                : "Edge '" + edgeId + "' source '" + source
                                        + "' is not a node"));
                }
                if (target == null || !nodeIds.contains(target)) {
                    problems.add(ValidationProblem.error(ProblemIds.BPMN_EDGE_TARGET_UNKNOWN,
                            target == null ? "Edge '" + edgeId + "' is missing its target"
                                : "Edge '" + edgeId + "' target '" + target
                                        + "' is not a node"));
                }
                if ("message".equals(JsonNodes.text(edge, "kind"))
                        && source != null && target != null) {
                    String sourcePool = poolOf(ctx, source, nodesById, typesById);
                    String targetPool = poolOf(ctx, target, nodesById, typesById);
                    if (sourcePool != null && sourcePool.equals(targetPool)) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.BPMN_MESSAGE_FLOW_SAME_POOL,
                                "Message flow '" + edgeId + "' is inside one pool"));
                    }
                }
            }
        }
        validateReachability(ctx, nodesById, typesById, edges, problems);
        BpmnContentXmlAgreementRules.validateContentXmlAgreement(ctx, nodesById, typesById, edges, xml,
                problems);
    }

    static boolean isClosedExpression(BpmnValidationContext ctx, String value) {
        return value != null && value.startsWith("${") && value.endsWith("}")
                && value.length() > 3;
    }

    static boolean propsFlag(BpmnValidationContext ctx, JsonNode node, String field) {
        JsonNode value = propsRaw(ctx, node, field);
        return value != null && (value.asBoolean(false)
                || "true".equals(value.asText()));
    }

    static JsonNode propsRaw(BpmnValidationContext ctx, JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if ((value == null || value.isNull()) && node != null
                && node.hasNonNull("props")) {
            value = node.get("props").get(field);
        }
        return value == null || value.isNull() ? null : value;
    }

    static String poolOf(BpmnValidationContext ctx, String nodeId, Map<String, JsonNode> nodesById,
            Map<String, String> typesById) {
        String current = nodeId;
        Set<String> seen = new HashSet<>();
        while (current != null && seen.add(current)) {
            if ("pool".equals(typesById.get(current))) {
                return current;
            }
            JsonNode node = nodesById.get(current);
            current = node == null ? null : propsText(ctx, node, "parentId");
        }
        return null;
    }

    static boolean isTransaction(BpmnValidationContext ctx, JsonNode node, String normalizedType) {
        if ("transaction".equals(normalizedType)) {
            return true;
        }
        if (!"subprocess".equals(normalizedType)) {
            return false;
        }
        JsonNode props = node.hasNonNull("props") ? node.get("props") : node;
        JsonNode transaction = props.get("transaction");
        return transaction != null && transaction.asBoolean(false);
    }

    static String propsText(BpmnValidationContext ctx, JsonNode node, String field) {
        String value = JsonNodes.text(node, field);
        if (value == null && node.hasNonNull("props")) {
            value = JsonNodes.text(node.get("props"), field);
        }
        return value == null || value.isBlank() ? null : value;
    }

    /** Normalized editor/XML node types this validator knows. */
    static final Set<String> KNOWN_TYPES = Set.of(
            "startevent", "messagestart", "timerstart", "signalstart",
            "escalationstart", "conditionalstart", "multiplestart",
            "intermediatemessage", "intermediatetimer", "signalcatch",
            "signalthrow", "escalationthrow", "conditionalcatch",
            "linkcatch", "linkthrow", "multiplecatch",
            "parallelmultiplecatch", "intermediatecatchevent",
            "intermediatethrowevent",
            "boundarytimer", "boundaryerror", "boundarymessage",
            "boundarycompensation", "boundarysignal", "boundaryescalation",
            "boundaryconditional", "boundarycancel", "multipleboundary",
            "boundaryevent",
            "endevent", "errorend", "terminateend", "compensateend",
            "cancelend", "start", "end",
            "task", "usertask", "humantask", "servicetask", "scripttask",
            "dmntask", "businessruletask", "callactivity", "sendtask",
            "receivetask", "manualtask", "audittask",
            "exclusivegateway", "parallelgateway", "inclusivegateway",
            "eventgateway", "complexgateway", "gateway",
            "subprocess", "adhocsubprocess", "transaction", "pool", "lane",
            "dataobject", "datastore", "datainput", "dataoutput",
            "textannotation", "group",
            "choreographytask", "subchoreography", "callchoreography",
            "conversation", "subconversation", "callconversation");

    /** Types that never need an incoming sequence flow. */
    static final Set<String> REACHABILITY_EXEMPT = Set.of(
            "pool", "lane", "dataobject", "datastore", "datainput",
            "dataoutput", "textannotation", "group", "conversation",
            "subconversation", "callconversation", "choreographytask",
            "subchoreography", "callchoreography", "linkcatch");

    /**
     * A flow node no sequence flow reaches from a start event never
     * executes; Enterprise validation checks incoming/outgoing flows
     * [docs]. Warning (the model still deploys), naming the node.
     * Boundary events are reached through their host, subprocess
     * children through the subprocess start, ad-hoc children freely.
     */
    static void validateReachability(BpmnValidationContext ctx, Map<String, JsonNode> nodesById,
            Map<String, String> typesById, JsonNode edges,
            List<ValidationProblem> problems) {
        Map<String, List<String>> outgoing = new HashMap<>();
        if (edges != null) {
            for (JsonNode edge : edges) {
                String kind = JsonNodes.text(edge, "kind");
                if (kind != null && !"sequence".equals(kind)) {
                    continue;
                }
                String source = JsonNodes.text(edge, "source");
                String target = JsonNodes.text(edge, "target");
                if (source != null && target != null) {
                    outgoing.computeIfAbsent(source,
                            k -> new ArrayList<>()).add(target);
                }
            }
        }
        Set<String> reachable = new HashSet<>();
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Map.Entry<String, JsonNode> entry : nodesById.entrySet()) {
                String id = entry.getKey();
                if (reachable.contains(id)) {
                    continue;
                }
                String type = typesById.get(id);
                JsonNode node = entry.getValue();
                String parentId = propsText(ctx, node, "parentId");
                String parentType = parentId == null ? null
                        : typesById.get(parentId);
                boolean root = (type.contains("start")
                        && (parentId == null
                                || "pool".equals(parentType)
                                || "lane".equals(parentType)
                                || reachable.contains(parentId)))
                        // Event subprocess: triggered by its start
                        // event, never by an incoming sequence flow.
                        || propsFlag(ctx, node, "eventSubProcess");
                boolean boundary = type.contains("boundary");
                String hostId = propsText(ctx, node, "hostId");
                if (hostId == null) {
                    hostId = JsonNodes.text(node, "attachedTo");
                }
                boolean viaHost = boundary && hostId != null
                        && reachable.contains(hostId);
                boolean viaParent = parentId != null
                        && reachable.contains(parentId)
                        && ("adhocsubprocess".equals(typesById.get(parentId))
                                || type.contains("start"));
                boolean viaEdge = outgoing.entrySet().stream().anyMatch(
                        e -> reachable.contains(e.getKey())
                                && e.getValue().contains(id));
                if (root || viaHost || viaParent || viaEdge) {
                    reachable.add(id);
                    changed = true;
                }
            }
        }
        for (Map.Entry<String, JsonNode> entry : nodesById.entrySet()) {
            String id = entry.getKey();
            String type = typesById.get(id);
            if (reachable.contains(id) || REACHABILITY_EXEMPT.contains(type)
                    || !KNOWN_TYPES.contains(type)) {
                continue;
            }
            problems.add(ValidationProblem.warning(
                    ProblemIds.BPMN_NODE_UNREACHABLE,
                    "Node '" + id + "' (" + type + ") is not reachable "
                            + "from any start event; it will never run"));
        }
    }

    /** Content-side service-task implementation (any one suffices). */
    static boolean hasServiceImplementation(BpmnValidationContext ctx, JsonNode node) {
        for (String field : List.of("delegateExpression", "delegate",
                "className", "javaClass", "expression", "type",
                "operation", "operationKey", "serviceKey",
                "notificationKey", "customEventKey", "automationKind",
                "documentTemplateKey", "recordActionKey")) {
            // 'type' on the node itself is the node type, not an
            // implementation type: only props.type counts.
            String value = "type".equals(field)
                    ? (node.hasNonNull("props")
                            ? JsonNodes.text(node.get("props"), field) : null)
                    : propsText(ctx, node, field);
            if (value != null && !value.isBlank()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Service-task ids whose own XML element carries an implementation:
     * an implementation attribute on that element, or a service/reference
     * extension inside that element. An implementation marker elsewhere
     * in the document (another task's delegate) must not lend this task
     * one — a bare service task fails deploy in the engine, so validate
     * must fail it first (§7.1; Enterprise validation [docs]).
     */
    static Set<String> xmlServiceImplementationIds(BpmnValidationContext ctx, String xml) {
        if (xml == null || xml.isBlank()) {
            return Set.of();
        }
        Set<String> ids = new HashSet<>();
        try {
            for (org.w3c.dom.Element element
                    : XmlDom.elements(XmlDom.parse(xml), "serviceTask")) {
                String id = element.getAttribute("id");
                if (id == null || id.isBlank()) {
                    continue;
                }
                if (hasImplementationAttribute(ctx, element)
                        || hasServiceExtension(ctx, element)) {
                    ids.add(id);
                }
            }
        } catch (Exception e) {
            return Set.of(); // malformed XML is reported separately
        }
        return ids;
    }

    static boolean hasImplementationAttribute(BpmnValidationContext ctx, 
            org.w3c.dom.Element element) {
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            var attr = attrs.item(i);
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            if (Set.of("class", "delegateExpression", "type",
                    "operation", "expression").contains(local)
                    && attr.getNodeValue() != null
                    && !attr.getNodeValue().isBlank()) {
                return true;
            }
        }
        return false;
    }

    /**
     * sr:service / sr:reference extension inside this element only.
     * INT-REV-RUNTIME-6: local name alone is not enough — a
     * vendor:reference (or form:/sla:reference) is not an sr
     * extension and must not lend the task a decision/service
     * implementation. Recognition is the runtime's own rule
     * ({@link SrReferenceKeys#isSrElement}).
     */
    static boolean hasServiceExtension(BpmnValidationContext ctx, org.w3c.dom.Element element) {
        for (org.w3c.dom.Element extensions
                : XmlDom.children(element, "extensionElements")) {
            var children = extensions.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                if (children.item(i) instanceof org.w3c.dom.Element child
                        && Set.of("service", "reference",
                                "recordAction").contains(
                                child.getLocalName())
                        && SrReferenceKeys.isSrElement(
                                child.getNamespaceURI(),
                                child.getPrefix())) {
                    return true;
                }
            }
        }
        return false;
    }

    static final List<String> EXPRESSION_FIELDS = List.of(
            "assignee", "delegateExpression", "candidateUsers",
            "candidateGroups", "dueDate", "conditionExpression",
            "miCompletionCondition", "loopCondition",
            "adHocCompletionCondition", "priority");

    /** ${...} fields whose body must parse before runtime sees it. */
    static void validateExpressionFields(BpmnValidationContext ctx, String id, JsonNode node,
            List<ValidationProblem> problems) {
        for (String field : EXPRESSION_FIELDS) {
            String value = propsText(ctx, node, field);
            if (value == null
                    || !(value.contains("${") || value.contains("#{"))) {
                continue;
            }
            // Embedded text (e.g. a due-date label) is not a whole
            // expression; only a field that is one wrapper is checked
            // as a condition, other wrappers are checked inner-only.
            String trimmed = value.trim();
            if (trimmed.startsWith("${") || trimmed.startsWith("#{")) {
                ExpressionSyntaxChecker.conditionProblem(trimmed)
                        .ifPresent(reason -> problems.add(
                                ValidationProblem.error(
                                        ProblemIds.BPMN_EXPRESSION_INVALID,
                                        "Node '" + id + "' " + field + " '"
                                                + value + "' is not a "
                                                + "valid expression: "
                                                + reason)));
            }
        }
    }

    static void validateTimer(BpmnValidationContext ctx, String id, String type, JsonNode node,
            List<ValidationProblem> problems) {
        for (String field : List.of("timerDuration", "timerDate",
                "timerCycle")) {
            String value = propsText(ctx, node, field);
            if (value != null && !BpmnTimerRules.isValidTimerValue(value)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_TIMER_INVALID,
                        "Node '" + id + "' (" + type + ") " + field + " '"
                                + value + "' is not an ISO-8601 "
                                + "duration/date/cycle or a valid "
                                + "expression"));
            }
        }
        String definitions = propsText(ctx, node, "eventDefinitions");
        if (definitions != null) {
            for (String entry : definitions.split(";")) {
                String[] parts = entry.trim().split(":", 2);
                if (parts.length == 2
                        && "timer".equalsIgnoreCase(parts[0].trim())
                        && !BpmnTimerRules.isValidTimerValue(parts[1].trim())) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_TIMER_INVALID,
                            "Node '" + id + "' timer definition '"
                                    + parts[1].trim() + "' is not an "
                                    + "ISO-8601 duration/date/cycle or a "
                                    + "valid expression"));
                }
                if (parts.length == 2
                        && "conditional".equalsIgnoreCase(parts[0].trim())) {
                    ExpressionSyntaxChecker.conditionProblem(parts[1].trim())
                            .ifPresent(reason -> problems.add(
                                    ValidationProblem.error(
                                            ProblemIds.BPMN_CONDITION_INVALID,
                                            "Node '" + id + "' conditional "
                                                    + "definition '"
                                                    + parts[1].trim()
                                                    + "' is not a valid "
                                                    + "expression: "
                                                    + reason)));
                }
            }
        }
    }

    /** {@code bpmn:StartEvent} / {@code startEvent} / {@code start} -> {@code startevent} etc. */
    static String normalizedType(BpmnValidationContext ctx, String type) {
        if (type == null) {
            return "";
        }
        String local = type.substring(type.lastIndexOf(':') + 1);
        return local.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
    }

    /**
     * Graph-path branch of the pre-split {@code validateProblems},
     * verbatim: content missing is an error but still falls through
     * to the XML rule; content with nodes but no XML cannot deploy.
     */
    static void validateContentBranch(BpmnValidationContext ctx) {
        if (!JsonNodes.isObject(ctx.content)) {
            ctx.problems.add(ValidationProblem.error(ProblemIds.CONTENT_MISSING,
                    "BPMN content object is required"));
        } else {
            validateGraph(ctx, ctx.tenantId, ctx.key, ctx.content, ctx.xml,
                    ctx.problems);
            if ((ctx.xml == null || ctx.xml.isBlank())
                    && JsonNodes.size(JsonNodes.array(ctx.content, "nodes")) > 0) {
                // Deploy runs the XML, not the editor graph: content
                // with nodes but no XML deploys nothing (400
                // MODELING_XML_MISSING), so validate must not call it
                // valid (sổ tay §7.1, mirroring the CMMN validator).
                ctx.problems.add(ValidationProblem.error(ProblemIds.XML_MISSING,
                        "BPMN XML is missing; content with nodes cannot "
                                + "be deployed or started without its XML"));
            }
        }
    }
}
