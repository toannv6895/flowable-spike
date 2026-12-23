package com.example.spike.form.domain;

import java.util.Set;

/**
 * DOC-06 attachment schema vocabulary for the {@code file} component (and
 * the gallery query on {@code documentGallery}).
 *
 * <p>Provenance: multi-file, min/max, valid extensions, preview type,
 * autoupload, delete policy and Has/Require/Allowed content models are
 * the documented Enterprise Attachment properties; the demo forms
 * observed 2026-12-18 used {@code autoupload:true},
 * {@code preview:thumbnail|none}, {@code max-files:1},
 * {@code allow-delete:newOnly|true}, {@code has-file-type:true} and
 * {@code items-source:local} (documents research, section 12.9). The
 * camelCase field names and the defaults below are own-decision,
 * matching the existing form schema style ({@code maxSize},
 * {@code accept}).
 *
 * <p>Defaults keep legacy single-file forms working unchanged:
 * {@code multiple=false}, {@code minFiles=0}, {@code maxFiles=1} for a
 * single field (unlimited when {@code multiple} and unset),
 * {@code validExtensions} empty (derived from legacy {@code accept}
 * when present), {@code previewType=thumbnail}, {@code autoupload=true},
 * {@code allowDelete=newOnly}, no content-model constraint.
 */
public final class AttachmentFields {

    public static final String MULTIPLE = "multiple";
    public static final String MIN_FILES = "minFiles";
    public static final String MAX_FILES = "maxFiles";
    public static final String VALID_EXTENSIONS = "validExtensions";
    /** Legacy single-field size cap in bytes (already in the schema). */
    public static final String MAX_SIZE = "maxSize";
    /** Legacy HTML accept string; extensions are derived from it. */
    public static final String ACCEPT = "accept";
    public static final String PREVIEW_TYPE = "previewType";
    public static final String AUTOUPLOAD = "autoupload";
    public static final String ALLOW_DELETE = "allowDelete";
    /** Has content model: the field offers content-type + metadata. */
    public static final String HAS_CONTENT_MODEL = "hasContentModel";
    /** Require content model: every file must carry a content type. */
    public static final String REQUIRE_CONTENT_MODEL = "requireContentModel";
    /** Allowed content models: document definition keys. */
    public static final String ALLOWED_CONTENT_MODELS = "allowedContentModels";

    // Preview types. thumbnail/none/icon are the documented Enterprise
    // set; list/gallery are own-decision renderings of the same files.
    public static final String PREVIEW_NONE = "none";
    public static final String PREVIEW_ICON = "icon";
    public static final String PREVIEW_THUMBNAIL = "thumbnail";
    public static final String PREVIEW_LIST = "list";
    public static final String PREVIEW_GALLERY = "gallery";
    public static final Set<String> PREVIEW_TYPES = Set.of(
            PREVIEW_NONE, PREVIEW_ICON, PREVIEW_THUMBNAIL,
            PREVIEW_LIST, PREVIEW_GALLERY);
    public static final String DEFAULT_PREVIEW_TYPE = PREVIEW_THUMBNAIL;

    // Delete policies (observed newOnly; true in the demo maps to all).
    /** Only files not yet referenced by a successful submit. */
    public static final String DELETE_NEW_ONLY = "newOnly";
    public static final String DELETE_ALL = "all";
    public static final String DELETE_NONE = "none";
    public static final Set<String> DELETE_POLICIES = Set.of(
            DELETE_NEW_ONLY, DELETE_ALL, DELETE_NONE);
    public static final String DEFAULT_DELETE_POLICY = DELETE_NEW_ONLY;

    /** documentGallery: content-store query (scope/definition/name/mime). */
    public static final String CONTENT_QUERY = "contentQuery";
    public static final String QUERY_SCOPE_TYPE = "scopeType";
    public static final String QUERY_SCOPE_ID = "scopeId";
    public static final String QUERY_DEFINITION_KEYS = "definitionKeys";
    public static final String QUERY_NAME_LIKE = "nameLike";
    public static final String QUERY_MIME_TYPE = "mimeType";
    /** documentGallery: clicking an item opens the document (observed). */
    public static final String OPEN_DOCUMENT = "openDocument";

    /** Reference-object fields of a submitted attachment variable. */
    public static final String REF_FILE_ID = "fileId";
    public static final String REF_ID = "id";
    public static final String REF_NAME = "name";
    public static final String REF_SIZE = "size";
    public static final String REF_CONTENT_TYPE = "contentType";
    public static final String REF_VALUE = "value";
    public static final String REF_URL = "url";
    public static final String REF_DEFINITION_ID = "definitionId";
    public static final String REF_DEFINITION_KEY = "definitionKey";

    /** Hard ceiling for maxFiles in a definition (own-decision guard). */
    public static final int MAX_FILES_CEILING = 100;

    private AttachmentFields() {
    }
}
