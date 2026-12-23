package com.example.spike.page.api;

import java.util.List;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;

/**
 * Widget data for customizable dashboards (step 6b B4 contract):
 * the same datasource/aggregate path page components use.
 * Consumer modules are allowlisted in ArchitectureRatchetTest
 * (page, dashboard). Query parsing/clamping semantics are the
 * page module's, unchanged.
 */
public interface PageData {

    /** Parse raw query parameters (page/perPage/orderBy/...). */
    Query parse(Map<String, String> params);

    Map<String, Object> widgetData(String userId, String tenantId,
                                   Set<String> groups,
                                   JsonNode component, Query query);

    record Query(int page, int perPage, String orderBy,
                 String orderDir, String keyword,
                 Map<String, String> params, List<Sort> sorts) {

        public record Sort(String field, boolean descending) {
        }

        public Query(int page, int perPage, String orderBy,
                     String orderDir, String keyword,
                     Map<String, String> params) {
            this(page, perPage, orderBy, orderDir, keyword, params,
                    List.of());
        }
    }
}
