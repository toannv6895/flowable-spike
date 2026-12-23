package com.example.spike.search.application;

import java.util.List;
import java.util.Set;

import com.example.spike.search.api.SearchItems;
import com.example.spike.search.domain.SearchIndexItem;
import org.springframework.stereotype.Service;

/**
 * SearchItems over the indexing/visibility services and the
 * index port, in the same call order query execution used before
 * (ensureIndexed, query, visibility filter; step 6c).
 */
@Service
public class SearchItemsAdapter implements SearchItems {

    private final SearchIndexPort index;
    private final SearchIndexingService indexing;
    private final SearchVisibilityService visibility;

    public SearchItemsAdapter(SearchIndexPort index,
                                  SearchIndexingService indexing,
                                  SearchVisibilityService visibility) {
        this.index = index;
        this.indexing = indexing;
        this.visibility = visibility;
    }





    @Override
    public List<Item> visibleItems(String tenant, String userId,
                                   Set<String> groups,
                                   Set<String> types) {
        indexing.ensureIndexed(tenant);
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
                        item.startTime(), item.endTime()))
                .toList();
    }
}
