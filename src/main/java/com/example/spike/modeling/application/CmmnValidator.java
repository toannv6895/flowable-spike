package com.example.spike.modeling.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.example.spike.modeling.domain.ModelingDefaults;
import com.example.spike.modeling.domain.ProblemIds;
import com.example.spike.modeling.domain.ValidationProblem;
import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * Validates CMMN editor content: a plan-item graph
 * {@code {nodes:[{id,type,label,parentId,props}], edges:[{id,source,target}],
 * sentries:[{id,kind:entry|exit,targetId,sourceId,standardEvent,condition}]}}
 * plus XML well-formedness / case-id agreement when XML is supplied.
 *
 * <p>Node types are {@code stage}, {@code humanTask}, {@code processTask},
 * {@code caseTask}, {@code decisionTask}, {@code userEventListener},
 * {@code milestone}, {@code timerEvent} (alias {@code timerEventListener})
 * and {@code planFragment}; type names are matched leniently
 * ({@code cmmn:HumanTask} / {@code human-task} count as {@code humanTask})
 * and node properties may sit flat on the node or under {@code props},
 * mirroring the BPMN editor schema. A node's parent, when present, must be
 * a stage (or plan fragment) and the parent chain must not cycle. Sentries
 * may also arrive as {@code entrySentries}/{@code exitSentries} arrays or
 * carry an {@code onParts} list; a sentry needs a known target and either a
 * known source plan item or an if-part condition. Missing
 * process/case/decision references and timer expressions are warnings (the
 * graph can still be saved as a draft), like the BPMN validator's
 * reference warnings. References that are present are checked for
 * existence in the caller's tenant (process/case/decision modeling
 * definitions, decision services and their packaged DMN decisions,
 * form, SLA, case-view page); a process/case/decision
 * reference that exists only as an undeployed draft errors, because the
 * engine resolves it at case start and would fail there (§7.1). A case
 * task referencing this case itself warns about recursion instead of
 * blocking the first deploy. Case-level
 * {@code caseProps} and node-level security/sequence/business-status/
 * case-view keys are format-checked (no security/sequence registry exists
 * yet), the data contract ({@code variables} or a {@code dataContract}
 * string) is checked for name/type/duplicates, and a stage/plan-fragment
 * {@code completionCondition} must be a closed expression whose generated
 * exit sentry ({@code <nodeId>_completionSentry}) is present in the XML
 * when XML is supplied.
 */
@Component
public class CmmnValidator {

    private static final String STAGE = "stage";
    private static final String PLAN_FRAGMENT = "planfragment";
    private static final String HUMAN_TASK = "humantask";
    private static final String PROCESS_TASK = "processtask";
    private static final String CASE_TASK = "casetask";
    private static final String DECISION_TASK = "decisiontask";
    private static final String TIMER_EVENT = "timerevent";

    private static final Set<String> NODE_TYPES = Set.of(
            STAGE, HUMAN_TASK, PROCESS_TASK, CASE_TASK, DECISION_TASK,
            "usereventlistener", "milestone", TIMER_EVENT, PLAN_FRAGMENT,
            // Untyped task + Flowable task variants (cmmn:Task +
            // flowable:type) and Flowable event listeners
            // (cmmn:eventListener); caseFileItem is OMG case file, which
            // the OSS engine does not run (warning + deploy blocked).
            "task", "servicetask", "scripttask", "httptask", "audittask",
            "signaleventlistener", "variableeventlistener",
            "genericeventlistener", "casefileitem");

    /** CMMN standard events (normalised: lower-case, letters only). */
    private static final Set<String> STANDARD_EVENTS = Set.of(
            "create", "enable", "disable", "reenable", "start", "manualstart",
            "suspend", "resume", "parentsuspend", "parentresume", "complete",
            "fault", "terminate", "exit", "occur", "close",
            // CaseFileItemTransition values for case-file on-parts.
            "update", "delete", "addchild", "removechild", "addreference",
            "removereference", "replace");

    /** Sources that only ever emit {@code occur} (listeners, milestone):
     *  a sentry waiting for e.g. {@code complete} from them never fires. */
    private static final Set<String> OCCUR_ONLY_TYPES = Set.of(
            "usereventlistener", TIMER_EVENT, "signaleventlistener",
            "variableeventlistener", "genericeventlistener", "milestone");
    private static final String EVENT_OCCUR = "occur";

    private static final String KIND_ENTRY = "entry";
    private static final String KIND_EXIT = "exit";

    /** Reference key format, mirroring the editor's CMMN_KEY_PATTERN. */
    private static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z][\\w.-]*");
    private static final Pattern IDENT_PATTERN = Pattern.compile("[A-Za-z_][\\w.]*");
    private static final Pattern BUSINESS_STATUS_PATTERN =
            Pattern.compile("[A-Za-z0-9][\\w .:/-]*");
    private static final Set<String> CONTRACT_TYPES = Set.of(
            "string", "number", "integer", "long", "double", "boolean",
            "date", "datetime", "object", "array", "any");

    private final XmlInspector xmlInspector;
    private final CmmnReferenceChecker referenceChecker;
    private final CmmnXmlSchemaChecker schemaChecker =
            new CmmnXmlSchemaChecker();

    public CmmnValidator(XmlInspector xmlInspector,
                         CmmnReferenceChecker referenceChecker) {
        this.xmlInspector = xmlInspector;
        this.referenceChecker = referenceChecker;
    }

    public List<ValidationProblem> validate(String tenantId, String key,
                                            JsonNode content, String xml) {
        String tenant = tenantId == null || tenantId.isBlank()
                ? ModelingDefaults.DEFAULT_TENANT : tenantId;
        List<ValidationProblem> problems = new ArrayList<>();
        if (!JsonNodes.isObject(content)) {
            problems.add(ValidationProblem.error(ProblemIds.CONTENT_MISSING,
                    "CMMN content object is required"));
        } else {
            validateGraph(tenant, key, content, xml, problems);
        }
        validateXml(tenant, key, content, xml, problems);
        validateConditionSyntax(content, xml, problems);
        // One line per distinct problem (id + message): overlapping
        // checks must not bury the modeller in duplicate rows.
        List<ValidationProblem> deduped = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ValidationProblem problem : problems) {
            if (seen.add(problem.id() + "\n" + problem.message())) {
                deduped.add(problem);
            }
        }
        return deduped;
    }

    private void validateGraph(String tenantId, String key, JsonNode content,
            String xml, List<ValidationProblem> problems) {
        JsonNode nodes = JsonNodes.array(content, "nodes");
        if (JsonNodes.size(nodes) == 0) {
            // XML-only definition (imported): the XML is the model, the
            // empty editor graph is not an error. But an XML shell with no
            // plan item definitions (the editor generates one for an empty
            // graph) is still an empty model: validate and deploy must
            // agree instead of deploying a case that completes instantly
            // with zero plan items.
            if (xml != null && !xml.isBlank()
                    && xmlInspector.wellFormednessProblem(xml).isEmpty()
                    && !xmlInspector.cmmnPlanItemDefinitions(xml).isEmpty()) {
                // Explicit empty editor content + full XML: Lifecycle
                // would show an empty case while runtime runs the XML
                // plan items — one model, two truths. Import must
                // derive editor content from the XML (the editor does);
                // storing an empty graph over full XML is a mismatch,
                // not an XML-only definition.
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_CONTENT_XML_MISMATCH,
                        "Editor content is empty but the XML contains plan "
                                + "items; the editor and runtime would "
                                + "disagree"));
            } else if (xml == null || xml.isBlank()
                    || (xmlInspector.wellFormednessProblem(xml).isEmpty()
                            && xmlInspector.cmmnPlanItemDefinitions(xml)
                                    .isEmpty())) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_NODES_EMPTY,
                        "At least one plan item node is required"));
            }
            return;
        }
        if (xml == null || xml.isBlank()) {
            // Save rejects content-with-plan-items without XML (422
            // MODELING_XML_MISSING) and deploy has nothing to run:
            // validate must not call this valid (sổ tay §7.1).
            problems.add(ValidationProblem.error(ProblemIds.XML_MISSING,
                    "CMMN XML is missing; content with plan items cannot "
                            + "be saved or deployed without its XML"));
        }
        Map<String, JsonNode> nodesById = new HashMap<>();
        Map<String, String> typesById = new HashMap<>();
        for (JsonNode node : nodes) {
            String id = JsonNodes.text(node, "id");
            if (id == null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_NODE_ID_MISSING,
                        "Every node needs an id"));
                continue;
            }
            if (nodesById.putIfAbsent(id, node) != null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_NODE_ID_DUPLICATE,
                        "Duplicate node id '" + id + "'"));
                continue;
            }
            String type = normalizedType(JsonNodes.text(node, "type"));
            typesById.put(id, type);
            if (!NODE_TYPES.contains(type)) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_NODE_TYPE_UNKNOWN,
                        "Node '" + id + "' has unknown CMMN type '"
                                + JsonNodes.text(node, "type") + "'"));
            }
        }
        validateParents(nodesById, typesById, problems);
        validateNodeReferences(tenantId, key, nodesById, typesById, xml, problems);
        validateCaseProps(tenantId, content, problems);
        validateDataContract(content, problems);
        validateEdges(content, nodesById, typesById, problems);
        validateSentries(content, nodesById, typesById, problems);
        validateSentryVariables(content, xml, problems);
    }

    /**
     * Sentry/completion condition syntax: the engine only parses these
     * expressions when a case starts, so a malformed condition
     * ({@code ${approved &&}}) must be an error here — otherwise it
     * passes validate and deploy and the first case start fails with a
     * raw parser error (validate ⇔ deployable). Both the editor
     * content and the XML if-parts are checked.
     */
    private void validateConditionSyntax(JsonNode content, String xml,
            List<ValidationProblem> problems) {
        for (String text : SentryVariableSeeder.conditionTexts(content, xml)) {
            // Whole-field check: exactly one ${...} wrapper (or a bare
            // variable). Text outside the wrapper and a '}' inside a
            // string literal are handled by the checker, not a regex.
            ExpressionSyntaxChecker.conditionProblem(text)
                    .ifPresent(reason -> problems.add(
                            ValidationProblem.error(
                                    ProblemIds.CMMN_SENTRY_CONDITION_INVALID,
                                    "Sentry condition '" + text
                                            + "' is not a valid expression: "
                                            + reason)));
        }
    }

    /**
     * Sentry if-part variables that are neither declared in the data
     * contract nor set by convention (form outcome, initiator) warn at
     * validate time: the case still starts (the runtime seeds an empty
     * value), but the modeller should declare or seed them explicitly
     * instead of discovering the dependency at runtime.
     */
    private void validateSentryVariables(JsonNode content, String xml,
            List<ValidationProblem> problems) {
        java.util.Set<String> declared = new java.util.HashSet<>(
                java.util.Set.of("outcome", "initiator", "businessKey"));
        JsonNode variables = JsonNodes.array(content, "variables");
        if (variables != null) {
            for (JsonNode variable : variables) {
                String name = JsonNodes.text(variable, "name");
                if (name != null) {
                    declared.add(name);
                }
            }
        }
        // Method calls resolve against engine beans, not variables: an
        // unregistered root passes validate/deploy and only blows up at
        // case start with a raw expression error, so warn here. A root
        // declared in the data contract is a variable object, not a bean.
        SentryVariableSeeder.beanMethodCalls(content, xml)
                .forEach((root, method) -> {
                    if (!declared.contains(root)) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_SENTRY_BEAN_UNKNOWN,
                                "Sentry condition calls '" + root + "."
                                        + method + "()' but no service "
                                        + "named '" + root + "' is "
                                        + "registered; the case will fail "
                                        + "to start until the condition "
                                        + "uses a declared variable or a "
                                        + "registered service"));
                    }
                });
        for (String variable : SentryVariableSeeder.seeds(content, xml)
                .keySet()) {
            if (!declared.contains(variable)) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_SENTRY_VARIABLE_UNDECLARED,
                        "Sentry condition variable '" + variable
                                + "' is not declared in the data contract; "
                                + "it starts empty until a task or form "
                                + "sets it"));
            }
        }
    }

    /** Parent must exist, be a stage/plan fragment, and not form a cycle. */
    private void validateParents(Map<String, JsonNode> nodesById,
            Map<String, String> typesById, List<ValidationProblem> problems) {
        Map<String, String> parentById = new HashMap<>();
        Map<String, Integer> childCount = new HashMap<>();
        for (Map.Entry<String, JsonNode> entry : nodesById.entrySet()) {
            String id = entry.getKey();
            String parentId = propsText(entry.getValue(),
                    "parentId", "parent", "stageId", "containerId");
            if (parentId == null) {
                continue;
            }
            parentById.put(id, parentId);
            childCount.merge(parentId, 1, Integer::sum);
            if (!nodesById.containsKey(parentId)) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_PARENT_UNKNOWN,
                        "Node '" + id + "' parent '" + parentId + "' is not a node"));
            } else if (!isContainer(typesById.get(parentId))) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_PARENT_NOT_STAGE,
                        "Node '" + id + "' parent '" + parentId
                                + "' is not a stage or plan fragment"));
            }
        }
        // One problem per cycle, naming every node in it — not one row
        // per node that happens to walk into the same cycle.
        Set<Set<String>> cyclesReported = new HashSet<>();
        for (String id : nodesById.keySet()) {
            List<String> chain = new ArrayList<>();
            String current = id;
            while (current != null && parentById.containsKey(current)) {
                int repeat = chain.indexOf(current);
                if (repeat >= 0) {
                    Set<String> cycle = new HashSet<>(
                            chain.subList(repeat, chain.size()));
                    if (cyclesReported.add(cycle)) {
                        List<String> names = new ArrayList<>(cycle);
                        java.util.Collections.sort(names);
                        problems.add(ValidationProblem.error(
                                ProblemIds.CMMN_PARENT_CYCLE,
                                "Parent chain cycles between nodes "
                                        + names + "; a stage cannot "
                                        + "contain itself"));
                    }
                    break;
                }
                chain.add(current);
                current = parentById.get(current);
            }
        }
        for (Map.Entry<String, String> entry : typesById.entrySet()) {
            if (childCount.getOrDefault(entry.getKey(), 0) > 0) {
                continue;
            }
            if (STAGE.equals(entry.getValue())) {
                problems.add(ValidationProblem.warning(ProblemIds.CMMN_STAGE_EMPTY,
                        "Stage '" + entry.getKey() + "' contains no plan items"));
            } else if (PLAN_FRAGMENT.equals(entry.getValue())) {
                problems.add(ValidationProblem.warning(ProblemIds.CMMN_PLAN_FRAGMENT_EMPTY,
                        "Plan fragment '" + entry.getKey() + "' contains no plan items"));
            }
        }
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
    private void validateNodeReferences(String tenantId, String ownKey,
            Map<String, JsonNode> nodesById, Map<String, String> typesById,
            String xml, List<ValidationProblem> problems) {
        for (Map.Entry<String, JsonNode> entry : nodesById.entrySet()) {
            String id = entry.getKey();
            JsonNode node = entry.getValue();
            String type = typesById.getOrDefault(id, "");
            switch (type) {
                case PROCESS_TASK -> checkReference(tenantId, id, node, "process",
                        new String[]{"processKey", "processDefinitionKey", "processRef",
                                "calledElement", "refKey", "referenceKey"},
                        ProblemIds.CMMN_PROCESS_REFERENCE_MISSING,
                        ProblemIds.CMMN_PROCESS_REFERENCE_NOT_FOUND,
                        ProblemIds.CMMN_PROCESS_REFERENCE_NOT_DEPLOYED,
                        referenceChecker::processExists,
                        referenceChecker::processDeployed, null, problems);
                case CASE_TASK -> checkReference(tenantId, id, node, "case",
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
                                ProblemIds.CMMN_DECISION_REFERENCE_MISSING,
                                "Decision task '" + id + "' references both "
                                        + "a decision table and a decision "
                                        + "service; choose one"));
                    } else if (propsText(node, "decisionServiceKey") != null) {
                        checkDecisionService(tenantId, id,
                                propsText(node, "decisionServiceKey"),
                                problems);
                    } else {
                        checkReference(tenantId, id, node, "decision",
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
                    if (propsText(node, "serviceKey", "delegateExpression",
                            "className", "class", "expression") == null) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_SERVICE_TASK_CONFIG_MISSING,
                                "Service task '" + id + "' has no service key, "
                                        + "delegate expression, class or expression"));
                    }
                }
                case "audittask" -> {
                    if (propsText(node, "auditType") == null) {
                        problems.add(ValidationProblem.warning(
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
            checkOptionalReference(tenantId, id, node, "form",
                    new String[]{"formKey", "formRef"},
                    ProblemIds.CMMN_FORM_REFERENCE_NOT_FOUND,
                    referenceChecker::formExists, problems);
            checkOptionalReference(tenantId, id, node, "SLA",
                    new String[]{"slaKey", "slaRef"},
                    ProblemIds.CMMN_SLA_REFERENCE_NOT_FOUND,
                    referenceChecker::slaExists, problems);
            validateCaseFields(tenantId, "Node '" + id + "'", node, problems);
            validateRules(id, node, problems);
            validateCompletionCondition(id, type, node, xml, problems);
            validateDiscretionaryParent(id, node, nodesById, typesById, problems);
        }
    }

    @FunctionalInterface
    private interface ReferenceLookup {
        boolean exists(String tenantId, String key);
    }

    /**
     * Required reference: missing warns, present-but-unknown errors, and
     * present-but-undeployed errors too — the draft exists, so existence
     * alone passes, yet the engine cannot resolve it at case start.
     */
    private void checkReference(String tenantId, String id, JsonNode node, String label,
            String[] fields, String missingId, String notFoundId,
            String notDeployedId, ReferenceLookup lookup,
            ReferenceLookup deployedLookup, String ownCaseKey,
            List<ValidationProblem> problems) {
        String reference = propsText(node, fields);
        if (reference == null) {
            problems.add(ValidationProblem.warning(missingId,
                    "Node '" + id + "' has no " + label + " reference"));
        } else {
            checkExists(tenantId, id, label, reference, notFoundId,
                    notDeployedId, lookup, deployedLookup, ownCaseKey,
                    problems);
        }
    }

    /** Optional reference: only checked when present. */
    private void checkOptionalReference(String tenantId, String id, JsonNode node,
            String label, String[] fields, String notFoundId,
            ReferenceLookup lookup, List<ValidationProblem> problems) {
        String reference = propsText(node, fields);
        if (reference != null) {
            checkExists(tenantId, id, label, reference, notFoundId, null,
                    lookup, null, null, problems);
        }
    }

    private void checkExists(String tenantId, String id, String label, String reference,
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
        if (!KEY_PATTERN.matcher(reference).matches()) {
            String message = "Node '" + id + "' " + label + " reference '"
                    + reference + "' is not a valid key";
            problems.add(ValidationProblem.error(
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
                    + "; create and deploy it in this tenant or change"
                    + " the reference — deploy is blocked";
            problems.add(ValidationProblem.error(notFoundId, message));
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
    private void checkDecisionService(String tenantId, String id,
            String serviceKey, List<ValidationProblem> problems) {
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
    private void validateCaseFields(String tenantId, String owner, JsonNode node,
            List<ValidationProblem> problems) {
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

    private void checkKeyFormat(String owner, String label, String value,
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
    private void validateCompletionCondition(String id, String type, JsonNode node,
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
    private void validateDiscretionaryParent(String id, JsonNode node,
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

    private boolean flag(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if ((value == null || !value.isBoolean()) && node != null
                && node.hasNonNull("props")) {
            value = node.get("props").get(field);
        }
        return value != null && value.isBoolean() && value.asBoolean();
    }

    /** Case-level props: security/sequence/status/case-view/initiator/groups. */
    private void validateCaseProps(String tenantId, JsonNode content,
            List<ValidationProblem> problems) {
        JsonNode caseProps = content.hasNonNull("caseProps")
                ? content.get("caseProps") : null;
        if (caseProps == null || !caseProps.isObject()) {
            return;
        }
        validateCaseFields(tenantId, "Case", caseProps, problems);
        validateCaseRoles(caseProps, problems);
        String initiator = JsonNodes.text(caseProps, "initiator");
        if (initiator != null && !IDENT_PATTERN.matcher(initiator).matches()) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_DATA_CONTRACT_NAME_INVALID,
                    "Case initiator '" + initiator + "' is not a valid variable name"));
        }
        String groups = JsonNodes.text(caseProps, "candidateStarterGroups");
        if (groups != null) {
            for (String group : groups.split(",")) {
                String trimmed = group.trim();
                if (!trimmed.isEmpty() && !KEY_PATTERN.matcher(trimmed).matches()) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.CMMN_REFERENCE_KEY_INVALID,
                            "Case candidate starter group '" + trimmed
                                    + "' is not a valid key"));
                }
            }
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
    private void validateRules(String id, JsonNode node,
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

    private boolean isCondition(String value) {
        return ExpressionSyntaxChecker.conditionProblem(value).isEmpty();
    }

    /**
     * Case roles ({@code caseProps.caseRoles}):
     * {@code "roleName:group1,group2; role2"} — role names and groups
     * must be valid keys, roles must not repeat. Roles deploy as
     * {@code cmmn:caseRoles} (reordered after the plan model for the
     * converter XSD) but the OSS engine has no case-role model, so the
     * group mapping is modeling only (partial, warned).
     */
    private void validateCaseRoles(JsonNode caseProps,
            List<ValidationProblem> problems) {
        String caseRoles = JsonNodes.text(caseProps, "caseRoles");
        if (caseRoles == null) {
            return;
        }
        Set<String> seen = new HashSet<>();
        for (String part : caseRoles.split(";")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] nameAndGroups = trimmed.split(":", 2);
            String role = nameAndGroups[0].trim();
            if (!KEY_PATTERN.matcher(role).matches()) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_CASE_ROLES_INVALID,
                        "Case role '" + role + "' is not a valid key "
                                + "(format role:group1,group2; role2)"));
                continue;
            }
            if (!seen.add(role)) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_CASE_ROLE_DUPLICATE,
                        "Case role '" + role + "' is declared twice"));
            }
            if (nameAndGroups.length > 1) {
                for (String group : nameAndGroups[1].split(",")) {
                    String trimmedGroup = group.trim();
                    if (!trimmedGroup.isEmpty()
                            && !KEY_PATTERN.matcher(trimmedGroup).matches()) {
                        problems.add(ValidationProblem.warning(
                                ProblemIds.CMMN_CASE_ROLES_INVALID,
                                "Case role '" + role + "' group '"
                                        + trimmedGroup + "' is not a valid key"));
                    }
                }
            }
        }
        if (!seen.isEmpty()) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_CASE_ROLES_NOT_RUNTIME,
                    "Case roles " + seen + " apply when triggering "
                            + "events, planning discretionary items, "
                            + "reading and terminating the case. "
                            + "Deploy is still allowed"));
        }
    }

    /**
     * Data contract: {@code variables:[{name,type,required}]} and/or a
     * {@code dataContract} string of {@code name:type*} entries separated
     * by ';' or newlines (the editor's sr:reference form).
     */
    private void validateDataContract(JsonNode content,
            List<ValidationProblem> problems) {
        Set<String> seen = new HashSet<>();
        JsonNode variables = JsonNodes.array(content, "variables");
        if (variables != null) {
            for (JsonNode variable : variables) {
                if (variable.isString()) {
                    checkContractEntry(variable.asString(), seen, problems);
                } else {
                    checkContractVariable(JsonNodes.text(variable, "name"),
                            JsonNodes.text(variable, "type"), seen, problems);
                }
            }
        }
        String contract = JsonNodes.text(content, "dataContract");
        if (contract == null && content.hasNonNull("caseProps")) {
            contract = JsonNodes.text(content.get("caseProps"), "dataContract");
        }
        if (contract != null) {
            for (String entry : contract.split("[;\\n]")) {
                if (!entry.isBlank()) {
                    checkContractEntry(entry.trim(), seen, problems);
                }
            }
        }
    }

    private void checkContractEntry(String entry, Set<String> seen,
            List<ValidationProblem> problems) {
        String trimmed = entry.trim();
        boolean required = trimmed.endsWith("*");
        String body = required ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        String[] parts = body.split(":", 2);
        checkContractVariable(parts[0].trim(),
                parts.length > 1 ? parts[1].trim() : null, seen, problems);
    }

    private void checkContractVariable(String name, String type, Set<String> seen,
            List<ValidationProblem> problems) {
        if (name == null || !IDENT_PATTERN.matcher(name).matches()) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_DATA_CONTRACT_NAME_INVALID,
                    "Data contract variable '" + name + "' is not a valid name"));
            return;
        }
        if (!seen.add(name)) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_DATA_CONTRACT_DUPLICATE,
                    "Data contract variable '" + name + "' is declared twice"));
        }
        if (type != null && !type.isBlank()
                && !CONTRACT_TYPES.contains(type.toLowerCase(Locale.ROOT))) {
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_DATA_CONTRACT_TYPE_INVALID,
                    "Data contract variable '" + name + "' has unknown type '"
                            + type + "'"));
        }
    }

    private void validateEdges(JsonNode content, Map<String, JsonNode> nodesById,
            Map<String, String> typesById, List<ValidationProblem> problems) {
        JsonNode edges = JsonNodes.array(content, "edges");
        if (edges == null) {
            return;
        }
        for (JsonNode edge : edges) {
            String edgeId = JsonNodes.text(edge, "id");
            String source = JsonNodes.text(edge, "source");
            String target = JsonNodes.text(edge, "target");
            if (source == null || !nodesById.containsKey(source)) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_EDGE_SOURCE_UNKNOWN,
                        source == null ? "Edge '" + edgeId + "' is missing its source"
                                : "Edge '" + edgeId + "' source '" + source
                                        + "' is not a node"));
            }
            if (target == null || !nodesById.containsKey(target)) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_EDGE_TARGET_UNKNOWN,
                        target == null ? "Edge '" + edgeId + "' is missing its target"
                                : "Edge '" + edgeId + "' target '" + target
                                        + "' is not a node"));
            }
            String edgeEvent = propsText(edge, "standardEvent", "event");
            if (source != null && edgeEvent != null
                    && OCCUR_ONLY_TYPES.contains(typesById.get(source))
                    && !EVENT_OCCUR.equals(normalizedType(edgeEvent))) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_SENTRY_EVENT_INVALID,
                        "Sentry '" + edgeId + "' waits for '" + edgeEvent
                                + "' from '" + source + "', but a listener"
                                + " or milestone only emits 'occur'; the"
                                + " sentry would never fire"));
            }
            if (source != null && source.equals(target)) {
                // A self-loop sentry can never fire (the item waits for
                // itself); it must not validate/deploy silently.
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_SENTRY_SOURCE_EQUALS_TARGET,
                        "Edge '" + edgeId + "' source and target are both '"
                                + source + "'; a step cannot wait for itself"));
            }
        }
    }

    private void validateSentries(JsonNode content, Map<String, JsonNode> nodesById,
            Map<String, String> typesById, List<ValidationProblem> problems) {
        List<Sentry> sentries = new ArrayList<>();
        collectSentries(JsonNodes.array(content, "sentries"), null, sentries);
        collectSentries(JsonNodes.array(content, "entrySentries"), KIND_ENTRY, sentries);
        collectSentries(JsonNodes.array(content, "exitSentries"), KIND_EXIT, sentries);

        Set<String> sentryIds = new HashSet<>();
        for (Sentry sentry : sentries) {
            if (sentry.id() == null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_ID_MISSING,
                        "Every sentry needs an id"));
            } else if (!sentryIds.add(sentry.id())) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_ID_DUPLICATE,
                        "Duplicate sentry id '" + sentry.id() + "'"));
            }
            String label = sentry.id() == null ? "<no id>" : sentry.id();
            if (sentry.kind() == null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_KIND_INVALID,
                        "Sentry '" + label + "' kind must be entry or exit"));
            }
            if (sentry.targetId() == null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_TARGET_MISSING,
                        "Sentry '" + label + "' has no target plan item"));
            } else if (!nodesById.containsKey(sentry.targetId())) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_TARGET_UNKNOWN,
                        "Sentry '" + label + "' target '" + sentry.targetId()
                                + "' is not a node"));
            } else if (KIND_EXIT.equals(sentry.kind())
                    && !isContainer(typesById.get(sentry.targetId()))) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_SENTRY_EXIT_TARGET_NOT_STAGE,
                        "Exit sentry '" + label + "' target '" + sentry.targetId()
                                + "' is not a stage or plan fragment"));
            }
            if (sentry.sources().isEmpty() && sentry.condition() == null) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_SENTRY_SOURCE_MISSING,
                        "Sentry '" + label + "' needs a source plan item or a condition"));
            }
            for (Source source : sentry.sources()) {
                if (source.sourceId() == null
                        || !nodesById.containsKey(source.sourceId())) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_SENTRY_SOURCE_UNKNOWN,
                            "Sentry '" + label + "' source '" + source.sourceId()
                                    + "' is not a node"));
                } else if (source.sourceId().equals(sentry.targetId())) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_SENTRY_SOURCE_EQUALS_TARGET,
                            "Sentry '" + label + "' source and target are both '"
                                    + source.sourceId() + "'"));
                }
                if (source.standardEvent() != null
                        && !STANDARD_EVENTS.contains(normalizedType(source.standardEvent()))) {
                    problems.add(ValidationProblem.warning(
                            ProblemIds.CMMN_SENTRY_EVENT_INVALID,
                            "Sentry '" + label + "' standard event '"
                                    + source.standardEvent() + "' is not a CMMN event"));
                }
                if (OCCUR_ONLY_TYPES.contains(typesById.get(source.sourceId()))
                        && source.standardEvent() != null
                        && !EVENT_OCCUR.equals(normalizedType(
                                source.standardEvent()))) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_SENTRY_EVENT_INVALID,
                            "Sentry '" + label + "' waits for '"
                                    + source.standardEvent() + "' from '"
                                    + source.sourceId() + "', but a listener"
                                    + " or milestone only emits 'occur'; the"
                                    + " sentry would never fire"));
                }
                if ("casefileitem".equals(typesById.get(source.sourceId()))
                        && source.standardEvent() != null
                        && "delete".equals(normalizedType(
                                source.standardEvent()))) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_CASE_FILE_TRANSITION_NOT_SUPPORTED,
                            "Sentry '" + label + "' waits for case file "
                                    + "item '" + source.sourceId()
                                    + "' to be deleted, which cannot run; "
                                    + "deploy is blocked"));
                }
            }
            // Condition syntax (closed ${...} and EL grammar) is an
            // error in validateConditionSyntax, shared with the XML
            // if-parts; no separate warning here.
        }
    }

    private record Source(String sourceId, String standardEvent) {
    }

    private record Sentry(String id, String kind, String targetId,
                          List<Source> sources, String condition) {
    }

    private void collectSentries(JsonNode array, String forcedKind, List<Sentry> sentries) {
        if (array == null) {
            return;
        }
        for (JsonNode node : array) {
            String kind = forcedKind != null ? forcedKind
                    : normalizedKind(propsText(node, "kind", "type", "criterion"));
            List<Source> sources = new ArrayList<>();
            JsonNode onParts = JsonNodes.array(node, "onParts");
            if (onParts != null) {
                for (JsonNode onPart : onParts) {
                    sources.add(new Source(
                            propsText(onPart, "sourceId", "source", "sourceRef"),
                            propsText(onPart, "standardEvent", "event")));
                }
            } else {
                String sourceId = propsText(node, "sourceId", "source", "sourceRef");
                if (sourceId != null) {
                    sources.add(new Source(sourceId,
                            propsText(node, "standardEvent", "event")));
                }
            }
            sentries.add(new Sentry(
                    JsonNodes.text(node, "id"),
                    kind,
                    propsText(node, "targetId", "target", "targetRef", "planItemId"),
                    sources,
                    propsText(node, "condition", "ifPart", "conditionExpression")));
        }
    }

    /** entry/entryCriterion -> entry, exit/exitCriterion -> exit, absent -> entry. */
    private String normalizedKind(String kind) {
        if (kind == null) {
            return KIND_ENTRY;
        }
        String normalized = normalizedType(kind);
        if (normalized.contains(KIND_ENTRY)) {
            return KIND_ENTRY;
        }
        if (normalized.contains(KIND_EXIT)) {
            return KIND_EXIT;
        }
        return null;
    }

    private boolean isContainer(String type) {
        return STAGE.equals(type) || PLAN_FRAGMENT.equals(type);
    }

    /** First non-blank string among {@code fields}, flat on the node or under props. */
    private String propsText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = JsonNodes.text(node, field);
            if (value == null && node != null && node.hasNonNull("props")) {
                value = JsonNodes.text(node.get("props"), field);
            }
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private void validateXml(String tenantId, String key, JsonNode content,
            String xml, List<ValidationProblem> problems) {
        if (xml == null || xml.isBlank()) {
            return;
        }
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
        validateXmlReferences(tenantId, key, xml, problems);
        validateContentMatchesXml(content, xml, problems);
        validateXmlSentries(content, xml, problems);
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
    private void validateXmlReferences(String tenantId, String ownKey, String xml,
            List<ValidationProblem> problems) {
        // External process/case/decision references in the XML itself:
        // the same dangling-reference error as the editor graph check
        // (identical message, so dedup merges the two), covering models
        // whose props are empty but whose XML points nowhere in this
        // tenant (wave1b runtime-2).
        var externalRefs = xmlInspector.cmmnExternalReferences(xml);
        // A decision task referencing both a decision table and a
        // decision service is a deploy 422 (compiler); name it here
        // with the same message as the graph check so dedup merges.
        Set<String> bothDecisionNodes = new HashSet<>();
        for (var ref : externalRefs) {
            if (!"decisionService".equals(ref.kind())) {
                continue;
            }
            boolean alsoTable = externalRefs.stream().anyMatch(other ->
                    "decision".equals(other.kind())
                            && java.util.Objects.equals(other.nodeId(),
                                    ref.nodeId()));
            if (alsoTable && bothDecisionNodes.add(ref.nodeId())) {
                problems.add(ValidationProblem.error(
                        ProblemIds.CMMN_DECISION_REFERENCE_MISSING,
                        "Decision task '"
                                + (ref.nodeId() == null ? "<no id>"
                                        : ref.nodeId())
                                + "' references both a decision table and"
                                + " a decision service; choose one"));
            }
        }
        for (var ref : externalRefs) {
            String nodeId = ref.nodeId() == null ? "<no id>"
                    : ref.nodeId();
            if ("decisionService".equals(ref.kind())) {
                if (!bothDecisionNodes.contains(ref.nodeId())) {
                    checkDecisionService(tenantId, nodeId,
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
            ReferenceLookup lookup = switch (ref.kind()) {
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
            ReferenceLookup deployedLookup = switch (ref.kind()) {
                case "process" -> referenceChecker::processDeployed;
                case "case" -> referenceChecker::caseDeployed;
                default -> referenceChecker::decisionDeployed;
            };
            checkExists(tenantId, nodeId,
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
                xmlInspector.elementIdsByLocalName(xml, "sentry");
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
     * Sentry relations are part of the one model too: a sentry whose
     * sourceRef points at a plan item that does not exist is an error
     * here (not a raw XSD failure at deploy), and every editor
     * edge/sentry must exist in the XML and vice versa — otherwise the
     * step silently waits for nothing (or for something the editor
     * does not show) at runtime.
     */
    private void validateXmlSentries(JsonNode content, String xml,
            List<ValidationProblem> problems) {
        List<XmlInspector.CmmnSentry> xmlSentries =
                xmlInspector.cmmnSentries(xml);
        // A sentry waits on a plan item (or a case file item), not on a
        // definition: sourceRef at the wrong element type deploys no
        // better than a dangling one.
        Set<String> sourceIds = xmlInspector.elementIdsByLocalName(xml,
                "planItem", "discretionaryItem", "caseFileItem");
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

    private void addXmlRelations(Set<String> relations,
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
    private Set<String> contentSentryRelations(JsonNode content) {
        Set<String> relations = new HashSet<>();
        JsonNode edges = JsonNodes.array(content, "edges");
        if (edges != null) {
            for (JsonNode edge : edges) {
                String source = JsonNodes.text(edge, "source");
                String target = JsonNodes.text(edge, "target");
                if (source == null || target == null) {
                    continue;
                }
                String kind = normalizedKind(
                        propsText(edge, "kind", "type", "criterion"));
                relations.add(source + "|" + target + "|"
                        + (kind == null ? KIND_ENTRY : kind));
            }
        }
        List<Sentry> sentries = new ArrayList<>();
        collectSentries(JsonNodes.array(content, "sentries"), null, sentries);
        collectSentries(JsonNodes.array(content, "entrySentries"),
                KIND_ENTRY, sentries);
        collectSentries(JsonNodes.array(content, "exitSentries"),
                KIND_EXIT, sentries);
        for (Sentry sentry : sentries) {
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
            for (Source source : sentry.sources()) {
                if (source.sourceId() != null) {
                    relations.add(source.sourceId() + "|"
                            + sentry.targetId() + "|" + kind);
                }
            }
        }
        return relations;
    }

    /**
     * Lifecycle/Diagram/XML are one model: every editor node must exist in
     * the XML under the same id, name and node type, and vice versa.
     * Otherwise deploy runs the XML and the step silently vanishes, is
     * renamed, or runs as a different kind of step at runtime
     * (own-decision; same severity as the case-id mismatch above).
     * XML-only definitions (no editor nodes) skip the check.
     */
    private void validateContentMatchesXml(JsonNode content, String xml,
            List<ValidationProblem> problems) {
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
     * {@code cmmn:HumanTask} / {@code human-task} -> {@code humantask};
     * {@code timerEventListener} is an alias of the editor's {@code timerEvent}.
     */
    private String normalizedType(String type) {
        if (type == null) {
            return "";
        }
        String local = type.substring(type.lastIndexOf(':') + 1);
        String normalized = local.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        return "timereventlistener".equals(normalized) ? TIMER_EVENT : normalized;
    }
}
