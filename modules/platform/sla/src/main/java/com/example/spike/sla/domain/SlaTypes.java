package com.example.spike.sla.domain;

import java.util.Set;

/** slaType values, matching the Enterprise editor enum. */
public final class SlaTypes {
    public static final String NONE = "none";
    public static final String COMPLETION = "completion";
    public static final String IN_PROGRESS_START = "inProgressStart";
    public static final String ALL = "all";
    public static final Set<String> VALUES = Set.of(NONE, COMPLETION, IN_PROGRESS_START, ALL);

    private SlaTypes() {
    }

    public static boolean tracksCompletion(String slaType) {
        return COMPLETION.equals(slaType) || ALL.equals(slaType);
    }

    public static boolean tracksReaction(String slaType) {
        return IN_PROGRESS_START.equals(slaType) || ALL.equals(slaType);
    }
}
