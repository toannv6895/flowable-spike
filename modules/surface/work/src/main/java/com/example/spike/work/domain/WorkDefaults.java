package com.example.spike.work.domain;

/** Work module defaults: tenant and the seeded sample process. */
public final class WorkDefaults {
    public static final String DEFAULT_TENANT = "default";
    /** Sample process deployed idempotently at startup (default tenant). */
    public static final String SAMPLE_PROCESS_KEY = "loanApprovalSample";
    public static final String SAMPLE_FORM_KEY = "loanApplication";
    /** Process-scope form on the sample process {@code <process>} element. */
    public static final String SAMPLE_PROCESS_FORM_KEY = "loanProcessOverview";
    public static final String SAMPLE_SLA_KEY = "loanApplicationSLA";
    /** Sample case deployed idempotently at startup (default tenant). */
    public static final String SAMPLE_CASE_KEY = "loanCaseSample";
    /** Case-scope form on the sample case {@code <case>} element. */
    public static final String SAMPLE_CASE_FORM_KEY = "loanCaseOverview";
    public static final String SAMPLE_ASSIGNEE = "olivia";
    /** Candidate group of the sample rework task (claimable, unassigned). */
    public static final String SAMPLE_CANDIDATE_GROUP = "approvers";
    public static final String SYSTEM_ACTOR = "system";
    /**
     * Upper bound for one save/complete variables payload (rough
     * serialized size). Form values are small; files go through the
     * document endpoints, not variables.
     */
    public static final int MAX_VARIABLES_BYTES = 256_000;

    private WorkDefaults() {
    }
}
