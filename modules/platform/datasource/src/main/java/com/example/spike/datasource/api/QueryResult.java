package com.example.spike.datasource.api;

import java.util.List;
import java.util.Map;

/**
 * One page of authorised, already-masked rows. {@code total}
 * counts the whole filtered set under the same permission
 * predicate, never just this page.
 */
public record QueryResult(
        String sourceId,
        List<Map<String, Object>> rows,
        List<String> fields,
        List<String> maskedFields,
        long total,
        int offset,
        int limit,
        boolean hasMore,
        String nextCursor) {
}
