package com.example.spike.modeling.application;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;

import com.example.spike.modeling.domain.ModelingTypes;
import com.example.spike.modeling.domain.ProblemIds;
import com.example.spike.modeling.domain.ValidationProblem;
import com.example.spike.modeling.infrastructure.persistence.ModelingDefinitionRepository;
import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import com.example.spike.decisionservice.domain.DecisionServiceConstants;
import com.example.spike.decisionservice.infrastructure.persistence.DecisionServiceDefinitionRepository;
import com.example.spike.notification.infrastructure.persistence.NotificationDefinitionRepository;
import com.example.spike.serviceregistry.infrastructure.persistence.ServiceDefinitionRepository;
import com.example.spike.sla.domain.SlaDefaults;
import com.example.spike.sla.engine.SlaReference;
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

    /**
     * Engine không execute và không có compile: chặn ở deploy.
     * Trống từ MRR-307/IDREF41: businessRuleTask editor shape
     * compile sang serviceTask type=dmn chạy thật, thiếu/ghost
     * decisionKey đã là error riêng — warning engine-not-
     * supported cũ nói sai deploy bị chặn.
     */
    static final Set<String> ENGINE_UNSUPPORTED_TYPES = Set.of();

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
    private final ModelingDefinitionRepository definitionRepository;
    private final DecisionServiceDefinitionRepository decisionServiceRepository;
    private final NotificationDefinitionRepository notificationRepository;

    /** Structural-only validation (unit tests without a directory). */
    public BpmnValidator(XmlInspector xmlInspector) {
        this(xmlInspector, null, null, null, null, null, null);
    }

    public BpmnValidator(XmlInspector xmlInspector,
            SlaDefinitionRepository slaRepository,
            FormDefinitionRepository formRepository,
            ServiceDefinitionRepository serviceRepository,
            ModelingDefinitionRepository definitionRepository) {
        this(xmlInspector, slaRepository, formRepository,
                serviceRepository, definitionRepository, null, null);
    }

    public BpmnValidator(XmlInspector xmlInspector,
            SlaDefinitionRepository slaRepository,
            FormDefinitionRepository formRepository,
            ServiceDefinitionRepository serviceRepository,
            ModelingDefinitionRepository definitionRepository,
            DecisionServiceDefinitionRepository decisionServiceRepository) {
        this(xmlInspector, slaRepository, formRepository,
                serviceRepository, definitionRepository,
                decisionServiceRepository, null);
    }

    @Autowired
    public BpmnValidator(XmlInspector xmlInspector,
            SlaDefinitionRepository slaRepository,
            FormDefinitionRepository formRepository,
            ServiceDefinitionRepository serviceRepository,
            ModelingDefinitionRepository definitionRepository,
            DecisionServiceDefinitionRepository decisionServiceRepository,
            NotificationDefinitionRepository notificationRepository) {
        this.xmlInspector = xmlInspector;
        this.slaRepository = slaRepository;
        this.formRepository = formRepository;
        this.serviceRepository = serviceRepository;
        this.definitionRepository = definitionRepository;
        this.decisionServiceRepository = decisionServiceRepository;
        this.notificationRepository = notificationRepository;
    }

    /**
     * SLA reference existence with runtime seed semantics: the
     * {@code loanApplicationSLA} seed materialises per tenant on
     * first use ({@code SlaDefinitionService.ensureSeed}, the same
     * rule {@code CmmnReferenceChecker.slaExists} applies), so it
     * counts as existing before it is stored — otherwise the seed
     * process itself cannot deploy in a fresh tenant until some
     * unrelated SLA read happens to materialise the seed.
     * Custom keys still must exist in the caller's tenant.
     */
    private boolean slaExists(String tenantId, String slaKey) {
        return SlaDefaults.SEED_SLA_KEY.equals(slaKey)
                || slaRepository
                        .findFirstByTenantIdAndSlaKeyOrderByVersionDesc(
                                tenantId, slaKey).isPresent();
    }

    public List<ValidationProblem> validate(String key, JsonNode content, String xml) {
        return validate(null, key, content, xml);
    }

    /**
     * Tenant-aware: a node {@code slaKey} (compiled by the editor to the
     * {@code sla:reference} extension the SLA runtime reads) that names no
     * SLA definition in the tenant is an error: the SLA runtime fails
     * process start for a dangling reference, so validate must block
     * deploy first instead of warning and letting start fail with a
     * generic error (sổ tay §7.1 validate ⇔ startable).
     */
    public List<ValidationProblem> validate(String tenantId, String key, JsonNode content,
                                            String xml) {
        List<ValidationProblem> problems = new ArrayList<>();
        boolean xmlOnly = xml != null && !xml.isBlank()
                && xmlInspector.wellFormednessProblem(xml).isEmpty()
                && (!JsonNodes.isObject(content)
                        || JsonNodes.size(JsonNodes.array(content, "nodes")) == 0)
                && (!xmlInspector.elementIdsByLocalNameInModel(xml, "BPMN", "startEvent")
                        .isEmpty()
                        || !xmlInspector.elementIdsByLocalNameInModel(xml,
                                "BPMN", "choreographyTask").isEmpty()
                        || !xmlInspector.elementIdsByLocalNameInModel(xml,
                                "BPMN", "subChoreography").isEmpty()
                        || !xmlInspector.elementIdsByLocalNameInModel(xml,
                                "BPMN", "callChoreography").isEmpty());
        if (xmlOnly) {
            // Model saved through the API with XML and an empty editor
            // graph: deploy runs the XML, so validate judges the XML
            // (conditions, timers, implementations, references below)
            // instead of calling the empty graph invalid while deploy
            // succeeds (§7.1). A graph WITH nodes must still agree
            // with the XML (validateContentXmlAgreement).
            validateXml(tenantId, key, xml, problems);
            validateXmlOnlyReferences(tenantId, key, xml, problems);
            return dedupeProblems(problems);
        }
        if (!JsonNodes.isObject(content)) {
            problems.add(ValidationProblem.error(ProblemIds.CONTENT_MISSING,
                    "BPMN content object is required"));
        } else {
            validateGraph(tenantId, key, content, xml, problems);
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
        validateXml(tenantId, key, xml, problems);
        // A graph WITH nodes still deploys the XML, so an XML
        // sla:reference the graph never mentions (no slaKey on the
        // node) must be existence-checked here too, not only on
        // the xmlOnly path: a ghost reference otherwise validates
        // clean, deploys, and only fails process start in the SLA
        // runtime (GF-1 reopen, §7.1 validate ⇔ startable).
        validateXmlSlaReferences(tenantId, xml, problems);
        return dedupeProblems(problems);
    }

    /** One line per distinct problem (id + message): overlapping
     *  graph/XML/delegate checks must not bury the modeller in
     *  duplicate rows (W2-BPMN-REV-IDREF17, mirroring
     *  CmmnValidator). */
    private static List<ValidationProblem> dedupeProblems(
            List<ValidationProblem> problems) {
        List<ValidationProblem> deduped = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ValidationProblem problem : problems) {
            if (seen.add(problem.id() + "\n" + problem.message())) {
                deduped.add(problem);
            }
        }
        return deduped;
    }

    /** Seed DMN presence for the decision-seed exemption; null
     *  when no definition directory is wired. */
    private Boolean seedDmnPresent(String tenantId) {
        if (definitionRepository == null || tenantId == null) {
            return null;
        }
        return definitionRepository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                        tenantId, ModelingTypes.DMN,
                        DecisionServiceConstants.SEED_DMN_KEY)
                .isPresent();
    }

    private void validateGraph(String tenantId, String key, JsonNode content,
                               String xml,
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
        validateExtended(tenantId, key, nodesById, typesById, xml, problems);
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
        validateContentXmlAgreement(nodesById, typesById, edges, xml,
                problems);
    }

    /** Content node types that never appear as a flow element in XML. */
    private static final Set<String> XML_EXEMPT_TYPES = Set.of(
            "pool", "lane", "dataobject", "datastore", "datainput",
            "dataoutput", "textannotation", "group", "conversation",
            "subconversation", "callconversation", "choreographytask",
            "subchoreography", "callchoreography");

    /** XML flow-element local names that must exist in the graph. */
    private static final String[] XML_FLOW_ELEMENTS = {
            "startEvent", "endEvent", "intermediateCatchEvent",
            "intermediateThrowEvent", "boundaryEvent", "userTask",
            "serviceTask", "scriptTask", "sendTask", "receiveTask",
            "manualTask", "businessRuleTask", "callActivity", "subProcess",
            "adHocSubProcess", "transaction", "exclusiveGateway",
            "parallelGateway", "inclusiveGateway", "eventBasedGateway",
            "complexGateway", "task", "decisionTask", "choreographyTask",
            "subChoreography", "callChoreography"};

    /** Flow-elements containers (W2-BPMN-REV-IDREF6). */
    private static final Set<String> XML_CONTAINER_TYPES = Set.of(
            "process", "subProcess", "adHocSubProcess", "transaction");

    /**
     * XML activity local names: the only elements that may carry
     * {@code isForCompensation}. The engine XSD rejects the
     * attribute on any other element whatever its value, and a
     * non-boolean value on an activity (probe 2026-12-22).
     */
    private static final Set<String> XML_ACTIVITY_TYPES = Set.of(
            "task", "userTask", "serviceTask", "scriptTask",
            "sendTask", "receiveTask", "manualTask",
            "businessRuleTask", "callActivity", "subProcess",
            "adHocSubProcess", "transaction", "choreographyTask",
            "subChoreography", "callChoreography");

    /** Boolean lexical values the engine XSD accepts (trimmed). */
    private static final Set<String> XML_BOOLEAN_VALUES = Set.of(
            "true", "false", "1", "0");

    /**
     * Container content-model order ranks per container type
     * (BPMN XSD Semantic.xsd, probe 2026-12-22 REV-IDREF7): a
     * process tail is artifact -> resourceRole ->
     * correlationSubscription -> supports, but a subProcess /
     * adHocSubProcess / transaction is an Activity, so its
     * resourceRole (performer/potentialOwner/...) precedes the
     * laneSet and flow elements and artifacts come last
     * (adHoc completionCondition after the artifacts).
     * correlationSubscription/supports belong to a process only,
     * completionCondition to an ad-hoc subprocess only, and
     * categoryValueRef/incoming/outgoing/data associations/loop
     * characteristics to an activity container only; those return
     * {@code -2} (invalid in this container at any position).
     * Unknown children return {@code -1} and are never blocked.
     */
    private static int containerChildRank(String container,
            String local) {
        boolean process = "process".equals(container);
        boolean adHoc = "adHocSubProcess".equals(container);
        if (process) {
            return switch (local) {
                case "documentation" -> 0;
                case "extensionElements" -> 1;
                case "supportedInterfaceRef" -> 2;
                case "ioSpecification" -> 3;
                case "ioBinding" -> 4;
                case "auditing" -> 5;
                case "monitoring" -> 6;
                case "property" -> 7;
                case "laneSet" -> 8;
                case "association", "textAnnotation", "group" -> 10;
                case "resourceRole", "performer", "humanPerformer",
                        "potentialOwner" -> 11;
                case "correlationSubscription" -> 12;
                case "supports" -> 13;
                case "completionCondition", "categoryValueRef",
                        "incoming", "outgoing", "dataInputAssociation",
                        "dataOutputAssociation",
                        "standardLoopCharacteristics",
                        "multiInstanceLoopCharacteristics" -> -2;
                default -> isFlowElement(local) ? 9 : -1;
            };
        }
        return switch (local) {
            case "documentation" -> 0;
            case "extensionElements" -> 1;
            case "auditing" -> 2;
            case "monitoring" -> 3;
            case "categoryValueRef" -> 4;
            case "incoming" -> 5;
            case "outgoing" -> 6;
            case "ioSpecification" -> 7;
            case "property" -> 8;
            case "dataInputAssociation", "dataOutputAssociation" -> 9;
            case "resourceRole", "performer", "humanPerformer",
                    "potentialOwner" -> 10;
            case "standardLoopCharacteristics",
                    "multiInstanceLoopCharacteristics" -> 11;
            case "laneSet" -> 12;
            case "association", "textAnnotation", "group" -> 14;
            case "completionCondition" -> adHoc ? 15 : -2;
            case "correlationSubscription", "supports",
                    "supportedInterfaceRef", "ioBinding" -> -2;
            default -> isFlowElement(local) ? 13 : -1;
        };
    }

    private static boolean isFlowElement(String local) {
        for (String flowElement : XML_FLOW_ELEMENTS) {
            if (flowElement.equals(local)) {
                return true;
            }
        }
        return "sequenceFlow".equals(local)
                || "dataObject".equals(local)
                || "dataObjectReference".equals(local)
                || "dataStoreReference".equals(local);
    }

    /**
     * True for an element in the exact BPMN model namespace
     * (or none) outside any foreign-namespace subtree
     * (MRR-319/320 / IDREF51): a lookalike namespace
     * containing the MODEL string and a task nested in vendor
     * extensionElements are metadata, not flow elements. A
     * BPMN-namespace element inside extensionElements is
     * still judged here: the engine XSD rejects that
     * placement at deploy (IDREF6), unlike foreign-namespace
     * extension content it ignores.
     */
    private static boolean isBpmnElement(
            org.w3c.dom.Element element) {
        String ns = element.getNamespaceURI();
        return (ns == null || ns.isBlank()
                || ModelTypeTaskCompiler.BPMN_MODEL_NS.equals(ns))
                && !ModelTypeTaskCompiler
                        .hasForeignAncestor(element);
    }

    private static String localName(org.w3c.dom.Element element) {
        return element.getLocalName() == null
                ? element.getNodeName() : element.getLocalName();
    }

    /**
     * Editor node type (normalized) -> XML flow-element local names
     * (lowercase) that legitimately carry it. Specialised editor types
     * collapse onto generic XML elements (a DMN/audit task is a
     * serviceTask, every boundary flavour is a boundaryEvent), so the
     * agreement check compares families, not spellings — but a user
     * task in the diagram whose XML element is a serviceTask is a
     * different element at runtime and must not validate.
     */
    private static final Map<String, Set<String>> XML_TYPES_BY_CONTENT_TYPE =
            Map.ofEntries(
                    Map.entry("startevent", Set.of("startevent")),
                    Map.entry("start", Set.of("startevent")),
                    Map.entry("messagestart", Set.of("startevent")),
                    Map.entry("timerstart", Set.of("startevent")),
                    Map.entry("signalstart", Set.of("startevent")),
                    Map.entry("escalationstart", Set.of("startevent")),
                    Map.entry("conditionalstart", Set.of("startevent")),
                    Map.entry("multiplestart", Set.of("startevent")),
                    Map.entry("endevent", Set.of("endevent")),
                    Map.entry("end", Set.of("endevent")),
                    Map.entry("errorend", Set.of("endevent")),
                    Map.entry("terminateend", Set.of("endevent")),
                    Map.entry("compensateend", Set.of("endevent")),
                    Map.entry("cancelend", Set.of("endevent")),
                    Map.entry("intermediatemessage",
                            Set.of("intermediatecatchevent")),
                    Map.entry("intermediatetimer",
                            Set.of("intermediatecatchevent")),
                    Map.entry("signalcatch",
                            Set.of("intermediatecatchevent")),
                    Map.entry("conditionalcatch",
                            Set.of("intermediatecatchevent")),
                    Map.entry("linkcatch",
                            Set.of("intermediatecatchevent")),
                    Map.entry("multiplecatch",
                            Set.of("intermediatecatchevent")),
                    Map.entry("parallelmultiplecatch",
                            Set.of("intermediatecatchevent")),
                    Map.entry("intermediatecatchevent",
                            Set.of("intermediatecatchevent")),
                    Map.entry("signalthrow",
                            Set.of("intermediatethrowevent")),
                    Map.entry("escalationthrow",
                            Set.of("intermediatethrowevent")),
                    Map.entry("linkthrow",
                            Set.of("intermediatethrowevent")),
                    Map.entry("intermediatethrowevent",
                            Set.of("intermediatethrowevent")),
                    Map.entry("boundarytimer", Set.of("boundaryevent")),
                    Map.entry("boundaryerror", Set.of("boundaryevent")),
                    Map.entry("boundarymessage", Set.of("boundaryevent")),
                    Map.entry("boundarycompensation",
                            Set.of("boundaryevent")),
                    Map.entry("boundarysignal", Set.of("boundaryevent")),
                    Map.entry("boundaryescalation",
                            Set.of("boundaryevent")),
                    Map.entry("boundaryconditional",
                            Set.of("boundaryevent")),
                    Map.entry("boundarycancel", Set.of("boundaryevent")),
                    Map.entry("multipleboundary",
                            Set.of("boundaryevent")),
                    Map.entry("boundaryevent", Set.of("boundaryevent")),
                    Map.entry("task", Set.of("task")),
                    Map.entry("usertask", Set.of("usertask")),
                    Map.entry("humantask", Set.of("usertask")),
                    Map.entry("servicetask", Set.of("servicetask")),
                    Map.entry("scripttask", Set.of("scripttask")),
                    Map.entry("dmntask",
                            Set.of("servicetask", "businessruletask")),
                    Map.entry("businessruletask",
                            Set.of("businessruletask", "servicetask")),
                    Map.entry("audittask", Set.of("servicetask")),
                    Map.entry("callactivity", Set.of("callactivity")),
                    Map.entry("sendtask", Set.of("sendtask")),
                    Map.entry("receivetask", Set.of("receivetask")),
                    Map.entry("manualtask", Set.of("manualtask")),
                    Map.entry("exclusivegateway",
                            Set.of("exclusivegateway")),
                    Map.entry("parallelgateway",
                            Set.of("parallelgateway")),
                    Map.entry("inclusivegateway",
                            Set.of("inclusivegateway")),
                    Map.entry("eventgateway",
                            Set.of("eventbasedgateway")),
                    Map.entry("complexgateway",
                            Set.of("complexgateway")),
                    Map.entry("gateway", Set.of("exclusivegateway",
                            "parallelgateway", "inclusivegateway",
                            "eventbasedgateway", "complexgateway")),
                    Map.entry("subprocess",
                            Set.of("subprocess", "adhocsubprocess",
                                    "transaction")),
                    Map.entry("adhocsubprocess",
                            Set.of("adhocsubprocess", "subprocess")),
                    Map.entry("transaction",
                            Set.of("transaction", "subprocess")));

    /**
     * Diagram and XML are the same data (sổ tay §2): deploy runs the
     * XML, so a flow node present on only one side either never runs
     * (graph-only) or is invisible/uneditable in the editor (XML-only,
     * e.g. an extra service task with no implementation). Both are
     * validation errors, as are sequence flows present on one side
     * and an id whose element type differs between diagram and XML.
     */
    private void validateContentXmlAgreement(
            Map<String, JsonNode> nodesById, Map<String, String> typesById,
            JsonNode edges, String xml,
            List<ValidationProblem> problems) {
        if (xml == null || xml.isBlank()
                || xmlInspector.wellFormednessProblem(xml).isPresent()) {
            return; // missing/malformed XML is reported separately
        }
        Map<String, String> xmlTypesById = xmlFlowTypesById(xml);
        Set<String> xmlNodeIds = xmlTypesById.keySet();
        for (Map.Entry<String, String> entry : typesById.entrySet()) {
            if (XML_EXEMPT_TYPES.contains(entry.getValue())
                    || !KNOWN_TYPES.contains(entry.getValue())) {
                continue;
            }
            if (!xmlNodeIds.contains(entry.getKey())) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                        "Node '" + entry.getKey() + "' is in the diagram "
                                + "but not in the XML; deploying the XML "
                                + "would silently drop it"));
                continue;
            }
            Set<String> expectedXmlTypes =
                    XML_TYPES_BY_CONTENT_TYPE.get(entry.getValue());
            String xmlType = xmlTypesById.get(entry.getKey());
            if (expectedXmlTypes != null
                    && !expectedXmlTypes.contains(xmlType)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                        "Node '" + entry.getKey() + "' is a "
                                + entry.getValue() + " in the diagram "
                                + "but a " + xmlType + " in the XML; "
                                + "deploying the XML would run a "
                                + "different element than the diagram "
                                + "shows"));
            }
        }
        // Choreography elements inside a called choreography
        // are generated root content, not diagram nodes.
        Set<String> calledChoreographyIds = new HashSet<>();
        try {
            var document = XmlDom.parse(xml);
            Set<String> calledIds = new HashSet<>();
            for (org.w3c.dom.Element call
                    : XmlDom.elements(document, "callChoreography")) {
                String called = firstNonBlankAttr(call,
                        "calledChoreographyRef", "calledElement");
                if (called != null) {
                    calledIds.add(called);
                }
            }
            for (org.w3c.dom.Element choreography
                    : XmlDom.elements(document, "choreography")) {
                if (calledIds.contains(
                        choreography.getAttribute("id"))) {
                    collectIds(choreography, calledChoreographyIds);
                }
            }
        } catch (Exception e) {
            // malformed XML is reported separately
        }
        for (String xmlId : xmlNodeIds) {
            if (!nodesById.containsKey(xmlId)
                    && !calledChoreographyIds.contains(xmlId)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                        "XML element '" + xmlId + "' is not in the "
                                + "diagram; it would run but cannot be "
                                + "seen or edited"));
            }
        }
        Set<String> xmlFlowIds = xmlInspector
                .elementIdsByLocalNameInModel(xml, "BPMN",
                        "sequenceFlow");
        Set<String> contentFlowIds = new HashSet<>();
        if (edges != null) {
            for (JsonNode edge : edges) {
                String kind = JsonNodes.text(edge, "kind");
                if (kind != null && !"sequence".equals(kind)) {
                    continue;
                }
                String edgeId = JsonNodes.text(edge, "id");
                if (edgeId != null) {
                    contentFlowIds.add(edgeId);
                }
            }
        }
        for (String edgeId : contentFlowIds) {
            if (!xmlFlowIds.contains(edgeId)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                        "Sequence flow '" + edgeId + "' is in the diagram "
                                + "but not in the XML"));
            }
        }
        for (String flowId : xmlFlowIds) {
            if (!contentFlowIds.contains(flowId)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                        "XML sequence flow '" + flowId + "' is not in "
                                + "the diagram"));
            }
        }
        validateContentXmlValues(nodesById, edges, xml, problems);
    }

    /**
     * Same ids are not the same data (sổ tay §2): deploy runs the XML,
     * so a sequence flow whose source/target/condition differs between
     * diagram and XML, or a task whose assignee/form reference differs,
     * runs a different process than the diagram shows. Both-present
     * assignee values must agree (an assignment target compiles to
     * assignee/candidates in XML, so absence on one side is not a
     * mismatch); form and SLA references must agree exactly,
     * including presence, because the editor writes them to both
     * sides and the runtime reads them from the XML — an SLA
     * reference present only in the XML runs an SLA the diagram
     * never shows (and a ghost one fails start, GF-1 reopen).
     */
    private void validateContentXmlValues(
            Map<String, JsonNode> nodesById, JsonNode edges, String xml,
            List<ValidationProblem> problems) {
        try {
            var document = XmlDom.parse(xml);
            Map<String, org.w3c.dom.Element> xmlById = new HashMap<>();
            for (org.w3c.dom.Element element : XmlDom.allElements(document)) {
                String id = element.getAttribute("id");
                if (id != null && !id.isBlank()) {
                    xmlById.putIfAbsent(id, element);
                }
            }
            if (edges != null) {
                for (JsonNode edge : edges) {
                    String kind = JsonNodes.text(edge, "kind");
                    if (kind != null && !"sequence".equals(kind)) {
                        continue;
                    }
                    String edgeId = JsonNodes.text(edge, "id");
                    org.w3c.dom.Element flow = edgeId == null ? null
                            : xmlById.get(edgeId);
                    if (flow == null
                            || !"sequenceFlow".equals(flow.getLocalName())) {
                        continue; // id mismatch already reported
                    }
                    compareFlowField(edgeId, "source",
                            JsonNodes.text(edge, "source"),
                            blankToNull(flow.getAttribute("sourceRef")),
                            problems);
                    compareFlowField(edgeId, "target",
                            JsonNodes.text(edge, "target"),
                            blankToNull(flow.getAttribute("targetRef")),
                            problems);
                    String contentCondition = normalizeCondition(
                            JsonNodes.text(edge, "condition"));
                    String xmlCondition = normalizeCondition(
                            XmlDom.childText(flow, "conditionExpression"));
                    if (!java.util.Objects.equals(contentCondition,
                            xmlCondition)) {
                        problems.add(ValidationProblem.error(
                                ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                                "Sequence flow '" + edgeId
                                        + "' condition differs between "
                                        + "the diagram and the XML; "
                                        + "deploying the XML would take "
                                        + "a different branch than the "
                                        + "diagram shows"));
                    }
                }
            }
            for (Map.Entry<String, JsonNode> entry : nodesById.entrySet()) {
                org.w3c.dom.Element element = xmlById.get(entry.getKey());
                if (element == null) {
                    continue; // id mismatch already reported
                }
                compareNodeField(entry.getKey(), "assignee",
                        propsText(entry.getValue(), "assignee"),
                        XmlDom.attrByLocalName(element, "assignee"),
                        false, problems);
                compareNodeField(entry.getKey(), "form reference",
                        propsText(entry.getValue(), "formKey"),
                        xmlFormKey(element), true, problems);
                String slaKey = propsText(entry.getValue(), "slaKey");
                if (slaKey == null) {
                    slaKey = propsText(entry.getValue(), "slaRef");
                }
                compareSlaReference(entry.getKey(), slaKey,
                        xmlSlaReferenceKeys(element), problems);
                // Service reference must agree exactly, presence
                // included (like the form reference): the delegate
                // reads sr:service from the XML, so a serviceKey that
                // only exists in the diagram deploys fine and then
                // fails at runtime with SERVICE_NOT_CONFIGURED
                // (runtime-2, §7.1).
                String[] xmlService = xmlServiceRef(element);
                compareNodeField(entry.getKey(), "service reference",
                        propsText(entry.getValue(), "serviceKey"),
                        xmlService[0], true, problems);
                compareNodeField(entry.getKey(), "service operation",
                        propsText(entry.getValue(), "operationKey"),
                        xmlService[1], true, problems);
            }
            // A process-level SLA reference runs on process start
            // (SlaBpmnEventListener.onProcessStarted) but the graph
            // has no process SLA field to show it in, so any such
            // reference is a hidden SLA the diagram never declares
            // — presence mismatch, seed included (GF-1 ghost alias
            // retest). XML-only definitions never reach this
            // compare: with no diagram, a process SLA is the
            // declared behaviour and only existence is checked.
            for (org.w3c.dom.Element element
                    : XmlDom.allElements(document)) {
                if (!"process".equals(element.getLocalName())
                        || !isBpmnElement(element)) {
                    continue;
                }
                for (String slaKey : new LinkedHashSet<>(
                        xmlSlaReferenceKeys(element))) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                            "Process '" + element.getAttribute("id")
                                    + "' SLA reference '"
                                    + displaySlaKey(slaKey)
                                    + "' is in the XML but the diagram "
                                    + "has no process SLA reference; "
                                    + "deploying the XML would run an "
                                    + "SLA the diagram does not show"));
                }
            }
        } catch (Exception e) {
            // malformed XML is reported separately
        }
    }

    /**
     * Node SLA presence/value agreement over <em>every</em> XML
     * occurrence: the diagram declares at most one {@code slaKey},
     * so the distinct XML keys must be exactly that key (or none).
     * A second, different reference is a conflict the runtime's
     * first-wins read would hide (duplicate seed+ghost validated
     * clean before GF-1 ghost alias); an identical duplicate
     * declares the same SLA twice and stays clean.
     */
    private void compareSlaReference(String nodeId, String contentValue,
            List<String> xmlValues,
            List<ValidationProblem> problems) {
        Set<String> distinct = new LinkedHashSet<>(xmlValues);
        Set<String> expected = contentValue == null
                ? Set.of() : Set.of(contentValue);
        if (!distinct.equals(expected)) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                    "Node '" + nodeId + "' SLA reference is '"
                            + contentValue + "' in the diagram but '"
                            + String.join(", ", distinct.stream()
                                    .map(BpmnValidator::displaySlaKey)
                                    .toList())
                            + "' in the XML; deploying the XML would "
                            + "run a different assignment than the "
                            + "diagram shows"));
        }
    }

    /**
     * Every SLA reference key one element carries, in document
     * order, recognised with the runtime's own rule
     * ({@link SlaReference#isSlaElement}: {@code sla} prefix, or
     * any prefix bound to a namespace ending {@code /sla} or
     * {@code :sla}). Extracting by canonical prefix only made an
     * alias-prefix ghost invisible to validate while the runtime
     * still read it and failed at start (GF-1 ghost alias, §7.1);
     * returning only the first occurrence hid a duplicate ghost
     * behind a seed. A blank key (missing, empty or whitespace)
     * is kept as {@code ""}: the runtime reads it, looks up a
     * blank SLA key and fails at start, so skipping it here made
     * validate/deploy pass and only test-run fail (GF-1 QA1
     * blank key) — as an occurrence it now fails existence and
     * presence like any other dangling reference.
     */
    private List<String> xmlSlaReferenceKeys(
            org.w3c.dom.Element element) {
        List<String> keys = new ArrayList<>();
        for (org.w3c.dom.Element extensions
                : XmlDom.children(element, "extensionElements")) {
            var children = extensions.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                if (children.item(i) instanceof org.w3c.dom.Element child
                        && "reference".equals(child.getLocalName())
                        && SlaReference.isSlaElement(
                                child.getNamespaceURI(),
                                child.getPrefix())) {
                    String key = blankToNull(
                            child.getAttribute("key"));
                    keys.add(key == null ? "" : key);
                }
            }
        }
        return keys;
    }

    /** Blank SLA keys read as {@code (blank)} in problem text. */
    private static String displaySlaKey(String slaKey) {
        return slaKey == null || slaKey.isBlank() ? "(blank)" : slaKey;
    }

    private void compareFlowField(String edgeId, String field,
            String contentValue, String xmlValue,
            List<ValidationProblem> problems) {
        if (!java.util.Objects.equals(contentValue, xmlValue)) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                    "Sequence flow '" + edgeId + "' " + field + " is '"
                            + contentValue + "' in the diagram but '"
                            + xmlValue + "' in the XML; deploying the "
                            + "XML would run a different flow than the "
                            + "diagram shows"));
        }
    }

    private void compareNodeField(String nodeId, String field,
            String contentValue, String xmlValue, boolean strict,
            List<ValidationProblem> problems) {
        boolean mismatch = strict
                ? !java.util.Objects.equals(contentValue, xmlValue)
                : contentValue != null && xmlValue != null
                        && !contentValue.equals(xmlValue);
        if (mismatch) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                    "Node '" + nodeId + "' " + field + " is '"
                            + contentValue + "' in the diagram but '"
                            + xmlValue + "' in the XML; deploying the "
                            + "XML would run a different assignment "
                            + "than the diagram shows"));
        }
    }

    /** flowable:formKey attribute, form:reference, or sr:reference. */
    private String xmlFormKey(org.w3c.dom.Element element) {
        String formKey = XmlDom.attrByLocalName(element, "formKey");
        if (formKey != null && !formKey.isBlank()) {
            return formKey.trim();
        }
        String reference = xmlReferenceKey(element, "form");
        if (reference != null) {
            return reference;
        }
        for (org.w3c.dom.Element extensions
                : XmlDom.children(element, "extensionElements")) {
            for (org.w3c.dom.Element child
                    : XmlDom.children(extensions, "reference")) {
                String value = child.getAttribute("formKey");
                if (value != null && !value.isBlank()) {
                    return value.trim();
                }
            }
        }
        return null;
    }

    /** key of a {@code <prefix:reference key="..."/>} extension. */
    private String xmlReferenceKey(org.w3c.dom.Element element,
            String prefix) {
        for (org.w3c.dom.Element extensions
                : XmlDom.children(element, "extensionElements")) {
            var children = extensions.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                if (children.item(i) instanceof org.w3c.dom.Element child
                        && "reference".equals(child.getLocalName())
                        && prefix.equals(child.getPrefix())) {
                    String key = child.getAttribute("key");
                    return key == null || key.isBlank()
                            ? null : key.trim();
                }
            }
        }
        return null;
    }

    /** {key, operation} of a {@code <sr:service>} extension. */
    private String[] xmlServiceRef(org.w3c.dom.Element element) {
        for (org.w3c.dom.Element extensions
                : XmlDom.children(element, "extensionElements")) {
            var children = extensions.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                if (children.item(i) instanceof org.w3c.dom.Element child
                        && "service".equals(child.getLocalName())
                        && "sr".equals(child.getPrefix())) {
                    return new String[] {
                            blankToNull(child.getAttribute("key")),
                            blankToNull(child.getAttribute("operation")) };
                }
            }
        }
        return new String[] { null, null };
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String normalizeCondition(String condition) {
        return condition == null || condition.isBlank() ? null
                : condition.trim().replaceAll("\\s+", " ");
    }

    /** Flow-element id -> lowercase XML local name, first wins. */
    private Map<String, String> xmlFlowTypesById(String xml) {
        Map<String, String> types = new HashMap<>();
        try {
            Set<String> flowElements = Set.of(XML_FLOW_ELEMENTS);
            for (org.w3c.dom.Element element
                    : XmlDom.allElements(XmlDom.parse(xml))) {
                String local = element.getLocalName();
                String id = element.getAttribute("id");
                if (local != null && flowElements.contains(local)
                        && isBpmnElement(element)
                        && !ModelTypeTaskCompiler
                                .hasExtensionAncestor(element)
                        && id != null && !id.isBlank()) {
                    types.putIfAbsent(id,
                            local.toLowerCase(Locale.ROOT));
                }
            }
        } catch (Exception e) {
            return Map.of(); // malformed XML is reported separately
        }
        return types;
    }

    /**
     * Decision reference one XML task element carries, read
     * through the shared extractor (MRR-300/301 / IDREF35): the
     * governing table key is decided by the XML element the
     * engine runs, never by the graph type — an sr decisionKey
     * on a plain serviceTask is metadata and governs nothing.
     */
    private record XmlDecisionRef(String serviceKey, String tableKey,
                                  String srDecisionKey,
                                  String type, boolean fieldConflict) {
    }

    private Map<String, XmlDecisionRef> xmlDecisionRefs(String xml) {
        Map<String, XmlDecisionRef> refs = new HashMap<>();
        if (xml == null || xml.isBlank()) {
            return refs;
        }
        try {
            var document = XmlDom.parse(xml);
            for (String localName : List.of("serviceTask",
                    "businessRuleTask")) {
                for (org.w3c.dom.Element element
                        : XmlDom.elements(document, localName)) {
                    if (!isBpmnElement(element)
                            || ModelTypeTaskCompiler
                                    .hasExtensionAncestor(
                                            element)) {
                        continue;
                    }
                    String id = element.getAttribute("id");
                    if (id == null || id.isBlank()) {
                        continue;
                    }
                    var reference = ModelTypeTaskCompiler
                            .decisionReference(element);
                    refs.put(id, new XmlDecisionRef(
                            reference.decisionServiceKey(),
                            reference.governingTableKey(),
                            reference.srDecisionKey(),
                            reference.type(),
                            reference.conflict()));
                }
            }
        } catch (Exception e) {
            return Map.of(); // malformed XML is reported separately
        }
        return refs;
    }

    private void validateExtended(String tenantId, String key,
            Map<String, JsonNode> nodesById,
            Map<String, String> typesById, String xml,
            List<ValidationProblem> problems) {
        Set<String> xmlServiceImplIds = xmlServiceImplementationIds(xml);
        Map<String, XmlDecisionRef> xmlDecisionRefs = xmlDecisionRefs(xml);
        Map<String, Map<String, String>> xmlSrById = xmlSrById(xml);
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
                            ProblemIds.BPMN_DECISION_REFERENCE_CONFLICT,
                            "DMN task '" + id + "' references both a "
                                    + "decision table and a decision "
                                    + "service; choose one"));
                } else if (!hasTable && !hasService) {
                    // Error, not warning: the task cannot run without a
                    // decision, so deploy must block (§7.1).
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_DMN_DECISION_MISSING,
                            "DMN task '" + id + "' has no decisionKey "
                                    + "or decisionServiceKey; deploy is "
                                    + "blocked until one is set"));
                }
                String decisionKey = propsText(node, "decisionKey");
                validateSrExpressionKey("'" + id + "'",
                        "decision table", decisionKey, problems);
                if (decisionKey != null
                        && !SrReferenceKeySyntax
                                .isExpression(decisionKey)
                        && tenantId != null
                        && definitionRepository != null
                        && definitionRepository
                                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                                        tenantId, ModelingTypes.DMN,
                                        decisionKey).isEmpty()) {
                    // Enterprise validation [docs]: referenced models
                    // (forms, decisions) exist in the app.
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_DECISION_REFERENCE_NOT_FOUND,
                            "DMN task '" + id + "' decision '"
                                    + decisionKey + "' does not exist in "
                                    + "this tenant"));
                }
                String decisionServiceKey =
                        propsText(node, "decisionServiceKey");
                validateSrExpressionKey("'" + id + "'",
                        "decision service", decisionServiceKey,
                        problems);
                if (decisionServiceKey != null
                        && !SrReferenceKeySyntax
                                .isExpression(decisionServiceKey)
                        && tenantId != null
                        && decisionServiceRepository != null
                        && !SrReferenceExistence
                                .decisionServiceResolvable(
                                        decisionServiceRepository,
                                        tenantId, decisionServiceKey,
                                        seedDmnPresent(tenantId))) {
                    // Same referenced-model rule as decisionKey
                    // [docs]: a ghost decision service must fail
                    // validate, not deploy/start (§7.1).
                    problems.add(ValidationProblem.error(
                            ProblemIds
                                    .BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND,
                            "DMN task '" + id + "' decision service '"
                                    + decisionServiceKey
                                    + "' does not exist in this tenant"));
                }
                XmlDecisionRef xmlRef = xmlDecisionRefs.get(id);
                if (decisionKey != null && xml != null
                        && !xml.isBlank()) {
                    // REG-RUNTIME2 (MRR-293/294/300): deploy runs
                    // the XML, so the graph decisionKey must equal
                    // the XML governing key decided by the XML
                    // element itself (shared extractor, IDREF35):
                    // a business graph over a plain serviceTask
                    // carrying only sr decisionKey metadata
                    // validated clean and deployed into a service
                    // task with no implementation (§7.1).
                    String xmlKey = xmlRef == null ? null
                            : xmlRef.tableKey();
                    if (!decisionKey.equals(xmlKey)) {
                        problems.add(ValidationProblem.error(
                                ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                                "DMN task '" + id + "' references "
                                        + "decision '" + decisionKey
                                        + "' in the diagram but the XML "
                                        + (xmlKey == null
                                                ? "does not carry that "
                                                        + "decision reference"
                                                : "references decision '"
                                                        + xmlKey + "'")
                                        + "; deploying the XML would "
                                        + "not run the decision the "
                                        + "diagram shows"));
                    }
                }
                if (decisionServiceKey != null && xmlRef != null
                        && !decisionServiceKey.equals(xmlRef.serviceKey())) {
                    // Deploy compiles the decision-service delegate
                    // from the XML sr:reference; XML carrying only a
                    // decisionTableReferenceKey runs as a DMN table
                    // task instead (and fails in the engine when that
                    // key names no table), so diagram and XML must
                    // agree on the reference (§2, §7.1).
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                            "DMN task '" + id + "' references decision "
                                    + "service '" + decisionServiceKey
                                    + "' in the diagram but the XML does "
                                    + "not carry that reference; "
                                    + "deploying the XML would not run "
                                    + "the decision service"));
                }
            }
            if ("audittask".equals(type)
                    && propsText(node, "auditType") == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_AUDIT_TYPE_MISSING,
                        "Audit task '" + id + "' has no audit type; "
                                + "deploy is blocked until it is set"));
            }
            // A plain service task wired straight to a platform
            // delegate is the same task kind in disguise: without
            // its config it must fail validate, not start
            // (adversarial-2 / runtime-2, §7.1).
            String delegate = propsText(node, "delegateExpression");
            if (isDelegateRef(delegate, "auditTask")
                    && propsText(node, "auditType") == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_AUDIT_TYPE_MISSING,
                        "Audit task '" + id + "' has no audit type; "
                                + "deploy is blocked until it is set"));
            }
            if (isDelegateRef(delegate, "serviceRegistryTask")
                    && propsText(node, "serviceKey") == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                        "Service task '" + id + "' runs a service "
                                + "reference but names no service; "
                                + "deploy is blocked until one is set"));
            }
            validateGraphSrReference(tenantId, id, type, node,
                    xml, xmlSrById, problems);
            String slaKey = propsText(node, "slaKey");
            if (slaKey == null) {
                slaKey = propsText(node, "slaRef");
            }
            if (slaKey != null && tenantId != null && slaRepository != null
                    && !slaExists(tenantId, slaKey)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_SLA_REFERENCE_NOT_FOUND,
                        "Node '" + id + "' SLA reference '" + slaKey
                                + "' does not exist in this tenant; "
                                + "deploy is blocked until the SLA "
                                + "exists or the reference is removed"));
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
            if ("callactivity".equals(type)) {
                String calledElement = propsText(node, "calledElement");
                if (calledElement == null) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_CALL_ELEMENT_MISSING,
                            "Call activity '" + id + "' has no "
                                    + "calledElement; deploy is blocked "
                                    + "until one is set"));
                } else if (!calledElement.contains("${")
                        && !calledElement.equals(key)
                        && tenantId != null
                        && definitionRepository != null
                        && definitionRepository
                                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                                        tenantId, ModelingTypes.BPMN,
                                        calledElement).isEmpty()) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_CALL_REFERENCE_NOT_FOUND,
                            "Call activity '" + id + "' called process '"
                                    + calledElement + "' does not exist "
                                    + "in this tenant"));
                }
            }
            if ("scripttask".equals(type)) {
                String script = propsText(node, "script");
                if (script == null) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.BPMN_SCRIPT_EMPTY,
                            "Script task '" + id + "' has no script"));
                } else {
                    // Scripts run inside the JVM without isolation:
                    // only the safe assignment subset may deploy, so
                    // a model can never read server files or kill
                    // the backend (adversarial-1).
                    ScriptSafetyChecker.problem(script).ifPresent(
                            reason -> problems.add(
                                    ValidationProblem.error(
                                            ProblemIds.BPMN_SCRIPT_UNSAFE,
                                            "Script task '" + id
                                                    + "' is blocked: "
                                                    + reason)));
                }
            }
            if ((type.contains("message") && !type.contains("boundary")
                    || "boundarymessage".equals(type))
                    && propsText(node, "messageName") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_MESSAGE_NAME_MISSING,
                        "Message event '" + id + "' has no messageName"));
            }
            String dueDate = propsText(node, "dueDate");
            if (dueDate != null && !dueDate.contains("${")
                    && !dueDate.contains("#{")
                    && !isValidTimerValue(dueDate)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_DUE_DATE_INVALID,
                        "Node '" + id + "' dueDate '" + dueDate
                                + "' is not an ISO-8601 date, date-time "
                                + "or duration, or a valid expression"));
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

    /** xsd:integer/int lexical after collapse (MRR-355). */
    private static boolean isIntLexical(String value) {
        if (value == null
                || !value.trim().matches("[+-]?[0-9]+")) {
            return false;
        }
        try {
            long parsed = Long.parseLong(value.trim());
            return parsed >= Integer.MIN_VALUE
                    && parsed <= Integer.MAX_VALUE;
        } catch (NumberFormatException e) {
            return false;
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

    /** XML service tasks / call activities must be runnable as saved. */
    private void validateXmlOnlyReferences(String tenantId, String key,
            String xml, List<ValidationProblem> problems) {
        Set<String> implemented = xmlServiceImplementationIds(xml);
        for (var attrs : xmlInspector.elementAttributes(xml, "serviceTask")) {
            String id = attrs.get("id");
            if (id != null && !implemented.contains(id)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_SERVICE_IMPLEMENTATION_MISSING,
                        "Service task '" + id + "' has no implementation "
                                + "(class, delegate expression, type, "
                                + "operation, expression or service "
                                + "reference); deploy is blocked until "
                                + "one is set"));
            }
        }
        // XML-only DMN tasks: deploy runs this XML, so a ghost
        // decision service/table (or a DMN task with neither) must
        // fail validate here instead of in the engine at deploy
        // with a raw validation-set message (§7.1).
        for (Map.Entry<String, XmlDecisionRef> entry
                : xmlDecisionRefs(xml).entrySet()) {
            String id = entry.getKey();
            XmlDecisionRef ref = entry.getValue();
            // A ghost decisionServiceKey is reported once by
            // validateXmlSrReferences for every compiler task
            // element (sendTask included, REV-IDREF10).
            if (ref.serviceKey() == null
                    && "dmn".equals(ref.type())
                    && !ref.fieldConflict()) {
                if (ref.tableKey() == null) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_DMN_DECISION_MISSING,
                            "DMN task '" + id + "' has no decision "
                                    + "table or decision service; "
                                    + "deploy is blocked until one "
                                    + "is set"));
                } else if (!ref.tableKey().contains("${")
                        && tenantId != null
                        && definitionRepository != null
                        && definitionRepository
                                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                                        tenantId, ModelingTypes.DMN,
                                        ref.tableKey()).isEmpty()) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_DECISION_REFERENCE_NOT_FOUND,
                            "DMN task '" + id + "' decision '"
                                    + ref.tableKey()
                                    + "' does not exist in this tenant"));
                }
            }
        }
        for (var attrs : xmlInspector.elementAttributes(xml, "callActivity")) {
            String id = attrs.get("id");
            String called = attrs.get("calledElement");
            if (called == null || called.isBlank()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CALL_ELEMENT_MISSING,
                        "Call activity '" + id + "' has no calledElement; "
                                + "deploy is blocked until one is set"));
            } else if (!called.contains("${") && !called.equals(key)
                    && tenantId != null && definitionRepository != null
                    && definitionRepository
                            .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                                    tenantId, ModelingTypes.BPMN, called)
                            .isEmpty()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CALL_REFERENCE_NOT_FOUND,
                        "Call activity '" + id + "' called process '"
                                + called + "' does not exist in this "
                                + "tenant"));
            }
        }
        validateXmlSlaReferences(tenantId, xml, problems);
    }

    /**
     * Every XML SLA reference occurrence must name an SLA that
     * exists in the caller's tenant (seed key counts, see
     * {@link #slaExists}): a dangling reference fails process start
     * in the SLA runtime, so validate blocks it first (§7.1).
     * Runs on both paths — XML-only definitions and graphs with
     * nodes, whose XML may carry a reference the graph omits
     * (GF-1 reopen: graph without slaKey + ghost XML reference
     * validated clean and deployed, then start failed). Every
     * occurrence is checked, recognised by the runtime's
     * namespace rule ({@link #xmlSlaReferenceKeys}): an
     * alias-prefix ghost, a ghost duplicated behind a seed on
     * the same element, or a blank key is the same dangling
     * reference (GF-1 ghost alias / blank-key retests).
     */
    private void validateXmlSlaReferences(String tenantId, String xml,
            List<ValidationProblem> problems) {
        if (xml == null || xml.isBlank() || tenantId == null
                || slaRepository == null) {
            return;
        }
        try {
            var document = XmlDom.parse(xml);
            for (org.w3c.dom.Element element : XmlDom.allElements(document)) {
                for (String slaKey : xmlSlaReferenceKeys(element)) {
                    if (slaKey.isBlank()
                            || !slaExists(tenantId, slaKey)) {
                        problems.add(ValidationProblem.error(
                                ProblemIds.BPMN_SLA_REFERENCE_NOT_FOUND,
                                "Node '" + element.getAttribute("id")
                                        + "' SLA reference '"
                                        + displaySlaKey(slaKey)
                                        + "' does not exist in this "
                                        + "tenant; deploy is blocked "
                                        + "until the SLA exists or the "
                                        + "reference is removed"));
                    }
                }
            }
        } catch (Exception e) {
            // malformed XML is reported separately
        }
    }

    /**
     * XML-side structure the engine trusts at deploy/start: sequence
     * flow source/target and default-flow references must name real
     * elements (a ghost ref deploys a flow that can never run, or
     * fails in the engine), the main process must be executable, and
     * expression attributes (delegateExpression, assignee, ...) must
     * parse — the same checks the editor content gets (§7.1).
     */
    private void validateXmlStructure(String tenantId, String key,
            String xml,
            List<ValidationProblem> problems) {
        try {
            var document = XmlDom.parse(xml);
            Map<String, String> flowTypesById = xmlFlowTypesById(xml);
            Set<String> flowNodeIds = flowTypesById.keySet();
            // Element id -> nearest flow-elements container
            // (process / subProcess / adHocSubProcess /
            // transaction). A sequence flow whose endpoints live
            // in different containers validates clean on a
            // document-wide id scan and then fails deploy with a
            // generic message (probe 2026-12-21, REV-IDREF4:
            // cross-subProcess both directions and declaration
            // positions, event/adHoc/transaction/nested alike),
            // so source and target containers must match. Only
            // the endpoints are compared: a flow declared in
            // another container whose endpoints share one
            // deploys and starts (probes AA/AB), and a boundary
            // event declared in the process but attached to a
            // node inside a subProcess flows outside legally
            // (probe I) — its container is where it is declared.
            Map<String, org.w3c.dom.Element> containerByElementId =
                    new HashMap<>();
            Set<String> compensationHandlerIds = new HashSet<>();
            for (org.w3c.dom.Element element
                    : XmlDom.allElements(document)) {
                String elementId = blankToNull(
                        element.getAttribute("id"));
                if (elementId != null) {
                    containerByElementId.putIfAbsent(elementId,
                            nearestContainer(element));
                    // Only exact "true" makes a compensation
                    // handler the engine refuses sequence flows
                    // for; =1 and " true " deploy (probe
                    // 2026-12-22, REV-IDREF6).
                    if ("true".equals(element.getAttribute(
                            "isForCompensation"))) {
                        compensationHandlerIds.add(elementId);
                    }
                }
                validateIsForCompensation(element, problems);
            }
            validateContainerChildOrder(document, problems);
            validateXmlChoreography(document, problems);
            validateXmlSendTasks(document, problems);
            validateXmlSrReferences(tenantId, document, problems);
            validateXmlReferenceTargets(tenantId, document,
                    problems);
            validateXmlProbedReferences(document, problems);
            validateXmlInterfaces(document, problems);
            for (org.w3c.dom.Element loop : XmlDom.elements(
                    document, "standardLoopCharacteristics")) {
                // MRR-359 / IDREF83: loopCondition presence
                // is direct text — documentation-only is
                // XSD-valid but has no condition, and the
                // compiler reads direct text, so counting
                // getTextContent validated clean then deploy
                // 422. MRR-358 / IDREF82: a loopMaximum
                // outside the int lexical space strips to
                // absent (plain integer MRR-355), so it does
                // not count as a maximum here either.
                boolean hasCondition = XmlDom.children(loop,
                        "loopCondition").stream().anyMatch(child ->
                                !XmlDom.directText(child)
                                        .isBlank());
                if (!hasCondition && !isIntLexical(
                        loop.getAttribute("loopMaximum"))) {
                    org.w3c.dom.Node parent = loop.getParentNode();
                    String owner = parent instanceof
                            org.w3c.dom.Element ownerElement
                            ? blankToNull(ownerElement
                                    .getAttribute("id")) : null;
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_LOOP_CONDITION_MISSING,
                            "Standard loop on activity '"
                                    + owner + "' has neither a "
                                    + "loop condition nor a loop "
                                    + "maximum; deploy is blocked "
                                    + "until one is set"));
                }
            }
            for (org.w3c.dom.Element association
                    : XmlDom.elements(document, "association")) {
                String parent = association.getParentNode()
                        instanceof org.w3c.dom.Element parentElement
                        ? localName(parentElement) : "";
                if (isBpmnElement(association)
                        && !XML_CONTAINER_TYPES.contains(parent)
                        && !"collaboration".equals(parent)
                        && !"choreography".equals(parent)
                        && !"subChoreography".equals(parent)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_XML_STRUCTURE_INVALID,
                            "XML association '"
                                    + association.getAttribute("id")
                                    + "' is declared inside '"
                                    + parent + "', not in a process "
                                    + "or sub-process; deploy is "
                                    + "blocked until it is moved "
                                    + "into the container that holds "
                                    + "its elements"));
                }
            }
            Map<String, String> flowSources = new HashMap<>();
            for (org.w3c.dom.Element flow
                    : XmlDom.elements(document, "sequenceFlow")) {
                String flowId = flow.getAttribute("id");
                String source = blankToNull(flow.getAttribute("sourceRef"));
                String target = blankToNull(flow.getAttribute("targetRef"));
                if (flowId != null && !flowId.isBlank()) {
                    flowSources.put(flowId, source);
                }
                org.w3c.dom.Element flowContainer =
                        nearestContainer(flow);
                // A sequence flow declared outside a flow-elements
                // container (definitions, laneSet, lane,
                // extensionElements, collaboration, ...) fails
                // deploy even with both ends in one container;
                // declared in another container it deploys
                // (AA/AB, probe 2026-12-22 REV-IDREF6).
                String flowParent = flow.getParentNode()
                        instanceof org.w3c.dom.Element parentElement
                        ? localName(parentElement) : "";
                if (isBpmnElement(flow)
                        && !XML_CONTAINER_TYPES.contains(flowParent)
                        && !"choreography".equals(flowParent)
                        && !"subChoreography".equals(flowParent)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_XML_STRUCTURE_INVALID,
                            "XML sequence flow '" + flowId
                                    + "' is declared inside '"
                                    + flowParent + "', not in a "
                                    + "process or sub-process; "
                                    + "deploy is blocked until it "
                                    + "is moved into the container "
                                    + "that holds its source and "
                                    + "target"));
                }
                org.w3c.dom.Element sourceContainer = source == null
                        ? null : containerByElementId.get(source);
                org.w3c.dom.Element targetContainer = target == null
                        ? null : containerByElementId.get(target);
                // A flow connecting a choreography element (in
                // its own root) to the process is the compiled
                // connection, not a cross-container flow.
                String sourceType = flowTypesById.get(source);
                String targetType = flowTypesById.get(target);
                boolean choreographyEnd =
                        "choreographytask".equals(sourceType)
                                || "subchoreography".equals(sourceType)
                                || "callchoreography".equals(sourceType)
                                || "choreographytask".equals(targetType)
                                || "subchoreography".equals(targetType)
                                || "callchoreography".equals(
                                        targetType);
                boolean crossContainer = source != null
                        && target != null
                        && flowNodeIds.contains(source)
                        && flowNodeIds.contains(target)
                        && !choreographyEnd
                        && sourceContainer != targetContainer;
                if (source == null || !flowNodeIds.contains(source)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_EDGE_SOURCE_UNKNOWN,
                            "XML sequence flow '" + flowId
                                    + "' source '" + source
                                    + "' is not an element in the XML; "
                                    + "deploy is blocked until it "
                                    + "points at a real node"));
                } else if (compensationHandlerIds.contains(source)) {
                    // Probe Q2/Q3 2026-12-21: a compensation
                    // handler connects by association only; any
                    // sequence flow out of it fails deploy.
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_EDGE_SOURCE_UNKNOWN,
                            "XML sequence flow '" + flowId
                                    + "' starts at compensation "
                                    + "handler '" + source
                                    + "'; a compensation handler "
                                    + "connects by association, not "
                                    + "by sequence flow, deploy is "
                                    + "blocked until the flow is "
                                    + "removed"));
                } else if (crossContainer
                        && sourceContainer != flowContainer) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_EDGE_SOURCE_UNKNOWN,
                            "XML sequence flow '" + flowId
                                    + "' source '" + source
                                    + "' is in container "
                                    + containerLabel(sourceContainer)
                                    + " but its target is in "
                                    + "container "
                                    + containerLabel(targetContainer)
                                    + "; a sequence flow cannot "
                                    + "cross containers, deploy is "
                                    + "blocked until both ends are "
                                    + "in the same container"));
                }
                if (target == null || !flowNodeIds.contains(target)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_EDGE_TARGET_UNKNOWN,
                            "XML sequence flow '" + flowId
                                    + "' target '" + target
                                    + "' is not an element in the XML; "
                                    + "deploy is blocked until it "
                                    + "points at a real node"));
                } else if (compensationHandlerIds.contains(target)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_EDGE_TARGET_UNKNOWN,
                            "XML sequence flow '" + flowId
                                    + "' points at compensation "
                                    + "handler '" + target
                                    + "'; a compensation handler "
                                    + "connects by association, not "
                                    + "by sequence flow, deploy is "
                                    + "blocked until the flow is "
                                    + "removed"));
                } else if (crossContainer
                        && targetContainer != flowContainer) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_EDGE_TARGET_UNKNOWN,
                            "XML sequence flow '" + flowId
                                    + "' target '" + target
                                    + "' is in container "
                                    + containerLabel(targetContainer)
                                    + " but its source is in "
                                    + "container "
                                    + containerLabel(sourceContainer)
                                    + "; a sequence flow cannot "
                                    + "cross containers, deploy is "
                                    + "blocked until both ends are "
                                    + "in the same container"));
                }
            }
            Map<String, String> firstTypeById = new HashMap<>();
            Set<String> duplicateIds = new HashSet<>();
            for (org.w3c.dom.Element element : XmlDom.allElements(document)) {
                String elementId = element.getAttribute("id");
                // BPMN ids are document-wide unique: a duplicated id
                // makes flows point at an ambiguous element and the
                // engine rejects deploy with a generic message, so
                // validate names the id and both elements first
                // (adversarial-1, §7.1). MRR-358 / IDREF82: the
                // definitions root id is metadata the compiler
                // strips when it duplicates another id
                // (MRR-356 allow), so it never counts here;
                // duplicates among other elements still block.
                // MRR-360 / IDREF84: keep the real id —
                // nulling it NPEd on the default-flow check
                // below when definitions carried a stray
                // default attribute, and the catch swallowed
                // the rest of validateXmlStructure
                // (duplicate-id, isExecutable, ...).
                boolean definitionsRoot =
                        element == document.getDocumentElement()
                        && "definitions".equals(localName(element));
                if (!definitionsRoot && elementId != null
                        && !elementId.isBlank()) {
                    String local = element.getLocalName() == null
                            ? element.getNodeName()
                            : element.getLocalName();
                    String first = firstTypeById.putIfAbsent(
                            elementId, local);
                    if (first != null && duplicateIds.add(elementId)) {
                        problems.add(ValidationProblem.error(
                                ProblemIds.BPMN_NODE_ID_DUPLICATE,
                                "XML element id '" + elementId
                                        + "' is used by both a " + first
                                        + " and a " + local
                                        + "; element ids must be "
                                        + "unique, rename one of them "
                                        + "before deploying"));
                    }
                }
                validateXmlDelegateConfig(element, problems);
                String defaultFlow = blankToNull(
                        element.getAttribute("default"));
                if (defaultFlow != null && !definitionsRoot
                        && !elementId.equals(flowSources.get(defaultFlow))) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                            "XML element '" + elementId
                                    + "' default flow '" + defaultFlow
                                    + "' is not one of its outgoing "
                                    + "sequence flows; deploy is "
                                    + "blocked until the default "
                                    + "points at a real outgoing flow"));
                }
                String attachedTo = blankToNull(
                        element.getAttribute("attachedToRef"));
                // MRR-343 / IDREF66 reopen: attachedToRef is
                // XSD-required plain-only — missing/blank or
                // MODEL-namespace-only (bpmn:attachedToRef is
                // metadata, MRR-340) validated clean then
                // deploy 422 cvc-complex-type.4. Block in
                // validate, same code as the graph check.
                if (attachedTo == null
                        && "boundaryEvent".equals(localName(element))
                        && isBpmnElement(element)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_BOUNDARY_ATTACHED_TO_MISSING,
                            "XML boundary event '" + elementId
                                    + "' has no attachedToRef; "
                                    + "attach it to a task or "
                                    + "subprocess before deploying"));
                }
                if (attachedTo != null
                        && !flowNodeIds.contains(attachedTo)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_BOUNDARY_ATTACHED_TO_UNKNOWN,
                            "XML boundary event '" + elementId
                                    + "' is attached to unknown node '"
                                    + attachedTo + "'"));
                }
                validateXmlTimerDefinition(element, problems);
                validateXmlBoundaryAttributes(element, problems);
                if ("boundaryEvent".equals(localName(element))
                        && isBpmnElement(element)
                        && !ModelTypeTaskCompiler
                                .hasExtensionAncestor(element)) {
                    validateXmlBoundaryContent(element,
                            problems);
                }
                validateXmlExpressionAttributes(element, problems);
                validateXmlScript(element, problems);
            }
            validateXmlIdrefs(document, problems);
            for (org.w3c.dom.Element process
                    : XmlDom.elements(document, "process")) {
                boolean main = key == null
                        || key.equals(process.getAttribute("id"));
                if (main && "false".equalsIgnoreCase(blankToNull(
                        process.getAttribute("isExecutable")))) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_PROCESS_NOT_EXECUTABLE,
                            "Process '" + process.getAttribute("id")
                                    + "' is not executable "
                                    + "(isExecutable=false); it cannot "
                                    + "be deployed or started until "
                                    + "isExecutable is true"));
                }
            }
        } catch (Exception e) {
            // malformed XML is reported separately
        }
    }

    /**
     * Timer configuration (MRR-343 / IDREF66 reopen): an
     * empty {@code timerEventDefinition} validated clean
     * then deploy failed
     * {@code flowable-event-timer-missing-configuration};
     * two branches violate the XSD choice. Exactly one
     * direct model-namespace timeDate/timeDuration/
     * timeCycle branch with text is required, wherever the
     * timer sits (start/intermediate/boundary). A vendor
     * branch is metadata and does not configure the timer.
     */
    private void validateXmlTimerDefinition(
            org.w3c.dom.Element element,
            List<ValidationProblem> problems) {
        if (!"timerEventDefinition".equals(localName(element))
                || !isBpmnElement(element)) {
            return;
        }
        int branches = 0;
        boolean blankBranch = false;
        var children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (!(children.item(i)
                    instanceof org.w3c.dom.Element child)) {
                continue;
            }
            String ns = child.getNamespaceURI();
            if (!java.util.Set.of("timeDate", "timeDuration",
                    "timeCycle").contains(localName(child))
                    || !(ns == null || ns.isBlank()
                            || ModelTypeTaskCompiler
                                    .BPMN_MODEL_NS.equals(ns))) {
                continue;
            }
            branches++;
            // MRR-357 / IDREF81: branch text is direct
            // text; documentation inside the mixed branch
            // strips in the deploy copy and must not make
            // an empty timer look configured.
            if (XmlDom.directText(child).isBlank()) {
                blankBranch = true;
            }
        }
        // MRR-348 / IDREF72: plain attributes on the timer
        // element itself (tEventDefinition/tBaseElement:
        // id only, anyAttribute ##other keeps vendor forms)
        // and stray text (element-only content) validated
        // clean then deploy 422 XSD.
        if (!ModelTypeTaskCompiler
                .hasExtensionAncestor(element)) {
            var timerAttrs = element.getAttributes();
            for (int i = 0; i < timerAttrs.getLength(); i++) {
                var attr = timerAttrs.item(i);
                String attrNs = attr.getNamespaceURI();
                if (attrNs != null && !attrNs.isBlank()) {
                    continue;
                }
                String attrLocal = attr.getLocalName() == null
                        ? attr.getNodeName()
                        : attr.getLocalName();
                if (!"id".equals(attrLocal)
                        && !"xmlns".equals(attrLocal)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds
                                    .BPMN_XML_STRUCTURE_INVALID,
                            "XML timerEventDefinition carries "
                                    + "plain attribute '"
                                    + attrLocal + "', which "
                                    + "the BPMN schema does "
                                    + "not allow there; deploy "
                                    + "is blocked until the "
                                    + "attribute is removed"));
                }
            }
            for (int i = 0; i < children.getLength(); i++) {
                var node = children.item(i);
                if ((node.getNodeType()
                                == org.w3c.dom.Node.TEXT_NODE
                        || node.getNodeType()
                                == org.w3c.dom.Node
                                        .CDATA_SECTION_NODE)
                        && node.getNodeValue() != null
                        && !node.getNodeValue().isBlank()) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_TIMER_INVALID,
                            "XML timerEventDefinition has "
                                    + "stray text content; "
                                    + "deploy is blocked "
                                    + "until the text is "
                                    + "removed or moved into "
                                    + "documentation"));
                    break;
                }
            }
        }
        // MRR-347 / IDREF71: sequence and content beyond
        // the required branch — documentation* then
        // extensionElements? then the branch (tBaseElement
        // + tTimerEventDefinition choice); a messageRef or
        // extensionElements after the branch, any other
        // child, a model child inside the branch
        // (tExpression allows documentation/
        // extensionElements only) or a plain attribute on
        // the branch (only id + ##other) validated clean
        // then deploy 422 XSD. Metadata inside
        // extensionElements is the compiler's to strip.
        if (!ModelTypeTaskCompiler
                .hasExtensionAncestor(element)) {
            int rank = 0;
            int extensions = 0;
            boolean badSequence = false;
            for (int i = 0; i < children.getLength(); i++) {
                if (!(children.item(i)
                        instanceof org.w3c.dom.Element child)) {
                    continue;
                }
                String childNs = child.getNamespaceURI();
                boolean modelChild = childNs == null
                        || childNs.isBlank()
                        || ModelTypeTaskCompiler.BPMN_MODEL_NS
                                .equals(childNs);
                int childRank = !modelChild ? -1
                        : switch (localName(child)) {
                            case "documentation" -> 0;
                            case "extensionElements" -> 1;
                            case "timeDate", "timeDuration",
                                    "timeCycle" -> 2;
                            default -> -1;
                        };
                if (childRank < 0 || childRank < rank) {
                    badSequence = true;
                } else {
                    rank = childRank;
                }
                if (childRank == 1 && ++extensions > 1) {
                    badSequence = true;
                }
                if (childRank == 2) {
                    badSequence |= validateXmlTimerBranch(
                            child, problems);
                }
            }
            if (badSequence) {
                String timerId = element.getAttribute("id");
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_TIMER_INVALID,
                        "XML timerEventDefinition '"
                                + (timerId == null
                                        || timerId.isBlank()
                                                ? "<no id>"
                                                : timerId)
                                + "' has content outside the "
                                + "documentation, "
                                + "extensionElements, then one "
                                + "timeDate/timeDuration/"
                                + "timeCycle sequence; deploy "
                                + "is blocked until the extra "
                                + "content is removed or moved "
                                + "into extensionElements before "
                                + "the timer branch"));
            }
        }
        if (branches != 1 || blankBranch) {
            String id = element.getAttribute("id");
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_TIMER_INVALID,
                    "XML timerEventDefinition '"
                            + (id == null || id.isBlank()
                                    ? "<no id>" : id)
                            + "' must configure exactly one of "
                            + "timeDate, timeDuration or "
                            + "timeCycle with a value; deploy "
                            + "is blocked until the timer is "
                            + "configured"));
        }
    }

    /**
     * One timer branch (MRR-347, relaxed MRR-357 /
     * IDREF81): tExpression content is documentation*
     * then extensionElements? plus text, but the
     * compiler strips both metadata children from the
     * mixed branch whatever their order or count
     * (MRR-355), so extensionElements before
     * documentation or a duplicate extensionElements is
     * allow-normalize here too instead of fail-closed
     * against the table; any other model/vendor child
     * stays blocked. Plain attributes are id only
     * (anyAttribute ##other keeps vendor/flowable forms
     * legal).
     *
     * @return true when the branch content is XSD-invalid
     */
    private boolean validateXmlTimerBranch(
            org.w3c.dom.Element branch,
            List<ValidationProblem> problems) {
        var attrs = branch.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            var attr = attrs.item(i);
            String ns = attr.getNamespaceURI();
            if ((ns == null || ns.isBlank())
                    && !"id".equals(attr.getLocalName() == null
                            ? attr.getNodeName()
                            : attr.getLocalName())) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_XML_STRUCTURE_INVALID,
                        "XML timer branch '"
                                + localName(branch)
                                + "' carries plain attribute '"
                                + attr.getNodeName()
                                + "', which the BPMN schema "
                                + "does not allow there; deploy "
                                + "is blocked until the "
                                + "attribute is removed"));
            }
        }
        boolean bad = false;
        var children = branch.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (!(children.item(i)
                    instanceof org.w3c.dom.Element child)) {
                continue;
            }
            String childNs = child.getNamespaceURI();
            boolean modelChild = childNs == null
                    || childNs.isBlank()
                    || ModelTypeTaskCompiler.BPMN_MODEL_NS
                            .equals(childNs);
            // MRR-357 / IDREF81: documentation /
            // extensionElements in any order or count
            // strip in the deploy copy (MRR-355 mixed
            // branch), so they never block here.
            if (!modelChild
                    || !java.util.Set.of("documentation",
                            "extensionElements")
                            .contains(localName(child))) {
                bad = true;
            }
        }
        return bad;
    }

    /**
     * Boundary attributes (MRR-347 / IDREF71):
     * tBoundaryEvent plain attributes are id, name,
     * parallelMultiple, cancelActivity (boolean) and
     * attachedToRef; {@code cancelActivity="yes"} or a
     * plain unknown attribute validated clean then deploy
     * 422 XSD. Vendor/flowable forms stay legal
     * (anyAttribute ##other), metadata inside
     * extensionElements is stripped by the compiler.
     */
    private void validateXmlBoundaryAttributes(
            org.w3c.dom.Element element,
            List<ValidationProblem> problems) {
        if (!"boundaryEvent".equals(localName(element))
                || !isBpmnElement(element)
                || ModelTypeTaskCompiler
                        .hasExtensionAncestor(element)) {
            return;
        }
        java.util.Set<String> allowed = java.util.Set.of(
                "id", "name", "parallelMultiple",
                "cancelActivity", "attachedToRef");
        String id = blankToNull(element.getAttribute("id"));
        String label = id == null ? "boundaryEvent"
                : "'" + id + "'";
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            var attr = attrs.item(i);
            String ns = attr.getNamespaceURI();
            if (ns != null && !ns.isBlank()) {
                continue;
            }
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            if ("xmlns".equals(local)) {
                continue;
            }
            if (!allowed.contains(local)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_XML_STRUCTURE_INVALID,
                        "XML boundary event " + label
                                + " carries plain attribute '"
                                + local + "', which the BPMN "
                                + "schema does not allow there; "
                                + "deploy is blocked until the "
                                + "attribute is removed"));
            } else if (("cancelActivity".equals(local)
                    || "parallelMultiple".equals(local))
                    && !java.util.Set.of("true", "false",
                            "1", "0").contains(attr
                                    .getNodeValue().trim())) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_XML_STRUCTURE_INVALID,
                        "XML boundary event " + label + " has "
                                + local + "='"
                                + attr.getNodeValue()
                                + "', which is not a boolean; "
                                + "deploy is blocked until it "
                                + "is true, false, 1 or 0"));
            }
        }
    }

    /**
     * Boundary content (MRR-348 / IDREF72): tCatchEvent
     * sequence documentation, extensionElements, auditing,
     * monitoring, categoryValueRef, incoming, outgoing,
     * property, dataOutput, dataOutputAssociation,
     * outputSet, eventDefinition (substitution group),
     * eventDefinitionRef; element-only, so a model child
     * such as userTask, extensionElements after the timer
     * or stray text validated clean then deploy 422 XSD.
     * Called from validateXmlBoundaryAttributes.
     */
    private void validateXmlBoundaryContent(
            org.w3c.dom.Element element,
            List<ValidationProblem> problems) {
        java.util.Map<String, Integer> ranks =
                java.util.Map.ofEntries(
                        java.util.Map.entry("documentation", 0),
                        java.util.Map.entry("extensionElements", 1),
                        java.util.Map.entry("auditing", 2),
                        java.util.Map.entry("monitoring", 3),
                        java.util.Map.entry("categoryValueRef", 4),
                        java.util.Map.entry("incoming", 5),
                        java.util.Map.entry("outgoing", 6),
                        java.util.Map.entry("property", 7),
                        java.util.Map.entry("dataOutput", 8),
                        java.util.Map.entry(
                                "dataOutputAssociation", 9),
                        java.util.Map.entry("outputSet", 10),
                        java.util.Map.entry(
                                "cancelEventDefinition", 11),
                        java.util.Map.entry(
                                "compensateEventDefinition", 11),
                        java.util.Map.entry(
                                "conditionalEventDefinition", 11),
                        java.util.Map.entry(
                                "errorEventDefinition", 11),
                        java.util.Map.entry(
                                "escalationEventDefinition", 11),
                        java.util.Map.entry(
                                "linkEventDefinition", 11),
                        java.util.Map.entry(
                                "messageEventDefinition", 11),
                        java.util.Map.entry(
                                "signalEventDefinition", 11),
                        java.util.Map.entry(
                                "terminateEventDefinition", 11),
                        java.util.Map.entry(
                                "timerEventDefinition", 11),
                        java.util.Map.entry(
                                "eventDefinitionRef", 12));
        java.util.Set<String> singletons = java.util.Set.of(
                "extensionElements", "auditing", "monitoring",
                "outputSet");
        int rank = 0;
        java.util.Set<String> seen = new java.util.HashSet<>();
        boolean bad = false;
        var children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            var node = children.item(i);
            if (node.getNodeType()
                            == org.w3c.dom.Node.TEXT_NODE
                    || node.getNodeType()
                            == org.w3c.dom.Node
                                    .CDATA_SECTION_NODE) {
                if (node.getNodeValue() != null
                        && !node.getNodeValue().isBlank()) {
                    bad = true;
                }
                continue;
            }
            if (!(node instanceof org.w3c.dom.Element child)) {
                continue;
            }
            String childNs = child.getNamespaceURI();
            boolean modelChild = childNs == null
                    || childNs.isBlank()
                    || ModelTypeTaskCompiler.BPMN_MODEL_NS
                            .equals(childNs);
            Integer childRank = modelChild
                    ? ranks.get(localName(child)) : null;
            if (childRank == null || childRank < rank
                    || (singletons.contains(localName(child))
                            && !seen.add(localName(child)))) {
                bad = true;
            } else {
                rank = childRank;
            }
        }
        if (bad) {
            String id = blankToNull(element.getAttribute("id"));
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_XML_STRUCTURE_INVALID,
                    "XML boundary event "
                            + (id == null ? "" : "'" + id + "' ")
                            + "has content outside the "
                            + "documentation, extensionElements, "
                            + "then event definition sequence; "
                            + "deploy is blocked until the "
                            + "extra content is removed or "
                            + "moved into extensionElements "
                            + "before the event definition"));
        }
    }

    /**
     * {@code isForCompensation} placement/value (REV-IDREF6): the
     * engine XSD rejects the unprefixed attribute on a
     * non-activity whatever its value (gateway/event/annotation/
     * lane, true/false/1 alike) and a non-boolean value on an
     * activity, both with a generic deploy message. A prefixed
     * attribute is tolerated and not checked.
     */
    private void validateIsForCompensation(
            org.w3c.dom.Element element,
            List<ValidationProblem> problems) {
        if (!isBpmnElement(element)
                || !element.hasAttribute("isForCompensation")) {
            return;
        }
        String local = localName(element);
        String id = blankToNull(element.getAttribute("id"));
        String label = id == null ? local : "'" + id + "'";
        String value = element.getAttribute("isForCompensation");
        if (!XML_ACTIVITY_TYPES.contains(local)) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_XML_STRUCTURE_INVALID,
                    "XML element " + label + " (" + local
                            + ") carries isForCompensation, which "
                            + "is only allowed on an activity "
                            + "(task, call activity or sub-process); "
                            + "deploy is blocked until the "
                            + "attribute is removed from this "
                            + "element"));
        } else if (!XML_BOOLEAN_VALUES.contains(value.trim())) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_XML_STRUCTURE_INVALID,
                    "XML activity " + label + " (" + local
                            + ") has isForCompensation='" + value
                            + "', which is not a boolean; deploy "
                            + "is blocked until it is true, false, "
                            + "1 or 0"));
        }
    }

    /**
     * Container children out of BPMN content-model order
     * (REV-IDREF6): the association + sequenceFlow deploy failure
     * is an artifact declared before a flow element in the same
     * container, whatever it touches; laneSet/extensionElements/
     * documentation/property after flow elements fail the same
     * way. Correctly ordered artifacts after the flow elements
     * deploy, so only the order is blocked, never the
     * association + sequence flow combination itself. First
     * violation per container is reported.
     */
    private void validateContainerChildOrder(
            org.w3c.dom.Document document,
            List<ValidationProblem> problems) {
        for (org.w3c.dom.Element container
                : XmlDom.allElements(document)) {
            if (!isBpmnElement(container)
                    || !XML_CONTAINER_TYPES.contains(
                            localName(container))) {
                continue;
            }
            int maxRank = -1;
            String maxLocal = null;
            var children = container.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                if (!(children.item(i)
                        instanceof org.w3c.dom.Element child)
                        || !isBpmnElement(child)) {
                    continue;
                }
                String local = localName(child);
                int rank = containerChildRank(
                        localName(container), local);
                if (rank == -2) {
                    String id = blankToNull(
                            child.getAttribute("id"));
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_XML_STRUCTURE_INVALID,
                            "XML element "
                                    + (id == null ? local
                                            : "'" + id + "' ("
                                                    + local + ")")
                                    + " does not belong in container "
                                    + containerLabel(container)
                                    + "; deploy is blocked until it "
                                    + "is moved to the container "
                                    + "that allows it (resource "
                                    + "roles precede the flow "
                                    + "elements in a sub-process "
                                    + "but follow the artifacts in "
                                    + "a process, correlation "
                                    + "subscriptions and supports "
                                    + "belong to a process, and a "
                                    + "completion condition belongs "
                                    + "to an ad-hoc sub-process)"));
                    break;
                }
                if (rank < 0) {
                    continue;
                }
                if (rank < maxRank) {
                    String id = blankToNull(
                            child.getAttribute("id"));
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_XML_STRUCTURE_INVALID,
                            "XML element "
                                    + (id == null ? local
                                            : "'" + id + "' ("
                                                    + local + ")")
                                    + " is declared after '"
                                    + maxLocal + "' in container "
                                    + containerLabel(container)
                                    + ", out of the order deploy "
                                    + "accepts; deploy is blocked "
                                    + "until artifacts "
                                    + "(association, text "
                                    + "annotation, group) come "
                                    + "after the flow elements and "
                                    + "lane set / extension "
                                    + "elements come before them"));
                    break;
                }
                if (rank > maxRank) {
                    maxRank = rank;
                    maxLocal = local;
                }
            }
        }
    }

    /**
     * Nearest flow-elements container containing this element
     * (process, subProcess — including event subProcesses —
     * adHocSubProcess or transaction), or null. A container
     * element itself belongs to its parent container, so a flow
     * to or from a subProcess is scoped to the parent.
     */
    private static org.w3c.dom.Element nearestContainer(
            org.w3c.dom.Element element) {
        org.w3c.dom.Node node = element.getParentNode();
        while (node instanceof org.w3c.dom.Element parent) {
            String local = parent.getLocalName();
            if ("process".equals(local)
                    || "subProcess".equals(local)
                    || "adHocSubProcess".equals(local)
                    || "transaction".equals(local)) {
                return parent;
            }
            node = parent.getParentNode();
        }
        return null;
    }

    /** Human label for a container element, never a raw null. */
    private static String containerLabel(
            org.w3c.dom.Element container) {
        if (container == null) {
            return "outside any process";
        }
        String id = blankToNull(container.getAttribute("id"));
        String local = container.getLocalName() == null
                ? container.getNodeName() : container.getLocalName();
        return id == null ? "'" + local + "'"
                : "'" + id + "' (" + local + ")";
    }

    /**
     * Choreography shapes the deploy compiler needs
     * (REV-IDREF8, probe 2026-12-22): a choreography task without
     * a participant or a message, a sub-choreography without a
     * participant or flow elements, a call choreography without
     * a called choreography in this model, and a choreography
     * element disconnected from a process that has its own flow
     * (own-decision: it would compile into the process but never
     * run, so validate blocks it clearly instead) all deployed
     * with a generic/compiler 422 while validate stayed clean.
     * Artifacts in a choreography are not blocked: the compiler
     * drops them like participants/message flows. A pure
     * choreography (process without its own flow) and a
     * choreography connected by a sequence flow stay valid.
     */
    private void validateXmlChoreography(
            org.w3c.dom.Document document,
            List<ValidationProblem> problems) {
        List<org.w3c.dom.Element> choreographyElements =
                new ArrayList<>();
        for (String local : List.of("choreographyTask",
                "subChoreography", "callChoreography")) {
            for (org.w3c.dom.Element element
                    : XmlDom.elements(document, local)) {
                if (isBpmnElement(element)) {
                    choreographyElements.add(element);
                }
            }
        }
        if (choreographyElements.isEmpty()) {
            return;
        }
        Set<String> calledIds = new HashSet<>();
        for (org.w3c.dom.Element element : choreographyElements) {
            if ("callChoreography".equals(localName(element))) {
                String called = firstNonBlankAttr(element,
                        "calledChoreographyRef", "calledElement");
                if (called != null) {
                    calledIds.add(called);
                }
            }
        }
        boolean processHasFlow = false;
        for (org.w3c.dom.Element process
                : XmlDom.elements(document, "process")) {
            for (org.w3c.dom.Element child
                    : XmlDom.children(process, null)) {
                if (isFlowElement(localName(child))
                        && !isChoreographyElement(child)) {
                    processHasFlow = true;
                }
            }
        }
        for (org.w3c.dom.Element element : choreographyElements) {
            String local = localName(element);
            String id = blankToNull(element.getAttribute("id"));
            String label = id == null ? local : "'" + id + "'";
            if (!hasChoreographyParticipant(element)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CHOREOGRAPHY_NOT_COMPILABLE,
                        "Choreography element " + label + " (" + local
                                + ") has no participant; deploy is "
                                + "blocked until a participant is "
                                + "set"));
            }
            if ("choreographyTask".equals(local)
                    && !hasChoreographyMessage(document, element)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CHOREOGRAPHY_NOT_COMPILABLE,
                        "Choreography task " + label
                                + " has no message; deploy is "
                                + "blocked until a message name or "
                                + "message flow is set"));
            }
            if ("subChoreography".equals(local)
                    && XmlDom.children(element, null).stream()
                            .noneMatch(child -> isFlowElement(
                                    localName(child)))) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CHOREOGRAPHY_NOT_COMPILABLE,
                        "Sub-choreography " + label
                                + " has no flow elements; deploy "
                                + "is blocked until it contains a "
                                + "choreography task"));
            }
            if ("callChoreography".equals(local)) {
                String called = firstNonBlankAttr(element,
                        "calledChoreographyRef", "calledElement");
                org.w3c.dom.Element target = called == null ? null
                        : XmlDom.findById(document, called);
                boolean targetOk = target != null
                        && ("process".equals(localName(target))
                                || ("choreography".equals(
                                        localName(target))
                                        && XmlDom.children(target,
                                                null).stream()
                                                .anyMatch(child ->
                                                        isFlowElement(
                                                                localName(child)))));
                if (!targetOk) {
                    problems.add(ValidationProblem.error(
                            ProblemIds
                                    .BPMN_CHOREOGRAPHY_NOT_COMPILABLE,
                            "Call choreography " + label
                                    + " has no called choreography "
                                    + "with flow elements in this "
                                    + "model; deploy is blocked "
                                    + "until one is set"));
                }
            }
            if (processHasFlow
                    && isTopLevelChoreography(element)
                    && !isInCalledChoreography(element, calledIds)
                    && !isConnectedToProcess(document, element)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CHOREOGRAPHY_NOT_COMPILABLE,
                        "Choreography element " + label + " (" + local
                                + ") is not connected to the "
                                + "process flow; deploy is blocked "
                                + "until a sequence flow connects "
                                + "it to the process or the "
                                + "choreography is modeled on its "
                                + "own"));
            }
        }
    }

    private static boolean isChoreographyElement(
            org.w3c.dom.Element element) {
        return Set.of("choreographyTask", "subChoreography",
                "callChoreography").contains(localName(element));
    }

    private static boolean isTopLevelChoreography(
            org.w3c.dom.Element element) {
        if (!(element.getParentNode()
                instanceof org.w3c.dom.Element parent)) {
            return true;
        }
        return Set.of("choreography", "process", "subProcess",
                "adHocSubProcess", "transaction", "definitions")
                .contains(localName(parent));
    }

    private static boolean isInCalledChoreography(
            org.w3c.dom.Element element, Set<String> calledIds) {
        org.w3c.dom.Node node = element.getParentNode();
        while (node instanceof org.w3c.dom.Element parent) {
            if ("choreography".equals(localName(parent))
                    && calledIds.contains(
                            parent.getAttribute("id"))) {
                return true;
            }
            node = parent.getParentNode();
        }
        return false;
    }

    private boolean isConnectedToProcess(
            org.w3c.dom.Document document,
            org.w3c.dom.Element element) {
        Set<String> subtreeIds = new HashSet<>();
        collectIds(element, subtreeIds);
        Set<String> choreographyIds = new HashSet<>();
        for (String local : List.of("choreographyTask",
                "subChoreography", "callChoreography")) {
            for (org.w3c.dom.Element choreo
                    : XmlDom.elements(document, local)) {
                collectIds(choreo, choreographyIds);
            }
        }
        for (org.w3c.dom.Element flow
                : XmlDom.elements(document, "sequenceFlow")) {
            String source = flow.getAttribute("sourceRef");
            String target = flow.getAttribute("targetRef");
            boolean sourceIn = subtreeIds.contains(source);
            boolean targetIn = subtreeIds.contains(target);
            String other = sourceIn && !targetIn ? target
                    : targetIn && !sourceIn ? source : null;
            org.w3c.dom.Element otherElement = other == null
                    ? null : XmlDom.findById(document, other);
            if (other != null && !other.isBlank()
                    && !choreographyIds.contains(other)
                    && otherElement != null
                    && nearestContainer(otherElement) != null) {
                return true;
            }
        }
        return false;
    }

    private static void collectIds(org.w3c.dom.Element element,
            Set<String> ids) {
        String id = element.getAttribute("id");
        if (id != null && !id.isBlank()) {
            ids.add(id);
        }
        for (org.w3c.dom.Element child
                : XmlDom.children(element, null)) {
            collectIds(child, ids);
        }
    }

    private static String firstNonBlankAttr(
            org.w3c.dom.Element element, String... names) {
        for (String name : names) {
            String value = blankToNull(element.getAttribute(name));
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static boolean hasChoreographyParticipant(
            org.w3c.dom.Element element) {
        if (firstNonBlankAttr(element, "initiatingParticipantRef",
                "participantRef") != null) {
            return true;
        }
        return XmlDom.children(element, "participantRef").stream()
                .anyMatch(ref -> ref.getTextContent() != null
                        && !ref.getTextContent().isBlank());
    }

    private static boolean hasChoreographyMessage(
            org.w3c.dom.Document document,
            org.w3c.dom.Element element) {
        if (blankToNull(element.getAttribute("name")) != null) {
            return true;
        }
        List<String> refs = new ArrayList<>();
        String attr = blankToNull(
                element.getAttribute("messageFlowRef"));
        if (attr != null) {
            refs.addAll(List.of(attr.split("\\s+")));
        }
        for (org.w3c.dom.Element ref
                : XmlDom.children(element, "messageFlowRef")) {
            if (ref.getTextContent() != null
                    && !ref.getTextContent().isBlank()) {
                refs.add(ref.getTextContent().trim());
            }
        }
        for (String ref : refs) {
            org.w3c.dom.Element flow =
                    XmlDom.findById(document, ref);
            if (flow == null) {
                continue;
            }
            if (blankToNull(flow.getAttribute("name")) != null) {
                return true;
            }
            String messageRef =
                    blankToNull(flow.getAttribute("messageRef"));
            org.w3c.dom.Element message = messageRef == null
                    ? null : XmlDom.findById(document, messageRef);
            if (message != null && blankToNull(
                    message.getAttribute("name")) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * Send-task implementation the engine accepts (REV-IDREF9,
     * probe 2026-12-22): a notification/decision/audit reference
     * the deploy compiler rewrites, {@code flowable:type="mail"}
     * with a recipient field (to/cc/bcc) and a content field
     * (text/html), or {@code implementation="##WebService"}.
     * A delegate/class/expression/messageRef alone and every
     * other type (http/shell/camel/...) fail deploy with an
     * invalid-implementation/type message while validate stayed
     * clean, so validate names the missing piece first.
     * businessRuleTask is a separate finding and not touched.
     */
    private void validateXmlSendTasks(
            org.w3c.dom.Document document,
            List<ValidationProblem> problems) {
        for (org.w3c.dom.Element element
                : XmlDom.elements(document, "sendTask")) {
            if (!isBpmnElement(element)) {
                continue;
            }
            String id = blankToNull(element.getAttribute("id"));
            String label = id == null ? "sendTask" : "'" + id + "'";
            Map<String, String> reference =
                    ModelTypeTaskCompiler.srReference(element);
            if (reference.containsKey("notificationKey")
                    || reference.containsKey("decisionServiceKey")
                    || "true".equals(reference.get("auditTask"))) {
                // Kind/conflict/tenant checks live in
                // validateXmlSrReferences (REV-IDREF10).
                continue;
            }
            String type = null;
            var attrs = element.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                var attr = attrs.item(i);
                String local = attr.getLocalName() == null
                        ? attr.getNodeName() : attr.getLocalName();
                if ("type".equals(local)
                        && attr.getNamespaceURI() != null
                        && !attr.getNamespaceURI().isBlank()) {
                    type = blankToNull(attr.getNodeValue());
                }
            }
            if (type != null && !"mail".equals(type)) {
                problems.add(ValidationProblem.error(
                        ProblemIds
                                .BPMN_SEND_TASK_IMPLEMENTATION_INVALID,
                        "Send task " + label + " has type '" + type
                                + "', which a send task cannot "
                                + "execute; deploy is blocked "
                                + "until it sends mail or uses a "
                                + "notification"));
                continue;
            }
            if ("mail".equals(type)) {
                Set<String> fields = new HashSet<>();
                for (org.w3c.dom.Element extensions
                        : XmlDom.children(element,
                                "extensionElements")) {
                    for (org.w3c.dom.Element field
                            : XmlDom.children(extensions, "field")) {
                        fields.add(field.getAttribute("name"));
                    }
                }
                boolean recipient = fields.contains("to")
                        || fields.contains("cc")
                        || fields.contains("bcc");
                boolean content = fields.contains("text")
                        || fields.contains("html");
                if (!recipient || !content) {
                    problems.add(ValidationProblem.error(
                            ProblemIds
                                    .BPMN_SEND_TASK_IMPLEMENTATION_INVALID,
                            "Send task " + label
                                    + " sends mail without "
                                    + (!recipient && !content
                                            ? "a recipient or "
                                                    + "content"
                                            : !recipient
                                                    ? "a recipient"
                                                    : "content")
                                    + "; deploy is blocked "
                                    + "until a recipient "
                                    + "(to/cc/bcc) and content "
                                    + "(text/html) are set"));
                }
                continue;
            }
            if ("##WebService".equals(
                    element.getAttribute("implementation"))) {
                continue;
            }
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_SEND_TASK_IMPLEMENTATION_INVALID,
                    "Send task " + label
                            + " has no valid implementation; a "
                            + "message, delegate or expression "
                            + "alone cannot send, deploy is "
                            + "blocked until it sends mail with "
                            + "a recipient and content or uses a "
                            + "notification"));
        }
    }

    /**
     * sr:reference task kinds the deploy compiler rewrites
     * (REV-IDREF10, probe 2026-12-22): an audit task without an
     * auditType, two kinds on one node (audit + notification/
     * decision, notification + decision, decision service +
     * decision table) and a blank notification/decision key
     * fail deploy in {@link ModelTypeTaskCompiler} or silently
     * run only one kind, and a notification/decision key naming
     * nothing in the tenant fails process start — while validate
     * stayed clean because the send-task guard continued on any
     * sr reference. One task carries one kind; the runtime seeds
     * count as existing (ensureSeed creates them per tenant on
     * first use) so validate does not depend on whether the seed
     * has materialised yet. Cross-tenant keys get the same
     * "does not exist in this tenant" message as missing keys
     * (fail-closed, no existence leak, §7.4).
     */
    private void validateXmlSrReferences(String tenantId,
            org.w3c.dom.Document document,
            List<ValidationProblem> problems) {
        for (org.w3c.dom.Element element
                : XmlDom.allElements(document)) {
            String localName = element.getLocalName();
            if (localName == null || !isBpmnElement(element)
                    || ModelTypeTaskCompiler
                            .hasExtensionAncestor(element)) {
                continue;
            }
            Map<String, String> reference =
                    ModelTypeTaskCompiler.srReference(element);
            if (reference.isEmpty()) {
                continue;
            }
            String id = blankToNull(element.getAttribute("id"));
            String label = id == null ? localName : "'" + id + "'";
            // MRR-289 / IDREF29: merged references, conflicting
            // duplicate attribute blocks instead of first-wins.
            List<String> conflicts = ModelTypeTaskCompiler
                    .srReferenceConflicts(element);
            if (!conflicts.isEmpty()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_TASK_REFERENCE_CONFLICT,
                        "Task " + label + " carries conflicting "
                                + "sr:reference values for '"
                                + String.join("', '", conflicts)
                                + "'; keep one value per attribute "
                                + "before deploying"));
            }
            String notificationKey = blankToNull(
                    reference.get("notificationKey"));
            String decisionServiceKey = blankToNull(
                    reference.get("decisionServiceKey"));
            boolean audit = "true".equals(
                    reference.get("auditTask"));
            if (!ModelTypeTaskCompiler.SUPPORTED_ELEMENTS
                    .contains(localName)) {
                // IDREF22: the compiler does not rewrite this
                // element, so a notification/decision/audit
                // reference here would deploy and silently never
                // run. Other sr attributes stay valid metadata.
                if (notificationKey != null
                        || decisionServiceKey != null || audit) {
                    problems.add(ValidationProblem.error(
                            ProblemIds
                                    .BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT,
                            "Task " + label + " (" + localName
                                    + ") carries a notification/"
                                    + "decision/audit reference that "
                                    + "cannot run on this element; "
                                    + "move the reference to a "
                                    + "service, send, decision or "
                                    + "audit task, or remove it "
                                    + "before deploying"));
                }
                continue;
            }
            if (reference.containsKey("notificationKey")
                    && notificationKey == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_TASK_REFERENCE_KEY_BLANK,
                        "Task " + label + " has a blank "
                                + "notification key; set the "
                                + "notification or remove the "
                                + "reference before deploying"));
            }
            if (reference.containsKey("decisionServiceKey")
                    && decisionServiceKey == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_TASK_REFERENCE_KEY_BLANK,
                        "Task " + label + " has a blank "
                                + "decision service key; set "
                                + "the decision service or "
                                + "remove the reference before "
                                + "deploying"));
            }
            // IDREF18: expression keys (${...} and #{...} alike)
            // are exempt from existence checks because the
            // delegate evaluates them, so parse them here: a
            // malformed expression must fail validate with a
            // clear code, not start with a generic message.
            validateSrExpressionKey(label, "notification",
                    notificationKey, problems);
            validateSrExpressionKey(label, "decision service",
                    decisionServiceKey, problems);
            if (audit && blankToNull(
                    reference.get("auditType")) == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_AUDIT_TYPE_MISSING,
                        "Audit task " + label + " has no "
                                + "audit type; deploy is "
                                + "blocked until it is set"));
            }
            List<String> kinds = new ArrayList<>();
            if (audit) {
                kinds.add("an audit task");
            }
            if (notificationKey != null) {
                kinds.add("a notification task");
            }
            if (decisionServiceKey != null) {
                kinds.add("a decision task");
            }
            if (kinds.size() > 1) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_TASK_REFERENCE_CONFLICT,
                        "Task " + label + " is both "
                                + String.join(" and ", kinds)
                                + "; choose one"));
            }
            if (decisionServiceKey != null && blankToNull(
                    reference.get("decisionKey")) != null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_DECISION_REFERENCE_CONFLICT,
                        "Task " + label + " references both "
                                + "a decision table and a "
                                + "decision service; choose "
                                + "one"));
            }
            if (notificationKey != null
                    && !SrReferenceKeySyntax
                            .isExpression(notificationKey)
                    && tenantId != null
                    && notificationRepository != null
                    && !SrReferenceExistence
                            .notificationResolvable(
                                    notificationRepository,
                                    tenantId, notificationKey)) {
                addReferenceProblemOnce(problems, ProblemIds
                        .BPMN_NOTIFICATION_REFERENCE_NOT_FOUND,
                        id, notificationKey,
                        "Task " + label + " notification '"
                                + notificationKey + "' does "
                                + "not exist in this tenant; "
                                + "deploy is blocked until "
                                + "the notification exists or "
                                + "the reference is removed");
            }
            if (decisionServiceKey != null
                    && !SrReferenceKeySyntax
                            .isExpression(decisionServiceKey)
                    && tenantId != null
                    && decisionServiceRepository != null
                    && !SrReferenceExistence
                            .decisionServiceResolvable(
                                    decisionServiceRepository,
                                    tenantId, decisionServiceKey,
                                    seedDmnPresent(tenantId))) {
                addReferenceProblemOnce(problems, ProblemIds
                        .BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND,
                        id, decisionServiceKey,
                        "Task " + label + " decision service '"
                                + decisionServiceKey + "' "
                                + "does not exist in this "
                                + "tenant; deploy is blocked "
                                + "until the decision service "
                                + "exists or the reference is "
                                + "removed");
            }
        }
    }


    /** sr:reference attributes by XML element id (graph/XML agreement). */
    private Map<String, Map<String, String>> xmlSrById(String xml) {
        Map<String, Map<String, String>> byId = new HashMap<>();
        if (xml == null || xml.isBlank()) {
            return byId;
        }
        try {
            var document = XmlDom.parse(xml);
            for (org.w3c.dom.Element element
                    : XmlDom.allElements(document)) {
                String id = blankToNull(element.getAttribute("id"));
                if (id != null && isBpmnElement(element)
                        && !ModelTypeTaskCompiler
                                .hasExtensionAncestor(element)) {
                    byId.putIfAbsent(id, ModelTypeTaskCompiler
                            .srReference(element));
                }
            }
        } catch (Exception e) {
            return Map.of(); // malformed XML is reported separately
        }
        return byId;
    }

    /**
     * Graph-side sr:reference check (MRR-284 / IDREF27), mirroring
     * CmmnValidator.validateGraphSrReference: notification /
     * decision / audit props on a graph node are judged exactly
     * like the XML sr:reference — unsupported element, malformed
     * expression, ghost key, kind conflict — and must agree with
     * the XML, because deploy runs the XML: a graph-only
     * reference would silently never run (§7.1, graph/XML same
     * data). Identical graph/XML messages dedupe to one line.
     */
    private void validateGraphSrReference(String tenantId, String id,
            String type, JsonNode node, String xml,
            Map<String, Map<String, String>> xmlSrById,
            List<ValidationProblem> problems) {
        String notificationKey = propsText(node, "notificationKey");
        String decisionServiceKey =
                propsText(node, "decisionServiceKey");
        boolean audit = "audittask".equals(type)
                || "true".equals(propsText(node, "auditTask"));
        if (notificationKey == null && decisionServiceKey == null
                && !audit) {
            return;
        }
        String label = "'" + id + "'";
        boolean supported = Set.of("servicetask", "sendtask", "task",
                "dmntask", "businessruletask", "audittask",
                "decisiontask").contains(type);
        if (!supported) {
            problems.add(ValidationProblem.error(
                    ProblemIds
                            .BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT,
                    "Task " + label + " (" + canonicalGraphType(type)
                            + ") carries a notification/"
                            + "decision/audit reference that "
                            + "cannot run on this element; "
                            + "move the reference to a "
                            + "service, send, decision or "
                            + "audit task, or remove it "
                            + "before deploying"));
            return;
        }
        validateSrExpressionKey(label, "notification",
                notificationKey, problems);
        validateSrExpressionKey(label, "decision service",
                decisionServiceKey, problems);
        if (audit && !"audittask".equals(type)
                && propsText(node, "auditType") == null) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_AUDIT_TYPE_MISSING,
                    "Audit task " + label + " has no audit "
                            + "type; deploy is blocked until "
                            + "it is set"));
        }
        List<String> kinds = new ArrayList<>();
        if (audit) {
            kinds.add("an audit task");
        }
        if (notificationKey != null) {
            kinds.add("a notification task");
        }
        if (decisionServiceKey != null) {
            kinds.add("a decision task");
        }
        if (kinds.size() > 1) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_TASK_REFERENCE_CONFLICT,
                    "Task " + label + " is both "
                            + String.join(" and ", kinds)
                            + "; choose one"));
        }
        boolean dmnGraph = "dmntask".equals(type)
                || "businessruletask".equals(type);
        if (!dmnGraph && decisionServiceKey != null
                && propsText(node, "decisionKey") != null) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_DECISION_REFERENCE_CONFLICT,
                    "Task " + label + " references both "
                            + "a decision table and a decision "
                            + "service; choose one"));
        }
        if (notificationKey != null
                && !SrReferenceKeySyntax.isExpression(notificationKey)
                && tenantId != null && notificationRepository != null
                && !SrReferenceExistence.notificationResolvable(
                        notificationRepository, tenantId,
                        notificationKey)) {
            addReferenceProblemOnce(problems, ProblemIds
                    .BPMN_NOTIFICATION_REFERENCE_NOT_FOUND,
                    id, notificationKey,
                    "Task " + label + " notification '"
                            + notificationKey + "' does "
                            + "not exist in this tenant; "
                            + "deploy is blocked until "
                            + "the notification exists or "
                            + "the reference is removed");
        }
        if (!dmnGraph && decisionServiceKey != null
                && !SrReferenceKeySyntax
                        .isExpression(decisionServiceKey)
                && tenantId != null
                && decisionServiceRepository != null
                && !SrReferenceExistence.decisionServiceResolvable(
                        decisionServiceRepository, tenantId,
                        decisionServiceKey, seedDmnPresent(tenantId))) {
            addReferenceProblemOnce(problems, ProblemIds
                    .BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND,
                    id, decisionServiceKey,
                    "Task " + label + " decision service '"
                            + decisionServiceKey + "' "
                            + "does not exist in this "
                            + "tenant; deploy is blocked "
                            + "until the decision service "
                            + "exists or the reference is "
                            + "removed");
        }
        // Graph/XML agreement: deploy compiles the delegate from
        // the XML sr:reference, so a graph reference the XML does
        // not carry (or carries differently) never runs.
        if (xml == null || xml.isBlank()
                || !xmlSrById.containsKey(id)) {
            return;
        }
        Map<String, String> xmlRef = xmlSrById.get(id);
        checkGraphXmlSr(id, "notification", notificationKey,
                xmlRef.get("notificationKey"), problems);
        if (!dmnGraph) {
            // dmntask/businessruletask decision mismatch is named
            // by the decision check in validateExtended already.
            checkGraphXmlSr(id, "decision service",
                    decisionServiceKey,
                    xmlRef.get("decisionServiceKey"), problems);
        }
        if (audit && !"true".equals(xmlRef.get("auditTask"))) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                    "Task '" + id + "' is an audit task in the "
                            + "diagram but the XML does not carry "
                            + "that reference; deploying the XML "
                            + "would not run the audit task"));
        }
    }

    private void checkGraphXmlSr(String id, String kind,
            String graphKey, String xmlKey,
            List<ValidationProblem> problems) {
        if (graphKey != null && !graphKey.equals(
                xmlKey == null ? null : xmlKey.trim())) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                    "Task '" + id + "' references " + kind + " '"
                            + graphKey + "' in the diagram but "
                            + "the XML does not carry that "
                            + "reference; deploying the XML would "
                            + "not run the " + kind));
        }
    }

    /** Graph type (lowercase) named as its XML element, so graph
     *  and XML problems dedupe to one line. */
    private static String canonicalGraphType(String type) {
        return switch (type) {
            case "usertask" -> "userTask";
            case "servicetask" -> "serviceTask";
            case "sendtask" -> "sendTask";
            case "scripttask" -> "scriptTask";
            case "businessruletask" -> "businessRuleTask";
            case "dmntask" -> "dmnTask";
            case "audittask" -> "auditTask";
            case "decisiontask" -> "decisionTask";
            case "callactivity" -> "callActivity";
            case "manualtask" -> "manualTask";
            case "receivetask" -> "receiveTask";
            default -> type;
        };
    }

    /**
     * XML reference targets the graph checks cannot see
     * (model-reference-rules table): a businessRuleTask with no
     * decision reference at all (MRR-287 / REG-RUNTIME3 — the
     * graph dmntask check never fires for XML-only models), a
     * decision table key naming no DMN in the tenant, and
     * correlation references naming nothing (MRR-109/115).
     * Correlation keys in compiler-stripped placements stay
     * unblocked (IDREF11/21: metadata dropped from the deploy
     * copy, choreography included); only the kept
     * collaboration placement and process correlation
     * subscriptions are judged.
     */
    private void validateXmlReferenceTargets(String tenantId,
            org.w3c.dom.Document document,
            List<ValidationProblem> problems) {
        // MRR-327 / IDREF55: an element in the CMMN namespace
        // outside extension/vendor metadata cannot run in a
        // BPMN model — block clearly here instead of validate
        // clean (metadata to isBpmnElement) + compiler 422 at
        // deploy (§7.1). Inside extensionElements it stays
        // metadata (guard).
        for (org.w3c.dom.Element element
                : XmlDom.allElements(document)) {
            if (ModelTypeTaskCompiler.foreignModelElement(
                    element, "BPMN")) {
                String id = blankToNull(
                        element.getAttribute("id"));
                problems.add(ValidationProblem.error(
                        ProblemIds
                                .BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT,
                        "Element '" + id + "' ("
                                + element.getLocalName()
                                + ") is in the CMMN namespace and "
                                + "cannot run in a BPMN model; use "
                                + "the BPMN element for this step, "
                                + "or remove it before deploying"));
            }
        }
        // REG-RUNTIME2 (MRR-294/295/300/301, IDREF35): an XML
        // DMN task is judged here whether or not a graph
        // accompanies it, through the shared extractor — the
        // governing key is decided by the XML element, duplicate
        // decision fields conflict, and an sr decisionKey
        // disagreeing with the governing key is XML that
        // contradicts itself. Messages match the XML-only check
        // so the two dedupe to one line.
        for (String localName : List.of("serviceTask",
                "businessRuleTask")) {
            for (org.w3c.dom.Element element
                    : XmlDom.elements(document, localName)) {
                if (!isBpmnElement(element)
                        || ModelTypeTaskCompiler
                                .hasExtensionAncestor(element)) {
                    continue;
                }
                String id = blankToNull(element.getAttribute("id"));
                String label = id == null ? localName
                        : "'" + id + "'";
                var reference = ModelTypeTaskCompiler
                        .decisionReference(element);
                String tableKey = reference.governingTableKey();
                String srDecisionKey = reference.srDecisionKey();
                if (reference.conflict()) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_TASK_REFERENCE_CONFLICT,
                            "DMN task " + label + " carries "
                                    + "conflicting decision "
                                    + "reference values (fields "
                                    + "and/or plain/flowable "
                                    + "attribute forms disagree); "
                                    + "keep one value per "
                                    + "attribute before "
                                    + "deploying"));
                    continue;
                }
                if (tableKey != null && srDecisionKey != null
                        && !tableKey.equals(srDecisionKey)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                            "DMN task " + label
                                    + " references decision '"
                                    + srDecisionKey
                                    + "' in its sr:reference but "
                                    + "decision '" + tableKey
                                    + "' in the decision table "
                                    + "field the engine reads; "
                                    + "make them agree before "
                                    + "deploying"));
                }
                boolean dmnServiceTask = "serviceTask"
                        .equals(localName)
                        && "dmn".equals(reference.type());
                if ("serviceTask".equals(localName)
                        && (!dmnServiceTask
                                || reference.decisionServiceKey()
                                        != null)) {
                    continue;
                }
                // type="dmn" alone is not an implementation: a
                // DMN service task without its table field is
                // exactly the missing-decision case (MRR-295).
                boolean implemented = reference
                        .decisionServiceKey() != null
                        || tableKey != null
                        || (!dmnServiceTask
                                && hasXmlImplementation(element));
                if (!implemented) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_DMN_DECISION_MISSING,
                            "serviceTask".equals(localName)
                                    ? "DMN task '" + id
                                            + "' has no decision "
                                            + "table or decision "
                                            + "service; deploy is "
                                            + "blocked until one "
                                            + "is set"
                                    : "DMN task " + label
                                            + " has no decisionKey "
                                            + "or "
                                            + "decisionServiceKey; "
                                            + "deploy is blocked "
                                            + "until one is set"));
                } else if (tableKey != null
                        && !SrReferenceKeySyntax
                                .isExpression(tableKey)
                        && tenantId != null
                        && definitionRepository != null
                        && definitionRepository
                                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                                        tenantId, ModelingTypes.DMN,
                                        tableKey).isEmpty()) {
                    problems.add(ValidationProblem.error(
                            ProblemIds
                                    .BPMN_DECISION_REFERENCE_NOT_FOUND,
                            "DMN task '" + id + "' decision '"
                                    + tableKey
                                    + "' does not exist in this "
                                    + "tenant"));
                }
            }
        }
        // MRR-321 / IDREF52: a decisionTask naming a decision
        // table cannot run in a BPMN model (the BPMN engine has
        // no decisionTask) — block clearly instead of validate
        // clean + engine deploy/start failure. Delegate sr
        // kinds on decisionTask keep their rewrite (IDREF26).
        for (org.w3c.dom.Element element
                : XmlDom.elements(document, "decisionTask")) {
            if (!isBpmnElement(element)
                    || ModelTypeTaskCompiler
                            .hasExtensionAncestor(element)) {
                continue;
            }
            var reference = ModelTypeTaskCompiler
                    .decisionReference(element);
            boolean delegateKind = ModelTypeTaskCompiler
                    .delegateKind(element);
            // MRR-332 / IDREF60: a delegate wrong-model shape
            // keeps its rewrite, but a cross-attribute
            // conflict on it is still a conflict — the
            // compiler throws it before the delegate continue,
            // so exempting it here was validate clean, deploy
            // 422 (§7.1). Conflict blocks in every shape.
            if (reference.conflict()) {
                String id = blankToNull(element.getAttribute("id"));
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_TASK_REFERENCE_CONFLICT,
                        "DMN task '" + id + "' carries "
                                + "conflicting decision "
                                + "reference values (fields "
                                + "and/or plain/flowable "
                                + "attribute forms disagree); "
                                + "keep one value per "
                                + "attribute before "
                                + "deploying"));
            } else if (ModelTypeTaskCompiler.wrongModelDecision(
                    "BPMN", reference, delegateKind)) {
                String id = blankToNull(element.getAttribute("id"));
                problems.add(ValidationProblem.error(
                        ProblemIds
                                .BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT,
                        "Task '" + id + "' (decisionTask) carries "
                                + "a decision table reference that "
                                + "cannot run in a BPMN model; use "
                                + "a business rule or DMN task for "
                                + "a decision table, or remove the "
                                + "reference before deploying"));
            }
        }
        // Correlation: property refs of kept correlation keys and
        // subscription key refs must name a real definition.
        Set<String> propertyIds = new HashSet<>();
        for (org.w3c.dom.Element property
                : XmlDom.elements(document, "correlationProperty")) {
            String pid = blankToNull(property.getAttribute("id"));
            if (pid != null) {
                propertyIds.add(pid);
            }
        }
        Set<String> correlationKeyIds = new HashSet<>();
        for (org.w3c.dom.Element key
                : XmlDom.elements(document, "correlationKey")) {
            String kid = blankToNull(key.getAttribute("id"));
            if (kid != null) {
                correlationKeyIds.add(kid);
            }
            org.w3c.dom.Node parent = key.getParentNode();
            String parentName = parent == null ? null
                    : parent.getLocalName();
            if (!"collaboration".equals(parentName)) {
                // Stripped/compiled away at deploy (IDREF11/21:
                // choreography correlation keys never reach the
                // engine); only the kept collaboration placement
                // is judged.
                continue;
            }
            for (org.w3c.dom.Element ref : XmlDom.children(key,
                    "correlationPropertyRef")) {
                String target = ref.getTextContent() == null ? null
                        : blankToNull(ref.getTextContent().trim());
                if (target == null
                        || !propertyIds.contains(stripQName(target))) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_REFERENCE_NOT_FOUND,
                            "Correlation key '" + kid
                                    + "' references correlation "
                                    + "property '" + target
                                    + "' which does not exist; "
                                    + "deploy is blocked until "
                                    + "the reference is fixed"));
                }
            }
        }
        for (org.w3c.dom.Element subscription : XmlDom.elements(
                document, "correlationSubscription")) {
            String sid = blankToNull(
                    subscription.getAttribute("id"));
            String target = blankToNull(
                    subscription.getAttribute("correlationKeyRef"));
            if (target == null || !correlationKeyIds.contains(
                    stripQName(target))) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_REFERENCE_NOT_FOUND,
                        "Correlation subscription '" + sid
                                + "' references correlation key '"
                                + target + "' which does not "
                                + "exist; deploy is blocked until "
                                + "the reference is fixed"));
            }
        }
    }


    /**
     * Unknown-probe reference rows decided by live probe
     * 2026-12-22 (model-reference-rules MRR-094..149): a ghost or
     * blank compensation activityRef and ioSpecification data
     * refs fail engine deploy with a generic message while
     * validate stayed clean, so they block here; blank
     * resource/category/itemSubject/structure/correlation
     * message refs likewise fail deploy (XSD QName) and block;
     * ghost resource/category/itemSubject/correlation-message
     * refs deploy and run (engine-tolerated metadata) so they
     * warn clearly instead of silently pretending to resolve.
     * structureRef is an external QName (xsd:string), never an
     * in-document id, so only blank is judged.
     */
    private void validateXmlProbedReferences(
            org.w3c.dom.Document document,
            List<ValidationProblem> problems) {
        Set<String> elementIds = new HashSet<>();
        Map<String, String> typeById = new HashMap<>();
        for (org.w3c.dom.Element element
                : XmlDom.allElements(document)) {
            String id = blankToNull(element.getAttribute("id"));
            if (id != null) {
                elementIds.add(id);
                typeById.putIfAbsent(id, element.getLocalName());
            }
        }
        for (org.w3c.dom.Element def : XmlDom.elements(document,
                "compensateEventDefinition")) {
            if (!def.hasAttribute("activityRef")) {
                continue;
            }
            String ref = blankToNull(def.getAttribute("activityRef"));
            if (ref == null || !elementIds.contains(stripQName(ref))) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_REFERENCE_NOT_FOUND,
                        "Compensation activity reference '" + ref
                                + "' does not exist; deploy is "
                                + "blocked until it names the "
                                + "compensation handler"));
            }
        }
        for (org.w3c.dom.Element io : XmlDom.elements(document,
                "ioSpecification")) {
            Set<String> inputIds = new HashSet<>();
            Set<String> outputIds = new HashSet<>();
            for (org.w3c.dom.Element child
                    : XmlDom.children(io, null)) {
                String cid = blankToNull(child.getAttribute("id"));
                if ("dataInput".equals(child.getLocalName())
                        && cid != null) {
                    inputIds.add(cid);
                } else if ("dataOutput".equals(
                        child.getLocalName()) && cid != null) {
                    outputIds.add(cid);
                }
            }
            checkIoRefs(io, "dataInputRefs", inputIds, problems);
            checkIoRefs(io, "dataOutputRefs", outputIds, problems);
        }
        checkTextRefs(document, "resourceRef", elementIds,
                "Resource", problems);
        checkTextRefs(document, "categoryValueRef", elementIds,
                "Category value", problems);
        for (org.w3c.dom.Element element
                : XmlDom.allElements(document)) {
            checkAttrRef(element, "itemSubjectRef", elementIds,
                    "Item subject", true, problems);
            checkAttrRef(element, "structureRef", null,
                    "Structure", false, problems);
            if ("correlationPropertyRetrievalExpression".equals(
                    element.getLocalName())) {
                checkAttrRef(element, "messageRef", elementIds,
                        "Correlation message", true, problems);
            }
        }
    }

    private void checkIoRefs(org.w3c.dom.Element io, String tag,
            Set<String> knownIds,
            List<ValidationProblem> problems) {
        for (org.w3c.dom.Element set : XmlDom.children(io, null)) {
            for (org.w3c.dom.Element refs
                    : XmlDom.children(set, tag)) {
                String text = refs.getTextContent() == null ? ""
                        : refs.getTextContent().trim();
                if (text.isBlank()) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_REFERENCE_NOT_FOUND,
                            "Data reference in '" + tag
                                    + "' is blank; deploy is "
                                    + "blocked until it names a "
                                    + "data input or output"));
                    continue;
                }
                for (String ref : text.split("\\s+")) {
                    if (!knownIds.contains(stripQName(ref))) {
                        problems.add(ValidationProblem.error(
                                ProblemIds.BPMN_REFERENCE_NOT_FOUND,
                                "Data reference '" + ref
                                        + "' does not exist in "
                                        + "this ioSpecification; "
                                        + "deploy is blocked until "
                                        + "the reference is fixed"));
                    }
                }
            }
        }
    }

    /** Blank text ref blocks (deploy XSD), ghost warns (tolerated). */
    private void checkTextRefs(org.w3c.dom.Document document,
            String tag, Set<String> elementIds, String label,
            List<ValidationProblem> problems) {
        for (org.w3c.dom.Element ref
                : XmlDom.elements(document, tag)) {
            String text = ref.getTextContent() == null ? null
                    : blankToNull(ref.getTextContent().trim());
            if (text == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_REFERENCE_NOT_FOUND,
                        label + " reference is blank; deploy is "
                                + "blocked until it is set or "
                                + "removed"));
            } else if (!elementIds.contains(stripQName(text))) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_REFERENCE_NOT_FOUND,
                        label + " reference '" + text
                                + "' does not exist; it is "
                                + "ignored at runtime"));
            }
        }
    }

    private void checkAttrRef(org.w3c.dom.Element element,
            String attr, Set<String> elementIds, String label,
            boolean warnGhost,
            List<ValidationProblem> problems) {
        if (!element.hasAttribute(attr)) {
            return;
        }
        String ref = blankToNull(element.getAttribute(attr));
        if (ref == null) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_REFERENCE_NOT_FOUND,
                    label + " reference is blank; deploy is "
                            + "blocked until it is set or removed"));
        } else if (warnGhost && elementIds != null
                && !elementIds.contains(stripQName(ref))) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.BPMN_REFERENCE_NOT_FOUND,
                    label + " reference '" + ref
                            + "' does not exist; it is ignored "
                            + "at runtime"));
        }
    }

    private static String stripQName(String value) {
        int colon = value.indexOf(':');
        return colon < 0 ? value : value.substring(colon + 1);
    }

    /** Delegate/class/expression/type implementation on the XML task. */
    private boolean hasXmlImplementation(
            org.w3c.dom.Element element) {
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            var attr = attrs.item(i);
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            if (Set.of("delegateExpression", "class", "expression",
                    "type").contains(local)
                    && blankToNull(attr.getNodeValue()) != null) {
                return true;
            }
        }
        return false;
    }

    /** Malformed ${...}/#{...} sr key: clear validate error. */
    private void validateSrExpressionKey(String label, String kind,
            String key, List<ValidationProblem> problems) {
        if (key == null) {
            return;
        }
        SrReferenceKeySyntax.problem(key).ifPresent(reason ->
                problems.add(ValidationProblem.error(
                        ProblemIds
                                .BPMN_TASK_REFERENCE_EXPRESSION_INVALID,
                        "Task " + label + " " + kind + " key '"
                                + key + "' is not a valid "
                                + "expression: " + reason
                                + "; fix the expression or set a "
                                + "plain key before deploying")));
    }

    /** Same ghost reference reported by graph + XML checks once. */
    private void addReferenceProblemOnce(
            List<ValidationProblem> problems, String problemId,
            String elementId, String key, String message) {
        boolean already = problems.stream().anyMatch(problem ->
                problemId.equals(problem.id())
                        && problem.message() != null
                        && problem.message().contains(
                                "'" + elementId + "'")
                        && problem.message().contains(
                                "'" + key + "'"));
        if (!already) {
            problems.add(ValidationProblem.error(problemId,
                    message));
        }
    }

    /**
     * Interface completeness the engine XSD enforces at deploy
     * (REV-IDREF13, probe 2026-12-22): an interface without an
     * operation, or an operation without an inMessageRef (blank
     * counts as missing, outMessageRef alone does not satisfy
     * it), fails deploy with a generic message even when nothing
     * references the interface. A dangling inMessageRef or a
     * supports/supportedInterfaceRef naming no interface deploys
     * and starts, so those stay unblocked (§7.1 both ways).
     */
    private void validateXmlInterfaces(
            org.w3c.dom.Document document,
            List<ValidationProblem> problems) {
        for (org.w3c.dom.Element iface
                : XmlDom.elements(document, "interface")) {
            if (!isBpmnElement(iface)) {
                continue;
            }
            String id = blankToNull(iface.getAttribute("id"));
            String label = id == null ? "interface" : "'" + id + "'";
            List<org.w3c.dom.Element> operations =
                    XmlDom.children(iface, "operation");
            if (operations.isEmpty()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_INTERFACE_INCOMPLETE,
                        "Interface " + label + " has no "
                                + "operation; deploy is blocked "
                                + "until an operation with an "
                                + "in-message is added or the "
                                + "interface is removed"));
                continue;
            }
            for (org.w3c.dom.Element operation : operations) {
                boolean hasInMessage = XmlDom.children(operation,
                        "inMessageRef").stream().anyMatch(ref ->
                                blankToNull(ref.getTextContent())
                                        != null);
                if (!hasInMessage) {
                    String operationId = blankToNull(
                            operation.getAttribute("id"));
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_INTERFACE_INCOMPLETE,
                            "Operation "
                                    + (operationId == null
                                            ? "operation"
                                            : "'" + operationId
                                                    + "'")
                                    + " of interface " + label
                                    + " has no in-message "
                                    + "reference; deploy is "
                                    + "blocked until one is set"));
                }
            }
        }
    }

    /**
     * Dangling XML IDREFs beyond sequence flows (GEN-W1B-1, §7.1):
     * a lane flowNodeRef, message/signal event definition,
     * dataObjectReference or association naming an element that is
     * not in the document validates clean today and then fails
     * deploy with a generic engine message (live probe 2026-12-21).
     * Only references proven to fail deploy are blocked; refs the
     * engine tolerates (incoming/outgoing, errorRef, escalationRef,
     * dataStoreRef, messageFlow, and cross-process lane/data/
     * association/boundary refs — probe 2026-12-21 REV-IDREF2)
     * stay unblocked so a deployable model is never rejected. A
     * missing reference attribute is also left alone — only a
     * present-but-dangling ref is an error. Problems added here
     * are deduped so a repeated dangling ref reports once per
     * owning element (REV-IDREF3).
     */
    private void validateXmlIdrefs(org.w3c.dom.Document document,
            List<ValidationProblem> problems) {
        int addedFrom = problems.size();
        Set<String> allIds = new HashSet<>();
        for (org.w3c.dom.Element element : XmlDom.allElements(document)) {
            String id = blankToNull(element.getAttribute("id"));
            if (id != null) {
                allIds.add(id);
            }
        }
        for (org.w3c.dom.Element lane
                : XmlDom.elements(document, "lane")) {
            String laneId = lane.getAttribute("id");
            for (org.w3c.dom.Element ref
                    : XmlDom.children(lane, "flowNodeRef")) {
                String nodeId = blankToNull(ref.getTextContent());
                if (nodeId == null) {
                    // The engine XSD rejects an empty flowNodeRef
                    // (probe 2026-12-21), so it stays blocked —
                    // with a clean message, never a literal null.
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_REFERENCE_NOT_FOUND,
                            "Lane '" + laneId + "' lists an empty "
                                    + "node reference; deploy is "
                                    + "blocked until the empty entry "
                                    + "is removed"));
                } else if (!allIds.contains(nodeId)) {
                    // Own-decision (REV-IDREF1): a lane listing an
                    // existing non-flow element (dataObject-
                    // Reference, dataStoreReference,
                    // textAnnotation — the editor groups data
                    // nodes into lanes by geometry) deploys and
                    // starts on the engine, although strict BPMN
                    // lanes hold only flow nodes. Accept any
                    // existing element; only a dangling ref —
                    // which fails deploy — is an error, so saved
                    // and imported models are never broken.
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_REFERENCE_NOT_FOUND,
                            "Lane '" + laneId + "' lists node '"
                                    + nodeId + "' which is not an "
                                    + "element in the XML; deploy is "
                                    + "blocked until the lane only "
                                    + "lists real nodes"));
                }
            }
        }
        checkIdref(document, "messageEventDefinition", "messageRef",
                elementIds(document, "message"), "message", problems);
        checkIdref(document, "signalEventDefinition", "signalRef",
                elementIds(document, "signal"), "signal", problems);
        checkIdref(document, "dataObjectReference", "dataObjectRef",
                elementIds(document, "dataObject"), "data object",
                problems);
        for (org.w3c.dom.Element association
                : XmlDom.elements(document, "association")) {
            String associationId = association.getAttribute("id");
            for (String attribute : List.of("sourceRef", "targetRef")) {
                String ref = blankToNull(
                        association.getAttribute(attribute));
                if (ref != null && !allIds.contains(ref)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_REFERENCE_NOT_FOUND,
                            "Association '" + associationId + "' "
                                    + attribute + " '" + ref
                                    + "' is not an element in the "
                                    + "XML; deploy is blocked until "
                                    + "it points at a real element"));
                }
            }
        }
        // A dataObject with no name (attribute missing or exactly
        // empty) fails deploy with a generic engine message while
        // validate stayed clean (W2-BPMN-QA1-DATAOBJ-NAME, probe
        // 2026-12-21). A spaces-only name deploys and starts, so
        // it is not blocked — §7.1 in both directions.
        for (org.w3c.dom.Element dataObject
                : XmlDom.elements(document, "dataObject")) {
            if (!dataObject.hasAttribute("name")
                    || dataObject.getAttribute("name").isEmpty()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_DATA_OBJECT_NAME_MISSING,
                        "Data object '"
                                + dataObject.getAttribute("id")
                                + "' has no name; deploy is blocked "
                                + "until it is given a variable "
                                + "name"));
            }
        }
        Set<String> seen = new HashSet<>();
        problems.subList(addedFrom, problems.size())
                .removeIf(problem -> !seen.add(problem.id() + "|"
                        + problem.severity() + "|"
                        + problem.message()));
    }

    /** Ids of every element with one local name in the document. */
    private Set<String> elementIds(org.w3c.dom.Document document,
            String localName) {
        Set<String> ids = new HashSet<>();
        for (org.w3c.dom.Element element
                : XmlDom.elements(document, localName)) {
            String id = blankToNull(element.getAttribute("id"));
            if (id != null) {
                ids.add(id);
            }
        }
        return ids;
    }

    /** One present-but-dangling IDREF attribute is a validate error. */
    private void checkIdref(org.w3c.dom.Document document,
            String localName, String attribute, Set<String> knownIds,
            String kind, List<ValidationProblem> problems) {
        for (org.w3c.dom.Element element
                : XmlDom.elements(document, localName)) {
            String ref = blankToNull(element.getAttribute(attribute));
            // Imported XML may carry a QName ref (tns:msg1) to a
            // defined element; the engine resolves it (probe
            // 2026-12-21), so compare the local part too.
            String localRef = ref == null ? null
                    : ref.substring(ref.lastIndexOf(':') + 1);
            if (ref != null && !knownIds.contains(ref)
                    && !knownIds.contains(localRef)) {
                org.w3c.dom.Node parent = element.getParentNode();
                String ownId = blankToNull(element.getAttribute("id"));
                // Name the owning node, not the event definition
                // inside it (editor ids like <node>_messageDef
                // match no diagram node, so the editor could not
                // label/highlight the problem — REV-IDREF3).
                String parentId = parent instanceof
                        org.w3c.dom.Element owner
                        ? blankToNull(owner.getAttribute("id")) : null;
                String ownerId = localName.endsWith("EventDefinition")
                        && parentId != null ? parentId
                        : ownId != null ? ownId
                        : parentId != null ? parentId : "";
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_REFERENCE_NOT_FOUND,
                        "Element '" + ownerId + "' references " + kind
                                + " '" + ref + "' which is not "
                                + "defined in the XML; deploy is "
                                + "blocked until the " + kind
                                + " exists or the reference is "
                                + "removed"));
            }
        }
    }

    /** ${bean} / #{bean} delegate reference to one platform bean. */
    private static boolean isDelegateRef(String expression, String bean) {
        if (expression == null) {
            return false;
        }
        String trimmed = expression.trim();
        return trimmed.equals("${" + bean + "}")
                || trimmed.equals("#{" + bean + "}");
    }

    /**
     * Platform delegates read their config from extension elements;
     * wiring the delegate without that config deploys and then fails
     * at start/runtime with a raw engine message, so validate blocks
     * it here — every path to the delegate, not only the editor's
     * audit/service task types (adversarial-2, runtime-2, §7.1).
     */
    private void validateXmlDelegateConfig(
            org.w3c.dom.Element element,
            List<ValidationProblem> problems) {
        String delegate = XmlDom.attrByLocalName(element,
                "delegateExpression");
        String elementId = element.getAttribute("id");
        if (isDelegateRef(delegate, "auditTask")
                && blankToNull(ModelTypeTaskCompiler
                        .srReference(element).get("auditType")) == null) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_AUDIT_TYPE_MISSING,
                    "Audit task '" + elementId + "' has no audit "
                            + "type; deploy is blocked until it is set"));
        }
        if (isDelegateRef(delegate, "serviceRegistryTask")) {
            String[] service = xmlServiceRef(element);
            if (service[0] == null || service[1] == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                        "Service task '" + elementId + "' runs a "
                                + "service reference but the XML "
                                + "names no service or operation; "
                                + "deploy is blocked until both "
                                + "are set"));
            }
        }
    }

    /** Inline <script> bodies run in the JVM: same safe subset. */
    private void validateXmlScript(org.w3c.dom.Element element,
            List<ValidationProblem> problems) {
        String local = element.getLocalName() == null
                ? element.getNodeName() : element.getLocalName();
        if (!"script".equals(local)) {
            return;
        }
        String ownerId = element.getParentNode() instanceof org.w3c.dom.Element parent
                ? parent.getAttribute("id") : "";
        ScriptSafetyChecker.problem(element.getTextContent())
                .ifPresent(reason -> problems.add(
                        ValidationProblem.error(
                                ProblemIds.BPMN_SCRIPT_UNSAFE,
                                "Script in '" + ownerId
                                        + "' is blocked: " + reason)));
    }

    /** ${...} attribute values the engine parses at runtime. */
    private void validateXmlExpressionAttributes(
            org.w3c.dom.Element element,
            List<ValidationProblem> problems) {
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            var attr = attrs.item(i);
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            String value = attr.getNodeValue();
            if (!Set.of("delegateExpression", "assignee",
                    "candidateUsers", "candidateGroups", "expression",
                    "dueDate").contains(local)
                    || value == null
                    || !(value.contains("${") || value.contains("#{"))) {
                continue;
            }
            String elementId = element.getAttribute("id");
            ExpressionSyntaxChecker.conditionProblem(value.trim())
                    .ifPresent(reason -> problems.add(
                            ValidationProblem.error(
                                    ProblemIds.BPMN_EXPRESSION_INVALID,
                                    "XML element '" + elementId + "' "
                                            + local + " '" + value
                                            + "' is not a valid "
                                            + "expression: " + reason)));
        }
    }

    private void validateXml(String tenantId, String key, String xml,
            List<ValidationProblem> problems) {
        if (xml == null || xml.isBlank()) {
            return;
        }
        xmlInspector.wellFormednessProblem(xml).ifPresent(message -> problems.add(
                ValidationProblem.error(ProblemIds.XML_NOT_WELL_FORMED,
                        "XML is not well-formed: "
                                + ModelingErrorMessages.clean(message,
                                        "the XML could not be parsed; "
                                                + "check for unclosed or "
                                                + "mismatched tags"))));
        validateXmlStructure(tenantId, key, xml, problems);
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
            // MRR-358 / IDREF82: loopMaximum/testBefore
            // outside their plain integer/boolean lexical
            // space strip to the XSD default in the deploy
            // copy (MRR-355 allow) — the validator must not
            // fail-closed against the table. Only an
            // integer loopMaximum that is not positive
            // still blocks (the compiler cannot run it);
            // graph editor-shape checks stay as they were.
            String maximum = attrs.get("loopMaximum");
            if (maximum != null && isIntLexical(maximum)
                    && Integer.parseInt(maximum.trim()) <= 0) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_LOOP_MAXIMUM_INVALID,
                        "XML standardLoopCharacteristics loopMaximum '"
                                + maximum + "' must be a positive integer"));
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

    /**
     * Service-task ids whose own XML element carries an implementation:
     * an implementation attribute on that element, or a service/reference
     * extension inside that element. An implementation marker elsewhere
     * in the document (another task's delegate) must not lend this task
     * one — a bare service task fails deploy in the engine, so validate
     * must fail it first (§7.1; Enterprise validation [docs]).
     */
    private Set<String> xmlServiceImplementationIds(String xml) {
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
                if (hasImplementationAttribute(element)
                        || hasServiceExtension(element)) {
                    ids.add(id);
                }
            }
        } catch (Exception e) {
            return Set.of(); // malformed XML is reported separately
        }
        return ids;
    }

    private boolean hasImplementationAttribute(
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

    /** sr:service / sr:reference extension inside this element only. */
    private boolean hasServiceExtension(org.w3c.dom.Element element) {
        for (org.w3c.dom.Element extensions
                : XmlDom.children(element, "extensionElements")) {
            var children = extensions.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                if (children.item(i) instanceof org.w3c.dom.Element child
                        && Set.of("service", "reference").contains(
                                child.getLocalName())) {
                    return true;
                }
            }
        }
        return false;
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
        // Cron cycle (Flowable timeCycle accepts cron): 6-7 fields
        // (second minute hour day-of-month month day-of-week [year]),
        // each value inside its field domain — hour 25 is not a time.
        return isValidCron(trimmed);
    }

    private static final int[][] CRON_RANGES = {
            {0, 59}, {0, 59}, {0, 23}, {1, 31}, {1, 12}, {1, 7},
            {1970, 2099}};
    private static final Map<String, Integer> CRON_NAMES = Map.ofEntries(
            Map.entry("JAN", 1), Map.entry("FEB", 2), Map.entry("MAR", 3),
            Map.entry("APR", 4), Map.entry("MAY", 5), Map.entry("JUN", 6),
            Map.entry("JUL", 7), Map.entry("AUG", 8), Map.entry("SEP", 9),
            Map.entry("OCT", 10), Map.entry("NOV", 11),
            Map.entry("DEC", 12), Map.entry("SUN", 1), Map.entry("MON", 2),
            Map.entry("TUE", 3), Map.entry("WED", 4), Map.entry("THU", 5),
            Map.entry("FRI", 6), Map.entry("SAT", 7));

    static boolean isValidCron(String value) {
        String[] fields = value.trim().split("\\s+");
        if (fields.length < 6 || fields.length > 7) {
            return false;
        }
        for (int i = 0; i < fields.length; i++) {
            if (!isValidCronField(fields[i], CRON_RANGES[i][0],
                    CRON_RANGES[i][1])) {
                return false;
            }
        }
        return true;
    }

    private static boolean isValidCronField(String field, int min, int max) {
        if (field.isEmpty()) {
            return false;
        }
        for (String part : field.split(",")) {
            String[] step = part.split("/", -1);
            if (step.length > 2 || step[0].isEmpty()
                    || (step.length == 2 && !isPositiveInt(step[1]))) {
                return false;
            }
            String base = step[0];
            if ("*".equals(base) || "?".equals(base)) {
                continue;
            }
            // Quartz specials: L, LW, 15W, 6L, 6#3.
            String special = base.toUpperCase(Locale.ROOT);
            if (special.matches("L|LW|\\d{1,2}W|\\d{1,2}L|\\d{1,2}#\\d")) {
                String digits = special.replaceAll("[^0-9]", "");
                if (!digits.isEmpty()
                        && !inRange(digits, min, Math.max(max, 31))) {
                    return false;
                }
                continue;
            }
            String[] range = base.split("-", -1);
            if (range.length > 2) {
                return false;
            }
            for (String endpoint : range) {
                Integer parsed = cronValue(endpoint);
                if (parsed == null || parsed < min || parsed > max) {
                    return false;
                }
            }
            if (range.length == 2
                    && cronValue(range[0]) > cronValue(range[1])) {
                return false;
            }
        }
        return true;
    }

    private static Integer cronValue(String token) {
        Integer named = CRON_NAMES.get(token.toUpperCase(Locale.ROOT));
        if (named != null) {
            return named;
        }
        try {
            return Integer.parseInt(token);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isPositiveInt(String token) {
        try {
            return Integer.parseInt(token) > 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean inRange(String digits, int min, int max) {
        try {
            int value = Integer.parseInt(digits);
            return value >= min && value <= max;
        } catch (NumberFormatException e) {
            return false;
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
