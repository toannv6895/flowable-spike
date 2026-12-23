package com.example.spike.cmmn.application;

import com.example.spike.engineshared.api.XmlDom;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Compiles CMMN planning tables away before deploy: the editor keeps
 * standard {@code planningTable}/{@code discretionaryItem} in the stored
 * XML, but the Flowable OSS converter ignores them, so a discretionary
 * item would never get a plan item instance and could not be planned at
 * runtime. Each discretionary item becomes a regular plan item (same id,
 * so sentry on-parts keep resolving) with a manual-activation rule in the
 * nearest enclosing stage/case plan model — a planning table nested in a
 * human task is hoisted to that stage. The instance then waits in the
 * enabled state until the case runtime starts it, which is exactly the
 * discretionary "plan on demand" behaviour. A discretionary plan
 * fragment additionally becomes a stage in the compiled copy: fragments
 * have no lifecycle in the engine (their children would start
 * immediately), while an auto-complete stage waits for manual
 * activation and completes with its children. Stored XML is unchanged;
 * only the deployed copy is compiled, mirroring {@link LinkEventCompiler}.
 *
 * <p>The same deployed-copy pass fixes two converter-XSD mismatches of
 * the editor XML: {@code caseRoles} is moved after {@code casePlanModel}
 * (the XSD sequence is caseFileModel, casePlanModel, caseRoles, while
 * the editor emits roles first — deploy would otherwise fail XSD
 * validation; the engine then ignores the roles, so the modeling
 * runtime enforces them from the stored graph — see
 * {@link CaseRoleEnforcer}), and {@code completionNeutralRule} is
 * compiled into {@code itemControl} (the converter XSD does not allow
 * the neutral rule there at all, so keeping it would fail deploy): a
 * neutral item must not block its stage/case from completing. That
 * compiles to a {@code requiredRule} of {@code !(neutralCondition)}
 * (merged with any modeled required rule) plus an exit sentry on the
 * neutral item whose on-parts are every non-discretionary sibling
 * completing/occurring and whose if-part is the neutral condition:
 * the engine's auto-complete waits for every child to reach a
 * terminal state regardless of the required rule (probed on OSS
 * 8.0.0), so the sentry is what actually terminates the neutral item
 * once only it is left. Partial edges: a sibling that terminates
 * instead of completing, or a neutral condition that turns true only
 * after the last sibling completed, does not re-fire the sentry. Applicability rules disappear with
 * their planning table; the modeling runtime enforces them from the
 * stored graph when listing/planning discretionary items.
 */
@Component
public class DiscretionaryItemCompiler {

    private static final String CMMN_NS = "http://www.omg.org/spec/CMMN/20151109/MODEL";

    public String compile(String xml) {
        if (xml == null || (!xml.contains("discretionaryItem")
                && !xml.contains("caseRoles")
                && !xml.contains("completionNeutralRule")
                && !xml.contains("channelKey"))) {
            return xml;
        }
        try {
            Document document = parse(xml);
            boolean changed = reorderCaseRoles(document);
            // Discretionary definitions never block stage completion, so
            // they are excluded from completion-neutral exit sentries.
            java.util.Set<String> discretionaryRefs = new java.util.HashSet<>();
            for (Element item : elements(document, "discretionaryItem")) {
                discretionaryRefs.add(item.getAttribute("definitionRef"));
            }
            List<Element> tables = elements(document, "planningTable");
            for (Element table : tables) {
                Element host = hostStage(table);
                if (host == null) {
                    continue;
                }
                for (Element item : childElements(table, "discretionaryItem")) {
                    stageIfFragment(document, item.getAttribute("definitionRef"));
                    insertPlanItem(host, planItem(document, item));
                    changed = true;
                }
                table.getParentNode().removeChild(table);
            }
            // After planning tables are compiled to plan items, so a
            // discretionary item's neutral rule compiles too.
            changed |= compileCompletionNeutralRules(document, discretionaryRefs);
            changed |= requireGenericEventListeners(document);
            return changed ? serialize(document) : xml;
        } catch (Exception e) {
            // Deploy will surface the real parse error from the engine.
            return xml;
        }
    }


    /** Moves caseRoles after casePlanModel (converter XSD sequence). */
    private boolean reorderCaseRoles(Document document) {
        boolean changed = false;
        for (Element caseElement : elements(document, "case")) {
            List<Element> roles = childElements(caseElement, "caseRoles");
            List<Element> planModels = childElements(caseElement, "casePlanModel");
            if (roles.isEmpty() || planModels.isEmpty()) {
                continue;
            }
            Element role = roles.get(0);
            Element planModel = planModels.get(0);
            // Already after the plan model: nothing to do.
            boolean roleAfterPlan = false;
            for (Element child : childElements(caseElement, null)) {
                if (child == planModel) {
                    roleAfterPlan = true;
                } else if (child == role && roleAfterPlan) {
                    role = null;
                    break;
                }
            }
            if (role != null) {
                caseElement.removeChild(role);
                caseElement.insertBefore(role, planModel.getNextSibling());
                changed = true;
            }
        }
        return changed;
    }

    /**
     * Compiles each completionNeutralRule into a requiredRule of
     * {@code !(neutral)} (ANDed with a modeled required rule) plus an
     * exit sentry (see class javadoc): while the neutral condition
     * holds, the item terminates as soon as every non-discretionary
     * sibling completed/occurred, so an auto-complete stage/case
     * completes without waiting for it. The neutral element itself is
     * removed (converter XSD rejects it).
     */
    private boolean compileCompletionNeutralRules(Document document,
            java.util.Set<String> discretionaryRefs) {
        boolean changed = false;
        for (Element rule : elements(document, "completionNeutralRule")) {
            Node parent = rule.getParentNode();
            if (!(parent instanceof Element control)) {
                continue;
            }
            String neutral = conditionBody(rule);
            control.removeChild(rule);
            changed = true;
            if (neutral != null && !neutral.isBlank()) {
                String required = "${!(" + unwrap(neutral) + ")}";
                List<Element> existing =
                        childElements(control, "requiredRule");
                if (!existing.isEmpty()) {
                    String modeled = conditionBody(existing.get(0));
                    if (modeled != null && !modeled.isBlank()) {
                        required = "${(" + unwrap(modeled) + ") && !("
                                + unwrap(neutral) + ")}";
                    }
                    setConditionBody(document, existing.get(0), required);
                } else {
                    Element requiredRule = document.createElementNS(
                            CMMN_NS, "requiredRule");
                    setConditionBody(document, requiredRule, required);
                    insertItemControlRule(control, requiredRule);
                }
                addNeutralExitSentry(document, control, neutral,
                        discretionaryRefs);
            }
            // Drop an itemControl left empty by the compile.
            if ("itemControl".equals(control.getLocalName())
                    && childElements(control, null).isEmpty()
                    && control.getParentNode() != null) {
                control.getParentNode().removeChild(control);
            }
        }
        return changed;
    }

    /**
     * Exit criterion + sentry terminating the neutral plan item once
     * all non-discretionary siblings reached their standard event and
     * the neutral condition holds. No such siblings: no sentry (an
     * if-part-only sentry would terminate the item at case start; the
     * requiredRule alone then governs, partial).
     */
    private void addNeutralExitSentry(Document document, Element control,
            String neutral, java.util.Set<String> discretionaryRefs) {
        if (!(control.getParentNode() instanceof Element planItem)
                || !("planItem".equals(planItem.getLocalName()))
                || !(planItem.getParentNode() instanceof Element stage)) {
            return;
        }
        String planItemId = planItem.getAttribute("id");
        if (planItemId == null || planItemId.isBlank()) {
            return;
        }
        java.util.List<Element> siblings = childElements(stage, "planItem")
                .stream()
                .filter(sibling -> sibling != planItem
                        && !discretionaryRefs.contains(
                                sibling.getAttribute("definitionRef")))
                .toList();
        if (siblings.isEmpty()) {
            return;
        }
        String sentryId = "neutralSentry_" + planItemId;
        Element sentry = document.createElementNS(CMMN_NS, "sentry");
        sentry.setAttribute("id", sentryId);
        for (Element sibling : siblings) {
            String siblingId = sibling.getAttribute("id");
            if (siblingId == null || siblingId.isBlank()) {
                continue;
            }
            Element onPart = document.createElementNS(CMMN_NS,
                    "planItemOnPart");
            onPart.setAttribute("id",
                    "neutralOn_" + planItemId + "_" + siblingId);
            onPart.setAttribute("sourceRef", siblingId);
            Element standardEvent = document.createElementNS(CMMN_NS,
                    "standardEvent");
            standardEvent.setTextContent(standardEventOf(document,
                    sibling.getAttribute("definitionRef")));
            onPart.appendChild(standardEvent);
            sentry.appendChild(onPart);
        }
        Element ifPart = document.createElementNS(CMMN_NS, "ifPart");
        Element condition = document.createElementNS(CMMN_NS, "condition");
        condition.setTextContent(neutral.trim().startsWith("${")
                ? neutral.trim() : "${" + neutral.trim() + "}");
        ifPart.appendChild(condition);
        sentry.appendChild(ifPart);
        insertSentry(stage, sentry);

        Element exitCriterion = document.createElementNS(CMMN_NS,
                "exitCriterion");
        exitCriterion.setAttribute("id", "neutralExit_" + planItemId);
        exitCriterion.setAttribute("sentryRef", sentryId);
        // Converter XSD PlanItem sequence: entryCriterion*, itemControl?,
        // exitCriterion* (probed: exit before itemControl fails XSD).
        planItem.insertBefore(exitCriterion, control.getNextSibling());
    }

    /** Standard event that ends a sibling definition's lifecycle. */
    private String standardEventOf(Document document, String definitionRef) {
        NodeList definitions = document.getElementsByTagName("*");
        for (int i = 0; i < definitions.getLength(); i++) {
            Element element = (Element) definitions.item(i);
            if (definitionRef != null
                    && definitionRef.equals(element.getAttribute("id"))) {
                return switch (element.getLocalName()) {
                    case "eventListener", "userEventListener",
                            "timerEventListener" -> "occur";
                    case "milestone" -> "achieve";
                    default -> "complete";
                };
            }
        }
        return "complete";
    }

    /** Inserts keeping the stage sequence: planItem*, sentry*, defs. */
    private void insertSentry(Element stage, Element sentry) {
        Element afterLast = null;
        for (Element child : childElements(stage, null)) {
            if ("planItem".equals(child.getLocalName())
                    || "sentry".equals(child.getLocalName())) {
                afterLast = child;
            }
        }
        if (afterLast != null) {
            stage.insertBefore(sentry, afterLast.getNextSibling());
        } else if (stage.getFirstChild() != null) {
            stage.insertBefore(sentry, stage.getFirstChild());
        } else {
            stage.appendChild(sentry);
        }
    }

    /** Keeps the itemControl sequence: repetition, required, manual. */
    private void insertItemControlRule(Element control, Element rule) {
        for (Element child : childElements(control, null)) {
            if ("manualActivationRule".equals(child.getLocalName())) {
                control.insertBefore(rule, child);
                return;
            }
        }
        control.appendChild(rule);
    }

    /** Condition text of a rule element, either nested shape. */
    private String conditionBody(Element rule) {
        // MRR-356 / IDREF80: condition/expression are
        // mixed-content; documentation/extensionElements
        // metadata text is not part of the condition.
        NodeList expressions =
                rule.getElementsByTagNameNS(CMMN_NS, "expression");
        if (expressions.getLength() > 0) {
            return XmlDom.directText(
                    (Element) expressions.item(0));
        }
        List<Element> conditions = childElements(rule, "condition");
        return conditions.isEmpty() ? XmlDom.directText(rule)
                : XmlDom.directText(conditions.get(0));
    }

    /** Writes {@code <condition>body</condition>} (converter shape). */
    private void setConditionBody(Document document, Element rule,
                                  String body) {
        while (rule.getFirstChild() != null) {
            rule.removeChild(rule.getFirstChild());
        }
        Element condition = document.createElementNS(CMMN_NS, "condition");
        condition.setTextContent(body);
        rule.appendChild(condition);
    }

    private String unwrap(String condition) {
        String body = condition.trim();
        return body.startsWith("${") && body.endsWith("}")
                ? body.substring(2, body.length() - 1).trim() : body;
    }

    /**
     * A generic event listener plan item gets {@code requiredRule
     * ${true}} (ANDed with a modeled rule, unless completion-neutral
     * already compiled one): without it an auto-complete case/stage
     * whose only live item is the listener completes immediately and
     * the channel event can never activate anything. A listener that
     * is genuinely optional opts out with a completion-neutral rule.
     */
    private boolean requireGenericEventListeners(Document document) {
        java.util.Set<String> listenerIds = new java.util.HashSet<>();
        for (Element listener : elements(document, "eventListener")) {
            boolean generic = listener.getElementsByTagNameNS("*",
                    "channelKey").getLength() > 0;
            if (generic && listener.hasAttribute("id")) {
                listenerIds.add(listener.getAttribute("id"));
            }
        }
        if (listenerIds.isEmpty()) {
            return false;
        }
        boolean changed = false;
        for (Element planItem : elements(document, "planItem")) {
            if (!listenerIds.contains(planItem.getAttribute(
                    "definitionRef"))) {
                continue;
            }
            List<Element> controls = childElements(planItem, "itemControl");
            Element control = controls.isEmpty() ? null : controls.get(0);
            if (control == null) {
                control = document.createElementNS(CMMN_NS, "itemControl");
                planItem.appendChild(control);
            }
            List<Element> required = childElements(control, "requiredRule");
            if (required.isEmpty()) {
                Element rule = document.createElementNS(CMMN_NS,
                        "requiredRule");
                setConditionBody(document, rule, "${true}");
                insertItemControlRule(control, rule);
                changed = true;
            }
        }
        return changed;
    }

    /** Renames a discretionary plan-fragment definition to a stage. */
    private void stageIfFragment(Document document, String definitionRef) {
        for (Element fragment : elements(document, "planFragment")) {
            if (definitionRef.equals(fragment.getAttribute("id"))) {
                Element stage = (Element) document.renameNode(
                        fragment, CMMN_NS, "stage");
                if (!stage.hasAttribute("autoComplete")) {
                    stage.setAttribute("autoComplete", "true");
                }
            }
        }
    }

    /** Plan item replacing one discretionary item, manual-activation gated. */
    private Element planItem(Document document, Element discretionaryItem) {
        Element planItem = document.createElementNS(CMMN_NS, "planItem");
        planItem.setAttribute("id", discretionaryItem.getAttribute("id"));
        planItem.setAttribute("definitionRef",
                discretionaryItem.getAttribute("definitionRef"));
        if (discretionaryItem.hasAttribute("name")) {
            planItem.setAttribute("name", discretionaryItem.getAttribute("name"));
        }
        // Keep entry/exit criteria and any existing item control; add the
        // manual-activation rule that keeps the item unstarted until planned.
        Element itemControl = null;
        for (Element child : childElements(discretionaryItem, null)) {
            Element copy = (Element) document.importNode(child, true);
            planItem.appendChild(copy);
            if ("itemControl".equals(child.getLocalName())) {
                itemControl = copy;
            }
        }
        if (itemControl == null) {
            itemControl = document.createElementNS(CMMN_NS, "itemControl");
            planItem.appendChild(itemControl);
        }
        if (childElements(itemControl, "manualActivationRule").isEmpty()) {
            Element rule = document.createElementNS(CMMN_NS, "manualActivationRule");
            Element condition = document.createElementNS(CMMN_NS, "condition");
            condition.setTextContent("${true}");
            rule.appendChild(condition);
            itemControl.appendChild(rule);
        }
        return planItem;
    }

    /**
     * Inserts keeping the CMMN sequence: plan items come before sentries
     * and plan item definitions inside a stage/plan model.
     */
    private void insertPlanItem(Element host, Element planItem) {
        Element afterLastPlanItem = null;
        for (Element child : childElements(host, null)) {
            if ("planItem".equals(child.getLocalName())) {
                afterLastPlanItem = child;
            }
        }
        if (afterLastPlanItem != null) {
            host.insertBefore(planItem, afterLastPlanItem.getNextSibling());
        } else if (host.getFirstChild() != null) {
            host.insertBefore(planItem, host.getFirstChild());
        } else {
            host.appendChild(planItem);
        }
    }

    /** Nearest ancestor stage / case plan model that can hold plan items. */
    private Element hostStage(Element table) {
        Node node = table.getParentNode();
        while (node instanceof Element element) {
            String local = element.getLocalName();
            if ("stage".equals(local) || "casePlanModel".equals(local)
                    || "planFragment".equals(local)) {
                return element;
            }
            node = node.getParentNode();
        }
        return null;
    }

    private List<Element> elements(Document document, String localName) {
        NodeList nodes = document.getElementsByTagNameNS(CMMN_NS, localName);
        List<Element> result = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            result.add((Element) nodes.item(i));
        }
        return result;
    }

    private List<Element> childElements(Element parent, String localName) {
        List<Element> result = new ArrayList<>();
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element element
                    && (localName == null || localName.equals(element.getLocalName()))) {
                result.add(element);
            }
        }
        return result;
    }

    private Document parse(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder()
                .parse(new InputSource(new StringReader(xml)));
    }

    private String serialize(Document document) throws Exception {
        TransformerFactory factory = TransformerFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        StringWriter writer = new StringWriter();
        var transformer = factory.newTransformer();
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        transformer.transform(new DOMSource(document), new StreamResult(writer));
        return writer.toString();
    }
}
