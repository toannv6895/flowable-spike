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

    public static final Set<String> VALUES = Set.of(TEXT, NUMBER, SELECT, TEXTAREA, HIDDEN, DATE,
            RADIO, CHECKBOX, SWITCH, FILE, USER_PICKER, SUBFORM, RICH_TEXT, SIGNATURE,
            HEADING, LABEL, DIVIDER, IMAGE, BADGE, PROGRESS, PANEL, TABS);

    public static final Set<String> DISPLAY_VALUES = Set.of(HEADING, LABEL, DIVIDER,
            IMAGE, BADGE, PROGRESS);

    /** Containers whose children bind variables flat in the same payload. */
    public static final Set<String> CONTAINER_VALUES = Set.of(PANEL, TABS);

    /** Allowed {@code level} values of a badge component. */
    public static final Set<String> BADGE_LEVELS = Set.of("info", "success", "warning", "danger");

    public static boolean isDisplay(String type) {
        return type != null && DISPLAY_VALUES.contains(type);
    }

    public static boolean isContainer(String type) {
        return type != null && CONTAINER_VALUES.contains(type);
    }

    private ComponentTypes() {
    }
}
