package com.example.spike.notification.application;

import com.example.spike.notification.domain.EmailMessage;
import com.example.spike.notification.domain.EmailSendResult;

/** Thin platform email boundary (SMTP): the one sender behind the
 * notification queue, shared by Lifecycle automation, SLA and the API. */
public interface EmailSender {

    EmailSendResult send(EmailMessage message);
}
