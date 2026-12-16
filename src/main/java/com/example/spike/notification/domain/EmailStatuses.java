package com.example.spike.notification.domain;

/**
 * Lifecycle of one queued email. QUEUED is also the resting state when SMTP
 * sending is disabled (spike.notification.smtp-enabled=false or no
 * JavaMailSender bean): the row stays visible instead of being dropped.
 */
public final class EmailStatuses {
    public static final String QUEUED = "QUEUED";
    public static final String SENT = "SENT";
    public static final String FAILED = "FAILED";

    private EmailStatuses() {
    }
}
