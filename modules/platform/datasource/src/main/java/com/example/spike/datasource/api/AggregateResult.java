package com.example.spike.datasource.api;

import java.util.List;
import java.util.Map;

/** Group rows plus paging over groups. */
public record AggregateResult(
        String sourceId,
        List<Map<String, Object>> rows,
        long totalGroups,
        int offset,
        int limit,
        boolean hasMore,
        String nextCursor) {
}
