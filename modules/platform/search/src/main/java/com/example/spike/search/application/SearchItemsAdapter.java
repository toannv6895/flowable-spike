package com.example.spike.search.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.search.api.SearchItems;
import com.example.spike.search.domain.SearchIndexItem;
import org.springframework.stereotype.Service;

/**
 * SearchItems over the visibility service and the index port
 * (query, visibility filter; step 6c). Reads never trigger a
 * synchronous rebuild: an empty/stale index simply yields fewer
 * items until an admin rebuild runs.
 */
@Service
public class SearchItemsAdapter implements SearchItems {

    private final SearchIndexPort index;
    private final SearchVisibilityService visibility;

    public SearchItemsAdapter(SearchIndexPort index,
                                  SearchVisibilityService visibility) {
        this.index = index;
        this.visibility = visibility;
    }





    @Override
    public List<Item> visibleItems(String tenant, String userId,
                                   Set<String> groups,
                                   Set<String> types) {
        List<SearchIndexItem> candidates = index.query(
                SearchIndexPort.Criteria.tenant(tenant)
                        .withTypes(types));
        return visibility.visible(tenant, userId, groups, candidates)
                .stream()
                .map(item -> new Item(item.tenantId(), item.type(),
                        item.id(), item.definitionKey(), item.name(),
                        item.businessKey(), item.businessStatus(),
                        item.state(), item.status(), item.assignee(),
                        item.owner(), item.startedBy(),
                        item.scopeType(), item.variables(),
                        item.startTime(), item.endTime(),
                        customFields(item), item.analyzers()))
                .toList();
    }

    /** Custom fields as api-surface {value, analyzer} maps (B8). */
    private static Map<String, Map<String, Object>> customFields(
            SearchIndexItem item) {
        Map<String, Map<String, Object>> result =
                new LinkedHashMap<>();
        item.customFields().forEach((field, value) -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("value", value.value());
            entry.put("analyzer", value.analyzer());
            result.put(field, entry);
        });
        return result;
    }
}
