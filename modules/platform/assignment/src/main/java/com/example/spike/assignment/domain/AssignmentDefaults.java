package com.example.spike.assignment.domain;

import java.util.Set;

/**
 * AssignmentTarget wire contract shared with the editor, SLA action config
 * and security policies. Queue targets resolve to dynamic candidate groups
 * (virtual group keys below); personal targets snapshot one assignee with
 * delegation applied. See docs/archive/assignment-authority-status.md.
 */
public final class AssignmentDefaults {
    public static final String DEFAULT_TENANT = "default";

    // Target types.
    public static final String TYPE_USER = "user";
    public static final String TYPE_GROUP = "group";
    public static final String TYPE_ROLE = "role";
    public static final String TYPE_ORG_UNIT = "orgUnit";
    public static final String TYPE_POSITION = "position";
    public static final String TYPE_MANAGER_OF = "managerOf";
    public static final String TYPE_ORG_UNIT_MANAGER = "orgUnitManager";
    public static final String TYPE_AUTHORITY = "authority";
    public static final String TYPE_CASE_ROLE = "caseRole";
    public static final String TYPE_EXPRESSION = "expression";
    public static final Set<String> TYPES = Set.of(TYPE_USER, TYPE_GROUP, TYPE_ROLE,
            TYPE_ORG_UNIT, TYPE_POSITION, TYPE_MANAGER_OF, TYPE_ORG_UNIT_MANAGER,
            TYPE_AUTHORITY, TYPE_CASE_ROLE, TYPE_EXPRESSION);
    /** Types whose key names a directory entry (options picker / validate). */
    public static final Set<String> KEYED_TYPES = Set.of(TYPE_USER, TYPE_GROUP, TYPE_ROLE,
            TYPE_ORG_UNIT, TYPE_POSITION);

    // Virtual candidate-group keys for dynamic queues. Work inbox/claim
    // expands the same keys for the caller, so membership changes apply
    // without touching running tasks.
    public static final String GROUP_PREFIX_ROLE = "role:";
    public static final String GROUP_PREFIX_ORG_UNIT = "org:unit:";
    public static final String GROUP_PREFIX_ORG_POSITION = "org:position:";

    /** Max fallback nesting followed during one resolution. */
    public static final int MAX_FALLBACK_DEPTH = 5;

    // Authority enforcement variables (set by the editor compile step or
    // start variables; sr:reference attributes of the same meaning are
    // authorityEnforce / authorityAmountVariable / segregationOfDuties).
    public static final String VAR_AUTHORITY_ENFORCE = "srAuthorityEnforce";
    public static final String VAR_AUTHORITY_AMOUNT_VARIABLE = "srAuthorityAmountVariable";
    public static final String VAR_SEGREGATION_OF_DUTIES = "srSegregationOfDuties";
    /** Amount variables tried when no amount variable is configured. */
    public static final String[] DEFAULT_AMOUNT_VARIABLES = {"amount", "loanAmount"};
    /** Initiator variables tried before the instance start user. */
    public static final String[] INITIATOR_VARIABLES = {"initiator", "srInitiator"};

    // sr:reference attribute names (editor writes these on the task node).
    public static final String ATTR_ASSIGNMENT_TARGET = "assignmentTarget";
    public static final String ATTR_AUTHORITY_ENFORCE = "authorityEnforce";
    public static final String ATTR_AUTHORITY_AMOUNT_VARIABLE = "authorityAmountVariable";
    public static final String ATTR_SEGREGATION_OF_DUTIES = "segregationOfDuties";

    /** Permissions that may use the assignment API (system bypasses). */
    public static final Set<String> PERMISSIONS = Set.of("admin", "access-forms",
            "access-design", "access-modeling", "access-modeling-write");

    // Audit kinds.
    public static final String AUDIT_RESOLVE = "RESOLVE";
    public static final String AUDIT_AUTHORITY_CHECK = "AUTHORITY_CHECK";

    private AssignmentDefaults() {
    }

    public static String normalizeTenant(String tenant) {
        return tenant == null || tenant.isBlank() ? DEFAULT_TENANT : tenant.trim();
    }
}
