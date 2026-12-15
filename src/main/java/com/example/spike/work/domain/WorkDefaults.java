package com.example.spike.work.domain;

/** Work module defaults: tenant and the seeded sample process. */
public final class WorkDefaults {
    public static final String DEFAULT_TENANT = "default";
    /** Sample process deployed idempotently at startup (default tenant). */
    public static final String SAMPLE_PROCESS_KEY = "loanApprovalSample";
    public static final String SAMPLE_FORM_KEY = "loanApplication";
    public static final String SAMPLE_SLA_KEY = "loanApplicationSLA";
    public static final String SAMPLE_ASSIGNEE = "olivia";
    public static final String SYSTEM_ACTOR = "system";

    private WorkDefaults() {
    }
}
