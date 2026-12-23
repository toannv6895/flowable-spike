package com.example.spike.cmmn.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import com.example.spike.engineshared.api.JsonNodes;
import com.example.spike.engineshared.api.XmlDom;
import com.example.spike.engineshared.api.XmlInspector;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.SlaReferenceSyntax;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.ModelElementCatalog;
import static com.example.spike.cmmn.application.CmmnValidationContext.OCCUR_ONLY_TYPES;
import static com.example.spike.cmmn.application.CmmnValidationContext.EVENT_OCCUR;
import static com.example.spike.cmmn.application.CmmnValidationContext.KIND_ENTRY;
import static com.example.spike.cmmn.application.CmmnValidationContext.KIND_EXIT;
import static com.example.spike.cmmn.application.CmmnValidationContext.normalizedType;
import static com.example.spike.cmmn.application.CmmnValidationContext.propsText;

/**
 * XML structure, reference, sentry and content-agreement rules (registry phase {@code xml}).
 * Method bodies moved verbatim from {@code CmmnValidator} (step 7f);
 * execution order lives only in the {@code CmmnValidator} rule
 * registry — never sort or regroup rules by phase.
 */
final class CmmnXmlRules {

    private CmmnXmlRules() {
    }

    /**
     * First XML registry rule (old {@code validateXml} head):
     * blank XML disables every XML rule; otherwise well-formedness,
     * schema dry-run and case-id agreement, in that order.
     */
    static void validateXmlHead(CmmnValidationContext ctx) {
        String key = ctx.key;
        String xml = ctx.xml;
        List<ValidationProblem> problems = ctx.problems;
        XmlInspector xmlInspector = ctx.xmlInspector;
        CmmnXmlSchemaChecker schemaChecker = ctx.schemaChecker;
        if (xml == null || xml.isBlank()) {
            return;
        }
        ctx.xmlActive = true;
        var wellFormedness = xmlInspector.wellFormednessProblem(xml);
        wellFormedness.ifPresent(message -> problems.add(
                ValidationProblem.error(ProblemIds.XML_NOT_WELL_FORMED,
                        "XML is not well-formed: " + message)));
        // Schema dry-run (validate ⇔ deployable): well-formed XML that
        // breaks the CMMN XSD fails at deploy, so Validate names it
        // here with line/column instead of reporting valid.
        if (wellFormedness.isEmpty()) {
            schemaChecker.schemaProblem(xml).ifPresent(message -> problems.add(
                    ValidationProblem.error(
                            ProblemIds.CMMN_XML_SCHEMA_INVALID, message)));
        }
        if (key != null) {
            var caseId = xmlInspector.firstElementId(xml, "case");
            if (caseId.isEmpty() || !caseId.get().equals(key)) {
                problems.add(ValidationProblem.error(ProblemIds.XML_ID_MISMATCH,
                        "CMMN case id '" + caseId.orElse("<none>")
                                + "' differs from key '" + key + "'"));
            }
        }
    }

    /**
     * XML reference integrity (validate ⇔ deployable): duplicate element
     * ids, a planItem/discretionaryItem whose definitionRef points at no
     * plan item definition, and an entry/exit criterion whose sentryRef
     * points at no sentry all fail at deploy (422, or 500 when the
     * reference resolves to the wrong element type, e.g. the
     * casePlanModel), so validate names the reference here instead.
     * Existence alone is not enough: the target element type must match
     * what the reference means in CMMN.
     */
    static void validateXmlReferences(CmmnValidationContext ctx) {
        if (!ctx.xmlActive) {
            return;
        }
        String tenantId = ctx.tenantId;
        String ownKey = ctx.key;
        String xml = ctx.xml;
        List<ValidationProblem> problems = ctx.problems;
        XmlInspector xmlInspector = ctx.xmlInspector;
        CmmnReferenceChecker referenceChecker = ctx.referenceChecker;
        // External process/case/decision references in the XML itself:
        // the same dangling-reference error as the editor graph check
        // (identical message, so dedup merges the two), covering models
        // whose props are empty but whose XML points nowhere in this
        // tenant (wave1b runtime-2).
        var externalRefs = xmlInspector.cmmnExternalReferences(xml);
        // A decision task referencing both a decision table and a
        // decision service is reported as a reference conflict by
        // the graph and sr:reference checks; here the set only
        // suppresses the plain decision check for that node.
        Set<String> bothDecisionNodes = new HashSet<>();
        for (var ref : externalRefs) {
            if ("decisionService".equals(ref.kind())
                    && externalRefs.stream().anyMatch(other ->
                            "decision".equals(other.kind())
                            && java.util.Objects.equals(other.nodeId(),
                                    ref.nodeId()))) {
                bothDecisionNodes.add(ref.nodeId());
            }
        }
        for (var ref : externalRefs) {
            String nodeId = ref.nodeId() == null ? "<no id>"
                    : ref.nodeId();
            if ("decisionService".equals(ref.kind())) {
                if (!bothDecisionNodes.contains(ref.nodeId())) {
                    CmmnNodeReferenceRules.checkDecisionService(ctx, tenantId, nodeId,
                            ref.reference(), problems);
                }
                continue;
            }
            if ("decision".equals(ref.kind())
                    && bothDecisionNodes.contains(ref.nodeId())) {
                continue;
            }
            String notFoundId = switch (ref.kind()) {
                case "process" ->
                    ProblemIds.CMMN_PROCESS_REFERENCE_NOT_FOUND;
                case "case" -> ProblemIds.CMMN_CASE_REFERENCE_NOT_FOUND;
                default -> ProblemIds.CMMN_DECISION_REFERENCE_NOT_FOUND;
            };
            CmmnNodeReferenceRules.ReferenceLookup lookup = switch (ref.kind()) {
                case "process" -> referenceChecker::processExists;
                case "case" -> referenceChecker::caseExists;
                default -> referenceChecker::decisionExists;
            };
            String notDeployedId = switch (ref.kind()) {
                case "process" ->
                    ProblemIds.CMMN_PROCESS_REFERENCE_NOT_DEPLOYED;
                case "case" -> ProblemIds.CMMN_CASE_REFERENCE_NOT_DEPLOYED;
                default -> ProblemIds.CMMN_DECISION_REFERENCE_NOT_DEPLOYED;
            };
            CmmnNodeReferenceRules.ReferenceLookup deployedLookup = switch (ref.kind()) {
                case "process" -> referenceChecker::processDeployed;
                case "case" -> referenceChecker::caseDeployed;
                default -> referenceChecker::decisionDeployed;
            };
            CmmnNodeReferenceRules.checkExists(ctx, tenantId, nodeId,
                    ref.kind(), ref.reference(), notFoundId, notDeployedId,
                    lookup, deployedLookup,
                    "case".equals(ref.kind()) ? ownKey : null, problems);
        }
        for (String duplicate : xmlInspector.duplicateElementIds(xml)) {
            problems.add(ValidationProblem.error(
                    ProblemIds.CMMN_XML_ID_DUPLICATE,
                    "Element id '" + duplicate + "' is used more than once "
                            + "in the XML; ids must be unique before "
                            + "deploying"));
        }
        Set<String> elementIds = xmlInspector.elementIds(xml);
        if (elementIds.isEmpty()) {
            return; // unparsable XML: reported as not well-formed already
        }
        var definitions = xmlInspector.cmmnPlanItemDefinitions(xml);
        for (var ref : xmlInspector.cmmnPlanItemRefs(xml)) {
            String item = ref.id() == null ? "<no id>" : ref.id();
            if (ref.definitionRef() == null
                    || ref.definitionRef().isBlank()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_DEFINITION_REF_UNKNOWN,
                        "Plan item '" + item + "' has no definitionRef; "
                                + "it does not point at a plan item "
                                + "definition"));
                continue;
            }
            var target = definitions.get(ref.definitionRef());
            // A plan fragment groups discretionary items; it is not a
            // plan item definition a planItem can run, and a case file
            // item is data, not work. Anything else that exists but is
            // not a definition (planItem, sentry, casePlanModel, ...)
            // fails the same way at deploy.
            boolean wrongType = target == null
                    || "casefileitem".equals(target.type())
                    || ("planfragment".equals(target.type())
                            && !"discretionaryItem".equals(ref.kind()));
            if (wrongType) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_DEFINITION_REF_UNKNOWN,
                        "Plan item '" + item + "' definitionRef '"
                                + ref.definitionRef() + "' is not a plan "
                                + "item definition in the model; fix the "
                                + "reference before deploying"));
            }
        }
        for (String ruleId : xmlInspector.misplacedApplicabilityRules(xml)) {
            problems.add(ValidationProblem.error(
                    ProblemIds.CMMN_APPLICABILITY_RULE_MISPLACED,
                    "Applicability rule '" + ruleId + "' is not inside a "
                            + "planning table; move it into the planning "
                            + "table and reference it from the "
                            + "discretionary item (applicabilityRuleRefs) "
                            + "before deploying"));
        }
        Set<String> sentryIds =
                xmlInspector.elementIdsByLocalNameInModel(xml, "CMMN", "sentry");
        for (var ref : xmlInspector.cmmnCriterionRefs(xml)) {
            String criterion = ref.id() == null ? "<no id>" : ref.id();
            if (ref.sentryRef() == null || ref.sentryRef().isBlank()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_SENTRY_REF_UNKNOWN,
                        "Criterion '" + criterion + "' has no sentryRef; "
                                + "it does not point at a sentry"));
            } else if (!sentryIds.contains(ref.sentryRef())) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_SENTRY_REF_UNKNOWN,
                        "Criterion '" + criterion + "' sentryRef '"
                                + ref.sentryRef() + "' is not a sentry in "
                                + "the model; fix the reference before "
                                + "deploying"));
            }
        }
    }

    /**
     * XML {@code sla:reference} integrity (F-5-11): the graph check
     * ({@code CmmnNodeReferenceRules}) only sees {@code slaKey} in
     * node props, but the runtime ({@code SlaCmmnEventListener})
     * reads the reference from the XML — a ghost key present only
     * in the XML validated clean, deployed, then failed case start
     * (validate ⇔ deployable, §7.1). Existence is therefore checked
     * in the XML too, at exactly the three positions the runtime
     * reads — {@code case}, {@code stage} and {@code humanTask}
     * extensionElements — recognised by the one shared rule
     * ({@link SlaReferenceSyntax}). A reference anywhere else
     * (milestone, sentry, planFragment, casePlanModel, outside
     * extensionElements) is never read and must not block a model
     * that runs; scanning every element like BPMN would over-block.
     *
     * <p>Stage/humanTask nodes also agree graph↔XML (presence and
     * value over every occurrence, so a duplicate ghost cannot hide
     * behind an existing key the runtime's first-wins read would
     * pick). Case-level is existence only: the graph has no
     * case-level SLA field, so a presence mismatch would kill the
     * legitimate XML-only authoring path (decision D-2 still open).
     * XML-only definitions (no editor nodes) get existence only.
     * Seed policy is the checker's existing one (MATERIALISE when
     * Spring-wired); lookups are deduped per key so N occurrences
     * do not mean N materialising port calls. Version pins are not
     * judged here (F-5-10, separate carry-over).
     */
    static void validateXmlSlaReferences(CmmnValidationContext ctx) {
        if (!ctx.xmlActive) {
            return;
        }
        org.w3c.dom.Document document;
        try {
            document = XmlDom.parse(ctx.xml);
        } catch (Exception e) {
            return; // unparsable XML: reported as not well-formed
        }
        List<ValidationProblem> problems = ctx.problems;
        Map<String, Boolean> existsByKey = new HashMap<>();
        Map<String, org.w3c.dom.Element> elementById = new HashMap<>();
        for (org.w3c.dom.Element element
                : XmlDom.allElements(document)) {
            if (!ModelElementCatalog.isModelElementFor(element, "CMMN")
                    || ModelElementCatalog
                            .hasExtensionAncestor(element)) {
                continue;
            }
            String id = CmmnValidationContext.blankToNull(
                    element.getAttribute("id"));
            if (id != null) {
                elementById.putIfAbsent(id, element);
            }
            String localName = element.getLocalName();
            if (!"case".equals(localName)
                    && !"stage".equals(localName)
                    && !"humanTask".equals(localName)) {
                continue;
            }
            String nodeId = id == null ? "<no id>" : id;
            for (String slaKey : new LinkedHashSet<>(
                    xmlSlaReferenceKeys(element))) {
                boolean exists = !slaKey.isBlank()
                        && existsByKey.computeIfAbsent(slaKey,
                                key -> ctx.referenceChecker.slaExists(
                                        ctx.tenantId, key));
                if (!exists) {
                    // Same message as the graph check, so a ghost
                    // declared in both graph and XML dedupes to
                    // one problem line.
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_SLA_REFERENCE_NOT_FOUND,
                            "Node '" + nodeId + "' SLA reference '"
                                    + displaySlaKey(slaKey)
                                    + "' does not exist in this tenant"
                                    + "; create and deploy it in this"
                                    + " tenant or change the reference"
                                    + " — deploy is blocked"));
                }
            }
        }
        JsonNode nodes = JsonNodes.isObject(ctx.content)
                ? JsonNodes.array(ctx.content, "nodes") : null;
        if (JsonNodes.size(nodes) == 0) {
            return; // XML-only definition: existence above only
        }
        Set<String> seen = new HashSet<>();
        for (JsonNode node : nodes) {
            String id = JsonNodes.text(node, "id");
            String type = normalizedType(JsonNodes.text(node, "type"));
            if (id == null || !seen.add(id)
                    || (!CmmnValidationContext.STAGE.equals(type)
                            && !CmmnValidationContext.HUMAN_TASK
                                    .equals(type))) {
                continue;
            }
            org.w3c.dom.Element element = elementById.get(id);
            if (element == null) {
                continue; // id mismatch already reported
            }
            String graphKey = propsText(node, "slaKey", "slaRef");
            Set<String> xmlKeys = new LinkedHashSet<>(
                    xmlSlaReferenceKeys(element));
            Set<String> expected = graphKey == null
                    ? Set.of() : Set.of(graphKey);
            if (!xmlKeys.equals(expected)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_CONTENT_XML_MISMATCH,
                        "Node '" + id + "' SLA reference is '"
                                + (graphKey == null ? "(none)"
                                        : graphKey)
                                + "' in the editor but '"
                                + (xmlKeys.isEmpty() ? "(none)"
                                        : String.join(", ",
                                                xmlKeys.stream()
                                                        .map(CmmnXmlRules
                                                                ::displaySlaKey)
                                                        .toList()))
                                + "' in the XML; deploying the XML"
                                + " would run a different SLA than"
                                + " the editor shows"));
            }
        }
    }

    /**
     * Every SLA reference key one element carries, in document
     * order: direct {@code reference} children of its
     * extensionElements recognised by the runtime's own rule
     * ({@link SlaReferenceSyntax#isSlaReferenceElement}). Keys are
     * trimmed like the graph check ({@code JsonNodes.text}); a
     * blank key (missing, empty or whitespace) is kept as
     * {@code ""} so it fails existence instead of vanishing.
     */
    static List<String> xmlSlaReferenceKeys(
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
                    String key = child.getAttribute("key");
                    keys.add(key == null ? "" : key.trim());
                }
            }
        }
        return keys;
    }

    /** Blank SLA keys read as {@code (blank)} in problem text. */
    static String displaySlaKey(String slaKey) {
        return slaKey == null || slaKey.isBlank()
                ? "(blank)" : slaKey;
    }

    /**
     * Lifecycle/Diagram/XML are one model: every editor node must exist in
     * the XML under the same id, name and node type, and vice versa.
     * Otherwise deploy runs the XML and the step silently vanishes, is
     * renamed, or runs as a different kind of step at runtime
     * (own-decision; same severity as the case-id mismatch above).
     * XML-only definitions (no editor nodes) skip the check.
     */
    static void validateContentMatchesXml(CmmnValidationContext ctx) {
        if (!ctx.xmlActive) {
            return;
        }
        JsonNode content = ctx.content;
        String xml = ctx.xml;
        List<ValidationProblem> problems = ctx.problems;
        XmlInspector xmlInspector = ctx.xmlInspector;
        JsonNode nodes = JsonNodes.isObject(content)
                ? JsonNodes.array(content, "nodes") : null;
        if (JsonNodes.size(nodes) == 0) {
            return;
        }
        Map<String, XmlInspector.CmmnDefinition> xmlDefinitions =
                xmlInspector.cmmnPlanItemDefinitions(xml);
        if (xmlDefinitions.isEmpty()) {
            return; // unparsable XML: reported as not well-formed already
        }
        Set<String> contentIds = new HashSet<>();
        for (JsonNode node : nodes) {
            String id = JsonNodes.text(node, "id");
            if (id == null || !contentIds.add(id)) {
                continue;
            }
            String label = JsonNodes.text(node, "label");
            if (!xmlDefinitions.containsKey(id)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_CONTENT_XML_MISMATCH,
                        "Step '" + (label == null ? id : label) + "' ('" + id
                                + "') is in the editor but missing from the "
                                + "XML; it would not run"));
            } else {
                var xmlDefinition = xmlDefinitions.get(id);
                String xmlName = xmlDefinition.name();
                if (label != null && !xmlName.isBlank()
                        && !xmlName.equals(label)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_CONTENT_XML_MISMATCH,
                            "Step '" + label + "' ('" + id + "') is named '"
                                    + xmlName + "' in the XML; the editor "
                                    + "and runtime would disagree"));
                }
                String contentType = normalizedType(
                        JsonNodes.text(node, "type"));
                if (!contentType.isEmpty()
                        && !contentType.equals(xmlDefinition.type())) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_CONTENT_XML_MISMATCH,
                            "Step '" + (label == null ? id : label) + "' ('"
                                    + id + "') is a "
                                    + JsonNodes.text(node, "type")
                                    + " in the editor but a "
                                    + xmlDefinition.type()
                                    + " in the XML; the runtime would run "
                                    + "a different kind of step"));
                }
            }
        }
        for (var entry : xmlDefinitions.entrySet()) {
            if (!contentIds.contains(entry.getKey())) {
                String name = entry.getValue().name().isBlank()
                        ? entry.getKey() : entry.getValue().name();
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_CONTENT_XML_MISMATCH,
                        "Step '" + name + "' ('" + entry.getKey()
                                + "') is in the XML but missing from the "
                                + "editor"));
            }
        }
    }

    /**
     * Sentry relations are part of the one model too: a sentry whose
     * sourceRef points at a plan item that does not exist is an error
     * here (not a raw XSD failure at deploy), and every editor
     * edge/sentry must exist in the XML and vice versa — otherwise the
     * step silently waits for nothing (or for something the editor
     * does not show) at runtime.
     */
    static void validateXmlSentries(CmmnValidationContext ctx) {
        if (!ctx.xmlActive) {
            return;
        }
        JsonNode content = ctx.content;
        String xml = ctx.xml;
        List<ValidationProblem> problems = ctx.problems;
        XmlInspector xmlInspector = ctx.xmlInspector;
        List<XmlInspector.CmmnSentry> xmlSentries =
                xmlInspector.cmmnSentries(xml);
        // A sentry waits on a plan item (or a case file item), not on a
        // definition: sourceRef at the wrong element type deploys no
        // better than a dangling one.
        Set<String> sourceIds = xmlInspector
                .elementIdsByLocalNameInModel(xml, "CMMN",
                        "planItem", "discretionaryItem",
                        "caseFileItem");
        Map<String, XmlInspector.CmmnDefinition> xmlDefinitions =
                xmlInspector.cmmnPlanItemDefinitions(xml);
        for (XmlInspector.CmmnSentry sentry : xmlSentries) {
            for (XmlInspector.CmmnOnPart onPart : sentry.onParts()) {
                var definition = xmlDefinitions.get(onPart.sourceId());
                if (definition != null
                        && OCCUR_ONLY_TYPES.contains(definition.type())
                        && onPart.standardEvent() != null
                        && !EVENT_OCCUR.equals(normalizedType(
                                onPart.standardEvent()))) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_SENTRY_EVENT_INVALID,
                            "Sentry '" + sentry.id() + "' waits for '"
                                    + onPart.standardEvent() + "' from '"
                                    + onPart.sourceId() + "', but a listener"
                                    + " or milestone only emits 'occur'; the"
                                    + " sentry would never fire"));
                }
            }
            for (String ref : sentry.rawSourceRefs()) {
                if (!sourceIds.contains(ref)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_SENTRY_SOURCE_UNKNOWN,
                            "Sentry '" + sentry.id() + "' waits for '"
                                    + ref + "', which is not a plan item "
                                    + "in the model; fix the sentry source "
                                    + "before deploying"));
                }
            }
        }
        JsonNode nodes = JsonNodes.isObject(content)
                ? JsonNodes.array(content, "nodes") : null;
        if (JsonNodes.size(nodes) == 0) {
            return; // XML-only definition: IDREF check above still applies
        }
        Set<String> contentRelations = contentSentryRelations(content);
        Set<String> xmlRelations = new HashSet<>();
        for (XmlInspector.CmmnSentry sentry : xmlSentries) {
            if (sentry.id() != null
                    && sentry.id().endsWith("_completionSentry")) {
                continue; // generated from completionCondition, not an edge
            }
            addXmlRelations(xmlRelations, sentry, sentry.entryTargets(),
                    KIND_ENTRY);
            addXmlRelations(xmlRelations, sentry, sentry.exitTargets(),
                    KIND_EXIT);
        }
        for (String relation : contentRelations) {
            if (!xmlRelations.contains(relation)) {
                String[] parts = relation.split("\\|", -1);
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_CONTENT_XML_MISMATCH,
                        "Sentry from '" + parts[0] + "' to '" + parts[1]
                                + "' (" + parts[2] + ") is in the editor "
                                + "but missing from the XML; it would not run"));
            }
        }
        for (String relation : xmlRelations) {
            if (!contentRelations.contains(relation)) {
                String[] parts = relation.split("\\|", -1);
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_CONTENT_XML_MISMATCH,
                        "Sentry from '" + parts[0] + "' to '" + parts[1]
                                + "' (" + parts[2] + ") is in the XML but "
                                + "missing from the editor"));
            }
        }
    }

    static void addXmlRelations(Set<String> relations,
            XmlInspector.CmmnSentry sentry, List<String> targets,
            String kind) {
        for (String target : targets) {
            if (sentry.sources().isEmpty()) {
                if (sentry.hasIfPart()) {
                    relations.add("|" + target + "|" + kind);
                }
                continue;
            }
            for (String source : sentry.sources()) {
                relations.add(source + "|" + target + "|" + kind);
            }
        }
    }

    /** Editor sentry relations: edges plus explicit sentries, deduped. */
    static Set<String> contentSentryRelations(JsonNode content) {
        Set<String> relations = new HashSet<>();
        JsonNode edges = JsonNodes.array(content, "edges");
        if (edges != null) {
            for (JsonNode edge : edges) {
                String source = JsonNodes.text(edge, "source");
                String target = JsonNodes.text(edge, "target");
                if (source == null || target == null) {
                    continue;
                }
                String kind = CmmnSentryRules.normalizedKind(
                        propsText(edge, "kind", "type", "criterion"));
                relations.add(source + "|" + target + "|"
                        + (kind == null ? KIND_ENTRY : kind));
            }
        }
        List<CmmnSentryRules.Sentry> sentries = new ArrayList<>();
        CmmnSentryRules.collectSentries(JsonNodes.array(content, "sentries"), null, sentries);
        CmmnSentryRules.collectSentries(JsonNodes.array(content, "entrySentries"),
                KIND_ENTRY, sentries);
        CmmnSentryRules.collectSentries(JsonNodes.array(content, "exitSentries"),
                KIND_EXIT, sentries);
        for (CmmnSentryRules.Sentry sentry : sentries) {
            if (sentry.targetId() == null) {
                continue;
            }
            String kind = sentry.kind() == null ? KIND_ENTRY : sentry.kind();
            if (sentry.sources().isEmpty()) {
                if (sentry.condition() != null) {
                    relations.add("|" + sentry.targetId() + "|" + kind);
                }
                continue;
            }
            for (CmmnSentryRules.Source source : sentry.sources()) {
                if (source.sourceId() != null) {
                    relations.add(source.sourceId() + "|"
                            + sentry.targetId() + "|" + kind);
                }
            }
        }
        return relations;
    }

    /**
     * Multiplicity Unknown in XML only (MRR-362 /
     * IDREF86): the graph check above reads node props, so
     * {@code multiplicity="Unknown"} present only in the
     * XML validated clean while CaseFileCompiler (deploy)
     * blocked it — validator and deploy must read the
     * same source. Other out-of-enum values strip to
     * Unspecified at deploy (MRR-359) and stay allowed.
     */
    static void validateXmlCaseFileMultiplicity(CmmnValidationContext ctx) {
        if (!ctx.xmlActive) {
            return;
        }
        String xml = ctx.xml;
        List<ValidationProblem> problems = ctx.problems;
        org.w3c.dom.Document document;
        try {
            document = XmlDom.parse(xml);
        } catch (Exception e) {
            return;
        }
        for (org.w3c.dom.Element element
                : XmlDom.elements(document, "caseFileItem")) {
            if (!ModelElementCatalog.isModelElement(element)
                    || !"Unknown".equals(element
                            .getAttribute("multiplicity"))) {
                continue;
            }
            String id = element.getAttribute("id");
            boolean already = problems.stream().anyMatch(p ->
                    ProblemIds.CMMN_CASE_FILE_MULTIPLICITY_INVALID
                            .equals(p.id())
                    && p.message() != null
                    && p.message().contains("'" + id + "'"));
            if (!already) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_CASE_FILE_MULTIPLICITY_INVALID,
                        "Case file item '" + id
                                + "' multiplicity 'Unknown' must "
                                + "be one of "
                                + CaseFileCompiler.MULTIPLICITIES
                                + "; deploy is blocked"));
            }
        }
    }
}
