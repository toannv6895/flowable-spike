package com.example.spike.engineshared.api;

/** Stable validation problem ids returned by the validate endpoint. */
public final class ProblemIds {
    public static final String CONTENT_MISSING = "MODELING_CONTENT_MISSING";
    public static final String XML_NOT_WELL_FORMED = "MODELING_XML_NOT_WELL_FORMED";
    public static final String XML_ID_MISMATCH = "MODELING_XML_ID_MISMATCH";
    /** Editor content with plan items but no XML: save/deploy reject it,
     *  so validate must report it as an error (validate ⇔ deployable). */
    public static final String XML_MISSING = "MODELING_XML_MISSING";

    public static final String DMN_HIT_POLICY_INVALID = "DMN_HIT_POLICY_INVALID";
    public static final String DMN_INPUTS_EMPTY = "DMN_INPUTS_EMPTY";
    public static final String DMN_OUTPUTS_EMPTY = "DMN_OUTPUTS_EMPTY";
    public static final String DMN_RULES_EMPTY = "DMN_RULES_EMPTY";
    public static final String DMN_INPUT_EXPRESSION_EMPTY = "DMN_INPUT_EXPRESSION_EMPTY";
    public static final String DMN_OUTPUT_NAME_INVALID = "DMN_OUTPUT_NAME_INVALID";
    public static final String DMN_RULE_INPUT_ENTRIES_MISMATCH = "DMN_RULE_INPUT_ENTRIES_MISMATCH";
    public static final String DMN_RULE_OUTPUT_ENTRIES_MISMATCH = "DMN_RULE_OUTPUT_ENTRIES_MISMATCH";
    /** Editor content and XML disagree: deploy runs the XML, so a rule
     *  only in the content silently never runs (and vice versa). */
    public static final String DMN_CONTENT_XML_MISMATCH =
            "DMN_CONTENT_XML_MISMATCH";
    public static final String DMN_DECISION_MISSING =
            "DMN_DECISION_MISSING";
    public static final String DMN_DECISION_TABLE_MISSING =
            "DMN_DECISION_TABLE_MISSING";
    public static final String DMN_ENTRY_INVALID = "DMN_ENTRY_INVALID";
    public static final String DMN_AGGREGATION_INVALID =
            "DMN_AGGREGATION_INVALID";
    public static final String DMN_TYPE_REF_INVALID =
            "DMN_TYPE_REF_INVALID";
    public static final String DMN_DUPLICATE_ID = "DMN_DUPLICATE_ID";
    public static final String DMN_OUTPUT_VALUES_MISSING =
            "DMN_OUTPUT_VALUES_MISSING";
    public static final String DMN_REFERENCE_UNKNOWN =
            "DMN_REFERENCE_UNKNOWN";

    public static final String BPMN_NODES_EMPTY = "BPMN_NODES_EMPTY";
    public static final String BPMN_NODE_ID_MISSING = "BPMN_NODE_ID_MISSING";
    public static final String BPMN_NODE_ID_DUPLICATE = "BPMN_NODE_ID_DUPLICATE";
    public static final String BPMN_START_MISSING = "BPMN_START_MISSING";
    public static final String BPMN_END_MISSING = "BPMN_END_MISSING";
    public static final String BPMN_EDGE_SOURCE_UNKNOWN = "BPMN_EDGE_SOURCE_UNKNOWN";
    public static final String BPMN_EDGE_TARGET_UNKNOWN = "BPMN_EDGE_TARGET_UNKNOWN";
    public static final String BPMN_BOUNDARY_ATTACHED_TO_MISSING = "BPMN_BOUNDARY_ATTACHED_TO_MISSING";
    public static final String BPMN_BOUNDARY_ATTACHED_TO_UNKNOWN = "BPMN_BOUNDARY_ATTACHED_TO_UNKNOWN";
    /** XML IDREF naming no element in the same document (lane
     *  flowNodeRef, message/signal event definition, data object
     *  reference, association): deploy fails on the dangling
     *  reference, so validate must reject it first (§7.1,
     *  GEN-W1B-1). The id ends in REFERENCE_NOT_FOUND so the editor
     *  renders the existing plain-language reference text. */
    public static final String BPMN_REFERENCE_NOT_FOUND =
            "BPMN_REFERENCE_NOT_FOUND";
    public static final String BPMN_PARENT_UNKNOWN = "BPMN_PARENT_UNKNOWN";
    public static final String BPMN_SUBPROCESS_START_MISSING = "BPMN_SUBPROCESS_START_MISSING";
    public static final String BPMN_SUBPROCESS_END_MISSING = "BPMN_SUBPROCESS_END_MISSING";
    public static final String BPMN_DMN_DECISION_MISSING = "BPMN_DMN_DECISION_MISSING";
    public static final String BPMN_AUDIT_TYPE_MISSING = "BPMN_AUDIT_TYPE_MISSING";
    public static final String BPMN_CALL_ELEMENT_MISSING = "BPMN_CALL_ELEMENT_MISSING";
    public static final String BPMN_SLA_REFERENCE_NOT_FOUND = "BPMN_SLA_REFERENCE_NOT_FOUND";
    /** Main process isExecutable=false: the engine registers no
     *  startable definition, so validate must reject it (§7.1). */
    public static final String BPMN_PROCESS_NOT_EXECUTABLE =
            "BPMN_PROCESS_NOT_EXECUTABLE";
    /** Editor graph and XML disagree on flow nodes / sequence flows:
     *  deploy runs the XML, so a node only in the graph silently never
     *  runs and a node only in the XML is invisible in the editor. */
    public static final String BPMN_CONTENT_XML_MISMATCH =
            "BPMN_CONTENT_XML_MISMATCH";
    /** decisionKey naming no DMN definition in the tenant: Enterprise
     *  validation requires referenced models to exist. */
    public static final String BPMN_DECISION_REFERENCE_NOT_FOUND =
            "BPMN_DECISION_REFERENCE_NOT_FOUND";
    /** decisionServiceKey naming no decision service in the tenant:
     *  same referenced-model rule as decisionKey, otherwise validate
     *  passes and deploy/runtime fails on a ghost service. */
    public static final String BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND =
            "BPMN_DECISION_SERVICE_REFERENCE_NOT_FOUND";
    /** calledElement naming no BPMN definition in the tenant. */
    public static final String BPMN_CALL_REFERENCE_NOT_FOUND =
            "BPMN_CALL_REFERENCE_NOT_FOUND";
    /** dueDate that is neither an ISO-8601 date/datetime/duration nor
     *  a valid expression. */
    public static final String BPMN_DUE_DATE_INVALID =
            "BPMN_DUE_DATE_INVALID";
    /** Sequence-flow / conditional-event condition that does not parse:
     *  the engine only parses it at runtime, so validate must reject it
     *  (validate \u21d4 deployable/startable). */
    public static final String BPMN_CONDITION_INVALID = "BPMN_CONDITION_INVALID";
    /** Service task with no implementation (class / delegateExpression /
     *  type / operation / expression / service reference): Enterprise
     *  validation and deploy both reject it, so validate does too. */
    public static final String BPMN_SERVICE_IMPLEMENTATION_MISSING =
            "BPMN_SERVICE_IMPLEMENTATION_MISSING";
    /** Lát B2 field-first: sr:recordAction field cấu hình sai
     *  (actionKey/biến/mẫu idempotency) hoặc tranh chấp
     *  implementation khác; deploy compiler chặn cùng lý do. */
    public static final String RECORD_ACTION_INVALID =
            "RECORD_ACTION_INVALID";
    /** Lát B2 field-first: DMN input sr:recordField binding
     *  thiếu/sai field; evaluate fail-closed cùng lý do. */
    public static final String DMN_RECORD_BINDING_INVALID =
            "DMN_RECORD_BINDING_INVALID";
    /** Expression field (assignee, delegate, due date, completion
     *  condition...) whose ${...} body does not parse. */
    public static final String BPMN_EXPRESSION_INVALID = "BPMN_EXPRESSION_INVALID";
    /** Timer duration/date/cycle that is neither ISO-8601 nor a valid
     *  expression: the engine rejects it when the timer is created. */
    public static final String BPMN_TIMER_INVALID = "BPMN_TIMER_INVALID";
    /** formKey naming no form definition in the tenant (warning, like
     *  the SLA reference: the form may be created before runtime). */
    public static final String BPMN_FORM_REFERENCE_NOT_FOUND =
            "BPMN_FORM_REFERENCE_NOT_FOUND";
    /** serviceKey naming no service definition in the tenant (warning). */
    public static final String BPMN_SERVICE_REFERENCE_NOT_FOUND =
            "BPMN_SERVICE_REFERENCE_NOT_FOUND";
    /** Editor node type outside the known BPMN palette/type set. */
    public static final String BPMN_NODE_TYPE_UNKNOWN = "BPMN_NODE_TYPE_UNKNOWN";
    /** Flow node no sequence flow can reach from a start event. */
    public static final String BPMN_NODE_UNREACHABLE = "BPMN_NODE_UNREACHABLE";
    /** Two edges share one id: XML ids must be unique at deploy. */
    public static final String BPMN_EDGE_ID_DUPLICATE = "BPMN_EDGE_ID_DUPLICATE";
    public static final String BPMN_SCRIPT_EMPTY = "BPMN_SCRIPT_EMPTY";
    public static final String BPMN_SCRIPT_UNSAFE = "BPMN_SCRIPT_UNSAFE";
    public static final String BPMN_MESSAGE_NAME_MISSING = "BPMN_MESSAGE_NAME_MISSING";
    public static final String BPMN_MESSAGE_FLOW_SAME_POOL = "BPMN_MESSAGE_FLOW_SAME_POOL";
    public static final String BPMN_PRIORITY_INVALID = "BPMN_PRIORITY_INVALID";
    public static final String BPMN_MULTI_INSTANCE_COLLECTION_MISSING = "BPMN_MULTI_INSTANCE_COLLECTION_MISSING";
    public static final String BPMN_DATA_OBJECT_NAME_MISSING = "BPMN_DATA_OBJECT_NAME_MISSING";
    /** XML structure the engine XSD rejects at deploy: a sequence
     *  flow or association declared outside a flow-elements
     *  container, container children out of content-model order
     *  (artifact before flow element, laneSet/extensionElements
     *  after flow elements), or an isForCompensation attribute on
     *  a non-activity / with a non-boolean value (§7.1,
     *  W2-BPMN-REV-IDREF6). */
    public static final String BPMN_XML_STRUCTURE_INVALID =
            "BPMN_XML_STRUCTURE_INVALID";
    /** Modeling-only element (multiple event, choreography, conversation):
     *  vẽ/import/export được nhưng engine không execute, deploy bị chặn. */
    public static final String BPMN_MODELING_ONLY_NOT_DEPLOYABLE =
            "BPMN_MODELING_ONLY_NOT_DEPLOYABLE";
    /** Complex gateway / business rule task: engine không execute. */
    public static final String BPMN_ENGINE_NOT_SUPPORTED =
            "BPMN_ENGINE_NOT_SUPPORTED";
    public static final String BPMN_MULTIPLE_EVENT_DEFINITIONS_MISSING =
            "BPMN_MULTIPLE_EVENT_DEFINITIONS_MISSING";
    public static final String BPMN_CANCEL_NOT_IN_TRANSACTION =
            "BPMN_CANCEL_NOT_IN_TRANSACTION";
    public static final String BPMN_DATA_NAME_MISSING = "BPMN_DATA_NAME_MISSING";
    public static final String BPMN_ADHOC_NOT_SUBPROCESS = "BPMN_ADHOC_NOT_SUBPROCESS";
    public static final String BPMN_ADHOC_ORDERING_INVALID = "BPMN_ADHOC_ORDERING_INVALID";
    public static final String BPMN_ADHOC_COMPLETION_CONDITION_INVALID =
            "BPMN_ADHOC_COMPLETION_CONDITION_INVALID";
    public static final String BPMN_ADHOC_CANCEL_REMAINING_INVALID =
            "BPMN_ADHOC_CANCEL_REMAINING_INVALID";
    public static final String BPMN_ADHOC_EMPTY = "BPMN_ADHOC_EMPTY";
    public static final String BPMN_LOOP_TYPE_INVALID = "BPMN_LOOP_TYPE_INVALID";
    public static final String BPMN_LOOP_NOT_ACTIVITY = "BPMN_LOOP_NOT_ACTIVITY";
    public static final String BPMN_LOOP_CONFLICTS_MULTI_INSTANCE =
            "BPMN_LOOP_CONFLICTS_MULTI_INSTANCE";
    public static final String BPMN_LOOP_CONDITION_MISSING = "BPMN_LOOP_CONDITION_MISSING";
    public static final String BPMN_LOOP_CONDITION_INVALID = "BPMN_LOOP_CONDITION_INVALID";
    public static final String BPMN_LOOP_MAXIMUM_INVALID = "BPMN_LOOP_MAXIMUM_INVALID";
    public static final String BPMN_LOOP_TEST_BEFORE_INVALID = "BPMN_LOOP_TEST_BEFORE_INVALID";
    public static final String BPMN_LOOP_PROPS_INERT = "BPMN_LOOP_PROPS_INERT";
    /** Standard loop is compiled to a gateway loop-back on deploy (the OSS
     *  converter ignores standardLoopCharacteristics); shapes the compiler
     *  cannot rewrite block deploy instead of running once silently. */
    public static final String BPMN_LOOP_NOT_COMPILABLE = "BPMN_LOOP_NOT_COMPILABLE";
    /** Multiple event shape the deploy compiler cannot rewrite safely
     *  (see MultipleEventCompiler); deploy blocks instead of dropping
     *  triggers. */
    public static final String BPMN_MULTIPLE_EVENT_NOT_COMPILABLE =
            "BPMN_MULTIPLE_EVENT_NOT_COMPILABLE";
    /** Complex gateway activation condition outside the simple
     *  token-count / gateway-condition grammar the compiler supports. */
    public static final String BPMN_COMPLEX_GATEWAY_NOT_COMPILABLE =
            "BPMN_COMPLEX_GATEWAY_NOT_COMPILABLE";
    /** Choreography element without the participant/message (or with an
     *  empty called choreography) needed to compile it to a
     *  send/receive pair in an executable process. */
    public static final String BPMN_CHOREOGRAPHY_NOT_COMPILABLE =
            "BPMN_CHOREOGRAPHY_NOT_COMPILABLE";
    public static final String BPMN_CHOREOGRAPHY_PARTICIPANT_MISSING =
            "BPMN_CHOREOGRAPHY_PARTICIPANT_MISSING";
    public static final String BPMN_CHOREOGRAPHY_MESSAGE_MISSING =
            "BPMN_CHOREOGRAPHY_MESSAGE_MISSING";
    /** Send task the engine cannot execute: no implementation, an
     *  implementation/type the send-task behavior rejects, or a
     *  mail send task without a recipient/content field
     *  (W2-BPMN-REV-IDREF9, probe 2026-12-22). */
    public static final String BPMN_SEND_TASK_IMPLEMENTATION_INVALID =
            "BPMN_SEND_TASK_IMPLEMENTATION_INVALID";
    /** sr:reference naming two task kinds at once (audit +
     *  notification/decision, notification + decision, decision
     *  service + decision table) or a blank notification/decision
     *  key: the deploy compiler rejects the audit/decision-table
     *  conflicts with 422 and silently picks one kind for the
     *  rest, so validate names the conflict first
     *  (W2-BPMN-REV-IDREF10, probe 2026-12-22). */
    public static final String BPMN_TASK_REFERENCE_CONFLICT =
            "BPMN_TASK_REFERENCE_CONFLICT";
    /** notificationKey naming no notification model in the tenant:
     *  same referenced-model rule as the decision service,
     *  otherwise validate passes and process start fails on a
     *  ghost notification (W2-BPMN-REV-IDREF10). The id ends in
     *  REFERENCE_NOT_FOUND so the editor renders the existing
     *  plain-language reference text. */
    public static final String BPMN_NOTIFICATION_REFERENCE_NOT_FOUND =
            "BPMN_NOTIFICATION_REFERENCE_NOT_FOUND";
    /** sr:reference with a blank notification/decision key: the
     *  fix is to set the key or remove the reference, not to drop
     *  a second task kind, so it carries its own id instead of
     *  the conflict text (W2-BPMN-REV-IDREF17). */
    public static final String BPMN_TASK_REFERENCE_KEY_BLANK =
            "BPMN_TASK_REFERENCE_KEY_BLANK";
    /** sr:reference notification/decision key carrying a malformed
     *  ${...}/#{...} expression: validate exempted expression keys
     *  from existence checks without parsing them, so an unclosed
     *  or empty expression deployed and only failed at start with
     *  a generic message (W2-BPMN-REV-IDREF18). */
    public static final String BPMN_TASK_REFERENCE_EXPRESSION_INVALID =
            "BPMN_TASK_REFERENCE_EXPRESSION_INVALID";
    /** sr:reference notification/decision/audit on an element the
     *  deploy compiler does not rewrite (userTask, scriptTask,
     *  callActivity, ...): deploy succeeded and the reference
     *  silently never ran (W2-BPMN-REV-IDREF22). The editor only
     *  attaches these kinds to service/send/decision/audit tasks. */
    public static final String BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT =
            "BPMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT";
    /** decisionKey (table) + decisionServiceKey (service) on one
     *  task: both are decisions, so the fix is choosing table or
     *  service — not the two-kinds audit/notification/decision
     *  conflict text (W2-BPMN-REV-IDREF23). */
    public static final String BPMN_DECISION_REFERENCE_CONFLICT =
            "BPMN_DECISION_REFERENCE_CONFLICT";
    /** Interface without an operation, or an operation without an
     *  inMessageRef: the engine XSD rejects it at deploy even
     *  when nothing references the interface, so validate names
     *  the missing piece first. A dangling inMessageRef /
     *  supports target deploys and stays unblocked
     *  (W2-BPMN-REV-IDREF13, probe 2026-12-22). */
    public static final String BPMN_INTERFACE_INCOMPLETE =
            "BPMN_INTERFACE_INCOMPLETE";
    /** Conversation shape outside the compilable overlay subset (pure
     *  conversation diagram, dangling messageFlowRef/participantRef/
     *  link, called collaboration missing); see ConversationCompiler. */
    public static final String BPMN_CONVERSATION_NOT_COMPILABLE =
            "BPMN_CONVERSATION_NOT_COMPILABLE";

    public static final String CMMN_XML_SCHEMA_INVALID =
            "CMMN_XML_SCHEMA_INVALID";
    public static final String CMMN_NODES_EMPTY = "CMMN_NODES_EMPTY";
    public static final String CMMN_NODE_ID_MISSING = "CMMN_NODE_ID_MISSING";
    public static final String CMMN_NODE_ID_DUPLICATE = "CMMN_NODE_ID_DUPLICATE";
    public static final String CMMN_NODE_TYPE_UNKNOWN = "CMMN_NODE_TYPE_UNKNOWN";
    public static final String CMMN_PARENT_UNKNOWN = "CMMN_PARENT_UNKNOWN";
    public static final String CMMN_PARENT_NOT_STAGE = "CMMN_PARENT_NOT_STAGE";
    public static final String CMMN_PARENT_CYCLE = "CMMN_PARENT_CYCLE";
    public static final String CMMN_STAGE_EMPTY = "CMMN_STAGE_EMPTY";
    public static final String CMMN_PLAN_FRAGMENT_EMPTY = "CMMN_PLAN_FRAGMENT_EMPTY";
    public static final String CMMN_EDGE_SOURCE_UNKNOWN = "CMMN_EDGE_SOURCE_UNKNOWN";
    public static final String CMMN_EDGE_TARGET_UNKNOWN = "CMMN_EDGE_TARGET_UNKNOWN";
    public static final String CMMN_SENTRY_ID_MISSING = "CMMN_SENTRY_ID_MISSING";
    public static final String CMMN_SENTRY_ID_DUPLICATE = "CMMN_SENTRY_ID_DUPLICATE";
    public static final String CMMN_SENTRY_KIND_INVALID = "CMMN_SENTRY_KIND_INVALID";
    public static final String CMMN_SENTRY_TARGET_MISSING = "CMMN_SENTRY_TARGET_MISSING";
    public static final String CMMN_SENTRY_TARGET_UNKNOWN = "CMMN_SENTRY_TARGET_UNKNOWN";
    public static final String CMMN_SENTRY_SOURCE_MISSING = "CMMN_SENTRY_SOURCE_MISSING";
    public static final String CMMN_SENTRY_SOURCE_UNKNOWN = "CMMN_SENTRY_SOURCE_UNKNOWN";
    public static final String CMMN_SENTRY_SOURCE_EQUALS_TARGET = "CMMN_SENTRY_SOURCE_EQUALS_TARGET";
    public static final String CMMN_SENTRY_CONDITION_INVALID = "CMMN_SENTRY_CONDITION_INVALID";
    public static final String CMMN_SENTRY_VARIABLE_UNDECLARED =
            "CMMN_SENTRY_VARIABLE_UNDECLARED";
    public static final String CMMN_SENTRY_BEAN_UNKNOWN =
            "CMMN_SENTRY_BEAN_UNKNOWN";
    public static final String CMMN_SENTRY_EVENT_INVALID = "CMMN_SENTRY_EVENT_INVALID";
    public static final String CMMN_SENTRY_EXIT_TARGET_NOT_STAGE = "CMMN_SENTRY_EXIT_TARGET_NOT_STAGE";
    public static final String CMMN_PROCESS_REFERENCE_MISSING = "CMMN_PROCESS_REFERENCE_MISSING";
    public static final String CMMN_CASE_REFERENCE_MISSING = "CMMN_CASE_REFERENCE_MISSING";
    public static final String CMMN_DECISION_REFERENCE_MISSING = "CMMN_DECISION_REFERENCE_MISSING";
    public static final String CMMN_TIMER_EXPRESSION_MISSING = "CMMN_TIMER_EXPRESSION_MISSING";
    public static final String CMMN_HUMAN_TASK_ASSIGNEE_MISSING = "CMMN_HUMAN_TASK_ASSIGNEE_MISSING";
    public static final String CMMN_PROCESS_REFERENCE_NOT_FOUND = "CMMN_PROCESS_REFERENCE_NOT_FOUND";
    public static final String CMMN_CASE_REFERENCE_NOT_FOUND = "CMMN_CASE_REFERENCE_NOT_FOUND";
    public static final String CMMN_DECISION_REFERENCE_NOT_FOUND = "CMMN_DECISION_REFERENCE_NOT_FOUND";
    public static final String CMMN_PROCESS_REFERENCE_NOT_DEPLOYED =
            "CMMN_PROCESS_REFERENCE_NOT_DEPLOYED";
    public static final String CMMN_CASE_REFERENCE_NOT_DEPLOYED =
            "CMMN_CASE_REFERENCE_NOT_DEPLOYED";
    public static final String CMMN_DECISION_REFERENCE_NOT_DEPLOYED =
            "CMMN_DECISION_REFERENCE_NOT_DEPLOYED";
    public static final String CMMN_DECISION_SERVICE_NOT_FOUND =
            "CMMN_DECISION_SERVICE_NOT_FOUND";
    public static final String CMMN_DECISION_SERVICE_DECISION_NOT_FOUND =
            "CMMN_DECISION_SERVICE_DECISION_NOT_FOUND";
    public static final String CMMN_DECISION_SERVICE_EMPTY =
            "CMMN_DECISION_SERVICE_EMPTY";
    public static final String CMMN_CASE_SELF_REFERENCE =
            "CMMN_CASE_SELF_REFERENCE";
    public static final String CMMN_FORM_REFERENCE_NOT_FOUND = "CMMN_FORM_REFERENCE_NOT_FOUND";
    public static final String CMMN_SLA_REFERENCE_NOT_FOUND = "CMMN_SLA_REFERENCE_NOT_FOUND";
    public static final String CMMN_CASE_VIEW_PAGE_NOT_FOUND = "CMMN_CASE_VIEW_PAGE_NOT_FOUND";
    public static final String CMMN_REFERENCE_KEY_INVALID = "CMMN_REFERENCE_KEY_INVALID";
    public static final String CMMN_BUSINESS_STATUS_INVALID = "CMMN_BUSINESS_STATUS_INVALID";
    public static final String CMMN_DATA_CONTRACT_NAME_INVALID = "CMMN_DATA_CONTRACT_NAME_INVALID";
    public static final String CMMN_DATA_CONTRACT_TYPE_INVALID = "CMMN_DATA_CONTRACT_TYPE_INVALID";
    public static final String CMMN_DATA_CONTRACT_DUPLICATE = "CMMN_DATA_CONTRACT_DUPLICATE";
    public static final String CMMN_COMPLETION_CONDITION_INVALID = "CMMN_COMPLETION_CONDITION_INVALID";
    public static final String CMMN_COMPLETION_CONDITION_NOT_CONTAINER =
            "CMMN_COMPLETION_CONDITION_NOT_CONTAINER";
    public static final String CMMN_COMPLETION_SENTRY_MISSING = "CMMN_COMPLETION_SENTRY_MISSING";
    public static final String CMMN_DISCRETIONARY_PARENT_UNKNOWN = "CMMN_DISCRETIONARY_PARENT_UNKNOWN";
    public static final String CMMN_DISCRETIONARY_PARENT_INVALID = "CMMN_DISCRETIONARY_PARENT_INVALID";
    public static final String CMMN_SERVICE_TASK_CONFIG_MISSING =
            "CMMN_SERVICE_TASK_CONFIG_MISSING";
    public static final String CMMN_AUDIT_TYPE_MISSING =
            "CMMN_AUDIT_TYPE_MISSING";
    /** CMMN sr:reference naming two task kinds at once: the
     *  shared deploy compiler rejects it with 422, so validate
     *  names the conflict first (W2-BPMN-REV-IDREF15). */
    public static final String CMMN_TASK_REFERENCE_CONFLICT =
            "CMMN_TASK_REFERENCE_CONFLICT";
    /** CMMN sr:reference with a blank notification/decision key
     *  (W2-BPMN-REV-IDREF15/17, same fix direction as BPMN). */
    public static final String CMMN_TASK_REFERENCE_KEY_BLANK =
            "CMMN_TASK_REFERENCE_KEY_BLANK";
    /** CMMN sr:reference key with a malformed ${...}/#{...}
     *  expression (W2-BPMN-REV-IDREF18, same fix as BPMN). */
    public static final String CMMN_TASK_REFERENCE_EXPRESSION_INVALID =
            "CMMN_TASK_REFERENCE_EXPRESSION_INVALID";
    /** CMMN sr:reference notification/decision/audit on an element
     *  the deploy compiler does not rewrite (humanTask,
     *  processTask, caseTask, ...): silent no-op at runtime
     *  (W2-BPMN-REV-IDREF22). */
    public static final String CMMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT =
            "CMMN_TASK_REFERENCE_UNSUPPORTED_ELEMENT";
    /** CMMN decisionKey + decisionServiceKey on one task: choose
     *  table or service (W2-BPMN-REV-IDREF23). */
    public static final String CMMN_DECISION_REFERENCE_CONFLICT =
            "CMMN_DECISION_REFERENCE_CONFLICT";
    /** CMMN notificationKey naming no live notification model in
     *  the tenant (W2-BPMN-REV-IDREF15). */
    public static final String CMMN_NOTIFICATION_REFERENCE_NOT_FOUND =
            "CMMN_NOTIFICATION_REFERENCE_NOT_FOUND";
    /** CMMN decisionServiceKey naming no live decision service in
     *  the tenant (W2-BPMN-REV-IDREF15). */
    public static final String CMMN_DECISION_SERVICE_REFERENCE_NOT_FOUND =
            "CMMN_DECISION_SERVICE_REFERENCE_NOT_FOUND";
    public static final String CMMN_SCRIPT_TASK_SCRIPT_MISSING =
            "CMMN_SCRIPT_TASK_SCRIPT_MISSING";
    public static final String CMMN_HTTP_TASK_URL_MISSING = "CMMN_HTTP_TASK_URL_MISSING";
    public static final String CMMN_SIGNAL_REFERENCE_MISSING =
            "CMMN_SIGNAL_REFERENCE_MISSING";
    public static final String CMMN_VARIABLE_LISTENER_NAME_MISSING =
            "CMMN_VARIABLE_LISTENER_NAME_MISSING";
    public static final String CMMN_EVENT_LISTENER_EVENT_MISSING =
            "CMMN_EVENT_LISTENER_EVENT_MISSING";
    public static final String CMMN_CASE_FILE_ITEM_NOT_SUPPORTED =
            "CMMN_CASE_FILE_ITEM_NOT_SUPPORTED";
    public static final String CMMN_APPLICABILITY_RULE_INVALID =
            "CMMN_APPLICABILITY_RULE_INVALID";
    public static final String CMMN_APPLICABILITY_NOT_DISCRETIONARY =
            "CMMN_APPLICABILITY_NOT_DISCRETIONARY";
    /** Engine ignores applicability rules; the modeling runtime enforces
     *  them when listing/planning discretionary items (partial). */
    public static final String CMMN_APPLICABILITY_ENGINE_IGNORED =
            "CMMN_APPLICABILITY_ENGINE_IGNORED";
    /** applicabilityRule element outside planningTable: the CMMN XSD
     *  rejects it at deploy, so validate must reject it first. */
    public static final String CMMN_APPLICABILITY_RULE_MISPLACED =
            "CMMN_APPLICABILITY_RULE_MISPLACED";
    /** Applicability rule outside the runtime condition grammar: it
     *  would never be enforced, so validate blocks it (fail-closed)
     *  instead of planning the item unconditionally. */
    public static final String CMMN_APPLICABILITY_RULE_UNSUPPORTED =
            "CMMN_APPLICABILITY_RULE_UNSUPPORTED";
    /** securityPolicyKey points at no policy in the tenant: start
     *  would fail, so validate/deploy warn up front. */
    public static final String CMMN_SECURITY_POLICY_NOT_FOUND =
            "CMMN_SECURITY_POLICY_NOT_FOUND";
    public static final String CMMN_COMPLETION_NEUTRAL_RULE_INVALID =
            "CMMN_COMPLETION_NEUTRAL_RULE_INVALID";
    /** The OSS converter XSD rejects completionNeutralRule in itemControl,
     *  so deploy strips it: stored/modeling only, stage completion is not
     *  neutral at runtime (partial, never faked). */
    public static final String CMMN_COMPLETION_NEUTRAL_NOT_RUNTIME =
            "CMMN_COMPLETION_NEUTRAL_NOT_RUNTIME";
    public static final String CMMN_CASE_ROLES_INVALID = "CMMN_CASE_ROLES_INVALID";
    public static final String CMMN_CASE_ROLE_DUPLICATE = "CMMN_CASE_ROLE_DUPLICATE";
    /** Case roles deploy (reordered for the converter XSD) but the OSS
     *  engine has no case-role model; group mapping is modeling only. */
    public static final String CMMN_CASE_ROLES_NOT_RUNTIME =
            "CMMN_CASE_ROLES_NOT_RUNTIME";
    /** Case file item multiplicity outside
     *  ExactlyOne/ZeroOrOne/ZeroOrMore/OneOrMore/Unspecified. */
    public static final String CMMN_CASE_FILE_MULTIPLICITY_INVALID =
            "CMMN_CASE_FILE_MULTIPLICITY_INVALID";
    /** Case file transition with no variable-listener equivalent
     *  (delete); deploy blocks instead of faking the sentry. */
    public static final String CMMN_CASE_FILE_TRANSITION_NOT_SUPPORTED =
            "CMMN_CASE_FILE_TRANSITION_NOT_SUPPORTED";
    /** Case file shape the deploy compiler cannot rewrite safely
     *  (unknown sentry source, variable name collision, ...). */
    public static final String CMMN_CASE_FILE_NOT_COMPILABLE =
            "CMMN_CASE_FILE_NOT_COMPILABLE";
    /** Editor content and CMMN XML disagree on a plan item id or name:
     *  deploy would silently drop/rename the step at runtime. */
    public static final String CMMN_CONTENT_XML_MISMATCH =
            "CMMN_CONTENT_XML_MISMATCH";
    /** XML element id used twice: the converter XSD rejects the model
     *  at deploy, so validate must reject it first. */
    public static final String CMMN_XML_ID_DUPLICATE =
            "CMMN_XML_ID_DUPLICATE";
    /** planItem/discretionaryItem definitionRef points at no element. */
    public static final String CMMN_DEFINITION_REF_UNKNOWN =
            "CMMN_DEFINITION_REF_UNKNOWN";
    /** entry/exit criterion sentryRef points at no sentry element. */
    public static final String CMMN_SENTRY_REF_UNKNOWN =
            "CMMN_SENTRY_REF_UNKNOWN";

    /** AssignmentTarget in node props / sr:reference names an unknown key
     *  or is malformed; deploy blocks. A known-but-empty queue is the
     *  warning variant (members may arrive before runtime). */
    public static final String ASSIGNMENT_TARGET_INVALID =
            "ASSIGNMENT_TARGET_INVALID";
    public static final String ASSIGNMENT_TARGET_EMPTY =
            "ASSIGNMENT_TARGET_EMPTY";
    /** authorityEnforce without authorityAmountVariable (defaults apply). */
    public static final String AUTHORITY_CONFIG_INCOMPLETE =
            "AUTHORITY_CONFIG_INCOMPLETE";

    private ProblemIds() {
    }
}
