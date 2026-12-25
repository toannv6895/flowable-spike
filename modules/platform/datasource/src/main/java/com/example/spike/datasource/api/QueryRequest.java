package com.example.spike.datasource.api;

import java.util.List;
import java.util.Map;

/**
 * Row query. {@code fields} empty means every visible field.
 * {@code parameters} binds provider definition parameters by
 * name (API operation inputs); it never carries URLs or SQL.
 */
public record QueryRequest(
        List<String> fields,
        FilterNode filter,
        List<SortKey> sort,
        PageRequest page,
        String search,
        Map<String, Object> parameters) {

    public QueryRequest {
        fields = fields == null ? List.of() : List.copyOf(fields);
        sort = sort == null ? List.of() : List.copyOf(sort);
        page = page == null ? PageRequest.of(0, 50) : page;
        parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
    }

    public static QueryRequest firstPage(int limit) {
        return new QueryRequest(List.of(), null, List.of(),
                PageRequest.of(0, limit), null, Map.of());
    }
}
