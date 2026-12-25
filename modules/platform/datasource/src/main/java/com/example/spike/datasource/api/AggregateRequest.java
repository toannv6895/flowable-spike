package com.example.spike.datasource.api;

import java.util.List;
import java.util.Map;

/** Group-by aggregation over the whole filtered set. */
public record AggregateRequest(
        List<String> groupBy,
        List<Measure> measures,
        FilterNode filter,
        List<SortKey> sort,
        PageRequest page,
        Map<String, Object> parameters) {

    public enum Function {
        COUNT, COUNT_DISTINCT, SUM, AVG, MIN, MAX
    }

    /** COUNT may omit field; other functions need a numeric field. */
    public record Measure(Function function, String field, String alias) {
        public String effectiveAlias() {
            if (alias != null && !alias.isBlank()) {
                return alias;
            }
            return function.name().toLowerCase()
                    + (field == null ? "" : "_" + field);
        }
    }

    public AggregateRequest {
        groupBy = groupBy == null ? List.of() : List.copyOf(groupBy);
        measures = measures == null ? List.of() : List.copyOf(measures);
        sort = sort == null ? List.of() : List.copyOf(sort);
        page = page == null ? PageRequest.of(0, 200) : page;
        parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
    }
}
