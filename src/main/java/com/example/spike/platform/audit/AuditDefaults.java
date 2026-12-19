package com.example.spike.platform.audit;

import java.util.Set;

/** Unified audit vocabulary: categories, actor types, outcomes. */
public final class AuditDefaults {
    public static final String DEFAULT_TENANT = "default";
    public static final String LOGIN = "LOGIN";
    public static final String LOGOUT = "LOGOUT";
    public static final String DENIED = "DENIED";
    public static final String CONFIG = "CONFIG";
    public static final String SYNC = "SYNC";
    public static final String DEPROVISION = "DEPROVISION";
    public static final String RESOLVE = "RESOLVE";
    public static final String AUTHORITY = "AUTHORITY";
    public static final String ABAC = "ABAC";
    public static final String SESSION = "SESSION";
    public static final String SECRET = "SECRET";
    public static final String CONTENT = "CONTENT";
    /** Hub operator actions (phase 1); local audit is on by default. */
    public static final String HUB = "HUB";
    /** Inspect debug/test actions (variable edit, trigger, step). */
    public static final String INSPECT = "INSPECT";
    /** Governance: revision/approval/git/role actions. */
    public static final String GOVERNANCE = "GOVERNANCE";
    /** Scoped business audit entries (audit-trail theo scope). */
    public static final String BUSINESS = "BUSINESS";
    public static final Set<String> CATEGORIES = Set.of(LOGIN, LOGOUT,
            DENIED, CONFIG, SYNC, DEPROVISION, RESOLVE, AUTHORITY, ABAC,
            SESSION, SECRET, CONTENT, HUB, INSPECT, GOVERNANCE, BUSINESS);
    // Scoped audit-trail vocabulary (Enterprise audit instance):
    // scopeType is free-form; these are the known built-in scopes,
    // anything else is a custom scope.
    public static final String SCOPE_CMMN = "cmmn";
    public static final String SCOPE_BPMN = "bpmn";
    public static final String SCOPE_TASK = "task";
    public static final String SCOPE_CONVERSATION = "conversation";
    public static final String SCOPE_USER = "user";
    public static final String SCOPE_USER_ACCOUNT = "user-account";
    public static final Set<String> KNOWN_SCOPES = Set.of(SCOPE_CMMN,
            SCOPE_BPMN, SCOPE_TASK, SCOPE_CONVERSATION, SCOPE_USER,
            SCOPE_USER_ACCOUNT);
    /** creationType values on the audit-trail API. */
    public static final String CREATION_SYSTEM = "system";
    public static final String CREATION_USER = "user";
    // Agent audit vocabulary (Enterprise agent invocation / exchange
    // / knowledge audit): type is always "agent", subType names the
    // stream. The agent/FACP runtime itself is not in local scope
    // yet — these constants + UnifiedAuditService.recordAgent are
    // the core a future runtime writes through, so agent entries
    // land in the same scoped trail/outbox as everything else.
    public static final String TYPE_AGENT = "agent";
    public static final String AGENT_INVOCATION = "invocation";
    public static final String AGENT_EXCHANGE = "exchange";
    public static final String AGENT_KNOWLEDGE = "knowledge";
    public static final Set<String> AGENT_SUB_TYPES = Set.of(
            AGENT_INVOCATION, AGENT_EXCHANGE, AGENT_KNOWLEDGE);
    /** Public audit-trail id prefix (Enterprise AUD-…). */
    public static final String AUDIT_ID_PREFIX = "AUD-";
    public static final String ACTOR_USER = "USER";
    public static final String ACTOR_SYSTEM = "SYSTEM";
    public static final String ACTOR_ASYNC = "ASYNC";
    public static final String ALLOW = "ALLOW";
    public static final String DENY = "DENY";
    public static final String SUCCESS = "SUCCESS";
    public static final String FAILURE = "FAILURE";
    public static final int MAX_LIMIT = 500;
    public static final int MAX_EXPORT = 10000;

    private AuditDefaults() {
    }

    public static String normalizeTenant(String tenant) {
        return tenant == null || tenant.isBlank() ? DEFAULT_TENANT
                : tenant.trim();
    }
}
