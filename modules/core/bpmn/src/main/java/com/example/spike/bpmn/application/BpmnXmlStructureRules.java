package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.ModelElementCatalog;
import com.example.spike.engineshared.api.XmlDom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;

/**
 * XML structure rules of {@link BpmnValidator}: element/container
 * shape, child order and choreography structure, plus the shared XML
 * name helpers other families call.
 *
 * <p>Step 7f validator registry split: rule methods moved
 * verbatim from BpmnValidator; only the explicit
 * {@link BpmnValidationContext} parameter, ctx field access
 * and cross-family qualification changed. Problem order,
 * message and severity are behaviour and unchanged.
 */
final class BpmnXmlStructureRules {

    private BpmnXmlStructureRules() {
    }

    /** XML flow-element local names that must exist in the graph. */
    static final String[] XML_FLOW_ELEMENTS = {
            "startEvent", "endEvent", "intermediateCatchEvent",
            "intermediateThrowEvent", "boundaryEvent", "userTask",
            "serviceTask", "scriptTask", "sendTask", "receiveTask",
            "manualTask", "businessRuleTask", "callActivity", "subProcess",
            "adHocSubProcess", "transaction", "exclusiveGateway",
            "parallelGateway", "inclusiveGateway", "eventBasedGateway",
            "complexGateway", "task", "decisionTask", "choreographyTask",
            "subChoreography", "callChoreography"};

    /** Flow-elements containers (W2-BPMN-REV-IDREF6). */
    static final Set<String> XML_CONTAINER_TYPES = Set.of(
            "process", "subProcess", "adHocSubProcess", "transaction");

    /**
     * XML activity local names: the only elements that may carry
     * {@code isForCompensation}. The engine XSD rejects the
     * attribute on any other element whatever its value, and a
     * non-boolean value on an activity (probe 2026-12-22).
     */
    static final Set<String> XML_ACTIVITY_TYPES = Set.of(
            "task", "userTask", "serviceTask", "scriptTask",
            "sendTask", "receiveTask", "manualTask",
            "businessRuleTask", "callActivity", "subProcess",
            "adHocSubProcess", "transaction", "choreographyTask",
            "subChoreography", "callChoreography");

    /** Boolean lexical values the engine XSD accepts (trimmed). */
    static final Set<String> XML_BOOLEAN_VALUES = Set.of(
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
    static int containerChildRank(String container,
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

    static boolean isFlowElement(String local) {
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
    static boolean isBpmnElement(
            org.w3c.dom.Element element) {
        String ns = element.getNamespaceURI();
        return (ns == null || ns.isBlank()
                || ModelElementCatalog.BPMN_MODEL_NS.equals(ns))
                && !ModelElementCatalog.hasForeignAncestor(element);
    }

    static String localName(org.w3c.dom.Element element) {
        return element.getLocalName() == null
                ? element.getNodeName() : element.getLocalName();
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /**
     * XML-side structure the engine trusts at deploy/start: sequence
     * flow source/target and default-flow references must name real
     * elements (a ghost ref deploys a flow that can never run, or
     * fails in the engine), the main process must be executable, and
     * expression attributes (delegateExpression, assignee, ...) must
     * parse — the same checks the editor content gets (§7.1).
     */
    static void validateXmlStructure(BpmnValidationContext ctx, String tenantId, String key,
            String xml,
            List<ValidationProblem> problems) {
        try {
            var document = XmlDom.parse(xml);
            Map<String, String> flowTypesById = BpmnContentXmlAgreementRules.xmlFlowTypesById(ctx, xml);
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
                BpmnXmlEventRules.validateIsForCompensation(ctx, element, problems);
            }
            validateContainerChildOrder(ctx, document, problems);
            validateXmlChoreography(ctx, document, problems);
            BpmnSrReferenceRules.validateXmlSendTasks(ctx, document, problems);
            BpmnSrReferenceRules.validateXmlSrReferences(ctx, tenantId, document, problems);
            BpmnXmlReferenceRules.validateXmlReferenceTargets(ctx, tenantId, document,
                    problems);
            BpmnXmlReferenceRules.validateXmlProbedReferences(ctx, document, problems);
            BpmnXmlDocumentRules.validateXmlInterfaces(ctx, document, problems);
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
                if (!hasCondition && !BpmnGraphExtendedRules.isIntLexical(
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
                BpmnXmlDocumentRules.validateXmlDelegateConfig(ctx, element, problems);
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
                BpmnXmlEventRules.validateXmlTimerDefinition(ctx, element, problems);
                BpmnXmlEventRules.validateXmlBoundaryAttributes(ctx, element, problems);
                if ("boundaryEvent".equals(localName(element))
                        && isBpmnElement(element)
                        && !ModelElementCatalog.hasExtensionAncestor(element)) {
                    BpmnXmlEventRules.validateXmlBoundaryContent(ctx, element,
                            problems);
                }
                BpmnXmlDocumentRules.validateXmlExpressionAttributes(ctx, element, problems);
                BpmnXmlDocumentRules.validateXmlScript(ctx, element, problems);
            }
            BpmnXmlDocumentRules.validateXmlIdrefs(ctx, document, problems);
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
    static void validateContainerChildOrder(BpmnValidationContext ctx, 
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
    static org.w3c.dom.Element nearestContainer(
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
    static String containerLabel(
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
    static void validateXmlChoreography(BpmnValidationContext ctx, 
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
                    && !isConnectedToProcess(ctx, document, element)) {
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

    static boolean isChoreographyElement(
            org.w3c.dom.Element element) {
        return Set.of("choreographyTask", "subChoreography",
                "callChoreography").contains(localName(element));
    }

    static boolean isTopLevelChoreography(
            org.w3c.dom.Element element) {
        if (!(element.getParentNode()
                instanceof org.w3c.dom.Element parent)) {
            return true;
        }
        return Set.of("choreography", "process", "subProcess",
                "adHocSubProcess", "transaction", "definitions")
                .contains(localName(parent));
    }

    static boolean isInCalledChoreography(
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

    static boolean isConnectedToProcess(BpmnValidationContext ctx, 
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

    static void collectIds(org.w3c.dom.Element element,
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

    static String firstNonBlankAttr(
            org.w3c.dom.Element element, String... names) {
        for (String name : names) {
            String value = blankToNull(element.getAttribute(name));
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    static boolean hasChoreographyParticipant(
            org.w3c.dom.Element element) {
        if (firstNonBlankAttr(element, "initiatingParticipantRef",
                "participantRef") != null) {
            return true;
        }
        return XmlDom.children(element, "participantRef").stream()
                .anyMatch(ref -> ref.getTextContent() != null
                        && !ref.getTextContent().isBlank());
    }

    static boolean hasChoreographyMessage(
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
}
