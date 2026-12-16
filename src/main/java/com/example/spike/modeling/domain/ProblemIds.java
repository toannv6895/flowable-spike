package com.example.spike.modeling.domain;

/** Stable validation problem ids returned by the validate endpoint. */
public final class ProblemIds {
    public static final String CONTENT_MISSING = "MODELING_CONTENT_MISSING";
    public static final String XML_NOT_WELL_FORMED = "MODELING_XML_NOT_WELL_FORMED";
    public static final String XML_ID_MISMATCH = "MODELING_XML_ID_MISMATCH";

    public static final String DMN_HIT_POLICY_INVALID = "DMN_HIT_POLICY_INVALID";
    public static final String DMN_INPUTS_EMPTY = "DMN_INPUTS_EMPTY";
    public static final String DMN_OUTPUTS_EMPTY = "DMN_OUTPUTS_EMPTY";
    public static final String DMN_RULES_EMPTY = "DMN_RULES_EMPTY";
    public static final String DMN_INPUT_EXPRESSION_EMPTY = "DMN_INPUT_EXPRESSION_EMPTY";
    public static final String DMN_OUTPUT_NAME_INVALID = "DMN_OUTPUT_NAME_INVALID";
    public static final String DMN_RULE_INPUT_ENTRIES_MISMATCH = "DMN_RULE_INPUT_ENTRIES_MISMATCH";
    public static final String DMN_RULE_OUTPUT_ENTRIES_MISMATCH = "DMN_RULE_OUTPUT_ENTRIES_MISMATCH";

    public static final String BPMN_NODES_EMPTY = "BPMN_NODES_EMPTY";
    public static final String BPMN_NODE_ID_MISSING = "BPMN_NODE_ID_MISSING";
    public static final String BPMN_NODE_ID_DUPLICATE = "BPMN_NODE_ID_DUPLICATE";
    public static final String BPMN_START_MISSING = "BPMN_START_MISSING";
    public static final String BPMN_END_MISSING = "BPMN_END_MISSING";
    public static final String BPMN_EDGE_SOURCE_UNKNOWN = "BPMN_EDGE_SOURCE_UNKNOWN";
    public static final String BPMN_EDGE_TARGET_UNKNOWN = "BPMN_EDGE_TARGET_UNKNOWN";
    public static final String BPMN_BOUNDARY_ATTACHED_TO_MISSING = "BPMN_BOUNDARY_ATTACHED_TO_MISSING";
    public static final String BPMN_BOUNDARY_ATTACHED_TO_UNKNOWN = "BPMN_BOUNDARY_ATTACHED_TO_UNKNOWN";
    public static final String BPMN_PARENT_UNKNOWN = "BPMN_PARENT_UNKNOWN";
    public static final String BPMN_SUBPROCESS_START_MISSING = "BPMN_SUBPROCESS_START_MISSING";
    public static final String BPMN_SUBPROCESS_END_MISSING = "BPMN_SUBPROCESS_END_MISSING";
    public static final String BPMN_DMN_DECISION_MISSING = "BPMN_DMN_DECISION_MISSING";
    public static final String BPMN_CALL_ELEMENT_MISSING = "BPMN_CALL_ELEMENT_MISSING";
    public static final String BPMN_SCRIPT_EMPTY = "BPMN_SCRIPT_EMPTY";
    public static final String BPMN_MESSAGE_NAME_MISSING = "BPMN_MESSAGE_NAME_MISSING";
    public static final String BPMN_MESSAGE_FLOW_SAME_POOL = "BPMN_MESSAGE_FLOW_SAME_POOL";
    public static final String BPMN_PRIORITY_INVALID = "BPMN_PRIORITY_INVALID";
    public static final String BPMN_MULTI_INSTANCE_COLLECTION_MISSING = "BPMN_MULTI_INSTANCE_COLLECTION_MISSING";
    public static final String BPMN_DATA_OBJECT_NAME_MISSING = "BPMN_DATA_OBJECT_NAME_MISSING";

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
    public static final String CMMN_SENTRY_EVENT_INVALID = "CMMN_SENTRY_EVENT_INVALID";
    public static final String CMMN_SENTRY_EXIT_TARGET_NOT_STAGE = "CMMN_SENTRY_EXIT_TARGET_NOT_STAGE";
    public static final String CMMN_PROCESS_REFERENCE_MISSING = "CMMN_PROCESS_REFERENCE_MISSING";
    public static final String CMMN_CASE_REFERENCE_MISSING = "CMMN_CASE_REFERENCE_MISSING";
    public static final String CMMN_DECISION_REFERENCE_MISSING = "CMMN_DECISION_REFERENCE_MISSING";
    public static final String CMMN_TIMER_EXPRESSION_MISSING = "CMMN_TIMER_EXPRESSION_MISSING";
    public static final String CMMN_HUMAN_TASK_ASSIGNEE_MISSING = "CMMN_HUMAN_TASK_ASSIGNEE_MISSING";

    private ProblemIds() {
    }
}
