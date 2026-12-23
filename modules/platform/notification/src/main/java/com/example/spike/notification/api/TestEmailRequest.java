package com.example.spike.notification.api;

import java.util.Map;

/** POST /emails/test body: enqueue one mail, templates rendered. */
public record TestEmailRequest(String to, String subject, String body,
                               Map<String, Object> variables) {
}
