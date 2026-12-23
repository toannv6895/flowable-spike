package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.ModelElementCatalog;
import com.example.spike.engineshared.api.EngineErrorMessages;
import com.example.spike.engineshared.api.XmlDom;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.ExpressionSyntaxChecker;

/**
 * XML document rules of {@link BpmnValidator}: the validateXml entry
 * rule plus interface, idref, delegate, script and expression-attribute
 * checks.
 *
 * <p>Step 7f validator registry split: rule methods moved
 * verbatim from BpmnValidator; only the explicit
 * {@link BpmnValidationContext} parameter, ctx field access
 * and cross-family qualification changed. Problem order,
 * message and severity are behaviour and unchanged.
 */
final class BpmnXmlDocumentRules {

    private BpmnXmlDocumentRules() {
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
    static void validateXmlInterfaces(BpmnValidationContext ctx, 
            org.w3c.dom.Document document,
            List<ValidationProblem> problems) {
        for (org.w3c.dom.Element iface
                : XmlDom.elements(document, "interface")) {
            if (!BpmnXmlStructureRules.isBpmnElement(iface)) {
                continue;
            }
            String id = BpmnXmlStructureRules.blankToNull(iface.getAttribute("id"));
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
                                BpmnXmlStructureRules.blankToNull(ref.getTextContent())
                                        != null);
                if (!hasInMessage) {
                    String operationId = BpmnXmlStructureRules.blankToNull(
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
    static void validateXmlIdrefs(BpmnValidationContext ctx, org.w3c.dom.Document document,
            List<ValidationProblem> problems) {
        int addedFrom = problems.size();
        Set<String> allIds = new HashSet<>();
        for (org.w3c.dom.Element element : XmlDom.allElements(document)) {
            String id = BpmnXmlStructureRules.blankToNull(element.getAttribute("id"));
            if (id != null) {
                allIds.add(id);
            }
        }
        for (org.w3c.dom.Element lane
                : XmlDom.elements(document, "lane")) {
            String laneId = lane.getAttribute("id");
            for (org.w3c.dom.Element ref
                    : XmlDom.children(lane, "flowNodeRef")) {
                String nodeId = BpmnXmlStructureRules.blankToNull(ref.getTextContent());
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
        checkIdref(ctx, document, "messageEventDefinition", "messageRef",
                elementIds(ctx, document, "message"), "message", problems);
        checkIdref(ctx, document, "signalEventDefinition", "signalRef",
                elementIds(ctx, document, "signal"), "signal", problems);
        checkIdref(ctx, document, "dataObjectReference", "dataObjectRef",
                elementIds(ctx, document, "dataObject"), "data object",
                problems);
        for (org.w3c.dom.Element association
                : XmlDom.elements(document, "association")) {
            String associationId = association.getAttribute("id");
            for (String attribute : List.of("sourceRef", "targetRef")) {
                String ref = BpmnXmlStructureRules.blankToNull(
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
    static Set<String> elementIds(BpmnValidationContext ctx, org.w3c.dom.Document document,
            String localName) {
        Set<String> ids = new HashSet<>();
        for (org.w3c.dom.Element element
                : XmlDom.elements(document, localName)) {
            String id = BpmnXmlStructureRules.blankToNull(element.getAttribute("id"));
            if (id != null) {
                ids.add(id);
            }
        }
        return ids;
    }

    /** One present-but-dangling IDREF attribute is a validate error. */
    static void checkIdref(BpmnValidationContext ctx, org.w3c.dom.Document document,
            String localName, String attribute, Set<String> knownIds,
            String kind, List<ValidationProblem> problems) {
        for (org.w3c.dom.Element element
                : XmlDom.elements(document, localName)) {
            String ref = BpmnXmlStructureRules.blankToNull(element.getAttribute(attribute));
            // Imported XML may carry a QName ref (tns:msg1) to a
            // defined element; the engine resolves it (probe
            // 2026-12-21), so compare the local part too.
            String localRef = ref == null ? null
                    : ref.substring(ref.lastIndexOf(':') + 1);
            if (ref != null && !knownIds.contains(ref)
                    && !knownIds.contains(localRef)) {
                org.w3c.dom.Node parent = element.getParentNode();
                String ownId = BpmnXmlStructureRules.blankToNull(element.getAttribute("id"));
                // Name the owning node, not the event definition
                // inside it (editor ids like <node>_messageDef
                // match no diagram node, so the editor could not
                // label/highlight the problem — REV-IDREF3).
                String parentId = parent instanceof
                        org.w3c.dom.Element owner
                        ? BpmnXmlStructureRules.blankToNull(owner.getAttribute("id")) : null;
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
    static boolean isDelegateRef(String expression, String bean) {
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
    static void validateXmlDelegateConfig(BpmnValidationContext ctx, 
            org.w3c.dom.Element element,
            List<ValidationProblem> problems) {
        String delegate = XmlDom.attrByLocalName(element,
                "delegateExpression");
        String elementId = element.getAttribute("id");
        if (isDelegateRef(delegate, "auditTask")
                && BpmnXmlStructureRules.blankToNull(ModelElementCatalog.srReference(element).get("auditType")) == null) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_AUDIT_TYPE_MISSING,
                    "Audit task '" + elementId + "' has no audit "
                            + "type; deploy is blocked until it is set"));
        }
        if (isDelegateRef(delegate, "serviceRegistryTask")) {
            String[] service = BpmnContentXmlAgreementRules.xmlServiceRef(ctx, element);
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
    static void validateXmlScript(BpmnValidationContext ctx, org.w3c.dom.Element element,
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
    static void validateXmlExpressionAttributes(BpmnValidationContext ctx, 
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

    static void validateXml(BpmnValidationContext ctx, String tenantId, String key, String xml,
            List<ValidationProblem> problems) {
        if (xml == null || xml.isBlank()) {
            return;
        }
        ctx.xmlInspector.wellFormednessProblem(xml).ifPresent(message -> problems.add(
                ValidationProblem.error(ProblemIds.XML_NOT_WELL_FORMED,
                        "XML is not well-formed: "
                                + EngineErrorMessages.clean(message,
                                        "the XML could not be parsed; "
                                                + "check for unclosed or "
                                                + "mismatched tags"))));
        BpmnXmlStructureRules.validateXmlStructure(ctx, tenantId, key, xml, problems);
        for (var attrs : ctx.xmlInspector.elementAttributes(xml, "adHocSubProcess")) {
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
        for (var attrs : ctx.xmlInspector.elementAttributes(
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
            if (maximum != null && BpmnGraphExtendedRules.isIntLexical(maximum)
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
        ctx.xmlInspector.childTextsByParentId(xml, "conditionExpression")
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
            ctx.xmlInspector.childTextsByParentId(xml, timerElement)
                    .forEach((eventId, value) -> {
                        if (!BpmnTimerRules.isValidTimerValue(value)) {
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
            var processId = ctx.xmlInspector.firstElementId(xml, "process");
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
}
