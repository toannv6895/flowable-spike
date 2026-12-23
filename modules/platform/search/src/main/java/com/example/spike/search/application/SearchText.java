package com.example.spike.search.application;

import java.util.ArrayList;
import java.util.List;

import com.example.spike.search.api.SearchConstants;
import com.example.spike.search.domain.SearchIndexItem;

/**
 * Base search text of an indexed item: identity fields plus the
 * extracted variable names/values, lowercased and capped. Shared by
 * indexing (which appends task document names) and extractor scrub
 * (which must rebuild the text without a removed variable in the
 * same transaction — token surgery on the old text cannot tell a
 * variable value apart from a name field containing the same word).
 */
final class SearchText {

    private SearchText() {
    }

    static String of(SearchIndexItem item) {
        List<String> parts = new ArrayList<>();
        for (Object part : new Object[] {item.id(), item.type(),
                item.definitionKey(), item.definitionName(), item.name(),
                item.businessKey(), item.businessStatus(), item.state(),
                item.status(), item.assignee(), item.owner(),
                item.startedBy()}) {
            if (part != null) {
                parts.add(String.valueOf(part));
            }
        }
        parts.addAll(item.candidateUsers());
        parts.addAll(item.candidateGroups());
        parts.addAll(item.participants());
        item.variables().forEach((key, value) -> {
            parts.add(key);
            if (value != null) {
                parts.add(String.valueOf(value));
            }
        });
        String text = String.join(" ", parts).toLowerCase();
        return text.length() > SearchConstants.MAX_SEARCH_TEXT_LENGTH
                ? text.substring(0,
                        SearchConstants.MAX_SEARCH_TEXT_LENGTH)
                : text;
    }
}
