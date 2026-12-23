package com.example.spike.sla.api;

/** Module defaults: tenant, timezone, permission and variable names. */
public final class SlaDefaults {
    public static final String DEFAULT_TENANT = "default";
    public static final String DEFAULT_TIMEZONE = "Asia/Ho_Chi_Minh";
    public static final String PERMISSION_ACCESS_SLAS = "access-slas";
    /** Actor recorded when a call carries no user identity. */
    public static final String SYSTEM_ACTOR = "system";
    /** Sample SLA seed; materialises lazily per tenant (EXP-W5-5). */
    public static final String SEED_SLA_KEY = "loanApplicationSLA";
    public static final String VAR_SCOPE_ID = "flwSlaScopeId";
    public static final String VAR_SCOPE_TYPE = "flwSlaScopeType";
    public static final String VALIDATOR_SET_NAME = "flowable-platform-sla-validation";

    private SlaDefaults() {
    }
}
