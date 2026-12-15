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
    /** Display-only components: no variable, never required, nothing submitted. */
    public static final String HEADING = "heading";
    public static final String LABEL = "label";
    public static final String DIVIDER = "divider";

    public static final Set<String> VALUES = Set.of(TEXT, NUMBER, SELECT, TEXTAREA, HIDDEN, DATE,
            RADIO, CHECKBOX, SWITCH, FILE, USER_PICKER, SUBFORM, HEADING, LABEL, DIVIDER);

    public static final Set<String> DISPLAY_VALUES = Set.of(HEADING, LABEL, DIVIDER);

    public static boolean isDisplay(String type) {
        return type != null && DISPLAY_VALUES.contains(type);
    }

    private ComponentTypes() {
    }
}
