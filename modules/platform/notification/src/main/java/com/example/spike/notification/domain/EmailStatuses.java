package com.example.spike.notification.domain;

/**
 * Lifecycle of one queued email. QUEUED is also the resting state when SMTP
 * sending is disabled (spike.notification.mail.enabled=false): the row
 * stays visible instead of being dropped.
 */
public final class EmailStatuses {
    public static final String QUEUED = "QUEUED";
    public static final String SENT = "SENT";
    public static final String FAILED = "FAILED";
    /** Claimed by the recovery worker (lease in next_attempt_at). */
    public static final String SENDING = "SENDING";

    private EmailStatuses() {
    }
}
