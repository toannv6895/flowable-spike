package com.example.spike.cmmn.application;

import com.example.spike.engineshared.api.XmlDom;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.engineshared.api.ErrorCodes;
import com.example.spike.engineshared.api.EngineException;
import com.example.spike.engineshared.api.ProblemIds;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Compiles CMMN case file items away before deploy: the Flowable OSS
 * CMMN engine has no case file model, so {@code caseFileModel} would
 * be dropped. The stored XML keeps the standard form; the deployed
 * copy rewrites each case file item to a case variable (named after
 * the item id, nested items flattened as {@code parent_child}) and:
 * <ul>
 *   <li>an init plan item ({@link CaseFileEnforcer}) in the case plan
 *       model creates required items ({@code ExactlyOne}/
 *       {@code OneOrMore}) at case start and checks the multiplicity
 *       shape of variables supplied at start;</li>
 *   <li>a sentry {@code caseFileItemOnPart} becomes a
 *       {@code planItemOnPart} on a variable event listener plan item
 *       watching that variable ({@code create} →
 *       {@code variableChangeType=create}; {@code update}/
 *       {@code replace}/{@code addChild}/{@code removeChild}/
 *       {@code addReference}/{@code removeReference} → {@code update},
 *       since a collection/reference change is a variable update in
 *       this compile). Entry-sentry listeners carry a required rule
 *       so an auto-complete case/stage waits for the transition
 *       instead of completing before the item changes. A listener
 *       occurs once (first matching transition), like other CMMN
 *       event listeners without a repetition rule;</li>
 *   <li>a sentry targeting a case file item (editor shape: no
 *       criterion, target in an {@code sr:reference} extension)
 *       becomes an enforcer plan item gated by that sentry, upserting
 *       the variable (create when absent, update when present) with
 *       the multiplicity check. The editor XML cannot distinguish a
 *       delete target from create/update, so upsert is the honest
 *       compile (documented partial).</li>
 * </ul>
 * Shapes with no safe compile block deploy with a clear 422: a
 * {@code delete} on-part (the engine's variable listener has no
 * delete change type, so the sentry could never fire — modeling it
 * as update would be fake), an unknown transition, an invalid
 * multiplicity, a sentry referencing an unknown case file item, and
 * variable-name collisions after flattening/sanitising.
 */
@Component
public class CaseFileCompiler {

    private static final String FLOWABLE_CMMN_NS = "http://flowable.org/cmmn";
    static final Set<String> MULTIPLICITIES = Set.of(
            "ExactlyOne", "ZeroOrOne", "ZeroOrMore", "OneOrMore",
            "Unspecified");
    private static final Map<String, String> CHANGE_TYPES = Map.of(
            "create", "create",
            "update", "update",
            "replace", "update",
            "addChild", "update",
            "removeChild", "update",
            "addReference", "update",
            "removeReference", "update");

    /** One flattened case file item and its compiled variable. */
    private record Item(String id, String variable, String multiplicity) {
    }

    public String compile(String xml) {
        if (xml == null || !xml.contains("caseFileItem")) {
            return xml;
        }
        Document document;
        try {
            document = XmlDom.parse(xml);
        } catch (Exception e) {
            return xml;
        }
        List<Element> itemElements = XmlDom.elements(document, "caseFileItem");
        if (itemElements.isEmpty()) {
            return xml;
        }
        Map<String, Item> items = collectItems(document, itemElements);
        Element planModel = XmlDom.elements(document, "casePlanModel")
                .stream().findFirst().orElse(null);
        if (planModel == null) {
            throw notCompilable("case", "case file items exist but the "
                    + "case has no casePlanModel to compile them into");
        }
        Set<String> used = XmlDom.ids(document);
        compileSentries(document, items, used);
        addEnforcer(document, planModel, "caseFileInit", "init",
                new ArrayList<>(items.values()), used, null);
        // Remove the OMG case file shapes the engine cannot run.
        for (Element model : XmlDom.elements(document, "caseFileModel")) {
            XmlDom.remove(model);
        }
        for (Element definition : XmlDom.elements(document,
                "caseFileItemDefinition")) {
            XmlDom.remove(definition);
        }
        items.keySet().forEach(id -> XmlDom.removeDi(document, id));
        try {
            return XmlDom.serialize(document);
        } catch (Exception e) {
            throw new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                    "Case file compile failed: " + e.getMessage());
        }
    }

    /** Flattens nested items to variables, validating multiplicity. */
    private Map<String, Item> collectItems(Document document,
                                           List<Element> itemElements) {
        Map<String, Item> items = new LinkedHashMap<>();
        Map<String, String> variableOwners = new HashMap<>();
        for (Element element : itemElements) {
            String id = XmlDom.attr(element, "id");
            if (id == null) {
                throw notCompilable("caseFileItem", "case file item has no id");
            }
            // Raw value: MultiplicityEnum preserve, so
            // " ExactlyOne " must not trim into validity.
            String multiplicity = element.hasAttribute("multiplicity")
                    ? element.getAttribute("multiplicity") : null;
            if (multiplicity == null) {
                multiplicity = "Unspecified";
            }
            // MRR-359 / IDREF83: MultiplicityEnum is a
            // string restriction (whiteSpace preserve), so
            // Bogus / " ExactlyOne " is XSD-invalid and
            // strips to the XSD default Unspecified like
            // the other model enums (MRR-347); this compiler
            // runs before ModelTypeTaskCompiler, so it reads
            // the default itself. Unknown is XSD-valid but
            // the enforcer cannot run it — that own-decision
            // block stays below.
            if (!MULTIPLICITIES.contains(multiplicity)
                    && !"Unknown".equals(multiplicity)) {
                multiplicity = "Unspecified";
            }
            if (!MULTIPLICITIES.contains(multiplicity)) {
                throw new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                        "CMMN deploy blocked: case file item '" + id
                                + "' has invalid multiplicity '"
                                + multiplicity + "' ("
                                + ProblemIds.CMMN_CASE_FILE_MULTIPLICITY_INVALID
                                + "); expected one of " + MULTIPLICITIES);
            }
            // Nested items flatten as parent_child variables.
            List<String> path = new ArrayList<>();
            Element current = element;
            while (current != null
                    && "caseFileItem".equals(current.getLocalName())) {
                path.add(0, XmlDom.sanitize(current.getAttribute("id")));
                current = current.getParentNode() instanceof Element parent
                        ? parent : null;
            }
            String variable = String.join("_", path);
            if (variable.isBlank() || Character.isDigit(variable.charAt(0))) {
                variable = "caseFile_" + variable;
            }
            String owner = variableOwners.putIfAbsent(variable, id);
            if (owner != null && !owner.equals(id)) {
                throw notCompilable(id, "case file items '" + owner
                        + "' and '" + id + "' both compile to case "
                        + "variable '" + variable + "'");
            }
            items.put(id, new Item(id, variable, multiplicity));
        }
        return items;
    }

    private void compileSentries(Document document, Map<String, Item> items,
                                 Set<String> used) {
        // Which sentries are entry criteria (listener must be required
        // so auto-complete waits) vs exit criteria.
        Set<String> entrySentries = new HashSet<>();
        Set<String> exitSentries = new HashSet<>();
        for (Element criterion : XmlDom.elements(document, "entryCriterion")) {
            entrySentries.add(criterion.getAttribute("sentryRef"));
        }
        for (Element criterion : XmlDom.elements(document, "exitCriterion")) {
            exitSentries.add(criterion.getAttribute("sentryRef"));
        }
        Map<String, String> listenerPlanItems = new HashMap<>();
        for (Element sentry : XmlDom.elements(document, "sentry")) {
            String sentryId = sentry.getAttribute("id");
            Element container = sentry.getParentNode() instanceof Element parent
                    ? parent : null;
            for (Element onPart : XmlDom.children(sentry, "caseFileItemOnPart")) {
                String sourceRef = XmlDom.attr(onPart, "sourceRef");
                Item item = sourceRef == null ? null : items.get(sourceRef);
                if (item == null) {
                    throw notCompilable(sentryId, "sentry on-part references "
                            + "unknown case file item '" + sourceRef + "'");
                }
                String transition = XmlDom.childText(onPart, "standardEvent");
                transition = transition == null ? "create" : transition.trim();
                if ("delete".equals(transition)) {
                    throw new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                            "CMMN deploy blocked: sentry '" + sentryId
                                    + "' waits for case file item '"
                                    + item.id() + "' delete ("
                                    + ProblemIds.CMMN_CASE_FILE_TRANSITION_NOT_SUPPORTED
                                    + "): the OSS variable event listener "
                                    + "has no delete change type, so the "
                                    + "sentry could never fire; model the "
                                    + "delete as an explicit variable "
                                    + "update or remove the sentry");
                }
                String changeType = CHANGE_TYPES.get(transition);
                if (changeType == null) {
                    throw new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                            "CMMN deploy blocked: sentry '" + sentryId
                                    + "' case file transition '"
                                    + transition + "' is not supported ("
                                    + ProblemIds.CMMN_CASE_FILE_TRANSITION_NOT_SUPPORTED
                                    + "); supported: " + CHANGE_TYPES.keySet());
                }
                boolean required = entrySentries.contains(sentryId)
                        || !exitSentries.contains(sentryId);
                String listenerKey = item.variable() + "|" + changeType
                        + "|" + required + "|"
                        + (container == null ? "" : container.getAttribute("id"));
                String planItemId = listenerPlanItems.get(listenerKey);
                if (planItemId == null && container != null) {
                    planItemId = addVariableListener(document, container,
                            item, changeType, required, used);
                    listenerPlanItems.put(listenerKey, planItemId);
                }
                Element planItemOnPart = XmlDom.create(document, onPart,
                        "planItemOnPart");
                planItemOnPart.setAttribute("id",
                        XmlDom.uniqueId(used, onPart.getAttribute("id")
                                + "_compiled"));
                planItemOnPart.setAttribute("sourceRef", planItemId);
                Element standardEvent = XmlDom.create(document, onPart,
                        "standardEvent");
                standardEvent.setTextContent("occur");
                planItemOnPart.appendChild(standardEvent);
                sentry.insertBefore(planItemOnPart, onPart);
                XmlDom.remove(onPart);
            }
            String targetId = sentryTargetId(sentry);
            if (targetId != null) {
                Item item = items.get(targetId);
                if (item == null) {
                    throw notCompilable(sentryId, "sentry targets unknown "
                            + "case file item '" + targetId + "'");
                }
                if (container != null) {
                    addEnforcer(document, container,
                            sentryId + "_caseFileTask", "upsert",
                            List.of(item), used, sentryId);
                }
            }
        }
    }

    /** Editor shape: sentry target case file item in sr:reference. */
    private String sentryTargetId(Element sentry) {
        for (Element extension : XmlDom.children(sentry, "extensionElements")) {
            for (Element value : XmlDom.children(extension, null)) {
                String target = XmlDom.attrByLocalName(value, "sentryTargetId");
                if (target != null) {
                    return target;
                }
            }
        }
        return null;
    }

    /** Variable event listener definition + plan item in {@code container}. */
    private String addVariableListener(Document document, Element container,
                                       Item item, String changeType,
                                       boolean required, Set<String> used) {
        Element root = document.getDocumentElement();
        if (!root.hasAttribute("xmlns:flowable")) {
            root.setAttribute("xmlns:flowable", FLOWABLE_CMMN_NS);
        }
        String definitionId = XmlDom.uniqueId(used,
                item.id() + "_" + changeType + "_listener");
        Element definition = XmlDom.create(document, container, "eventListener");
        definition.setAttribute("id", definitionId);
        definition.setAttribute("name", item.id() + " " + changeType);
        definition.setAttributeNS(FLOWABLE_CMMN_NS, "flowable:variableName",
                item.variable());
        definition.setAttributeNS(FLOWABLE_CMMN_NS,
                "flowable:variableChangeType", changeType);
        container.appendChild(definition);

        String planItemId = XmlDom.uniqueId(used, "pi_" + definitionId);
        Element planItem = XmlDom.create(document, container, "planItem");
        planItem.setAttribute("id", planItemId);
        planItem.setAttribute("definitionRef", definitionId);
        if (required) {
            Element control = XmlDom.create(document, container, "itemControl");
            Element rule = XmlDom.create(document, container, "requiredRule");
            Element condition = XmlDom.create(document, container, "condition");
            condition.setTextContent("${true}");
            rule.appendChild(condition);
            control.appendChild(rule);
            planItem.appendChild(control);
        }
        insertPlanItem(container, planItem);
        return planItemId;
    }

    /**
     * Enforcer task definition + plan item; when {@code sentryId} is
     * given the plan item is gated by that sentry (entry criterion).
     */
    private void addEnforcer(Document document, Element container,
                             String definitionBaseId, String operation,
                             List<Item> items, Set<String> used,
                             String sentryId) {
        Element root = document.getDocumentElement();
        if (!root.hasAttribute("xmlns:flowable")) {
            root.setAttribute("xmlns:flowable", FLOWABLE_CMMN_NS);
        }
        String definitionId = XmlDom.uniqueId(used, definitionBaseId);
        Element definition = XmlDom.create(document, container, "task");
        definition.setAttribute("id", definitionId);
        definition.setAttribute("name", "Case file " + operation);
        definition.setAttributeNS(FLOWABLE_CMMN_NS, "flowable:type", "java");
        definition.setAttributeNS(FLOWABLE_CMMN_NS,
                "flowable:delegateExpression",
                "${" + CaseFileEnforcer.BEAN_NAME + "}");
        Element extension = XmlDom.create(document, container,
                "extensionElements");
        addField(document, extension, "operation", operation);
        StringBuilder spec = new StringBuilder();
        for (Item item : items) {
            if (!spec.isEmpty()) {
                spec.append(';');
            }
            spec.append(item.variable()).append(':').append(item.multiplicity());
        }
        addField(document, extension, "caseFileItems", spec.toString());
        definition.appendChild(extension);
        container.appendChild(definition);

        Element planItem = XmlDom.create(document, container, "planItem");
        planItem.setAttribute("id", XmlDom.uniqueId(used, "pi_" + definitionId));
        planItem.setAttribute("definitionRef", definitionId);
        if (sentryId != null) {
            Element criterion = XmlDom.create(document, container,
                    "entryCriterion");
            criterion.setAttribute("id",
                    XmlDom.uniqueId(used, sentryId + "_caseFileCriterion"));
            criterion.setAttribute("sentryRef", sentryId);
            planItem.appendChild(criterion);
        }
        insertPlanItem(container, planItem);
    }

    private void addField(Document document, Element extension, String name,
                          String value) {
        Element field = document.createElementNS(FLOWABLE_CMMN_NS,
                "flowable:field");
        field.setAttribute("name", name);
        field.setAttribute("stringValue", value);
        extension.appendChild(field);
    }

    /** Plan items come before sentries/definitions in a stage sequence. */
    private void insertPlanItem(Element container, Element planItem) {
        Element afterLast = null;
        for (Element child : XmlDom.children(container, null)) {
            if ("planItem".equals(child.getLocalName())) {
                afterLast = child;
            }
        }
        if (afterLast != null) {
            container.insertBefore(planItem, afterLast.getNextSibling());
        } else if (container.getFirstChild() != null) {
            container.insertBefore(planItem, container.getFirstChild());
        } else {
            container.appendChild(planItem);
        }
    }

    private EngineException notCompilable(String id, String reason) {
        return new EngineException(ErrorCodes.DEPLOY_FAILED, 422,
                "CMMN deploy blocked: case file '" + id
                        + "' cannot be compiled for the OSS engine ("
                        + ProblemIds.CMMN_CASE_FILE_NOT_COMPILABLE
                        + "): " + reason);
    }
}
