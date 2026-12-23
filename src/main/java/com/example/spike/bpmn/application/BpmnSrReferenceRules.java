package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.ModelElementCatalog;
import com.example.spike.engineshared.api.SrReferenceKeySyntax;
import com.example.spike.engineshared.api.XmlDom;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.ReferenceCatalogPort;
import tools.jackson.databind.JsonNode;

/**
 * sr:reference rules of {@link BpmnValidator}: send tasks and the
 * graph/XML service-reference agreement.
 *
 * <p>Step 7f validator registry split: rule methods moved
 * verbatim from BpmnValidator; only the explicit
 * {@link BpmnValidationContext} parameter, ctx field access
 * and cross-family qualification changed. Problem order,
 * message and severity are behaviour and unchanged.
 */
final class BpmnSrReferenceRules {

    private BpmnSrReferenceRules() {
    }

    /**
     * Send-task implementation the engine accepts (REV-IDREF9,
     * probe 2026-12-22): a notification/decision/audit reference
     * the deploy compiler rewrites, {@code flowable:type="mail"}
     * with a recipient field (to/cc/bcc) and a content field
     * (text/html), or {@code implementation="##WebService"}.
     * A delegate/class/expression/messageRef alone and every
     * other type (http/shell/camel/...) fail deploy with an
     * invalid-implementation/type message while validate stayed
     * clean, so validate names the missing piece first.
     * businessRuleTask is a separate finding and not touched.
     */
    static void validateXmlSendTasks(BpmnValidationContext ctx, 
            org.w3c.dom.Document document,
            List<ValidationProblem> problems) {
        for (org.w3c.dom.Element element
                : XmlDom.elements(document, "sendTask")) {
            if (!BpmnXmlStructureRules.isBpmnElement(element)) {
                continue;
            }
            String id = BpmnXmlStructureRules.blankToNull(element.getAttribute("id"));
            String label = id == null ? "sendTask" : "'" + id + "'";
            Map<String, String> reference =
                    ModelElementCatalog.srReference(element);
            if (reference.containsKey("notificationKey")
                    || reference.containsKey("decisionServiceKey")
                    || "true".equals(reference.get("auditTask"))) {
                // Kind/conflict/tenant checks live in
                // validateXmlSrReferences (REV-IDREF10).
                continue;
            }
            String type = null;
            var attrs = element.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                var attr = attrs.item(i);
                String local = attr.getLocalName() == null
                        ? attr.getNodeName() : attr.getLocalName();
                if ("type".equals(local)
                        && attr.getNamespaceURI() != null
                        && !attr.getNamespaceURI().isBlank()) {
                    type = BpmnXmlStructureRules.blankToNull(attr.getNodeValue());
                }
            }
            if (type != null && !"mail".equals(type)) {
                problems.add(ValidationProblem.error(
                        ProblemIds
                                .BPMN_SEND_TASK_IMPLEMENTATION_INVALID,
                        "Send task " + label + " has type '" + type
                                + "', which a send task cannot "
                                + "execute; deploy is blocked "
                                + "until it sends mail or uses a "
                                + "notification"));
                continue;
            }
            if ("mail".equals(type)) {
                Set<String> fields = new HashSet<>();
                for (org.w3c.dom.Element extensions
                        : XmlDom.children(element,
                                "extensionElements")) {
                    for (org.w3c.dom.Element field
                            : XmlDom.children(extensions, "field")) {
                        fields.add(field.getAttribute("name"));
                    }
                }
                boolean recipient = fields.contains("to")
                        || fields.contains("cc")
                        || fields.contains("bcc");
                boolean content = fields.contains("text")
                        || fields.contains("html");
                if (!recipient || !content) {
                    problems.add(ValidationProblem.error(
                            ProblemIds
                                    .BPMN_SEND_TASK_IMPLEMENTATION_INVALID,
                            "Send task " + label
                                    + " sends mail without "
                                    + (!recipient && !content
                                            ? "a recipient or "
                                                    + "content"
                                            : !recipient
                                                    ? "a recipient"
                                                    : "content")
                                    + "; deploy is blocked "
                                    + "until a recipient "
                                    + "(to/cc/bcc) and content "
                                    + "(text/html) are set"));
                }
                continue;
            }
            if ("##WebService".equals(
                    element.getAttribute("implementation"))) {
                continue;
            }
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_SEND_TASK_IMPLEMENTATION_INVALID,
                    "Send task " + label
                            + " has no valid implementation; a "
                            + "message, delegate or expression "
                            + "alone cannot send, deploy is "
                            + "blocked until it sends mail with "
                            + "a recipient and content or uses a "
                            + "notification"));
        }
    }

    /**
     * sr:reference task kinds the deploy compiler rewrites
     * (REV-IDREF10, probe 2026-12-22): an audit task without an
     * auditType, two kinds on one node (audit + notification/
     * decision, notification + decision, decision service +
     * decision table) and a blank notification/decision key
     * fail deploy in {@link ModelTypeTaskCompiler} or silently
     * run only one kind, and a notification/decision key naming
     * nothing in the tenant fails process start — while validate
     * stayed clean because the send-task guard continued on any
     * sr reference. One task carries one kind; the runtime seeds
     * count as existing (ensureSeed creates them per tenant on
     * first use) so validate does not depend on whether the seed
     * has materialised yet. Cross-tenant keys get the same
     * "does not exist in this tenant" message as missing keys
     * (fail-closed, no existence leak, §7.4).
     */
    static void validateXmlSrReferences(BpmnValidationContext ctx, String tenantId,
            org.w3c.dom.Document document,
            List<ValidationProblem> problems) {
        for (org.w3c.dom.Element element
                : XmlDom.allElements(document)) {
            String localName = element.getLocalName();
            if (localName == null || !BpmnXmlStructureRules.isBpmnElement(element)
                    || ModelElementCatalog.hasExtensionAncestor(element)) {
                continue;
            }
            Map<String, String> reference =
                    ModelElementCatalog.srReference(element);
            if (reference.isEmpty()) {
                continue;
            }
            String id = BpmnXmlStructureRules.blankToNull(element.getAttribute("id"));
            String label = id == null ? localName : "'" + id + "'";
            // MRR-289 / IDREF29: merged references, conflicting
            // duplicate attribute blocks instead of first-wins.
            List<String> conflicts = ModelElementCatalog.srReferenceConflicts(element);
            if (!conflicts.isEmpty()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_TASK_REFERENCE_CONFLICT,
                        "Task " + label + " carries conflicting "
                                + "sr:reference values for '"
                                + String.join("', '", conflicts)
                                + "'; keep one value per attribute "
                                + "before deploying"));
            }
            String notificationKey = BpmnXmlStructureRules.blankToNull(
                    reference.get("notificationKey"));
            String decisionServiceKey = BpmnXmlStructureRules.blankToNull(
                    reference.get("decisionServiceKey"));
            boolean audit = "true".equals(
                    reference.get("auditTask"));
            if (!ModelElementCatalog.SUPPORTED_ELEMENTS
                    .contains(localName)) {
                // IDREF22: the compiler does not rewrite this
                // element, so a notification/decision/audit
                // reference here would deploy and silently never
                // run. Other sr attributes stay valid metadata.
                if (notificationKey != null
                        || decisionServiceKey != null || audit) {
                    problems.add(ValidationProblem.error(
                            ProblemIds
                                    .BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT,
                            "Task " + label + " (" + localName
                                    + ") carries a notification/"
                                    + "decision/audit reference that "
                                    + "cannot run on this element; "
                                    + "move the reference to a "
                                    + "service, send, decision or "
                                    + "audit task, or remove it "
                                    + "before deploying"));
                }
                continue;
            }
            if (reference.containsKey("notificationKey")
                    && notificationKey == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_TASK_REFERENCE_KEY_BLANK,
                        "Task " + label + " has a blank "
                                + "notification key; set the "
                                + "notification or remove the "
                                + "reference before deploying"));
            }
            if (reference.containsKey("decisionServiceKey")
                    && decisionServiceKey == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_TASK_REFERENCE_KEY_BLANK,
                        "Task " + label + " has a blank "
                                + "decision service key; set "
                                + "the decision service or "
                                + "remove the reference before "
                                + "deploying"));
            }
            // IDREF18: expression keys (${...} and #{...} alike)
            // are exempt from existence checks because the
            // delegate evaluates them, so parse them here: a
            // malformed expression must fail validate with a
            // clear code, not start with a generic message.
            BpmnXmlReferenceRules.validateSrExpressionKey(ctx, label, "notification",
                    notificationKey, problems);
            BpmnXmlReferenceRules.validateSrExpressionKey(ctx, label, "decision service",
                    decisionServiceKey, problems);
            if (audit && BpmnXmlStructureRules.blankToNull(
                    reference.get("auditType")) == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_AUDIT_TYPE_MISSING,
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
                        ProblemIds.BPMN_TASK_REFERENCE_CONFLICT,
                        "Task " + label + " is both "
                                + String.join(" and ", kinds)
                                + "; choose one"));
            }
            if (decisionServiceKey != null && BpmnXmlStructureRules.blankToNull(
                    reference.get("decisionKey")) != null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_DECISION_REFERENCE_CONFLICT,
                        "Task " + label + " references both "
                                + "a decision table and a "
                                + "decision service; choose "
                                + "one"));
            }
            if (notificationKey != null
                    && !SrReferenceKeySyntax
                            .isExpression(notificationKey)
                    && tenantId != null
                    && ctx.notificationCatalog != null
                    && !ctx.notificationCatalog.resolvable(
                            tenantId, notificationKey,
                            ReferenceCatalogPort.Kind.NOTIFICATION,
                            ReferenceCatalogPort.SeedPolicy
                                    .COUNT_AS_EXISTING)) {
                BpmnXmlReferenceRules.addReferenceProblemOnce(ctx, problems, ProblemIds
                        .BPMN_NOTIFICATION_REFERENCE_NOT_FOUND,
                        id, notificationKey,
                        "Task " + label + " notification '"
                                + notificationKey + "' does "
                                + "not exist in this tenant; "
                                + "deploy is blocked until "
                                + "the notification exists or "
                                + "the reference is removed");
            }
            if (decisionServiceKey != null
                    && !SrReferenceKeySyntax
                            .isExpression(decisionServiceKey)
                    && tenantId != null
                    && ctx.decisionCatalog != null
                    && !ctx.decisionCatalog.resolvable(
                            tenantId, decisionServiceKey,
                            ReferenceCatalogPort.Kind
                                    .DECISION_SERVICE,
                            ReferenceCatalogPort.SeedPolicy
                                    .COUNT_AS_EXISTING,
                            BpmnXmlReferenceRules.seedDmnPresent(ctx, tenantId))) {
                BpmnXmlReferenceRules.addReferenceProblemOnce(ctx, problems, ProblemIds
                        .BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND,
                        id, decisionServiceKey,
                        "Task " + label + " decision service '"
                                + decisionServiceKey + "' "
                                + "does not exist in this "
                                + "tenant; deploy is blocked "
                                + "until the decision service "
                                + "exists or the reference is "
                                + "removed");
            }
        }
    }

    /** sr:reference attributes by XML element id (graph/XML agreement). */
    static Map<String, Map<String, String>> xmlSrById(BpmnValidationContext ctx, String xml) {
        Map<String, Map<String, String>> byId = new HashMap<>();
        if (xml == null || xml.isBlank()) {
            return byId;
        }
        try {
            var document = XmlDom.parse(xml);
            for (org.w3c.dom.Element element
                    : XmlDom.allElements(document)) {
                String id = BpmnXmlStructureRules.blankToNull(element.getAttribute("id"));
                if (id != null && BpmnXmlStructureRules.isBpmnElement(element)
                        && !ModelElementCatalog.hasExtensionAncestor(element)) {
                    byId.putIfAbsent(id, ModelElementCatalog.srReference(element));
                }
            }
        } catch (Exception e) {
            return Map.of(); // malformed XML is reported separately
        }
        return byId;
    }

    /**
     * Graph-side sr:reference check (MRR-284 / IDREF27), mirroring
     * CmmnValidator.validateGraphSrReference: notification /
     * decision / audit props on a graph node are judged exactly
     * like the XML sr:reference — unsupported element, malformed
     * expression, ghost key, kind conflict — and must agree with
     * the XML, because deploy runs the XML: a graph-only
     * reference would silently never run (§7.1, graph/XML same
     * data). Identical graph/XML messages dedupe to one line.
     */
    static void validateGraphSrReference(BpmnValidationContext ctx, String tenantId, String id,
            String type, JsonNode node, String xml,
            Map<String, Map<String, String>> xmlSrById,
            List<ValidationProblem> problems) {
        String notificationKey = BpmnGraphRules.propsText(ctx, node, "notificationKey");
        String decisionServiceKey =
                BpmnGraphRules.propsText(ctx, node, "decisionServiceKey");
        boolean audit = "audittask".equals(type)
                || "true".equals(BpmnGraphRules.propsText(ctx, node, "auditTask"));
        if (notificationKey == null && decisionServiceKey == null
                && !audit) {
            return;
        }
        String label = "'" + id + "'";
        boolean supported = Set.of("servicetask", "sendtask", "task",
                "dmntask", "businessruletask", "audittask",
                "decisiontask").contains(type);
        if (!supported) {
            problems.add(ValidationProblem.error(
                    ProblemIds
                            .BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT,
                    "Task " + label + " (" + canonicalGraphType(type)
                            + ") carries a notification/"
                            + "decision/audit reference that "
                            + "cannot run on this element; "
                            + "move the reference to a "
                            + "service, send, decision or "
                            + "audit task, or remove it "
                            + "before deploying"));
            return;
        }
        BpmnXmlReferenceRules.validateSrExpressionKey(ctx, label, "notification",
                notificationKey, problems);
        BpmnXmlReferenceRules.validateSrExpressionKey(ctx, label, "decision service",
                decisionServiceKey, problems);
        if (audit && !"audittask".equals(type)
                && BpmnGraphRules.propsText(ctx, node, "auditType") == null) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_AUDIT_TYPE_MISSING,
                    "Audit task " + label + " has no audit "
                            + "type; deploy is blocked until "
                            + "it is set"));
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
                    ProblemIds.BPMN_TASK_REFERENCE_CONFLICT,
                    "Task " + label + " is both "
                            + String.join(" and ", kinds)
                            + "; choose one"));
        }
        boolean dmnGraph = "dmntask".equals(type)
                || "businessruletask".equals(type);
        if (!dmnGraph && decisionServiceKey != null
                && BpmnGraphRules.propsText(ctx, node, "decisionKey") != null) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_DECISION_REFERENCE_CONFLICT,
                    "Task " + label + " references both "
                            + "a decision table and a decision "
                            + "service; choose one"));
        }
        if (notificationKey != null
                && !SrReferenceKeySyntax.isExpression(notificationKey)
                && tenantId != null && ctx.notificationCatalog != null
                && !ctx.notificationCatalog.resolvable(
                        tenantId, notificationKey,
                        ReferenceCatalogPort.Kind.NOTIFICATION,
                        ReferenceCatalogPort.SeedPolicy
                                .COUNT_AS_EXISTING)) {
            BpmnXmlReferenceRules.addReferenceProblemOnce(ctx, problems, ProblemIds
                    .BPMN_NOTIFICATION_REFERENCE_NOT_FOUND,
                    id, notificationKey,
                    "Task " + label + " notification '"
                            + notificationKey + "' does "
                            + "not exist in this tenant; "
                            + "deploy is blocked until "
                            + "the notification exists or "
                            + "the reference is removed");
        }
        if (!dmnGraph && decisionServiceKey != null
                && !SrReferenceKeySyntax
                        .isExpression(decisionServiceKey)
                && tenantId != null
                && ctx.decisionCatalog != null
                && !ctx.decisionCatalog.resolvable(
                        tenantId, decisionServiceKey,
                        ReferenceCatalogPort.Kind.DECISION_SERVICE,
                        ReferenceCatalogPort.SeedPolicy
                                .COUNT_AS_EXISTING,
                        BpmnXmlReferenceRules.seedDmnPresent(ctx, tenantId))) {
            BpmnXmlReferenceRules.addReferenceProblemOnce(ctx, problems, ProblemIds
                    .BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND,
                    id, decisionServiceKey,
                    "Task " + label + " decision service '"
                            + decisionServiceKey + "' "
                            + "does not exist in this "
                            + "tenant; deploy is blocked "
                            + "until the decision service "
                            + "exists or the reference is "
                            + "removed");
        }
        // Graph/XML agreement: deploy compiles the delegate from
        // the XML sr:reference, so a graph reference the XML does
        // not carry (or carries differently) never runs.
        if (xml == null || xml.isBlank()
                || !xmlSrById.containsKey(id)) {
            return;
        }
        Map<String, String> xmlRef = xmlSrById.get(id);
        checkGraphXmlSr(ctx, id, "notification", notificationKey,
                xmlRef.get("notificationKey"), problems);
        if (!dmnGraph) {
            // dmntask/businessruletask decision mismatch is named
            // by the decision check in validateExtended already.
            checkGraphXmlSr(ctx, id, "decision service",
                    decisionServiceKey,
                    xmlRef.get("decisionServiceKey"), problems);
        }
        if (audit && !"true".equals(xmlRef.get("auditTask"))) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                    "Task '" + id + "' is an audit task in the "
                            + "diagram but the XML does not carry "
                            + "that reference; deploying the XML "
                            + "would not run the audit task"));
        }
    }

    static void checkGraphXmlSr(BpmnValidationContext ctx, String id, String kind,
            String graphKey, String xmlKey,
            List<ValidationProblem> problems) {
        if (graphKey != null && !graphKey.equals(
                xmlKey == null ? null : xmlKey.trim())) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                    "Task '" + id + "' references " + kind + " '"
                            + graphKey + "' in the diagram but "
                            + "the XML does not carry that "
                            + "reference; deploying the XML would "
                            + "not run the " + kind));
        }
    }

    /** Graph type (lowercase) named as its XML element, so graph
     *  and XML problems dedupe to one line. */
    static String canonicalGraphType(String type) {
        return switch (type) {
            case "usertask" -> "userTask";
            case "servicetask" -> "serviceTask";
            case "sendtask" -> "sendTask";
            case "scripttask" -> "scriptTask";
            case "businessruletask" -> "businessRuleTask";
            case "dmntask" -> "dmnTask";
            case "audittask" -> "auditTask";
            case "decisiontask" -> "decisionTask";
            case "callactivity" -> "callActivity";
            case "manualtask" -> "manualTask";
            case "receivetask" -> "receiveTask";
            default -> type;
        };
    }
}
