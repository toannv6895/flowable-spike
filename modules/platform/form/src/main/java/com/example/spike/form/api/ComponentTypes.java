package com.example.spike.form.api;

import java.util.Set;

/** Component types supported by the form schema. */
public final class ComponentTypes {
    public static final String TEXT = "text";
    public static final String NUMBER = "number";
    public static final String SELECT = "select";
    public static final String TEXTAREA = "textarea";
    public static final String HIDDEN = "hidden";
    public static final String DATE = "date";
    public static final String RADIO = "radio";
    public static final String CHECKBOX = "checkbox";
    public static final String SWITCH = "switch";
    public static final String FILE = "file";
    public static final String USER_PICKER = "userPicker";
    public static final String SUBFORM = "subform";
    /** Rich text editor; binds a variable holding an HTML string. */
    public static final String RICH_TEXT = "richText";
    /**
     * Condition builder; binds a variable holding the canonical AST
     * {@code {combinator, not?, rules[]}} validated against the
     * configured field/operator allowlist. Never raw SQL.
     */
    public static final String QUERY_BUILDER = "queryBuilder";
    /** Signature pad; binds a variable holding a PNG data URL string. */
    public static final String SIGNATURE = "signature";
    /** Display-only components: no variable, never required, nothing submitted. */
    public static final String HEADING = "heading";
    public static final String LABEL = "label";
    public static final String DIVIDER = "divider";
    /** Display-only image: {@code src} string, {@code label} is the alt text. */
    public static final String IMAGE = "image";
    /** Display-only badge: {@code text} (LocalizedText), optional {@code level}. */
    public static final String BADGE = "badge";
    /**
     * Display-only progress bar: optional {@code variable} reference (number
     * 0-100, read for display only, never written to the payload) or a static
     * {@code value}. The variable is a reference, not a binding, so it may
     * name a variable bound by another component.
     */
    public static final String PROGRESS = "progress";
    /** Container: {@code components[]}, {@code label} is the title; child variables bind flat. */
    public static final String PANEL = "panel";
    /** Container: {@code tabs:[{label, components[]}]}; child variables bind flat. */
    public static final String TABS = "tabs";
    /** Container: {@code steps:[{label, components[]}]}; child variables bind flat. */
    public static final String WIZARD = "wizard";
    /** Container: {@code sections:[{label, components[]}]}; child variables bind flat. */
    public static final String ACCORDION = "accordion";
    /** Container: {@code components[]} shown in a dialog; child variables bind flat. */
    public static final String MODAL = "modal";
    /** Numeric slider; binds a number variable within [{@code min}, {@code max}]. */
    public static final String SLIDER = "slider";
    /** Password input; binds a string variable. */
    public static final String PASSWORD = "password";
    /** Multi-choice checkboxes; binds an array variable, datasource like select. */
    public static final String CHECKBOX_GROUP = "checkboxGroup";
    /** Multi-choice select; binds an array variable, datasource like select. */
    public static final String MULTI_SELECT = "multiSelect";
    /** Display-only alert banner: {@code level} + {@code text} (LocalizedText). */
    public static final String ALERT = "alert";
    /**
     * Display-only action button: {@code action:{kind:"script", script}} or
     * {@code {kind:"service", serviceKey, operationKey}}; never in the payload.
     */
    public static final String ACTION_BUTTON = "actionButton";
    /**
     * Display-only chart: {@code chartType} bar|line with static
     * {@code data:[{label, value}]} or a datasource; never in the payload.
     */
    public static final String CHART = "chart";
    /** Display-only validation summary panel; never in the payload. */
    public static final String VALIDATION_PANEL = "validationPanel";
    // --- List / viewer / layout parity components -------------------------
    /** Display-only task list: {@code columns[]}, {@code mineOnly}, {@code maxRows}. */
    public static final String TASK_LIST = "taskList";
    /** Display-only process instance list: {@code columns[]}, {@code maxRows}. */
    public static final String PROCESS_LIST = "processList";
    /** Display-only case instance list: {@code columns[]}, {@code maxRows}. */
    public static final String CASE_LIST = "caseList";
    /** Display-only document gallery: {@code fileIds[]} and/or a datasource. */
    public static final String DOCUMENT_GALLERY = "documentGallery";
    /** Display-only PDF viewer: {@code fileIds[]} and/or {@code src}, {@code height}. */
    public static final String PDF_VIEWER = "pdfViewer";
    /**
     * Display-only query table: {@code columns[]} plus
     * {@code query:{source, definitionKey?, filters[]}} resolved through
     * {@code POST /api/forms/query-table}; never in the payload.
     */
    public static final String QUERY_TABLE = "queryTable";
    /** Display-only spacer: {@code height} (positive number). */
    public static final String BLANK_SPACE = "blankSpace";
    /** Display-only static text: {@code text}/{@code label} (LocalizedText). */
    public static final String TEXT_DISPLAY = "textDisplay";
    /** Display-only text list: {@code items[]} and/or a datasource. */
    public static final String TEXT_LIST = "textList";
    /**
     * Group picker binding an array-of-string variable holding <b>group
     * ids</b> (not user ids): the renderer picks groups
     * ({@code kind="group"}, multiple), matching the frontend schema
     * ("mảng group id"). Downstream assignment must read the variable as
     * group ids.
     */
    public static final String GROUP_OF_PEOPLE = "groupOfPeople";
    /**
     * Display-only iframe: {@code src} must be an https URL or a relative
     * path (contract shared with the frontend renderer; plain http is
     * rejected because an https page would mixed-content-block it),
     * {@code height}.
     */
    public static final String IFRAME = "iframe";
    /**
     * Display-only master/detail: {@code columns[]} for the master rows and
     * {@code detailComponents[]} rendered per selected row. The whole
     * component is display-only: detail children never enter the payload.
     */
    public static final String MASTER_DETAIL = "masterDetail";
    // --- Action / select / table parity components ----
    /** Display-only plain button; optional {@code action} like actionButton. */
    public static final String BUTTON = "button";
    /** Display-only link: {@code href} http/https/mailto/tel or relative. */
    public static final String LINK = "link";
    /**
     * Display-only list: {@code items[]} and/or a datasource and/or a
     * {@code variable} reference read for display, never written.
     */
    public static final String LIST = "list";
    /** Single-person picker; binds a string variable holding the user id. */
    public static final String PERSON = "person";
    /**
     * Display-only button creating a process/case instance:
     * {@code instanceKind} process|case + {@code definitionKey}, posted to
     * {@code POST /api/forms/actions/create-instance}.
     */
    public static final String CREATE_INSTANCE_BUTTON = "createInstanceButton";
    /**
     * Display-only button triggering a CMMN user event listener:
     * {@code planItemDefinitionId} (+ optional {@code caseInstanceIdVariable}
     * naming the form variable holding the case instance id), posted to
     * {@code POST /api/forms/actions/user-event}.
     */
    public static final String USER_EVENT_LISTENER_BUTTON = "userEventListenerButton";
    /**
     * Display-only button running a restricted literal-assignment
     * {@code expression} (or {@code script}); never eval'd server-side.
     */
    public static final String EXPRESSION_BUTTON = "expressionButton";
    /**
     * Display-only button calling a service registry operation:
     * {@code serviceKey} + {@code operationKey} (top-level, in an
     * {@code action{kind:"service"}} or in a serviceRegistry datasource).
     */
    public static final String SERVICE_BUTTON = "serviceButton";
    /**
     * Data object picker; binds a string variable. Configured by a
     * {@code dataObject} datasource or a bare {@code definitionKey}.
     */
    public static final String DATA_OBJECT_SELECT = "dataObjectSelect";
    /** Display-only data object table: columns + dataObject datasource/query/definitionKey. */
    public static final String DATA_OBJECT_TABLE = "dataObjectTable";
    /**
     * Service model picker; binds a string variable. Configured by a
     * {@code serviceRegistry} datasource or bare
     * {@code serviceKey} + {@code operationKey}.
     */
    public static final String SERVICE_MODEL_SELECT = "serviceModelSelect";
    /** Display-only service model table: columns + serviceRegistry datasource/keys. */
    public static final String SERVICE_MODEL_TABLE = "serviceModelTable";
    /** Display-only attachment list: optional {@code fileIds[]} / variable reference. */
    public static final String ATTACHMENT_LIST = "attachmentList";
    /** Display-only image gallery: optional {@code fileIds[]} / {@code srcs[]} / {@code items[]}. */
    public static final String IMAGE_GALLERY = "imageGallery";
    /**
     * Display-only button executing an action model [observed
     * work-action component]: {@code actionKey} or
     * {@code actiondefinitionkey:{id,key}}, with the existing
     * send/response payload mapping fields; never in the payload.
     */
    public static final String WORK_ACTION = "work-action";
    /**
     * Display-only minimal record element (field-first): carries only a
     * {@code recordBinding} field referencing Design models (record type /
     * record action / report / print template); the runtime renders the
     * existing record components. Never in the payload.
     */
    public static final String RECORD = "record";
    // --- Element P0 đợt 1 lát A (schema/adapter riêng) -------------------
    /** Server-searched lookup over a registered datasource; binds a string. */
    public static final String LOOKUP = "lookup";
    /** Tag box; binds an array of strings, datasource or custom tags. */
    public static final String TAGBOX = "tagbox";
    /** Tree select; binds a string or (multiple/checkable) string array. */
    public static final String TREE_SELECT = "treeSelect";
    /** Masked input (0 digit, A letter, * alphanumeric); binds a string. */
    public static final String MASKED = "masked";
    /** Currency amount; binds a decimal string, code in schema/sibling. */
    public static final String CURRENCY = "currency";
    /** Date range; binds {from,to} date strings. */
    public static final String DATE_RANGE = "dateRange";
    /** Server-side query grid; binds the selected row key (array when multiple). */
    public static final String GRID_DATA = "gridData";
    /** Editable property list; binds one object variable. */
    public static final String PROPERTY_GRID = "propertyGrid";
    /** Two-pane splitter container (sections); child variables bind flat. */
    public static final String SPLITTER = "splitter";
    // --- Element P1 cụm A workflow/data (schema/adapter riêng) --------
    /** Saved views + filter chips; binds a filter object. */
    public static final String SAVED_VIEW = "savedView";
    /** Display-only activity timeline; events are static config data
     *  (own-decision), not real activity history; never in payload. */
    public static final String ACTIVITY_TIMELINE = "activityTimeline";
    /** Approval steps + checklist; binds an array of step state.
     *  Assignee enforced + server-stamped checker (own-decision);
     *  without an actor it is self-declared form data. */
    public static final String APPROVAL_CHECKLIST = "approvalChecklist";
    /** Import mapping/preview/errors; binds rows + result recomputed
     *  server-side from the submitted rows. */
    public static final String IMPORT_WIZARD = "importWizard";
    /** Display-only audit/version/permission/quality/duplicate diff;
     *  entries are static config data (own-decision), not audit records. */
    public static final String AUDIT_DIFF = "auditDiff";
    /** Display-only notification center (mark read is session state);
     *  items are static config data (own-decision), not a real inbox. */
    public static final String NOTIFICATION_CENTER = "notificationCenter";
    // --- Element P1 cụm B layout/input -----------------------------------
    /** Card/gallery/section list; binds selected card id string. */
    public static final String CARD_LIST = "cardList";
    /** Smart string input by kind phone/email/address/otp/segmented/color. */
    public static final String SMART_INPUT = "smartInput";
    /** QR/barcode display plus scan entry; binds scanned code string. */
    public static final String BARCODE = "barcode";
    /** Coordinate-grid location picker; binds {lat,lng,address}. */
    public static final String MAP_PICKER = "mapPicker";
    /** Quantity+unit / duration / recurring schedule object. */
    public static final String UNIT_DURATION = "unitDuration";
    /** Formula/JSON/markdown editor; binds a string. */
    public static final String CODE_EDITOR = "codeEditor";
    // --- P1 cụm C viz/collab/a11y (own-decision) -----------------------
    /** Display-only mini chart (gauge/sparkline/heatmap/funnel);
     *  static points are config data (own-decision), not measurements. */
    public static final String MINI_CHART = "miniChart";
    /** Display-only organisation chart (people tree); static nodes are
     *  config data (own-decision), not the real org structure. */
    public static final String ORG_CHART = "orgChart";
    /** Chat thread; binds an array of messages (append at runtime).
     *  New messages must match the actor, append-only vs the stored
     *  value of the same scope (own-decision). */
    public static final String CHAT_THREAD = "chatThread";
    /** Display-only accessibility toolbar (applies document attrs). */
    public static final String A11Y_TOOLBAR = "a11yToolbar";
    /**
     * Display-only kanban board over records of one type:
     * {@code kanban:{typeKey, statusOrder?, statusLabels?, titleField?,
     * cardFields?, sumField?, swimlaneField?, wipLimits?, allowMove?,
     * search?}}; moving a card runs the declared lifecycle transition
     * through the record API, never in the payload.
     */
    public static final String KANBAN = "kanban";
    /**
     * Display-only calendar/resource scheduler over records of one
     * type: {@code calendar:{typeKey, titleField?, startField,
     * endField?, resourceField?, view?, views?, allowMove?,
     * allowResize?, firstDay?, slotMinutes?}}; dragging an event
     * rewrites its date/resource fields through the record API,
     * never in the payload.
     */
    public static final String CALENDAR = "calendar";
    // --- P1 bổ sung hợp nhất -----------------------------------------
    /** Breadcrumb/menu/filter chips; binds selected item ids. */
    public static final String NAVIGATION_BAR = "navigationBar";
    /** Display-only record summary/persona/related/activity. */
    public static final String RECORD_SUMMARY = "recordSummary";
    /** Gallery/annotation/video/spreadsheet view; binds annotations. */
    public static final String MEDIA_VIEWER = "mediaViewer";
    /** Approval/bulk/jobs/versions/duplicates; binds selected ids. */
    public static final String OPERATIONS_PANEL = "operationsPanel";
    /** Display-only ledger history bound to a ledger book/account/template;
     *  balances and journals come from the ledger API, never in payload. */
    public static final String LEDGER_HISTORY = "ledgerHistory";
    /** Display-only toolbar/menubar hợp nhất theo variant; action allowlist. */
    public static final String COMMAND_BAR = "commandBar";
    /** Container panel trái/phải; biến con phẳng như panel. */
    public static final String SIDE_PANEL = "sidePanel";
    /** Display-only allocation/reservation/matching panel (ADR-0014). */
    public static final String ALLOCATION_PANEL = "allocationPanel";
    // R61 root control SurveyJS/Appsmith: rating/dynamicPanel/
    // calculated/matrix. Frontend serialize sang type gốc khi
    // deploy (slider/subform/textDisplay/subform+matrixConfig);
    // khai ở đây để validator/catalog nhận type trong definition.
    public static final String RATING = "rating";
    public static final String DYNAMIC_PANEL = "dynamicPanel";
    public static final String CALCULATED = "calculated";
    public static final String MATRIX = "matrix";

    public static final Set<String> VALUES = Set.of(TEXT, NUMBER, SELECT, TEXTAREA, HIDDEN, DATE,
            RADIO, CHECKBOX, SWITCH, FILE, USER_PICKER, SUBFORM, RICH_TEXT, QUERY_BUILDER, SIGNATURE,
            HEADING, LABEL, DIVIDER, IMAGE, BADGE, PROGRESS, PANEL, TABS,
            WIZARD, ACCORDION, MODAL, SLIDER, PASSWORD, CHECKBOX_GROUP, MULTI_SELECT,
            ALERT, ACTION_BUTTON, CHART, VALIDATION_PANEL,
            TASK_LIST, PROCESS_LIST, CASE_LIST, DOCUMENT_GALLERY, PDF_VIEWER,
            QUERY_TABLE, BLANK_SPACE, TEXT_DISPLAY, TEXT_LIST, GROUP_OF_PEOPLE,
            IFRAME, MASTER_DETAIL,
            BUTTON, LINK, LIST, PERSON, CREATE_INSTANCE_BUTTON,
            USER_EVENT_LISTENER_BUTTON, EXPRESSION_BUTTON, SERVICE_BUTTON,
            DATA_OBJECT_SELECT, DATA_OBJECT_TABLE, SERVICE_MODEL_SELECT,
            SERVICE_MODEL_TABLE, ATTACHMENT_LIST, IMAGE_GALLERY, WORK_ACTION,
            RECORD, LOOKUP, TAGBOX, TREE_SELECT, MASKED, CURRENCY,
            DATE_RANGE, GRID_DATA, PROPERTY_GRID, SPLITTER,
            SAVED_VIEW, ACTIVITY_TIMELINE, APPROVAL_CHECKLIST,
            IMPORT_WIZARD, AUDIT_DIFF, NOTIFICATION_CENTER,
            CARD_LIST, SMART_INPUT, BARCODE, MAP_PICKER, UNIT_DURATION,
            CODE_EDITOR,
            MINI_CHART, ORG_CHART, CHAT_THREAD, A11Y_TOOLBAR,
            KANBAN, CALENDAR,
            NAVIGATION_BAR, RECORD_SUMMARY, MEDIA_VIEWER,
            OPERATIONS_PANEL, COMMAND_BAR, SIDE_PANEL, ALLOCATION_PANEL,
            LEDGER_HISTORY, RATING, DYNAMIC_PANEL, CALCULATED, MATRIX);
    public static final Set<String> DISPLAY_VALUES = Set.of(HEADING, LABEL, DIVIDER,
            IMAGE, BADGE, PROGRESS, ALERT, ACTION_BUTTON, CHART, VALIDATION_PANEL,
            TASK_LIST, PROCESS_LIST, CASE_LIST, DOCUMENT_GALLERY, PDF_VIEWER,
            QUERY_TABLE, BLANK_SPACE, TEXT_DISPLAY, TEXT_LIST, IFRAME, MASTER_DETAIL,
            BUTTON, LINK, LIST, CREATE_INSTANCE_BUTTON, USER_EVENT_LISTENER_BUTTON,
            EXPRESSION_BUTTON, SERVICE_BUTTON, DATA_OBJECT_TABLE, SERVICE_MODEL_TABLE,
            ATTACHMENT_LIST, IMAGE_GALLERY, WORK_ACTION, RECORD,
            ACTIVITY_TIMELINE, AUDIT_DIFF, NOTIFICATION_CENTER,
            MINI_CHART, ORG_CHART, A11Y_TOOLBAR, KANBAN, CALENDAR,
            RECORD_SUMMARY, COMMAND_BAR, ALLOCATION_PANEL, LEDGER_HISTORY);

    /** List/viewer display components that may carry {@code columns[]}. */
    public static final Set<String> COLUMN_VALUES = Set.of(TASK_LIST, PROCESS_LIST,
            CASE_LIST, QUERY_TABLE, MASTER_DETAIL, DATA_OBJECT_TABLE, SERVICE_MODEL_TABLE,
            GRID_DATA);

    /** Allowed {@code instanceKind} values of a createInstanceButton / create-instance action. */
    public static final Set<String> INSTANCE_KINDS = Set.of("process", "case");

    /** Containers whose children bind variables flat in the same payload. */
    public static final Set<String> CONTAINER_VALUES = Set.of(PANEL, TABS, WIZARD, ACCORDION, MODAL,
            SPLITTER, SIDE_PANEL);

    /** Allowed {@code level} values of a badge/alert component. */
    public static final Set<String> BADGE_LEVELS = Set.of("info", "success", "warning", "danger");

    /** Allowed {@code chartType} values of a chart component. */
    public static final Set<String> CHART_TYPES = Set.of("bar", "line");

    /** Allowed {@code action.kind} values of an actionButton component. */
    public static final Set<String> ACTION_KINDS = Set.of("script", "service", "event");

    /** Allowed {@code labelPosition} values on any component. */
    public static final Set<String> LABEL_POSITIONS = Set.of("top", "left", "hidden");

    public static boolean isDisplay(String type) {
        return type != null && DISPLAY_VALUES.contains(type);
    }

    public static boolean isContainer(String type) {
        return type != null && CONTAINER_VALUES.contains(type);
    }

    private ComponentTypes() {
    }
}
