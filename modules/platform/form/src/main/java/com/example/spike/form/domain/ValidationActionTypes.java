package com.example.spike.form.domain;

import java.util.Set;

/**
 * Vocabulary and limits of the validation / event-action contract shared by
 * Form and Page components: {@code validations[]} rule types, the expanded
 * {@code FormAction} kinds used by {@code actions[]}/{@code onChange[]} (and
 * the legacy singular {@code action}), and the safety limits enforced at
 * deploy and submit time. The legacy singular-action subset
 * (script/service/event) stays in {@link ComponentTypes#ACTION_KINDS}.
 */
public final class ValidationActionTypes {

    // validations[] rule types
    public static final String RULE_PATTERN = "pattern";
    public static final String RULE_MIN = "min";
    public static final String RULE_MAX = "max";
    public static final String RULE_MIN_LENGTH = "minLength";
    public static final String RULE_MAX_LENGTH = "maxLength";
    public static final String RULE_EMAIL = "email";
    public static final String RULE_URL = "url";
    public static final String RULE_CUSTOM = "custom";

    public static final Set<String> RULE_TYPES = Set.of(RULE_PATTERN, RULE_MIN,
            RULE_MAX, RULE_MIN_LENGTH, RULE_MAX_LENGTH, RULE_EMAIL, RULE_URL,
            RULE_CUSTOM);

    // FormAction kinds (actions[] / onChange[] / singular action)
    public static final String ACTION_SCRIPT = "script";
    public static final String ACTION_SERVICE = "service";
    public static final String ACTION_EVENT = "event";
    public static final String ACTION_ASSIGN = "assign";
    public static final String ACTION_CREATE_INSTANCE = "createInstance";
    public static final String ACTION_NAVIGATION = "navigation";
    public static final String ACTION_RELOAD = "reload";
    /** R107: mở Form từ Page dạng modal/drawer (parameters = context). */
    public static final String ACTION_OPEN_FORM = "openForm";
    /** R107: xuất Report từ Page (parameters = filter context). */
    public static final String ACTION_EXPORT_REPORT = "exportReport";
    /**
     * Executes an action model (action type đợt 1): requires
     * {@code actionKey} (or observed {@code actiondefinitionkey:{key}});
     * posted to {@code POST /api/platform-api/action-models/{key}/execute}.
     */
    public static final String ACTION_ACTION = "action";
    /** Alias matching the observed work-action component name. */
    public static final String ACTION_WORK_ACTION = "work-action";

    public static final Set<String> ACTION_KINDS = Set.of(ACTION_SCRIPT,
            ACTION_SERVICE, ACTION_EVENT, ACTION_ASSIGN,
            ACTION_CREATE_INSTANCE, ACTION_NAVIGATION, ACTION_RELOAD,
            ACTION_OPEN_FORM, ACTION_EXPORT_REPORT,
            ACTION_ACTION, ACTION_WORK_ACTION);

    /** modelType values of a componentRef sent with button action calls. */
    public static final String MODEL_FORM = "form";
    public static final String MODEL_PAGE = "page";
    public static final Set<String> MODEL_TYPES = Set.of(MODEL_FORM, MODEL_PAGE);

    // Safety limits
    /** Regex source length cap (deploy time). */
    public static final int MAX_PATTERN_LENGTH = 200;
    /** Input length cap before a pattern rule runs at submit time. */
    public static final int MAX_PATTERN_INPUT_LENGTH = 10_000;
    public static final int MAX_VALIDATION_RULES = 20;
    /** Per actions[] / onChange[] list. */
    public static final int MAX_ACTIONS = 20;
    public static final int MAX_PERMISSION_GROUPS = 50;
    public static final int MAX_RESPONSE_MAPPING_ENTRIES = 50;
    /** Safe-expression source length cap. */
    public static final int MAX_EXPRESSION_LENGTH = 1_000;
    /** Safe-expression nesting depth cap (parens/unary/ternary/calls). */
    public static final int MAX_EXPRESSION_DEPTH = 32;
    /** minLength/maxLength rule value cap. */
    public static final int MAX_LENGTH_RULE_VALUE = 100_000;

    /** Path segments never allowed in expressions / response mappings. */
    public static final Set<String> FORBIDDEN_SEGMENTS =
            Set.of("constructor", "__proto__", "prototype");

    private ValidationActionTypes() {
    }
}
