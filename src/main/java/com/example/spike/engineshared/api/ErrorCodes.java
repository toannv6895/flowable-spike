package com.example.spike.engineshared.api;

/**
 * Stable error codes returned by the Modeling API (step 7b; name kept
 * per DL7-10). Home is {@code engineshared.api}; step 7d moves
 * this class to {@code engineshared.api} unchanged. The string values
 * are frozen (design section 8). {@code modeling.domain.ErrorCodes}
 * extends this class until 7d so there is exactly one source.
 * Consumers that also see another module's {@code ErrorCodes} import
 * this one by fully-qualified name.
 */
public class ErrorCodes {
    public static final String DEFINITION_NOT_FOUND = "MODELING_DEFINITION_NOT_FOUND";
    public static final String DEFINITION_INVALID = "MODELING_DEFINITION_INVALID";
    public static final String TYPE_UNSUPPORTED = "MODELING_TYPE_UNSUPPORTED";
    public static final String XML_MISSING = "MODELING_XML_MISSING";
    public static final String DEPLOY_FAILED = "MODELING_DEPLOY_FAILED";
    public static final String START_FAILED = "MODELING_START_FAILED";
    public static final String EVALUATE_FAILED = "MODELING_EVALUATE_FAILED";
    public static final String LOCKED = "MODELING_LOCKED";
    public static final String VERSION_CONFLICT = "MODELING_VERSION_CONFLICT";
    public static final String CASE_NOT_FOUND = "MODELING_CASE_NOT_FOUND";
    public static final String NOT_DEPLOYED = "MODELING_NOT_DEPLOYED";
    public static final String CASE_ENDED = "MODELING_CASE_ENDED";
    public static final String PLAN_ITEM_NOT_FOUND = "MODELING_PLAN_ITEM_NOT_FOUND";
    public static final String PLAN_ITEM_NOT_TRIGGERABLE = "MODELING_PLAN_ITEM_NOT_TRIGGERABLE";
    public static final String PLAN_ITEM_NOT_AVAILABLE = "MODELING_PLAN_ITEM_NOT_AVAILABLE";
    public static final String FORBIDDEN = "MODELING_FORBIDDEN";
    public static final String PROCESS_NOT_FOUND = "MODELING_PROCESS_NOT_FOUND";
    public static final String ADHOC_NOT_FOUND = "MODELING_ADHOC_NOT_FOUND";
    public static final String ADHOC_ACTIVITY_INVALID = "MODELING_ADHOC_ACTIVITY_INVALID";
    public static final String SECURITY_POLICY_FORBIDDEN =
            "MODELING_SECURITY_POLICY_FORBIDDEN";
    public static final String PLAN_ITEM_DEFINITION_REQUIRED =
            "MODELING_PLAN_ITEM_DEFINITION_REQUIRED";
    public static final String CASE_ROLE_FORBIDDEN =
            "MODELING_CASE_ROLE_FORBIDDEN";
    public static final String SIMULATION_INVALID =
            "MODELING_SIMULATION_INVALID";
    public static final String MESSAGE_NOT_CORRELATED =
            "MODELING_MESSAGE_NOT_CORRELATED";
    public static final String TASK_NOT_FOUND = "MODELING_TASK_NOT_FOUND";

    protected ErrorCodes() {
    }
}
