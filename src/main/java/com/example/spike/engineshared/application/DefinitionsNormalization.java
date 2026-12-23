package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.ModelElementCatalog;
import com.example.spike.engineshared.api.XmlDom;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Definitions/case content normalization of the model-type
 * compiler (step 7e): doc/ext sequence, definitions sequence and
 * lexical forms, standard event, relationship, wrong-parent,
 * documentation and metadata-id steps, moved verbatim from the
 * pre-7e ModelTypeTaskCompiler.
 */
final class DefinitionsNormalization {

    private DefinitionsNormalization() {
    }

    /**
     * Elements whose type extends tBaseElement (BPMN) /
     * tCmmnElement (CMMN) in the same XSD derivation: the
     * documentation* -> extensionElements? prefix sequence
     * applies to every one of them (MRR-353 / IDREF77),
     * not only case/caseRoles/role.
     */
    static final String BPMN_BASE_ELEMENTS_SPEC =
            ""
                    + "activity adHocSubProcess artifact assignment association auditing baseElement boundaryEven"
                    + "t businessRuleTask callActivity callChoreography callConversation callableElement cancelEv"
                    + "entDefinition catchEvent category categoryValue childLaneSet choreography choreographyActi"
                    + "vity choreographyTask collaboration compensateEventDefinition complexBehaviorDefinition co"
                    + "mplexGateway conditionalEventDefinition conversation conversationAssociation conversationL"
                    + "ink conversationNode correlationKey correlationProperty correlationPropertyBinding correla"
                    + "tionPropertyRetrievalExpression correlationSubscription dataAssociation dataInput dataInpu"
                    + "tAssociation dataObject dataObjectReference dataOutput dataOutputAssociation dataState dat"
                    + "aStore dataStoreReference endEvent endPoint error errorEventDefinition escalation escalati"
                    + "onEventDefinition event eventBasedGateway eventDefinition exclusiveGateway flowElement flo"
                    + "wNode gateway globalBusinessRuleTask globalChoreographyTask globalConversation globalManua"
                    + "lTask globalScriptTask globalTask globalUserTask group humanPerformer implicitThrowEvent i"
                    + "nclusiveGateway inputDataItem inputSet interface intermediateCatchEvent intermediateThrowE"
                    + "vent ioBinding ioSpecification itemDefinition lane laneSet linkEventDefinition loopCharact"
                    + "eristics manualTask message messageEventDefinition messageFlow messageFlowAssociation moni"
                    + "toring multiInstanceLoopCharacteristics operation outputDataItem outputSet parallelGateway"
                    + " participant participantAssociation participantMultiplicity partitionElement partnerEntity"
                    + " partnerRole performer potentialOwner process property receiveTask relationship rendering "
                    + "resource resourceAssignmentExpression resourceParameter resourceParameterBinding resourceR"
                    + "ole rootElement scriptTask sendTask sequenceFlow serviceTask signal signalEventDefinition "
                    + "standardLoopCharacteristics startEvent subChoreography subConversation subProcess task ter"
                    + "minateEventDefinition textAnnotation throwEvent timerEventDefinition transaction userTask";

    static final String CMMN_BASE_ELEMENTS_SPEC =
            ""
                    + "applicabilityRule artifact association case caseFile caseFileItem caseFileItemDefinition c"
                    + "aseFileItemOnPart caseFileItemStartTrigger caseFileModel caseParameter casePlanModel caseR"
                    + "oles caseTask children decision decisionParameter decisionTask defaultControl discretionar"
                    + "yItem entryCriterion eventListener exitCriterion humanTask ifPart input itemControl manual"
                    + "ActivationRule milestone onPart output parameter parameterMapping planFragment planItem pl"
                    + "anItemControl planItemDefinition planItemOnPart planItemStartTrigger planningTable process"
                    + " processParameter processTask property relationship repetitionRule requiredRule role sentr"
                    + "y stage tableItem task textAnnotation timerEventListener timerStart userEventListener";

    static final java.util.Set<String>
            BPMN_BASE_ELEMENTS = java.util.Set.of(
                    BPMN_BASE_ELEMENTS_SPEC.split(" "));

    static final java.util.Set<String>
            CMMN_BASE_ELEMENTS = java.util.Set.of(
                    CMMN_BASE_ELEMENTS_SPEC.split(" "));

    /**
     * Mixed-content expression elements whose type extends
     * tBaseElementWithMixedContent (BPMN) /
     * tCmmnElementWithMixedContent (CMMN) in the same XSD
     * derivation (MRR-355 / IDREF79): the documentation* ->
     * extensionElements? sequence applies to them too, but
     * the converter reads the expression text, so doc/ext
     * metadata strips from the deploy copy (timer-branch
     * precedent) instead of reordering into the text.
     */
    static final java.util.Set<String>
            BPMN_MIXED_ELEMENTS = java.util.Set.of(
                    "activationCondition", "completionCondition",
                    "condition", "conditionExpression", "dataPath",
                    "expression", "formalExpression", "from",
                    "loopCardinality", "loopCondition",
                    "messagePath", "timeCycle", "timeDate",
                    "timeDuration", "to", "transformation",
                    "baseElementWithMixedContent");

    static final java.util.Set<String>
            CMMN_MIXED_ELEMENTS = java.util.Set.of(
                    "bindingRefinement", "caseRefExpression",
                    "condition", "decisionRefExpression",
                    "expression", "processRefExpression",
                    "timerExpression", "transformation");

    /**
     * Case content (MRR-350/351/353, IDREF74/75/77):
     * tCmmnElement documentation* -> extensionElements?
     * then the tCase sequence caseFileModel? ->
     * casePlanModel? -> caseRoles? -> input* -> output*.
     * An extensionElements or documentation after
     * casePlanModel, caseRoles before the plan, a
     * duplicate maxOccurs-1 child, stray text or a plain
     * attribute outside id/name all validated clean then
     * deploy 422 XSD. Metadata reorder/strip is
     * semantics-free: reorder to the XSD sequence in the
     * deploy copy (duplicate max1 keeps the first, strips
     * the rest; unknown model child strips), guard
     * doc+ext+plan+caseRoles and vendor attributes stay,
     * stored XML keeps its order.
     */
    static boolean normalizeCaseContent(Document document) {
        if (!"CMMN".equals(ModelElementCatalog.documentKind(document))) {
            return false;
        }
        boolean changed = false;
        for (Element caseElement : XmlDom.elements(document,
                "case")) {
            String caseNs = caseElement.getNamespaceURI();
            if (caseNs != null && !caseNs.isBlank()
                    && !ModelElementCatalog.CMMN_MODEL_NS.equals(caseNs)) {
                continue;
            }
            if (ModelElementCatalog.hasExtensionAncestor(caseElement)
                    || ModelElementCatalog.hasForeignAncestor(caseElement)) {
                continue;
            }
            changed |= ExtensionNormalization.stripNonDeclaredAttrs(caseElement,
                    java.util.Set.of("id", "name"),
                    ModelElementCatalog.CMMN_MODEL_NS, true);
            changed |= ExtensionNormalization.stripStrayText(caseElement);
            Map<String, List<Element>> groups =
                    new java.util.LinkedHashMap<>();
            for (String group : List.of("documentation",
                    "extensionElements", "caseFileModel",
                    "casePlanModel", "caseRoles", "input",
                    "output")) {
                groups.put(group, new ArrayList<>());
            }
            for (Element child : XmlDom.children(caseElement,
                    null)) {
                String childNs = child.getNamespaceURI();
                boolean cmmnChild = childNs == null
                        || childNs.isBlank()
                        || ModelElementCatalog.CMMN_MODEL_NS.equals(childNs);
                List<Element> group = cmmnChild
                        ? groups.get(child.getLocalName())
                        : null;
                if (group == null) {
                    caseElement.removeChild(child);
                    changed = true;
                } else {
                    group.add(child);
                }
            }
            // maxOccurs 1: extensionElements (merge, field
            // guard) / caseFileModel / casePlanModel /
            // caseRoles keep the first, strip the rest.
            changed |= mergeDuplicateExtensions(caseElement,
                    groups.get("extensionElements"));
            for (String single : List.of("caseFileModel",
                    "casePlanModel", "caseRoles")) {
                List<Element> group = groups.get(single);
                while (group.size() > 1) {
                    caseElement.removeChild(
                            group.remove(group.size() - 1));
                    changed = true;
                }
            }
            List<Element> ordered = new ArrayList<>();
            groups.values().forEach(ordered::addAll);
            if (!XmlDom.children(caseElement, null)
                    .equals(ordered)) {
                for (Element element : ordered) {
                    caseElement.appendChild(element);
                }
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Duplicate extensionElements (maxOccurs 1 in
     * tCmmnElement/tBaseElement): merge the later shells'
     * children into the first instead of stripping them,
     * so a flowable:field in the second shell of a
     * type="java" task (MRR-353 / IDREF77) survives the
     * field-owner guard. The group list is reduced to
     * the first shell.
     */
    static boolean mergeDuplicateExtensions(Element owner,
            List<Element> extensions) {
        if (extensions.size() <= 1) {
            return false;
        }
        Element first = extensions.get(0);
        for (int i = 1; i < extensions.size(); i++) {
            Element duplicate = extensions.get(i);
            while (duplicate.getFirstChild() != null) {
                first.appendChild(duplicate.getFirstChild());
            }
            owner.removeChild(duplicate);
        }
        extensions.subList(1, extensions.size()).clear();
        return true;
    }

    /**
     * Documentation/extensionElements prefix sequence on
     * every tCmmnElement/tBaseElement element (MRR-353 /
     * IDREF77): humanTask ext+doc, a duplicate
     * extensionElements on a task, a BPMN userTask
     * ext+doc all validated clean then deploy 422 XSD
     * sequence; the compiler only normalized case/
     * caseRoles/role. One map (the XSD base-element sets)
     * reorders documentation* before the single
     * extensionElements at the front of every model
     * element outside extension/vendor metadata, merging
     * duplicate extension shells. Guard doc+ext order
     * and vendor content stay, stored XML unchanged.
     */
    static boolean normalizeDocExtSequence(
            Document document) {
        String documentKind = ModelElementCatalog.documentKind(document);
        if (documentKind == null) {
            return false;
        }
        boolean cmmn = "CMMN".equals(documentKind);
        String ownNs = cmmn ? ModelElementCatalog.CMMN_MODEL_NS : ModelElementCatalog.BPMN_MODEL_NS;
        java.util.Set<String> baseElements = cmmn
                ? CMMN_BASE_ELEMENTS : BPMN_BASE_ELEMENTS;
        java.util.Set<String> mixedElements = cmmn
                ? CMMN_MIXED_ELEMENTS : BPMN_MIXED_ELEMENTS;
        boolean changed = false;
        for (Element element : XmlDom.allElements(document)) {
            if (!ModelElementCatalog.isModelElementFor(element, documentKind)
                    || ModelElementCatalog.hasExtensionAncestor(element)) {
                continue;
            }
            if (mixedElements.contains(element.getLocalName())) {
                // MRR-355 / IDREF79: mixed-content expression
                // (conditionExpression, CMMN condition,
                // timerExpression...) carries the same
                // documentation* -> extensionElements?
                // sequence, but reordering metadata into the
                // expression text would change what the
                // converter reads; strip doc/ext like the
                // timer branch, expression text untouched.
                for (Element child : XmlDom.children(element,
                        null)) {
                    String childNs = child.getNamespaceURI();
                    boolean ownChild = childNs == null
                            || childNs.isBlank()
                            || ownNs.equals(childNs);
                    if (ownChild && ("documentation".equals(
                                    child.getLocalName())
                            || "extensionElements".equals(
                                    child.getLocalName()))) {
                        element.removeChild(child);
                        changed = true;
                    }
                }
                continue;
            }
            if (!baseElements.contains(element.getLocalName())) {
                continue;
            }
            List<Element> documentation = new ArrayList<>();
            List<Element> extensions = new ArrayList<>();
            Element firstOther = null;
            for (Element child : XmlDom.children(element,
                    null)) {
                String childNs = child.getNamespaceURI();
                boolean ownChild = childNs == null
                        || childNs.isBlank()
                        || ownNs.equals(childNs);
                if (ownChild && "documentation".equals(
                        child.getLocalName())) {
                    documentation.add(child);
                } else if (ownChild
                        && "extensionElements".equals(
                                child.getLocalName())) {
                    extensions.add(child);
                } else if (firstOther == null) {
                    firstOther = child;
                }
            }
            if (documentation.isEmpty()
                    && extensions.size() <= 1) {
                // Single extensionElements still belongs to
                // the prefix: after a non-doc/ext child it
                // is out of sequence (MRR-350 case shape).
                if (extensions.isEmpty() || firstOther == null
                        || XmlDom.children(element, null)
                                .indexOf(extensions.get(0))
                                < XmlDom.children(element, null)
                                        .indexOf(firstOther)) {
                    continue;
                }
            }
            changed |= mergeDuplicateExtensions(element,
                    extensions);
            List<Element> prefix =
                    new ArrayList<>(documentation);
            prefix.addAll(extensions);
            List<Element> children = XmlDom.children(element,
                    null);
            boolean ordered = children.size() >= prefix.size()
                    && children.subList(0, prefix.size())
                            .equals(prefix);
            if (!ordered) {
                for (Element prefixElement : prefix) {
                    element.removeChild(prefixElement);
                }
                for (Element prefixElement : prefix) {
                    if (firstOther == null) {
                        element.appendChild(prefixElement);
                    } else {
                        element.insertBefore(prefixElement,
                                firstOther);
                    }
                }
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Definitions placement (MRR-355 / IDREF79): BPMN
     * tDefinitions has no documentation/extensionElements
     * child at all and CMMN tDefinitions has no
     * documentation; CMMN allows one extensionElements
     * after case/process/decision in the XSD, but the
     * converter NPEs on it even in that guard position
     * (getCurrentCmmnElement null, live 79f/79g). Strip
     * definitions documentation/extensionElements from
     * the deploy copy in both models, stored XML
     * unchanged. Nested definitions in extension lax is
     * the extension mechanism's, not this root rule.
     */
    static boolean normalizeDefinitionsDocExt(
            Document document) {
        String documentKind = ModelElementCatalog.documentKind(document);
        Element root = document.getDocumentElement();
        if (documentKind == null || root == null
                || !"definitions".equals(root.getLocalName())
                || !ModelElementCatalog.isModelElementFor(root, documentKind)) {
            return false;
        }
        String ownNs = "CMMN".equals(documentKind)
                ? ModelElementCatalog.CMMN_MODEL_NS : ModelElementCatalog.BPMN_MODEL_NS;
        boolean changed = false;
        for (Element child : XmlDom.children(root, null)) {
            String childNs = child.getNamespaceURI();
            boolean ownChild = childNs == null
                    || childNs.isBlank()
                    || ownNs.equals(childNs);
            if (ownChild && ("documentation".equals(
                            child.getLocalName())
                    || "extensionElements".equals(
                            child.getLocalName()))) {
                root.removeChild(child);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Definitions child sequence outside doc/ext/DI
     * (MRR-356 / IDREF80): BPMN tDefinitions is import*
     * -> extension* -> rootElement* -> BPMNDiagram* ->
     * relationship*, CMMN is import* ->
     * caseFileItemDefinition* -> case* -> process* ->
     * decision* -> extensionElements? -> relationship*
     * -> artifact* -> CMMNDI?. An import after the
     * process, a relationship before it, a CMMN decision
     * or artifact before the case validated clean then
     * deploy 422 XSD. Stably reorder the root children
     * to the XSD sequence in the deploy copy (DI rank
     * included so this composes with
     * normalizeDefinitionsDi); guard order stays,
     * stored XML unchanged.
     */
    static boolean normalizeDefinitionsSequence(
            Document document) {
        String documentKind = ModelElementCatalog.documentKind(document);
        Element root = document.getDocumentElement();
        if (documentKind == null || root == null
                || !"definitions".equals(root.getLocalName())
                || !ModelElementCatalog.isModelElementFor(root, documentKind)) {
            return false;
        }
        boolean cmmn = "CMMN".equals(documentKind);
        // MRR-359 / IDREF83: a direct own/no-namespace
        // child outside the tDefinitions sequence at all
        // (BPMN laneSet/ioSpecification, CMMN
        // caseRoles/sentry) fell into the default rank and
        // stayed XSD-invalid. Strip it from the deploy
        // copy; sequence members (incl. rootElement /
        // artifact substitution) and foreign/vendor
        // children stay, guard order unchanged.
        boolean changed = false;
        java.util.Set<String> allowed = cmmn
                ? java.util.Set.of("import",
                        "caseFileItemDefinition", "case",
                        "process", "decision",
                        "extensionElements", "relationship",
                        // MRR-360 / IDREF84: artifact is the
                        // abstract substitution head, not a
                        // concrete child — literal strips.
                        "association",
                        "textAnnotation")
                : java.util.Set.of("import", "extension",
                        "relationship", "category",
                        "collaboration", "choreography",
                        "correlationProperty", "dataStore",
                        "endPoint", "error", "escalation",
                        // MRR-360 / IDREF84: eventDefinition
                        // is abstract; only its concrete
                        // subtypes below are valid children.
                        "cancelEventDefinition",
                        "compensateEventDefinition",
                        "conditionalEventDefinition",
                        "errorEventDefinition",
                        "escalationEventDefinition",
                        "linkEventDefinition",
                        "messageEventDefinition",
                        "signalEventDefinition",
                        "terminateEventDefinition",
                        "timerEventDefinition",
                        "globalBusinessRuleTask",
                        "globalManualTask",
                        "globalScriptTask", "globalTask",
                        "globalUserTask", "interface",
                        "itemDefinition", "message",
                        "partnerEntity", "partnerRole",
                        "process", "resource", "signal");
        String ownNs = cmmn ? ModelElementCatalog.CMMN_MODEL_NS : ModelElementCatalog.BPMN_MODEL_NS;
        for (Element child : XmlDom.children(root, null)) {
            String childNs = child.getNamespaceURI();
            boolean ownChild = childNs == null
                    || childNs.isBlank()
                    || ownNs.equals(childNs);
            if (ownChild && !allowed.contains(
                    child.getLocalName())) {
                root.removeChild(child);
                changed = true;
            }
        }
        List<Element> children = XmlDom.children(root, null);
        List<Element> ordered = new ArrayList<>(children);
        ordered.sort(java.util.Comparator.comparingInt(
                child -> definitionsChildRank(child, cmmn)));
        if (ordered.equals(children)) {
            return changed;
        }
        for (Element child : ordered) {
            root.appendChild(child);
        }
        return true;
    }

    static int definitionsChildRank(Element child,
            boolean cmmn) {
        String ns = child.getNamespaceURI();
        String local = child.getLocalName();
        if (cmmn) {
            if (DiNormalization.CMMNDI_NS.equals(ns)
                    && "CMMNDI".equals(local)) {
                return 8;
            }
            boolean own = ns == null || ns.isBlank()
                    || ModelElementCatalog.CMMN_MODEL_NS.equals(ns);
            if (!own) {
                return 7;
            }
            return switch (local) {
                case "import" -> 0;
                case "caseFileItemDefinition" -> 1;
                case "case" -> 2;
                case "process" -> 3;
                case "decision" -> 4;
                case "extensionElements" -> 5;
                case "relationship" -> 6;
                default -> 7;
            };
        }
        if (DiNormalization.BPMN_DI_NS.equals(ns)
                && "BPMNDiagram".equals(local)) {
            return 3;
        }
        boolean own = ns == null || ns.isBlank()
                || ModelElementCatalog.BPMN_MODEL_NS.equals(ns);
        if (!own) {
            return 2;
        }
        return switch (local) {
            case "import" -> 0;
            case "extension" -> 1;
            case "relationship" -> 4;
            default -> 2;
        };
    }

    /**
     * Definitions root lexical (MRR-356 / IDREF80):
     * definitions id is xsd:ID — {@code id="123defs"}
     * or an id duplicating another element validated
     * clean then deploy 422 XSD (the metadata-id strip
     * covered documentation/caseRoles/role only); CMMN
     * creationDate is xsd:dateTime. Strip the invalid
     * root attribute from the deploy copy, guard
     * NCName id / valid dateTime stays.
     */
    static boolean normalizeDefinitionsLexical(
            Document document) {
        String documentKind = ModelElementCatalog.documentKind(document);
        Element root = document.getDocumentElement();
        if (documentKind == null || root == null
                || !"definitions".equals(root.getLocalName())
                || !ModelElementCatalog.isModelElementFor(root, documentKind)) {
            return false;
        }
        boolean changed = false;
        if (root.hasAttribute("id")) {
            String id = root.getAttribute("id").trim();
            boolean duplicate = false;
            if (DiNormalization.isNcName(id)) {
                for (Element element
                        : XmlDom.allElements(document)) {
                    if (element == root
                            || ModelElementCatalog.hasExtensionAncestor(element)
                            || ModelElementCatalog.hasForeignAncestor(element)) {
                        continue;
                    }
                    if (id.equals(element.getAttribute("id")
                            .trim())) {
                        duplicate = true;
                        break;
                    }
                }
            }
            if (!DiNormalization.isNcName(id) || duplicate) {
                root.removeAttribute("id");
                changed = true;
            }
        }
        if ("CMMN".equals(documentKind)
                && root.hasAttribute("creationDate")
                && !PlainAttributeNormalization.isDateTimeLexical(root
                        .getAttribute("creationDate").trim())) {
            root.removeAttribute("creationDate");
            changed = true;
        }
        return changed;
    }

    /**
     * standardEvent text enum by parent (MRR-356 /
     * IDREF80): the same local name is PlanItemTransition
     * under planItemOnPart/planItemStartTrigger and
     * CaseFileItemTransition under
     * caseFileItemOnPart/caseFileItemStartTrigger, so
     * {@code planItemOnPart>standardEvent=addChild} and
     * {@code caseFileItemOnPart>standardEvent=complete}
     * validated clean then deploy 422. Strip a
     * standardEvent whose collapsed text is outside its
     * parent enum (the element is optional in both
     * types); guard complete/create stays.
     */
    static boolean normalizeStandardEvent(
            Document document) {
        if (!"CMMN".equals(ModelElementCatalog.documentKind(document))) {
            return false;
        }
        java.util.Set<String> planItemTransitions =
                java.util.Set.of("close", "complete",
                        "create", "disable", "enable", "exit",
                        "fault", "manualStart", "occur",
                        "parentResume", "parentSuspend",
                        "reactivate", "reenable", "resume",
                        "start", "suspend", "terminate");
        java.util.Set<String> caseFileItemTransitions =
                java.util.Set.of("addChild", "addReference",
                        "create", "delete", "removeChild",
                        "removeReference", "replace",
                        "update");
        boolean changed = false;
        for (Element element : XmlDom.elements(document,
                "standardEvent")) {
            if (!ModelElementCatalog.isModelElementFor(element, "CMMN")
                    || ModelElementCatalog.hasExtensionAncestor(element)
                    || !(element.getParentNode()
                            instanceof Element parent)) {
                continue;
            }
            java.util.Set<String> allowed =
                    switch (parent.getLocalName()) {
                        case "planItemOnPart",
                                "planItemStartTrigger" ->
                            planItemTransitions;
                        case "caseFileItemOnPart",
                                "caseFileItemStartTrigger" ->
                            caseFileItemTransitions;
                        default -> null;
                    };
            if (allowed == null) {
                // MRR-359 / IDREF83: standardEvent under
                // any other parent (casePlanModel) is
                // XSD-invalid wrong-parent, strip it like
                // the BPMN wrong-parent elements.
                parent.removeChild(element);
                changed = true;
                continue;
            }
            String text = XmlDom.directText(element)
                    .replaceAll("\\s+", " ").trim();
            if (!allowed.contains(text)
                    || !XmlDom.children(element, null)
                            .isEmpty()) {
                parent.removeChild(element);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Relationship source/target QName text (MRR-359 /
     * IDREF83): tRelationship source/target are xsd:QName
     * element text in both models, outside the plain-attr
     * QName map — {@code <source>123bad</source>}
     * validated clean then deploy 422 XSD. Source and
     * target are both minOccurs 1, so a relationship with
     * an invalid (or missing) source/target strips whole
     * from the deploy copy; guard QName text (incl.
     * bound prefix) stays.
     */
    static boolean normalizeRelationshipQNameText(
            Document document) {
        String documentKind = ModelElementCatalog.documentKind(document);
        if (documentKind == null) {
            return false;
        }
        boolean changed = false;
        for (Element relationship : XmlDom.elements(document,
                "relationship")) {
            if (!ModelElementCatalog.isModelElementFor(relationship, documentKind)
                    || ModelElementCatalog.hasExtensionAncestor(relationship)
                    || !(relationship.getParentNode()
                            instanceof Element parent)) {
                continue;
            }
            boolean valid = true;
            boolean hasSource = false;
            boolean hasTarget = false;
            String ownNs = "CMMN".equals(documentKind)
                    ? ModelElementCatalog.CMMN_MODEL_NS : ModelElementCatalog.BPMN_MODEL_NS;
            // MRR-360 / IDREF84: tRelationship sequence is
            // extensionElements? -> source -> target.
            // target before source, an unknown own child
            // (documentation) or a duplicate source/target
            // stayed XSD-invalid; strip unknown/duplicate
            // own children and reorder the rest.
            java.util.List<Element> ordered =
                    new java.util.ArrayList<>();
            for (Element child : XmlDom.children(
                    relationship, null)) {
                String local = child.getLocalName();
                String childNs = child.getNamespaceURI();
                boolean ownChild = childNs == null
                        || childNs.isBlank()
                        || ownNs.equals(childNs);
                if (!ownChild) {
                    ordered.add(child);
                    continue;
                }
                if ("extensionElements".equals(local)) {
                    ordered.add(0, child);
                    continue;
                }
                if (!"source".equals(local)
                        && !"target".equals(local)) {
                    relationship.removeChild(child);
                    changed = true;
                    continue;
                }
                if (("source".equals(local) && hasSource)
                        || ("target".equals(local)
                                && hasTarget)) {
                    relationship.removeChild(child);
                    changed = true;
                    continue;
                }
                if ("source".equals(local)) {
                    hasSource = true;
                } else {
                    hasTarget = true;
                }
                ordered.add(child);
                String text = XmlDom.directText(child)
                        .replaceAll("\\s+", " ").trim();
                if (!XmlDom.children(child, null).isEmpty()
                        || !PlainAttributeNormalization.isQNameLexical(child, text)) {
                    valid = false;
                }
            }
            if (!valid || !hasSource || !hasTarget) {
                parent.removeChild(relationship);
                changed = true;
                continue;
            }
            ordered.sort(java.util.Comparator.comparingInt(
                    child -> switch (child.getLocalName()) {
                        case "extensionElements" -> 0;
                        case "source" -> 1;
                        case "target" -> 2;
                        default -> 1;
                    }));
            if (!ordered.equals(XmlDom.children(
                    relationship, null))) {
                for (Element child : ordered) {
                    relationship.appendChild(child);
                }
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Element under the wrong parent (MRR-357 /
     * IDREF81): loopCondition belongs only in
     * standardLoopCharacteristics and
     * complexBehaviorDefinition only in
     * multiInstanceLoopCharacteristics — the same names
     * inside MI / a complexGateway validated clean then
     * deploy 422 XSD. Strip them from the deploy copy
     * under any other parent (extension lax untouched);
     * guard correct parent stays and runs.
     */
    static boolean stripWrongParentElements(
            Document document) {
        String documentKind = ModelElementCatalog.documentKind(document);
        if (documentKind == null) {
            return false;
        }
        boolean changed = false;
        for (Element element : XmlDom.allElements(document)) {
            // MRR-361 / IDREF85: tSentry holds only
            // documentation/extensionElements/onPart/
            // ifPart — a planItemStartTrigger /
            // caseFileItemStartTrigger inside sentry
            // validated clean then deploy 422 XSD.
            if ("CMMN".equals(documentKind)) {
                if (("planItemStartTrigger".equals(
                                element.getLocalName())
                        || "caseFileItemStartTrigger".equals(
                                element.getLocalName()))
                        && ModelElementCatalog.isModelElementFor(element, "CMMN")
                        && !ModelElementCatalog.hasExtensionAncestor(element)
                        && element.getParentNode()
                                instanceof Element sentryParent
                        && "sentry".equals(
                                sentryParent.getLocalName())) {
                    sentryParent.removeChild(element);
                    changed = true;
                }
                continue;
            }
            // MRR-359 / IDREF83: same wrong-parent class
            // beyond the original two names —
            // loopCardinality/completionCondition belong
            // only in MI, timer branches only in
            // timerEventDefinition (process>timeDuration,
            // userTask>loopCardinality validated clean
            // then deploy 422).
            String requiredParent =
                    switch (element.getLocalName()) {
                        case "loopCondition" ->
                            "standardLoopCharacteristics";
                        case "complexBehaviorDefinition",
                                "loopCardinality",
                                "completionCondition" ->
                            "multiInstanceLoopCharacteristics";
                        case "timeDuration", "timeDate",
                                "timeCycle" ->
                            "timerEventDefinition";
                        default -> null;
                    };
            if (requiredParent == null
                    || !ModelElementCatalog.isModelElementFor(element, "BPMN")
                    || ModelElementCatalog.hasExtensionAncestor(element)
                    || !(element.getParentNode()
                            instanceof Element parent)
                    || requiredParent.equals(
                            parent.getLocalName())) {
                continue;
            }
            parent.removeChild(element);
            changed = true;
        }
        return changed;
    }

    /**
     * Documentation content (MRR-353 / IDREF77):
     * tDocumentation has only id/textFormat, no
     * anyAttribute, and mixed content with any maxOccurs
     * 1 — a plain/vendor attribute or a second element
     * child validated clean then deploy 422 XSD, and even
     * one element child fails the converter ("Error
     * reading documentation element", live 77e). Strip
     * attributes outside id/textFormat and every element
     * child in the deploy copy; guard text +
     * id/textFormat stays.
     */
    static boolean normalizeDocumentationContent(
            Document document) {
        String documentKind = ModelElementCatalog.documentKind(document);
        if (documentKind == null) {
            return false;
        }
        boolean changed = false;
        for (Element documentation : XmlDom.elements(document,
                "documentation")) {
            if (!ModelElementCatalog.isModelElementFor(documentation, documentKind)
                    || ModelElementCatalog.hasExtensionAncestor(documentation)) {
                continue;
            }
            changed |= ExtensionNormalization.stripNonDeclaredAttrs(documentation,
                    java.util.Set.of("id", "textFormat"),
                    "CMMN".equals(documentKind)
                            ? ModelElementCatalog.CMMN_MODEL_NS : ModelElementCatalog.BPMN_MODEL_NS,
                    false);
            for (Element child : XmlDom.children(
                    documentation, null)) {
                documentation.removeChild(child);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * xs:ID value on metadata elements (MRR-353 /
     * IDREF77): caseRoles/role/documentation id="123"
     * (not an NCName) or id=" plan " duplicating the plan
     * id after whitespace collapse validated clean then
     * deploy 422 XSD. Strip the metadata id attribute
     * when it is not an NCName or duplicates any other
     * id in the document; governing element ids are
     * never stripped here (the validators block true
     * duplicates), guard unique role/documentation id
     * stays.
     */
    static boolean normalizeMetadataIds(Document document) {
        String documentKind = ModelElementCatalog.documentKind(document);
        if (documentKind == null) {
            return false;
        }
        java.util.Set<String> metadataNames = java.util.Set.of(
                "documentation", "caseRoles", "role");
        java.util.Set<String> taken = new java.util.HashSet<>();
        List<Element> metadata = new ArrayList<>();
        for (Element element : XmlDom.allElements(document)) {
            if (ModelElementCatalog.hasExtensionAncestor(element)
                    || ModelElementCatalog.hasForeignAncestor(element)) {
                continue;
            }
            boolean isMetadata = metadataNames.contains(
                    element.getLocalName())
                    && ModelElementCatalog.isModelElementFor(element, documentKind);
            if (isMetadata) {
                metadata.add(element);
                continue;
            }
            String id = element.getAttribute("id");
            if (id != null && DiNormalization.isNcName(id.trim())) {
                taken.add(id.trim());
            }
            String xmlId = element.getAttributeNS(
                    "http://www.w3.org/XML/1998/namespace",
                    "id");
            if (xmlId != null && DiNormalization.isNcName(xmlId.trim())) {
                taken.add(xmlId.trim());
            }
        }
        boolean changed = false;
        for (Element element : metadata) {
            if (!element.hasAttribute("id")) {
                continue;
            }
            String id = element.getAttribute("id").trim();
            if (!DiNormalization.isNcName(id) || !taken.add(id)) {
                element.removeAttribute("id");
                changed = true;
            }
        }
        return changed;
    }
}
