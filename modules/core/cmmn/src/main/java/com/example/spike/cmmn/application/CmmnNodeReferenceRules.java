package com.example.spike.cmmn.application;

import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.ExpressionSyntaxChecker;
import com.example.spike.engineshared.api.SrReferenceKeySyntax;
import com.example.spike.engineshared.api.RecordActionExtension;
import static com.example.spike.cmmn.application.CmmnValidationContext.STAGE;
import static com.example.spike.cmmn.application.CmmnValidationContext.HUMAN_TASK;
import static com.example.spike.cmmn.application.CmmnValidationContext.PROCESS_TASK;
import static com.example.spike.cmmn.application.CmmnValidationContext.CASE_TASK;
import static com.example.spike.cmmn.application.CmmnValidationContext.DECISION_TASK;
import static com.example.spike.cmmn.application.CmmnValidationContext.TIMER_EVENT;
import static com.example.spike.cmmn.application.CmmnValidationContext.KEY_PATTERN;
import static com.example.spike.cmmn.application.CmmnValidationContext.BUSINESS_STATUS_PATTERN;
import static com.example.spike.cmmn.application.CmmnValidationContext.propsText;
import static com.example.spike.cmmn.application.CmmnValidationContext.isContainer;
import static com.example.spike.cmmn.application.CmmnValidationContext.flag;

/**
 * Node reference and node-field rules (registry phase {@code graph}).
 * Method bodies moved verbatim from {@code CmmnValidator} (step 7f);
 * execution order lives only in the {@code CmmnValidator} rule
 * registry — never sort or regroup rules by phase.
 */
final class CmmnNodeReferenceRules {

    private CmmnNodeReferenceRules() {
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /**
     * Reference/timer/assignee configuration warnings per node type, plus
     * tenant-scoped existence of process/case/decision/form/SLA references,
     * security/sequence/business-status/case-view key formats,
     * completion-condition shape, and discretionary planning-table owner.
     * Missing configuration warns; a present reference to a model that
     * does not exist in this tenant errors (deploy blocked, draft still
     * saveable).
     */
    static void validateNodeReferences(CmmnValidationContext ctx) {
        if (!ctx.graphActive) {
            return;
        }
        String tenantId = ctx.tenantId;
        String ownKey = ctx.key;
        Map<String, JsonNode> nodesById = ctx.nodesById;
        Map<String, String> typesById = ctx.typesById;
        String xml = ctx.xml;
        List<ValidationProblem> problems = ctx.problems;
        CmmnReferenceChecker referenceChecker = ctx.referenceChecker;
        for (Map.Entry<String, JsonNode> entry : nodesById.entrySet()) {
            String id = entry.getKey();
            JsonNode node = entry.getValue();
            String type = typesById.getOrDefault(id, "");
            switch (type) {
                case PROCESS_TASK -> checkReference(ctx, tenantId, id, node, "process",
                        new String[]{"processKey", "processDefinitionKey", "processRef",
                                "calledElement", "refKey", "referenceKey"},
                        ProblemIds.CMMN_PROCESS_REFERENCE_MISSING,
                        ProblemIds.CMMN_PROCESS_REFERENCE_NOT_FOUND,
                        ProblemIds.CMMN_PROCESS_REFERENCE_NOT_DEPLOYED,
                        referenceChecker::processExists,
                        referenceChecker::processDeployed, null, problems);
                case CASE_TASK -> checkReference(ctx, tenantId, id, node, "case",
                        new String[]{"caseKey", "caseDefinitionKey", "caseRef",
                                "calledElement", "refKey", "referenceKey"},
                        ProblemIds.CMMN_CASE_REFERENCE_MISSING,
                        ProblemIds.CMMN_CASE_REFERENCE_NOT_FOUND,
                        ProblemIds.CMMN_CASE_REFERENCE_NOT_DEPLOYED,
                        referenceChecker::caseExists,
                        referenceChecker::caseDeployed, ownKey, problems);
                case DECISION_TASK -> {
                    // Decision service excludes a decision table [observed].
                    if (propsText(node, "decisionServiceKey") != null
                            && propsText(node, "decisionKey") != null) {
                        problems.add(ValidationProblem.error(
                                ProblemIds.CMMN_DECISION_REFERENCE_CONFLICT,
                                "Decision task '" + id + "' references both "
                                        + "a decision table and a decision "
                                        + "service; choose one"));
                    } else if (propsText(node, "decisionServiceKey") != null) {
                        checkDecisionService(ctx, tenantId, id,
                                propsText(node, "decisionServiceKey"),
                                problems);
                    } else {
                        checkReference(ctx, tenantId, id, node, "decision",
                                new String[]{"decisionKey", "decisionTableKey",
                                        "decisionRef",
                                        "decisionTableReferenceKey", "refKey",
                                        "referenceKey"},
                                ProblemIds.CMMN_DECISION_REFERENCE_MISSING,
                                ProblemIds.CMMN_DECISION_REFERENCE_NOT_FOUND,
                                ProblemIds.CMMN_DECISION_REFERENCE_NOT_DEPLOYED,
                                referenceChecker::decisionExists,
                                referenceChecker::decisionDeployed, null,
                                problems);
                    }
                }
                case TIMER_EVENT -> {
                    if (propsText(node, "timerDuration", "duration", "timeDuration",
                            "timerExpression", "timerDate", "timeDate",
                            "timerCycle", "timeCycle") == null) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_TIMER_EXPRESSION_MISSING,
                                "Timer event '" + id + "' has no timer expression"));
                    }
                }
                case HUMAN_TASK -> {
                    if (propsText(node, "assignee", "candidateUsers", "candidateGroups",
                            "candidates", "owner") == null) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_HUMAN_TASK_ASSIGNEE_MISSING,
                                "Human task '" + id + "' has no assignee or candidates"));
                    }
                }
                case "servicetask" -> {
                    // Lát B2 field-first: field record action là
                    // implementation hợp lệ; cú pháp sai/tranh chấp
                    // là error (compiler deploy chặn cùng lý do).
                    String recordActionKey = propsText(node,
                            "recordActionKey");
                    if (recordActionKey != null) {
                        var config = RecordActionExtension
                                .fromAttributes(Map.of(
                                        "actionKey",
                                        recordActionKey,
                                        "targetVariable",
                                        nullToEmpty(propsText(node,
                                                "recordTargetVariable")),
                                        "resultVariable",
                                        nullToEmpty(propsText(node,
                                                "recordResultVariable")),
                                        "inputVariables",
                                        nullToEmpty(propsText(node,
                                                "recordInputVariables")),
                                        "idempotency",
                                        nullToEmpty(propsText(node,
                                                "recordIdempotency"))));
                        for (String problem
                                : RecordActionExtension
                                        .problems(config)) {
                            problems.add(ValidationProblem.error(
                                    ProblemIds.RECORD_ACTION_INVALID,
                                    "Service task '" + id
                                            + "' record action "
                                            + "field is invalid: "
                                            + problem));
                        }
                        if (propsText(node, "serviceKey",
                                "notificationKey",
                                "decisionServiceKey",
                                "documentTemplateKey",
                                "className", "expression")
                                != null) {
                            problems.add(ValidationProblem.error(
                                    ProblemIds.RECORD_ACTION_INVALID,
                                    "Record action field on '"
                                            + id + "' must be the "
                                            + "only implementation "
                                            + "of a service task; "
                                            + "deploy is blocked "
                                            + "until the conflict "
                                            + "is removed"));
                        }
                    }
                    if (propsText(node, "serviceKey", "delegateExpression",
                            "className", "class", "expression",
                            "recordActionKey") == null) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_SERVICE_TASK_CONFIG_MISSING,
                                "Service task '" + id + "' has no service key, "
                                        + "delegate expression, class or expression"));
                    }
                }
                case "audittask" -> {
                    // Error, not warning: the shared deploy
                    // compiler 422s an audit task without
                    // auditType (W2-BPMN-REV-IDREF15).
                    if (propsText(node, "auditType") == null) {
                        problems.add(ValidationProblem.error(
                                ProblemIds.CMMN_AUDIT_TYPE_MISSING,
                                "Audit task '" + id + "' has no audit "
                                        + "type; deploy is blocked until "
                                        + "it is set"));
                    }
                }
                case "scripttask" -> {
                    if (propsText(node, "script") == null) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_SCRIPT_TASK_SCRIPT_MISSING,
                                "Script task '" + id + "' has no script"));
                    }
                }
                case "httptask" -> {
                    if (propsText(node, "httpUrl", "url", "requestUrl") == null) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_HTTP_TASK_URL_MISSING,
                                "HTTP task '" + id + "' has no request URL"));
                    }
                }
                case "signaleventlistener" -> {
                    if (propsText(node, "signalRef", "signalName") == null) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_SIGNAL_REFERENCE_MISSING,
                                "Signal event listener '" + id
                                        + "' has no signal reference"));
                    }
                }
                case "variableeventlistener" -> {
                    if (propsText(node, "variableName") == null) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_VARIABLE_LISTENER_NAME_MISSING,
                                "Variable event listener '" + id
                                        + "' has no variable name"));
                    }
                }
                case "genericeventlistener" -> {
                    if (propsText(node, "eventKey", "eventType") == null) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_EVENT_LISTENER_EVENT_MISSING,
                                "Event listener '" + id
                                        + "' has no event reference"));
                    }
                }
                case "casefileitem" -> {
                    // Compiles at deploy to a case variable + variable
                    // listener sentries + multiplicity enforcer
                    // (CaseFileCompiler); only an invalid multiplicity
                    // blocks deploy.
                    String multiplicity = propsText(node, "multiplicity");
                    if (multiplicity != null
                            && !CaseFileCompiler.MULTIPLICITIES
                                    .contains(multiplicity)) {
                        problems.add(ValidationProblem.error(
                                ProblemIds.CMMN_CASE_FILE_MULTIPLICITY_INVALID,
                                "Case file item '" + id
                                        + "' multiplicity '" + multiplicity
                                        + "' must be one of "
                                        + CaseFileCompiler.MULTIPLICITIES
                                        + "; deploy is blocked"));
                    }
                }
                default -> {
                    // stage / planFragment / milestone / userEventListener:
                    // no required reference configuration.
                }
            }
            CmmnSrReferenceRules.validateGraphSrReference(ctx, tenantId, id, type, node,
                    problems);
            checkOptionalReference(ctx, tenantId, id, node, "form",
                    new String[]{"formKey", "formRef"},
                    ProblemIds.CMMN_FORM_REFERENCE_NOT_FOUND,
                    referenceChecker::formExists, problems);
            checkOptionalReference(ctx, tenantId, id, node, "SLA",
                    new String[]{"slaKey", "slaRef"},
                    ProblemIds.CMMN_SLA_REFERENCE_NOT_FOUND,
                    referenceChecker::slaExists, problems);
            validateCaseFields(ctx, tenantId, "Node '" + id + "'", node, problems);
            validateRules(id, node, problems);
            validateCompletionCondition(id, type, node, xml, problems);
            validateDiscretionaryParent(id, node, nodesById, typesById, problems);
        }
    }

    @FunctionalInterface
    interface ReferenceLookup {
        boolean exists(String tenantId, String key);
    }

    /**
     * Required reference: missing warns, present-but-unknown errors, and
     * present-but-undeployed errors too — the draft exists, so existence
     * alone passes, yet the engine cannot resolve it at case start.
     */
    static void checkReference(CmmnValidationContext ctx, String tenantId, String id, JsonNode node, String label,
            String[] fields, String missingId, String notFoundId,
            String notDeployedId, ReferenceLookup lookup,
            ReferenceLookup deployedLookup, String ownCaseKey,
            List<ValidationProblem> problems) {
        String reference = propsText(node, fields);
        if (reference == null) {
            // MRR-292/303 / IDREF30/37: a processTask without
            // processRef deploys and only fails at case start
            // ("no externalRef defined") — a validate error in
            // every tenant including default (coordinator
            // decision 2026-12-22, MRR-245 blank=block; the
            // draft-default warning residual is retired).
            // MRR-323: a decisionTask without a decision
            // reference blocks the same way (MRR-253); only a
            // MISSING case reference (no key chosen yet) keeps
            // the draft warning. A present-but-ghost case key is
            // not a draft: it blocks (MRR-247, checkExists).
            boolean missingBlocks = ProblemIds
                    .CMMN_PROCESS_REFERENCE_MISSING.equals(missingId)
                    || ProblemIds.CMMN_DECISION_REFERENCE_MISSING
                            .equals(missingId);
            String message = "Node '" + id + "' has no " + label
                    + " reference";
            problems.add(missingBlocks
                    ? ValidationProblem.error(missingId, message)
                    : ValidationProblem.warning(missingId, message));
        } else {
            checkExists(ctx, tenantId, id, label, reference, notFoundId,
                    notDeployedId, lookup, deployedLookup, ownCaseKey,
                    problems);
        }
    }

    /** Optional reference: only checked when present. */
    static void checkOptionalReference(CmmnValidationContext ctx, String tenantId, String id, JsonNode node,
            String label, String[] fields, String notFoundId,
            ReferenceLookup lookup, List<ValidationProblem> problems) {
        String reference = propsText(node, fields);
        if (reference != null) {
            checkExists(ctx, tenantId, id, label, reference, notFoundId, null,
                    lookup, null, null, problems);
        }
    }

    static void checkExists(CmmnValidationContext ctx, String tenantId, String id, String label, String reference,
            String notFoundId, String notDeployedId, ReferenceLookup lookup,
            ReferenceLookup deployedLookup, String ownCaseKey,
            List<ValidationProblem> problems) {
        // A present-but-dangling reference blocks deploy: form/SLA (the
        // task could never complete), and process/case/decision tasks
        // whose target does not exist in this tenant deploy fine but
        // fail at case start — valid=true must mean startable (§7.1,
        // wave1b runtime-2). No cross-tenant fallback: a target that
        // only exists in the default tenant is still dangling here
        // (tenant isolation, §7.4). A key that cannot even exist (bad
        // format) is the same failure as a missing one. Saving the
        // draft stays allowed; only validate/deploy report the error.
        // Severity table (merge decision, MRR-247 vs MRR-323):
        // a present reference whose target does not exist, is not
        // deployed yet, or is not a valid key blocks deploy for
        // form/SLA/process/case/decision alike (error) — the task
        // could never complete/run, valid=true must mean
        // deployable/startable (§7.1). Only a missing reference
        // (no key chosen yet, checkReference) keeps the draft
        // warning, and only for case tasks (MRR-323 note); a ghost
        // case key is not a draft, it is a dangling reference
        // (MRR-247 block, wave1b adv-4). Case-view page gaps warn
        // (validateCaseFields, not here).
        // IDREF28/37 (security): a processTask whose child
        // process does not exist in its tenant must block, not
        // warn, in every tenant including default — with the
        // editor's fallbackToDefaultTenant shape it would
        // otherwise run another tenant's process or fail only
        // at case start (§7.1/§7.4 fail-closed).
        // MRR-290 / IDREF30: a processRef expression is resolved by
        // the engine at runtime — graph and XML judge it alike:
        // exempt from key-format/existence, syntax checked instead
        // (a malformed expression blocks clearly, a well-formed one
        // is not a ghost key).
        if ((ProblemIds.CMMN_PROCESS_REFERENCE_NOT_FOUND
                        .equals(notFoundId)
                        || ProblemIds
                                .CMMN_DECISION_REFERENCE_NOT_FOUND
                                .equals(notFoundId))
                && SrReferenceKeySyntax.isExpression(reference)) {
            SrReferenceKeySyntax.problem(reference).ifPresent(reason ->
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_REFERENCE_KEY_INVALID,
                            "Node '" + id + "' " + label
                                    + " reference '" + reference
                                    + "' is not a valid expression: "
                                    + reason)));
            return;
        }
        boolean deployBlocking =
                ProblemIds.CMMN_FORM_REFERENCE_NOT_FOUND.equals(notFoundId)
                || ProblemIds.CMMN_SLA_REFERENCE_NOT_FOUND.equals(notFoundId)
                || ProblemIds.CMMN_PROCESS_REFERENCE_NOT_FOUND
                        .equals(notFoundId)
                // MRR-323: ghost decision blocks like ghost
                // process (MRR-253), graph and XML alike.
                || ProblemIds.CMMN_DECISION_REFERENCE_NOT_FOUND
                        .equals(notFoundId)
                // MRR-247: ghost case reference blocks like an
                // undeployed one (wave1b adv-4); see severity
                // table above for the MRR-323 reconciliation.
                || ProblemIds.CMMN_CASE_REFERENCE_NOT_FOUND
                        .equals(notFoundId);
        if (!KEY_PATTERN.matcher(reference).matches()) {
            String message = "Node '" + id + "' " + label + " reference '"
                    + reference + "' is not a valid key";
            problems.add(deployBlocking
                    ? ValidationProblem.error(
                            ProblemIds.CMMN_REFERENCE_KEY_INVALID, message)
                    : ValidationProblem.warning(
                            ProblemIds.CMMN_REFERENCE_KEY_INVALID, message));
        } else if ("case".equals(label) && reference.equals(ownCaseKey)) {
            // Self-reference (wave1b cmmn-regression-adversarial-4):
            // this deployment itself satisfies the reference — the
            // engine resolves the case task at start, when this case
            // definition is deployed — so it must not block the first
            // deploy with "deploy '<itself>' first". Warn about the
            // recursion instead; a sentry/condition has to stop it.
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_CASE_SELF_REFERENCE,
                    "Node '" + id + "' case reference '" + reference
                            + "' points at this case itself; it starts a"
                            + " nested case of the same type — make sure"
                            + " a condition stops the recursion"));
        } else if (!lookup.exists(tenantId, reference)) {
            String message = "Node '" + id + "' " + label + " reference '"
                    + reference + "' does not exist in this tenant"
                    + (deployBlocking
                            ? "; create and deploy it in this tenant or change"
                                    + " the reference — deploy is blocked"
                            : "");
            problems.add(deployBlocking
                    ? ValidationProblem.error(notFoundId, message)
                    : ValidationProblem.warning(notFoundId, message));
        } else if (deployedLookup != null
                && !deployedLookup.exists(tenantId, reference)) {
            // Saved draft, never deployed (wave1b regression-adversarial-1):
            // validate said valid, deploy succeeded, start failed with
            // "process definition ... was not found". Block at validate /
            // deploy with the one action that clears it.
            String message = "Node '" + id + "' " + label + " reference '"
                    + reference + "' exists in this tenant but is not"
                    + " deployed yet; deploy '" + reference + "' first"
                    + " — deploy is blocked until then";
            problems.add(ValidationProblem.error(notDeployedId, message));
        }
    }

    /**
     * Decision-service reference (wave1b cmmn-regression-adversarial-3):
     * the service must exist in this tenant's registry and every DMN
     * decision it packages must exist in this tenant — otherwise the
     * case validated valid, deployed, then failed at start with
     * "Decision service ... not found" (§7.1). The packaged DMN only
     * needs to exist as a model: the runtime auto-deploys it on
     * evaluate. No cross-tenant fallback (§7.4).
     */
    static void checkDecisionService(CmmnValidationContext ctx, String tenantId, String id,
            String serviceKey, List<ValidationProblem> problems) {
        CmmnReferenceChecker referenceChecker = ctx.referenceChecker;
        if (SrReferenceKeySyntax.isExpression(serviceKey)) {
            // Expression key resolves at runtime (IDREF18): exempt
            // from existence, syntax checked like the sr:reference
            // XML check so graph + XML dedupe to one line.
            CmmnSrReferenceRules.validateSrExpressionKey("'" + id + "'", "decision service",
                    serviceKey, problems);
            return;
        }
        if (!KEY_PATTERN.matcher(serviceKey).matches()) {
            problems.add(ValidationProblem.error(
                    ProblemIds.CMMN_REFERENCE_KEY_INVALID,
                    "Node '" + id + "' decision service reference '"
                            + serviceKey + "' is not a valid key"));
            return;
        }
        var service = referenceChecker.decisionService(tenantId,
                serviceKey);
        if (!service.exists()) {
            problems.add(ValidationProblem.error(
                    ProblemIds.CMMN_DECISION_SERVICE_NOT_FOUND,
                    "Node '" + id + "' decision service reference '"
                            + serviceKey + "' does not exist in this"
                            + " tenant; create the decision service in"
                            + " this tenant or change the reference"
                            + " — deploy is blocked"));
            return;
        }
        if (service.packaged() == null) {
            return; // no registry wired (unit tests): do not invent
        }
        if (service.packaged().isEmpty()) {
            problems.add(ValidationProblem.error(
                    ProblemIds.CMMN_DECISION_SERVICE_EMPTY,
                    "Node '" + id + "' decision service '" + serviceKey
                            + "' has no decisions; add a decision to '"
                            + serviceKey + "' or change the reference"
                            + " — deploy is blocked"));
            return;
        }
        for (var packaged : service.packaged()) {
            String decisionKey = packaged.decisionKey();
            if (decisionKey == null || decisionKey.isBlank()) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_DECISION_SERVICE_EMPTY,
                        "Node '" + id + "' decision service '"
                                + serviceKey + "' has a decision without"
                                + " a decision table; link every decision"
                                + " in '" + serviceKey + "' to a decision"
                                + " table or change the reference"
                                + " — deploy is blocked"));
            } else if (!referenceChecker.decisionExists(tenantId,
                    decisionKey)) {
                problems.add(ValidationProblem.error(
                        ProblemIds
                                .CMMN_DECISION_SERVICE_DECISION_NOT_FOUND,
                        "Node '" + id + "' decision service '"
                                + serviceKey + "' uses decision '"
                                + decisionKey + "' which does not exist"
                                + " in this tenant; create and deploy '"
                                + decisionKey + "' in this tenant or fix"
                                + " the decision service — deploy is"
                                + " blocked"));
            } else if (packaged.decisionId() != null
                    && !referenceChecker.decisionTableHasDecision(
                            tenantId, decisionKey,
                            packaged.decisionId())) {
                problems.add(ValidationProblem.error(
                        ProblemIds
                                .CMMN_DECISION_SERVICE_DECISION_NOT_FOUND,
                        "Node '" + id + "' decision service '"
                                + serviceKey + "' uses decision '"
                                + packaged.decisionId() + "' of '"
                                + decisionKey + "' which does not exist"
                                + " in this tenant; fix the decision"
                                + " service or the decision table"
                                + " — deploy is blocked"));
            }
        }
    }

    /**
     * Security-policy/sequence/case-view keys and business status, on a node
     * or on the case itself. Security/sequence have no registry yet, so
     * they are format-only; the case-view page is existence-checked.
     */
    static void validateCaseFields(CmmnValidationContext ctx, String tenantId, String owner, JsonNode node,
            List<ValidationProblem> problems) {
        CmmnReferenceChecker referenceChecker = ctx.referenceChecker;
        String securityPolicyKey = propsText(node, "securityPolicyKey");
        checkKeyFormat(owner, "security policy", securityPolicyKey, problems);
        if (securityPolicyKey != null
                && KEY_PATTERN.matcher(securityPolicyKey).matches()
                && !referenceChecker.securityPolicyExists(
                        tenantId, securityPolicyKey)) {
            // Start enforces the policy and fails when it is undefined;
            // validate/deploy must say so up front, not after deploy.
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_SECURITY_POLICY_NOT_FOUND,
                    owner + " security policy '" + securityPolicyKey
                            + "' is not defined in this tenant; the case"
                            + " cannot start until the policy exists"));
        }
        checkKeyFormat(owner, "sequence", propsText(node, "sequenceKey"), problems);
        String businessStatus = propsText(node, "businessStatus");
        if (businessStatus != null
                && !BUSINESS_STATUS_PATTERN.matcher(businessStatus).matches()) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_BUSINESS_STATUS_INVALID,
                    owner + " business status '" + businessStatus
                            + "' has an invalid format"));
        }
        String caseViewPageKey = propsText(node, "caseViewPageKey");
        if (caseViewPageKey != null) {
            if (!KEY_PATTERN.matcher(caseViewPageKey).matches()) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_REFERENCE_KEY_INVALID,
                        owner + " case view page reference '" + caseViewPageKey
                                + "' is not a valid key"));
            } else if (!referenceChecker.pageExists(tenantId, caseViewPageKey)) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_CASE_VIEW_PAGE_NOT_FOUND,
                        owner + " case view page '" + caseViewPageKey
                                + "' does not exist in this tenant"));
            }
        }
    }

    static void checkKeyFormat(String owner, String label, String value,
            List<ValidationProblem> problems) {
        if (value != null && !KEY_PATTERN.matcher(value).matches()) {
            problems.add(ValidationProblem.warning(ProblemIds.CMMN_REFERENCE_KEY_INVALID,
                    owner + " " + label + " reference '" + value
                            + "' is not a valid key"));
        }
    }

    /**
     * Completion condition: a closed ${...} expression (or bare variable)
     * on a stage/plan fragment, which the editor compiles to an exit
     * sentry {@code <nodeId>_completionSentry} with an if-part. On any
     * other node type it is inert, and when XML is supplied without that
     * sentry the engine would never see the condition.
     */
    static void validateCompletionCondition(String id, String type, JsonNode node,
            String xml, List<ValidationProblem> problems) {
        String condition = propsText(node, "completionCondition");
        if (condition == null) {
            return;
        }
        // Shape only here: a closed wrapper with bad grammar inside is
        // the sentry-condition error from validateConditionSyntax, not
        // a second warning row for the same condition.
        if (!ExpressionSyntaxChecker.hasConditionShape(condition)) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_COMPLETION_CONDITION_INVALID,
                    "Node '" + id + "' completion condition '" + condition
                            + "' is not a closed ${...} expression"));
        }
        if (!isContainer(type)) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_COMPLETION_CONDITION_NOT_CONTAINER,
                    "Node '" + id + "' completion condition only takes effect "
                            + "on a stage or plan fragment"));
        } else if (xml != null && !xml.isBlank()
                && !xml.contains(id + "_completionSentry")) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_COMPLETION_SENTRY_MISSING,
                    "Stage '" + id + "' completion condition has no exit sentry '"
                            + id + "_completionSentry' in the XML"));
        }
    }

    /** Discretionary planning-table owner must be a stage or human task. */
    static void validateDiscretionaryParent(String id, JsonNode node,
            Map<String, JsonNode> nodesById, Map<String, String> typesById,
            List<ValidationProblem> problems) {
        String ownerId = propsText(node, "discretionaryParentId");
        if (ownerId == null) {
            return;
        }
        if (!nodesById.containsKey(ownerId)) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_DISCRETIONARY_PARENT_UNKNOWN,
                    "Node '" + id + "' discretionary parent '" + ownerId
                            + "' is not a node"));
            return;
        }
        String ownerType = typesById.get(ownerId);
        boolean discretionary = flag(node, "discretionary");
        if (!STAGE.equals(ownerType) && !HUMAN_TASK.equals(ownerType)) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_DISCRETIONARY_PARENT_INVALID,
                    "Node '" + id + "' discretionary parent '" + ownerId
                            + "' is not a stage or human task"));
        } else if (!discretionary) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_DISCRETIONARY_PARENT_INVALID,
                    "Node '" + id + "' has a discretionary parent but is not "
                            + "marked discretionary"));
        }
    }

    /**
     * Applicability and completion-neutral rules. Both must be closed
     * {@code ${...}} expressions (or a bare variable name). Runtime
     * honesty: the OSS engine ignores applicability rules (planning
     * tables are compiled away on deploy), so the modeling runtime
     * enforces applicability when listing/planning discretionary items;
     * the converter XSD rejects {@code completionNeutralRule} inside
     * {@code itemControl}, so deploy strips it and stage completion is
     * NOT neutral at runtime. Both facts warn here instead of faking
     * engine support.
     */
    static void validateRules(String id, JsonNode node,
            List<ValidationProblem> problems) {
        String applicability = propsText(node, "applicabilityRule");
        if (applicability != null) {
            if (!isCondition(applicability)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_APPLICABILITY_RULE_INVALID,
                        "Node '" + id + "' applicability rule '" + applicability
                                + "' is not a closed ${...} expression"));
            } else if (!new CmmnConditionEvaluator()
                    .isSupported(applicability)) {
                // Fail-closed: a rule the runtime grammar cannot decide
                // (e.g. a method call) must not silently plan the item.
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_APPLICABILITY_RULE_UNSUPPORTED,
                        "Node '" + id + "' applicability rule '" + applicability
                                + "' uses an expression the runtime cannot"
                                + " evaluate (method calls and arithmetic are"
                                + " not supported); use a comparison such as"
                                + " ${amount > 1000}"));
            }
            if (!flag(node, "discretionary")) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_APPLICABILITY_NOT_DISCRETIONARY,
                        "Node '" + id + "' applicability rule only takes "
                                + "effect on a discretionary item"));
            } else {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_APPLICABILITY_ENGINE_IGNORED,
                        "Node '" + id + "' applicability rule decides "
                                + "when this discretionary item can be "
                                + "planned; deploy is still allowed"));
            }
        }
        String completionNeutral = propsText(node, "completionNeutralRule");
        if (completionNeutral != null) {
            if (!isCondition(completionNeutral)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_COMPLETION_NEUTRAL_RULE_INVALID,
                        "Node '" + id + "' completion-neutral rule '"
                                + completionNeutral
                                + "' is not a closed ${...} expression"));
            }
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_COMPLETION_NEUTRAL_NOT_RUNTIME,
                    "Node '" + id + "' completion-neutral rule is "
                            + "checked when the item is created; changing "
                            + "it later does not reopen the stage. "
                            + "Deploy is still allowed"));
        }
    }

    static boolean isCondition(String value) {
        return ExpressionSyntaxChecker.conditionProblem(value).isEmpty();
    }
}
