package com.example.spike.content.api;

import java.util.List;
import java.util.Set;

/**
 * Content module vocabulary: scopes, origins, permissions, mime types and
 * problem ids. Strings live here, not scattered through the services.
 *
 * <p>Provenance: folder/scope/version behaviour follows the observed
 * Enterprise contract (documents research 2026-12-18, section 12); the
 * local {@code /api} prefix and the permission derivation rules are
 * own-decision (see ContentPermissionService).
 */
public final class ContentConstants {

    public static final String DEFAULT_TENANT = "default";
    public static final String SYSTEM_USER = "system";
    public static final String ANONYMOUS_USER = "anonymous";

    /** Synthetic root folder id returned by GET folder-items. */
    public static final String TOP_ID = "top";
    public static final String TOP_NAME = "Top";
    public static final String PERSONAL_NAME = "Personal";
    public static final String WORK_NAME = "Work";

    // Scope types (folder + inherited by children).
    public static final String SCOPE_USER = "user";
    public static final String SCOPE_CMMN = "cmmn";
    public static final String SCOPE_BPMN = "bpmn";
    public static final String SCOPE_TASK = "task";
    public static final Set<String> ENGINE_SCOPES =
            Set.of(SCOPE_CMMN, SCOPE_BPMN, SCOPE_TASK);

    // Origins: which surface created the item.
    public static final String ORIGIN_LIBRARY = "library";
    public static final String ORIGIN_FORM = "form";
    public static final String ORIGIN_TASK = "task";
    public static final String ORIGIN_LEGACY = "legacy";

    // Document permissions exposed in item views (observed document.*).
    public static final String PERM_VIEW = "document.view";
    public static final String PERM_CREATE = "document.create";
    public static final String PERM_EDIT = "document.edit";
    public static final String PERM_MOVE_OR_COPY = "document.move-or-copy";
    public static final String PERM_DELETE = "document.delete";
    public static final List<String> ALL_PERMISSIONS = List.of(
            PERM_VIEW, PERM_CREATE, PERM_EDIT, PERM_MOVE_OR_COPY, PERM_DELETE);

    public static final String MIME_FOLDER = "inode/directory";
    public static final String MIME_PDF = "application/pdf";
    public static final String MIME_PNG = "image/png";
    public static final String MIME_JPEG = "image/jpeg";
    public static final String MIME_GIF = "image/gif";
    public static final String MIME_TEXT_PLAIN = "text/plain";
    public static final String MIME_DOCX = "application/vnd.openxmlformats"
            + "-officedocument.wordprocessingml.document";
    public static final String MIME_OCTET_STREAM = "application/octet-stream";
    public static final String MIME_ZIP = "application/zip";

    // DOC-08 rendition kinds (cache key is content item id + kind; every
    // version is its own row, so a new version regenerates lazily).
    public static final String RENDITION_THUMBNAIL = "thumbnail";
    public static final String RENDITION_PDF = "pdf";
    /** Longest thumbnail edge in pixels (own-decision). */
    public static final int THUMBNAIL_MAX_DIMENSION = 320;

    public static final String TYPE_FOLDER = "folder";
    public static final String TYPE_FILE = "file";

    /** Strict Documents allowlist (observed on the demo): suffix -> mime. */
    public static final Set<String> STRICT_EXTENSIONS =
            Set.of("pdf", "png", "jpg", "jpeg");

    /** Default document definitions seeded per tenant (observed defaults). */
    public record DefaultDefinition(String key, String name) {
    }

    public static final List<DefaultDefinition> DEFAULT_DEFINITIONS = List.of(
            new DefaultDefinition("contract", "Contract"),
            new DefaultDefinition("general", "General Document"),
            new DefaultDefinition("policy", "Policy"));

    // Error codes / problem ids.
    public static final String ERR_NOT_FOUND = "CONTENT_NOT_FOUND";
    public static final String ERR_FORBIDDEN = "CONTENT_FORBIDDEN";
    public static final String ERR_INVALID = "CONTENT_INVALID";
    public static final String PROBLEM_NOT_FOUND = "contentItemNotFound";
    public static final String PROBLEM_FORBIDDEN = "contentForbidden";
    public static final String PROBLEM_FILE_EMPTY = "fileEmpty";
    public static final String PROBLEM_FILE_TOO_LARGE = "fileTooLarge";
    public static final String PROBLEM_FILE_TYPE_NOT_ALLOWED = "fileTypeNotAllowed";
    public static final String PROBLEM_SPECIAL_FOLDER = "specialFolder";
    public static final String PROBLEM_READ_ONLY_FOLDER = "readOnlyFolder";
    public static final String PROBLEM_DEFINITION_NOT_FOUND = "definitionNotFound";
    public static final String PROBLEM_SCOPE_NOT_FOUND = "scopeNotFound";
    public static final String PROBLEM_CONTENT_NOT_AVAILABLE = "contentNotAvailable";
    public static final String PROBLEM_RENDITION_NOT_AVAILABLE =
            "renditionNotAvailable";
    public static final String PROBLEM_DEFINITION_IN_USE = "definitionInUse";
    public static final String PROBLEM_FORM_NOT_FOUND = "metadataFormNotFound";
    public static final String ERR_CONFLICT = "CONTENT_CONFLICT";

    /** Document model key shape (own-decision, matches other model keys). */
    public static final String MODEL_KEY_PATTERN = "[A-Za-z][A-Za-z0-9_-]*";

    // File byte-storage defaults (step 4: moved from form defaults with
    // the storage itself; property strings unchanged character for
    // character, overridable via spike.form.files.* properties).
    public static final String FILE_DIRECTORY_PROPERTY = "spike.form.files.directory";
    public static final String FILE_MAX_SIZE_PROPERTY = "spike.form.files.max-size-bytes";
    public static final String FILE_ALLOWED_EXTENSIONS_PROPERTY = "spike.form.files.allowed-extensions";
    public static final String DEFAULT_FILE_DIRECTORY = "./data/form-files";
    public static final long DEFAULT_FILE_MAX_SIZE_BYTES = 10L * 1024 * 1024;
    public static final String DEFAULT_FILE_ALLOWED_EXTENSIONS =
            "pdf,png,jpg,jpeg,gif,txt,csv,doc,docx,xls,xlsx";
    /** Byte storage selection: filesystem (default) or s3 (AWS deploy). */
    public static final String FILE_STORAGE_PROPERTY = "spike.form.files.storage";
    public static final String FILE_STORAGE_FILESYSTEM = "filesystem";
    public static final String FILE_STORAGE_S3 = "s3";
    public static final String FILE_S3_BUCKET_PROPERTY = "spike.form.files.s3.bucket";
    public static final String FILE_S3_PREFIX_PROPERTY = "spike.form.files.s3.prefix";
    public static final String FILE_S3_REGION_PROPERTY = "spike.form.files.s3.region";
    public static final String FILE_S3_ENDPOINT_PROPERTY = "spike.form.files.s3.endpoint";
    public static final String DEFAULT_FILE_S3_PREFIX = "form-files";

    private ContentConstants() {
    }
}
