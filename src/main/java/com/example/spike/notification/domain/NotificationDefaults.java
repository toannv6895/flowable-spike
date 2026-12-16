package com.example.spike.notification.domain;

/** Shared defaults for the Notification module. */
public final class NotificationDefaults {

    /** Tenant used when no X-Tenant header is sent (internal/system caller). */
    public static final String DEFAULT_TENANT = "default";

    /** From address when spike.notification.from / spring.mail.username unset. */
    public static final String DEFAULT_FROM = "no-reply@example.com";

    /** Approval link TTL when the request does not carry ttlMinutes. */
    public static final int DEFAULT_APPROVAL_TTL_MINUTES = 1440;

    /** Upper bound for an approval link TTL (7 days). */
    public static final int MAX_APPROVAL_TTL_MINUTES = 10080;

    /** Outcome choices an approval link offers by default. */
    public static final String DEFAULT_OUTCOMES = "approve,reject";

    private NotificationDefaults() {
    }
}
