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
    /** Every outcome value audit rows can carry; a filter outside
     * this set is a caller error (400), not an empty result. */
    public static final Set<String> OUTCOMES = Set.of(SUCCESS,
            FAILURE, DENIED, ALLOW, DENY);
    public static final int MAX_LIMIT = 500;
    public static final int MAX_EXPORT = 10000;
    public static final int DEFAULT_LIMIT = 100;

    private AuditDefaults() {
    }

    /** Normalised category filter, or IllegalArgumentException
     * (mapped to 400 by controllers) for an unknown value. Blank
     * means no filter. Case-insensitive input is accepted. */
    public static String requireCategory(String category) {
        if (category == null || category.isBlank()) {
            return null;
        }
        String value = category.trim().toUpperCase();
        if (!CATEGORIES.contains(value)) {
            throw new IllegalArgumentException(
                    "Unknown audit category: " + category.trim());
        }
        return value;
    }

    /** Same contract as {@link #requireCategory} for outcome. */
    public static String requireOutcome(String outcome) {
        if (outcome == null || outcome.isBlank()) {
            return null;
        }
        String value = outcome.trim().toUpperCase();
        if (!OUTCOMES.contains(value)) {
            throw new IllegalArgumentException(
                    "Unknown audit outcome: " + outcome.trim());
        }
        return value;
    }

    /**
     * Paging contract (wave1b runtime-2): a non-positive limit or
     * a negative offset is a caller error (400), never silently
     * clamped into a page the caller did not ask for. Over-large
     * limits still cap at {@link #MAX_LIMIT}.
     */
    /**
     * Effective audit page size (GF-5): {@code size} is an alias of
     * {@code limit} (the name every other list uses), never silently
     * ignored. Both present with different values is a caller error
     * (400); neither present keeps the historical default.
     */
    public static int resolveLimit(Integer limit, Integer size) {
        if (limit != null && size != null && !limit.equals(size)) {
            throw new IllegalArgumentException(
                    "size and limit disagree; send only one of them");
        }
        int effective = limit != null ? limit
                : size != null ? size : DEFAULT_LIMIT;
        if (effective <= 0) {
            throw new IllegalArgumentException(
                    "limit/size must be a positive number");
        }
        return effective;
    }

    public static void requirePage(int limit, int offset) {
        if (limit <= 0) {
            throw new IllegalArgumentException(
                    "limit must be a positive number");
        }
        if (offset < 0) {
            throw new IllegalArgumentException(
                    "offset must not be negative");
        }
    }

    /** A reversed date range is a caller error (400), not an
     * empty result that looks like "no data" (wave1b adv-6). */
    public static void requireRange(java.time.Instant from,
                                    java.time.Instant to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException(
                    "from must not be after to");
        }
    }

    public static String normalizeTenant(String tenant) {
        return tenant == null || tenant.isBlank() ? DEFAULT_TENANT
                : tenant.trim();
    }
}
