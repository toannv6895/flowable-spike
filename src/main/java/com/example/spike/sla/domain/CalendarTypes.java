package com.example.spike.sla.domain;

import java.util.Set;

/** Business calendar types and working-week preset names. */
public final class CalendarTypes {
    public static final String ALWAYS = "24_7";
    public static final String WORKING_WEEK = "working_week";
    public static final String CUSTOM = "custom";
    public static final Set<String> VALUES = Set.of(ALWAYS, WORKING_WEEK, CUSTOM);

    public static final String PRESET_STANDARD = "standard";
    public static final String PRESET_EXTENDED = "extended";
    public static final String PRESET_PLUS = "plus";
    public static final String PRESET_PLUS_EXTENDED = "plus_extended";
    public static final String PRESET_SUNDAY = "sunday";
    public static final String PRESET_SUNDAY_EXTENDED = "sunday_extended";
    public static final Set<String> PRESETS = Set.of(PRESET_STANDARD, PRESET_EXTENDED, PRESET_PLUS,
            PRESET_PLUS_EXTENDED, PRESET_SUNDAY, PRESET_SUNDAY_EXTENDED);

    private CalendarTypes() {
    }
}
