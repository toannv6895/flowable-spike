package com.example.spike.page.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Datatable data query sent by the amis CRUD frontend:
 * {@code ?page=&perPage=&orderBy=&orderDir=&keyword=} plus the multi-sort
 * {@code ?sorts=field:asc,field2:desc}. Values are normalized once here:
 * page defaults to {@link PageDefaults#DEFAULT_PAGE} and is clamped to
 * &gt;= 1, perPage defaults to {@link PageDefaults#DEFAULT_PER_PAGE} and is
 * clamped to 1..{@link PageDefaults#MAX_PER_PAGE}, blank
 * orderBy/orderDir/keyword become null (amis sends empty strings for unset
 * sort/filter variables), and non-numeric page/perPage fall back to the
 * defaults instead of failing the request. {@code params} keeps every query
 * parameter so a page whose filterField is a real column name can also be
 * filtered through a parameter of that name (e.g. {@code ?code=...}).
 *
 * <p>{@code sorts} entries are {@code field:asc|desc} (direction optional,
 * default asc; field may be a dotted path). Malformed entries (blank field,
 * unknown direction) are ignored, matching the lenient amis parameter
 * handling. When {@code sorts} is non-empty it takes precedence over
 * {@code orderBy}/{@code orderDir}; earlier entries win.
 */
public record PageDataQuery(int page, int perPage, String orderBy, String orderDir,
                            String keyword, Map<String, String> params, List<Sort> sorts) {

    /** One multi-sort key: a (possibly dotted) field and its direction. */
    public record Sort(String field, boolean descending) {
    }

    public PageDataQuery {
        page = Math.max(PageDefaults.DEFAULT_PAGE, page);
        perPage = Math.min(PageDefaults.MAX_PER_PAGE,
                Math.max(PageDefaults.MIN_PER_PAGE, perPage));
        orderBy = blankToNull(orderBy);
        orderDir = blankToNull(orderDir);
        keyword = blankToNull(keyword);
        params = params == null ? Map.of() : Map.copyOf(params);
        sorts = sorts == null ? List.of() : List.copyOf(sorts);
    }

    /** Pre-multi-sort constructor, kept for existing callers. */
    public PageDataQuery(int page, int perPage, String orderBy, String orderDir,
                         String keyword, Map<String, String> params) {
        this(page, perPage, orderBy, orderDir, keyword, params, List.of());
    }

    /** Parse the raw query parameters (any of them may be null/blank). */
    public static PageDataQuery of(String page, String perPage, String orderBy, String orderDir,
                                   String keyword, Map<String, String> params) {
        return of(page, perPage, orderBy, orderDir, keyword, params, null);
    }

    /** Parse the raw query parameters including {@code sorts=field:asc,...}. */
    public static PageDataQuery of(String page, String perPage, String orderBy, String orderDir,
                                   String keyword, Map<String, String> params, String sorts) {
        return new PageDataQuery(parseInt(page, PageDefaults.DEFAULT_PAGE),
                parseInt(perPage, PageDefaults.DEFAULT_PER_PAGE),
                orderBy, orderDir, keyword, params, parseSorts(sorts));
    }

    /** The unfiltered first page with default size. */
    public static PageDataQuery defaults() {
        return new PageDataQuery(PageDefaults.DEFAULT_PAGE, PageDefaults.DEFAULT_PER_PAGE,
                null, null, null, Map.of());
    }

    public boolean descending() {
        return orderDir != null && PageDefaults.ORDER_DIR_DESC.equalsIgnoreCase(orderDir);
    }

    /** Parse {@code field:asc,field2:desc}; malformed entries are ignored. */
    public static List<Sort> parseSorts(String sorts) {
        if (sorts == null || sorts.isBlank()) {
            return List.of();
        }
        List<Sort> parsed = new ArrayList<>();
        for (String entry : sorts.split(",")) {
            String trimmed = entry.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int colon = trimmed.lastIndexOf(':');
            String field = colon < 0 ? trimmed : trimmed.substring(0, colon).trim();
            String direction = colon < 0 ? PageDefaults.ORDER_DIR_ASC
                    : trimmed.substring(colon + 1).trim();
            if (field.isEmpty()) {
                continue;
            }
            if (PageDefaults.ORDER_DIR_ASC.equalsIgnoreCase(direction)) {
                parsed.add(new Sort(field, false));
            } else if (PageDefaults.ORDER_DIR_DESC.equalsIgnoreCase(direction)) {
                parsed.add(new Sort(field, true));
            }
            // Unknown direction: ignore the entry (lenient amis params).
        }
        return parsed;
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
