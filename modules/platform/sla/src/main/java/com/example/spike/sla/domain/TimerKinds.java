package com.example.spike.sla.domain;

/** Kinds of SLA timers scheduled for an instance. */
public final class TimerKinds {
    public static final String ESCALATION = "ESCALATION";
    public static final String REACTION_BREACH = "REACTION_BREACH";
    public static final String COMPLETION_BREACH = "COMPLETION_BREACH";
    public static final String AUTO_RESUME = "AUTO_RESUME";

    private TimerKinds() {
    }
}
