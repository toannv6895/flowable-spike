package com.example.spike.content.api;

/**
 * Content API paths. The local {@code /api} prefix is own-decision; the
 * rest follows the observed Enterprise platform-api/content-api contract.
 */
public final class ApiPaths {
    public static final String FOLDER_ITEMS = "/api/platform-api/folder-items";
    public static final String FOLDER_ITEM = FOLDER_ITEMS + "/{folderId}";
    public static final String SCOPE_FOLDER = FOLDER_ITEMS + "/{scopeType}/{scopeId}";
    public static final String FOLDER_DATA = FOLDER_ITEM + "/data";
    public static final String CONTENT_ITEMS =
            "/api/content-api/content-service/content-items";
    public static final String CONTENT_ITEM = CONTENT_ITEMS + "/{id}";
    public static final String CONTENT_ITEM_COPY = CONTENT_ITEM + "/copy";
    public static final String CONTENT_ITEM_DATA = CONTENT_ITEM + "/data";
    public static final String CONTENT_ITEM_DATA_LATEST = CONTENT_ITEM_DATA + "/latest";
    public static final String CONTENT_ITEM_METADATA = CONTENT_ITEM + "/metadata";
    public static final String PLATFORM_CONTENT_ITEMS = "/api/platform-api/content-items";
    public static final String NEW_VERSION =
            PLATFORM_CONTENT_ITEMS + "/{id}/new-version";
    public static final String VERSIONS = PLATFORM_CONTENT_ITEMS + "/{id}/versions";
    public static final String REVERT =
            PLATFORM_CONTENT_ITEMS + "/{id}/revert/{targetId}";
    public static final String SAVE_METADATA =
            PLATFORM_CONTENT_ITEMS + "/{id}/metadata";
    /** DOC-08 lazy rendition (own-decision path, observed behaviour). */
    public static final String THUMBNAIL =
            PLATFORM_CONTENT_ITEMS + "/{id}/thumbnail";
    public static final String PDF_RENDITION =
            PLATFORM_CONTENT_ITEMS + "/{id}/pdf";
    /** DOC-10 search [docs query API]. */
    public static final String QUERY_CONTENT_ITEMS =
            "/api/content-api/query/content-items";
    public static final String DOCUMENT_DEFINITIONS =
            "/api/platform-api/document-definitions";
    public static final String SCOPED_DOCUMENT_DEFINITIONS =
            "/api/platform-api/{kind}/{scopeId}/document-definitions";
    /** DOC-04 document model authoring (Design; editor UI inferred). */
    public static final String DOCUMENT_MODELS =
            "/api/platform-api/document-models";
    public static final String DOCUMENT_MODEL = DOCUMENT_MODELS + "/{key}";
    /** DOC-09 template model authoring (Design; editor UI inferred). */
    public static final String TEMPLATE_MODELS =
            "/api/platform-api/template-models";
    public static final String TEMPLATE_MODEL = TEMPLATE_MODELS + "/{key}";
    /** Template editor depth: blocks/variables/issues/preview + build. */
    public static final String TEMPLATE_EDITOR_INSPECT =
            TEMPLATE_MODEL + "/editor/inspect";
    public static final String TEMPLATE_EDITOR_BUILD =
            TEMPLATE_MODEL + "/editor/build";

    private ApiPaths() {
    }
}
