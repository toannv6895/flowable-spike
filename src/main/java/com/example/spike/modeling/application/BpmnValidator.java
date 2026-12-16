package com.example.spike.modeling.application;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;

import com.example.spike.modeling.domain.ProblemIds;
import com.example.spike.modeling.domain.ValidationProblem;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Validates BPMN editor content
 * {@code {nodes:[{id,type,label,...}], edges:[{id,source,target,condition}]}}
 * plus XML well-formedness / process-id agreement when XML is supplied.
 * Node types are matched leniently ({@code startEvent}, {@code bpmn:StartEvent}
 * and {@code start} all count as a start event) so the editor's type naming
 * does not have to be frozen for validation to work.
 */
@Component
public class BpmnValidator {

    /** Normalized types vẽ/import/export được nhưng deploy bị chặn. */
    static final Set<String> MODELING_ONLY_TYPES = Set.of(
            "multiplestart", "multiplecatch", "parallelmultiplecatch",
            "multipleboundary", "choreographytask", "subchoreography",
            "callchoreography", "conversation", "subconversation",
            "callconversation");

    /** Engine không execute: warning ở validate, chặn ở deploy. */
    static final Set<String> ENGINE_UNSUPPORTED_TYPES = Set.of(
            "complexgateway", "businessruletask");

    private static final Set<String> MULTIPLE_TYPES = Set.of(
            "multiplestart", "multiplecatch", "parallelmultiplecatch",
            "multipleboundary");

    private final XmlInspector xmlInspector;

    public BpmnValidator(XmlInspector xmlInspector) {
        this.xmlInspector = xmlInspector;
    }

    public List<ValidationProblem> validate(String key, JsonNode content, String xml) {
        List<ValidationProblem> problems = new ArrayList<>();
        if (!JsonNodes.isObject(content)) {
            problems.add(ValidationProblem.error(ProblemIds.CONTENT_MISSING,
                    "BPMN content object is required"));
        } else {
            validateGraph(content, problems);
        }
        validateXml(key, xml, problems);
        return problems;
    }

    private void validateGraph(JsonNode content, List<ValidationProblem> problems) {
        JsonNode nodes = JsonNodes.array(content, "nodes");
        JsonNode edges = JsonNodes.array(content, "edges");
        if (JsonNodes.size(nodes) == 0) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_NODES_EMPTY,
                    "At least one node is required"));
            return;
        }
        Set<String> nodeIds = new HashSet<>();
        Map<String, JsonNode> nodesById = new HashMap<>();
        Map<String, String> typesById = new HashMap<>();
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
            String type = normalizedType(JsonNodes.text(node, "type"));
            nodesById.put(id, node);
            typesById.put(id, type);
            String parentId = propsText(node, "parentId");
            boolean inSubProcess = parentId != null
                    && "subprocess".equals(typesById.get(parentId));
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
        if (!hasStart) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_START_MISSING,
                    "Process has no start event"));
        }
        if (!hasEnd) {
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
        validateExtended(nodesById, typesById, problems);
        if (edges != null) {
            for (JsonNode edge : edges) {
                String edgeId = JsonNodes.text(edge, "id");
                String source = JsonNodes.text(edge, "source");
                String target = JsonNodes.text(edge, "target");
                if (source == null || !nodeIds.contains(source)) {
                    problems.add(ValidationProblem.error(ProblemIds.BPMN_EDGE_SOURCE_UNKNOWN,
                            "Edge '" + edgeId + "' source '" + source + "' is not a node"));
                }
                if (target == null || !nodeIds.contains(target)) {
                    problems.add(ValidationProblem.error(ProblemIds.BPMN_EDGE_TARGET_UNKNOWN,
                            "Edge '" + edgeId + "' target '" + target + "' is not a node"));
                }
                if ("message".equals(JsonNodes.text(edge, "kind"))
                        && source != null && target != null) {
                    String sourcePool = poolOf(source, nodesById, typesById);
                    String targetPool = poolOf(target, nodesById, typesById);
                    if (sourcePool != null && sourcePool.equals(targetPool)) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.BPMN_MESSAGE_FLOW_SAME_POOL,
                                "Message flow '" + edgeId + "' is inside one pool"));
                    }
                }
            }
        }
    }

    private void validateExtended(Map<String, JsonNode> nodesById,
            Map<String, String> typesById, List<ValidationProblem> problems) {
        for (Map.Entry<String, JsonNode> entry : nodesById.entrySet()) {
            String id = entry.getKey();
            JsonNode node = entry.getValue();
            String type = typesById.get(id);
            String parentId = propsText(node, "parentId");
            if (parentId != null && !nodesById.containsKey(parentId)) {
                problems.add(ValidationProblem.error(ProblemIds.BPMN_PARENT_UNKNOWN,
                        "Node '" + id + "' parent '" + parentId + "' is not a node"));
            }
            if ("dmntask".equals(type) || "businessruletask".equals(type)) {
                if (propsText(node, "decisionKey") == null) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.BPMN_DMN_DECISION_MISSING,
                            "DMN task '" + id + "' has no decisionKey"));
                }
            }
            if ("callactivity".equals(type)
                    && propsText(node, "calledElement") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_CALL_ELEMENT_MISSING,
                        "Call activity '" + id + "' has no calledElement"));
            }
            if ("scripttask".equals(type) && propsText(node, "script") == null) {
                problems.add(ValidationProblem.warning(ProblemIds.BPMN_SCRIPT_EMPTY,
                        "Script task '" + id + "' has no script"));
            }
            if ((type.contains("message") && !type.contains("boundary")
                    || "boundarymessage".equals(type))
                    && propsText(node, "messageName") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_MESSAGE_NAME_MISSING,
                        "Message event '" + id + "' has no messageName"));
            }
            String priority = propsText(node, "priority");
            if (priority != null && !priority.startsWith("${")) {
                try {
                    Integer.parseInt(priority);
                } catch (NumberFormatException e) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.BPMN_PRIORITY_INVALID,
                            "User task '" + id + "' priority is not a number"));
                }
            }
            String multiInstance = propsText(node, "multiInstance");
            if (multiInstance != null && !"none".equals(multiInstance)
                    && propsText(node, "miCollection") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_MULTI_INSTANCE_COLLECTION_MISSING,
                        "Node '" + id + "' multi-instance has no collection"));
            }
            if ("dataobject".equals(type)
                    && propsText(node, "dataObjectName") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_DATA_OBJECT_NAME_MISSING,
                        "Data object '" + id + "' has no variable name"));
            }
            if (MODELING_ONLY_TYPES.contains(type)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_MODELING_ONLY_NOT_DEPLOYABLE,
                        "Element '" + id + "' (" + type + ") is modeling-only: "
                                + "the engine does not execute it and deploy "
                                + "is blocked"));
            }
            if (ENGINE_UNSUPPORTED_TYPES.contains(type)) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_ENGINE_NOT_SUPPORTED,
                        "Element '" + id + "' (" + type + ") is not executed "
                                + "by the engine (complex gateway / business "
                                + "rule task needs Drools); deploy is blocked"));
            }
            if (MULTIPLE_TYPES.contains(type)) {
                String definitions = propsText(node, "eventDefinitions");
                long count = definitions == null ? 0
                        : java.util.Arrays.stream(definitions.split(";"))
                                .map(String::trim)
                                .filter(definition -> !definition.isEmpty()).count();
                if (count < 2) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.BPMN_MULTIPLE_EVENT_DEFINITIONS_MISSING,
                            "Multiple event '" + id + "' needs at least 2 "
                                    + "event definitions"));
                }
            }
            if ("boundarycancel".equals(type)) {
                String hostId = propsText(node, "hostId");
                if (hostId == null) {
                    hostId = JsonNodes.text(node, "attachedTo");
                }
                JsonNode host = hostId == null ? null : nodesById.get(hostId);
                if (host != null && !isTransaction(host, typesById.get(hostId))) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.BPMN_CANCEL_NOT_IN_TRANSACTION,
                            "Boundary cancel '" + id + "' must attach to a "
                                    + "transaction subprocess"));
                }
            }
            if ("cancelend".equals(type)) {
                JsonNode parent = parentId == null ? null
                        : nodesById.get(parentId);
                if (parent == null
                        || !isTransaction(parent, typesById.get(parentId))) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.BPMN_CANCEL_NOT_IN_TRANSACTION,
                            "Cancel end '" + id + "' is only valid inside a "
                                    + "transaction subprocess"));
                }
            }
            if (("datastore".equals(type) || "datainput".equals(type)
                    || "dataoutput".equals(type))
                    && propsText(node, "dataName") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_DATA_NAME_MISSING,
                        "Data element '" + id + "' (" + type
                                + ") has no data name"));
            }
            if (("callchoreography".equals(type)
                    || "callconversation".equals(type))
                    && propsText(node, "calledElement") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_CALL_ELEMENT_MISSING,
                        "Element '" + id + "' (" + type
                                + ") has no calledElement"));
            }
            if ("subprocess".equals(type) || "transaction".equals(type)) {
                boolean childStart = false;
                boolean childEnd = false;
                for (Map.Entry<String, JsonNode> child : nodesById.entrySet()) {
                    if (!id.equals(propsText(child.getValue(), "parentId"))) {
                        continue;
                    }
                    String childType = typesById.get(child.getKey());
                    if (childType.contains("start")) {
                        childStart = true;
                    }
                    if (childType.contains("end")) {
                        childEnd = true;
                    }
                }
                if (!childStart) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_SUBPROCESS_START_MISSING,
                            "Subprocess '" + id + "' has no inner start event"));
                }
                if (!childEnd) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_SUBPROCESS_END_MISSING,
                            "Subprocess '" + id + "' has no inner end event"));
                }
            }
        }
    }

    private String poolOf(String nodeId, Map<String, JsonNode> nodesById,
            Map<String, String> typesById) {
        String current = nodeId;
        Set<String> seen = new HashSet<>();
        while (current != null && seen.add(current)) {
            if ("pool".equals(typesById.get(current))) {
                return current;
            }
            JsonNode node = nodesById.get(current);
            current = node == null ? null : propsText(node, "parentId");
        }
        return null;
    }

    private boolean isTransaction(JsonNode node, String normalizedType) {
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

    private String propsText(JsonNode node, String field) {
        String value = JsonNodes.text(node, field);
        if (value == null && node.hasNonNull("props")) {
            value = JsonNodes.text(node.get("props"), field);
        }
        return value == null || value.isBlank() ? null : value;
    }

    private void validateXml(String key, String xml, List<ValidationProblem> problems) {
        if (xml == null || xml.isBlank()) {
            return;
        }
        xmlInspector.wellFormednessProblem(xml).ifPresent(message -> problems.add(
                ValidationProblem.error(ProblemIds.XML_NOT_WELL_FORMED,
                        "XML is not well-formed: " + message)));
        if (key != null) {
            var processId = xmlInspector.firstElementId(xml, "process");
            if (processId.isEmpty() || !processId.get().equals(key)) {
                problems.add(ValidationProblem.warning(ProblemIds.XML_ID_MISMATCH,
                        "BPMN process id '" + processId.orElse("<none>")
                                + "' differs from key '" + key + "'"));
            }
        }
    }

    /** {@code bpmn:StartEvent} / {@code startEvent} / {@code start} -> {@code startevent} etc. */
    private String normalizedType(String type) {
        if (type == null) {
            return "";
        }
        String local = type.substring(type.lastIndexOf(':') + 1);
        return local.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
    }
}
