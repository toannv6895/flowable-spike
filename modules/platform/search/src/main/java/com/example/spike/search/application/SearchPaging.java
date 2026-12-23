package com.example.spike.search.application;

import com.example.spike.search.api.SearchConstants;

/**
 * Overflow-safe in-memory paging shared by search and reports.
 * {@code page * perPage} is computed in long arithmetic: a huge page
 * yields an empty page (200), never a negative offset / 500.
 */
final class SearchPaging {

    private SearchPaging() {
    }

    static int page(int requested) {
        return Math.max(0, requested);
    }

    static int perPage(int requested) {
        return Math.max(1, Math.min(SearchConstants.MAX_PAGE_SIZE,
                requested));
    }

    static int from(int size, int page, int perPage) {
        long offset = (long) page(page) * perPage(perPage);
        return (int) Math.min(size, offset);
    }

    static int to(int size, int from, int perPage) {
        return Math.min(size, from + perPage(perPage));
    }
}
