package com.example.spike.serviceregistry.domain;

/** Parameter mapping policy values (missing / nullValue / applyOn). */
public final class MappingPolicies {
    public static final String MISSING_IGNORE = "ignore";
    public static final String MISSING_FAIL = "fail";
    public static final String NULL_SET_TO_NULL = "setToNull";
    public static final String NULL_IGNORE = "ignore";
    public static final String APPLY_ON_SUCCESS = "onSuccess";
    public static final String APPLY_ON_ERROR = "onError";
    public static final String APPLY_ALWAYS = "always";

    private MappingPolicies() {
    }
}
