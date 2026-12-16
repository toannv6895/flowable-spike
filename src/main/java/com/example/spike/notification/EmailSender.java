package com.example.spike.notification;

/** Thin platform email boundary (SMTP), shared by SLA and future modules. */
public interface EmailSender {

    EmailSendResult send(EmailMessage message);
}
