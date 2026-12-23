package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.ModelElementCatalog;
import com.example.spike.engineshared.api.XmlDom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.JsonNodes;
import com.example.spike.engineshared.api.SlaReferenceSyntax;
import tools.jackson.databind.JsonNode;

/**
 * Content/XML agreement rules of {@link BpmnValidator}: the editor
 * graph and the deployed XML must describe the same process.
 *
 * <p>Step 7f validator registry split: rule methods moved
 * verbatim from BpmnValidator; only the explicit
 * {@link BpmnValidationContext} parameter, ctx field access
 * and cross-family qualification changed. Problem order,
 * message and severity are behaviour and unchanged.
 */
final class BpmnContentXmlAgreementRules {

    private BpmnContentXmlAgreementRules() {
    }

    /** Content node types that never appear as a flow element in XML. */
    static final Set<String> XML_EXEMPT_TYPES = Set.of(
            "pool", "lane", "dataobject", "datastore", "datainput",
            "dataoutput", "textannotation", "group", "conversation",
            "subconversation", "callconversation", "choreographytask",
            "subchoreography", "callchoreography");

    /**
     * Editor node type (normalized) -> XML flow-element local names
     * (lowercase) that legitimately carry it. Specialised editor types
     * collapse onto generic XML elements (a DMN/audit task is a
     * serviceTask, every boundary flavour is a boundaryEvent), so the
     * agreement check compares families, not spellings — but a user
     * task in the diagram whose XML element is a serviceTask is a
     * different element at runtime and must not validate.
     */
    static final Map<String, Set<String>> XML_TYPES_BY_CONTENT_TYPE =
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
    static void validateContentXmlAgreement(BpmnValidationContext ctx, 
            Map<String, JsonNode> nodesById, Map<String, String> typesById,
            JsonNode edges, String xml,
            List<ValidationProblem> problems) {
        if (xml == null || xml.isBlank()
                || ctx.xmlInspector.wellFormednessProblem(xml).isPresent()) {
            return; // missing/malformed XML is reported separately
        }
        Map<String, String> xmlTypesById = xmlFlowTypesById(ctx, xml);
        Set<String> xmlNodeIds = xmlTypesById.keySet();
        for (Map.Entry<String, String> entry : typesById.entrySet()) {
            if (XML_EXEMPT_TYPES.contains(entry.getValue())
                    || !BpmnGraphRules.KNOWN_TYPES.contains(entry.getValue())) {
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
                String called = BpmnXmlStructureRules.firstNonBlankAttr(call,
                        "calledChoreographyRef", "calledElement");
                if (called != null) {
                    calledIds.add(called);
                }
            }
            for (org.w3c.dom.Element choreography
                    : XmlDom.elements(document, "choreography")) {
                if (calledIds.contains(
                        choreography.getAttribute("id"))) {
                    BpmnXmlStructureRules.collectIds(choreography, calledChoreographyIds);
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
        Set<String> xmlFlowIds = ctx.xmlInspector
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
        validateContentXmlValues(ctx, nodesById, edges, xml, problems);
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
    static void validateContentXmlValues(BpmnValidationContext ctx, 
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
                    compareFlowField(ctx, edgeId, "source",
                            JsonNodes.text(edge, "source"),
                            BpmnXmlStructureRules.blankToNull(flow.getAttribute("sourceRef")),
                            problems);
                    compareFlowField(ctx, edgeId, "target",
                            JsonNodes.text(edge, "target"),
                            BpmnXmlStructureRules.blankToNull(flow.getAttribute("targetRef")),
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
                compareNodeField(ctx, entry.getKey(), "assignee",
                        BpmnGraphRules.propsText(ctx, entry.getValue(), "assignee"),
                        XmlDom.attrByLocalName(element, "assignee"),
                        false, problems);
                compareNodeField(ctx, entry.getKey(), "form reference",
                        BpmnGraphRules.propsText(ctx, entry.getValue(), "formKey"),
                        xmlFormKey(ctx, element), true, problems);
                String slaKey = BpmnGraphRules.propsText(ctx, entry.getValue(), "slaKey");
                if (slaKey == null) {
                    slaKey = BpmnGraphRules.propsText(ctx, entry.getValue(), "slaRef");
                }
                compareSlaReference(ctx, entry.getKey(), slaKey,
                        xmlSlaReferenceKeys(ctx, element), problems);
                // Service reference must agree exactly, presence
                // included (like the form reference): the delegate
                // reads sr:service from the XML, so a serviceKey that
                // only exists in the diagram deploys fine and then
                // fails at runtime with SERVICE_NOT_CONFIGURED
                // (runtime-2, §7.1).
                String[] xmlService = xmlServiceRef(ctx, element);
                compareNodeField(ctx, entry.getKey(), "service reference",
                        BpmnGraphRules.propsText(ctx, entry.getValue(), "serviceKey"),
                        xmlService[0], true, problems);
                compareNodeField(ctx, entry.getKey(), "service operation",
                        BpmnGraphRules.propsText(ctx, entry.getValue(), "operationKey"),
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
                        || !BpmnXmlStructureRules.isBpmnElement(element)) {
                    continue;
                }
                for (String slaKey : new LinkedHashSet<>(
                        xmlSlaReferenceKeys(ctx, element))) {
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
    static void compareSlaReference(BpmnValidationContext ctx, String nodeId, String contentValue,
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
                                    .map(BpmnContentXmlAgreementRules::displaySlaKey)
                                    .toList())
                            + "' in the XML; deploying the XML would "
                            + "run a different assignment than the "
                            + "diagram shows"));
        }
    }

    /**
     * Every SLA reference key one element carries, in document
     * order, recognised with the runtime's own rule
     * ({@link SlaReferenceSyntax#isSlaReferenceElement}:
     * {@code sla} prefix, or
     * any prefix bound to a namespace ending {@code /sla} or
     * {@code :sla}). Extracting by canonical prefix only made an
     * alias-prefix ghost invisible to validate while the runtime
     * still read it (GF-1 ghost alias, §7.1); returning only the
     * first occurrence hid a duplicate ghost behind a seed. A
     * blank key (missing, empty or whitespace) is kept as
     * {@code ""}: the runtime reads it and looks up a blank SLA
     * key, so skipping it here made validate/deploy pass a
     * dangling reference (GF-1 QA1 blank key) — as an occurrence
     * it now fails existence and presence like any other.
     */
    static List<String> xmlSlaReferenceKeys(BpmnValidationContext ctx, 
            org.w3c.dom.Element element) {
        List<String> keys = new ArrayList<>();
        for (org.w3c.dom.Element extensions
                : XmlDom.children(element, "extensionElements")) {
            var children = extensions.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                if (children.item(i) instanceof org.w3c.dom.Element child
                        && "reference".equals(child.getLocalName())
                        && SlaReferenceSyntax.isSlaReferenceElement(
                                child.getNamespaceURI(),
                                child.getPrefix())) {
                    String key = BpmnXmlStructureRules.blankToNull(
                            child.getAttribute("key"));
                    keys.add(key == null ? "" : key);
                }
            }
        }
        return keys;
    }

    /** Blank SLA keys read as {@code (blank)} in problem text. */
    static String displaySlaKey(String slaKey) {
        return slaKey == null || slaKey.isBlank() ? "(blank)" : slaKey;
    }

    static void compareFlowField(BpmnValidationContext ctx, String edgeId, String field,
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

    static void compareNodeField(BpmnValidationContext ctx, String nodeId, String field,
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
    static String xmlFormKey(BpmnValidationContext ctx, org.w3c.dom.Element element) {
        String formKey = XmlDom.attrByLocalName(element, "formKey");
        if (formKey != null && !formKey.isBlank()) {
            return formKey.trim();
        }
        String reference = xmlReferenceKey(ctx, element, "form");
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
    static String xmlReferenceKey(BpmnValidationContext ctx, org.w3c.dom.Element element,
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
    static String[] xmlServiceRef(BpmnValidationContext ctx, org.w3c.dom.Element element) {
        for (org.w3c.dom.Element extensions
                : XmlDom.children(element, "extensionElements")) {
            var children = extensions.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                if (children.item(i) instanceof org.w3c.dom.Element child
                        && "service".equals(child.getLocalName())
                        && "sr".equals(child.getPrefix())) {
                    return new String[] {
                            BpmnXmlStructureRules.blankToNull(child.getAttribute("key")),
                            BpmnXmlStructureRules.blankToNull(child.getAttribute("operation")) };
                }
            }
        }
        return new String[] { null, null };
    }

    static String normalizeCondition(String condition) {
        return condition == null || condition.isBlank() ? null
                : condition.trim().replaceAll("\\s+", " ");
    }

    /** Flow-element id -> lowercase XML local name, first wins. */
    static Map<String, String> xmlFlowTypesById(BpmnValidationContext ctx, String xml) {
        Map<String, String> types = new HashMap<>();
        try {
            Set<String> flowElements = Set.of(BpmnXmlStructureRules.XML_FLOW_ELEMENTS);
            for (org.w3c.dom.Element element
                    : XmlDom.allElements(XmlDom.parse(xml))) {
                String local = element.getLocalName();
                String id = element.getAttribute("id");
                if (local != null && flowElements.contains(local)
                        && BpmnXmlStructureRules.isBpmnElement(element)
                        && !ModelElementCatalog.hasExtensionAncestor(element)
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
    record XmlDecisionRef(String serviceKey, String tableKey,
                                  String srDecisionKey,
                                  String type, boolean fieldConflict) {
    }

    static Map<String, XmlDecisionRef> xmlDecisionRefs(BpmnValidationContext ctx, String xml) {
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
                    if (!BpmnXmlStructureRules.isBpmnElement(element)
                            || ModelElementCatalog.hasExtensionAncestor(
                                            element)) {
                        continue;
                    }
                    String id = element.getAttribute("id");
                    if (id == null || id.isBlank()) {
                        continue;
                    }
                    var reference = ModelElementCatalog.decisionReference(element);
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
}
