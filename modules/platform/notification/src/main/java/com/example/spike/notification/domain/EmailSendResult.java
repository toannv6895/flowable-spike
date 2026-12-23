package com.example.spike.notification.domain;

/**
 * Outcome of an email send attempt. {@code detail} is safe to audit/log: it
 * never contains credentials or the message body.
 */
public record EmailSendResult(Status status, String detail) {

    public enum Status {
        /** Handed to the SMTP server. */
        SENT,
        /** Mail disabled/not configured; caller audits the intent as queued. */
        QUEUED_NOT_CONFIGURED,
        /** Configured but sending failed (config, secret or SMTP error). */
        FAILED
    }

    public static EmailSendResult sent() {
        return new EmailSendResult(Status.SENT, "smtp accepted");
    }

    public static EmailSendResult queued(String detail) {
        return new EmailSendResult(Status.QUEUED_NOT_CONFIGURED, detail);
    }

    public static EmailSendResult failed(String detail) {
        return new EmailSendResult(Status.FAILED, detail);
    }
}
