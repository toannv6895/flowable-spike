package com.example.spike.kernel.paging;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import tools.jackson.databind.JsonNode;

/**
 * Shared paging/search contract for definition lists (GF-3):
 * {@code ?page=&size=&search=} with {@code start} as an offset alias
 * of {@code page*size} and {@code q} as an alias of {@code search},
 * answering {@code {items, total, page, size, start}} where total is
 * the filtered count before paging. Defaults mirror the modeling
 * definition list (page 0, size 100, cap 500); the effective size is
 * echoed so a capped request is never silently widened or narrowed.
 * Invalid or conflicting parameters throw IllegalArgumentException
 * for the owning module to map to its 400 contract.
 */
public final class DefinitionListPaging {

    public static final int DEFAULT_SIZE = 100;
    public static final int MAX_SIZE = 500;

    public static final String FIELD_ITEMS = "items";
    public static final String FIELD_TOTAL = "total";
    public static final String FIELD_PAGE = "page";
    public static final String FIELD_SIZE = "size";
    public static final String FIELD_START = "start";
    public static final String HEADER_TOTAL = "X-Total-Count";
    public static final String HEADER_PAGE = "X-Page";
    public static final String HEADER_SIZE = "X-Size";

    private DefinitionListPaging() {
    }

    /** Resolved paging request: 0-based page, effective size/offset. */
    public record Query(int page, int size, int start, String search) {
    }

    public static Query resolve(Integer page, Integer size, Integer start,
                                String search, String q) {
        int effectiveSize = size == null ? DEFAULT_SIZE : size;
        if (effectiveSize <= 0) {
            throw new IllegalArgumentException(
                    "size must be a positive number");
        }
        effectiveSize = Math.min(effectiveSize, MAX_SIZE);
        if (page != null && page < 0) {
            throw new IllegalArgumentException(
                    "page must not be negative");
        }
        if (start != null && start < 0) {
            throw new IllegalArgumentException(
                    "start must not be negative");
        }
        int offset;
        if (start != null && page != null) {
            if ((long) page * effectiveSize != start) {
                throw new IllegalArgumentException(
                        "page and start disagree; send only one of them");
            }
            offset = start;
        } else if (start != null) {
            offset = start;
        } else {
            long wanted = (long) (page == null ? 0 : page)
                    * effectiveSize;
            offset = (int) Math.min(wanted, Integer.MAX_VALUE);
        }
        String wantedSearch = blankToNull(search);
        String wantedQ = blankToNull(q);
        if (wantedSearch != null && wantedQ != null
                && !wantedSearch.equals(wantedQ)) {
            throw new IllegalArgumentException(
                    "search and q disagree; send only one of them");
        }
        return new Query(offset / effectiveSize, effectiveSize, offset,
                wantedSearch != null ? wantedSearch : wantedQ);
    }

    /**
     * Filter summaries by search (key or any localized name text,
     * case-insensitive), then slice the requested page. Summaries are
     * the light list projection built by each definition service.
     */
    public static Map<String, Object> page(List<JsonNode> summaries,
                                           Query query) {
        List<JsonNode> filtered = query.search() == null
                ? summaries
                : summaries.stream()
                        .filter(item -> matches(item, query.search()))
                        .toList();
        int from = Math.min(filtered.size(), query.start());
        int to = Math.min(filtered.size(), from + query.size());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put(FIELD_ITEMS, filtered.subList(from, to));
        body.put(FIELD_TOTAL, filtered.size());
        body.put(FIELD_PAGE, query.page());
        body.put(FIELD_SIZE, query.size());
        body.put(FIELD_START, query.start());
        return body;
    }

    private static boolean matches(JsonNode summary, String search) {
        String needle = search.toLowerCase(Locale.ROOT);
        return containsText(summary.get("key"), needle)
                || containsText(summary.get("name"), needle);
    }

    private static boolean containsText(JsonNode node, String needle) {
        if (node == null || node.isNull()) {
            return false;
        }
        if (node.isString()) {
            return node.asString().toLowerCase(Locale.ROOT)
                    .contains(needle);
        }
        if (node.isObject()) {
            for (JsonNode child : node) {
                if (containsText(child, needle)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
