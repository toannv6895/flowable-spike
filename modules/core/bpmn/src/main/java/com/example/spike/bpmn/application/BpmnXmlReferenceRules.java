package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.ModelElementCatalog;
import com.example.spike.engineshared.api.SrReferenceKeySyntax;
import com.example.spike.engineshared.api.XmlDom;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;
import com.example.spike.engineshared.api.EngineModelTypes;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.ReferenceCatalogPort;
import com.example.spike.engineshared.api.SlaReferencePort;

/**
 * XML reference-target rules of {@link BpmnValidator}: form, decision,
 * notification, service, SLA and probed reference existence.
 *
 * <p>Step 7f validator registry split: rule methods moved
 * verbatim from BpmnValidator; only the explicit
 * {@link BpmnValidationContext} parameter, ctx field access
 * and cross-family qualification changed. Problem order,
 * message and severity are behaviour and unchanged.
 */
final class BpmnXmlReferenceRules {

    private BpmnXmlReferenceRules() {
    }

    /**
     * SLA reference existence with runtime seed semantics: the
     * {@code loanApplicationSLA} seed materialises per tenant on
     * first use, so it counts as existing before it is stored —
     * otherwise the seed process itself cannot deploy in a fresh
     * tenant until some unrelated SLA read happens to materialise
     * the seed. BPMN validate never materialises it itself
     * ({@code COUNT_AS_EXISTING} writes nothing; the CMMN checker
     * is the one that materialises). Custom keys still must exist
     * in the caller's tenant.
     */
    static boolean slaExists(BpmnValidationContext ctx, String tenantId, String slaKey) {
        return ctx.slaReferencePort.definitionExists(tenantId, slaKey,
                SlaReferencePort.SeedPolicy.COUNT_AS_EXISTING);
    }

    /** Seed DMN presence for the decision-seed exemption; null
     *  when no definition directory is wired. */
    static Boolean seedDmnPresent(BpmnValidationContext ctx, String tenantId) {
        if (ctx.definitionReader == null || tenantId == null) {
            return null;
        }
        return ctx.definitionReader.latestReferenceRow(
                        tenantId, EngineModelTypes.DMN,
                        ReferenceCatalogPort.DECISION_SEED_DMN_KEY)
                .isPresent();
    }

    /** XML service tasks / call activities must be runnable as saved. */
    static void validateXmlOnlyReferences(BpmnValidationContext ctx, String tenantId, String key,
            String xml, List<ValidationProblem> problems) {
        Set<String> implemented = BpmnGraphRules.xmlServiceImplementationIds(ctx, xml);
        for (var attrs : ctx.xmlInspector.elementAttributes(xml, "serviceTask")) {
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
        for (Map.Entry<String, BpmnContentXmlAgreementRules.XmlDecisionRef> entry
                : BpmnContentXmlAgreementRules.xmlDecisionRefs(ctx, xml).entrySet()) {
            String id = entry.getKey();
            BpmnContentXmlAgreementRules.XmlDecisionRef ref = entry.getValue();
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
                        && ctx.definitionReader != null
                        && ctx.definitionReader.latestReferenceRow(
                                        tenantId, EngineModelTypes.DMN,
                                        ref.tableKey()).isEmpty()) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_DECISION_REFERENCE_NOT_FOUND,
                            "DMN task '" + id + "' decision '"
                                    + ref.tableKey()
                                    + "' does not exist in this tenant"));
                }
            }
        }
        for (var attrs : ctx.xmlInspector.elementAttributes(xml, "callActivity")) {
            String id = attrs.get("id");
            String called = attrs.get("calledElement");
            if (called == null || called.isBlank()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CALL_ELEMENT_MISSING,
                        "Call activity '" + id + "' has no calledElement; "
                                + "deploy is blocked until one is set"));
            } else if (!called.contains("${") && !called.equals(key)
                    && tenantId != null && ctx.definitionReader != null
                    && ctx.definitionReader.latestReferenceRow(
                                    tenantId, EngineModelTypes.BPMN, called)
                            .isEmpty()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CALL_REFERENCE_NOT_FOUND,
                        "Call activity '" + id + "' called process '"
                                + called + "' does not exist in this "
                                + "tenant"));
            }
        }
        validateXmlSlaReferences(ctx, tenantId, xml, problems);
    }

    /**
     * Every XML SLA reference occurrence must name an SLA that
     * exists in the caller's tenant (seed key counts, see
     * {@link #slaExists}), so validate blocks a dangling
     * reference before deploy (§7.1). Runs on both paths —
     * XML-only definitions and graphs with nodes, whose XML may
     * carry a reference the graph omits (GF-1 reopen: graph
     * without slaKey + ghost XML reference validated clean and
     * deployed). Every
     * occurrence is checked, recognised by the runtime's
     * namespace rule ({@link #xmlSlaReferenceKeys}): an
     * alias-prefix ghost, a ghost duplicated behind a seed on
     * the same element, or a blank key is the same dangling
     * reference (GF-1 ghost alias / blank-key retests).
     */
    static void validateXmlSlaReferences(BpmnValidationContext ctx, String tenantId, String xml,
            List<ValidationProblem> problems) {
        if (xml == null || xml.isBlank() || tenantId == null
                || ctx.slaReferencePort == null) {
            return;
        }
        try {
            var document = XmlDom.parse(xml);
            for (org.w3c.dom.Element element : XmlDom.allElements(document)) {
                for (String slaKey : BpmnContentXmlAgreementRules.xmlSlaReferenceKeys(ctx, element)) {
                    if (slaKey.isBlank()
                            || !slaExists(ctx, tenantId, slaKey)) {
                        problems.add(ValidationProblem.error(
                                ProblemIds.BPMN_SLA_REFERENCE_NOT_FOUND,
                                "Node '" + element.getAttribute("id")
                                        + "' SLA reference '"
                                        + BpmnContentXmlAgreementRules.displaySlaKey(slaKey)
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
    static void validateXmlReferenceTargets(BpmnValidationContext ctx, String tenantId,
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
            if (ModelElementCatalog.foreignModelElement(
                    element, "BPMN")) {
                String id = BpmnXmlStructureRules.blankToNull(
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
                if (!BpmnXmlStructureRules.isBpmnElement(element)
                        || ModelElementCatalog.hasExtensionAncestor(element)) {
                    continue;
                }
                String id = BpmnXmlStructureRules.blankToNull(element.getAttribute("id"));
                String label = id == null ? localName
                        : "'" + id + "'";
                var reference = ModelElementCatalog.decisionReference(element);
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
                                && hasXmlImplementation(ctx, element));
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
                        && ctx.definitionReader != null
                        && ctx.definitionReader.latestReferenceRow(
                                        tenantId, EngineModelTypes.DMN,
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
            if (!BpmnXmlStructureRules.isBpmnElement(element)
                    || ModelElementCatalog.hasExtensionAncestor(element)) {
                continue;
            }
            var reference = ModelElementCatalog.decisionReference(element);
            boolean delegateKind = ModelElementCatalog.delegateKind(element);
            // MRR-332 / IDREF60: a delegate wrong-model shape
            // keeps its rewrite, but a cross-attribute
            // conflict on it is still a conflict — the
            // compiler throws it before the delegate continue,
            // so exempting it here was validate clean, deploy
            // 422 (§7.1). Conflict blocks in every shape.
            if (reference.conflict()) {
                String id = BpmnXmlStructureRules.blankToNull(element.getAttribute("id"));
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
            } else if (ModelElementCatalog.wrongModelDecision(
                    "BPMN", reference, delegateKind)) {
                String id = BpmnXmlStructureRules.blankToNull(element.getAttribute("id"));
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
            String pid = BpmnXmlStructureRules.blankToNull(property.getAttribute("id"));
            if (pid != null) {
                propertyIds.add(pid);
            }
        }
        Set<String> correlationKeyIds = new HashSet<>();
        for (org.w3c.dom.Element key
                : XmlDom.elements(document, "correlationKey")) {
            String kid = BpmnXmlStructureRules.blankToNull(key.getAttribute("id"));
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
                        : BpmnXmlStructureRules.blankToNull(ref.getTextContent().trim());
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
            String sid = BpmnXmlStructureRules.blankToNull(
                    subscription.getAttribute("id"));
            String target = BpmnXmlStructureRules.blankToNull(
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
    static void validateXmlProbedReferences(BpmnValidationContext ctx, 
            org.w3c.dom.Document document,
            List<ValidationProblem> problems) {
        Set<String> elementIds = new HashSet<>();
        Map<String, String> typeById = new HashMap<>();
        for (org.w3c.dom.Element element
                : XmlDom.allElements(document)) {
            String id = BpmnXmlStructureRules.blankToNull(element.getAttribute("id"));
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
            String ref = BpmnXmlStructureRules.blankToNull(def.getAttribute("activityRef"));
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
                String cid = BpmnXmlStructureRules.blankToNull(child.getAttribute("id"));
                if ("dataInput".equals(child.getLocalName())
                        && cid != null) {
                    inputIds.add(cid);
                } else if ("dataOutput".equals(
                        child.getLocalName()) && cid != null) {
                    outputIds.add(cid);
                }
            }
            checkIoRefs(ctx, io, "dataInputRefs", inputIds, problems);
            checkIoRefs(ctx, io, "dataOutputRefs", outputIds, problems);
        }
        checkTextRefs(ctx, document, "resourceRef", elementIds,
                "Resource", problems);
        checkTextRefs(ctx, document, "categoryValueRef", elementIds,
                "Category value", problems);
        for (org.w3c.dom.Element element
                : XmlDom.allElements(document)) {
            checkAttrRef(ctx, element, "itemSubjectRef", elementIds,
                    "Item subject", true, problems);
            checkAttrRef(ctx, element, "structureRef", null,
                    "Structure", false, problems);
            if ("correlationPropertyRetrievalExpression".equals(
                    element.getLocalName())) {
                checkAttrRef(ctx, element, "messageRef", elementIds,
                        "Correlation message", true, problems);
            }
        }
    }

    static void checkIoRefs(BpmnValidationContext ctx, org.w3c.dom.Element io, String tag,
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
    static void checkTextRefs(BpmnValidationContext ctx, org.w3c.dom.Document document,
            String tag, Set<String> elementIds, String label,
            List<ValidationProblem> problems) {
        for (org.w3c.dom.Element ref
                : XmlDom.elements(document, tag)) {
            String text = ref.getTextContent() == null ? null
                    : BpmnXmlStructureRules.blankToNull(ref.getTextContent().trim());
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

    static void checkAttrRef(BpmnValidationContext ctx, org.w3c.dom.Element element,
            String attr, Set<String> elementIds, String label,
            boolean warnGhost,
            List<ValidationProblem> problems) {
        if (!element.hasAttribute(attr)) {
            return;
        }
        String ref = BpmnXmlStructureRules.blankToNull(element.getAttribute(attr));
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

    static String stripQName(String value) {
        int colon = value.indexOf(':');
        return colon < 0 ? value : value.substring(colon + 1);
    }

    /** Delegate/class/expression/type implementation on the XML task. */
    static boolean hasXmlImplementation(BpmnValidationContext ctx, 
            org.w3c.dom.Element element) {
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            var attr = attrs.item(i);
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            if (Set.of("delegateExpression", "class", "expression",
                    "type").contains(local)
                    && BpmnXmlStructureRules.blankToNull(attr.getNodeValue()) != null) {
                return true;
            }
        }
        return false;
    }

    /** Malformed ${...}/#{...} sr key: clear validate error. */
    static void validateSrExpressionKey(BpmnValidationContext ctx, String label, String kind,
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
    static void addReferenceProblemOnce(BpmnValidationContext ctx, 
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
}
