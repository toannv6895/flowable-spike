package com.example.spike.engineshared.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

/**
 * Shared model-element catalog of the engine core (step 7d catalog
 * extraction, design section 5.2): model namespaces, the CMMN
 * declared/governing attribute tables and the element/reference
 * classification rules the BPMN/CMMN validators, the DMN ensurer,
 * the XML inspector and the model-type compiler must all judge
 * identically. Extracted verbatim from the compiler; the compiler
 * pipeline itself stays in engineshared.application behind
 * {@link ModelTaskCompiler} (split at step 7e into the locked-
 * order XmlNormalizationPipeline and package-private helpers).
 * Pure classification: java.util + DOM only, no Spring, no
 * state, no I/O. Admission:
 * only classification shared by at least two of bpmn/cmmn/dmn (or
 * the inspector) belongs here.
 */
public final class ModelElementCatalog {

    private ModelElementCatalog() {
    }

    public static final String FLOWABLE_BPMN_NS =
            "http://flowable.org/bpmn";

    public static final String FLOWABLE_CMMN_NS =
            "http://flowable.org/cmmn";

    /** Exact OMG model namespaces (MRR-319 / IDREF51). */
    public static final String BPMN_MODEL_NS =
            "http://www.omg.org/spec/BPMN/20100524/MODEL";

    public static final String CMMN_MODEL_NS =
            "http://www.omg.org/spec/CMMN/20151109/MODEL";

    /**
     * IDREF attributes that are unqualified (plain-only) in
     * CMMN/BPMN (MRR-337 / IDREF64): the engines read only the
     * plain form, so a flowable/model-namespace form is vendor
     * metadata — scanner reads plain only, compiler strips the
     * non-plain form from the deploy copy, one set for both.
     * Governing set is per attribute: {@code flowable:type} and
     * CMMN {@code flowable:decisionRef} stay governing guards.
     */
    public static final java.util.Set<String> PLAIN_ONLY_IDREF_ATTRIBUTES =
            java.util.Set.of("id", "definitionRef", "sentryRef",
                    "sourceRef");

    private static final String CMMN_DECLARED_ATTRS_SPEC =
            ""
                    + "applicabilityRule=contextRef id name;artifact=id;association=associationDirection id sourc"
                    + "eRef targetRef;bindingRefinement=id language;case=id name;caseFile=id;caseFileItem=definit"
                    + "ionRef id multiplicity name sourceRef targetRefs;caseFileItemDefinition=definitionType id "
                    + "importRef name structureRef;caseFileItemOnPart=id name sourceRef;caseFileItemStartTrigger="
                    + "id sourceRef;caseFileModel=id;caseParameter=bindingRef id name;casePlanModel=autoComplete "
                    + "id name;caseRefExpression=id language;caseRoles=id;caseTask=caseRef id isBlocking name;chi"
                    + "ldren=id;condition=id language;decision=externalRef id implementationType name;decisionPar"
                    + "ameter=id name;decisionRefExpression=id language;decisionTask=decisionRef id isBlocking na"
                    + "me;defaultControl=id;definitions=id name targetNamespace expressionLanguage exporter expor"
                    + "terVersion author creationDate;discretionaryItem=applicabilityRuleRefs authorizedRoleRefs "
                    + "definitionRef id name;documentation=id textFormat;entryCriterion=id name sentryRef;eventLi"
                    + "stener=id name;exitCriterion=id name sentryRef;expression=id language;extensionElements=;h"
                    + "umanTask=id isBlocking name performerRef;ifPart=contextRef id;import=namespace location im"
                    + "portType;input=bindingRef id name;itemControl=id;manualActivationRule=contextRef id name;m"
                    + "ilestone=id name;onPart=id name;output=bindingRef id name;parameter=id name;parameterMappi"
                    + "ng=id sourceRef targetRef;planFragment=id name;planItem=definitionRef id name;planItemCont"
                    + "rol=id;planItemDefinition=id name;planItemOnPart=exitCriterionRef id name sourceRef;planIt"
                    + "emStartTrigger=id sourceRef;planningTable=applicabilityRuleRefs authorizedRoleRefs id;proc"
                    + "ess=externalRef id implementationType name;processParameter=id name;processRefExpression=i"
                    + "d language;processTask=id isBlocking name processRef;property=id name type;relationship=di"
                    + "rection id type;repetitionRule=contextRef id name;requiredRule=contextRef id name;role=id "
                    + "name;sentry=id name;source=;stage=autoComplete id name;standardEvent=;tableItem=applicabil"
                    + "ityRuleRefs authorizedRoleRefs id;target=;task=id isBlocking name;text=;textAnnotation=id "
                    + "textFormat;timerEventListener=id name;timerExpression=id language;timerStart=id;transforma"
                    + "tion=id language;userEventListener=authorizedRoleRefs id name";

    public static final Map<String, java.util.Set<String>>
            CMMN_DECLARED_ATTRS =
                    declaredAttrs(CMMN_DECLARED_ATTRS_SPEC);

    /**
     * Plain governing attributes converted to the flowable
     * form instead of stripped (MRR-354): the editor shape
     * {@code assignee="olivia"} on a userTask is not
     * declared plain, but dropping it would silently lose
     * the assignment the validator judged; the flowable
     * form is anyAttribute ##other and the form the
     * converter reads. Plain-only IDREFs and BPMN plain
     * {@code type} never convert.
     */
    public static final java.util.Set<String>
            PLAIN_GOVERNING_CONVERT = java.util.Set.of(
                    "processRef", "caseRef",
                    "fallbackToDefaultTenant", "decisionRef",
                    "decisionTableReferenceKey",
                    "implementation", "delegateExpression",
                    "class", "expression", "calledElement",
                    "formKey", "assignee", "candidateUsers",
                    "candidateGroups",
                    "candidateStarterUsers",
                    "candidateStarterGroups", "dueDate",
                    "priority", "resultVariable", "initiator",
                    "scriptFormat", "async", "exclusive",
                    "messageRef", "signalRef", "errorRef",
                    "escalationRef", "dataObjectRef",
                    "dataStoreRef", "itemSubjectRef",
                    "attachedToRef", "targetRef", "type");

    private static final java.util.Set<String> CMMN_TASK_LIKE =
            java.util.Set.of("task", "humanTask", "processTask",
                    "caseTask", "decisionTask", "stage",
                    "milestone", "eventListener",
                    "userEventListener", "timerEventListener",
                    "planFragment");

    private static final Map<String, java.util.Set<String>>
            CMMN_PLAIN_GOVERNING_OWNERS = Map.ofEntries(
            Map.entry("formKey",
                    java.util.Set.of("humanTask", "task")),
            Map.entry("assignee",
                    java.util.Set.of("humanTask", "task")),
            Map.entry("candidateUsers",
                    java.util.Set.of("humanTask", "task")),
            Map.entry("candidateGroups",
                    java.util.Set.of("humanTask", "task")),
            Map.entry("dueDate",
                    java.util.Set.of("humanTask", "task")),
            Map.entry("priority",
                    java.util.Set.of("humanTask", "task")),
            Map.entry("candidateStarterUsers", java.util.Set.of(
                    "case", "casePlanModel", "stage", "humanTask",
                    "task")),
            Map.entry("candidateStarterGroups", java.util.Set.of(
                    "case", "casePlanModel", "stage", "humanTask",
                    "task")),
            Map.entry("initiator", java.util.Set.of("case",
                    "casePlanModel", "stage", "humanTask", "task")),
            Map.entry("processRef",
                    java.util.Set.of("processTask")),
            Map.entry("caseRef", java.util.Set.of("caseTask")),
            Map.entry("decisionRef",
                    java.util.Set.of("decisionTask")),
            Map.entry("decisionTableReferenceKey",
                    java.util.Set.of("decisionTask")),
            Map.entry("fallbackToDefaultTenant", java.util.Set.of(
                    "processTask", "caseTask", "decisionTask")),
            Map.entry("calledElement", java.util.Set.of(
                    "processTask", "caseTask")),
            Map.entry("implementation", CMMN_TASK_LIKE),
            Map.entry("delegateExpression", CMMN_TASK_LIKE),
            Map.entry("class", CMMN_TASK_LIKE),
            Map.entry("expression", CMMN_TASK_LIKE),
            Map.entry("type", CMMN_TASK_LIKE),
            Map.entry("scriptFormat", CMMN_TASK_LIKE),
            Map.entry("resultVariable", CMMN_TASK_LIKE),
            Map.entry("async", CMMN_TASK_LIKE),
            Map.entry("exclusive", CMMN_TASK_LIKE),
            Map.entry("messageRef", CMMN_TASK_LIKE),
            Map.entry("signalRef", CMMN_TASK_LIKE),
            Map.entry("errorRef", CMMN_TASK_LIKE),
            Map.entry("escalationRef", CMMN_TASK_LIKE),
            Map.entry("dataObjectRef", java.util.Set.of(
                    "caseFileItem", "caseFileItemDefinition",
                    "property", "task", "humanTask")),
            Map.entry("dataStoreRef", java.util.Set.of(
                    "caseFileItem", "caseFileItemDefinition",
                    "property", "task", "humanTask")),
            Map.entry("itemSubjectRef", java.util.Set.of(
                    "caseFileItem", "caseFileItemDefinition",
                    "property", "task", "humanTask")),
            Map.entry("attachedToRef", java.util.Set.of(
                    "association", "entryCriterion",
                    "exitCriterion")),
            Map.entry("targetRef", java.util.Set.of(
                    "association", "caseFileItem",
                    "parameterMapping")),
            // Legacy key aliases the validator/external-ref
            // extractor read on their own task only.
            Map.entry("decisionKey",
                    java.util.Set.of("decisionTask")),
            Map.entry("decisionTableKey",
                    java.util.Set.of("decisionTask")),
            Map.entry("tableKey",
                    java.util.Set.of("decisionTask")),
            Map.entry("processKey",
                    java.util.Set.of("processTask")),
            Map.entry("processDefinitionKey",
                    java.util.Set.of("processTask")),
            Map.entry("caseKey", java.util.Set.of("caseTask")),
            Map.entry("caseDefinitionKey",
                    java.util.Set.of("caseTask")));

    /**
     * INT-REV-RUNTIME-3: one source of truth for the CMMN
     * schema gate — a plain attribute is compilable only when
     * the XSD declares it on that element, or it is a plain
     * governing form the compiler converts <em>on an element
     * that governs it</em> (formKey on humanTask, not on
     * planItem; type on task, not on planItem), or a legacy
     * key alias the validator reads on its own task
     * (decisionKey/processKey/caseKey). The old gate kept a
     * name-only whitelist and judged only the first XSD
     * error, so plain formKey was blocked although the
     * compiler converts it, while processRef before bogusAttr
     * let the bogus attribute through silently — the verdict
     * depended on attribute order.
     */

    /**
     * True when a plain attribute on a CMMN model element is
     * declared there or a governing form for that element
     * (INT-REV-RUNTIME-3). Elements outside the declared map
     * are not judged here — the XSD check names them.
     */
    public static boolean cmmnPlainAttributeGoverning(String element,
                                               String attribute) {
        java.util.Set<String> declared =
                CMMN_DECLARED_ATTRS.get(element);
        if (declared == null) {
            return true;
        }
        if (declared.contains(attribute)) {
            return true;
        }
        java.util.Set<String> owners =
                CMMN_PLAIN_GOVERNING_OWNERS.get(attribute);
        return owners != null && owners.contains(element)
                && (PLAIN_GOVERNING_CONVERT.contains(attribute)
                        || isLegacyKeyAlias(attribute));
    }

    private static boolean isLegacyKeyAlias(String attribute) {
        return switch (attribute) {
            case "decisionKey", "decisionTableKey", "tableKey",
                    "processKey", "processDefinitionKey",
                    "caseKey", "caseDefinitionKey" -> true;
            default -> false;
        };
    }

    /** Elements the compiler rewrites to a delegate task. */
    public static final List<String> TASK_ELEMENTS = List.of(
            "serviceTask", "task", "decisionTask", "businessRuleTask",
            "sendTask");

    public static final List<String> SUPPORTED_ELEMENTS = TASK_ELEMENTS;

    /**
     * True for an element in a model namespace the engines run
     * (exact OMG BPMN/CMMN MODEL, or no namespace from
     * editor/import XML) with no foreign-namespace ancestor.
     * A vendor-extension element that merely shares a local
     * name ({@code vendor:serviceTask}), a lookalike namespace
     * containing the MODEL string, and a no-namespace task
     * nested in {@code vendor:extensionElements} are all
     * metadata (MRR-314/319/320, IDREF47/51): the validator
     * already judged vendor elements so
     * ({@code BpmnValidator.isBpmnElement}); extractor, ensurer
     * and compiler share the same rule instead of ensuring or
     * rewriting metadata. Namespace is element identity —
     * {@code contains()} matching is forbidden here.
     */
    public static boolean isModelElement(Element element) {
        String ns = element.getNamespaceURI();
        if (ns != null && !ns.isBlank()
                && !BPMN_MODEL_NS.equals(ns)
                && !CMMN_MODEL_NS.equals(ns)) {
            return false;
        }
        return !hasForeignAncestor(element);
    }

    /**
     * True for an element in the namespace of the document's
     * own model (exact OMG ns for {@code documentKind}, or no
     * namespace) outside any foreign-namespace subtree
     * (MRR-327 / IDREF55). Namespace must match the document,
     * not merely be a model namespace: a {@code cmmn:decisionTask}
     * in a BPMN document validated clean (metadata to the BPMN
     * validator) then blocked at deploy, and a
     * {@code bpmn:decisionTask} in CMMN validated as governing
     * while the CMMN engine never runs it.
     */
    public static boolean isModelElementFor(Element element,
                                     String documentKind) {
        String ns = element.getNamespaceURI();
        String expected = "CMMN".equals(documentKind)
                ? CMMN_MODEL_NS : BPMN_MODEL_NS;
        return (ns == null || ns.isBlank() || expected.equals(ns))
                && !hasForeignAncestor(element);
    }

    /**
     * Element in the other model's namespace, outside
     * extensionElements and any vendor subtree (MRR-327 /
     * IDREF55): not metadata the engine ignores in place, but
     * a shape this document's engine cannot run — validators
     * block it clearly, the compiler backstops, the ensurer
     * never ensures it. Inside extensionElements or a vendor
     * subtree the same element is metadata (MRR-320/324 guard).
     */
    public static boolean foreignModelElement(Element element,
                                       String documentKind) {
        if (documentKind == null) {
            return false;
        }
        String other = "CMMN".equals(documentKind)
                ? BPMN_MODEL_NS : CMMN_MODEL_NS;
        return other.equals(element.getNamespaceURI())
                && !hasForeignAncestor(element)
                && !hasExtensionAncestor(element);
    }

    /**
     * Ancestor extensionElements (any namespace): content
     * there is extension metadata, never a governing step —
     * a decisionTask nested in extensionElements does not run
     * whatever namespace it carries (MRR-320/324/327).
     */
    public static boolean hasExtensionAncestor(Element element) {
        Node parent = element.getParentNode();
        while (parent instanceof Element ancestor) {
            if ("extensionElements".equals(
                    ancestor.getLocalName())) {
                return true;
            }
            parent = ancestor.getParentNode();
        }
        return false;
    }

    /** Foreign-namespace ancestor = vendor metadata subtree. */
    public static boolean hasForeignAncestor(Element element) {
        Node parent = element.getParentNode();
        while (parent instanceof Element ancestor) {
            String ns = ancestor.getNamespaceURI();
            if (ns != null && !ns.isBlank()
                    && !BPMN_MODEL_NS.equals(ns)
                    && !CMMN_MODEL_NS.equals(ns)
                    && !FLOWABLE_BPMN_NS.equals(ns)
                    && !FLOWABLE_CMMN_NS.equals(ns)) {
                return true;
            }
            parent = ancestor.getParentNode();
        }
        return false;
    }

    /**
     * Attribute form the engines read: plain or flowable
     * (MRR-340 / IDREF66). Every BPMN/CMMN XSD is
     * attributeFormDefault="unqualified" with anyAttribute
     * ##other, so no declared attribute is qualified MODEL —
     * a MODEL-namespace form (bpmn:targetRef, cmmn:name) is
     * metadata the validator/extractor must not govern by
     * and the compiler strips from the deploy copy.
     */
    public static boolean isModelAttribute(Node attr) {
        String ns = attr.getNamespaceURI();
        return ns == null || ns.isBlank()
                || FLOWABLE_BPMN_NS.equals(ns)
                || FLOWABLE_CMMN_NS.equals(ns);
    }

    /**
     * A businessRuleTask with no governing decision reference
     * and no delegate kind cannot run (no Drools) — the deploy
     * gate backstop (MRR-336 / IDREF56 reopen). Judged per
     * element by the same extractor as validator/compiler/
     * ensurer, never by substring: the old contains() gate
     * missed {@code decisionRef} (and delegate notification),
     * so a decisionRef-only task validated clean, compiled to
     * a DMN serviceTask, yet deploy blocked modeling-only.
     * Ghost/conflict shapes pass this gate and block with
     * their own clear errors in validator/compiler.
     */
    public static boolean hasBareBusinessRuleTask(String xml) {
        try {
            Document document = XmlDom.parse(xml);
            for (Element element : XmlDom.elements(document,
                    "businessRuleTask")) {
                if (!isModelElement(element)
                        || hasExtensionAncestor(element)) {
                    continue;
                }
                DecisionReference reference =
                        decisionReference(element);
                if (reference.governingTableKey() == null
                        && !reference.conflict()
                        && !delegateKind(element)) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Which model a document is, from the root namespace (or
     * the process/case element when the root carries none);
     * null when neither proves it. Governing decision shapes
     * are only valid in their own model (MRR-321/322 /
     * IDREF52).
     */
    public static String documentKind(Document document) {
        Element root = document.getDocumentElement();
        if (root != null) {
            if (BPMN_MODEL_NS.equals(root.getNamespaceURI())) {
                return "BPMN";
            }
            if (CMMN_MODEL_NS.equals(root.getNamespaceURI())) {
                return "CMMN";
            }
        }
        for (Element element : XmlDom.elements(document,
                "process")) {
            if (isModelElement(element)) {
                return "BPMN";
            }
        }
        for (Element element : XmlDom.elements(document, "case")) {
            if (isModelElement(element)) {
                return "CMMN";
            }
        }
        return null;
    }

    /**
     * Task runs a delegate (notification / decision service /
     * audit sr kind) instead of its governing decision table
     * (MRR-332/334, IDREF60/62): one definition for the
     * validators, compiler and ensurer — the wrong-model
     * exemption, the compiler rewrite and the ensurer's
     * no-promote rule must agree on which tasks are delegate
     * tasks, or validate/deploy/ensure judge different
     * governing references for the same element.
     */
    public static boolean delegateKind(Element element) {
        Map<String, String> sr = srReference(element);
        return blankToNull(sr.get("decisionServiceKey")) != null
                || blankToNull(sr.get("notificationKey")) != null
                || "true".equals(sr.get("auditTask"));
    }

    /**
     * Governing decision shape in the wrong model (MRR-321/322
     * / IDREF52): a BPMN decisionTask naming a table, or a
     * CMMN businessRuleTask / serviceTask type=dmn. The engine
     * of that model cannot run the shape, so validator blocks
     * clearly, compiler backstops, ensurer never ensures it.
     * Delegate sr kinds (notification/decisionService/audit)
     * keep their rewrite (IDREF26) and are not wrong-model.
     */
    public static boolean wrongModelDecision(String documentKind,
            DecisionReference reference, boolean delegateKind) {
        if (documentKind == null || delegateKind) {
            return false;
        }
        boolean governing = reference.governingTableKey() != null
                || reference.conflict()
                || reference.srDecisionKey() != null;
        if ("BPMN".equals(documentKind)) {
            return "decisionTask".equals(reference.elementName())
                    && governing;
        }
        return ("businessRuleTask".equals(
                        reference.elementName()) && governing)
                || ("serviceTask".equals(reference.elementName())
                        && "dmn".equals(reference.type()));
    }

    public record ProcessReference(String governing, boolean conflict,
                            boolean hasAttribute, boolean hasChild) {
    }

    /**
     * Process reference one processTask carries, every shape
     * (MRR-298/299 / IDREF34): {@code processRef} attribute in any
     * form (plain, prefixed, namespaced) and/or the standard
     * engine/import {@code processRefExpression} child. One
     * extractor for validator and compiler so the governing value
     * judged at validate is the one deploy runs: the child when
     * present, else the attribute; two shapes (or two attribute
     * forms, or two children) naming different values are a
     * conflict, never first/last-wins by DOM order.
     */
    public static ProcessReference processReference(Element element) {
        java.util.Set<String> attrValues = new java.util.LinkedHashSet<>();
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            // MRR-314 / IDREF47: a foreign-namespace processRef
            // is vendor metadata, not the governing reference.
            if ("processRef".equals(local)
                    && isModelAttribute(attr)) {
                String value = blankToNull(attr.getNodeValue());
                if (value != null) {
                    attrValues.add(value.trim());
                }
            }
        }
        java.util.Set<String> childValues =
                new java.util.LinkedHashSet<>();
        for (Element child : XmlDom.children(element,
                "processRefExpression")) {
            if (!isModelElement(child)) {
                continue;
            }
            // MRR-356 / IDREF80: processRefExpression is
            // mixed-content; documentation text is not
            // part of the governing key the validator
            // judges or the compiler keeps.
            String value = blankToNull(
                    XmlDom.directText(child));
            if (value != null) {
                childValues.add(value.trim());
            }
        }
        java.util.Set<String> all = new java.util.LinkedHashSet<>();
        all.addAll(attrValues);
        all.addAll(childValues);
        String governing = childValues.size() == 1
                ? childValues.iterator().next()
                : attrValues.size() == 1
                        ? attrValues.iterator().next() : null;
        return new ProcessReference(governing, all.size() > 1,
                !attrValues.isEmpty(), !childValues.isEmpty());
    }

    /**
     * sr:reference attributes of one element, merged across every
     * sr:reference the element carries (MRR-288 / IDREF29): the
     * editor writes one reference, but imported XML may split the
     * attributes over several — first-wins silently dropped the
     * second reference's notification/decision/audit kind in the
     * validator, compiler, ensurer and runtime alike. This parser
     * is the one shared source for validator/compiler/ensurer;
     * the runtime mirror is {@code SrReference.fromBpmn/fromCmmn}.
     * A blank duplicate never overrides a real value; the same
     * attribute with two different non-blank values is a conflict
     * ({@link #srReferenceConflicts}) the validators and compiler
     * block clearly instead of picking a winner.
     */
    public static Map<String, String> srReference(Element element) {
        return parseSrReferences(element).attributes();
    }

    /** Attributes carrying conflicting non-blank duplicate values. */
    public static List<String> srReferenceConflicts(Element element) {
        return parseSrReferences(element).conflicts();
    }

    private record ParsedSrReference(Map<String, String> attributes,
                                     List<String> conflicts) {
    }

    private static ParsedSrReference parseSrReferences(
            Element element) {
        Map<String, String> attributes =
                new java.util.LinkedHashMap<>();
        List<String> conflicts = new ArrayList<>();
        for (Element extensions
                : XmlDom.children(element, "extensionElements")) {
            // MRR-320 / IDREF51: sr:reference inside vendor
            // extensionElements is metadata, not governing.
            if (!isModelElement(extensions)) {
                continue;
            }
            for (Element child : XmlDom.children(extensions, null)) {
                if (!"reference".equals(child.getLocalName())) {
                    continue;
                }
                String prefix = child.getPrefix();
                String namespace = child.getNamespaceURI();
                if (!"sr".equals(prefix) && (namespace == null
                        || !(namespace.endsWith("/sr")
                        || namespace.endsWith(":sr")
                        || namespace.endsWith("/service-registry")))) {
                    continue;
                }
                NamedNodeMap attrs = child.getAttributes();
                for (int i = 0; i < attrs.getLength(); i++) {
                    Node attr = attrs.item(i);
                    // MRR-305 / IDREF39: a namespace declaration
                    // (xmlns:sr="...") is not a reference
                    // attribute — two references declaring xmlns:sr
                    // with different URIs are both valid and must
                    // not conflict on the name 'sr'. Values are
                    // trimmed so a padded key merges with its
                    // plain twin at every layer (runtime mirror
                    // SrReference does the same).
                    if ("http://www.w3.org/2000/xmlns/"
                            .equals(attr.getNamespaceURI())
                            || "xmlns".equals(attr.getNodeName())
                            || attr.getNodeName()
                                    .startsWith("xmlns:")) {
                        continue;
                    }
                    String name = attr.getLocalName() == null
                            ? attr.getNodeName() : attr.getLocalName();
                    String value = attr.getNodeValue() == null
                            ? null : attr.getNodeValue().trim();
                    String existing = attributes.get(name);
                    if (existing == null
                            || (existing.isBlank()
                                    && value != null
                                    && !value.isBlank())) {
                        attributes.put(name, value);
                    } else if (value != null && !value.isBlank()
                            && !existing.isBlank()
                            && !existing.equals(value)
                            && !conflicts.contains(name)) {
                        conflicts.add(name);
                    }
                }
            }
        }
        return new ParsedSrReference(attributes, conflicts);
    }

    public record DecisionReference(String elementName, String type,
                             String governingTableKey,
                             String srDecisionKey,
                             String decisionServiceKey,
                             boolean fieldConflict,
                             boolean conflict) {

        /** Element whose decision reference the engine runs. */
        public boolean governingElement() {
            return governingTableKey != null || conflict;
        }
    }

    /**
     * Decision reference one XML element carries, with the
     * governing table key decided by the XML element the engine
     * runs — never by the graph type (MRR-300/301/302 /
     * IDREF35/36). One extractor for validator and ensurer, one
     * precedence: a {@code serviceTask flowable:type="dmn"} is
     * governed by its decisionTableReferenceKey field, then the
     * attribute (a stale/ghost attribute never blocks a real
     * field); a {@code businessRuleTask} by field, attribute,
     * implementation, then sr decisionKey (the editor shape);
     * a CMMN {@code decisionTask} by decisionRef /
     * decisionTableReferenceKey. An sr decisionKey on a plain
     * serviceTask (or any other element) is metadata, not a
     * governing reference. Duplicate fields naming different
     * tables conflict instead of first/last-wins.
     */
    public static DecisionReference decisionReference(Element element) {
        String elementName = element.getLocalName();
        if (!isModelElement(element)
                || hasExtensionAncestor(element)) {
            // MRR-314/320 / IDREF47/51: vendor-extension element
            // sharing a task local name, and any task nested in
            // extensionElements, is metadata — no governing
            // key, no sr keys for ensurer/compiler to act on.
            return new DecisionReference(elementName, null, null,
                    null, null, false, false);
        }
        Map<String, String> sr = srReference(element);
        String srDecisionKey = blankToNull(sr.get("decisionKey"));
        String serviceKey = blankToNull(sr.get("decisionServiceKey"));
        // MRR-309 / IDREF43: every plain/flowable form of one
        // attribute must agree — two forms naming different
        // values conflict instead of last-wins by DOM order
        // (the engine reads its namespaced form, so validate
        // could judge a different key than the one that runs).
        // Foreign-namespace attributes are vendor metadata.
        Map<String, java.util.Set<String>> attrValues =
                new java.util.HashMap<>();
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            String value = blankToNull(attr.getNodeValue());
            if (value == null || !isModelAttribute(attr)) {
                continue;
            }
            switch (local) {
                case "type", "decisionTableReferenceKey",
                        "implementation", "decisionRef" ->
                        attrValues.computeIfAbsent(local,
                                k -> new java.util.LinkedHashSet<>())
                                .add(value.trim());
                default -> {
                }
            }
        }
        boolean attrConflict = attrValues.values().stream()
                .anyMatch(values -> values.size() > 1);
        java.util.function.Function<String, String> single =
                name -> {
                    var values = attrValues.get(name);
                    return values != null && values.size() == 1
                            ? values.iterator().next() : null;
                };
        String type = single.apply("type");
        String tableAttr = single.apply("decisionTableReferenceKey");
        String implementation = single.apply("implementation");
        String decisionRef = single.apply("decisionRef");
        java.util.Set<String> fieldValues =
                new java.util.LinkedHashSet<>();
        for (Element extensions : XmlDom.children(element,
                "extensionElements")) {
            if (!isModelElement(extensions)) {
                continue;
            }
            for (Element field : XmlDom.children(extensions,
                    "field")) {
                if (!isModelElement(field)
                        && !FLOWABLE_BPMN_NS.equals(
                                field.getNamespaceURI())
                        && !FLOWABLE_CMMN_NS.equals(
                                field.getNamespaceURI())) {
                    continue;
                }
                if ("decisionTableReferenceKey".equals(
                        field.getAttribute("name"))) {
                    String value = blankToNull(
                            XmlDom.childText(field, "string"));
                    if (value != null) {
                        fieldValues.add(value.trim());
                    }
                }
            }
        }
        boolean fieldConflict = fieldValues.size() > 1;
        String fieldKey = fieldValues.size() == 1
                ? fieldValues.iterator().next() : null;
        // INT-REV-RUNTIME-1 reopen (QA1/QA2): the CMMN engine
        // reads only the plain decisionRef attribute, and its
        // value is the id of a <decision> declaration whose
        // externalRef is the DMN key it executes
        // (DecisionTaskActivityBehavior: decisionKey =
        // decision.externalRef, else the decisionRefExpression
        // child value). flowable:decisionRef and the
        // decisionTableReferenceKey attribute are editor forms
        // the converter ignores — normalising to them started
        // every direct decisionTask with decisionKey null.
        // Governing key therefore resolves decisionRef through
        // the declaration when one exists, and a native
        // decisionRefExpression child governs like
        // processRefExpression (MRR-298).
        String effectiveDecisionRef = decisionRef;
        String refExpression = null;
        boolean refExpressionConflict = false;
        if ("decisionTask".equals(elementName)) {
            if (decisionRef != null) {
                String externalRef = decisionDeclarationExternalRef(
                        element, decisionRef);
                if (externalRef != null) {
                    effectiveDecisionRef = externalRef;
                }
            }
            java.util.Set<String> childValues =
                    new java.util.LinkedHashSet<>();
            for (Element child : XmlDom.children(element,
                    "decisionRefExpression")) {
                if (!isModelElement(child)) {
                    continue;
                }
                String value = blankToNull(
                        XmlDom.directText(child));
                if (value != null) {
                    childValues.add(value.trim());
                }
            }
            refExpressionConflict = childValues.size() > 1;
            refExpression = childValues.size() == 1
                    ? childValues.iterator().next() : null;
        }
        // MRR-317/318 / IDREF50: governing attributes of
        // different names naming different tables conflict —
        // silent precedence ran a different decision than the
        // diagram/graph showed. Field>attr of the same local
        // name keeps its declared precedence (MRR-301, guard
        // attr-ghost-with-real-field), so the field/attr pair
        // enters as one value; implementation, decisionRef,
        // table attribute and sr decisionKey must all agree
        // with it when present.
        String fieldOrAttr = fieldKey != null ? fieldKey
                : tableAttr;
        // MRR-328 / IDREF56: every governing attribute present
        // on a decision element enters the cross-check,
        // whatever the element — serviceTask type=dmn field vs
        // implementation and businessRuleTask decisionRef vs
        // implementation previously resolved by silent
        // precedence. A plain serviceTask keeps sr decisionKey
        // as metadata (MRR-302), so only the dmn shape (and
        // business/decision tasks) cross-check.
        boolean decisionElement = "businessRuleTask"
                        .equals(elementName)
                || "decisionTask".equals(elementName)
                || ("serviceTask".equals(elementName)
                        && "dmn".equals(type));
        java.util.Set<String> crossValues =
                new java.util.LinkedHashSet<>();
        if (decisionElement) {
            addIfPresent(crossValues, fieldOrAttr);
            addIfPresent(crossValues, effectiveDecisionRef);
            addIfPresent(crossValues, implementation);
            addIfPresent(crossValues, refExpression);
            addIfPresent(crossValues, srDecisionKey);
        }
        boolean crossConflict = crossValues.size() > 1
                || refExpressionConflict;
        String governing = null;
        if (!attrConflict && !fieldConflict && !crossConflict
                && decisionElement) {
            // All present forms agree (cross-check above), so
            // any one is the governing key — including an
            // implementation-only or decisionRef-only shape.
            // sr decisionKey alone governs only the
            // businessRuleTask editor shape (MRR-307); a
            // serviceTask type=dmn / decisionTask naming its
            // table only in sr is still missing its field /
            // decisionRef (MRR-295/323, REG-RUNTIME2).
            governing = fieldOrAttr != null ? fieldOrAttr
                    : effectiveDecisionRef != null
                            ? effectiveDecisionRef
                            : implementation != null
                                    ? implementation
                                    : refExpression != null
                                            ? refExpression
                                            : "businessRuleTask".equals(
                                                    elementName)
                                                    ? srDecisionKey
                                                    : null;
        }
        return new DecisionReference(elementName, type, governing,
                srDecisionKey == null ? null : srDecisionKey.trim(),
                serviceKey == null ? null : serviceKey.trim(),
                fieldConflict,
                fieldConflict || attrConflict || crossConflict);
    }

    private static Map<String, java.util.Set<String>>
            declaredAttrs(String spec) {
        Map<String, java.util.Set<String>> map =
                new java.util.HashMap<>();
        for (String entry : spec.split(";")) {
            int eq = entry.indexOf('=');
            String attrs = entry.substring(eq + 1).trim();
            map.put(entry.substring(0, eq), attrs.isEmpty()
                    ? java.util.Set.of()
                    : java.util.Set.of(attrs.split(" ")));
        }
        return map;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /**
     * externalRef of the {@code <decision id=decisionRef>}
     * declaration under definitions, or null when there is no
     * such declaration / it carries no externalRef (the editor
     * shape without a declaration, which the compiler completes
     * on the deploy copy). Only a model-element declaration
     * directly under definitions counts — that is where the
     * converter registers decisions.
     */
    private static String decisionDeclarationExternalRef(
            Element element, String decisionRef) {
        Element declaration = decisionDeclaration(
                element.getOwnerDocument(), decisionRef);
        if (declaration == null) {
            return null;
        }
        String externalRef = blankToNull(
                declaration.getAttribute("externalRef"));
        return externalRef == null ? null : externalRef.trim();
    }

    private static Element decisionDeclaration(Document document,
            String id) {
        if (document == null || id == null) {
            return null;
        }
        Element root = document.getDocumentElement();
        if (root == null) {
            return null;
        }
        for (Element child : XmlDom.children(root, "decision")) {
            if (isModelElement(child)
                    && id.equals(child.getAttribute("id"))) {
                return child;
            }
        }
        return null;
    }

    private static void addIfPresent(java.util.Set<String> values,
                                     String value) {
        if (value != null && !value.isBlank()) {
            values.add(value.trim());
        }
    }
}
