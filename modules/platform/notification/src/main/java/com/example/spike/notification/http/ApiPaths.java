package com.example.spike.notification.http;

/** Notification REST paths. */
public final class ApiPaths {
    public static final String BASE = "/api/notifications";
    public static final String EMAILS = "/emails";
    public static final String EMAILS_TEST = "/emails/test";
    public static final String EMAIL_RETRY = "/emails/{id}/retry";
    public static final String INBOX = BASE + "/inbox";
    public static final String INBOX_READ = BASE + "/inbox/{id}/read";
    public static final String APPROVAL_LINKS = "/approval-links";
    public static final String APPROVAL_LINK = "/approval-links/{token}";
    public static final String APPROVAL_LINK_ACTION =
            "/approval-links/{token}/action";

    private ApiPaths() {
    }
}
