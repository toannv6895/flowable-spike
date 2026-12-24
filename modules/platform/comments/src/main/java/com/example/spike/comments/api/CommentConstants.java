package com.example.spike.comments.api;

import java.util.Map;
import java.util.Set;

/** Shared constants for the collaborative comments module. */
public final class CommentConstants {

    /** Tenant used when no X-Tenant header is sent (platform convention). */
    public static final String DEFAULT_TENANT = "default";

    /** Group that may moderate (delete) other users' comments. */
    public static final String ADMIN_GROUP = "admin";

    // Scope types: a comment thread hangs off exactly one of these.
    public static final String SCOPE_TASK = "TASK";
    public static final String SCOPE_CASE = "CASE";
    public static final String SCOPE_PROCESS = "PROCESS";
    public static final Set<String> SCOPE_TYPES =
            Set.of(SCOPE_TASK, SCOPE_CASE, SCOPE_PROCESS);

    public static final int MAX_BODY_LENGTH = 4000;
    /** Cap on sanitized rich-text HTML stored in body_html. */
    public static final int MAX_BODY_HTML_LENGTH = 20000;
    /** Cap on raw rich-text HTML accepted before sanitizing. */
    public static final int MAX_RAW_BODY_HTML_LENGTH = 50000;
    public static final int MAX_SCOPE_ID_LENGTH = 128;
    public static final int MAX_DEPTH = 10;
    public static final int MAX_MENTIONS = 20;
    public static final int MAX_LIST_LIMIT = 500;
    public static final int DEFAULT_LIST_LIMIT = 200;
    /** Offset cap: paging past this is an empty page, never overflow. */
    public static final int MAX_LIST_OFFSET = 1_000_000;

    /** 10 MB, matching spring.servlet.multipart.max-file-size. */
    public static final long MAX_ATTACHMENT_BYTES = 10L * 1024 * 1024;
    public static final int MAX_ATTACHMENTS_PER_COMMENT = 10;
    public static final int MAX_FILE_NAME_LENGTH = 255;

    /**
     * Allowed attachment extensions mapped to the content type served on
     * download. The client-supplied content type is never trusted, and
     * active types (html, svg, js) are deliberately absent.
     */
    public static final Map<String, String> ATTACHMENT_TYPES = Map.ofEntries(
            Map.entry("pdf", "application/pdf"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("txt", "text/plain"),
            Map.entry("csv", "text/csv"),
            Map.entry("doc", "application/msword"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument"
                    + ".wordprocessingml.document"),
            Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument"
                    + ".spreadsheetml.sheet"));

    /** The only reactions a user may toggle. */
    public static final Set<String> ALLOWED_EMOJIS = Set.of(
            "👍", "❤️", "😂", "🎉", "👀", "✅", "🙏", "🔥");

    // Mention notification outcomes (mirrors the email queue outcome).
    public static final String NOTIFY_QUEUED = "QUEUED";
    public static final String NOTIFY_SENT = "SENT";
    public static final String NOTIFY_FAILED = "FAILED";
    public static final String NOTIFY_NO_EMAIL = "NO_EMAIL";

    /** NotificationService source stamped on mention emails. */
    public static final String NOTIFICATION_SOURCE = "collab-comment";

    // Scoped business audit (UnifiedAuditService, same trail as
    // work/content comment events): type "comment", one subType per
    // effect, resource = the comment. Detail never carries the body.
    public static final String AUDIT_TYPE = "comment";
    public static final String AUDIT_RESOURCE = "comment";
    public static final String AUDIT_CREATE = "create";
    public static final String AUDIT_EDIT = "edit";
    public static final String AUDIT_DELETE = "delete";
    public static final String AUDIT_REACTION_ADD = "reaction-add";
    public static final String AUDIT_REACTION_REMOVE = "reaction-remove";
    public static final String AUDIT_ATTACHMENT_ADD = "attachment-add";
    public static final String AUDIT_ATTACHMENT_DELETE =
            "attachment-delete";

    // SSE event names.
    public static final String EVENT_READY = "comment.ready";
    public static final String EVENT_CREATED = "comment.created";
    public static final String EVENT_UPDATED = "comment.updated";
    public static final String EVENT_DELETED = "comment.deleted";
    public static final String EVENT_REACTION = "comment.reaction";

    private CommentConstants() {
    }
}
