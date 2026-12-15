package com.example.spike.page.api;

/** Query parameter names of the page data endpoint (amis CRUD contract). */
public final class PageQueryParams {
    public static final String COMPONENT_ID = "componentId";
    public static final String PAGE = "page";
    public static final String PER_PAGE = "perPage";
    public static final String ORDER_BY = "orderBy";
    public static final String ORDER_DIR = "orderDir";
    public static final String KEYWORD = "keyword";
    /** Multi-sort: {@code sorts=field:asc,field2:desc} (wins over orderBy). */
    public static final String SORTS = "sorts";

    private PageQueryParams() {
    }
}
