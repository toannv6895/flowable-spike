package com.example.spike.page.domain;

import java.util.Map;

/**
 * Datatable data query sent by the amis CRUD frontend:
 * {@code ?page=&perPage=&orderBy=&orderDir=&keyword=}. Values are normalized
 * once here: page defaults to {@link PageDefaults#DEFAULT_PAGE} and is
 * clamped to &gt;= 1, perPage defaults to {@link PageDefaults#DEFAULT_PER_PAGE}
 * and is clamped to 1..{@link PageDefaults#MAX_PER_PAGE}, blank
 * orderBy/orderDir/keyword become null (amis sends empty strings for unset
 * sort/filter variables), and non-numeric page/perPage fall back to the
 * defaults instead of failing the request. {@code params} keeps every query
 * parameter so a page whose filterField is a real column name can also be
 * filtered through a parameter of that name (e.g. {@code ?code=...}).
 */
public record PageDataQuery(int page, int perPage, String orderBy, String orderDir,
                            String keyword, Map<String, String> params) {

    public PageDataQuery {
        page = Math.max(PageDefaults.DEFAULT_PAGE, page);
        perPage = Math.min(PageDefaults.MAX_PER_PAGE,
                Math.max(PageDefaults.MIN_PER_PAGE, perPage));
        orderBy = blankToNull(orderBy);
        orderDir = blankToNull(orderDir);
        keyword = blankToNull(keyword);
        params = params == null ? Map.of() : Map.copyOf(params);
    }

    /** Parse the raw query parameters (any of them may be null/blank). */
    public static PageDataQuery of(String page, String perPage, String orderBy, String orderDir,
                                   String keyword, Map<String, String> params) {
        return new PageDataQuery(parseInt(page, PageDefaults.DEFAULT_PAGE),
                parseInt(perPage, PageDefaults.DEFAULT_PER_PAGE),
                orderBy, orderDir, keyword, params);
    }

    /** The unfiltered first page with default size. */
    public static PageDataQuery defaults() {
        return new PageDataQuery(PageDefaults.DEFAULT_PAGE, PageDefaults.DEFAULT_PER_PAGE,
                null, null, null, Map.of());
    }

    public boolean descending() {
        return orderDir != null && PageDefaults.ORDER_DIR_DESC.equalsIgnoreCase(orderDir);
    }

    private static int parseInt(String value, int fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
