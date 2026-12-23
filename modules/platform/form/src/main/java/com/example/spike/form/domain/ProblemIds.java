package com.example.spike.form.domain;

/** Validation problem ids returned by the form definition validator. */
public final class ProblemIds {
    public static final String INVALID_DEFINITION = "invalidDefinition";
    public static final String MISSING_KEY = "missingKey";
    public static final String MISSING_NAME = "missingName";
    public static final String KEY_MISMATCH = "keyMismatch";
    public static final String INVALID_COMPONENTS = "invalidComponents";
    public static final String INVALID_COMPONENT = "invalidComponent";
    public static final String MISSING_COMPONENT_ID = "missingComponentId";
    public static final String DUPLICATE_COMPONENT_ID = "duplicateComponentId";
    public static final String MISSING_COMPONENT_TYPE = "missingComponentType";
    public static final String INVALID_COMPONENT_TYPE = "invalidComponentType";
    public static final String MISSING_COMPONENT_VARIABLE = "missingComponentVariable";
    public static final String DUPLICATE_VARIABLE = "duplicateVariable";
    public static final String INVALID_OUTCOMES = "invalidOutcomes";
    public static final String INVALID_OUTCOME = "invalidOutcome";
    public static final String MISSING_OUTCOME_VALUE = "missingOutcomeValue";
    public static final String DUPLICATE_OUTCOME_VALUE = "duplicateOutcomeValue";
    public static final String MULTIPLE_PRIMARY_OUTCOMES = "multiplePrimaryOutcomes";
    public static final String INVALID_CONDITION = "invalidCondition";
    /** Condition references a variable no component in scope binds. */
    public static final String DANGLING_CONDITION_REFERENCE =
            "danglingConditionReference";
    /** visibleWhen/enabledWhen/requiredWhen conditions reference each other in a cycle. */
    public static final String CONDITION_CYCLE = "conditionCycle";
    /** Definition key longer than the stored/registry column allows. */
    public static final String KEY_TOO_LONG = "keyTooLong";
    /** Definition name longer than the stored/registry column allows. */
    public static final String NAME_TOO_LONG = "nameTooLong";
    /**
     * Raw string condition outside the supported {@code flw.*} grammar:
     * rejected at deploy/validate time instead of failing open (treated as
     * true) at submit time. Use a condition tree or a supported
     * {@code flw.isEmpty/flw.isNotEmpty/flw.currentUser} expression.
     */
    public static final String RAW_CONDITION_NOT_SUPPORTED = "rawConditionNotSupported";
    public static final String INVALID_DATASOURCE = "invalidDatasource";
    public static final String INVALID_LAYOUT = "invalidLayout";
    /** Base props: enabledWhen/disabled/tooltip/description/labelPosition/tabIndex/ignored. */
    public static final String INVALID_COMPONENT_PROPS = "invalidComponentProps";
    public static final String INVALID_SLIDER = "invalidSlider";
    public static final String INVALID_ACTION = "invalidAction";
    public static final String INVALID_CHART = "invalidChart";
    /** Query-table query: bad source/operator/field or missing definitionKey. */
    public static final String INVALID_QUERY = "invalidQuery";
    /** Iframe src missing or not http/https/relative. */
    public static final String INVALID_IFRAME = "invalidIframe";
    /** List columns: not an array, bad/duplicate name, bad sortable/cellType. */
    public static final String INVALID_COLUMNS = "invalidColumns";
    /** Link href missing or not http/https/mailto/tel/relative. */
    public static final String INVALID_LINK = "invalidLink";
    /** Expression button expression/script missing or not literal assignments. */
    public static final String INVALID_EXPRESSION = "invalidExpression";
    /** Component validations[] rule malformed (type/pattern/value/condition/message). */
    public static final String INVALID_VALIDATION_RULE = "invalidValidationRule";
    /** Component confirm {title, message} malformed. */
    public static final String INVALID_CONFIRM = "invalidConfirm";
    /** Component permissionGroups malformed. */
    public static final String INVALID_PERMISSION_GROUPS = "invalidPermissionGroups";
    /** Component/action responseMapping malformed or unsafe path. */
    public static final String INVALID_RESPONSE_MAPPING = "invalidResponseMapping";
    // Form action (create-instance / user-event) problems
    public static final String INVALID_CREATE_INSTANCE_REQUEST = "invalidCreateInstanceRequest";
    public static final String CASE_DEFINITION_NOT_FOUND = "caseDefinitionNotFound";
    public static final String INVALID_USER_EVENT_REQUEST = "invalidUserEventRequest";
    public static final String USER_EVENT_LISTENER_NOT_FOUND = "userEventListenerNotFound";
    public static final String USER_EVENT_LISTENER_NOT_TRIGGERABLE =
            "userEventListenerNotTriggerable";
    // Submission (runtime) problems
    public static final String REQUIRED = "required";
    public static final String INVALID_TYPE = "invalidType";
    /** Slider value outside its [min, max] range. */
    public static final String OUT_OF_RANGE = "outOfRange";
    public static final String MISSING_OUTCOME = "missingOutcome";
    public static final String UNKNOWN_OUTCOME = "unknownOutcome";
    public static final String OUTCOME_NOT_AVAILABLE = "outcomeNotAvailable";
    public static final String INVALID_VARIABLES = "invalidVariables";
    /**
     * Submitted picker/record value does not exist in the caller's tenant
     * (user/group/record/option). A value belonging to another tenant is
     * reported exactly like a missing one — no cross-tenant leak.
     */
    public static final String PICKER_VALUE_NOT_FOUND = "pickerValueNotFound";
    /**
     * Existence of a submitted picker/record value could not be verified
     * (external datasource unreachable/unconfigured, no lookup wired):
     * fail-closed, the value is not accepted on trust.
     */
    public static final String PICKER_VALUE_UNVERIFIABLE = "pickerValueUnverifiable";
    // Submission validations[] rule failures (variable set)
    public static final String PATTERN_MISMATCH = "patternMismatch";
    public static final String BELOW_MIN = "belowMin";
    public static final String ABOVE_MAX = "aboveMax";
    public static final String TOO_SHORT = "tooShort";
    public static final String TOO_LONG = "tooLong";
    public static final String INVALID_EMAIL = "invalidEmail";
    public static final String INVALID_URL = "invalidUrl";
    public static final String CUSTOM_VALIDATION_FAILED = "customValidationFailed";
    /** Server-side computed expression failed at submit time. */
    public static final String COMPUTED_FAILED = "computedFailed";
    // Button permissionGroups enforcement on action endpoints
    public static final String COMPONENT_PERMISSION_DENIED = "componentPermissionDenied";
    public static final String INVALID_COMPONENT_REF = "invalidComponentRef";
    public static final String TASK_NOT_FOUND = "taskNotFound";
    public static final String TASK_HAS_NO_FORM = "taskHasNoForm";
    public static final String TASK_NOT_CLAIMED = "taskNotClaimed";
    // Start-form problems
    public static final String PROCESS_DEFINITION_NOT_FOUND = "processDefinitionNotFound";
    public static final String PROCESS_HAS_NO_START_FORM = "processHasNoStartForm";
    // Process/case scope form problems
    public static final String PROCESS_INSTANCE_NOT_FOUND = "processInstanceNotFound";
    public static final String PROCESS_HAS_NO_FORM = "processHasNoForm";
    public static final String CASE_INSTANCE_NOT_FOUND = "caseInstanceNotFound";
    public static final String CASE_HAS_NO_FORM = "caseHasNoForm";
    // File upload problems
    public static final String FILE_NOT_FOUND = "fileNotFound";
    public static final String FILE_EMPTY = "fileEmpty";
    public static final String FILE_TOO_LARGE = "fileTooLarge";
    public static final String FILE_TYPE_NOT_ALLOWED = "fileTypeNotAllowed";
    /** Non-creator tried to delete a form file (403). */
    public static final String FILE_DELETE_FORBIDDEN = "fileDeleteForbidden";
    // DOC-06 attachment schema (definition) problems
    /** Attachment/gallery component config malformed (min/max/preview/...). */
    public static final String INVALID_ATTACHMENT = "invalidAttachment";
    // DOC-06 attachment submission problems (variable set)
    /** Fewer files than minFiles (or required) on submit. */
    public static final String ATTACHMENT_TOO_FEW = "attachmentTooFew";
    /** More files than maxFiles on submit. */
    public static final String ATTACHMENT_TOO_MANY = "attachmentTooMany";
    /** Submitted fileId does not exist in the caller's tenant. */
    public static final String ATTACHMENT_FILE_NOT_FOUND = "attachmentFileNotFound";
    /** File belongs to another user and is not in the submit scope. */
    public static final String ATTACHMENT_FILE_NOT_ACCESSIBLE =
            "attachmentFileNotAccessible";
    /** Stored file extension is outside validExtensions/accept. */
    public static final String ATTACHMENT_EXTENSION_NOT_ALLOWED =
            "attachmentExtensionNotAllowed";
    /** Stored file size exceeds the field maxSize. */
    public static final String ATTACHMENT_FILE_TOO_LARGE = "attachmentFileTooLarge";
    /** requireContentModel but a file has no content type. */
    public static final String ATTACHMENT_CONTENT_MODEL_REQUIRED =
            "attachmentContentModelRequired";
    /** File content type key is outside allowedContentModels. */
    public static final String ATTACHMENT_CONTENT_MODEL_NOT_ALLOWED =
            "attachmentContentModelNotAllowed";

    private ProblemIds() {
    }
}
