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
import com.example.spike.sla.infrastructure.persistence.SlaDefinitionRepository;
import tools.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Autowired;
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

    /**
     * Normalized types vẽ/import/export được nhưng deploy luôn bị
     * chặn. Hiện không còn type nào: conversation compile ở deploy
     * khi nó overlay một model executable (ConversationCompiler;
     * pure conversation diagram vẫn bị chặn 422 ở compiler),
     * multiple event / complex gateway / choreography cũng compile
     * ở deploy khi shape compilable.
     */
    static final Set<String> MODELING_ONLY_TYPES = Set.of();

    /** Engine không execute và không có compile: chặn ở deploy. */
    static final Set<String> ENGINE_UNSUPPORTED_TYPES = Set.of(
            "businessruletask");

    /** Types compiled away at deploy; graph/XML must agree on them. */
    static final Set<String> COMPILABLE_TYPES = Set.of(
            "multiplestart", "multiplecatch", "parallelmultiplecatch",
            "multipleboundary", "complexgateway", "choreographytask",
            "subchoreography", "callchoreography", "conversation",
            "subconversation", "callconversation");

    private static final Set<String> MULTIPLE_TYPES = Set.of(
            "multiplestart", "multiplecatch", "parallelmultiplecatch",
            "multipleboundary");

    private final XmlInspector xmlInspector;
    private final SlaDefinitionRepository slaRepository;

    /** Structural-only validation (unit tests without a directory). */
    public BpmnValidator(XmlInspector xmlInspector) {
        this(xmlInspector, null);
    }

    @Autowired
    public BpmnValidator(XmlInspector xmlInspector, SlaDefinitionRepository slaRepository) {
        this.xmlInspector = xmlInspector;
        this.slaRepository = slaRepository;
    }

    public List<ValidationProblem> validate(String key, JsonNode content, String xml) {
        return validate(null, key, content, xml);
    }

    /**
     * Tenant-aware: a node {@code slaKey} (compiled by the editor to the
     * {@code sla:reference} extension the SLA runtime reads) that names no
     * SLA definition in the tenant warns, mirroring the CMMN validator;
     * deploy is not blocked, matching CMMN reference semantics.
     */
    public List<ValidationProblem> validate(String tenantId, String key, JsonNode content,
                                            String xml) {
        List<ValidationProblem> problems = new ArrayList<>();
        if (!JsonNodes.isObject(content)) {
            problems.add(ValidationProblem.error(ProblemIds.CONTENT_MISSING,
                    "BPMN content object is required"));
        } else {
            validateGraph(tenantId, content, problems);
        }
        validateXml(key, xml, problems);
        return problems;
    }

    private void validateGraph(String tenantId, JsonNode content,
                               List<ValidationProblem> problems) {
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
        validateExtended(tenantId, nodesById, typesById, problems);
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

    private void validateExtended(String tenantId, Map<String, JsonNode> nodesById,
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
                boolean hasTable = propsText(node, "decisionKey") != null;
                boolean hasService =
                        propsText(node, "decisionServiceKey") != null;
                if (hasTable && hasService) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_DMN_DECISION_MISSING,
                            "DMN task '" + id + "' references both a "
                                    + "decision table and a decision "
                                    + "service; choose one"));
                } else if (!hasTable && !hasService) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.BPMN_DMN_DECISION_MISSING,
                            "DMN task '" + id + "' has no decisionKey "
                                    + "or decisionServiceKey"));
                }
            }
            if ("audittask".equals(type)
                    && propsText(node, "auditType") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_AUDIT_TYPE_MISSING,
                        "Audit task '" + id + "' has no audit type; "
                                + "deploy is blocked until it is set"));
            }
            String slaKey = propsText(node, "slaKey");
            if (slaKey == null) {
                slaKey = propsText(node, "slaRef");
            }
            if (slaKey != null && tenantId != null && slaRepository != null
                    && slaRepository.findFirstByTenantIdAndSlaKeyOrderByVersionDesc(
                            tenantId, slaKey).isEmpty()) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_SLA_REFERENCE_NOT_FOUND,
                        "Node '" + id + "' SLA reference '" + slaKey
                                + "' not found in this tenant"));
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
            if (ENGINE_UNSUPPORTED_TYPES.contains(type)
                    && propsText(node, "decisionServiceKey") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_ENGINE_NOT_SUPPORTED,
                        "Element '" + id + "' (" + type + ") is not executed "
                                + "by the engine (business rule task needs "
                                + "Drools); deploy is blocked"));
            }
            validateCompilable(id, type, node, typesById, problems);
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
                if (definitions != null) {
                    for (String definitionEntry : definitions.split(";")) {
                        String kind = definitionEntry.trim().split(":", 2)[0]
                                .trim().toLowerCase(Locale.ROOT);
                        if (kind.isEmpty()) {
                            continue;
                        }
                        boolean allowed = "multipleboundary".equals(type)
                                ? Set.of("message", "timer", "signal",
                                        "error", "escalation",
                                        "conditional").contains(kind)
                                : Set.of("message", "timer", "signal",
                                        "conditional").contains(kind);
                        if (!allowed) {
                            problems.add(ValidationProblem.error(
                                    ProblemIds.BPMN_MULTIPLE_EVENT_NOT_COMPILABLE,
                                    "Multiple event '" + id + "' definition "
                                            + "kind '" + kind + "' cannot "
                                            + "compile on a " + type
                                            + " (error/escalation are only "
                                            + "valid on boundary events); "
                                            + "deploy is blocked"));
                        }
                    }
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
            validateAdHoc(id, type, node, nodesById, problems);
            validateStandardLoop(id, type, node, problems);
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


    /**
     * Deploy-compilable elements (complex gateway, choreography):
     * validate the shape the compiler needs so validate and deploy
     * agree — a complex activation condition outside the simple
     * token-count grammar is an error, a choreography task without
     * participant/message warns (deploy falls back to the task name /
     * modeled participant, and blocks when neither exists).
     */
    private void validateCompilable(String id, String type, JsonNode node,
            Map<String, String> typesById,
            List<ValidationProblem> problems) {
        if ("complexgateway".equals(type)) {
            String activation = propsText(node, "activationCondition");
            if (activation != null) {
                try {
                    ComplexGatewayCompiler.activationExpression(activation, id);
                } catch (RuntimeException e) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_COMPLEX_GATEWAY_NOT_COMPILABLE,
                            "Complex gateway '" + id + "' activation "
                                    + "condition '" + activation
                                    + "' cannot compile: " + e.getMessage()));
                }
            }
        }
        if ("choreographytask".equals(type)
                || "subchoreography".equals(type)
                || "callchoreography".equals(type)) {
            if (propsText(node, "participantName") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_CHOREOGRAPHY_PARTICIPANT_MISSING,
                        "Choreography element '" + id + "' (" + type
                                + ") has no participantName; deploy "
                                + "compiles it to a send/receive pair "
                                + "using the modeled participant"));
            }
            if ("choreographytask".equals(type)
                    && propsText(node, "messageName") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_CHOREOGRAPHY_MESSAGE_MISSING,
                        "Choreography task '" + id + "' has no "
                                + "messageName; deploy uses the task "
                                + "name as the message name"));
            }
        }
        if (type.equals("conversation") || type.equals("subconversation")
                || type.equals("callconversation")) {
            // Conversation groups message exchanges; it compiles only
            // as an overlay on an executable process/choreography.
            boolean executable = typesById.values().stream().anyMatch(t ->
                    ACTIVITY_TYPES.contains(t) || t.contains("task")
                            || t.contains("event") || t.contains("gateway")
                            || t.contains("choreography")
                            || t.equals("subprocess"));
            if (!executable) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CONVERSATION_NOT_COMPILABLE,
                        "Conversation '" + id + "' (" + type + ") is a "
                                + "pure conversation diagram with no "
                                + "executable process/choreography flow; "
                                + "a conversation only groups message "
                                + "exchanges and deploy is blocked"));
            }
        }
    }

    private static final Set<String> ACTIVITY_TYPES = Set.of(
            "task", "usertask", "servicetask", "scripttask", "sendtask",
            "receivetask", "manualtask", "businessruletask", "dmntask",
            "audittask",
            "callactivity", "subprocess", "adhocsubprocess", "transaction");

    /**
     * Ad-hoc subprocess (type {@code adHocSubProcess} or legacy
     * {@code subProcess} + {@code props.adHoc=true}): ordering must be
     * parallel/sequential, the completion condition a closed
     * {@code ${...}} expression, cancelRemainingInstances a boolean, and
     * at least one inner activity (ad-hoc children need no start/end
     * event and no sequence flows between them). The OSS engine executes
     * ad-hoc subprocesses for real (enabled activities are started via
     * the modeling runtime), so a valid ad-hoc node is deployable.
     */
    private void validateAdHoc(String id, String type, JsonNode node,
            Map<String, JsonNode> nodesById, List<ValidationProblem> problems) {
        boolean adHocFlag = propsFlag(node, "adHoc");
        boolean adHocType = "adhocsubprocess".equals(type);
        if (!adHocFlag && !adHocType
                && propsText(node, "adHocOrdering") == null
                && propsText(node, "adHocCompletionCondition") == null
                && propsRaw(node, "adHocCancelRemainingInstances") == null) {
            return;
        }
        if (!adHocType && !"subprocess".equals(type)) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_ADHOC_NOT_SUBPROCESS,
                    "Node '" + id + "' (" + type + ") carries ad-hoc props "
                            + "but is not a subprocess"));
            return;
        }
        String ordering = propsText(node, "adHocOrdering");
        if (ordering != null && !"parallel".equalsIgnoreCase(ordering)
                && !"sequential".equalsIgnoreCase(ordering)) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_ADHOC_ORDERING_INVALID,
                    "Ad-hoc subprocess '" + id + "' ordering '" + ordering
                            + "' must be parallel or sequential"));
        }
        String completion = propsText(node, "adHocCompletionCondition");
        if (completion != null && !isClosedExpression(completion)) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_ADHOC_COMPLETION_CONDITION_INVALID,
                    "Ad-hoc subprocess '" + id + "' completion condition '"
                            + completion + "' is not a closed ${...} expression"));
        }
        JsonNode cancel = propsRaw(node, "adHocCancelRemainingInstances");
        if (cancel != null && !cancel.isBoolean()
                && !"true".equals(cancel.asText()) && !"false".equals(cancel.asText())) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_ADHOC_CANCEL_REMAINING_INVALID,
                    "Ad-hoc subprocess '" + id
                            + "' adHocCancelRemainingInstances must be a boolean"));
        }
        long children = nodesById.values().stream()
                .filter(child -> id.equals(propsText(child, "parentId"))).count();
        if (children == 0) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_ADHOC_EMPTY,
                    "Ad-hoc subprocess '" + id + "' has no inner activities"));
        }
    }

    /**
     * Standard loop ({@code loopType=standard}): only on activities,
     * mutually exclusive with multi-instance (one loopCharacteristics
     * per activity), needs a loop condition and/or a positive
     * loopMaximum, testBefore a boolean. The OSS converter ignores
     * standardLoopCharacteristics (verified: the activity runs once),
     * so deploy compiles it to a gateway loop-back; see
     * StandardLoopCompiler for the shapes that block deploy instead.
     */
    private void validateStandardLoop(String id, String type, JsonNode node,
            List<ValidationProblem> problems) {
        String loopType = propsText(node, "loopType");
        String condition = propsText(node, "loopCondition");
        String maximum = propsText(node, "loopMaximum");
        JsonNode testBefore = propsRaw(node, "loopTestBefore");
        if (loopType == null || "none".equalsIgnoreCase(loopType)) {
            if (condition != null || maximum != null || testBefore != null) {
                problems.add(ValidationProblem.warning(ProblemIds.BPMN_LOOP_PROPS_INERT,
                        "Node '" + id + "' has loop props but loopType is not "
                                + "standard; they have no effect"));
            }
            return;
        }
        if (!"standard".equalsIgnoreCase(loopType)) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_LOOP_TYPE_INVALID,
                    "Node '" + id + "' loopType '" + loopType
                            + "' must be none or standard"));
            return;
        }
        if (!ACTIVITY_TYPES.contains(type)) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_LOOP_NOT_ACTIVITY,
                    "Node '" + id + "' (" + type + ") cannot carry a standard "
                            + "loop; only activities can"));
        }
        String multiInstance = propsText(node, "multiInstance");
        if (multiInstance != null && !"none".equals(multiInstance)) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_LOOP_CONFLICTS_MULTI_INSTANCE,
                    "Node '" + id + "' has both a standard loop and "
                            + "multi-instance; an activity has one "
                            + "loopCharacteristics"));
        }
        if (condition == null && maximum == null) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_LOOP_CONDITION_MISSING,
                    "Node '" + id + "' standard loop needs a loopCondition "
                            + "and/or loopMaximum, otherwise it never repeats "
                            + "or never ends"));
        }
        if (condition != null && !isClosedExpression(condition)) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_LOOP_CONDITION_INVALID,
                    "Node '" + id + "' loop condition '" + condition
                            + "' is not a closed ${...} expression"));
        }
        if (maximum != null && !isClosedExpression(maximum)) {
            try {
                if (Integer.parseInt(maximum) <= 0) {
                    throw new NumberFormatException(maximum);
                }
            } catch (NumberFormatException e) {
                problems.add(ValidationProblem.error(ProblemIds.BPMN_LOOP_MAXIMUM_INVALID,
                        "Node '" + id + "' loopMaximum '" + maximum
                                + "' must be a positive integer"));
            }
        }
        if (testBefore != null && !testBefore.isBoolean()
                && !"true".equals(testBefore.asText())
                && !"false".equals(testBefore.asText())) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_LOOP_TEST_BEFORE_INVALID,
                    "Node '" + id + "' loopTestBefore must be a boolean"));
        }
    }

    private boolean isClosedExpression(String value) {
        return value != null && value.startsWith("${") && value.endsWith("}")
                && value.length() > 3;
    }

    private boolean propsFlag(JsonNode node, String field) {
        JsonNode value = propsRaw(node, field);
        return value != null && (value.asBoolean(false)
                || "true".equals(value.asText()));
    }

    private JsonNode propsRaw(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if ((value == null || value.isNull()) && node != null
                && node.hasNonNull("props")) {
            value = node.get("props").get(field);
        }
        return value == null || value.isNull() ? null : value;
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
        for (var attrs : xmlInspector.elementAttributes(xml, "adHocSubProcess")) {
            String ordering = attrs.get("ordering");
            if (ordering != null && !"Parallel".equals(ordering)
                    && !"Sequential".equals(ordering)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_ADHOC_ORDERING_INVALID,
                        "XML adHocSubProcess '" + attrs.get("id") + "' ordering '"
                                + ordering + "' must be Parallel or Sequential"));
            }
            String cancel = attrs.get("cancelRemainingInstances");
            if (cancel != null && !"true".equals(cancel) && !"false".equals(cancel)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_ADHOC_CANCEL_REMAINING_INVALID,
                        "XML adHocSubProcess '" + attrs.get("id")
                                + "' cancelRemainingInstances must be a boolean"));
            }
        }
        for (var attrs : xmlInspector.elementAttributes(
                xml, "standardLoopCharacteristics")) {
            String maximum = attrs.get("loopMaximum");
            if (maximum != null) {
                try {
                    if (Integer.parseInt(maximum) <= 0) {
                        throw new NumberFormatException(maximum);
                    }
                } catch (NumberFormatException e) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_LOOP_MAXIMUM_INVALID,
                            "XML standardLoopCharacteristics loopMaximum '"
                                    + maximum + "' must be a positive integer"));
                }
            }
            String testBefore = attrs.get("testBefore");
            if (testBefore != null && !"true".equals(testBefore)
                    && !"false".equals(testBefore)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_LOOP_TEST_BEFORE_INVALID,
                        "XML standardLoopCharacteristics testBefore must be "
                                + "a boolean"));
            }
        }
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
