package com.example.spike.sla.domain;

import java.util.Set;

/** Step action types and their actionConfig payload keys. */
public final class ActionTypes {
    public static final String PRIORITY = "priority";
    public static final String ASSIGNMENT = "assignment";
    public static final String START_PROCESS = "startProcess";
    public static final String START_CASE = "startCase";
    public static final String EXPRESSION = "expression";
    public static final String VARIABLE = "variable";
    public static final String EMAIL = "email";
    public static final String SEND_CONVERSATION_MESSAGE = "sendconversationmessage";
    public static final Set<String> VALUES = Set.of(PRIORITY, ASSIGNMENT, START_PROCESS, START_CASE,
            EXPRESSION, VARIABLE, EMAIL, SEND_CONVERSATION_MESSAGE);

    public static final String PAYLOAD_PRIORITY = "priorityPayload";
    public static final String PAYLOAD_ASSIGNMENT = "assignmentPayload";
    public static final String PAYLOAD_START_PROCESS = "startProcessPayload";
    public static final String PAYLOAD_START_CASE = "startCasePayload";
    public static final String PAYLOAD_EXPRESSION = "expressionPayload";
    public static final String PAYLOAD_VARIABLE = "variablePayload";
    public static final String PAYLOAD_EMAIL = "emailPayload";
    public static final String PAYLOAD_CONVERSATION = "sendconversationmessage";

    public static final Set<String> ASSIGNMENT_TYPES = Set.of("assignee", "owner", "candidateGroups",
            "candidateUsers", "participantGroups", "participantUsers", "watcherGroups", "watcherUsers");
    /**
     * Assignment entry selection: static value, expression, or orgRule —
     * resolve the target user from the org directory (entry fields rule,
     * userId, positionCode, amount, fallbackValue; targetType "org" is an
     * accepted alias for selection orgRule).
     */
    public static final String SELECTION_STATIC = "static";
    public static final String SELECTION_EXPRESSION = "expression";
    public static final String SELECTION_ORG_RULE = "orgRule";
    public static final String TARGET_TYPE_ORG = "org";
    /**
     * Unified AssignmentTarget selection: entry carries an
     * {@code assignmentTarget} object (or a {@code target} object) resolved
     * by the assignment module; entry {@code type} may be omitted, then
     * assignee/candidateUsers/candidateGroups all apply.
     */
    public static final String SELECTION_ASSIGNMENT_TARGET = "assignmentTarget";
    public static final Set<String> SELECTION_TYPES = Set.of(SELECTION_STATIC,
            SELECTION_EXPRESSION, SELECTION_ORG_RULE, SELECTION_ASSIGNMENT_TARGET);
    /** Email recipient prefix resolving through the org directory: org:&lt;rule&gt;[:arg]. */
    public static final String EMAIL_ORG_PREFIX = "org:";
    public static final Set<String> EMAIL_ROLES = Set.of("starter", "owner", "assignee", "candidates",
            "participants", "watchers");
    public static final Set<String> EMAIL_BODY_TYPES = Set.of("text", "html", "template");

    private ActionTypes() {
    }
}
