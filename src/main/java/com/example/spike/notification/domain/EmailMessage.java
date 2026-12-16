package com.example.spike.notification.domain;

import java.util.List;

/** One outbound email. bodyType "html" renders as HTML, anything else plain text. */
public record EmailMessage(List<String> to, List<String> cc, String subject, String body,
                           String bodyType) {

    public static final String BODY_TYPE_HTML = "html";

    public boolean isHtml() {
        return BODY_TYPE_HTML.equalsIgnoreCase(bodyType == null ? "" : bodyType.trim());
    }
}
