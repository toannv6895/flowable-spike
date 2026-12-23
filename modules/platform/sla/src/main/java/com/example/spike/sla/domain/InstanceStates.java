package com.example.spike.sla.domain;

/** Lifecycle states of an SLA instance. */
public final class InstanceStates {
    public static final String ACTIVE = "ACTIVE";
    public static final String SUSPENDED = "SUSPENDED";
    public static final String COMPLETED = "COMPLETED";

    private InstanceStates() {
    }
}
