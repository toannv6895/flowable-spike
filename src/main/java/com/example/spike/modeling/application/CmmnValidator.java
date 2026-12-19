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
 * definitions, form, SLA, case-view page) and also only warn when missing,
 * so a draft can point at a model that is not created yet. Case-level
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
            validateGraph(tenant, content, xml, problems);
        }
        validateXml(key, xml, problems);
        return problems;
    }

    private void validateGraph(String tenantId, JsonNode content,
            String xml, List<ValidationProblem> problems) {
        JsonNode nodes = JsonNodes.array(content, "nodes");
        if (JsonNodes.size(nodes) == 0) {
            problems.add(ValidationProblem.error(ProblemIds.CMMN_NODES_EMPTY,
                    "At least one plan item node is required"));
            return;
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
        validateNodeReferences(tenantId, nodesById, typesById, xml, problems);
        validateCaseProps(tenantId, content, problems);
        validateDataContract(content, problems);
        validateEdges(content, nodesById, problems);
        validateSentries(content, nodesById, typesById, problems);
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
        Set<String> cycleReported = new HashSet<>();
        for (String id : nodesById.keySet()) {
            Set<String> seen = new HashSet<>();
            String current = id;
            while (current != null && parentById.containsKey(current)) {
                if (!seen.add(current)) {
                    if (cycleReported.add(current)) {
                        problems.add(ValidationProblem.error(ProblemIds.CMMN_PARENT_CYCLE,
                                "Parent chain of node '" + id + "' cycles at '"
                                        + current + "'"));
                    }
                    break;
                }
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
     * All of these warn rather than error: the graph stays saveable as a
     * draft pointing at models that do not exist yet.
     */
    private void validateNodeReferences(String tenantId,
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
                        referenceChecker::processExists, problems);
                case CASE_TASK -> checkReference(tenantId, id, node, "case",
                        new String[]{"caseKey", "caseDefinitionKey", "caseRef",
                                "calledElement", "refKey", "referenceKey"},
                        ProblemIds.CMMN_CASE_REFERENCE_MISSING,
                        ProblemIds.CMMN_CASE_REFERENCE_NOT_FOUND,
                        referenceChecker::caseExists, problems);
                case DECISION_TASK -> {
                    // Decision service excludes a decision table [observed].
                    if (propsText(node, "decisionServiceKey") != null
                            && propsText(node, "decisionKey") != null) {
                        problems.add(ValidationProblem.error(
                                ProblemIds.CMMN_DECISION_REFERENCE_MISSING,
                                "Decision task '" + id + "' references both "
                                        + "a decision table and a decision "
                                        + "service; choose one"));
                    } else if (propsText(node, "decisionServiceKey") == null) {
                        checkReference(tenantId, id, node, "decision",
                                new String[]{"decisionKey", "decisionTableKey",
                                        "decisionRef",
                                        "decisionTableReferenceKey", "refKey",
                                        "referenceKey"},
                                ProblemIds.CMMN_DECISION_REFERENCE_MISSING,
                                ProblemIds.CMMN_DECISION_REFERENCE_NOT_FOUND,
                                referenceChecker::decisionExists, problems);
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

    /** Required reference: missing warns, present-but-unknown warns. */
    private void checkReference(String tenantId, String id, JsonNode node, String label,
            String[] fields, String missingId, String notFoundId,
            ReferenceLookup lookup, List<ValidationProblem> problems) {
        String reference = propsText(node, fields);
        if (reference == null) {
            problems.add(ValidationProblem.warning(missingId,
                    "Node '" + id + "' has no " + label + " reference"));
        } else {
            checkExists(tenantId, id, label, reference, notFoundId, lookup, problems);
        }
    }

    /** Optional reference: only checked when present. */
    private void checkOptionalReference(String tenantId, String id, JsonNode node,
            String label, String[] fields, String notFoundId,
            ReferenceLookup lookup, List<ValidationProblem> problems) {
        String reference = propsText(node, fields);
        if (reference != null) {
            checkExists(tenantId, id, label, reference, notFoundId, lookup, problems);
        }
    }

    private void checkExists(String tenantId, String id, String label, String reference,
            String notFoundId, ReferenceLookup lookup,
            List<ValidationProblem> problems) {
        if (!KEY_PATTERN.matcher(reference).matches()) {
            problems.add(ValidationProblem.warning(ProblemIds.CMMN_REFERENCE_KEY_INVALID,
                    "Node '" + id + "' " + label + " reference '" + reference
                            + "' is not a valid key"));
        } else if (!lookup.exists(tenantId, reference)) {
            problems.add(ValidationProblem.warning(notFoundId,
                    "Node '" + id + "' " + label + " reference '" + reference
                            + "' does not exist in this tenant"));
        }
    }

    /**
     * Security-policy/sequence/case-view keys and business status, on a node
     * or on the case itself. Security/sequence have no registry yet, so
     * they are format-only; the case-view page is existence-checked.
     */
    private void validateCaseFields(String tenantId, String owner, JsonNode node,
            List<ValidationProblem> problems) {
        checkKeyFormat(owner, "security policy",
                propsText(node, "securityPolicyKey"), problems);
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
        boolean closedExpression = condition.startsWith("${")
                && condition.endsWith("}") && condition.length() > 3;
        if (!closedExpression && !IDENT_PATTERN.matcher(condition).matches()) {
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
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_APPLICABILITY_RULE_INVALID,
                        "Node '" + id + "' applicability rule '" + applicability
                                + "' is not a closed ${...} expression"));
            }
            if (!flag(node, "discretionary")) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_APPLICABILITY_NOT_DISCRETIONARY,
                        "Node '" + id + "' applicability rule only takes "
                                + "effect on a discretionary item"));
            } else {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_APPLICABILITY_ENGINE_IGNORED,
                        "Node '" + id + "' applicability rule is ignored by "
                                + "the OSS engine; the modeling runtime "
                                + "enforces it when listing/planning "
                                + "discretionary items (partial)"));
            }
        }
        String completionNeutral = propsText(node, "completionNeutralRule");
        if (completionNeutral != null) {
            if (!isCondition(completionNeutral)) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_COMPLETION_NEUTRAL_RULE_INVALID,
                        "Node '" + id + "' completion-neutral rule '"
                                + completionNeutral
                                + "' is not a closed ${...} expression"));
            }
            problems.add(ValidationProblem.warning(
                    ProblemIds.CMMN_COMPLETION_NEUTRAL_NOT_RUNTIME,
                    "Node '" + id + "' completion-neutral rule "
                            + "compiles at deploy to a requiredRule of "
                            + "!(neutral) (the OSS converter XSD rejects "
                            + "completionNeutralRule itself); the engine "
                            + "evaluates it when the plan item is created, "
                            + "so a condition turning true later does not "
                            + "retroactively unblock the stage (partial)"));
        }
    }

    private boolean isCondition(String value) {
        return (value.startsWith("${") && value.endsWith("}")
                && value.length() > 3)
                || IDENT_PATTERN.matcher(value).matches();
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
                    "Case roles " + seen + " are enforced by the "
                            + "modeling runtime on user-event trigger and "
                            + "discretionary planning via "
                            + "authorizedRoleRefs/performerRef (the OSS "
                            + "engine itself has no case-role model; other "
                            + "actions are not role-checked, partial)"));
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
            List<ValidationProblem> problems) {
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
                        "Edge '" + edgeId + "' source '" + source + "' is not a node"));
            }
            if (target == null || !nodesById.containsKey(target)) {
                problems.add(ValidationProblem.error(ProblemIds.CMMN_EDGE_TARGET_UNKNOWN,
                        "Edge '" + edgeId + "' target '" + target + "' is not a node"));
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
                if ("casefileitem".equals(typesById.get(source.sourceId()))
                        && source.standardEvent() != null
                        && "delete".equals(normalizedType(
                                source.standardEvent()))) {
                    problems.add(ValidationProblem.error(
                            ProblemIds.CMMN_CASE_FILE_TRANSITION_NOT_SUPPORTED,
                            "Sentry '" + label + "' waits for case file "
                                    + "item '" + source.sourceId()
                                    + "' delete: the OSS variable event "
                                    + "listener has no delete change type, "
                                    + "so deploy is blocked"));
                }
            }
            String condition = sentry.condition();
            if (condition != null && condition.startsWith("${") && !condition.endsWith("}")) {
                problems.add(ValidationProblem.warning(
                        ProblemIds.CMMN_SENTRY_CONDITION_INVALID,
                        "Sentry '" + label + "' condition '" + condition
                                + "' is not a closed ${...} expression"));
            }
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

    private void validateXml(String key, String xml, List<ValidationProblem> problems) {
        if (xml == null || xml.isBlank()) {
            return;
        }
        xmlInspector.wellFormednessProblem(xml).ifPresent(message -> problems.add(
                ValidationProblem.error(ProblemIds.XML_NOT_WELL_FORMED,
                        "XML is not well-formed: " + message)));
        if (key != null) {
            var caseId = xmlInspector.firstElementId(xml, "case");
            if (caseId.isEmpty() || !caseId.get().equals(key)) {
                problems.add(ValidationProblem.warning(ProblemIds.XML_ID_MISMATCH,
                        "CMMN case id '" + caseId.orElse("<none>")
                                + "' differs from key '" + key + "'"));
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
