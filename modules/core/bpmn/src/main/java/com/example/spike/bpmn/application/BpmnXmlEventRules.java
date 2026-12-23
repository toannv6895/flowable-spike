package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.ModelElementCatalog;
import com.example.spike.engineshared.api.XmlDom;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;

/**
 * XML event rules of {@link BpmnValidator}: timer definitions,
 * boundary events and compensation attributes.
 *
 * <p>Step 7f validator registry split: rule methods moved
 * verbatim from BpmnValidator; only the explicit
 * {@link BpmnValidationContext} parameter, ctx field access
 * and cross-family qualification changed. Problem order,
 * message and severity are behaviour and unchanged.
 */
final class BpmnXmlEventRules {

    private BpmnXmlEventRules() {
    }

    /**
     * Timer configuration (MRR-343 / IDREF66 reopen): an
     * empty {@code timerEventDefinition} validated clean
     * then deploy failed
     * {@code flowable-event-timer-missing-configuration};
     * two branches violate the XSD choice. Exactly one
     * direct model-namespace timeDate/timeDuration/
     * timeCycle branch with text is required, wherever the
     * timer sits (start/intermediate/boundary). A vendor
     * branch is metadata and does not configure the timer.
     */
    static void validateXmlTimerDefinition(BpmnValidationContext ctx, 
            org.w3c.dom.Element element,
            List<ValidationProblem> problems) {
        if (!"timerEventDefinition".equals(BpmnXmlStructureRules.localName(element))
                || !BpmnXmlStructureRules.isBpmnElement(element)) {
            return;
        }
        int branches = 0;
        boolean blankBranch = false;
        var children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (!(children.item(i)
                    instanceof org.w3c.dom.Element child)) {
                continue;
            }
            String ns = child.getNamespaceURI();
            if (!java.util.Set.of("timeDate", "timeDuration",
                    "timeCycle").contains(BpmnXmlStructureRules.localName(child))
                    || !(ns == null || ns.isBlank()
                            || ModelElementCatalog.BPMN_MODEL_NS.equals(ns))) {
                continue;
            }
            branches++;
            // MRR-357 / IDREF81: branch text is direct
            // text; documentation inside the mixed branch
            // strips in the deploy copy and must not make
            // an empty timer look configured.
            if (XmlDom.directText(child).isBlank()) {
                blankBranch = true;
            }
        }
        // MRR-348 / IDREF72: plain attributes on the timer
        // element itself (tEventDefinition/tBaseElement:
        // id only, anyAttribute ##other keeps vendor forms)
        // and stray text (element-only content) validated
        // clean then deploy 422 XSD.
        if (!ModelElementCatalog.hasExtensionAncestor(element)) {
            var timerAttrs = element.getAttributes();
            for (int i = 0; i < timerAttrs.getLength(); i++) {
                var attr = timerAttrs.item(i);
                String attrNs = attr.getNamespaceURI();
                if (attrNs != null && !attrNs.isBlank()) {
                    continue;
                }
                String attrLocal = attr.getLocalName() == null
                        ? attr.getNodeName()
                        : attr.getLocalName();
                if (!"id".equals(attrLocal)
                        && !"xmlns".equals(attrLocal)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds
                                    .BPMN_XML_STRUCTURE_INVALID,
                            "XML timerEventDefinition carries "
                                    + "plain attribute '"
                                    + attrLocal + "', which "
                                    + "the BPMN schema does "
                                    + "not allow there; deploy "
                                    + "is blocked until the "
                                    + "attribute is removed"));
                }
            }
            for (int i = 0; i < children.getLength(); i++) {
                var node = children.item(i);
                if ((node.getNodeType()
                                == org.w3c.dom.Node.TEXT_NODE
                        || node.getNodeType()
                                == org.w3c.dom.Node
                                        .CDATA_SECTION_NODE)
                        && node.getNodeValue() != null
                        && !node.getNodeValue().isBlank()) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_TIMER_INVALID,
                            "XML timerEventDefinition has "
                                    + "stray text content; "
                                    + "deploy is blocked "
                                    + "until the text is "
                                    + "removed or moved into "
                                    + "documentation"));
                    break;
                }
            }
        }
        // MRR-347 / IDREF71: sequence and content beyond
        // the required branch — documentation* then
        // extensionElements? then the branch (tBaseElement
        // + tTimerEventDefinition choice); a messageRef or
        // extensionElements after the branch, any other
        // child, a model child inside the branch
        // (tExpression allows documentation/
        // extensionElements only) or a plain attribute on
        // the branch (only id + ##other) validated clean
        // then deploy 422 XSD. Metadata inside
        // extensionElements is the compiler's to strip.
        if (!ModelElementCatalog.hasExtensionAncestor(element)) {
            int rank = 0;
            int extensions = 0;
            boolean badSequence = false;
            for (int i = 0; i < children.getLength(); i++) {
                if (!(children.item(i)
                        instanceof org.w3c.dom.Element child)) {
                    continue;
                }
                String childNs = child.getNamespaceURI();
                boolean modelChild = childNs == null
                        || childNs.isBlank()
                        || ModelElementCatalog.BPMN_MODEL_NS
                                .equals(childNs);
                int childRank = !modelChild ? -1
                        : switch (BpmnXmlStructureRules.localName(child)) {
                            case "documentation" -> 0;
                            case "extensionElements" -> 1;
                            case "timeDate", "timeDuration",
                                    "timeCycle" -> 2;
                            default -> -1;
                        };
                if (childRank < 0 || childRank < rank) {
                    badSequence = true;
                } else {
                    rank = childRank;
                }
                if (childRank == 1 && ++extensions > 1) {
                    badSequence = true;
                }
                if (childRank == 2) {
                    badSequence |= validateXmlTimerBranch(ctx, 
                            child, problems);
                }
            }
            if (badSequence) {
                String timerId = element.getAttribute("id");
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_TIMER_INVALID,
                        "XML timerEventDefinition '"
                                + (timerId == null
                                        || timerId.isBlank()
                                                ? "<no id>"
                                                : timerId)
                                + "' has content outside the "
                                + "documentation, "
                                + "extensionElements, then one "
                                + "timeDate/timeDuration/"
                                + "timeCycle sequence; deploy "
                                + "is blocked until the extra "
                                + "content is removed or moved "
                                + "into extensionElements before "
                                + "the timer branch"));
            }
        }
        if (branches != 1 || blankBranch) {
            String id = element.getAttribute("id");
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_TIMER_INVALID,
                    "XML timerEventDefinition '"
                            + (id == null || id.isBlank()
                                    ? "<no id>" : id)
                            + "' must configure exactly one of "
                            + "timeDate, timeDuration or "
                            + "timeCycle with a value; deploy "
                            + "is blocked until the timer is "
                            + "configured"));
        }
    }

    /**
     * One timer branch (MRR-347, relaxed MRR-357 /
     * IDREF81): tExpression content is documentation*
     * then extensionElements? plus text, but the
     * compiler strips both metadata children from the
     * mixed branch whatever their order or count
     * (MRR-355), so extensionElements before
     * documentation or a duplicate extensionElements is
     * allow-normalize here too instead of fail-closed
     * against the table; any other model/vendor child
     * stays blocked. Plain attributes are id only
     * (anyAttribute ##other keeps vendor/flowable forms
     * legal).
     *
     * @return true when the branch content is XSD-invalid
     */
    static boolean validateXmlTimerBranch(BpmnValidationContext ctx, 
            org.w3c.dom.Element branch,
            List<ValidationProblem> problems) {
        var attrs = branch.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            var attr = attrs.item(i);
            String ns = attr.getNamespaceURI();
            if ((ns == null || ns.isBlank())
                    && !"id".equals(attr.getLocalName() == null
                            ? attr.getNodeName()
                            : attr.getLocalName())) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_XML_STRUCTURE_INVALID,
                        "XML timer branch '"
                                + BpmnXmlStructureRules.localName(branch)
                                + "' carries plain attribute '"
                                + attr.getNodeName()
                                + "', which the BPMN schema "
                                + "does not allow there; deploy "
                                + "is blocked until the "
                                + "attribute is removed"));
            }
        }
        boolean bad = false;
        var children = branch.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (!(children.item(i)
                    instanceof org.w3c.dom.Element child)) {
                continue;
            }
            String childNs = child.getNamespaceURI();
            boolean modelChild = childNs == null
                    || childNs.isBlank()
                    || ModelElementCatalog.BPMN_MODEL_NS
                            .equals(childNs);
            // MRR-357 / IDREF81: documentation /
            // extensionElements in any order or count
            // strip in the deploy copy (MRR-355 mixed
            // branch), so they never block here.
            if (!modelChild
                    || !java.util.Set.of("documentation",
                            "extensionElements")
                            .contains(BpmnXmlStructureRules.localName(child))) {
                bad = true;
            }
        }
        return bad;
    }

    /**
     * Boundary attributes (MRR-347 / IDREF71):
     * tBoundaryEvent plain attributes are id, name,
     * parallelMultiple, cancelActivity (boolean) and
     * attachedToRef; {@code cancelActivity="yes"} or a
     * plain unknown attribute validated clean then deploy
     * 422 XSD. Vendor/flowable forms stay legal
     * (anyAttribute ##other), metadata inside
     * extensionElements is stripped by the compiler.
     */
    static void validateXmlBoundaryAttributes(BpmnValidationContext ctx, 
            org.w3c.dom.Element element,
            List<ValidationProblem> problems) {
        if (!"boundaryEvent".equals(BpmnXmlStructureRules.localName(element))
                || !BpmnXmlStructureRules.isBpmnElement(element)
                || ModelElementCatalog.hasExtensionAncestor(element)) {
            return;
        }
        java.util.Set<String> allowed = java.util.Set.of(
                "id", "name", "parallelMultiple",
                "cancelActivity", "attachedToRef");
        String id = BpmnXmlStructureRules.blankToNull(element.getAttribute("id"));
        String label = id == null ? "boundaryEvent"
                : "'" + id + "'";
        var attrs = element.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            var attr = attrs.item(i);
            String ns = attr.getNamespaceURI();
            if (ns != null && !ns.isBlank()) {
                continue;
            }
            String local = attr.getLocalName() == null
                    ? attr.getNodeName() : attr.getLocalName();
            if ("xmlns".equals(local)) {
                continue;
            }
            if (!allowed.contains(local)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_XML_STRUCTURE_INVALID,
                        "XML boundary event " + label
                                + " carries plain attribute '"
                                + local + "', which the BPMN "
                                + "schema does not allow there; "
                                + "deploy is blocked until the "
                                + "attribute is removed"));
            } else if (("cancelActivity".equals(local)
                    || "parallelMultiple".equals(local))
                    && !java.util.Set.of("true", "false",
                            "1", "0").contains(attr
                                    .getNodeValue().trim())) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_XML_STRUCTURE_INVALID,
                        "XML boundary event " + label + " has "
                                + local + "='"
                                + attr.getNodeValue()
                                + "', which is not a boolean; "
                                + "deploy is blocked until it "
                                + "is true, false, 1 or 0"));
            }
        }
    }

    /**
     * Boundary content (MRR-348 / IDREF72): tCatchEvent
     * sequence documentation, extensionElements, auditing,
     * monitoring, categoryValueRef, incoming, outgoing,
     * property, dataOutput, dataOutputAssociation,
     * outputSet, eventDefinition (substitution group),
     * eventDefinitionRef; element-only, so a model child
     * such as userTask, extensionElements after the timer
     * or stray text validated clean then deploy 422 XSD.
     * Called from validateXmlBoundaryAttributes.
     */
    static void validateXmlBoundaryContent(BpmnValidationContext ctx, 
            org.w3c.dom.Element element,
            List<ValidationProblem> problems) {
        java.util.Map<String, Integer> ranks =
                java.util.Map.ofEntries(
                        java.util.Map.entry("documentation", 0),
                        java.util.Map.entry("extensionElements", 1),
                        java.util.Map.entry("auditing", 2),
                        java.util.Map.entry("monitoring", 3),
                        java.util.Map.entry("categoryValueRef", 4),
                        java.util.Map.entry("incoming", 5),
                        java.util.Map.entry("outgoing", 6),
                        java.util.Map.entry("property", 7),
                        java.util.Map.entry("dataOutput", 8),
                        java.util.Map.entry(
                                "dataOutputAssociation", 9),
                        java.util.Map.entry("outputSet", 10),
                        java.util.Map.entry(
                                "cancelEventDefinition", 11),
                        java.util.Map.entry(
                                "compensateEventDefinition", 11),
                        java.util.Map.entry(
                                "conditionalEventDefinition", 11),
                        java.util.Map.entry(
                                "errorEventDefinition", 11),
                        java.util.Map.entry(
                                "escalationEventDefinition", 11),
                        java.util.Map.entry(
                                "linkEventDefinition", 11),
                        java.util.Map.entry(
                                "messageEventDefinition", 11),
                        java.util.Map.entry(
                                "signalEventDefinition", 11),
                        java.util.Map.entry(
                                "terminateEventDefinition", 11),
                        java.util.Map.entry(
                                "timerEventDefinition", 11),
                        java.util.Map.entry(
                                "eventDefinitionRef", 12));
        java.util.Set<String> singletons = java.util.Set.of(
                "extensionElements", "auditing", "monitoring",
                "outputSet");
        int rank = 0;
        java.util.Set<String> seen = new java.util.HashSet<>();
        boolean bad = false;
        var children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            var node = children.item(i);
            if (node.getNodeType()
                            == org.w3c.dom.Node.TEXT_NODE
                    || node.getNodeType()
                            == org.w3c.dom.Node
                                    .CDATA_SECTION_NODE) {
                if (node.getNodeValue() != null
                        && !node.getNodeValue().isBlank()) {
                    bad = true;
                }
                continue;
            }
            if (!(node instanceof org.w3c.dom.Element child)) {
                continue;
            }
            String childNs = child.getNamespaceURI();
            boolean modelChild = childNs == null
                    || childNs.isBlank()
                    || ModelElementCatalog.BPMN_MODEL_NS
                            .equals(childNs);
            Integer childRank = modelChild
                    ? ranks.get(BpmnXmlStructureRules.localName(child)) : null;
            if (childRank == null || childRank < rank
                    || (singletons.contains(BpmnXmlStructureRules.localName(child))
                            && !seen.add(BpmnXmlStructureRules.localName(child)))) {
                bad = true;
            } else {
                rank = childRank;
            }
        }
        if (bad) {
            String id = BpmnXmlStructureRules.blankToNull(element.getAttribute("id"));
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_XML_STRUCTURE_INVALID,
                    "XML boundary event "
                            + (id == null ? "" : "'" + id + "' ")
                            + "has content outside the "
                            + "documentation, extensionElements, "
                            + "then event definition sequence; "
                            + "deploy is blocked until the "
                            + "extra content is removed or "
                            + "moved into extensionElements "
                            + "before the event definition"));
        }
    }

    /**
     * {@code isForCompensation} placement/value (REV-IDREF6): the
     * engine XSD rejects the unprefixed attribute on a
     * non-activity whatever its value (gateway/event/annotation/
     * lane, true/false/1 alike) and a non-boolean value on an
     * activity, both with a generic deploy message. A prefixed
     * attribute is tolerated and not checked.
     */
    static void validateIsForCompensation(BpmnValidationContext ctx, 
            org.w3c.dom.Element element,
            List<ValidationProblem> problems) {
        if (!BpmnXmlStructureRules.isBpmnElement(element)
                || !element.hasAttribute("isForCompensation")) {
            return;
        }
        String local = BpmnXmlStructureRules.localName(element);
        String id = BpmnXmlStructureRules.blankToNull(element.getAttribute("id"));
        String label = id == null ? local : "'" + id + "'";
        String value = element.getAttribute("isForCompensation");
        if (!BpmnXmlStructureRules.XML_ACTIVITY_TYPES.contains(local)) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_XML_STRUCTURE_INVALID,
                    "XML element " + label + " (" + local
                            + ") carries isForCompensation, which "
                            + "is only allowed on an activity "
                            + "(task, call activity or sub-process); "
                            + "deploy is blocked until the "
                            + "attribute is removed from this "
                            + "element"));
        } else if (!BpmnXmlStructureRules.XML_BOOLEAN_VALUES.contains(value.trim())) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_XML_STRUCTURE_INVALID,
                    "XML activity " + label + " (" + local
                            + ") has isForCompensation='" + value
                            + "', which is not a boolean; deploy "
                            + "is blocked until it is true, false, "
                            + "1 or 0"));
        }
    }
}
