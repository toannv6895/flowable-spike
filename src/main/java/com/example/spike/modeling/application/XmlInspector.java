package com.example.spike.modeling.application;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Minimal XML checks for editor-generated documents: well-formedness and the
 * id of the first element with a given local name (BPMN {@code process} /
 * DMN {@code decision}). DOCTYPE is rejected so editor XML cannot smuggle
 * external entities into the parser.
 */
@Component
public class XmlInspector {

    /** Empty when well-formed, otherwise the parser's complaint. */
    public Optional<String> wellFormednessProblem(String xml) {
        try {
            parse(xml);
            return Optional.empty();
        } catch (Exception e) {
            return Optional.of(plainParserMessage(e.getMessage()));
        }
    }

    /**
     * Parser wording a modeller can act on: the DOCTYPE rejection
     * names the declaration to remove instead of the parser feature
     * URI it was configured with.
     */
    private String plainParserMessage(String message) {
        String text = String.valueOf(message);
        if (text.contains("disallow-doctype-decl")
                || text.contains("DOCTYPE is disallowed")) {
            return "DOCTYPE declarations are not allowed in model XML; "
                    + "remove the <!DOCTYPE ...> declaration";
        }
        return text;
    }

    /** Id attribute of the first {@code <localName>} element, if present. */
    public Optional<String> firstElementId(String xml, String localName) {
        try {
            NodeList nodes = parse(xml).getElementsByTagNameNS("*", localName);
            if (nodes.getLength() == 0) {
                return Optional.empty();
            }
            String id = nodes.item(0).getAttributes() == null
                    ? null : nodes.item(0).getAttributes().getNamedItem("id") == null
                    ? null : nodes.item(0).getAttributes().getNamedItem("id").getNodeValue();
            return Optional.ofNullable(id).filter(s -> !s.isBlank());
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /** How many elements carry this local name (any namespace/prefix). */
    public int countElements(String xml, String localName) {
        try {
            return parse(xml).getElementsByTagNameNS("*", localName).getLength();
        } catch (Exception e) {
            return 0;
        }
    }

    public boolean hasElement(String xml, String localName) {
        return countElements(xml, localName) > 0;
    }

    /**
     * Ids (or {@code <no id>}) of {@code applicabilityRule} elements
     * whose parent is not a {@code planningTable}. CMMN places the rule
     * inside the planning table and references it from the discretionary
     * item via {@code applicabilityRuleRefs}; nested inside a
     * {@code discretionaryItem} the converter XSD rejects the model at
     * deploy, so validate names it instead (validate equals deployable).
     */
    public List<String> misplacedApplicabilityRules(String xml) {
        List<String> result = new ArrayList<>();
        try {
            NodeList nodes = parse(xml)
                    .getElementsByTagNameNS("*", "applicabilityRule");
            for (int i = 0; i < nodes.getLength(); i++) {
                if (!isCmmnModelElement(nodes.item(i))) {
                    continue;
                }
                var parent = nodes.item(i).getParentNode();
                String parentName = parent == null ? null
                        : parent.getLocalName();
                if (!"planningTable".equals(parentName)
                        || !isCmmnModelElement(parent)) {
                    var idAttr = nodes.item(i).getAttributes() == null
                            ? null : nodes.item(i).getAttributes()
                                    .getNamedItem("id");
                    result.add(idAttr == null ? "<no id>"
                            : idAttr.getNodeValue());
                }
            }
        } catch (Exception e) {
            return List.of();
        }
        return result;
    }

    /** One discretionary item from the XML planning table. */
    public record CmmnDiscretionaryItem(String definitionRef,
            String applicabilityRule, String parentId) {
    }

    /**
     * Discretionary items declared in CMMN XML planning tables, keyed by
     * definitionRef, with the applicability condition resolved through
     * {@code applicabilityRuleRefs} (CMMN 1.1: the rule lives in the
     * planning table, the item references it). A rule on the planning
     * table itself applies to every item in that table. The editor graph
     * mirrors this in {@code props.applicabilityRule}, but a model saved
     * with the rule only in XML must behave the same at runtime, so the
     * runtime reads both. Parent is the nearest stage/casePlanModel
     * ancestor id. Empty when unparsable.
     */
    public Map<String, CmmnDiscretionaryItem> cmmnDiscretionaryItems(
            String xml) {
        Map<String, CmmnDiscretionaryItem> result = new LinkedHashMap<>();
        if (xml == null || xml.isBlank()) {
            return result;
        }
        try {
            Document document = parse(xml);
            // applicabilityRule id -> condition text.
            Map<String, String> ruleById = new LinkedHashMap<>();
            NodeList rules = document.getElementsByTagNameNS("*",
                    "applicabilityRule");
            for (int i = 0; i < rules.getLength(); i++) {
                var rule = rules.item(i);
                // INT-REV-RUNTIME-4: only a CMMN model rule
                // governs — a vendor applicabilityRule is
                // metadata and must not override the real rule
                // with the same id (reported != real).
                if (!isCmmnModelElement(rule)) {
                    continue;
                }
                String id = attribute(rule, "id");
                String condition = null;
                NodeList children = rule.getChildNodes();
                for (int j = 0; j < children.getLength(); j++) {
                    if ("condition".equals(children.item(j).getLocalName())
                            && isCmmnModelElement(children.item(j))
                            && children.item(j).getTextContent() != null
                            && !children.item(j).getTextContent()
                                    .isBlank()) {
                        condition = children.item(j).getTextContent().trim();
                    }
                }
                if (id != null && condition != null) {
                    ruleById.putIfAbsent(id, condition);
                }
            }
            NodeList items = document.getElementsByTagNameNS("*",
                    "discretionaryItem");
            for (int i = 0; i < items.getLength(); i++) {
                var item = items.item(i);
                // INT-REV-RUNTIME-4: a vendor discretionaryItem
                // created a phantom available item, and a
                // vendor-first item with a ${false} rule hid the
                // real item via putIfAbsent. Same model-element
                // filter as cmmnExternalReferences.
                if (!isCmmnModelElement(item)) {
                    continue;
                }
                String definitionRef = attribute(item, "definitionRef");
                if (definitionRef == null) {
                    continue;
                }
                String condition = firstRuleCondition(
                        attribute(item, "applicabilityRuleRefs"), ruleById);
                // Rule on the enclosing planning table covers its items.
                var ancestor = item.getParentNode();
                String parentId = null;
                while (ancestor != null) {
                    if (condition == null
                            && "planningTable".equals(
                                    ancestor.getLocalName())
                            && isCmmnModelElement(ancestor)) {
                        condition = firstRuleCondition(attribute(ancestor,
                                "applicabilityRuleRefs"), ruleById);
                    }
                    if (parentId == null
                            && ("stage".equals(ancestor.getLocalName())
                                    || "casePlanModel".equals(
                                            ancestor.getLocalName()))
                            && isCmmnModelElement(ancestor)) {
                        parentId = attribute(ancestor, "id");
                    }
                    ancestor = ancestor.getParentNode();
                }
                result.putIfAbsent(definitionRef,
                        new CmmnDiscretionaryItem(definitionRef, condition,
                                parentId));
            }
        } catch (Exception e) {
            return Map.of();
        }
        return result;
    }

    private String firstRuleCondition(String refs,
            Map<String, String> ruleById) {
        if (refs == null) {
            return null;
        }
        for (String ref : refs.trim().split("\\s+")) {
            String condition = ruleById.get(ref);
            if (condition != null) {
                return condition;
            }
        }
        return null;
    }

    /** One external reference from a CMMN task element in XML. */
    public record CmmnExternalReference(String nodeId, String kind,
            String reference) {
    }

    /**
     * Process/case/decision references carried by CMMN XML task elements
     * ({@code flowable:processRef} and friends), so validate checks the
     * XML truth even when the editor graph props are empty. Kind is
     * {@code process}, {@code case}, {@code decision} or
     * {@code decisionService} (the {@code sr:reference}
     * {@code decisionServiceKey} the deploy compiler turns into the
     * decision-service delegate).
     */
    public List<CmmnExternalReference> cmmnExternalReferences(String xml) {
        List<CmmnExternalReference> result = new ArrayList<>();
        if (xml == null || xml.isBlank()) {
            return result;
        }
        Map<String, String[]> fieldsByElement = Map.of(
                "processTask", new String[]{"process", "processRef",
                        "processKey", "processDefinitionKey",
                        "calledElement"},
                "caseTask", new String[]{"case", "caseRef", "caseKey",
                        "caseDefinitionKey", "calledElement"},
                "decisionTask", new String[]{"decision", "decisionRef",
                        "decisionKey", "decisionTableKey",
                        "decisionTableReferenceKey"});
        try {
            NodeList all = parse(xml).getElementsByTagNameNS("*", "*");
            for (int i = 0; i < all.getLength(); i++) {
                var element = all.item(i);
                String[] fields = fieldsByElement.get(
                        element.getLocalName());
                // Only a real CMMN model task governs: a vendor /
                // lookalike / extension-nested task element is
                // metadata (IDREF47/51), its ghost reference must
                // not block deploy.
                if (fields != null && isCmmnModelElement(element)
                        && "decisionTask".equals(
                                element.getLocalName())) {
                    // INT-REV-RUNTIME-1 reopen: one governing
                    // extractor — decisionRef resolves through
                    // the <decision externalRef> declaration and
                    // a decisionRefExpression child governs, so
                    // runtime ensure/pre-check judge the key the
                    // engine runs, not the first attribute.
                    String governing = ModelTypeTaskCompiler
                            .decisionReference(
                                    (org.w3c.dom.Element) element)
                            .governingTableKey();
                    if (governing != null) {
                        result.add(new CmmnExternalReference(
                                attribute(element, "id"), "decision",
                                governing));
                    }
                } else if (fields != null
                        && isCmmnModelElement(element)) {
                    for (int j = 1; j < fields.length; j++) {
                        String reference = attribute(element, fields[j]);
                        if (reference != null) {
                            result.add(new CmmnExternalReference(
                                    attribute(element, "id"), fields[0],
                                    reference.trim()));
                            break;
                        }
                    }
                }
                if ("reference".equals(element.getLocalName())
                        && isServiceRegistryReference(element)
                        && srReferenceOwnerIsModel(element)) {
                    String serviceKey = attribute(element,
                            "decisionServiceKey");
                    if (serviceKey != null && !serviceKey.isBlank()) {
                        result.add(new CmmnExternalReference(
                                ownerTaskId(element), "decisionService",
                                serviceKey.trim()));
                    }
                }
            }
        } catch (Exception e) {
            return List.of();
        }
        return result;
    }

    /**
     * An sr:reference counts only under a model task's own
     * extensionElements — that is where the editor/compiler put
     * it, so it must not be blanket-filtered as extension
     * metadata. One nested in vendor/foreign metadata is
     * metadata itself (IDREF47/51), not a governing reference.
     */
    private boolean srReferenceOwnerIsModel(org.w3c.dom.Node element) {
        var extensions = element.getParentNode();
        if (extensions == null
                || !"extensionElements".equals(extensions.getLocalName())) {
            return false;
        }
        String ns = extensions.getNamespaceURI();
        if (ns != null && !ns.isBlank()
                && !ModelTypeTaskCompiler.CMMN_MODEL_NS.equals(ns)
                && !"http://flowable.org/cmmn".equals(ns)) {
            return false;
        }
        var owner = extensions.getParentNode();
        return owner != null && isCmmnModelElement(owner);
    }

    /** sr:reference, mirroring ModelTypeTaskCompiler's recognition. */
    private boolean isServiceRegistryReference(
            org.w3c.dom.Node element) {
        String prefix = element.getPrefix();
        String namespace = element.getNamespaceURI();
        return "sr".equals(prefix) || (namespace != null
                && (namespace.endsWith("/sr")
                        || namespace.endsWith(":sr")
                        || namespace.endsWith("/service-registry")));
    }

    /** Id of the task element owning an extensionElements child. */
    private String ownerTaskId(org.w3c.dom.Node element) {
        var extensions = element.getParentNode();
        var owner = extensions == null ? null : extensions.getParentNode();
        return owner == null ? null : attribute(owner, "id");
    }

    /**
     * Attributes of every element with this local name, in document order
     * (e.g. {@code adHocSubProcess} ordering/cancelRemainingInstances or
     * {@code standardLoopCharacteristics} testBefore/loopMaximum). Empty
     * when the XML does not parse; well-formedness is reported separately.
     */
    public List<Map<String, String>> elementAttributes(String xml, String localName) {
        List<Map<String, String>> result = new ArrayList<>();
        try {
            NodeList nodes = parse(xml).getElementsByTagNameNS("*", localName);
            for (int i = 0; i < nodes.getLength(); i++) {
                Map<String, String> attributes = new LinkedHashMap<>();
                var attrs = nodes.item(i).getAttributes();
                if (attrs != null) {
                    for (int j = 0; j < attrs.getLength(); j++) {
                        var attr = attrs.item(j);
                        attributes.put(attr.getNodeName(), attr.getNodeValue());
                    }
                }
                result.add(attributes);
            }
        } catch (Exception e) {
            return List.of();
        }
        return result;
    }

    /** Text of the first child element with this local name, if any. */
    public Optional<String> firstChildText(String xml, String parentLocalName,
                                           String childLocalName) {
        try {
            NodeList parents = parse(xml).getElementsByTagNameNS("*", parentLocalName);
            for (int i = 0; i < parents.getLength(); i++) {
                NodeList children = parents.item(i).getChildNodes();
                for (int j = 0; j < children.getLength(); j++) {
                    var child = children.item(j);
                    if (childLocalName.equals(child.getLocalName())
                            && child.getTextContent() != null
                            && !child.getTextContent().isBlank()) {
                        return Optional.of(child.getTextContent().trim());
                    }
                }
            }
        } catch (Exception e) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    /**
     * Text of every {@code <childLocalName>} element keyed by its parent
     * element id (e.g. sequenceFlow id -> conditionExpression text, timer
     * event id -> timeDuration text). Parents without an id use
     * {@code <no id>}. Empty when the XML does not parse.
     */
    public Map<String, String> childTextsByParentId(String xml,
            String childLocalName) {
        Map<String, String> result = new LinkedHashMap<>();
        try {
            NodeList nodes = parse(xml)
                    .getElementsByTagNameNS("*", childLocalName);
            for (int i = 0; i < nodes.getLength(); i++) {
                var node = nodes.item(i);
                // MRR-355 / IDREF79: expression text is the
                // direct text only; documentation/
                // extensionElements metadata children of a
                // mixed-content expression are not part of
                // it (compiler strips them at deploy).
                String text = node instanceof org.w3c.dom.Element el
                        ? XmlDom.directText(el)
                        : node.getTextContent();
                if (text == null || text.isBlank()) {
                    continue;
                }
                var parent = node.getParentNode();
                var idAttr = parent == null || parent.getAttributes() == null
                        ? null : parent.getAttributes().getNamedItem("id");
                // Timer definitions nest one level deeper
                // (boundaryEvent > timerEventDefinition > timeDuration):
                // walk up to the nearest ancestor carrying an id.
                var ancestor = parent;
                while (idAttr == null && ancestor != null
                        && ancestor.getParentNode() != null
                        && ancestor.getParentNode().getAttributes() != null) {
                    ancestor = ancestor.getParentNode();
                    idAttr = ancestor.getAttributes().getNamedItem("id");
                }
                result.put(idAttr == null ? "<no id>" : idAttr.getNodeValue(),
                        text.trim());
            }
        } catch (Exception e) {
            return Map.of();
        }
        return result;
    }

    /** CMMN plan-item definition element local names (editor node types). */
    private static final Set<String> CMMN_DEFINITION_ELEMENTS = Set.of(
            "stage", "planFragment", "humanTask", "task", "processTask",
            "caseTask", "decisionTask", "milestone", "userEventListener",
            "timerEventListener", "eventListener", "caseFileItem",
            // Literal task/listener element names some tools emit instead
            // of cmmn:task + flowable:type / cmmn:eventListener + attrs.
            "serviceTask", "scriptTask", "httpTask", "auditTask",
            "signalEventListener", "variableEventListener",
            "genericEventListener");

    /**
     * True for an element the CMMN document itself runs: exact
     * CMMN model namespace (or none), outside extensionElements
     * and any foreign/other-model subtree (MRR-324/327,
     * IDREF51/55). The graph/XML scanner previously matched
     * local names only, so a vendor/lookalike decisionTask with
     * an id inside extensionElements was counted as a plan
     * item missing from the editor and blocked deploy, while
     * the BPMN scanner already judged it metadata.
     */
    private static boolean isCmmnModelElement(
            org.w3c.dom.Node element) {
        return isModelElement(element,
                ModelTypeTaskCompiler.CMMN_MODEL_NS);
    }

    /** As above for the BPMN model namespace. */
    private static boolean isBpmnModelElement(
            org.w3c.dom.Node element) {
        return isModelElement(element,
                ModelTypeTaskCompiler.BPMN_MODEL_NS);
    }

    private static boolean isModelElement(
            org.w3c.dom.Node element, String modelNs) {
        String ns = element.getNamespaceURI();
        if (ns != null && !ns.isBlank() && !modelNs.equals(ns)) {
            return false;
        }
        var parent = element.getParentNode();
        while (parent instanceof org.w3c.dom.Element ancestor) {
            String ancestorNs = ancestor.getNamespaceURI();
            if ("extensionElements".equals(
                    ancestor.getLocalName())) {
                return false;
            }
            if (ancestorNs != null && !ancestorNs.isBlank()
                    && !ModelTypeTaskCompiler.BPMN_MODEL_NS
                            .equals(ancestorNs)
                    && !ModelTypeTaskCompiler.CMMN_MODEL_NS
                            .equals(ancestorNs)
                    && !"http://flowable.org/bpmn"
                            .equals(ancestorNs)
                    && !"http://flowable.org/cmmn"
                            .equals(ancestorNs)) {
                return false;
            }
            // Nested inside the other model's element: that
            // container is itself blocked as wrong-model
            // (MRR-327); its children are not this document's
            // steps either.
            if (ancestorNs != null && !ancestorNs.isBlank()
                    && !modelNs.equals(ancestorNs)
                    && (ModelTypeTaskCompiler.BPMN_MODEL_NS
                                    .equals(ancestorNs)
                            || ModelTypeTaskCompiler.CMMN_MODEL_NS
                                    .equals(ancestorNs))) {
                return false;
            }
            parent = ancestor.getParentNode();
        }
        return true;
    }

    /** One CMMN plan-item definition: name + normalised editor node type. */
    public record CmmnDefinition(String name, String type) {
    }

    /**
     * Plan-item definitions in a CMMN document: element id -> name
     * attribute (empty string when unnamed) and normalised node type
     * (lower-case letters only, e.g. {@code humantask}). The type mirrors
     * the editor's XML mapping: {@code cmmn:task} refines by
     * {@code flowable:type} (java/script/http, audit marker in the
     * extension reference) and {@code cmmn:eventListener} by its
     * signal/variable attributes. Empty when unparsable;
     * well-formedness is reported separately.
     */
    public Map<String, CmmnDefinition> cmmnPlanItemDefinitions(String xml) {
        Map<String, CmmnDefinition> definitions = new LinkedHashMap<>();
        try {
            NodeList all = parse(xml).getElementsByTagNameNS("*", "*");
            for (int i = 0; i < all.getLength(); i++) {
                var element = all.item(i);
                if (!CMMN_DEFINITION_ELEMENTS.contains(element.getLocalName())
                        || !isCmmnModelElement(element)
                        || element.getAttributes() == null) {
                    continue;
                }
                var id = element.getAttributes().getNamedItem("id");
                if (id == null || id.getNodeValue().isBlank()) {
                    continue;
                }
                var name = element.getAttributes().getNamedItem("name");
                definitions.putIfAbsent(id.getNodeValue(), new CmmnDefinition(
                        name == null ? "" : name.getNodeValue(),
                        cmmnDefinitionType(element)));
            }
        } catch (Exception e) {
            return Map.of();
        }
        return definitions;
    }

    /**
     * One CMMN sentry as editor relations: source/target are plan-item
     * definition ids (the editor node ids), resolved through planItem
     * definitionRef / sr:reference extension attributes. A source or
     * target that cannot be resolved keeps its raw reference so the
     * validator can report the dangling IDREF instead of dropping it.
     */
    /** One on-part: resolved source definition id + standardEvent. */
    public record CmmnOnPart(String sourceId, String standardEvent) {
    }

    public record CmmnSentry(String id, List<String> sources,
                             List<String> entryTargets,
                             List<String> exitTargets, boolean hasIfPart,
                             List<String> rawSourceRefs,
                             List<CmmnOnPart> onParts) {
    }

    /** All sentries in a CMMN document; empty when unparsable. */
    public List<CmmnSentry> cmmnSentries(String xml) {
        List<CmmnSentry> result = new ArrayList<>();
        try {
            Document document = parse(xml);
            // planItem/discretionaryItem id -> definitionRef (node id).
            Map<String, String> definitionByItem = new LinkedHashMap<>();
            NodeList all = document.getElementsByTagNameNS("*", "*");
            for (int i = 0; i < all.getLength(); i++) {
                var element = all.item(i);
                if (("planItem".equals(element.getLocalName())
                        || "discretionaryItem".equals(element.getLocalName()))
                        && isCmmnModelElement(element)
                        && attribute(element, "id") != null
                        && attribute(element, "definitionRef") != null) {
                    definitionByItem.put(attribute(element, "id"),
                            attribute(element, "definitionRef"));
                }
            }
            // sentry id -> targets from entry/exit criteria on plan items.
            Map<String, List<String>> entryTargets = new LinkedHashMap<>();
            Map<String, List<String>> exitTargets = new LinkedHashMap<>();
            for (int i = 0; i < all.getLength(); i++) {
                var element = all.item(i);
                String local = element.getLocalName();
                if ((!"entryCriterion".equals(local)
                        && !"exitCriterion".equals(local))
                        || !isCmmnModelElement(element)) {
                    continue;
                }
                String sentryRef = attribute(element, "sentryRef");
                var parent = element.getParentNode();
                String target = parent == null ? null
                        : definitionByItem.getOrDefault(
                                attribute(parent, "id"),
                                attribute(parent, "definitionRef"));
                if (sentryRef != null && target != null) {
                    ("entryCriterion".equals(local)
                            ? entryTargets : exitTargets)
                            .computeIfAbsent(sentryRef,
                                    k -> new ArrayList<>()).add(target);
                }
            }
            NodeList sentries = document.getElementsByTagNameNS("*", "sentry");
            for (int i = 0; i < sentries.getLength(); i++) {
                var sentry = sentries.item(i);
                if (!isCmmnModelElement(sentry)) {
                    continue;
                }
                String id = attribute(sentry, "id");
                List<String> sources = new ArrayList<>();
                List<String> rawSourceRefs = new ArrayList<>();
                List<CmmnOnPart> onParts = new ArrayList<>();
                boolean hasIfPart = false;
                String srSource = null;
                String srTarget = null;
                NodeList descendants = sentry.getChildNodes();
                for (int j = 0; j < descendants.getLength(); j++) {
                    var child = descendants.item(j);
                    String local = child.getLocalName();
                    if (("planItemOnPart".equals(local)
                            || "caseFileItemOnPart".equals(local))
                            && isCmmnModelElement(child)) {
                        String ref = attribute(child, "sourceRef");
                        if (ref != null) {
                            rawSourceRefs.add(ref);
                            String sourceId =
                                    definitionByItem.getOrDefault(ref, ref);
                            sources.add(sourceId);
                            String standardEvent = null;
                            NodeList onPartChildren = child.getChildNodes();
                            for (int k = 0; k < onPartChildren.getLength(); k++) {
                                if ("standardEvent".equals(
                                        onPartChildren.item(k).getLocalName())) {
                                    standardEvent = onPartChildren.item(k)
                                            .getTextContent().trim();
                                }
                            }
                            onParts.add(new CmmnOnPart(sourceId, standardEvent));
                        }
                    } else if ("ifPart".equals(local)) {
                        hasIfPart = true;
                    } else if ("extensionElements".equals(local)) {
                        NodeList refs = child.getChildNodes();
                        for (int k = 0; k < refs.getLength(); k++) {
                            srSource = firstNonNull(srSource,
                                    attribute(refs.item(k), "sentrySourceId"));
                            srTarget = firstNonNull(srTarget,
                                    attribute(refs.item(k), "sentryTargetId"));
                        }
                    }
                }
                if (sources.isEmpty() && srSource != null) {
                    sources.add(srSource);
                }
                List<String> entries = new ArrayList<>(
                        entryTargets.getOrDefault(id, List.of()));
                List<String> exits = new ArrayList<>(
                        exitTargets.getOrDefault(id, List.of()));
                if (entries.isEmpty() && exits.isEmpty() && srTarget != null) {
                    entries.add(srTarget);
                }
                result.add(new CmmnSentry(id, sources, entries, exits,
                        hasIfPart, rawSourceRefs, onParts));
            }
        } catch (Exception e) {
            return List.of();
        }
        return result;
    }

    /** Every element id in the document (IDREF targets). */
    public Set<String> elementIds(String xml) {
        Set<String> ids = new java.util.LinkedHashSet<>();
        try {
            NodeList all = parse(xml).getElementsByTagNameNS("*", "*");
            for (int i = 0; i < all.getLength(); i++) {
                String id = attribute(all.item(i), "id");
                if (id != null) {
                    ids.add(id);
                }
            }
        } catch (Exception e) {
            return Set.of();
        }
        return ids;
    }

    /**
     * Ids of model elements with one of the given local names
     * in a document of {@code documentKind} ("BPMN"/"CMMN"):
     * vendor/lookalike/extension metadata sharing a local name
     * is not a flow element or sentry of this document
     * (MRR-324 / IDREF51).
     */
    public Set<String> elementIdsByLocalNameInModel(String xml,
            String documentKind, String... localNames) {
        Set<String> wanted = Set.of(localNames);
        Set<String> ids = new java.util.LinkedHashSet<>();
        try {
            NodeList all = parse(xml).getElementsByTagNameNS("*", "*");
            for (int i = 0; i < all.getLength(); i++) {
                var element = all.item(i);
                boolean model = "CMMN".equals(documentKind)
                        ? isCmmnModelElement(element)
                        : isBpmnModelElement(element);
                if (!wanted.contains(element.getLocalName())
                        || !model) {
                    continue;
                }
                String id = attribute(element, "id");
                if (id != null) {
                    ids.add(id);
                }
            }
        } catch (Exception e) {
            return Set.of();
        }
        return ids;
    }

    /** Element ids occurring more than once (XML id uniqueness). */
    public List<String> duplicateElementIds(String xml) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        try {
            var document = parse(xml);
            NodeList all = document.getElementsByTagNameNS("*", "*");
            for (int i = 0; i < all.getLength(); i++) {
                // MRR-358 / IDREF82: the definitions root id
                // is metadata the compiler strips when it
                // duplicates another id (MRR-356 allow), so
                // it never counts as a duplicate; duplicates
                // among other elements still block.
                if (all.item(i) == document.getDocumentElement()
                        && "definitions".equals(
                                all.item(i).getLocalName())) {
                    continue;
                }
                String id = attribute(all.item(i), "id");
                if (id != null && !id.isBlank()) {
                    counts.merge(id, 1, Integer::sum);
                }
            }
        } catch (Exception e) {
            return List.of();
        }
        return counts.entrySet().stream()
                .filter(entry -> entry.getValue() > 1)
                .map(Map.Entry::getKey).toList();
    }

    /** One planItem/discretionaryItem reference to its definition. */
    public record CmmnPlanItemRef(String id, String definitionRef,
            String kind) {
    }

    /** All planItem/discretionaryItem definition references. */
    public List<CmmnPlanItemRef> cmmnPlanItemRefs(String xml) {
        List<CmmnPlanItemRef> result = new ArrayList<>();
        try {
            NodeList all = parse(xml).getElementsByTagNameNS("*", "*");
            for (int i = 0; i < all.getLength(); i++) {
                var element = all.item(i);
                if (("planItem".equals(element.getLocalName())
                        || "discretionaryItem".equals(element.getLocalName()))
                        && isCmmnModelElement(element)) {
                    result.add(new CmmnPlanItemRef(
                            attribute(element, "id"),
                            attribute(element, "definitionRef"),
                            element.getLocalName()));
                }
            }
        } catch (Exception e) {
            return List.of();
        }
        return result;
    }

    /** One entry/exit criterion reference to its sentry. */
    public record CmmnCriterionRef(String id, String sentryRef) {
    }

    /** All entry/exit criterion sentry references. */
    public List<CmmnCriterionRef> cmmnCriterionRefs(String xml) {
        List<CmmnCriterionRef> result = new ArrayList<>();
        try {
            NodeList all = parse(xml).getElementsByTagNameNS("*", "*");
            for (int i = 0; i < all.getLength(); i++) {
                var element = all.item(i);
                if (("entryCriterion".equals(element.getLocalName())
                        || "exitCriterion".equals(element.getLocalName()))
                        && isCmmnModelElement(element)) {
                    result.add(new CmmnCriterionRef(
                            attribute(element, "id"),
                            attribute(element, "sentryRef")));
                }
            }
        } catch (Exception e) {
            return List.of();
        }
        return result;
    }

    private static String firstNonNull(String a, String b) {
        return a != null ? a : b;
    }

    private String cmmnDefinitionType(org.w3c.dom.Node element) {
        String local = element.getLocalName();
        switch (local) {
            case "task": {
                String flowableType = attribute(element, "type");
                if ("java".equals(flowableType)) {
                    return hasDescendantAttribute(element, "auditTask", "true")
                            ? "audittask" : "servicetask";
                }
                if ("script".equals(flowableType)) {
                    return "scripttask";
                }
                if ("http".equals(flowableType)) {
                    return "httptask";
                }
                return "task";
            }
            case "eventListener":
                if (attribute(element, "signalRef") != null) {
                    return "signaleventlistener";
                }
                if (attribute(element, "variableName") != null) {
                    return "variableeventlistener";
                }
                return "genericeventlistener";
            case "timerEventListener":
                return "timerevent";
            default:
                return local.toLowerCase(java.util.Locale.ROOT);
        }
    }

    /**
     * Attribute value by local name in a governing namespace
     * only — plain, exact OMG model, or flowable (MRR-331 /
     * IDREF59): the scanner previously read every namespace
     * first-wins, so {@code aaa:definitionRef="t1"} (vendor
     * namespace, sorts before the plain form in DOM order)
     * hid {@code definitionRef="ghost"} from validate while
     * the compiler stripped the vendor form from the deploy
     * copy and the engine ran the ghost — and the reverse
     * blocked a valid model. Namespace is attribute identity
     * (MRR-319/325), for governing IDREFs (id, definitionRef,
     * sentryRef, sourceRef) and for the editor forms read
     * here alike (flowable:type, plain signalRef /
     * sentrySourceId on sr:reference). A vendor-only form is
     * metadata: the attribute is missing, exactly as the
     * compiler and engine judge it.
     */
    private String attribute(org.w3c.dom.Node element, String localName) {
        var attrs = element.getAttributes();
        if (attrs == null) {
            return null;
        }
        for (int i = 0; i < attrs.getLength(); i++) {
            var attr = attrs.item(i);
            String name = attr.getLocalName() != null
                    ? attr.getLocalName() : attr.getNodeName();
            // MRR-337 / IDREF64: plain-only IDREFs govern only
            // in plain form (one set with the compiler strip);
            // a flowable/model form is metadata, never
            // first-wins over the plain governing value.
            boolean governing =
                    ModelTypeTaskCompiler.PLAIN_ONLY_IDREF_ATTRIBUTES
                            .contains(localName)
                            ? attr.getNamespaceURI() == null
                                    || attr.getNamespaceURI().isBlank()
                            : isGoverningAttribute(attr);
            if (localName.equals(name) && governing
                    && !attr.getNodeValue().isBlank()) {
                return attr.getNodeValue();
            }
        }
        return null;
    }

    /**
     * Plain/flowable attribute form the engines read
     * (MRR-340 / IDREF66): a MODEL-namespace form is
     * XSD-invalid metadata (attributeFormDefault
     * unqualified), never governing — same rule as the
     * compiler strip, one governing-form definition.
     */
    private static boolean isGoverningAttribute(
            org.w3c.dom.Node attr) {
        String ns = attr.getNamespaceURI();
        return ns == null || ns.isBlank()
                || "http://flowable.org/bpmn".equals(ns)
                || "http://flowable.org/cmmn".equals(ns);
    }

    private boolean hasDescendantAttribute(org.w3c.dom.Node element,
            String localName, String value) {
        var children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            var child = children.item(i);
            if (value.equals(attribute(child, localName))
                    || hasDescendantAttribute(child, localName, value)) {
                return true;
            }
        }
        return false;
    }

    private Document parse(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    }
}
