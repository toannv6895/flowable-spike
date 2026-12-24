package com.example.spike.bpmn.application;

import com.example.spike.engineshared.api.SrReferenceKeySyntax;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import com.example.spike.engineshared.api.EngineModelTypes;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.ReferenceCatalogPort;
import com.example.spike.engineshared.api.JsonNodes;
import com.example.spike.engineshared.api.RecordActionExtension;
import tools.jackson.databind.JsonNode;

/**
 * Extended graph rules of {@link BpmnValidator}: per-node reference,
 * compilable-shape, ad-hoc and standard-loop checks.
 *
 * <p>Step 7f validator registry split: rule methods moved
 * verbatim from BpmnValidator; only the explicit
 * {@link BpmnValidationContext} parameter, ctx field access
 * and cross-family qualification changed. Problem order,
 * message and severity are behaviour and unchanged.
 */
final class BpmnGraphExtendedRules {

    private BpmnGraphExtendedRules() {
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /**
     * Normalized types vẽ/import/export được nhưng deploy luôn bị
     * chặn. Hiện không còn type nào: conversation compile ở deploy
     * khi nó overlay một model executable (ConversationCompiler;
     * pure conversation diagram vẫn bị chặn 422 ở compiler),
     * multiple event / complex gateway / choreography cũng compile
     * ở deploy khi shape compilable.
     */
    static final Set<String> MODELING_ONLY_TYPES = Set.of();

    /**
     * Engine không execute và không có compile: chặn ở deploy.
     * Trống từ MRR-307/IDREF41: businessRuleTask editor shape
     * compile sang serviceTask type=dmn chạy thật, thiếu/ghost
     * decisionKey đã là error riêng — warning engine-not-
     * supported cũ nói sai deploy bị chặn.
     */
    static final Set<String> ENGINE_UNSUPPORTED_TYPES = Set.of();

    /** Types compiled away at deploy; graph/XML must agree on them. */
    static final Set<String> COMPILABLE_TYPES = Set.of(
            "multiplestart", "multiplecatch", "parallelmultiplecatch",
            "multipleboundary", "complexgateway", "choreographytask",
            "subchoreography", "callchoreography", "conversation",
            "subconversation", "callconversation");

    static final Set<String> MULTIPLE_TYPES = Set.of(
            "multiplestart", "multiplecatch", "parallelmultiplecatch",
            "multipleboundary");

    static void validateExtended(BpmnValidationContext ctx, String tenantId, String key,
            Map<String, JsonNode> nodesById,
            Map<String, String> typesById, String xml,
            List<ValidationProblem> problems) {
        Set<String> xmlServiceImplIds = BpmnGraphRules.xmlServiceImplementationIds(ctx, xml);
        Map<String, BpmnContentXmlAgreementRules.XmlDecisionRef> xmlDecisionRefs = BpmnContentXmlAgreementRules.xmlDecisionRefs(ctx, xml);
        Map<String, Map<String, String>> xmlSrById = BpmnSrReferenceRules.xmlSrById(ctx, xml);
        for (Map.Entry<String, JsonNode> entry : nodesById.entrySet()) {
            String id = entry.getKey();
            JsonNode node = entry.getValue();
            String type = typesById.get(id);
            String parentId = BpmnGraphRules.propsText(ctx, node, "parentId");
            if (parentId != null && !nodesById.containsKey(parentId)) {
                problems.add(ValidationProblem.error(ProblemIds.BPMN_PARENT_UNKNOWN,
                        "Node '" + id + "' parent '" + parentId + "' is not a node"));
            }
            if ("dmntask".equals(type) || "businessruletask".equals(type)) {
                boolean hasTable = BpmnGraphRules.propsText(ctx, node, "decisionKey") != null;
                boolean hasService =
                        BpmnGraphRules.propsText(ctx, node, "decisionServiceKey") != null;
                if (hasTable && hasService) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_DECISION_REFERENCE_CONFLICT,
                            "DMN task '" + id + "' references both a "
                                    + "decision table and a decision "
                                    + "service; choose one"));
                } else if (!hasTable && !hasService) {
                    // Error, not warning: the task cannot run without a
                    // decision, so deploy must block (§7.1).
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_DMN_DECISION_MISSING,
                            "DMN task '" + id + "' has no decisionKey "
                                    + "or decisionServiceKey; deploy is "
                                    + "blocked until one is set"));
                }
                String decisionKey = BpmnGraphRules.propsText(ctx, node, "decisionKey");
                BpmnXmlReferenceRules.validateSrExpressionKey(ctx, "'" + id + "'",
                        "decision table", decisionKey, problems);
                if (decisionKey != null
                        && !SrReferenceKeySyntax
                                .isExpression(decisionKey)
                        && tenantId != null
                        && ctx.definitionReader != null
                        && ctx.definitionReader.latestReferenceRow(
                                        tenantId, EngineModelTypes.DMN,
                                        decisionKey).isEmpty()) {
                    // Enterprise validation [docs]: referenced models
                    // (forms, decisions) exist in the app.
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_DECISION_REFERENCE_NOT_FOUND,
                            "DMN task '" + id + "' decision '"
                                    + decisionKey + "' does not exist in "
                                    + "this tenant"));
                }
                String decisionServiceKey =
                        BpmnGraphRules.propsText(ctx, node, "decisionServiceKey");
                BpmnXmlReferenceRules.validateSrExpressionKey(ctx, "'" + id + "'",
                        "decision service", decisionServiceKey,
                        problems);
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
                    // Same referenced-model rule as decisionKey
                    // [docs]: a ghost decision service must fail
                    // validate, not deploy/start (§7.1).
                    problems.add(ValidationProblem.error(
                            ProblemIds
                                    .BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND,
                            "DMN task '" + id + "' decision service '"
                                    + decisionServiceKey
                                    + "' does not exist in this tenant"));
                }
                BpmnContentXmlAgreementRules.XmlDecisionRef xmlRef = xmlDecisionRefs.get(id);
                if (decisionKey != null && xml != null
                        && !xml.isBlank()) {
                    // REG-RUNTIME2 (MRR-293/294/300): deploy runs
                    // the XML, so the graph decisionKey must equal
                    // the XML governing key decided by the XML
                    // element itself (shared extractor, IDREF35):
                    // a business graph over a plain serviceTask
                    // carrying only sr decisionKey metadata
                    // validated clean and deployed into a service
                    // task with no implementation (§7.1).
                    String xmlKey = xmlRef == null ? null
                            : xmlRef.tableKey();
                    if (!decisionKey.equals(xmlKey)) {
                        problems.add(ValidationProblem.error(
                                ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                                "DMN task '" + id + "' references "
                                        + "decision '" + decisionKey
                                        + "' in the diagram but the XML "
                                        + (xmlKey == null
                                                ? "does not carry that "
                                                        + "decision reference"
                                                : "references decision '"
                                                        + xmlKey + "'")
                                        + "; deploying the XML would "
                                        + "not run the decision the "
                                        + "diagram shows"));
                    }
                }
                if (decisionServiceKey != null && xmlRef != null
                        && !decisionServiceKey.equals(xmlRef.serviceKey())) {
                    // Deploy compiles the decision-service delegate
                    // from the XML sr:reference; XML carrying only a
                    // decisionTableReferenceKey runs as a DMN table
                    // task instead (and fails in the engine when that
                    // key names no table), so diagram and XML must
                    // agree on the reference (§2, §7.1).
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                            "DMN task '" + id + "' references decision "
                                    + "service '" + decisionServiceKey
                                    + "' in the diagram but the XML does "
                                    + "not carry that reference; "
                                    + "deploying the XML would not run "
                                    + "the decision service"));
                }
            }
            if ("audittask".equals(type)
                    && BpmnGraphRules.propsText(ctx, node, "auditType") == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_AUDIT_TYPE_MISSING,
                        "Audit task '" + id + "' has no audit type; "
                                + "deploy is blocked until it is set"));
            }
            // A plain service task wired straight to a platform
            // delegate is the same task kind in disguise: without
            // its config it must fail validate, not start
            // (adversarial-2 / runtime-2, §7.1).
            String delegate = BpmnGraphRules.propsText(ctx, node, "delegateExpression");
            if (BpmnXmlDocumentRules.isDelegateRef(delegate, "auditTask")
                    && BpmnGraphRules.propsText(ctx, node, "auditType") == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_AUDIT_TYPE_MISSING,
                        "Audit task '" + id + "' has no audit type; "
                                + "deploy is blocked until it is set"));
            }
            if (BpmnXmlDocumentRules.isDelegateRef(delegate, "serviceRegistryTask")
                    && BpmnGraphRules.propsText(ctx, node, "serviceKey") == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CONTENT_XML_MISMATCH,
                        "Service task '" + id + "' runs a service "
                                + "reference but names no service; "
                                + "deploy is blocked until one is set"));
            }
            // Lát B2 field-first: field record action trên service
            // task phải đúng cú pháp và không tranh chấp
            // implementation khác (compiler deploy chặn cùng lý do).
            String recordActionKey = BpmnGraphRules.propsText(ctx,
                    node, "recordActionKey");
            if (recordActionKey != null) {
                var config = RecordActionExtension.fromAttributes(
                        java.util.Map.of(
                                "actionKey", recordActionKey,
                                "targetVariable", nullToEmpty(
                                        BpmnGraphRules.propsText(ctx,
                                                node,
                                                "recordTargetVariable")),
                                "resultVariable", nullToEmpty(
                                        BpmnGraphRules.propsText(ctx,
                                                node,
                                                "recordResultVariable")),
                                "inputVariables", nullToEmpty(
                                        BpmnGraphRules.propsText(ctx,
                                                node,
                                                "recordInputVariables")),
                                "idempotency", nullToEmpty(
                                        BpmnGraphRules.propsText(ctx,
                                                node,
                                                "recordIdempotency"))));
                for (String problem : RecordActionExtension
                        .problems(config)) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.RECORD_ACTION_INVALID,
                            "Service task '" + id
                                    + "' record action field is "
                                    + "invalid: " + problem));
                }
                if (!"servicetask".equals(type)
                        || BpmnGraphRules.propsText(ctx, node,
                                "serviceKey") != null
                        || BpmnGraphRules.propsText(ctx, node,
                                "notificationKey") != null
                        || BpmnGraphRules.propsText(ctx, node,
                                "decisionServiceKey") != null
                        || BpmnGraphRules.propsText(ctx, node,
                                "documentTemplateKey") != null) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.RECORD_ACTION_INVALID,
                            "Record action field on '" + id
                                    + "' must be the only "
                                    + "implementation of a service "
                                    + "task; deploy is blocked "
                                    + "until the conflict is "
                                    + "removed"));
                }
            }
            BpmnSrReferenceRules.validateGraphSrReference(ctx, tenantId, id, type, node,
                    xml, xmlSrById, problems);
            String slaKey = BpmnGraphRules.propsText(ctx, node, "slaKey");
            if (slaKey == null) {
                slaKey = BpmnGraphRules.propsText(ctx, node, "slaRef");
            }
            if (slaKey != null && tenantId != null && ctx.slaReferencePort != null
                    && !BpmnXmlReferenceRules.slaExists(ctx, tenantId, slaKey)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_SLA_REFERENCE_NOT_FOUND,
                        "Node '" + id + "' SLA reference '" + slaKey
                                + "' does not exist in this tenant; "
                                + "deploy is blocked until the SLA "
                                + "exists or the reference is removed"));
            }
            if ("servicetask".equals(type)
                    && !BpmnGraphRules.hasServiceImplementation(ctx, node)
                    && !xmlServiceImplIds.contains(id)) {
                // Enterprise validation [docs]: a service task needs an
                // implementation (class, delegateExpression, type,
                // operation or expression); deploy rejects it without
                // one, so validate must reject it first (§7.1).
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_SERVICE_IMPLEMENTATION_MISSING,
                        "Service task '" + id + "' has no implementation "
                                + "(class, delegate expression, type, "
                                + "operation, expression or service "
                                + "reference); deploy is blocked until "
                                + "one is set"));
            }
            BpmnGraphRules.validateExpressionFields(ctx, id, node, problems);
            BpmnGraphRules.validateTimer(ctx, id, type, node, problems);
            String formKey = BpmnGraphRules.propsText(ctx, node, "formKey");
            // COUNT_AS_EXISTING: BPMN validate never materialises
            // the form seed (the CMMN checker is the one that does);
            // an unmaterialised seed warns here, as before the port.
            if (formKey != null && !formKey.contains("${")
                    && tenantId != null && ctx.formCatalog != null
                    && !ctx.formCatalog.resolvable(tenantId, formKey,
                            ReferenceCatalogPort.Kind.FORM,
                            ReferenceCatalogPort.SeedPolicy
                                    .COUNT_AS_EXISTING)) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_FORM_REFERENCE_NOT_FOUND,
                        "Node '" + id + "' form reference '" + formKey
                                + "' not found in this tenant"));
            }
            String serviceKey = BpmnGraphRules.propsText(ctx, node, "serviceKey");
            if (serviceKey != null && !serviceKey.contains("${")
                    && tenantId != null && ctx.serviceReferencePort != null
                    && !ctx.serviceReferencePort.exists(tenantId, serviceKey)) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_SERVICE_REFERENCE_NOT_FOUND,
                        "Node '" + id + "' service reference '" + serviceKey
                                + "' not found in this tenant"));
            }
            if ("callactivity".equals(type)) {
                String calledElement = BpmnGraphRules.propsText(ctx, node, "calledElement");
                if (calledElement == null) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_CALL_ELEMENT_MISSING,
                            "Call activity '" + id + "' has no "
                                    + "calledElement; deploy is blocked "
                                    + "until one is set"));
                } else if (!calledElement.contains("${")
                        && !calledElement.equals(key)
                        && tenantId != null
                        && ctx.definitionReader != null
                        && ctx.definitionReader.latestReferenceRow(
                                        tenantId, EngineModelTypes.BPMN,
                                        calledElement).isEmpty()) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_CALL_REFERENCE_NOT_FOUND,
                            "Call activity '" + id + "' called process '"
                                    + calledElement + "' does not exist "
                                    + "in this tenant"));
                }
            }
            if ("scripttask".equals(type)) {
                String script = BpmnGraphRules.propsText(ctx, node, "script");
                if (script == null) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.BPMN_SCRIPT_EMPTY,
                            "Script task '" + id + "' has no script"));
                } else {
                    // Scripts run inside the JVM without isolation:
                    // only the safe assignment subset may deploy, so
                    // a model can never read server files or kill
                    // the backend (adversarial-1).
                    ScriptSafetyChecker.problem(script).ifPresent(
                            reason -> problems.add(
                                    ValidationProblem.error(
                                            ProblemIds.BPMN_SCRIPT_UNSAFE,
                                            "Script task '" + id
                                                    + "' is blocked: "
                                                    + reason)));
                }
            }
            if ((type.contains("message") && !type.contains("boundary")
                    || "boundarymessage".equals(type))
                    && BpmnGraphRules.propsText(ctx, node, "messageName") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_MESSAGE_NAME_MISSING,
                        "Message event '" + id + "' has no messageName"));
            }
            String dueDate = BpmnGraphRules.propsText(ctx, node, "dueDate");
            if (dueDate != null && !dueDate.contains("${")
                    && !dueDate.contains("#{")
                    && !BpmnTimerRules.isValidTimerValue(dueDate)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_DUE_DATE_INVALID,
                        "Node '" + id + "' dueDate '" + dueDate
                                + "' is not an ISO-8601 date, date-time "
                                + "or duration, or a valid expression"));
            }
            String priority = BpmnGraphRules.propsText(ctx, node, "priority");
            if (priority != null && !priority.startsWith("${")) {
                try {
                    Integer.parseInt(priority);
                } catch (NumberFormatException e) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.BPMN_PRIORITY_INVALID,
                            "User task '" + id + "' priority is not a number"));
                }
            }
            String multiInstance = BpmnGraphRules.propsText(ctx, node, "multiInstance");
            if (multiInstance != null && !"none".equals(multiInstance)
                    && BpmnGraphRules.propsText(ctx, node, "miCollection") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_MULTI_INSTANCE_COLLECTION_MISSING,
                        "Node '" + id + "' multi-instance has no collection"));
            }
            if ("dataobject".equals(type)
                    && BpmnGraphRules.propsText(ctx, node, "dataObjectName") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_DATA_OBJECT_NAME_MISSING,
                        "Data object '" + id + "' has no variable name"));
            }
            if (ENGINE_UNSUPPORTED_TYPES.contains(type)
                    && BpmnGraphRules.propsText(ctx, node, "decisionServiceKey") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_ENGINE_NOT_SUPPORTED,
                        "Element '" + id + "' (" + type + ") is not executed "
                                + "by the engine (business rule task needs "
                                + "Drools); deploy is blocked"));
            }
            validateCompilable(ctx, id, type, node, typesById, problems);
            if (MULTIPLE_TYPES.contains(type)) {
                String definitions = BpmnGraphRules.propsText(ctx, node, "eventDefinitions");
                long count = definitions == null ? 0
                        : java.util.Arrays.stream(definitions.split(";"))
                                .map(String::trim)
                                .filter(definition -> !definition.isEmpty()).count();
                if (count < 2) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.BPMN_MULTIPLE_EVENT_DEFINITIONS_MISSING,
                            "Multiple event '" + id + "' needs at least 2 "
                                    + "event definitions"));
                }
                if (definitions != null) {
                    for (String definitionEntry : definitions.split(";")) {
                        String kind = definitionEntry.trim().split(":", 2)[0]
                                .trim().toLowerCase(Locale.ROOT);
                        if (kind.isEmpty()) {
                            continue;
                        }
                        boolean allowed = "multipleboundary".equals(type)
                                ? Set.of("message", "timer", "signal",
                                        "error", "escalation",
                                        "conditional").contains(kind)
                                : Set.of("message", "timer", "signal",
                                        "conditional").contains(kind);
                        if (!allowed) {
                            problems.add(ValidationProblem.error(
                                    ProblemIds.BPMN_MULTIPLE_EVENT_NOT_COMPILABLE,
                                    "Multiple event '" + id + "' definition "
                                            + "kind '" + kind + "' cannot "
                                            + "compile on a " + type
                                            + " (error/escalation are only "
                                            + "valid on boundary events); "
                                            + "deploy is blocked"));
                        }
                    }
                }
            }
            if ("boundarycancel".equals(type)) {
                String hostId = BpmnGraphRules.propsText(ctx, node, "hostId");
                if (hostId == null) {
                    hostId = JsonNodes.text(node, "attachedTo");
                }
                JsonNode host = hostId == null ? null : nodesById.get(hostId);
                if (host != null && !BpmnGraphRules.isTransaction(ctx, host, typesById.get(hostId))) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.BPMN_CANCEL_NOT_IN_TRANSACTION,
                            "Boundary cancel '" + id + "' must attach to a "
                                    + "transaction subprocess"));
                }
            }
            if ("cancelend".equals(type)) {
                JsonNode parent = parentId == null ? null
                        : nodesById.get(parentId);
                if (parent == null
                        || !BpmnGraphRules.isTransaction(ctx, parent, typesById.get(parentId))) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.BPMN_CANCEL_NOT_IN_TRANSACTION,
                            "Cancel end '" + id + "' is only valid inside a "
                                    + "transaction subprocess"));
                }
            }
            if (("datastore".equals(type) || "datainput".equals(type)
                    || "dataoutput".equals(type))
                    && BpmnGraphRules.propsText(ctx, node, "dataName") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_DATA_NAME_MISSING,
                        "Data element '" + id + "' (" + type
                                + ") has no data name"));
            }
            if (("callchoreography".equals(type)
                    || "callconversation".equals(type))
                    && BpmnGraphRules.propsText(ctx, node, "calledElement") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_CALL_ELEMENT_MISSING,
                        "Element '" + id + "' (" + type
                                + ") has no calledElement"));
            }
            validateAdHoc(ctx, id, type, node, nodesById, problems);
            validateStandardLoop(ctx, id, type, node, problems);
            if ("subprocess".equals(type) || "transaction".equals(type)) {
                boolean childStart = false;
                boolean childEnd = false;
                for (Map.Entry<String, JsonNode> child : nodesById.entrySet()) {
                    if (!id.equals(BpmnGraphRules.propsText(ctx, child.getValue(), "parentId"))) {
                        continue;
                    }
                    String childType = typesById.get(child.getKey());
                    if (childType.contains("start")) {
                        childStart = true;
                    }
                    if (childType.contains("end")) {
                        childEnd = true;
                    }
                }
                if (!childStart) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_SUBPROCESS_START_MISSING,
                            "Subprocess '" + id + "' has no inner start event"));
                }
                if (!childEnd) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_SUBPROCESS_END_MISSING,
                            "Subprocess '" + id + "' has no inner end event"));
                }
            }
        }
    }

    /**
     * Deploy-compilable elements (complex gateway, choreography):
     * validate the shape the compiler needs so validate and deploy
     * agree — a complex activation condition outside the simple
     * token-count grammar is an error, a choreography task without
     * participant/message warns (deploy falls back to the task name /
     * modeled participant, and blocks when neither exists).
     */
    static void validateCompilable(BpmnValidationContext ctx, String id, String type, JsonNode node,
            Map<String, String> typesById,
            List<ValidationProblem> problems) {
        if ("complexgateway".equals(type)) {
            String activation = BpmnGraphRules.propsText(ctx, node, "activationCondition");
            if (activation != null) {
                try {
                    ComplexGatewayCompiler.activationExpression(activation, id);
                } catch (RuntimeException e) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.BPMN_COMPLEX_GATEWAY_NOT_COMPILABLE,
                            "Complex gateway '" + id + "' activation "
                                    + "condition '" + activation
                                    + "' cannot compile: " + e.getMessage()));
                }
            }
        }
        if ("choreographytask".equals(type)
                || "subchoreography".equals(type)
                || "callchoreography".equals(type)) {
            if (BpmnGraphRules.propsText(ctx, node, "participantName") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_CHOREOGRAPHY_PARTICIPANT_MISSING,
                        "Choreography element '" + id + "' (" + type
                                + ") has no participantName; deploy "
                                + "compiles it to a send/receive pair "
                                + "using the modeled participant"));
            }
            if ("choreographytask".equals(type)
                    && BpmnGraphRules.propsText(ctx, node, "messageName") == null) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.BPMN_CHOREOGRAPHY_MESSAGE_MISSING,
                        "Choreography task '" + id + "' has no "
                                + "messageName; deploy uses the task "
                                + "name as the message name"));
            }
        }
        if (type.equals("conversation") || type.equals("subconversation")
                || type.equals("callconversation")) {
            // Conversation groups message exchanges; it compiles only
            // as an overlay on an executable process/choreography.
            boolean executable = typesById.values().stream().anyMatch(t ->
                    ACTIVITY_TYPES.contains(t) || t.contains("task")
                            || t.contains("event") || t.contains("gateway")
                            || t.contains("choreography")
                            || t.equals("subprocess"));
            if (!executable) {
                problems.add(ValidationProblem.error(
                        ProblemIds.BPMN_CONVERSATION_NOT_COMPILABLE,
                        "Conversation '" + id + "' (" + type + ") is a "
                                + "pure conversation diagram with no "
                                + "executable process/choreography flow; "
                                + "a conversation only groups message "
                                + "exchanges and deploy is blocked"));
            }
        }
    }

    static final Set<String> ACTIVITY_TYPES = Set.of(
            "task", "usertask", "servicetask", "scripttask", "sendtask",
            "receivetask", "manualtask", "businessruletask", "dmntask",
            "audittask",
            "callactivity", "subprocess", "adhocsubprocess", "transaction");

    /**
     * Ad-hoc subprocess (type {@code adHocSubProcess} or legacy
     * {@code subProcess} + {@code props.adHoc=true}): ordering must be
     * parallel/sequential, the completion condition a closed
     * {@code ${...}} expression, cancelRemainingInstances a boolean, and
     * at least one inner activity (ad-hoc children need no start/end
     * event and no sequence flows between them). The OSS engine executes
     * ad-hoc subprocesses for real (enabled activities are started via
     * the modeling runtime), so a valid ad-hoc node is deployable.
     */
    static void validateAdHoc(BpmnValidationContext ctx, String id, String type, JsonNode node,
            Map<String, JsonNode> nodesById, List<ValidationProblem> problems) {
        boolean adHocFlag = BpmnGraphRules.propsFlag(ctx, node, "adHoc");
        boolean adHocType = "adhocsubprocess".equals(type);
        if (!adHocFlag && !adHocType
                && BpmnGraphRules.propsText(ctx, node, "adHocOrdering") == null
                && BpmnGraphRules.propsText(ctx, node, "adHocCompletionCondition") == null
                && BpmnGraphRules.propsRaw(ctx, node, "adHocCancelRemainingInstances") == null) {
            return;
        }
        if (!adHocType && !"subprocess".equals(type)) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_ADHOC_NOT_SUBPROCESS,
                    "Node '" + id + "' (" + type + ") carries ad-hoc props "
                            + "but is not a subprocess"));
            return;
        }
        String ordering = BpmnGraphRules.propsText(ctx, node, "adHocOrdering");
        if (ordering != null && !"parallel".equalsIgnoreCase(ordering)
                && !"sequential".equalsIgnoreCase(ordering)) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_ADHOC_ORDERING_INVALID,
                    "Ad-hoc subprocess '" + id + "' ordering '" + ordering
                            + "' must be parallel or sequential"));
        }
        String completion = BpmnGraphRules.propsText(ctx, node, "adHocCompletionCondition");
        if (completion != null && !BpmnGraphRules.isClosedExpression(ctx, completion)) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_ADHOC_COMPLETION_CONDITION_INVALID,
                    "Ad-hoc subprocess '" + id + "' completion condition '"
                            + completion + "' is not a closed ${...} expression"));
        }
        JsonNode cancel = BpmnGraphRules.propsRaw(ctx, node, "adHocCancelRemainingInstances");
        if (cancel != null && !cancel.isBoolean()
                && !"true".equals(cancel.asText()) && !"false".equals(cancel.asText())) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_ADHOC_CANCEL_REMAINING_INVALID,
                    "Ad-hoc subprocess '" + id
                            + "' adHocCancelRemainingInstances must be a boolean"));
        }
        long children = nodesById.values().stream()
                .filter(child -> id.equals(BpmnGraphRules.propsText(ctx, child, "parentId"))).count();
        if (children == 0) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_ADHOC_EMPTY,
                    "Ad-hoc subprocess '" + id + "' has no inner activities"));
        }
    }

    /**
     * Standard loop ({@code loopType=standard}): only on activities,
     * mutually exclusive with multi-instance (one loopCharacteristics
     * per activity), needs a loop condition and/or a positive
     * loopMaximum, testBefore a boolean. The OSS converter ignores
     * standardLoopCharacteristics (verified: the activity runs once),
     * so deploy compiles it to a gateway loop-back; see
     * StandardLoopCompiler for the shapes that block deploy instead.
     */
    static void validateStandardLoop(BpmnValidationContext ctx, String id, String type, JsonNode node,
            List<ValidationProblem> problems) {
        String loopType = BpmnGraphRules.propsText(ctx, node, "loopType");
        String condition = BpmnGraphRules.propsText(ctx, node, "loopCondition");
        String maximum = BpmnGraphRules.propsText(ctx, node, "loopMaximum");
        JsonNode testBefore = BpmnGraphRules.propsRaw(ctx, node, "loopTestBefore");
        if (loopType == null || "none".equalsIgnoreCase(loopType)) {
            if (condition != null || maximum != null || testBefore != null) {
                problems.add(ValidationProblem.warning(ProblemIds.BPMN_LOOP_PROPS_INERT,
                        "Node '" + id + "' has loop props but loopType is not "
                                + "standard; they have no effect"));
            }
            return;
        }
        if (!"standard".equalsIgnoreCase(loopType)) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_LOOP_TYPE_INVALID,
                    "Node '" + id + "' loopType '" + loopType
                            + "' must be none or standard"));
            return;
        }
        if (!ACTIVITY_TYPES.contains(type)) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_LOOP_NOT_ACTIVITY,
                    "Node '" + id + "' (" + type + ") cannot carry a standard "
                            + "loop; only activities can"));
        }
        String multiInstance = BpmnGraphRules.propsText(ctx, node, "multiInstance");
        if (multiInstance != null && !"none".equals(multiInstance)) {
            problems.add(ValidationProblem.error(
                    ProblemIds.BPMN_LOOP_CONFLICTS_MULTI_INSTANCE,
                    "Node '" + id + "' has both a standard loop and "
                            + "multi-instance; an activity has one "
                            + "loopCharacteristics"));
        }
        if (condition == null && maximum == null) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_LOOP_CONDITION_MISSING,
                    "Node '" + id + "' standard loop needs a loopCondition "
                            + "and/or loopMaximum, otherwise it never repeats "
                            + "or never ends"));
        }
        if (condition != null && !BpmnGraphRules.isClosedExpression(ctx, condition)) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_LOOP_CONDITION_INVALID,
                    "Node '" + id + "' loop condition '" + condition
                            + "' is not a closed ${...} expression"));
        }
        if (maximum != null && !BpmnGraphRules.isClosedExpression(ctx, maximum)) {
            try {
                if (Integer.parseInt(maximum) <= 0) {
                    throw new NumberFormatException(maximum);
                }
            } catch (NumberFormatException e) {
                problems.add(ValidationProblem.error(ProblemIds.BPMN_LOOP_MAXIMUM_INVALID,
                        "Node '" + id + "' loopMaximum '" + maximum
                                + "' must be a positive integer"));
            }
        }
        if (testBefore != null && !testBefore.isBoolean()
                && !"true".equals(testBefore.asText())
                && !"false".equals(testBefore.asText())) {
            problems.add(ValidationProblem.error(ProblemIds.BPMN_LOOP_TEST_BEFORE_INVALID,
                    "Node '" + id + "' loopTestBefore must be a boolean"));
        }
    }

    /** xsd:integer/int lexical after collapse (MRR-355). */
    static boolean isIntLexical(String value) {
        if (value == null
                || !value.trim().matches("[+-]?[0-9]+")) {
            return false;
        }
        try {
            long parsed = Long.parseLong(value.trim());
            return parsed >= Integer.MIN_VALUE
                    && parsed <= Integer.MAX_VALUE;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
