package com.example.spike.search.application;

import java.util.LinkedHashMap;
import java.util.Map;

import com.example.spike.search.domain.SearchIndexItem;

/** JSON list view of an indexed item, shared by search and reports.
 * Extracted variables are deliberately absent: they exist for query
 * matching, not for bulk disclosure in list responses. */
public final class SearchItemViews {

    private SearchItemViews() {
    }

    public static Map<String, Object> view(SearchIndexItem item) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", item.id());
        view.put("type", item.type());
        view.put("definitionKey", item.definitionKey());
        view.put("definitionName", item.definitionName());
        view.put("name", item.name());
        view.put("businessKey", item.businessKey());
        view.put("businessStatus", item.businessStatus());
        view.put("state", item.state());
        view.put("status", item.status());
        view.put("assignee", item.assignee());
        view.put("owner", item.owner());
        view.put("startedBy", item.startedBy());
        view.put("candidateUsers", item.candidateUsers());
        view.put("candidateGroups", item.candidateGroups());
        view.put("participants", item.participants());
        view.put("watchers", item.watchers());
        view.put("parentId", item.parentId());
        view.put("scopeType", item.scopeType());
        view.put("startTime", iso(item.startTime()));
        view.put("endTime", iso(item.endTime()));
        view.put("dueDate", iso(item.dueDate()));
        view.put("completed", item.completed());
        view.put("tenantId", item.tenantId());
        return view;
    }

    static String iso(java.time.Instant instant) {
        return instant == null ? null : instant.toString();
    }
}
