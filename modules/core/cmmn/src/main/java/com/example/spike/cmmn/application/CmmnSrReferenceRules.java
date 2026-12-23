package com.example.spike.cmmn.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import com.example.spike.engineshared.api.JsonNodes;
import com.example.spike.engineshared.api.XmlDom;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.SrReferenceKeySyntax;
import com.example.spike.engineshared.api.ModelElementCatalog;
import static com.example.spike.cmmn.application.CmmnValidationContext.PROCESS_TASK;
import static com.example.spike.cmmn.application.CmmnValidationContext.DECISION_TASK;
import static com.example.spike.cmmn.application.CmmnValidationContext.normalizedType;
import static com.example.spike.cmmn.application.CmmnValidationContext.propsText;
import static com.example.spike.cmmn.application.CmmnValidationContext.blankToNull;
import static com.example.spike.cmmn.application.CmmnValidationContext.propsBoolean;

/**
 * sr:reference and XML decision/process task rules (registry phases {@code graph}/{@code xml}).
 * Method bodies moved verbatim from {@code CmmnValidator} (step 7f);
 * execution order lives only in the {@code CmmnValidator} rule
 * registry — never sort or regroup rules by phase.
 */
final class CmmnSrReferenceRules {

    private CmmnSrReferenceRules() {
    }

    /**
     * sr:reference task kinds (W2-BPMN-REV-IDREF15): the shared
     * deploy compiler rejects a task carrying two kinds (audit +
     * notification/decision, notification + decision, decision
     * service + decision table), an audit task without auditType
     * and a blank key with 422, and a ghost notification/decision
     * fails at case start — so validate names all of them first,
     * in the editor graph and in the XML alike, mirroring
     * BpmnValidator (§7.1). Identical graph/XML messages dedupe
     * to one line in {@link #validate}.
     */
    static void validateGraphSrReference(CmmnValidationContext ctx, String tenantId,
            String id, String type, JsonNode node,
            List<ValidationProblem> problems) {
        Map<String, String> reference = new HashMap<>();
        for (String field : List.of("notificationKey",
                "decisionServiceKey", "decisionKey", "auditType")) {
            String value = propsText(node, field);
            if (value != null) {
                reference.put(field, value);
            }
        }
        if ("audittask".equals(type)
                || "true".equals(propsText(node, "auditTask"))
                || propsBoolean(node, "auditTask")) {
            reference.put("auditTask", "true");
        }
        if (DECISION_TASK.equals(type)) {
            // Decision table + service on a decision task is
            // already named by the decision reference check
            // above; do not report it twice.
            reference.remove("decisionKey");
        }
        if (!reference.isEmpty()) {
            // Graph types the compiler rewrites (editor service/
            // decision/audit tasks all deploy as cmmn:task or
            // decisionTask); human/process/case tasks and every
            // other node type cannot run an sr kind (IDREF22).
            // A node with no type cannot be shown to run the
            // reference (IDREF27): only the compiler-rewritten
            // types are supported, null included in the block.
            boolean supported = type != null && List.of("task",
                    "servicetask", "decisiontask", "audittask")
                    .contains(type);
            validateSrReference(ctx, tenantId, id, type, supported,
                    reference, List.of(), problems);
        }
    }

    static void validateXmlSrReferences(CmmnValidationContext ctx) {
        if (!ctx.xmlActive) {
            return;
        }
        String tenantId = ctx.tenantId;
        String xml = ctx.xml;
        List<ValidationProblem> problems = ctx.problems;
        org.w3c.dom.Document document;
        try {
            document = XmlDom.parse(xml);
        } catch (Exception e) {
            return; // not well-formed: reported already
        }
        for (org.w3c.dom.Element element
                : XmlDom.allElements(document)) {
            String localName = element.getLocalName();
            if (localName == null
                    || !ModelElementCatalog.isModelElement(element)
                    || ModelElementCatalog.foreignModelElement(
                            element, "CMMN")
                    || ModelElementCatalog.hasExtensionAncestor(element)) {
                continue;
            }
            Map<String, String> reference =
                    ModelElementCatalog.srReference(element);
            if (reference.isEmpty()) {
                continue;
            }
            String id = element.getAttribute("id");
            validateSrReference(ctx, tenantId,
                    id == null || id.isBlank() ? localName : id,
                    localName,
                    ModelElementCatalog.SUPPORTED_ELEMENTS
                            .contains(localName),
                    reference,
                    ModelElementCatalog.srReferenceConflicts(element),
                    problems);
        }
    }

    /**
     * XML decisionTask check, graph/XML consistent (MRR-309/
     * 317/323, IDREF43/50 + residual IDREF42): dual-form and
     * cross-attribute governing conflicts block instead of
     * DOM-order/precedence wins; a missing or ghost decision
     * reference is an error (MRR-253), not a draft warning —
     * deploy succeeded and case start failed; graph
     * decisionKey must equal the XML governing key because
     * deploy runs the XML. Vendor-namespace decisionTasks are
     * metadata (IDREF47/51). Messages match the graph check
     * so graph + XML dedupe to one line.
     */
    static void validateXmlDecisionTasks(CmmnValidationContext ctx) {
        if (!ctx.xmlActive) {
            return;
        }
        String tenantId = ctx.tenantId;
        JsonNode content = ctx.content;
        String xml = ctx.xml;
        List<ValidationProblem> problems = ctx.problems;
        CmmnReferenceChecker referenceChecker = ctx.referenceChecker;
        org.w3c.dom.Document document;
        try {
            document = XmlDom.parse(xml);
        } catch (Exception e) {
            return;
        }
        Map<String, String> graphRefs = new HashMap<>();
        Set<String> graphServiceIds = new HashSet<>();
        JsonNode nodes = JsonNodes.isObject(content)
                ? JsonNodes.array(content, "nodes") : null;
        if (JsonNodes.size(nodes) > 0) {
            for (JsonNode node : nodes) {
                String id = JsonNodes.text(node, "id");
                if (id == null || !DECISION_TASK.equals(
                        normalizedType(JsonNodes.text(node,
                                "type")))) {
                    continue;
                }
                String ref = propsText(node, "decisionKey",
                        "decisionTableKey", "decisionRef",
                        "decisionTableReferenceKey");
                graphRefs.put(id, ref == null || ref.isBlank()
                        ? null : ref.trim());
                if (propsText(node, "decisionServiceKey") != null) {
                    graphServiceIds.add(id);
                }
            }
        }
        for (org.w3c.dom.Element element
                : XmlDom.elements(document, "decisionTask")) {
            if (!ModelElementCatalog.isModelElement(element)
                    || ModelElementCatalog.foreignModelElement(
                            element, "CMMN")
                    || ModelElementCatalog.hasExtensionAncestor(element)) {
                continue;
            }
            String id = element.getAttribute("id");
            var reference = ModelElementCatalog.decisionReference(element);
            if (reference.conflict()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_TASK_REFERENCE_CONFLICT,
                        "Decision task '" + id
                                + "' carries conflicting decision "
                                + "reference values (attribute "
                                + "forms or governing attributes "
                                + "disagree); keep one decision "
                                + "value before deploying"));
                continue;
            }
            String governing = reference.governingTableKey();
            if (graphRefs.containsKey(id)) {
                String graphRef = graphRefs.get(id);
                if (graphRef != null
                        && !graphRef.equals(governing)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_CONTENT_XML_MISMATCH,
                            "Node '" + id + "' decision reference "
                                    + "is '" + graphRef
                                    + "' in the diagram but '"
                                    + governing + "' in the XML; "
                                    + "deploying the XML would run "
                                    + "a different decision than "
                                    + "the diagram shows"));
                } else if (graphServiceIds.contains(id)
                        && governing != null) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_CONTENT_XML_MISMATCH,
                            "Node '" + id + "' references a "
                                    + "decision service in the "
                                    + "diagram but decision '"
                                    + governing + "' in the XML; "
                                    + "deploying the XML would not "
                                    + "run the decision service"));
                }
            }
            if (governing == null) {
                if (reference.decisionServiceKey() == null
                        && !graphServiceIds.contains(id)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds
                                    .CMMN_DECISION_REFERENCE_MISSING,
                            "Node '" + id
                                    + "' has no decision reference"));
                }
                continue;
            }
            if (SrReferenceKeySyntax.isExpression(governing)) {
                SrReferenceKeySyntax.problem(governing)
                        .ifPresent(reason -> problems.add(
                                ValidationProblem.error(
                                        ProblemIds
                                                .CMMN_REFERENCE_KEY_INVALID,
                                        "Node '" + id
                                                + "' decision reference '"
                                                + governing
                                                + "' is not a valid "
                                                + "expression: "
                                                + reason)));
                continue;
            }
            if (!referenceChecker.decisionExists(tenantId,
                    governing)) {
                problems.add(ValidationProblem.error(
                        ProblemIds
                                .CMMN_DECISION_REFERENCE_NOT_FOUND,
                        "Node '" + id + "' decision reference '"
                                + governing
                                + "' does not exist in this tenant"
                                + "; create and deploy it in this tenant"
                                + " or change the reference"
                                + " — deploy is blocked"));
            }
        }
    }

    /**
     * Governing decision shape in the wrong model (MRR-322 /
     * IDREF52): a CMMN businessRuleTask or serviceTask
     * type=dmn cannot run in the CMMN engine — block clearly
     * instead of validate clean + compiler rewriting into a
     * shape nothing executes. Delegate sr kinds keep their
     * rewrite (IDREF26).
     */
    static void validateXmlWrongModelDecisionTasks(CmmnValidationContext ctx) {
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
        // MRR-327 / IDREF55: an element in the BPMN namespace
        // outside extension/vendor metadata cannot run in a
        // CMMN model — block clearly instead of judging it
        // governing (isModelElement accepted either model ns)
        // while the CMMN engine never executes it (§7.1).
        for (org.w3c.dom.Element element
                : XmlDom.allElements(document)) {
            if (ModelElementCatalog.foreignModelElement(
                    element, "CMMN")) {
                problems.add(ValidationProblem.error(
                        ProblemIds
                                .CMMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT,
                        "Element '"
                                + element.getAttribute("id")
                                + "' (" + element.getLocalName()
                                + ") is in the BPMN namespace and "
                                + "cannot run in a CMMN model; use "
                                + "the CMMN element for this step, "
                                + "or remove it before deploying"));
            }
        }
        for (String localName : List.of("businessRuleTask",
                "serviceTask")) {
            for (org.w3c.dom.Element element
                    : XmlDom.elements(document, localName)) {
                if (!ModelElementCatalog.isModelElement(element)
                        || ModelElementCatalog.foreignModelElement(element,
                                        "CMMN")
                        || ModelElementCatalog.hasExtensionAncestor(element)) {
                    continue;
                }
                var reference = ModelElementCatalog.decisionReference(element);
                boolean delegateKind = ModelElementCatalog.delegateKind(element);
                // MRR-332 / IDREF60: delegate wrong-model
                // shapes keep their rewrite, but their
                // cross-attribute conflict still blocks —
                // the compiler throws it, so exempting it
                // here was validate clean, deploy 422.
                if (reference.conflict()) {
                    problems.add(ValidationProblem.error(
                            ProblemIds
                                    .CMMN_TASK_REFERENCE_CONFLICT,
                            "Decision task '"
                                    + element.getAttribute("id")
                                    + "' carries conflicting "
                                    + "decision reference values "
                                    + "(attribute forms or "
                                    + "governing attributes "
                                    + "disagree); keep one "
                                    + "decision value before "
                                    + "deploying"));
                } else if (ModelElementCatalog.wrongModelDecision("CMMN", reference,
                                delegateKind)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds
                                    .CMMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT,
                            "Task '" + element.getAttribute("id")
                                    + "' (" + localName
                                    + ") carries a decision "
                                    + "reference that cannot run "
                                    + "in a CMMN model; use a "
                                    + "decision task for a "
                                    + "decision table, or remove "
                                    + "the reference before "
                                    + "deploying"));
                }
            }
        }
    }

    /**
     * XML processTask check, graph/XML consistent (MRR-285/290/
     * 291/292/298/299/303, IDREF28/30/34/37): the child process
     * must exist in the tenant and a missing processRef blocks
     * in every tenant including default (deploy would succeed
     * and start fail); every shape the engine/import carries —
     * processRef attribute in any form and the standard
     * processRefExpression child — is read through the shared
     * extractor, so a native child is not judged missing and
     * conflicting shapes block instead of DOM-order last-wins;
     * an expression is exempt from existence but syntax-checked,
     * exactly like the graph; and graph/XML governing processRef
     * must agree because deploy runs the XML. Same messages as
     * the graph check so graph + XML dedupe to one line.
     */
    static void validateXmlProcessTasks(CmmnValidationContext ctx) {
        if (!ctx.xmlActive) {
            return;
        }
        String tenantId = ctx.tenantId;
        JsonNode content = ctx.content;
        String xml = ctx.xml;
        List<ValidationProblem> problems = ctx.problems;
        CmmnReferenceChecker referenceChecker = ctx.referenceChecker;
        org.w3c.dom.Document document;
        try {
            document = XmlDom.parse(xml);
        } catch (Exception e) {
            return; // not well-formed: reported already
        }
        Map<String, String> graphRefs = graphProcessRefs(content);
        for (org.w3c.dom.Element element
                : XmlDom.elements(document, "processTask")) {
            if (!ModelElementCatalog.isModelElement(element)
                    || ModelElementCatalog.foreignModelElement(
                            element, "CMMN")
                    || ModelElementCatalog.hasExtensionAncestor(element)) {
                continue;
            }
            String id = element.getAttribute("id");
            var reference =
                    ModelElementCatalog.processReference(element);
            if (reference.conflict()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_TASK_REFERENCE_CONFLICT,
                        "Node '" + id + "' carries conflicting "
                                + "processRef values (attribute "
                                + "and/or processRefExpression "
                                + "child); keep one process "
                                + "reference before deploying"));
                continue;
            }
            String processRef = reference.governing();
            if (graphRefs.containsKey(id)) {
                String graphRef = graphRefs.get(id);
                if (!java.util.Objects.equals(graphRef, processRef)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_CONTENT_XML_MISMATCH,
                            "Node '" + id + "' process reference is '"
                                    + graphRef + "' in the diagram but '"
                                    + processRef + "' in the XML; "
                                    + "deploying the XML would run a "
                                    + "different process than the "
                                    + "diagram shows"));
                }
            }
            if (processRef == null) {
                problems.add(ValidationProblem.error(ProblemIds
                        .CMMN_PROCESS_REFERENCE_MISSING,
                        "Node '" + id
                                + "' has no process reference"));
                continue;
            }
            if (SrReferenceKeySyntax.isExpression(processRef)) {
                String ref = processRef;
                SrReferenceKeySyntax.problem(ref).ifPresent(reason ->
                        problems.add(ValidationProblem.error(
                                ProblemIds.CMMN_REFERENCE_KEY_INVALID,
                                "Node '" + id + "' process reference '"
                                        + ref
                                        + "' is not a valid expression: "
                                        + reason)));
                continue;
            }
            if (!referenceChecker.processExists(tenantId,
                    processRef)) {
                problems.add(ValidationProblem.error(ProblemIds
                        .CMMN_PROCESS_REFERENCE_NOT_FOUND,
                        "Node '" + id + "' process reference '"
                                + processRef
                                + "' does not exist in this tenant"
                                + "; create and deploy it in this tenant"
                                + " or change the reference"
                                + " — deploy is blocked"));
            }
        }
    }

    /** Graph processTask id -> process reference (null when unset). */
    static Map<String, String> graphProcessRefs(JsonNode content) {
        Map<String, String> refs = new HashMap<>();
        JsonNode nodes = JsonNodes.isObject(content)
                ? JsonNodes.array(content, "nodes") : null;
        if (JsonNodes.size(nodes) == 0) {
            return refs;
        }
        for (JsonNode node : nodes) {
            String id = JsonNodes.text(node, "id");
            if (id == null || !PROCESS_TASK.equals(
                    normalizedType(JsonNodes.text(node, "type")))) {
                continue;
            }
            String ref = propsText(node, "processKey",
                    "processDefinitionKey", "processRef",
                    "calledElement", "refKey", "referenceKey");
            refs.put(id, ref == null || ref.isBlank()
                    ? null : ref.trim());
        }
        return refs;
    }

    static void validateSrReference(CmmnValidationContext ctx, String tenantId, String id,
            String elementType, boolean supported,
            Map<String, String> reference, List<String> conflicts,
            List<ValidationProblem> problems) {
        CmmnReferenceChecker referenceChecker = ctx.referenceChecker;
        String label = "'" + id + "'";
        // MRR-289 / IDREF29: merged references, conflicting
        // duplicate attribute blocks instead of first-wins.
        if (!conflicts.isEmpty()) {
            problems.add(ValidationProblem.error(
                    ProblemIds.CMMN_TASK_REFERENCE_CONFLICT,
                    "Task " + label + " carries conflicting "
                            + "sr:reference values for '"
                            + String.join("', '", conflicts)
                            + "'; keep one value per attribute "
                            + "before deploying"));
        }
        String notificationKey = blankToNull(
                reference.get("notificationKey"));
        String decisionServiceKey = blankToNull(
                reference.get("decisionServiceKey"));
        boolean audit = "true".equals(reference.get("auditTask"));
        if (!supported) {
            // IDREF22 silent no-op: name the element instead of
            // letting deploy succeed with a reference that never
            // runs. Other sr attributes stay valid metadata.
            if (notificationKey != null
                    || decisionServiceKey != null || audit) {
                problems.add(ValidationProblem.error(
                        ProblemIds
                                .CMMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT,
                        "Task " + label + " ("
                                + canonicalElementType(elementType)
                                + ") carries a notification/"
                                + "decision/audit reference that "
                                + "cannot run on this element; "
                                + "move the reference to a "
                                + "service, send, decision or "
                                + "audit task, or remove it "
                                + "before deploying"));
            }
            return;
        }
        if (reference.containsKey("notificationKey")
                && notificationKey == null) {
            problems.add(ValidationProblem.error(
                    ProblemIds.CMMN_TASK_REFERENCE_KEY_BLANK,
                    "Task " + label + " has a blank notification "
                            + "key; set the notification or remove "
                            + "the reference before deploying"));
        }
        if (reference.containsKey("decisionServiceKey")
                && decisionServiceKey == null) {
            problems.add(ValidationProblem.error(
                    ProblemIds.CMMN_TASK_REFERENCE_KEY_BLANK,
                    "Task " + label + " has a blank decision "
                            + "service key; set the decision "
                            + "service or remove the reference "
                            + "before deploying"));
        }
        // IDREF18: ${...} and #{...} alike are exempt from
        // existence checks (the delegate evaluates them), so
        // parse them here instead.
        validateSrExpressionKey(label, "notification",
                notificationKey, problems);
        validateSrExpressionKey(label, "decision service",
                decisionServiceKey, problems);
        if (audit && blankToNull(reference.get("auditType"))
                == null) {
            problems.add(ValidationProblem.error(
                    ProblemIds.CMMN_AUDIT_TYPE_MISSING,
                    "Audit task " + label + " has no "
                            + "audit type; deploy is "
                            + "blocked until it is set"));
        }
        List<String> kinds = new ArrayList<>();
        if (audit) {
            kinds.add("an audit task");
        }
        if (notificationKey != null) {
            kinds.add("a notification task");
        }
        if (decisionServiceKey != null) {
            kinds.add("a decision task");
        }
        if (kinds.size() > 1) {
            problems.add(ValidationProblem.error(
                    ProblemIds.CMMN_TASK_REFERENCE_CONFLICT,
                    "Task " + label + " is both "
                            + String.join(" and ", kinds)
                            + "; choose one"));
        }
        if (decisionServiceKey != null && blankToNull(
                reference.get("decisionKey")) != null) {
            problems.add(ValidationProblem.error(
                    ProblemIds.CMMN_DECISION_REFERENCE_CONFLICT,
                    "Task " + label + " references both "
                            + "a decision table and a "
                            + "decision service; choose one"));
        }
        if (notificationKey != null
                && !SrReferenceKeySyntax
                        .isExpression(notificationKey)
                && !referenceChecker.notificationResolvable(
                        tenantId, notificationKey)) {
            problems.add(ValidationProblem.error(
                    ProblemIds
                            .CMMN_NOTIFICATION_REFERENCE_NOT_FOUND,
                    "Task " + label + " notification '"
                            + notificationKey + "' does not exist "
                            + "in this tenant; deploy is blocked "
                            + "until the notification exists or "
                            + "the reference is removed"));
        }
        if (decisionServiceKey != null
                && !SrReferenceKeySyntax
                        .isExpression(decisionServiceKey)
                && !referenceChecker.decisionServiceResolvable(
                        tenantId, decisionServiceKey)) {
            problems.add(ValidationProblem.error(
                    ProblemIds
                            .CMMN_DECISION_SERVICE_REFERENCE_NOT_FOUND,
                    "Task " + label + " decision service '"
                            + decisionServiceKey + "' does not "
                            + "exist in this tenant; deploy is "
                            + "blocked until the decision service "
                            + "exists or the reference is removed"));
        }
    }

    /** Graph type (lowercase) and XML tag name the same element
     *  identically, so graph + XML problems dedupe to one line. */
    static String canonicalElementType(String type) {
        if (type == null) {
            return "task";
        }
        return switch (type.toLowerCase(java.util.Locale.ROOT)) {
            case "humantask" -> "humanTask";
            case "processtask" -> "processTask";
            case "casetask" -> "caseTask";
            case "decisiontask" -> "decisionTask";
            case "servicetask" -> "serviceTask";
            case "scripttask" -> "scriptTask";
            case "httptask" -> "httpTask";
            case "audittask" -> "auditTask";
            default -> type;
        };
    }

    /** Malformed ${...}/#{...} sr key: clear validate error. */
    static void validateSrExpressionKey(String label, String kind,
            String key, List<ValidationProblem> problems) {
        if (key == null) {
            return;
        }
        SrReferenceKeySyntax.problem(key).ifPresent(reason ->
                problems.add(ValidationProblem.error(
                        ProblemIds
                                .CMMN_TASK_REFERENCE_EXPRESSION_INVALID,
                        "Task " + label + " " + kind + " key '"
                                + key + "' is not a valid "
                                + "expression: " + reason
                                + "; fix the expression or set a "
                                + "plain key before deploying")));
    }
}
