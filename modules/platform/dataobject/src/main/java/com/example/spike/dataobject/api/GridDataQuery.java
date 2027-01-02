package com.example.spike.dataobject.api;

import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;

/**
 * Q2 grid data query: DB pushdown for the GridControl contract.
 * Filter/sort/page/cursor/aggregate execute in the database
 * (legacy {@code do_instance} JSON predicates, or RecordStore
 * query/aggregate after cutover) instead of scanning
 * {@code listAll} in memory. Tenant and allowedGroups come from
 * the caller context, never from the request.
 */
public interface GridDataQuery {

    int SCAN_CAP = 10_000;

    record Filter(String field, String operator, JsonNode value) {
    }

    record Sort(String field, boolean descending) {
    }

    record Measure(String field, String function, String alias) {
    }

    record Request(String definitionKey, List<Filter> filters,
                   String keyword, List<String> searchFields,
                   List<Sort> sorts, int offset, int limit,
                   String cursor, List<String> groupBy,
                   List<Measure> measures) {
        public Request {
            filters = filters == null ? List.of() : filters;
            searchFields = searchFields == null ? List.of() : searchFields;
            sorts = sorts == null ? List.of() : sorts;
            groupBy = groupBy == null ? List.of() : groupBy;
            measures = measures == null ? List.of() : measures;
            limit = Math.max(1, Math.min(limit, 1000));
            offset = Math.max(0, offset);
        }
    }

    record Row(long id, int version, String externalId,
               String businessKey, JsonNode data) {
    }

    record Warning(String code, String message) {
    }

    record Result(List<Row> rows, long total, boolean totalApproximate,
                  String nextCursor, boolean hasMore,
                  List<Map<String, Object>> groups,
                  Map<String, Object> summary,
                  List<Warning> warnings, boolean pushdown) {
    }

    /** Server-decided field metadata (S9): masked/editable are not client claims. */
    record Schema(String definitionKey, int version, List<Field> fields) {
    }

    record Field(String field, String label, String type, boolean required,
                 List<String> enumValues, String min, String max,
                 String pattern, boolean masked, boolean editable,
                 boolean computed, boolean unique, boolean searchable,
                 boolean indexed) {
    }

    Result query(Request request);

    /** Exact filtered count without fetching rows (export threshold, scan cap). */
    long count(String definitionKey, List<Filter> filters,
               String keyword, List<String> searchFields);

    Schema schema(String definitionKey);
}
