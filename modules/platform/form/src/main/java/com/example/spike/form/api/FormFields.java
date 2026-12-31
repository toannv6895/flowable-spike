package com.example.spike.form.api;

/** JSON field names of the form definition schema owned by this module. */
public final class FormFields {
    public static final String KEY = "key";
    public static final String NAME = "name";
    public static final String DESCRIPTION = "description";
    public static final String COMPONENTS = "components";
    public static final String OUTCOMES = "outcomes";
    public static final String ID = "id";
    public static final String TYPE = "type";
    public static final String VARIABLE = "variable";
    public static final String LABEL = "label";
    public static final String TEXT = "text";
    public static final String OPTIONS = "options";
    public static final String CONDITION = "condition";
    public static final String VISIBLE_WHEN = "visibleWhen";
    public static final String REQUIRED_WHEN = "requiredWhen";
    public static final String OP = "op";
    public static final String CONDITIONS = "conditions";
    public static final String VALUES = "values";
    public static final String FORM_KEY = "formKey";
    public static final String VALUE = "value";
    public static final String PRIMARY = "primary";
    public static final String CHILDREN = "children";
    public static final String CHILD = "child";
    public static final String OPERATOR = "operator";
    public static final String VERSION = "version";
    public static final String EXPECTED_VERSION = "expectedVersion";
    public static final String TENANT_ID = "tenantId";
    public static final String DEPLOYED_AT = "deployedAt";
    public static final String VALIDATION_STATUS = "validationStatus";
    public static final String VALIDATIONS = "validations";
    /** Gate B draft/publish: DRAFT | PUBLISHED (absent = PUBLISHED). */
    public static final String STATUS = "status";
    public static final String DRAFT_SAVED_AT = "draftSavedAt";
    public static final String PUBLISHABLE = "publishable";
    public static final String HAS_DRAFT = "hasDraft";
    public static final String REQUIRED = "required";
    public static final String REPEAT = "repeat";
    public static final String IGNORE_VALIDATION = "ignoreValidation";
    public static final String IGNORE_PAYLOAD = "ignorePayload";
    public static final String OPTIONAL_OUTCOME_FORM_KEY = "optionalOutcomeFormKey";
    public static final String NAVIGATION_URL = "navigationUrl";
    public static final String STYLE_CLASS = "styleClass";
    // Safe component styling (variant/size/style, see ComponentStyling)
    public static final String VARIANT = "variant";
    public static final String SIZE = "size";
    public static final String STYLE = "style";
    public static final String BACKGROUND = "background";
    public static final String BORDER_COLOR = "borderColor";
    public static final String TEXT_COLOR = "textColor";
    public static final String BORDER_WIDTH = "borderWidth";
    public static final String BORDER_RADIUS = "borderRadius";
    public static final String ALIGN = "align";
    public static final String DATASOURCE = "datasource";
    public static final String SOURCE_ID = "sourceId";
    public static final String FIELDS = "fields";
    public static final String KIND = "kind";
    public static final String COLLECTION_KEY = "collectionKey";
    public static final String SERVICE_KEY = "serviceKey";
    public static final String OPERATION_KEY = "operationKey";
    public static final String CHANNEL_KEY = "channelKey";
    public static final String EVENT_KEY = "eventKey";
    public static final String PARAMETERS = "parameters";
    public static final String LABEL_FIELD = "labelField";
    public static final String VALUE_FIELD = "valueField";
    public static final String DICTIONARY_KEY = "dictionaryKey";
    public static final String TYPE_NAME = "typeName";
    public static final String TYPE_KEY = "typeKey";
    public static final String SEARCH_FIELDS = "searchFields";
    public static final String FILL = "fill";
    public static final String QUERY_TEXT = "query";
    public static final String LIMIT = "limit";
    public static final String OUTCOME = "outcome";
    public static final String VARIABLES = "variables";
    public static final String SRC = "src";
    public static final String LEVEL = "level";
    public static final String TABS = "tabs";
    public static final String TAB_CONFIG = "tabConfig";
    public static final String TAB_KEY = "key";
    public static final String BADGE_TEXT = "badgeText";
    public static final String BADGE_VARIABLE = "badgeVariable";
    public static final String CLOSABLE = "closable";
    public static final String SPAN = "span";
    public static final String OFFSET = "offset";
    // Base props shared by every component
    public static final String ENABLED_WHEN = "enabledWhen";
    public static final String DISABLED = "disabled";
    public static final String TOOLTIP = "tooltip";
    public static final String LABEL_POSITION = "labelPosition";
    public static final String ACCESSIBILITY_TEXT = "accessibilityText";
    public static final String HEADING_LEVEL = "headingLevel";
    public static final String TAB_INDEX = "tabIndex";
    public static final String IGNORED = "ignored";
    public static final String PLACEHOLDER = "placeholder";
    // Container / new component fields
    public static final String STEPS = "steps";
    public static final String SECTIONS = "sections";
    public static final String TRIGGER_LABEL = "triggerLabel";
    public static final String MIN = "min";
    public static final String MAX = "max";
    public static final String STEP = "step";
    public static final String ACTION = "action";
    public static final String SCRIPT = "script";
    public static final String CHART_TYPE = "chartType";
    public static final String DATA = "data";
    public static final String DEFINITION_KEY = "definitionKey";
    // List / viewer / layout parity component fields
    public static final String COLUMNS = "columns";
    public static final String SORTABLE = "sortable";
    public static final String CELL_TYPE = "cellType";
    public static final String LINK_TEMPLATE = "linkTemplate";
    public static final String MINE_ONLY = "mineOnly";
    public static final String MAX_ROWS = "maxRows";
    public static final String FILE_IDS = "fileIds";
    public static final String HEIGHT = "height";
    // P0 media elements (upload/PDF/image)
    public static final String PDF_TOOLBAR = "pdfToolbar";
    public static final String PDF_INITIAL_PAGE = "pdfInitialPage";
    public static final String IMAGE_FIT = "imageFit";
    public static final String PREVIEWABLE = "previewable";
    public static final String QUERY = "query";
    public static final String SOURCE = "source";
    public static final String FILTERS = "filters";
    public static final String FIELD = "field";
    public static final String ITEMS = "items";
    public static final String TOTAL = "total";
    public static final String DETAIL_COMPONENTS = "detailComponents";
    // Action / select / table parity component fields
    public static final String HREF = "href";
    public static final String INSTANCE_KIND = "instanceKind";
    public static final String PLAN_ITEM_DEFINITION_ID = "planItemDefinitionId";
    public static final String CASE_INSTANCE_ID_VARIABLE = "caseInstanceIdVariable";
    public static final String EXPRESSION = "expression";
    public static final String SRCS = "srcs";
    // Validation / event-action contract fields (validations, computed,
    // defaultValue, confirm, permissionGroups, responseMapping, actions,
    // onChange) shared by Form and Page components
    public static final String DEFAULT_VALUE = "defaultValue";
    public static final String COMPUTED = "computed";
    public static final String CONFIRM = "confirm";
    public static final String TITLE = "title";
    public static final String MESSAGE = "message";
    public static final String PATTERN = "pattern";
    public static final String PERMISSION_GROUPS = "permissionGroups";
    /** Definition-level visibility groups (empty/absent = everyone
     *  with the surface permission; admin always passes). */
    public static final String ALLOWED_GROUPS = "allowedGroups";
    public static final String RESPONSE_MAPPING = "responseMapping";
    public static final String ACTIONS = "actions";
    public static final String ON_CHANGE = "onChange";
    public static final String TARGET_VARIABLE = "targetVariable";
    public static final String TARGET_COMPONENT_ID = "targetComponentId";
    // Component reference sent with button action calls (permission check)
    public static final String COMPONENT_REF = "componentRef";
    public static final String MODEL_TYPE = "modelType";
    public static final String COMPONENT_ID = "componentId";
    // Form action request fields (create-instance / user-event)
    public static final String CASE_INSTANCE_ID = "caseInstanceId";
    // Query-table request fields
    public static final String PAGE = "page";
    public static final String PER_PAGE = "perPage";
    public static final String SORTS = "sorts";
    public static final String DIRECTION = "direction";
    public static final String DIR = "dir";
    // p0e element config blocks (richText/queryBuilder/wizard)
    public static final String RICH_TEXT = "richText";
    public static final String QUERY_BUILDER = "queryBuilder";
    public static final String WIZARD = "wizard";
    // Picker fields (person/userPicker/groupOfPeople)
    /** userPicker source: user | group | userGroup (default userGroup). */
    public static final String PICKER_KIND = "pickerKind";
    /** AssignmentTarget JSON string scoping a picker's options. */
    public static final String ASSIGNMENT_TARGET = "assignmentTarget";

    private FormFields() {
    }
}
