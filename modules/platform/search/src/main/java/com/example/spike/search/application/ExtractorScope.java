package com.example.spike.search.application;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import com.example.spike.search.api.SearchConstants;
import com.example.spike.search.domain.SearchIndexItem;

/**
 * Which indexed rows an extractor change (type + definitionKey)
 * touches: the definition's own items, plus tasks that inherit the
 * parent case/process extractor. A task with its own task extractor
 * is governed by that extractor instead (see
 * {@link VariableExtractorService#extractForTask}) and is left
 * alone. A task whose parent is not in the index cannot be proven
 * unrelated, so it is included (over-scrub / over-reindex is the
 * safe direction; the scoped reindex restores anything the task
 * legitimately keeps) — restricted to the matching engine scope so
 * a case scrub does not touch BPMN tasks and vice versa.
 */
final class ExtractorScope {

    private ExtractorScope() {
    }

    static List<SearchIndexItem> candidates(
            List<SearchIndexItem> tenantItems, String scopeType,
            String definitionKey,
            Predicate<String> taskHasOwnExtractor) {
        Map<String, SearchIndexItem> selected = new LinkedHashMap<>();
        List<SearchIndexItem> own = tenantItems.stream()
                .filter(item -> scopeType.equals(item.type())
                        && definitionKey.equals(item.definitionKey()))
                .toList();
        own.forEach(item -> selected.put(item.type() + ":" + item.id(),
                item));
        if (SearchConstants.TYPE_TASK.equals(scopeType)) {
            return new ArrayList<>(selected.values());
        }
        Set<String> parentIds = own.stream().map(SearchIndexItem::id)
                .collect(Collectors.toSet());
        Set<String> knownIds = tenantItems.stream()
                .map(SearchIndexItem::id).collect(Collectors.toSet());
        String engineScope = SearchConstants.TYPE_CASE.equals(scopeType)
                ? "cmmn" : "bpmn";
        for (SearchIndexItem item : tenantItems) {
            if (!SearchConstants.TYPE_TASK.equals(item.type())
                    || item.definitionKey() != null
                            && taskHasOwnExtractor.test(
                                    item.definitionKey())) {
                continue;
            }
            boolean inherited = item.parentId() != null
                    && parentIds.contains(item.parentId());
            boolean unknownParent = (item.parentId() == null
                    || item.parentId().isBlank()
                    || !knownIds.contains(item.parentId()))
                    && (item.scopeType() == null
                            || engineScope.equals(item.scopeType()));
            if (inherited || unknownParent) {
                selected.put(item.type() + ":" + item.id(), item);
            }
        }
        return new ArrayList<>(selected.values());
    }
}
