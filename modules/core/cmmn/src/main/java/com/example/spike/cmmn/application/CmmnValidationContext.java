package com.example.spike.cmmn.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import com.example.spike.engineshared.api.JsonNodes;
import com.example.spike.engineshared.api.XmlInspector;
import com.example.spike.engineshared.api.ValidationProblem;

/**
 * Explicit mutable state shared by the CMMN validation rules
 * (step 7f): the collaborators, the validate inputs, the problem
 * list rules append to in registry order, and the graph/XML state
 * the collection rules establish for later rules. No rule keeps
 * hidden state in fields; everything a rule reads or writes is
 * here. Constants and node-property helpers shared by the rule
 * families also live here, moved verbatim from
 * {@code CmmnValidator}.
 */
final class CmmnValidationContext {

    static final String STAGE = "stage";
    static final String PLAN_FRAGMENT = "planfragment";
    static final String HUMAN_TASK = "humantask";
    static final String PROCESS_TASK = "processtask";
    static final String CASE_TASK = "casetask";
    static final String DECISION_TASK = "decisiontask";
    static final String TIMER_EVENT = "timerevent";

    static final Set<String> NODE_TYPES = Set.of(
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
    static final Set<String> STANDARD_EVENTS = Set.of(
            "create", "enable", "disable", "reenable", "start", "manualstart",
            "suspend", "resume", "parentsuspend", "parentresume", "complete",
            "fault", "terminate", "exit", "occur", "close",
            // CaseFileItemTransition values for case-file on-parts.
            "update", "delete", "addchild", "removechild", "addreference",
            "removereference", "replace");

    /** Sources that only ever emit {@code occur} (listeners, milestone):
     *  a sentry waiting for e.g. {@code complete} from them never fires. */
    static final Set<String> OCCUR_ONLY_TYPES = Set.of(
            "usereventlistener", TIMER_EVENT, "signaleventlistener",
            "variableeventlistener", "genericeventlistener", "milestone");
    static final String EVENT_OCCUR = "occur";

    static final String KIND_ENTRY = "entry";
    static final String KIND_EXIT = "exit";

    /** Reference key format, mirroring the editor's CMMN_KEY_PATTERN. */
    static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z][\\w.-]*");
    static final Pattern IDENT_PATTERN = Pattern.compile("[A-Za-z_][\\w.]*");
    static final Pattern BUSINESS_STATUS_PATTERN =
            Pattern.compile("[A-Za-z0-9][\\w .:/-]*");
    static final Set<String> CONTRACT_TYPES = Set.of(
            "string", "number", "integer", "long", "double", "boolean",
            "date", "datetime", "object", "array", "any");


    final XmlInspector xmlInspector;
    final CmmnReferenceChecker referenceChecker;
    final CmmnXmlSchemaChecker schemaChecker;

    final String tenantId;
    final String key;
    final JsonNode content;
    final String xml;
    final List<ValidationProblem> problems = new ArrayList<>();

    /** Graph nodes by id / normalised type, filled by the graph
     *  collection rule; empty until then. */
    final Map<String, JsonNode> nodesById = new HashMap<>();
    final Map<String, String> typesById = new HashMap<>();

    /** True once a non-empty editor graph was collected; graph
     *  rules after collection are no-ops otherwise (missing
     *  content or XML-only/empty graph), exactly as the old
     *  {@code validateGraph} early return. */
    boolean graphActive;

    /** True once non-blank XML passed the XML head rule; XML
     *  rules are no-ops otherwise, exactly as the old
     *  {@code validateXml} early return. */
    boolean xmlActive;

    CmmnValidationContext(XmlInspector xmlInspector,
                          CmmnReferenceChecker referenceChecker,
                          CmmnXmlSchemaChecker schemaChecker,
                          String tenantId, String key,
                          JsonNode content, String xml) {
        this.xmlInspector = xmlInspector;
        this.referenceChecker = referenceChecker;
        this.schemaChecker = schemaChecker;
        this.tenantId = tenantId;
        this.key = key;
        this.content = content;
        this.xml = xml;
    }

    /**
     * {@code cmmn:HumanTask} / {@code human-task} -> {@code humantask};
     * {@code timerEventListener} is an alias of the editor's {@code timerEvent}.
     */
    static String normalizedType(String type) {
        if (type == null) {
            return "";
        }
        String local = type.substring(type.lastIndexOf(':') + 1);
        String normalized = local.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        return "timereventlistener".equals(normalized) ? TIMER_EVENT : normalized;
    }

    static String propsText(JsonNode node, String... fields) {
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

    static boolean isContainer(String type) {
        return STAGE.equals(type) || PLAN_FRAGMENT.equals(type);
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    static boolean flag(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if ((value == null || !value.isBoolean()) && node != null
                && node.hasNonNull("props")) {
            value = node.get("props").get(field);
        }
        return value != null && value.isBoolean() && value.asBoolean();
    }

    static boolean propsBoolean(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if ((value == null || value.isNull())
                && node != null && node.hasNonNull("props")) {
            value = node.get("props").get(field);
        }
        return value != null && value.isBoolean()
                && value.asBoolean();
    }
}
