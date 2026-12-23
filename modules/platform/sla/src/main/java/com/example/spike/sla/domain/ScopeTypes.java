package com.example.spike.sla.domain;

/** SLA scope types; values match flwSlaScopeType passed to started instances. */
public final class ScopeTypes {
    public static final String TASK = "TASK";
    public static final String CASE = "CASE";
    public static final String BPMN = "BPMN";

    private ScopeTypes() {
    }
}
