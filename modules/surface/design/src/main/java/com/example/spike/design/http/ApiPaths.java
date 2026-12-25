package com.example.spike.design.http;

/** Engine-model REST paths (URL unchanged, step 7c2). */
public final class ApiPaths {
    public static final String BASE = "/api/modeling";
    public static final String DEFINITIONS = "/definitions";
    public static final String DEFINITION = "/definitions/{type}/{key}";
    public static final String VERSIONS = "/definitions/{type}/{key}/versions";
    public static final String VERSION = "/definitions/{type}/{key}/versions/{version}";
    public static final String LOCK = "/definitions/{type}/{key}/lock";
    public static final String VALIDATE = "/definitions/{type}/{key}/validate";
    public static final String BPMN_DEPLOY = "/definitions/bpmn/{key}/deploy";
    public static final String BPMN_START = "/definitions/bpmn/{key}/start";
    public static final String DMN_DEPLOY = "/definitions/dmn/{key}/deploy";
    public static final String DMN_EVALUATE = "/definitions/dmn/{key}/evaluate";
    public static final String CMMN_DEPLOY = "/definitions/cmmn/{key}/deploy";
    public static final String CMMN_START = "/definitions/cmmn/{key}/start";
    public static final String CASE_VIEW = "/cases/{caseInstanceId}/view";
    public static final String CASE_USER_EVENTS = "/cases/{caseInstanceId}/user-events";
    public static final String CASE_DISCRETIONARY = "/cases/{caseInstanceId}/discretionary";
    public static final String CASE_PLAN_ITEM_START =
            "/cases/{caseInstanceId}/plan-items/start";
    public static final String CASE_TERMINATE = "/cases/{caseInstanceId}/terminate";
    public static final String PROCESS_ADHOC = "/processes/{processInstanceId}/adhoc";
    public static final String PROCESS_ADHOC_EXECUTE =
            "/processes/{processInstanceId}/adhoc/execute";
    public static final String PROCESS_ADHOC_COMPLETE =
            "/processes/{processInstanceId}/adhoc/complete";
    public static final String SIMULATION_STEP =
            "/definitions/{type}/{key}/simulation/step";
    public static final String PROCESS_MESSAGE =
            "/processes/{processInstanceId}/message";
    public static final String TASK_COMPLETE = "/tasks/{taskId}/complete";

    public static final String CONTRACT =
            "/definitions/{type}/{key}/contract";
    public static final String CONTRACT_VERSIONS =
            "/definitions/{type}/{key}/contract/versions";
    public static final String CONTRACT_VALIDATE =
            "/definitions/{type}/{key}/contract/validate";
    public static final String CONTRACT_PINS =
            "/definitions/{type}/{key}/contract/pins";
    public static final String CONTRACT_RESOLVE =
            "/definitions/{type}/{key}/contract/resolve";
    public static final String CONTRACT_IMPACT =
            "/definitions/{type}/{key}/contract/impact";

    private ApiPaths() {
    }
}
