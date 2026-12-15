package com.example.spike.sla.domain;

import java.util.Set;

/** Suspend time-limit types and roles, matching the Enterprise editor options. */
public final class SuspendLimitTypes {
    public static final String UNLIMITED = "unlimited";
    public static final String COMPLETION = "completion";
    public static final String IN_PROGRESS_START = "inProgressStart";
    public static final String RELATED_TO_COMPLETION = "relatedToCompletion";
    public static final String RELATED_TO_IN_PROGRESS_START = "relatedToInProgressStart";
    public static final Set<String> VALUES = Set.of(UNLIMITED, COMPLETION, IN_PROGRESS_START,
            RELATED_TO_COMPLETION, RELATED_TO_IN_PROGRESS_START);

    public static final String ROLE_OWNER = "owner";
    public static final String ROLE_ASSIGNEE = "assignee";
    public static final String ROLE_CANDIDATES = "candidates";
    public static final String ROLE_PARTICIPANTS = "participants";
    public static final Set<String> ROLES = Set.of(ROLE_OWNER, ROLE_ASSIGNEE, ROLE_CANDIDATES, ROLE_PARTICIPANTS);

    private SuspendLimitTypes() {
    }
}
