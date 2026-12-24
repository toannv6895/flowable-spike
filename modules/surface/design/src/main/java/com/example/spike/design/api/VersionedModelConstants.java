package com.example.spike.design.api;

import java.util.List;
import java.util.Set;

/**
 * Model types đợt 3 vocabulary.
 *
 * <p>Provenance: {@code user} and {@code businessApi} are observed
 * demo Design model types (2026-12-19, self-created test models,
 * deleted after probing). A fresh user model has no content and
 * validation {@code unavailable}; its editor fields come from the
 * public docs (initial state/sub-state/user type/sub-type, icon,
 * forms, member/lookup groups, dynamic lookup variable, allowed
 * features, action permissions/handlers, initial values, REST
 * accessible variables, conversation/contact filters). A fresh
 * businessApi model defaults to {@code {"endpoints":[]}} and
 * validates {@code valid}; endpoint validation problem ids observed:
 * missingEndpointKey/Path/Method, missingOperation,
 * missingOperationType, invalidOperationType (valid:
 * startInstance/getInstance/search/executeAction),
 * missingTargetScopeKey/Type, invalidTargetScopeType (target model
 * type: cmmn/bpmn for start/get/search, action for executeAction),
 * missingResponseStatus, input parameters at endpoint level
 * (name/displayName/type/source body|query|path|header/target
 * {type:variable|correlation|paging|sorting,value}), output source
 * {type:variable,value}, correlation must be required and correlate
 * by instance id or business key, search needs exactly one paging
 * start/size and sorting property/order binding.
 *
 * <p>{@code test} is NOT a demo Design ModelType (create returns 400
 * listing the enum); the demo stores test sets per model
 * ({@code .../models/{type}/{key}/test-sets}, revisioned, content
 * {@code {tests:[{key,name,steps:[{activityId,actions}]}]}} with a
 * server-prepended start step) and executes them via Inspect
 * (403 on the demo tenant). Locally test is a first-class model
 * type [own-decision] carrying one test set for a bpmn/cmmn/dmn/form
 * target, executed on the real local engines.
 */
public final class VersionedModelConstants {

    public static final String MODEL_KEY_PATTERN =
            "[A-Za-z][A-Za-z0-9_-]*";

    public static final String USER_SEED_KEY = "defaultUser";
    public static final String USER_SEED_NAME = "Default User";
    public static final String BUSINESS_API_SEED_KEY = "loanBusinessApi";
    public static final String BUSINESS_API_SEED_NAME = "Loan Business API";
    public static final String TEST_SEED_KEY = "loanDecisionTest";
    public static final String TEST_SEED_NAME = "Loan Decision Test";

    public static final String ERR_NOT_FOUND = "MODEL_NOT_FOUND";
    public static final String ERR_INVALID = "MODEL_INVALID";
    public static final String ERR_CONFLICT = "DESIGN_MODEL_IN_USE";
    public static final String ERR_FORBIDDEN = "MODEL_FORBIDDEN";

    public static final Set<String> USER_TYPES =
            Set.of("default", "external", "bot");
    public static final Set<String> REST_ACCESSIBLE =
            Set.of("create", "edit", "all");
    public static final Set<String> HANDLER_TYPES =
            Set.of("process", "case");

    public static final Set<String> OPERATION_TYPES = Set.of(
            "startInstance", "getInstance", "search", "executeAction");
    public static final Set<String> INSTANCE_TARGET_TYPES =
            Set.of("cmmn", "bpmn");
    public static final Set<String> HTTP_METHODS = Set.of(
            "GET", "POST", "PUT", "PATCH", "DELETE");
    public static final Set<String> INPUT_SOURCES =
            Set.of("body", "query", "path", "header");
    public static final Set<String> INPUT_TARGET_TYPES = Set.of(
            "variable", "correlation", "paging", "sorting");
    public static final Set<String> PARAMETER_TYPES = Set.of(
            "string", "long", "integer", "double", "boolean", "date",
            "json");
    public static final List<String> SEARCH_BINDINGS = List.of(
            "paging:start", "paging:size",
            "sorting:property", "sorting:order");

    public static final Set<String> TEST_TARGET_TYPES =
            Set.of("bpmn", "cmmn", "dmn", "form");
    public static final Set<String> ASSERTION_OPERATORS = Set.of(
            "equals", "notEquals", "contains", "greaterThan",
            "lessThan", "between", "matches", "exists", "notExists");
    public static final Set<String> TEST_ACTION_TYPES = Set.of(
            "start", "setVariable", "deleteVariable", "completeTask",
            "manualActivation", "skipActivity", "trigger",
            "assertVariable", "assertState", "assertTaskExists",
            "assertOutput");

    private VersionedModelConstants() {
    }
}
