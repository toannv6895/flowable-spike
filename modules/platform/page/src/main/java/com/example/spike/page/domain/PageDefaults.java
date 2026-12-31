package com.example.spike.page.domain;

/** Page module defaults: tenant, permission, seed page, validation statuses
 *  and datatable data pagination. */
public final class PageDefaults {
    public static final String DEFAULT_TENANT = "default";
    /** First datatable page (amis CRUD pages are 1-based). */
    public static final int DEFAULT_PAGE = 1;
    /** Rows per datatable page when perPage is absent/invalid. */
    public static final int DEFAULT_PER_PAGE = 20;
    public static final int MIN_PER_PAGE = 1;
    /** Upper clamp for perPage, matching the data object page size cap. */
    public static final int MAX_PER_PAGE = 200;
    public static final String ORDER_DIR_DESC = "desc";
    public static final String ORDER_DIR_ASC = "asc";
    /** Row cap for the CSV export endpoint (filter+sort applied, no paging). */
    public static final int EXPORT_MAX_ROWS = 10000;
    /**
     * Frontend default filterField: the name of the keyword filter input,
     * not a row field, so it means "search every string value".
     */
    public static final String FILTER_FIELD_KEYWORD = "keyword";
    /** Pages reuse the forms permission for now (no separate access-pages). */
    public static final String PERMISSION_ACCESS_FORMS = "access-forms";
    public static final String SEED_PAGE_KEY = "slaDefinitionsPage";
    public static final String VALIDATION_STATUS_VALID = "valid";
    public static final String VALIDATION_STATUS_ERROR = "error";
    /** Gate B: draft row lives at version 0, published versions >= 1. */
    public static final int DRAFT_VERSION = 0;
    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_PUBLISHED = "PUBLISHED";

    private PageDefaults() {
    }
}
