package com.example.spike.page.domain;

/** Validation problem ids returned by the page definition validator / data API. */
public final class ProblemIds {
    public static final String INVALID_DEFINITION = "invalidDefinition";
    public static final String MISSING_KEY = "missingKey";
    public static final String MISSING_NAME = "missingName";
    public static final String KEY_MISMATCH = "keyMismatch";
    public static final String INVALID_COMPONENTS = "invalidComponents";
    public static final String INVALID_COMPONENT = "invalidComponent";
    /** Condition references a variable no component in scope binds. */
    public static final String DANGLING_CONDITION_REFERENCE =
            "danglingConditionReference";
    /** visibleWhen/enabledWhen/requiredWhen conditions reference each other in a cycle. */
    public static final String CONDITION_CYCLE = "conditionCycle";
    /** Definition key longer than the stored/registry column allows. */
    public static final String KEY_TOO_LONG = "keyTooLong";
    /** Definition name longer than the stored/registry column allows. */
    public static final String NAME_TOO_LONG = "nameTooLong";
    public static final String MISSING_COMPONENT_ID = "missingComponentId";
    public static final String DUPLICATE_COMPONENT_ID = "duplicateComponentId";
    public static final String MISSING_COMPONENT_TYPE = "missingComponentType";
    public static final String INVALID_COMPONENT_TYPE = "invalidComponentType";
    public static final String MISSING_DATASOURCE = "missingDatasource";
    public static final String INVALID_DATASOURCE = "invalidDatasource";
    public static final String INVALID_COLUMNS = "invalidColumns";
    /** Page/datatable options: exportCsv must be boolean, pollingSeconds a number >= 0. */
    public static final String INVALID_PAGE_OPTION = "invalidPageOption";
    public static final String INVALID_LAYOUT = "invalidLayout";
    public static final String INVALID_BLOCK_OPTION = "invalidBlockOption";
    /** Component validations[] rule malformed (shared Form/Page contract). */
    public static final String INVALID_VALIDATION_RULE = "invalidValidationRule";
    /** Safe expression (computed/defaultValue/assign/script/custom) invalid. */
    public static final String INVALID_EXPRESSION = "invalidExpression";
    /** Component confirm {title, message} malformed. */
    public static final String INVALID_CONFIRM = "invalidConfirm";
    /** Component permissionGroups malformed. */
    public static final String INVALID_PERMISSION_GROUPS = "invalidPermissionGroups";
    /** Component/action responseMapping malformed or unsafe path. */
    public static final String INVALID_RESPONSE_MAPPING = "invalidResponseMapping";
    /** Component actions[]/onChange[] item malformed. */
    public static final String INVALID_ACTION = "invalidAction";
    // Data endpoint problems
    public static final String PAGE_NOT_FOUND = "pageNotFound";
    public static final String COMPONENT_NOT_FOUND = "componentNotFound";
    public static final String PAGE_HAS_NO_DATASOURCE = "pageHasNoDatasource";
    public static final String DATASOURCE_NOT_FOUND = "datasourceNotFound";
    public static final String COMPONENT_PERMISSION_DENIED =
            "componentPermissionDenied";

    private ProblemIds() {
    }
}
