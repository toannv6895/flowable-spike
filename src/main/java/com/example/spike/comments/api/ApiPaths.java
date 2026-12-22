package com.example.spike.comments.api;

/** Collaborative comments REST paths. */
public final class ApiPaths {
    public static final String BASE = "/api/comments";
    public static final String COMMENT = "/{commentId}";
    public static final String HISTORY = "/{commentId}/history";
    public static final String ATTACHMENTS = "/{commentId}/attachments";
    public static final String ATTACHMENT =
            "/{commentId}/attachments/{attachmentId}";
    public static final String ATTACHMENT_CONTENT =
            "/{commentId}/attachments/{attachmentId}/content";
    public static final String REACTIONS = "/{commentId}/reactions";
    public static final String EVENTS = "/events";
    public static final String CHANGES = "/changes";

    private ApiPaths() {
    }
}
