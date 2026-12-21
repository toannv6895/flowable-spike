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
import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import com.example.spike.serviceregistry.infrastructure.persistence.ServiceDefinitionRepository;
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
    private final FormDefinitionRepository formRepository;
    private final ServiceDefinitionRepository serviceRepository;

    /** Structural-only validation (unit tests without a directory). */
    public BpmnValidator(XmlInspector xmlInspector) {
        this(xmlInspector, null, null, null);
    }

    @Autowired
    public BpmnValidator(XmlInspector xmlInspector,
            SlaDefinitionRepository slaRepository,
            FormDefinitionRepository formRepository,
            ServiceDefinitionRepository serviceRepository) {
        this.xmlInspector = xmlInspector;
        this.slaRepository = slaRepository;
        this.formRepository = formRepository;
        this.serviceRepository = serviceRepository;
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
            validateGraph(tenantId, content, xml, problems);
            if ((xml == null || xml.isBlank())
                    && JsonNodes.size(JsonNodes.array(content, "nodes")) > 0) {
                // Deploy runs the XML, not the editor graph: content
                // with nodes but no XML deploys nothing (400
                // MODELING_XML_MISSING), so validate must not call it
                // valid (sổ tay §7.1, mirroring the CMMN validator).
                problems.add(ValidationProblem.error(ProblemIds.XML_MISSING,
                        "BPMN XML is missing; content with nodes cannot "
                                + "be deployed or started without its XML"));
            }
        }
        validateXml(key, xml, problems);
        return problems;
    }

    private void validateGraph(String tenantId, JsonNode content, String xml,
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
            if (!KNOWN_TYPES.contains(type)) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_NODE_TYPE_UNKNOWN,
                        "Node '" + id + "' has unknown BPMN type '"
                                + JsonNodes.text(node, "type") + "'"));
            }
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
        validateExtended(tenantId, nodesById, typesById, xml, problems);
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
        validateReachability(nodesById, typesById, edges, problems);
    }

    private void validateExtended(String tenantId, Map<String, JsonNode> nodesById,
            Map<String, String> typesById, String xml,
            List<ValidationProblem> problems) {
        Set<String> xmlServiceImplIds = xmlServiceImplementationIds(xml);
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
            if ("servicetask".equals(type)
                    && !hasServiceImplementation(node)
                    && !xmlServiceImplIds.contains(id)) {
                // Enterprise validation [docs]: a service task needs an
                // implementation (class, delegateExpression, type,
                // operation or expression); deploy rejects it without
                // one, so validate must reject it first (§7.1).
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_SERVICE_IMPLEMENTATION_MISSING,
                        "Service task '" + id + "' has no implementation "
                                + "(class, delegate expression, type, "
                                + "operation, expression or service "
                                + "reference); deploy is blocked until "
                                + "one is set"));
            }
            validateExpressionFields(id, node, problems);
            validateTimer(id, type, node, problems);
            String formKey = propsText(node, "formKey");
            if (formKey != null && !formKey.contains("${")
                    && tenantId != null && formRepository != null
                    && formRepository
                            .findFirstByTenantIdAndFormKeyOrderByVersionDesc(
                                    tenantId, formKey).isEmpty()) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_FORM_REFERENCE_NOT_FOUND,
                        "Node '" + id + "' form reference '" + formKey
                                + "' not found in this tenant"));
            }
            String serviceKey = propsText(node, "serviceKey");
            if (serviceKey != null && !serviceKey.contains("${")
                    && tenantId != null && serviceRepository != null
                    && serviceRepository
                            .findFirstByTenantIdAndServiceKeyOrderByVersionDesc(
                                    tenantId, serviceKey).isEmpty()) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_SERVICE_REFERENCE_NOT_FOUND,
                        "Node '" + id + "' service reference '" + serviceKey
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
        // XML-side conditions/timers: the engine parses these at
        // runtime, so a malformed one must fail validate even when the
        // editor content does not carry it (§7.1).
        xmlInspector.childTextsByParentId(xml, "conditionExpression")
                .forEach((flowId, condition) ->
                        ExpressionSyntaxChecker.conditionProblem(condition)
                                .ifPresent(reason -> problems.add(
                                        ValidationProblem.error(
                                                ProblemIds.BPMN_CONDITION_INVALID,
                                                "Sequence flow '" + flowId
                                                        + "' XML condition '"
                                                        + condition
                                                        + "' is not a valid "
                                                        + "expression: "
                                                        + reason))));
        for (String timerElement : List.of(
                "timeDuration", "timeDate", "timeCycle")) {
            xmlInspector.childTextsByParentId(xml, timerElement)
                    .forEach((eventId, value) -> {
                        if (!isValidTimerValue(value)) {
                            problems.add(ValidationProblem.error(
                                    ProblemIds.BPMN_TIMER_INVALID,
                                    "Timer event '" + eventId + "' "
                                            + timerElement + " '" + value
                                            + "' is not an ISO-8601 "
                                            + "duration/date/cycle or a "
                                            + "valid expression"));
                        }
                    });
        }
        if (key != null) {
            var processId = xmlInspector.firstElementId(xml, "process");
            if (processId.isEmpty() || !processId.get().equals(key)) {
                // Error, not warning: deploy registers the definition
                // under the XML process id, so a mismatch deploys
                // "successfully" under a key start-by-key cannot find
                // (and can shadow the process that owns that id).
                problems.add(ValidationProblem.error(ProblemIds.XML_ID_MISMATCH,
                        "BPMN process id '" + processId.orElse("<none>")
                                + "' differs from key '" + key
                                + "'; deploy would register it under the "
                                + "XML id and start by key would fail"));
            }
        }
    }


    /** Normalized editor/XML node types this validator knows. */
    private static final Set<String> KNOWN_TYPES = Set.of(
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
    private static final Set<String> REACHABILITY_EXEMPT = Set.of(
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
    private void validateReachability(Map<String, JsonNode> nodesById,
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
                String parentId = propsText(node, "parentId");
                String parentType = parentId == null ? null
                        : typesById.get(parentId);
                boolean root = (type.contains("start")
                        && (parentId == null
                                || "pool".equals(parentType)
                                || "lane".equals(parentType)
                                || reachable.contains(parentId)))
                        // Event subprocess: triggered by its start
                        // event, never by an incoming sequence flow.
                        || propsFlag(node, "eventSubProcess");
                boolean boundary = type.contains("boundary");
                String hostId = propsText(node, "hostId");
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
    private boolean hasServiceImplementation(JsonNode node) {
        for (String field : List.of("delegateExpression", "delegate",
                "className", "javaClass", "expression", "type",
                "operation", "operationKey", "serviceKey",
                "notificationKey", "customEventKey", "automationKind",
                "documentTemplateKey")) {
            // 'type' on the node itself is the node type, not an
            // implementation type: only props.type counts.
            String value = "type".equals(field)
                    ? (node.hasNonNull("props")
                            ? JsonNodes.text(node.get("props"), field) : null)
                    : propsText(node, field);
            if (value != null && !value.isBlank()) {
                return true;
            }
        }
        return false;
    }

    /** Service-task ids whose XML element carries an implementation. */
    private Set<String> xmlServiceImplementationIds(String xml) {
        if (xml == null || xml.isBlank()) {
            return Set.of();
        }
        Set<String> ids = new HashSet<>();
        for (var attrs : xmlInspector.elementAttributes(xml, "serviceTask")) {
            String id = attrs.get("id");
            if (id == null) {
                continue;
            }
            boolean implemented = attrs.keySet().stream().anyMatch(name -> {
                String local = name.substring(name.lastIndexOf(':') + 1);
                return Set.of("class", "delegateExpression", "type",
                        "operation", "expression").contains(local)
                        && !attrs.get(name).isBlank();
            });
            if (implemented) {
                ids.add(id);
            }
        }
        // sr:service / notification extension references are the
        // editor's service-registry implementation marker.
        if (xml.contains(":service ") || xml.contains(":service>")
                || xml.contains("serviceRegistryTask")) {
            for (var attrs : xmlInspector.elementAttributes(
                    xml, "serviceTask")) {
                if (attrs.get("id") != null) {
                    ids.add(attrs.get("id"));
                }
            }
        }
        return ids;
    }

    private static final List<String> EXPRESSION_FIELDS = List.of(
            "assignee", "delegateExpression", "candidateUsers",
            "candidateGroups", "dueDate", "conditionExpression",
            "miCompletionCondition", "loopCondition",
            "adHocCompletionCondition", "priority");

    /** ${...} fields whose body must parse before runtime sees it. */
    private void validateExpressionFields(String id, JsonNode node,
            List<ValidationProblem> problems) {
        for (String field : EXPRESSION_FIELDS) {
            String value = propsText(node, field);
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

    private void validateTimer(String id, String type, JsonNode node,
            List<ValidationProblem> problems) {
        for (String field : List.of("timerDuration", "timerDate",
                "timerCycle")) {
            String value = propsText(node, field);
            if (value != null && !isValidTimerValue(value)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_TIMER_INVALID,
                        "Node '" + id + "' (" + type + ") " + field + " '"
                                + value + "' is not an ISO-8601 "
                                + "duration/date/cycle or a valid "
                                + "expression"));
            }
        }
        String definitions = propsText(node, "eventDefinitions");
        if (definitions != null) {
            for (String entry : definitions.split(";")) {
                String[] parts = entry.trim().split(":", 2);
                if (parts.length == 2
                        && "timer".equalsIgnoreCase(parts[0].trim())
                        && !isValidTimerValue(parts[1].trim())) {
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

    /**
     * ISO-8601 duration (PT4H, P1DT2H), period, date/time, repeating
     * cycle (R3/PT10H, R/2026-01-01T00:00:00Z/PT1H), a cron-like cycle,
     * or a ${...} expression that parses.
     */
    static boolean isValidTimerValue(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("${") || trimmed.startsWith("#{")) {
            return ExpressionSyntaxChecker.conditionProblem(trimmed)
                    .isEmpty();
        }
        if (trimmed.startsWith("R")) {
            String[] parts = trimmed.split("/");
            return parts.length >= 2
                    && parts[0].matches("R\\d*")
                    && isValidTimerValue(parts[parts.length - 1]);
        }
        try {
            java.time.Duration.parse(trimmed);
            return true;
        } catch (RuntimeException ignored) {
            // fall through to the other ISO-8601 shapes
        }
        try {
            java.time.Period.parse(trimmed);
            return true;
        } catch (RuntimeException ignored) {
            // fall through
        }
        for (java.time.format.DateTimeFormatter formatter : List.of(
                java.time.format.DateTimeFormatter.ISO_INSTANT,
                java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME,
                java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME,
                java.time.format.DateTimeFormatter.ISO_LOCAL_DATE)) {
            try {
                formatter.parse(trimmed);
                return true;
            } catch (RuntimeException ignored) {
                // try the next shape
            }
        }
        // Cron-like cycle (Flowable timeCycle accepts cron): 6-7 fields
        // of digits, *, /, -, comma or month/weekday names.
        return trimmed.matches(
                "[0-9A-Za-z*,/\\-?LW#]+(\\s+[0-9A-Za-z*,/\\-?LW#]+){5,6}");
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
