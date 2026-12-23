package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.ModelElementCatalog;
import com.example.spike.engineshared.api.XmlDom;
import java.util.List;
import java.util.ArrayList;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Model-extension normalization of the model-type compiler
 * (step 7e): caseRoles/role content, non-declared attribute and
 * stray-text stripping, and the extension-descendant walk, moved
 * verbatim from the pre-7e ModelTypeTaskCompiler.
 */
final class ExtensionNormalization {

    private ExtensionNormalization() {
    }

    /** CMMN MODEL element names with an XSD declaration. */
    static final java.util.Set<String>
            CMMN_DECLARED_ELEMENTS = java.util.Set.of(
                    "applicabilityRule", "artifact",
                    "association", "bindingRefinement",
                    "case", "caseFile", "caseFileItem",
                    "caseFileItemDefinition",
                    "caseFileItemOnPart",
                    "caseFileItemStartTrigger",
                    "caseFileModel", "caseParameter",
                    "casePlanModel", "caseRefExpression",
                    "caseRoles", "caseTask", "children",
                    "condition", "decision",
                    "decisionParameter",
                    "decisionRefExpression", "decisionTask",
                    "defaultControl", "definitions",
                    "discretionaryItem", "documentation",
                    "entryCriterion", "eventListener",
                    "exitCriterion", "expression",
                    "extensionElements", "humanTask",
                    "ifPart", "import", "input",
                    "itemControl", "manualActivationRule",
                    "milestone", "onPart", "output",
                    "parameter", "parameterMapping",
                    "planFragment", "planItem",
                    "planItemControl", "planItemDefinition",
                    "planItemOnPart", "planItemStartTrigger",
                    "planningTable", "process",
                    "processParameter",
                    "processRefExpression", "processTask",
                    "property", "relationship",
                    "repetitionRule", "requiredRule", "role",
                    "sentry", "source", "stage",
                    "standardEvent", "tableItem", "target",
                    "task", "text", "textAnnotation",
                    "timerEventListener", "timerExpression",
                    "timerStart", "transformation",
                    "userEventListener");

    /** BPMN MODEL element names with an XSD declaration. */
    static final java.util.Set<String>
            BPMN_DECLARED_ELEMENTS = java.util.Set.of(
                    "activationCondition", "activity",
                    "adHocSubProcess", "artifact", "assignment",
                    "association", "auditing", "baseElement",
                    "baseElementWithMixedContent",
                    "boundaryEvent", "businessRuleTask",
                    "callActivity", "callChoreography",
                    "callConversation", "callableElement",
                    "cancelEventDefinition", "catchEvent",
                    "category", "categoryValue",
                    "categoryValueRef", "childLaneSet",
                    "choreography", "choreographyActivity",
                    "choreographyRef", "choreographyTask",
                    "collaboration", "compensateEventDefinition",
                    "completionCondition",
                    "complexBehaviorDefinition", "complexGateway",
                    "condition", "conditionalEventDefinition",
                    "conversation", "conversationAssociation",
                    "conversationLink", "conversationNode",
                    "correlationKey", "correlationProperty",
                    "correlationPropertyBinding",
                    "correlationPropertyRef",
                    "correlationPropertyRetrievalExpression",
                    "correlationSubscription", "dataAssociation",
                    "dataInput", "dataInputAssociation",
                    "dataInputRefs", "dataObject",
                    "dataObjectReference", "dataOutput",
                    "dataOutputAssociation", "dataOutputRefs",
                    "dataPath", "dataState", "dataStore",
                    "dataStoreReference", "documentation",
                    "endEvent", "endPoint", "endPointRef",
                    "error", "errorEventDefinition", "errorRef",
                    "escalation", "escalationEventDefinition",
                    "event", "eventBasedGateway",
                    "eventDefinition", "eventDefinitionRef",
                    "exclusiveGateway", "expression", "extension",
                    "extensionElements", "flowElement",
                    "flowNode", "flowNodeRef", "formalExpression",
                    "from", "gateway", "globalBusinessRuleTask",
                    "globalChoreographyTask",
                    "globalConversation", "globalManualTask",
                    "globalScriptTask", "globalTask",
                    "globalUserTask", "group", "humanPerformer",
                    "implicitThrowEvent", "inMessageRef",
                    "inclusiveGateway", "incoming",
                    "innerParticipantRef", "inputDataItem",
                    "inputSet", "inputSetRefs", "interface",
                    "interfaceRef", "intermediateCatchEvent",
                    "intermediateThrowEvent", "ioBinding",
                    "ioSpecification", "itemDefinition", "lane",
                    "laneSet", "linkEventDefinition",
                    "loopCardinality", "loopCharacteristics",
                    "loopCondition", "loopDataInputRef",
                    "loopDataOutputRef", "manualTask", "message",
                    "messageEventDefinition", "messageFlow",
                    "messageFlowAssociation", "messageFlowRef",
                    "messagePath", "monitoring",
                    "multiInstanceLoopCharacteristics",
                    "operation", "operationRef", "optionalInputRefs",
                    "optionalOutputRefs", "outMessageRef",
                    "outerParticipantRef", "outgoing",
                    "outputDataItem", "outputSet", "outputSetRefs",
                    "parallelGateway", "participant",
                    "participantAssociation",
                    "participantMultiplicity", "participantRef",
                    "partitionElement", "partnerEntity",
                    "partnerRole", "performer", "potentialOwner",
                    "process", "property", "receiveTask",
                    "relationship", "rendering", "resource",
                    "resourceAssignmentExpression",
                    "resourceParameter", "resourceParameterBinding",
                    "resourceRef", "resourceRole", "rootElement",
                    "script", "scriptTask", "sendTask",
                    "sequenceFlow", "serviceTask", "signal",
                    "signalEventDefinition", "source", "sourceRef",
                    "standardLoopCharacteristics", "startEvent",
                    "subChoreography", "subConversation",
                    "subProcess", "supportedInterfaceRef",
                    "supports", "target", "targetRef", "task",
                    "terminateEventDefinition", "text",
                    "textAnnotation", "throwEvent", "timeCycle",
                    "timeDate", "timeDuration",
                    "timerEventDefinition", "to", "transaction",
                    "transformation", "userTask",
                    "whileExecutingInputRefs",
                    "whileExecutingOutputRefs");

    /**
     * CaseRoles content (MRR-352 / IDREF76): tCaseRoles la
     * documentation* -> extensionElements? -> role*, tRole
     * la documentation* -> extensionElements?; ca hai chi
     * id (role them name) + anyAttribute ##other. Con sai
     * (caseRole/no-ns/vendor), stray text, plain/MODEL attr
     * la va extension trung strip/reorder trong deploy
     * copy, guard role + vendor attr giu, stored nguyen.
     */
    static boolean normalizeCaseRolesContent(
            Document document) {
        if (!"CMMN".equals(ModelElementCatalog.documentKind(document))) {
            return false;
        }
        boolean changed = false;
        for (Element caseRoles : XmlDom.elements(document,
                "caseRoles")) {
            String ns = caseRoles.getNamespaceURI();
            if (ns != null && !ns.isBlank()
                    && !ModelElementCatalog.CMMN_MODEL_NS.equals(ns)) {
                continue;
            }
            if (ModelElementCatalog.hasExtensionAncestor(caseRoles)
                    || ModelElementCatalog.hasForeignAncestor(caseRoles)) {
                continue;
            }
            changed |= stripNonDeclaredAttrs(caseRoles,
                    java.util.Set.of("id"), ModelElementCatalog.CMMN_MODEL_NS, true);
            changed |= stripStrayText(caseRoles);
            List<Element> documentation = new ArrayList<>();
            List<Element> roles = new ArrayList<>();
            Element extension = null;
            for (Element child : XmlDom.children(caseRoles,
                    null)) {
                String childNs = child.getNamespaceURI();
                boolean cmmnChild = childNs == null
                        || childNs.isBlank()
                        || ModelElementCatalog.CMMN_MODEL_NS.equals(childNs);
                if (cmmnChild && "documentation".equals(
                        child.getLocalName())) {
                    documentation.add(child);
                } else if (cmmnChild
                        && "extensionElements".equals(
                                child.getLocalName())) {
                    if (extension == null) {
                        extension = child;
                    } else {
                        caseRoles.removeChild(child);
                        changed = true;
                    }
                } else if (cmmnChild && "role".equals(
                        child.getLocalName())) {
                    roles.add(child);
                    changed |= normalizeRoleContent(child);
                } else {
                    caseRoles.removeChild(child);
                    changed = true;
                }
            }
            List<Element> ordered = new ArrayList<>(documentation);
            if (extension != null) {
                ordered.add(extension);
            }
            ordered.addAll(roles);
            if (!XmlDom.children(caseRoles, null)
                    .equals(ordered)) {
                for (Element element : ordered) {
                    caseRoles.appendChild(element);
                }
                changed = true;
            }
        }
        return changed;
    }

    static boolean normalizeRoleContent(Element role) {
        boolean changed = stripNonDeclaredAttrs(role,
                java.util.Set.of("id", "name"),
                ModelElementCatalog.CMMN_MODEL_NS, true);
        changed |= stripStrayText(role);
        List<Element> documentation = new ArrayList<>();
        Element extension = null;
        for (Element child : XmlDom.children(role, null)) {
            String childNs = child.getNamespaceURI();
            boolean cmmnChild = childNs == null
                    || childNs.isBlank()
                    || ModelElementCatalog.CMMN_MODEL_NS.equals(childNs);
            if (cmmnChild && "documentation".equals(
                    child.getLocalName())) {
                documentation.add(child);
            } else if (cmmnChild && "extensionElements".equals(
                    child.getLocalName())) {
                if (extension == null) {
                    extension = child;
                } else {
                    role.removeChild(child);
                    changed = true;
                }
            } else {
                role.removeChild(child);
                changed = true;
            }
        }
        List<Element> ordered = new ArrayList<>(documentation);
        if (extension != null) {
            ordered.add(extension);
        }
        if (!XmlDom.children(role, null).equals(ordered)) {
            for (Element element : ordered) {
                role.appendChild(element);
            }
            changed = true;
        }
        return changed;
    }

    /**
     * Strip attribute khong khai bao XSD: plain attr ngoai
     * declared set, attr ns MODEL (attributeFormDefault
     * unqualified) va xsi:type/nil strip; attr ns khac
     * (vendor/flowable) chi giu khi type co anyAttribute
     * ##other ({@code otherNsAllowed}).
     */
    static boolean stripNonDeclaredAttrs(Element element,
            java.util.Set<String> declaredPlain, String modelNs,
            boolean otherNsAllowed) {
        List<Node> drop = new ArrayList<>();
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String attrNs = attr.getNamespaceURI();
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            if (attrNs == null || attrNs.isBlank()) {
                if (!declaredPlain.contains(local)
                        && !"xmlns".equals(local)) {
                    drop.add(attr);
                }
            } else if ("http://www.w3.org/2000/xmlns/"
                            .equals(attrNs)) {
                continue;
            } else if (modelNs.equals(attrNs)
                    || (DiNormalization.XSI_NS.equals(attrNs)
                            && ("type".equals(local)
                                    || "nil".equals(local)))
                    || !otherNsAllowed) {
                drop.add(attr);
            }
        }
        for (Node attr : drop) {
            DiNormalization.removeAttr(element, attr);
        }
        return !drop.isEmpty();
    }

    /** Stray text/CDATA trong element-only content strip. */
    static boolean stripStrayText(Element element) {
        List<Node> drop = new ArrayList<>();
        var nodes = element.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node.getNodeType() == Node.TEXT_NODE
                    || node.getNodeType()
                            == Node.CDATA_SECTION_NODE) {
                drop.add(node);
            }
        }
        for (Node node : drop) {
            element.removeChild(node);
        }
        return !drop.isEmpty();
    }

    /**
     * Model extensionElements (MRR-346/347, IDREF70/71):
     * the wildcard is any ##other lax in both models, so
     * a direct no-namespace or own-MODEL-namespace child
     * is XSD-invalid however harmless (validate clean,
     * deploy 422 WC[##other]) and strips from the deploy
     * copy; every other child goes through the same lax
     * descendant mechanism as a CMMN di:extension —
     * declared DI/abstract/model content normalizes or
     * strips, pure vendor/flowable/sr content stays.
     * Stored XML keeps the metadata.
     */
    static boolean normalizeModelExtensions(
            Document document,
            java.util.Set<String> extensionIds) {
        String documentKind = ModelElementCatalog.documentKind(document);
        if (documentKind == null) {
            return false;
        }
        String ownNs = "CMMN".equals(documentKind)
                ? ModelElementCatalog.CMMN_MODEL_NS : ModelElementCatalog.BPMN_MODEL_NS;
        boolean changed = false;
        for (Element element : XmlDom.allElements(document)) {
            if (!"extensionElements".equals(
                    element.getLocalName())) {
                continue;
            }
            String ns = element.getNamespaceURI();
            if (ns != null && !ns.isBlank()
                    && !ownNs.equals(ns)) {
                continue;
            }
            if (ModelElementCatalog.hasForeignAncestor(element)
                    || ModelElementCatalog.hasExtensionAncestor(element)
                    || DiNormalization.insideDiExtension(element,
                            documentKind)) {
                continue;
            }
            for (Element child : XmlDom.children(element,
                    null)) {
                String childNs = child.getNamespaceURI();
                if (childNs == null || childNs.isBlank()
                        || ownNs.equals(childNs)) {
                    element.removeChild(child);
                    changed = true;
                } else {
                    changed |= normalizeExtensionDescendant(
                            child, documentKind,
                            extensionIds);
                }
            }
        }
        return changed;
    }

    /**
     * One descendant of a CMMN di:extension (MRR-345):
     * declared DI elements normalize by DiNormalization.DI_SPECS and the
     * XSD child map (invalid required attribute/child
     * strips the element, bad optional attribute strips
     * the attribute), a declared CMMN MODEL element is
     * metadata stripped whole, xsi:type/nil strips
     * everywhere; undeclared vendor/model content stays,
     * recursing into it for declared descendants.
     */
    static boolean normalizeExtensionDescendant(
            Element element, String documentKind,
            java.util.Set<String> extensionIds) {
        if (element.getParentNode() == null) {
            return false;
        }
        String ns = element.getNamespaceURI();
        String local = element.getLocalName();
        // MRR-353 / IDREF77: xml:id is xs:ID wherever it
        // sits, lax extension included — a definitions
        // xml:id duplicating a model id (or not an NCName)
        // validated clean then deploy 422. Strip the
        // attribute, guard unique xml:id stays and joins
        // the extension id space.
        boolean xmlIdChanged = false;
        String xmlId = element.getAttributeNS(
                "http://www.w3.org/XML/1998/namespace", "id");
        if (xmlId != null && !xmlId.isEmpty()) {
            String collapsed = xmlId.trim();
            String plainId = element.getAttribute("id");
            if (!DiNormalization.isNcName(collapsed)
                    || collapsed.equals(
                            plainId == null ? null
                                    : plainId.trim())
                    || !extensionIds.add(collapsed)) {
                element.removeAttributeNS(
                        "http://www.w3.org/XML/1998/namespace",
                        "id");
                xmlIdChanged = true;
            }
        }
        // MRR-348/351, IDREF72/75: bpmn:definitions/import
        // la global declaration ngoai BPMN_DECLARED_ELEMENTS,
        // vendor-wrapped trong lax extension van validate
        // toan bo XSD: thieu required strip ca element; du
        // required thi normalize attr/text/child invalid
        // (definitions: declared plain + anyAttribute
        // ##other, con import/extension/rootElement/
        // BPMNDiagram/relationship dung sequence; import:
        // chi 3 attr required, khong con/text/anyAttribute),
        // guard sach giu.
        if ("BPMN".equals(documentKind)
                && ModelElementCatalog.BPMN_MODEL_NS.equals(ns)
                && ("definitions".equals(local)
                        || "import".equals(local))) {
            boolean valid = "definitions".equals(local)
                    ? element.hasAttribute("targetNamespace")
                    : element.hasAttribute("namespace")
                            && element.hasAttribute("location")
                            && element.hasAttribute(
                                    "importType");
            if (!valid) {
                element.getParentNode().removeChild(element);
                return true;
            }
            boolean changed = stripStrayText(element);
            if ("import".equals(local)) {
                changed |= stripNonDeclaredAttrs(element,
                        java.util.Set.of("namespace", "location",
                                "importType"),
                        ModelElementCatalog.BPMN_MODEL_NS, false);
                for (Element child : XmlDom.children(element,
                        null)) {
                    element.removeChild(child);
                    changed = true;
                }
                return changed || xmlIdChanged;
            }
            changed |= stripNonDeclaredAttrs(element,
                    java.util.Set.of("id", "name",
                            "targetNamespace",
                            "expressionLanguage", "typeLanguage",
                            "exporter", "exporterVersion"),
                    ModelElementCatalog.BPMN_MODEL_NS, true);
            if (element.hasAttribute("id")) {
                String id = element.getAttribute("id").trim();
                if (!DiNormalization.isNcName(id)
                        || !extensionIds.add(id)) {
                    element.removeAttribute("id");
                    changed = true;
                }
            }
            List<Element> imports = new ArrayList<>();
            List<Element> diagrams = new ArrayList<>();
            for (Element child : XmlDom.children(element,
                    null)) {
                String childNs = child.getNamespaceURI();
                String childLocal = child.getLocalName();
                if (ModelElementCatalog.BPMN_MODEL_NS.equals(childNs)
                        && "import".equals(childLocal)) {
                    boolean childChanged =
                            normalizeExtensionDescendant(child,
                                    documentKind, extensionIds);
                    if (child.getParentNode() == element) {
                        imports.add(child);
                    }
                    changed |= childChanged;
                } else if (DiNormalization.BPMN_DI_NS.equals(childNs)
                        && "BPMNDiagram".equals(childLocal)) {
                    changed |= normalizeExtensionDescendant(
                            child, documentKind, extensionIds);
                    if (child.getParentNode() == element) {
                        diagrams.add(child);
                    }
                } else {
                    // Con vendor/no-ns/model-la XSD-invalid;
                    // declared extension/rootElement/
                    // relationship metadata strip nhu truoc
                    // (MRR-347 declared trong extension).
                    element.removeChild(child);
                    changed = true;
                }
            }
            List<Element> ordered = new ArrayList<>(imports);
            ordered.addAll(diagrams);
            if (!XmlDom.children(element, null)
                    .equals(ordered)) {
                for (Element child : ordered) {
                    element.appendChild(child);
                }
                changed = true;
            }
            return changed || xmlIdChanged;
        }
        // Own-model declared only: the other model's
        // element in extensionElements is metadata guard
        // (MRR-320/324, IDREF51/55), its XSD is not
        // imported here so lax leaves it alone.
        if (DiNormalization.ABSTRACT_DI_ELEMENTS.contains(ns + "|" + local)
                || ("CMMN".equals(documentKind)
                        && ModelElementCatalog.CMMN_MODEL_NS.equals(ns)
                        && CMMN_DECLARED_ELEMENTS
                                .contains(local))
                || ("BPMN".equals(documentKind)
                        && ModelElementCatalog.BPMN_MODEL_NS.equals(ns)
                        && BPMN_DECLARED_ELEMENTS
                                .contains(local))) {
            element.getParentNode().removeChild(element);
            return true;
        }
        boolean declaredDi = DiNormalization.DI_SPECS.containsKey(
                ns + "|" + local);
        boolean changed = false;
        if (declaredDi) {
            // xsi:type/nil on a declared element is XSD
            // identity (MRR-345); on undeclared vendor
            // content it is lax metadata and stays
            // (MRR-347 guard vendor xsi:nil).
            List<Node> dropAttrs = new ArrayList<>();
            var attrs = element.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                Node attr = attrs.item(i);
                if (DiNormalization.XSI_NS.equals(attr.getNamespaceURI())
                        && ("type".equals(attr.getLocalName())
                                || "nil".equals(
                                        attr.getLocalName()))) {
                    dropAttrs.add(attr);
                }
            }
            for (Node attr : dropAttrs) {
                DiNormalization.removeAttr(element, attr);
                changed = true;
            }
        }
        if (declaredDi && element.hasAttribute("id")) {
            String id = element.getAttribute("id").trim();
            if (DiNormalization.isNcName(id)
                    && !extensionIds.add(id)) {
                // Strip the metadata element whole, not
                // just the id: a CMMNShape without id
                // inside an extension NPEs the CMMN
                // converter (live 71c4), though XSD-valid.
                element.getParentNode().removeChild(element);
                return true;
            }
        }
        for (Element child : XmlDom.children(element, null)) {
            changed |= normalizeExtensionDescendant(child,
                    documentKind, extensionIds);
        }
        if (declaredDi
                && element.getParentNode() != null) {
            boolean bpmnFamily = DiNormalization.BPMN_DI_NS.equals(ns)
                    || DiNormalization.DD_DC_NS.equals(ns)
                    || DiNormalization.DD_DI_NS.equals(ns);
            changed |= DiNormalization.normalizeDiElement(element,
                    bpmnFamily, extensionIds);
        }
        return changed || xmlIdChanged;
    }
}
