package com.example.spike.sla.domain;

import java.util.Set;

/** Due-date / escalation time units. */
public final class TimeUnits {
    public static final String SECOND = "second";
    public static final String MINUTE = "minute";
    public static final String HOUR = "hour";
    public static final String DAY = "day";
    public static final Set<String> VALUES = Set.of(SECOND, MINUTE, HOUR, DAY);

    private TimeUnits() {
    }
}
