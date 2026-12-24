package com.example.spike.engineshared.application;

import com.example.spike.engineshared.api.ModelElementCatalog;
import com.example.spike.engineshared.api.XmlDom;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ErrorCodes;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Locked-order XML normalization pipeline of the model-type
 * compiler (step 7e, design section 5.2): one pipeline for every
 * document kind, including mixed/wrong-model/foreign documents --
 * no dispatch by standard. The step order in {@link #run} is
 * behaviour and must not be reordered; each step body moved
 * verbatim from the pre-7e ModelTypeTaskCompiler.
 */
final class XmlNormalizationPipeline {

    private XmlNormalizationPipeline() {
    }

    /**
     * The locked compile sequence (design section 5.2, order is
     * behaviour): reject foreign model elements before any
     * strip; extensionSeenIds after strip-foreign and before DI
     * normalization; the normalize/strip chain in fixed order;
     * tenant-aware processTask fallback; unsupported sr
     * rejection; governing decision rewrite; the TASK_ELEMENTS
     * sr:reference loop; plain-attribute normalization and the
     * CMMN wrong-owner field strip last. Returns whether the
     * document changed; the facade returns byte-identical XML
     * when it did not. EngineException propagates verbatim; the
     * fail-open catch lives in the facade, not here.
     */
    static boolean run(Document document, String tenantId) {
        rejectForeignModelElements(document);
        boolean changed =
                stripForeignExtensionSubtrees(document);
        java.util.Set<String> extensionIds =
                extensionSeenIds(document,
                        ModelElementCatalog.documentKind(document));
        changed |= DiNormalization.normalizeDi(document,
                extensionIds);
        changed |= ExtensionNormalization
                .normalizeModelExtensions(document, extensionIds);
        changed |= DefinitionsNormalization
                .normalizeCaseContent(document);
        changed |= ExtensionNormalization
                .normalizeCaseRolesContent(document);
        changed |= DefinitionsNormalization
                .normalizeDocExtSequence(document);
        changed |= DefinitionsNormalization
                .normalizeDefinitionsDocExt(document);
        changed |= DefinitionsNormalization
                .normalizeDefinitionsSequence(document);
        changed |= DefinitionsNormalization
                .normalizeDefinitionsLexical(document);
        changed |= DefinitionsNormalization
                .normalizeStandardEvent(document);
        changed |= DefinitionsNormalization
                .normalizeRelationshipQNameText(document);
        changed |= DefinitionsNormalization
                .stripWrongParentElements(document);
        changed |= DefinitionsNormalization
                .normalizeDocumentationContent(document);
        changed |= DefinitionsNormalization
                .normalizeMetadataIds(document);
        changed |= stripTimerBranchMetadata(document);
        changed |= stripForeignGoverningAttributes(document);
        changed |= CmmnTaskCompiler
                .ensureProcessTaskFallback(document, tenantId);
        SrReferenceCompiler.rejectUnsupportedSrElements(document);
        changed |= BpmnTaskCompiler
                .rewriteGoverningDecisionTasks(document);
        // Lát B2 field-first (ADR-0009): sr:recordAction gắn
        // delegate recordActionTask, tranh chấp implementation
        // khác chặn deploy tại đây trước sr:reference loop.
        changed |= RecordActionCompiler
                .rewriteRecordActionTasks(document);
        changed |= SrReferenceCompiler
                .rewriteSrReferenceTasks(document);
        // MRR-354 / IDREF78 after the governing rewrite
        // and conflict checks (dual plain/flowable
        // decision forms still block there), before the
        // field-owner guard so a converted plain
        // type="java" keeps its field.
        changed |= PlainAttributeNormalization
                .normalizePlainModelAttrs(document);
        changed |= stripCmmnWrongOwnerFields(document);
        return changed;
    }

    /**
     * Attributes that govern what the engine runs; a foreign-
     * namespace form on a real model element is vendor metadata
     * the compiler strips (MRR-315 / IDREF47 reopen), because
     * the engine reads the first local-name match in DOM order
     * and a vendor ghost before the real value hijacked start.
     */
    static final List<String> GOVERNING_ATTRIBUTES =
            List.of("processRef", "caseRef",
                    "fallbackToDefaultTenant", "decisionRef",
                    "decisionTableReferenceKey", "implementation",
                    "type", "delegateExpression", "class",
                    "expression", "calledElement", "formKey",
                    "assignee", "candidateUsers", "candidateGroups",
                    "dueDate", "priority", "resultVariable",
                    "skipExpression", "initiator", "scriptFormat",
                    "async", "exclusive", "isForCompensation",
                    "sourceRef", "targetRef", "attachedToRef",
                    "definitionRef", "sentryRef", "id",
                    "messageRef", "signalRef",
                    "errorRef", "escalationRef", "dataObjectRef",
                    "dataStoreRef", "itemSubjectRef");

    /**
     * Strip foreign-namespace subtrees outside model
     * extensionElements from the deploy copy (MRR-324 /
     * IDREF51 live): vendor metadata is judged allow, but a
     * {@code vendor:extensionElements} (or vendor task) as a
     * direct child of a real step is XSD-invalid placement
     * the engine rejects — validate clean, deploy 422.
     * Inside model extensionElements foreign content is
     * legal extension data and stays (sr:reference,
     * lookalike metadata guards); diagram-interchange
     * namespaces stay so the deployed copy keeps its DI.
     * Stored XML keeps the vendor metadata.
     */
    static boolean stripForeignExtensionSubtrees(
            Document document) {
        String documentKind = ModelElementCatalog.documentKind(document);
        List<Element> drop = new ArrayList<>();
        for (Element element : XmlDom.allElements(document)) {
            String ns = element.getNamespaceURI();
            if (ns == null || ns.isBlank()
                    || ModelElementCatalog.BPMN_MODEL_NS.equals(ns)
                    || ModelElementCatalog.CMMN_MODEL_NS.equals(ns)) {
                continue;
            }
            if (DiNormalization.insideModelExtension(element)) {
                continue;
            }
            // MRR-338 / IDREF65: exact DI/DC namespace is not
            // enough — placement must be the diagram position
            // for this document kind, and a flowable element
            // belongs inside extensionElements. Live probe on
            // the previous jar: BPMNDiagram in process,
            // dc:Bounds under process, CMMNDiagram in a BPMN
            // document / in casePlanModel and flowable:field
            // under process all validated clean then failed
            // engine XSD at deploy (cvc-complex-type). DI is
            // diagram metadata, so wrong placement is stripped
            // from the deploy copy like foreign metadata
            // (IDREF51/63); correct placement stays.
            if (DiNormalization.DI_NAMESPACES.contains(ns)
                    && DiNormalization.validDiPlacement(element, documentKind)) {
                continue;
            }
            // MRR-342 / IDREF68: content of a valid
            // di:extension is XSD any ##other (lax) vendor
            // metadata and stays; normalizeDi strips only
            // own-DI-namespace / no-namespace children of
            // the extension shell itself.
            if (DiNormalization.insideDiExtension(element, documentKind)) {
                continue;
            }
            drop.add(element);
        }
        boolean changed = false;
        for (Element element : drop) {
            Node parent = element.getParentNode();
            if (parent != null) {
                parent.removeChild(element);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * ID space outside any extension (MRR-347): a declared
     * DI descendant inside a lax extension whose id —
     * after xsd:ID whitespace collapse, {@code id=" csh1 "}
     * — duplicates one of these (or an earlier extension
     * id) fails deploy; the duplicate id attribute is
     * stripped, the metadata element stays.
     */
    static java.util.Set<String> extensionSeenIds(
            Document document, String documentKind) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (Element element : XmlDom.allElements(document)) {
            if (DiNormalization.insideModelExtension(element)
                    || DiNormalization.insideDiExtension(element,
                            documentKind)) {
                continue;
            }
            if (!DiNormalization.isDiNamespace(element.getNamespaceURI())
                    && !ModelElementCatalog.isModelElement(element)) {
                continue;
            }
            String id = element.getAttribute("id");
            if (id != null && DiNormalization.isNcName(id.trim())) {
                ids.add(id.trim());
            }
        }
        return ids;
    }

    /**
     * Timer branch metadata (MRR-347 live): documentation
     * inside timeDate/timeDuration/timeCycle is XSD-valid
     * (tExpression) but the BPMN converter fails the whole
     * deploy on it; strip documentation/extensionElements
     * children from the deploy copy, the branch text the
     * engine runs stays. Stored XML keeps the note.
     */
    static boolean stripTimerBranchMetadata(
            Document document) {
        boolean changed = false;
        for (Element element : XmlDom.allElements(document)) {
            String local = element.getLocalName();
            if (!java.util.Set.of("timeDate", "timeDuration",
                    "timeCycle").contains(local)
                    || !ModelElementCatalog.isModelElement(element)
                    || ModelElementCatalog.hasExtensionAncestor(element)) {
                continue;
            }
            Node parent = element.getParentNode();
            if (!(parent instanceof Element parentElement)
                    || !"timerEventDefinition".equals(
                            parentElement.getLocalName())) {
                continue;
            }
            for (Element child : XmlDom.children(element,
                    null)) {
                String childNs = child.getNamespaceURI();
                if ((childNs == null || childNs.isBlank()
                        || ModelElementCatalog.BPMN_MODEL_NS.equals(childNs))
                        && java.util.Set.of("documentation",
                                "extensionElements").contains(
                                        child.getLocalName())) {
                    element.removeChild(child);
                    changed = true;
                }
            }
        }
        return changed;
    }

    /**
     * flowable:field wrong element-type CMMN (MRR-349 /
     * IDREF73): the converter rejects field on a
     * PlanItemDefinition that is not task-like (humanTask:
     * field added to unknown element), so strip it from
     * the deploy copy; guard field on cmmn
     * ServiceTask (task + flowable:type java/http/mail/
     * script/send-event, MRR-351) / decisionTask and every
     * BPMN field. Runs after the governing rewrite and
     * conflict checks so a decision field on a wrong-model
     * businessRuleTask still blocks as a conflict instead
     * of being silently stripped first.
     */
    static boolean stripCmmnWrongOwnerFields(
            Document document) {
        if (!"CMMN".equals(ModelElementCatalog.documentKind(document))) {
            return false;
        }
        boolean changed = false;
        for (Element element : XmlDom.allElements(document)) {
            if (!"extensionElements".equals(
                    element.getLocalName())) {
                continue;
            }
            String ns = element.getNamespaceURI();
            if (ns != null && !ns.isBlank()
                    && !ModelElementCatalog.CMMN_MODEL_NS.equals(ns)) {
                continue;
            }
            if (ModelElementCatalog.hasForeignAncestor(element)
                    || ModelElementCatalog.hasExtensionAncestor(element)) {
                continue;
            }
            Node ownerNode = element.getParentNode();
            Element ownerElement = ownerNode instanceof Element
                    oe ? oe : null;
            String owner = ownerElement == null ? null
                    : ownerElement.getLocalName();
            // MRR-351 / IDREF75: converter readFieldExtension
            // chi nhan ServiceTask/DecisionTask/
            // FlowableListener. cmmn:task chi la ServiceTask
            // khi flowable:type (ns cmmn) thuoc tap duoi;
            // plain task/type la/casePage/external-worker va
            // processTask/caseTask giu field thi deploy
            // converter throw. Field trong listener khong
            // phai con truc tiep extensionElements nen giu.
            boolean converterOwner = "decisionTask".equals(owner)
                    || ("task".equals(owner)
                            && java.util.Set.of("java", "http",
                                    "mail", "script",
                                    "send-event").contains(
                                            ownerElement
                                                    .getAttributeNS(
                                                            ModelElementCatalog.FLOWABLE_CMMN_NS,
                                                            "type")));
            if (converterOwner) {
                continue;
            }
            for (Element child : XmlDom.children(element,
                    null)) {
                String childNs = child.getNamespaceURI();
                if ("field".equals(child.getLocalName())
                        && (ModelElementCatalog.FLOWABLE_CMMN_NS.equals(childNs)
                                || ModelElementCatalog.FLOWABLE_BPMN_NS
                                        .equals(childNs))) {
                    element.removeChild(child);
                    changed = true;
                }
            }
        }
        return changed;
    }

    /**
     * Model enum attributes with a string-restriction XSD
     * type (MRR-347 / IDREF71), element-scoped: exact
     * value only, whitespace around it is XSD-invalid.
     */
    static final Map<String, java.util.Set<String>>
            MODEL_ENUM_ATTRIBUTES = Map.of(
                    "gatewayDirection", java.util.Set.of(
                            "Unspecified", "Converging",
                            "Diverging", "Mixed"),
                    "eventGatewayType", java.util.Set.of(
                            "Exclusive", "Parallel"),
                    "associationDirection", java.util.Set.of(
                            "None", "One", "Both"),
                    "itemKind", java.util.Set.of(
                            "Information", "Physical"),
                    "loopType", java.util.Set.of("None",
                            "Standard",
                            "MultiInstanceSequential",
                            "MultiInstanceParallel"),
                    "ordering", java.util.Set.of("Parallel",
                            "Sequential"),
                    "behavior", java.util.Set.of("None", "One",
                            "All", "Complex"),
                    "processType", java.util.Set.of("None",
                            "Public", "Private"),
                    "direction", java.util.Set.of("None",
                            "Forward", "Backward", "Both"),
                    // MRR-359 / IDREF83: MultiplicityEnum
                    // string restriction preserve; Unknown
                    // is XSD-valid (own-decision block in
                    // CaseFileCompiler), Bogus/whitespace
                    // strips to the Unspecified default.
                    "multiplicity", java.util.Set.of(
                            "ZeroOrOne", "ZeroOrMore",
                            "ExactlyOne", "OneOrMore",
                            "Unspecified", "Unknown"));

    static final Map<String, java.util.Set<String>>
            MODEL_ENUM_ELEMENTS = Map.of(
                    "gatewayDirection", java.util.Set.of(
                            "exclusiveGateway",
                            "inclusiveGateway",
                            "parallelGateway", "complexGateway",
                            "eventBasedGateway"),
                    "eventGatewayType", java.util.Set.of(
                            "eventBasedGateway"),
                    "associationDirection", java.util.Set.of(
                            "association"),
                    "itemKind", java.util.Set.of(
                            "itemDefinition"),
                    "loopType", java.util.Set.of(
                            "choreographyTask",
                            "subChoreography",
                            "callChoreography"),
                    "ordering", java.util.Set.of(
                            "adHocSubProcess"),
                    "behavior", java.util.Set.of(
                            "multiInstanceLoopCharacteristics"),
                    "processType", java.util.Set.of("process"),
                    "direction", java.util.Set.of(
                            "relationship"),
                    "multiplicity", java.util.Set.of(
                            "caseFileItem"));

    /**
     * Strip foreign-namespace governing attributes from real
     * model elements (MRR-315 / IDREF47 reopen): the validator
     * and extractor judge only the model/flowable form, but
     * the engine reads the first local-name match, so
     * {@code vendor:processRef="ghost"} before
     * {@code flowable:processRef="child"} validated clean,
     * deployed, then failed start on the ghost — governing
     * depended on DOM order. Vendor attributes are metadata
     * (MRR-314); removing them from the deploy copy makes the
     * judged governing value the one that runs, in either
     * order. Stored XML keeps the vendor metadata.
     */
    static boolean stripForeignGoverningAttributes(
            Document document) {
        boolean changed = false;
        for (Element element : XmlDom.allElements(document)) {
            if (!ModelElementCatalog.isModelElement(element)
                    || ModelElementCatalog.hasExtensionAncestor(element)) {
                continue;
            }
            List<Node> drop = new ArrayList<>();
            var attrs = element.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                Node attr = attrs.item(i);
                String local = attr.getLocalName() == null
                        ? attr.getNodeName() : attr.getLocalName();
                // MRR-337 / IDREF64: a plain-only IDREF in any
                // namespace form is metadata the engine never
                // reads; strip it so DOM order/prefix cannot
                // decide governing.
                boolean plainOnlyForm =
                        ModelElementCatalog.PLAIN_ONLY_IDREF_ATTRIBUTES.contains(local)
                                && attr.getNamespaceURI() != null
                                && !attr.getNamespaceURI().isBlank();
                // MRR-340 / IDREF66: every MODEL-namespace
                // attribute on a model element is XSD-invalid
                // (attributeFormDefault unqualified, anyAttribute
                // ##other), whatever its local name — strip the
                // whole form, not a governing-name list. Plain
                // and flowable forms stay governing guards.
                boolean modelNamespaceForm =
                        ModelElementCatalog.BPMN_MODEL_NS.equals(attr.getNamespaceURI())
                                || ModelElementCatalog.CMMN_MODEL_NS.equals(
                                        attr.getNamespaceURI());
                // MRR-347 / IDREF71: xsi:nil (and a leftover
                // xsi:type) on a model element — no model
                // element is nillable, so nil true or false
                // fails deploy; xsi:schemaLocation and
                // xml:lang stay, vendor xsi:nil inside
                // extensionElements is lax metadata (this
                // loop already skips extension ancestry).
                boolean xsiForm = DiNormalization.XSI_NS.equals(
                        attr.getNamespaceURI())
                        && ("nil".equals(local)
                                || "type".equals(local));
                // MRR-347: model enum attributes whose XSD
                // type is a string restriction keep
                // whiteSpace preserve — " Converging " is
                // invalid, trimming would keep it; strip a
                // non-exact value, the XSD default applies.
                boolean enumForm = (attr.getNamespaceURI()
                        == null
                        || attr.getNamespaceURI().isBlank())
                        && MODEL_ENUM_ATTRIBUTES
                                .containsKey(local)
                        && MODEL_ENUM_ELEMENTS.get(local)
                                .contains(element
                                        .getLocalName())
                        && !MODEL_ENUM_ATTRIBUTES.get(local)
                                .contains(attr.getNodeValue());
                if (xsiForm || enumForm || modelNamespaceForm
                        || (GOVERNING_ATTRIBUTES.contains(local)
                                && (!ModelElementCatalog.isModelAttribute(attr)
                                        || plainOnlyForm))) {
                    drop.add(attr);
                }
            }
            for (Node attr : drop) {
                element.removeAttributeNS(attr.getNamespaceURI(),
                        attr.getLocalName());
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Deploy backstop behind the validators (MRR-327 /
     * IDREF55): an element in the other model's namespace
     * outside extension/vendor metadata cannot run in this
     * document's engine, so deploy rejects it clearly instead
     * of rewriting it into a shape nothing executes.
     */
    static void rejectForeignModelElements(Document document) {
        String documentKind = ModelElementCatalog.documentKind(document);
        if (documentKind == null) {
            return;
        }
        for (Element element : XmlDom.allElements(document)) {
            if (ModelElementCatalog.foreignModelElement(element, documentKind)) {
                throw new EngineException(
                        ErrorCodes.DEPLOY_FAILED, 422,
                        "Element '" + element.getAttribute("id")
                                + "' (" + element.getLocalName()
                                + ") is in the "
                                + ("BPMN".equals(documentKind)
                                        ? "CMMN" : "BPMN")
                                + " namespace and cannot run in a "
                                + documentKind + " model; use the "
                                + documentKind
                                + " element for this step, or "
                                + "remove it before deploying");
            }
        }
    }
}
