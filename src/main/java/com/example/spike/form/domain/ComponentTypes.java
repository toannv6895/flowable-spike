package com.example.spike.form.domain;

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

    public static final Set<String> VALUES = Set.of(TEXT, NUMBER, SELECT, TEXTAREA, HIDDEN, DATE,
            RADIO, CHECKBOX, SWITCH, FILE, USER_PICKER, SUBFORM, RICH_TEXT, SIGNATURE,
            HEADING, LABEL, DIVIDER, IMAGE, BADGE, PROGRESS, PANEL, TABS,
            WIZARD, ACCORDION, MODAL, SLIDER, PASSWORD, CHECKBOX_GROUP, MULTI_SELECT,
            ALERT, ACTION_BUTTON, CHART, VALIDATION_PANEL);

    public static final Set<String> DISPLAY_VALUES = Set.of(HEADING, LABEL, DIVIDER,
            IMAGE, BADGE, PROGRESS, ALERT, ACTION_BUTTON, CHART, VALIDATION_PANEL);

    /** Containers whose children bind variables flat in the same payload. */
    public static final Set<String> CONTAINER_VALUES = Set.of(PANEL, TABS, WIZARD, ACCORDION, MODAL);

    /** Allowed {@code level} values of a badge/alert component. */
    public static final Set<String> BADGE_LEVELS = Set.of("info", "success", "warning", "danger");

    /** Allowed {@code chartType} values of a chart component. */
    public static final Set<String> CHART_TYPES = Set.of("bar", "line");

    /** Allowed {@code action.kind} values of an actionButton component. */
    public static final Set<String> ACTION_KINDS = Set.of("script", "service");

    /** Allowed {@code labelPosition} values on any component. */
    public static final Set<String> LABEL_POSITIONS = Set.of("top", "left");

    public static boolean isDisplay(String type) {
        return type != null && DISPLAY_VALUES.contains(type);
    }

    public static boolean isContainer(String type) {
        return type != null && CONTAINER_VALUES.contains(type);
    }

    private ComponentTypes() {
    }
}
